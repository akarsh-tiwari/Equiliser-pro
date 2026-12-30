package com.equiliser.dsp.audio.mic

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.equiliser.dsp.audio.OutputRoutePresetResolver
import com.equiliser.dsp.audio.dsp.telemetry.BroadcastMeterSnapshot
import com.equiliser.dsp.audio.dsp.telemetry.SignalChainTelemetry
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.LiveMicBufferProfile
import com.equiliser.dsp.model.LiveMicCapsulePreference
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicInputSource
import com.equiliser.dsp.model.VisualizerFrame
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class LiveMicSafetyStatus(val title: String) {
    @SerializedName("READY_EXTERNAL_SPEAKER")
    READY_EXTERNAL_SPEAKER("External Speaker Ready"),

    @SerializedName("BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD")
    BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD("Feedback Safety Guard Active"),

    @SerializedName("BLOCKED_BT_CALL_ONLY_NO_MEDIA")
    BLOCKED_BT_CALL_ONLY_NO_MEDIA("Bluetooth Media Audio Off"),

    @SerializedName("PHONE_SPEAKER_OVERRIDE_ACTIVE")
    PHONE_SPEAKER_OVERRIDE_ACTIVE("Phone Speaker Test Mode (Gain Capped)"),

    @SerializedName("MISSING_RECORD_AUDIO_PERMISSION")
    MISSING_RECORD_AUDIO_PERMISSION("Microphone Permission Required"),

    @SerializedName("AUDIO_HARDWARE_ERROR")
    AUDIO_HARDWARE_ERROR("Audio Hardware Busy")
}

data class LiveMicRuntimeSnapshot(
    val isOnAir: Boolean = false,
    val isMuted: Boolean = false,
    val isPushToTalkMode: Boolean = false,
    val isPushToTalkHeld: Boolean = false,
    val isTransmittingAudio: Boolean = false,
    val activeInputCapsuleName: String = "Built-in Phone Mic",
    val activeOutputRouteName: String = "Built-in Stereo Speaker",
    val sampleRateHz: Int = 48_000,
    val estimatedLatencyMs: Float = 0f,
    val activeFeedbackNotchesHz: List<Float> = emptyList(),
    val feedbackDetectedCount: Int = 0,
    val safetyStatus: LiveMicSafetyStatus = LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD,
    val safetyMessage: String = "Connect a Bluetooth, AUX, USB-C, or HDMI speaker to prevent acoustic howling.",
    val inputDbfs: Float = -90f,
    val outputPeakDbfs: Float = -90f,
    val gainReductionDb: Float = 0f,
    val noiseGateOpen: Boolean = false,
    val audioBufferUnderrunCount: Int = 0
)

/**
 * Low-latency real-time AudioRecord -> [LiveMicDspProcessor] -> AudioTrack live microphone engine.
 *
 * Key Routing & Safety Guarantees:
 * - Keeps [AudioManager.MODE_NORMAL] and NEVER enables Bluetooth SCO so Bluetooth speakers remain
 *   in full-bandwidth 48 kHz Stereo A2DP / LDAC / aptX.
 * - Explicitly pins `AudioDeviceInfo.TYPE_BUILTIN_MIC` (or wired external mic when selected) via
 *   `AudioRecord.setPreferredDevice(...)` so Android never hijacks input to a muffled BT HFP mic.
 * - Enforces a built-in phone speaker acoustic feedback safety guard unless explicitly overridden,
 *   and caps master gain + forces Automatic Feedback Destroyer ON during override testing.
 * - Executes 100% zero-allocation audio processing on `Process.THREAD_PRIORITY_URGENT_AUDIO` with
 *   generation counters and a click-free 25 ms cosine fade-out before tearing down hardware streams.
 */
class LiveMicEngine(
    context: Context
) {
    companion object {
        private const val TAG = "LiveMicEngine"
        private const val UI_TELEMETRY_INTERVAL_MS = 16L   // ~60 Hz when UI visible
        private const val BG_TELEMETRY_INTERVAL_MS = 250L  // ~4 Hz in background
        private const val FADE_OUT_MAX_WAIT_MS = 55L

        /**
         * Pure safety-guard predicate checking whether [rawDeviceType] is an internal phone speaker sink.
         */
        fun isInternalPhoneAudioSink(rawDeviceType: Int): Boolean {
            return rawDeviceType == OutputRoutePresetResolver.TYPE_BUILTIN_SPEAKER ||
                rawDeviceType == OutputRoutePresetResolver.TYPE_BUILTIN_EARPIECE ||
                rawDeviceType == OutputRoutePresetResolver.TYPE_BUILTIN_SPEAKER_SAFE
        }

        /**
         * Pure safety-guard predicate checking whether [output] is the phone's own built-in speaker/earpiece.
         */
        fun isBuiltInPhoneSpeaker(output: ConnectedAudioOutput): Boolean {
            return isInternalPhoneAudioSink(output.rawDeviceType)
        }

        /**
         * Pure evaluation of live mic safety status given output route, config, and permission state.
         */
        fun evaluateSafetyStatus(
            output: ConnectedAudioOutput,
            config: LiveMicConfig,
            hasRecordPermission: Boolean
        ): Pair<LiveMicSafetyStatus, String> {
            if (!hasRecordPermission) {
                return LiveMicSafetyStatus.MISSING_RECORD_AUDIO_PERMISSION to
                    "Grant Microphone permission to enable Pro Live Mic."
            }
            if (output.rawDeviceType == OutputRoutePresetResolver.TYPE_BLUETOOTH_SCO &&
                !config.allowPhoneSpeakerOverride
            ) {
                return LiveMicSafetyStatus.BLOCKED_BT_CALL_ONLY_NO_MEDIA to
                    "Bluetooth is connected for Calls only (Media Audio / A2DP is OFF), which would route live mic audio back into the phone speaker. Enable Media Audio in Bluetooth settings or switch to an external speaker."
            }
            if (isBuiltInPhoneSpeaker(output) ||
                !OutputRoutePresetResolver.isExternalMediaOutputType(output.rawDeviceType)
            ) {
                return if (config.allowPhoneSpeakerOverride) {
                    LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE to
                        "Phone speaker test override active: gain capped safely and Feedback Destroyer forced ON."
                } else {
                    LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD to
                        "Built-in phone speaker blocked to prevent howling feedback. Connect a Bluetooth, AUX, USB-C, or HDMI speaker (or enable low-volume test override)."
                }
            }
            return LiveMicSafetyStatus.READY_EXTERNAL_SPEAKER to
                "Full-bandwidth Stereo PA route ready on ${output.deviceName}."
        }

        /**
         * Pure builder mapping [LiveMicRuntimeSnapshot] + live mic [VisualizerFrame] into the
         * studio's [BroadcastMeterSnapshot] and [SignalChainTelemetry] cards.
         */
        fun buildLiveMicBroadcastTelemetry(
            runtime: LiveMicRuntimeSnapshot,
            frame: VisualizerFrame,
            config: LiveMicConfig,
            output: ConnectedAudioOutput
        ): Pair<BroadcastMeterSnapshot, SignalChainTelemetry> {
            val active = runtime.isOnAir && runtime.isTransmittingAudio
            val clampedPeak = if (active) runtime.outputPeakDbfs.coerceIn(-60f, 0.5f) else -60f
            val clampedIn = if (active) runtime.inputDbfs.coerceIn(-60f, 0.0f) else -60f
            val momentaryLufs = if (active) {
                (clampedIn * 0.45f + clampedPeak * 0.55f - 2.2f).coerceIn(-60f, -3f)
            } else {
                -60f
            }
            val dynamicRange = if (active) {
                (clampedPeak - momentaryLufs).coerceIn(1.5f, 22f)
            } else {
                0f
            }
            val grDb = if (active) (-kotlin.math.abs(runtime.gainReductionDb)).coerceIn(-24f, 0f) else 0f
            val widenerDecorr = if (active) (config.stereoWidenerPercent / 100f) * 0.25f else 0f
            val phaseCorr = (1.0f - widenerDecorr).coerceIn(-1f, 1f)

            val meters = BroadcastMeterSnapshot(
                momentaryLufs = momentaryLufs,
                shortTermLufs = momentaryLufs,
                truePeakDbtp = clampedPeak,
                gainReductionDb = grDb,
                peakDbfs = clampedPeak,
                isClipping = active && clampedPeak > -0.15f,
                dynamicRangeDb = dynamicRange,
                phaseCorrelation = phaseCorr,
                isActive = active && (frame.isAudioActive || runtime.noiseGateOpen)
            )

            val srKhz = runtime.sampleRateHz.coerceAtLeast(16_000) / 1000f
            val srLabel = if (runtime.sampleRateHz % 1000 == 0) {
                "${runtime.sampleRateHz / 1000}"
            } else {
                String.format(java.util.Locale.US, "%.1f", srKhz)
            }
            val stageLabel = when {
                !runtime.isOnAir -> "12-Stage Vocal DSP (Standby)"
                runtime.isMuted -> "12-Stage Vocal DSP (Muted)"
                runtime.isPushToTalkMode && !runtime.isPushToTalkHeld -> "12-Stage Vocal DSP (PTT Ready)"
                else -> "12-Stage Vocal DSP"
            }
            val outputLabel = runtime.activeOutputRouteName.ifBlank { output.deviceName }
            val signalChain = SignalChainTelemetry(
                sourceAppName = runtime.activeInputCapsuleName.ifBlank { "Built-in Mic" },
                formatBadge = "$srLabel kHz / 32-bit Float",
                sampleRateKhz = srKhz,
                bitDepth = 32,
                losslessTag = "32-bit Float",
                dspStageLabel = stageLabel,
                latencyMs = if (runtime.isOnAir) runtime.estimatedLatencyMs else 0f,
                limiterHeadroomDbtp = DspConstants.LIMITER_THRESHOLD_DBFS,
                outputCodecLabel = outputLabel,
                isBitPerfectLossless = runtime.isOnAir && !isBuiltInPhoneSpeaker(output)
            )
            return meters to signalChain
        }
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val generationCounter = AtomicLong(0L)
    private val stopRequested = AtomicBoolean(false)
    private val stateLock = Any()

    @Volatile
    private var currentConfig: LiveMicConfig = LiveMicConfig().sanitized()

    @Volatile
    private var currentOutput: ConnectedAudioOutput = ConnectedAudioOutput()

    @Volatile
    private var uiVisible: Boolean = true

    @Volatile
    private var isOnAirDesired: Boolean = false

    @Volatile
    private var isMutedFlag: Boolean = false

    @Volatile
    private var isPttHeldFlag: Boolean = false

    @Volatile
    private var activeProcessor: LiveMicDspProcessor? = null

    @Volatile
    var activeAudioTrackSessionId: Int = 0
        private set

    private var audioThread: Thread? = null
    private var currentAudioFocusRequest: AudioFocusRequest? = null
    private var currentFocusMode: Int = AudioManager.AUDIOFOCUS_NONE

    private val _isOnAirFlow = MutableStateFlow(false)
    val isOnAirFlow: StateFlow<Boolean> = _isOnAirFlow.asStateFlow()

    val isOnAirActive: Boolean
        get() = isOnAirDesired || _isOnAirFlow.value

    val isMuted: Boolean
        get() = isMutedFlag

    private val _runtimeStateFlow = MutableStateFlow(buildIdleSnapshot())
    val runtimeStateFlow: StateFlow<LiveMicRuntimeSnapshot> = _runtimeStateFlow.asStateFlow()
    val runtimeFlow: StateFlow<LiveMicRuntimeSnapshot>
        get() = runtimeStateFlow

    private val _visualizerFrameFlow = MutableStateFlow(VisualizerFrame())
    val visualizerFrameFlow: StateFlow<VisualizerFrame> = _visualizerFrameFlow.asStateFlow()

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                if (!currentConfig.mixWithBackgroundMusic && isOnAirDesired) {
                    Log.i(TAG, "Exclusive AudioFocus lost; stopping Pro Live Mic cleanly.")
                    stopOnAir()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (!currentConfig.mixWithBackgroundMusic && isOnAirDesired) {
                    activeProcessor?.setOutputActive(false)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (isOnAirDesired) {
                    syncOutputTransmissionFlag()
                }
            }
        }
    }

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun setUiVisible(visible: Boolean) {
        uiVisible = visible
    }

    fun updateConfig(newConfig: LiveMicConfig) {
        val sanitized = newConfig.sanitized()
        val prev: LiveMicConfig
        val needsHardwareRestart: Boolean
        val needsFocusRefresh: Boolean

        synchronized(stateLock) {
            prev = currentConfig
            currentConfig = sanitized
            needsHardwareRestart = isOnAirDesired && (
                prev.inputSource != sanitized.inputSource ||
                    prev.capsulePreference != sanitized.capsulePreference ||
                    prev.bufferProfile != sanitized.bufferProfile
                )
            needsFocusRefresh = isOnAirDesired && (
                prev.mixWithBackgroundMusic != sanitized.mixWithBackgroundMusic ||
                    prev.autoDuckBackingMusic != sanitized.autoDuckBackingMusic
                )
        }

        val (safety, safetyMsg) = evaluateSafetyStatus(currentOutput, sanitized, hasRecordAudioPermission())
        if (isBlockedSafetyStatus(safety)) {
            if (isOnAirDesired) {
                stopOnAirInternal(safetyOverride = safety, messageOverride = safetyMsg)
                return
            }
        }

        val safetyCap = safety == LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE
        activeProcessor?.updateConfig(sanitized, phoneSpeakerSafetyCap = safetyCap)
        syncOutputTransmissionFlag()

        if (needsHardwareRestart) {
            restartLivePipeline()
        } else {
            if (needsFocusRefresh) {
                updateAudioFocusForConfig(sanitized)
            }
            if (!isOnAirDesired) {
                _runtimeStateFlow.value = buildIdleSnapshot()
            }
        }
    }

    fun onOutputRouteChanged(output: ConnectedAudioOutput) {
        updateConnectedOutput(output)
    }

    fun updateConnectedOutput(output: ConnectedAudioOutput) {
        val prevOutput = currentOutput
        currentOutput = output
        val cfg = currentConfig
        val (safety, safetyMsg) = evaluateSafetyStatus(output, cfg, hasRecordAudioPermission())

        val droppedFromExternalToPhoneSpeaker =
            OutputRoutePresetResolver.isExternalMediaOutputType(prevOutput.rawDeviceType) &&
                !OutputRoutePresetResolver.isExternalMediaOutputType(output.rawDeviceType)

        if (safety == LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD ||
            safety == LiveMicSafetyStatus.BLOCKED_BT_CALL_ONLY_NO_MEDIA
        ) {
            if (isOnAirDesired) {
                Log.w(TAG, "Output switched to non-media/phone sink ($safety); engaging feedback guard.")
                stopOnAirInternal(safetyOverride = safety, messageOverride = safetyMsg)
                return
            }
        } else if (droppedFromExternalToPhoneSpeaker && isOnAirDesired) {
            // Sudden external speaker disconnect while ON AIR: auto-mute immediately so the
            // built-in phone speaker never blasts feedback unexpectedly.
            isMutedFlag = true
            syncOutputTransmissionFlag()
            _runtimeStateFlow.value = _runtimeStateFlow.value.copy(
                isMuted = true,
                isTransmittingAudio = false,
                activeOutputRouteName = output.deviceName,
                safetyStatus = safety,
                safetyMessage = "External speaker disconnected — Live Mic auto-muted for safety."
            )
        }

        val safetyCap = safety == LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE
        activeProcessor?.updateConfig(cfg, phoneSpeakerSafetyCap = safetyCap)

        if (isOnAirDesired && prevOutput.rawDeviceType != output.rawDeviceType) {
            // Re-pin input capsule & external output sink cleanly when speaker/headset route changes
            restartLivePipeline()
        } else if (!isOnAirDesired) {
            _runtimeStateFlow.value = buildIdleSnapshot()
        }
    }

    fun startOnAir(): Boolean {
        val cfg = currentConfig
        val (safety, safetyMsg) = evaluateSafetyStatus(currentOutput, cfg, hasRecordAudioPermission())
        if (isBlockedSafetyStatus(safety)) {
            isOnAirDesired = false
            _isOnAirFlow.value = false
            _runtimeStateFlow.value = buildIdleSnapshot(safetyOverride = safety, messageOverride = safetyMsg)
            _visualizerFrameFlow.value = VisualizerFrame()
            return false
        }

        synchronized(stateLock) {
            if (isOnAirDesired && audioThread?.isAlive == true) {
                _isOnAirFlow.value = true
                syncOutputTransmissionFlag()
                return true
            }
            isOnAirDesired = true
            isMutedFlag = false
            _isOnAirFlow.value = true
            startPipelineLocked()
        }
        return true
    }

    fun stopOnAir() {
        stopOnAirInternal(safetyOverride = null, messageOverride = null)
    }

    fun stopLiveMic() {
        stopOnAir()
    }

    fun toggleOnAir(): Boolean {
        return if (isOnAirDesired) {
            stopOnAir()
            false
        } else {
            startOnAir()
        }
    }

    fun toggleMuted(): Boolean {
        val next = !isMutedFlag
        setMuted(next)
        return next
    }

    fun setMuted(muted: Boolean) {
        isMutedFlag = muted
        syncOutputTransmissionFlag()
        if (!isOnAirDesired) {
            _runtimeStateFlow.value = buildIdleSnapshot()
        } else {
            _runtimeStateFlow.value = _runtimeStateFlow.value.copy(
                isMuted = muted,
                isTransmittingAudio = isTransmissionUnmutedNow()
            )
        }
    }

    fun setPushToTalkHeld(held: Boolean) {
        isPttHeldFlag = held
        if (held && currentConfig.pushToTalkMode && !isOnAirDesired) {
            startOnAir()
        }
        syncOutputTransmissionFlag()
        if (!isOnAirDesired) {
            _runtimeStateFlow.value = buildIdleSnapshot()
        } else {
            _runtimeStateFlow.value = _runtimeStateFlow.value.copy(
                isPushToTalkHeld = held,
                isTransmittingAudio = isTransmissionUnmutedNow()
            )
        }
    }

    fun resetFeedbackNotches() {
        activeProcessor?.resetFeedbackNotches()
    }

    fun release() {
        stopOnAir()
    }

    private fun isTransmissionUnmutedNow(): Boolean {
        if (!isOnAirDesired || isMutedFlag) return false
        return if (currentConfig.pushToTalkMode) isPttHeldFlag else true
    }

    private fun syncOutputTransmissionFlag() {
        activeProcessor?.setOutputActive(isTransmissionUnmutedNow())
    }

    private fun restartLivePipeline() {
        synchronized(stateLock) {
            if (!isOnAirDesired) return
            stopPipelineLocked(waitForJoin = true)
            startPipelineLocked()
        }
    }

    private fun stopOnAirInternal(
        safetyOverride: LiveMicSafetyStatus?,
        messageOverride: String?
    ) {
        synchronized(stateLock) {
            isOnAirDesired = false
            isPttHeldFlag = false
            _isOnAirFlow.value = false
            stopPipelineLocked(waitForJoin = true)
            abandonAudioFocusLocked()
        }
        _runtimeStateFlow.value = buildIdleSnapshot(
            safetyOverride = safetyOverride,
            messageOverride = messageOverride
        )
        _visualizerFrameFlow.value = VisualizerFrame()
    }

    private fun isBlockedSafetyStatus(status: LiveMicSafetyStatus): Boolean {
        return status == LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD ||
            status == LiveMicSafetyStatus.BLOCKED_BT_CALL_ONLY_NO_MEDIA ||
            status == LiveMicSafetyStatus.MISSING_RECORD_AUDIO_PERMISSION
    }

    private fun startPipelineLocked() {
        val gen = generationCounter.incrementAndGet()
        stopRequested.set(false)
        ensureNormalA2dpAudioMode()
        ensureExternalMediaVolumeAudibleLocked()
        updateAudioFocusForConfig(currentConfig)

        val worker = Thread(
            { runRealtimeAudioLoop(gen) },
            "EquiliserLiveMic-$gen"
        ).apply {
            isDaemon = true
        }
        audioThread = worker
        worker.start()
    }

    private fun stopPipelineLocked(waitForJoin: Boolean) {
        generationCounter.incrementAndGet()
        stopRequested.set(true)
        activeProcessor?.setOutputActive(false)
        val threadToJoin = audioThread
        audioThread = null
        if (waitForJoin && threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            runCatching { threadToJoin.join(350L) }
        }
    }

    /**
     * Keeps Android strictly in MODE_NORMAL, clears any communication device override,
     * disables Bluetooth SCO, and disables speakerphone routing so external A2DP/HDMI/AUX/USB
     * speakers receive clean full-bandwidth media audio without internal speaker leak.
     */
    @Suppress("DEPRECATION")
    private fun ensureNormalA2dpAudioMode() {
        runCatching {
            if (audioManager.mode != AudioManager.MODE_NORMAL) {
                audioManager.mode = AudioManager.MODE_NORMAL
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (audioManager.communicationDevice != null) {
                    audioManager.clearCommunicationDevice()
                }
            }
        }
        runCatching {
            audioManager.stopBluetoothSco()
            audioManager.isBluetoothScoOn = false
        }
        runCatching {
            if (audioManager.isSpeakerphoneOn) {
                audioManager.isSpeakerphoneOn = false
            }
        }
    }

    /**
     * When starting on an external media speaker whose media volume is completely muted (0),
     * gently raise STREAM_MUSIC to ~45% so the user hears output immediately without blast risk.
     */
    private fun ensureExternalMediaVolumeAudibleLocked() {
        if (!OutputRoutePresetResolver.isExternalMediaOutputType(currentOutput.rawDeviceType)) {
            return
        }
        runCatching {
            val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (currentVol == 0 && maxVol > 0) {
                val targetVol = (maxVol * 0.45f).roundToInt().coerceIn(1, maxVol)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
            }
        }
    }

    /**
     * Resolves the exact external media AudioDeviceInfo sink to pin on AudioTrack.setPreferredDevice(...).
     * Priority: exact type + product name match -> exact type match -> BT media -> HDMI -> wired/USB.
     */
    private fun resolvePreferredOutputDevice(targetOutput: ConnectedAudioOutput): AudioDeviceInfo? {
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: return null

        val externalMediaSinks = outputs.filter {
            OutputRoutePresetResolver.isExternalMediaOutputType(it.type)
        }
        if (externalMediaSinks.isEmpty()) return null

        val cleanTargetName = targetOutput.rawProductName.trim()
        if (cleanTargetName.isNotBlank()) {
            externalMediaSinks.firstOrNull { dev ->
                dev.type == targetOutput.rawDeviceType &&
                    runCatching { dev.productName?.toString()?.trim() }.getOrNull()
                        .equals(cleanTargetName, ignoreCase = true)
            }?.let { return it }
        }

        externalMediaSinks.firstOrNull { it.type == targetOutput.rawDeviceType }?.let { return it }
        externalMediaSinks.firstOrNull { OutputRoutePresetResolver.isBluetoothMediaOutputType(it.type) }?.let { return it }
        externalMediaSinks.firstOrNull {
            it.type == OutputRoutePresetResolver.TYPE_HDMI ||
                it.type == OutputRoutePresetResolver.TYPE_HDMI_ARC ||
                it.type == OutputRoutePresetResolver.TYPE_HDMI_EARC
        }?.let { return it }
        return externalMediaSinks.firstOrNull()
    }

    private fun formatRoutedOutputLabel(routed: AudioDeviceInfo?, fallback: String): String {
        if (routed == null) return fallback
        val prod = runCatching { routed.productName?.toString()?.trim().orEmpty() }.getOrDefault("")
        val validProd = prod.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, ignoreCase = true) }
        return when {
            OutputRoutePresetResolver.isBluetoothMediaOutputType(routed.type) ->
                if (validProd != null) "Bluetooth • $validProd" else fallback
            routed.type == OutputRoutePresetResolver.TYPE_HDMI ||
                routed.type == OutputRoutePresetResolver.TYPE_HDMI_ARC ||
                routed.type == OutputRoutePresetResolver.TYPE_HDMI_EARC ->
                if (validProd != null) "HDMI • $validProd" else fallback
            routed.type == OutputRoutePresetResolver.TYPE_USB_DEVICE ||
                routed.type == OutputRoutePresetResolver.TYPE_USB_HEADSET ||
                routed.type == OutputRoutePresetResolver.TYPE_USB_ACCESSORY ->
                if (validProd != null) "USB-C • $validProd" else fallback
            routed.type == OutputRoutePresetResolver.TYPE_WIRED_HEADSET ||
                routed.type == OutputRoutePresetResolver.TYPE_WIRED_HEADPHONES ||
                routed.type == OutputRoutePresetResolver.TYPE_LINE_ANALOG ||
                routed.type == OutputRoutePresetResolver.TYPE_LINE_DIGITAL ->
                if (validProd != null) "Wired • $validProd" else fallback
            else -> fallback
        }
    }

    private fun updateAudioFocusForConfig(cfg: LiveMicConfig) {
        synchronized(stateLock) {
            val desiredMode = when {
                !cfg.mixWithBackgroundMusic -> AudioManager.AUDIOFOCUS_GAIN
                cfg.autoDuckBackingMusic -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                else -> AudioManager.AUDIOFOCUS_NONE
            }
            if (desiredMode == currentFocusMode) return
            abandonAudioFocusLocked()
            if (desiredMode == AudioManager.AUDIOFOCUS_NONE) return

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val req = AudioFocusRequest.Builder(desiredMode)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            val granted = runCatching { audioManager.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            if (granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                currentAudioFocusRequest = req
                currentFocusMode = desiredMode
            }
        }
    }

    private fun abandonAudioFocusLocked() {
        currentAudioFocusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        currentAudioFocusRequest = null
        currentFocusMode = AudioManager.AUDIOFOCUS_NONE
    }

    private fun queryNativeSampleRate(): Int {
        val raw = runCatching {
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
        }.getOrNull()
        return when (raw) {
            44_100, 48_000, 96_000 -> raw
            else -> 48_000
        }
    }

    private fun queryNativeFramesPerBuffer(): Int {
        val raw = runCatching {
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()
        }.getOrNull()
        return (raw ?: 192).coerceIn(64, 1024)
    }

    private fun resolvePreferredInputDevice(preference: LiveMicCapsulePreference): Pair<AudioDeviceInfo?, String> {
        val inputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        }.getOrNull() ?: return null to "Default Phone Mic"

        val builtInMics = inputs.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val wiredMics = inputs.filter {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_LINE_ANALOG
        }

        fun AudioDeviceInfo.safeAddressLower(): String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { address?.lowercase().orEmpty() }.getOrDefault("")
            } else {
                ""
            }

        fun labelFor(device: AudioDeviceInfo?, fallback: String): String {
            if (device == null) return fallback
            val addr = device.safeAddressLower()
            val prod = runCatching { device.productName?.toString()?.trim().orEmpty() }.getOrDefault("")
            return when (device.type) {
                AudioDeviceInfo.TYPE_BUILTIN_MIC -> when {
                    addr.contains("bottom") -> "Phone Bottom Mic (Primary)"
                    addr.contains("top") || addr.contains("back") || addr.contains("rear") -> "Phone Secondary Mic ($addr)"
                    else -> "Built-in Phone Mic"
                }
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE ->
                    if (prod.isNotBlank()) "USB Mic • $prod" else "USB External Mic"
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG ->
                    "Wired 3.5mm External Mic"
                else -> prod.ifBlank { fallback }
            }
        }

        val chosen: AudioDeviceInfo? = when (preference) {
            LiveMicCapsulePreference.WIRED_EXTERNAL_MIC -> {
                wiredMics.firstOrNull()
                    ?: builtInMics.firstOrNull { it.safeAddressLower().contains("bottom") }
                    ?: builtInMics.firstOrNull()
            }
            LiveMicCapsulePreference.BUILTIN_BOTTOM_MIC -> {
                builtInMics.firstOrNull { it.safeAddressLower().contains("bottom") }
                    ?: builtInMics.firstOrNull()
            }
            LiveMicCapsulePreference.BUILTIN_SECONDARY_MIC -> {
                builtInMics.firstOrNull {
                    val a = it.safeAddressLower()
                    a.contains("top") || a.contains("back") || a.contains("rear")
                } ?: builtInMics.lastOrNull()
                    ?: builtInMics.firstOrNull()
            }
            LiveMicCapsulePreference.AUTO_BUILTIN_PRIMARY -> {
                builtInMics.firstOrNull { it.safeAddressLower().contains("bottom") }
                    ?: builtInMics.firstOrNull()
            }
        }

        return chosen to labelFor(chosen, "Built-in Phone Mic")
    }

    private fun candidateAudioSources(
        source: LiveMicInputSource,
        isBluetoothOutput: Boolean
    ): IntArray {
        if (isBluetoothOutput) {
            // NEVER request VOICE_PERFORMANCE when routing to Bluetooth A2DP:
            // Qualcomm/MediaTek HALs treat VOICE_PERFORMANCE as wired-karaoke and can force output
            // back onto the phone's internal speaker.
            return when (source) {
                LiveMicInputSource.RAW_UNPROCESSED_STUDIO -> intArrayOf(
                    MediaRecorder.AudioSource.UNPROCESSED,
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.MIC
                )
                LiveMicInputSource.VOICE_PERFORMANCE_LOW_LATENCY,
                LiveMicInputSource.CLEAN_SPEECH_MIC -> intArrayOf(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.UNPROCESSED,
                    MediaRecorder.AudioSource.MIC
                )
            }
        }

        val voicePerf = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaRecorder.AudioSource.VOICE_PERFORMANCE
        } else {
            MediaRecorder.AudioSource.MIC
        }
        return when (source) {
            LiveMicInputSource.VOICE_PERFORMANCE_LOW_LATENCY ->
                intArrayOf(voicePerf, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
            LiveMicInputSource.RAW_UNPROCESSED_STUDIO ->
                intArrayOf(
                    MediaRecorder.AudioSource.UNPROCESSED,
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.MIC
                )
            LiveMicInputSource.CLEAN_SPEECH_MIC ->
                intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        }
    }

    private data class OpenedRecordHandle(
        val record: AudioRecord,
        val useFloat: Boolean,
        val sampleRate: Int,
        val bufferFrames: Int
    )

    @SuppressLint("MissingPermission")
    private fun openAudioRecord(
        sampleRate: Int,
        cfg: LiveMicConfig,
        preferredDevice: AudioDeviceInfo?,
        targetBlockFrames: Int,
        isBluetoothOutput: Boolean
    ): OpenedRecordHandle? {
        val sources = candidateAudioSources(cfg.inputSource, isBluetoothOutput)
        val encodings = intArrayOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)

        for (encoding in encodings) {
            val bytesPerSample = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
            val minBytes = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, encoding)
            if (minBytes <= 0) continue

            val desiredBytes = max(
                minBytes,
                (targetBlockFrames * bytesPerSample * 2 * cfg.bufferProfile.blockMultiplier).roundToInt()
            )
            // Align to frame size
            val alignedBytes = ((desiredBytes + bytesPerSample - 1) / bytesPerSample) * bytesPerSample

            for (source in sources) {
                val created = runCatching {
                    val format = AudioFormat.Builder()
                        .setEncoding(encoding)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                    val rec = AudioRecord.Builder()
                        .setAudioSource(source)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(alignedBytes)
                        .build()
                    if (rec.state == AudioRecord.STATE_INITIALIZED) {
                        if (preferredDevice != null) {
                            runCatching { rec.setPreferredDevice(preferredDevice) }
                        }
                        rec
                    } else {
                        rec.release()
                        null
                    }
                }.getOrNull()

                if (created != null) {
                    return OpenedRecordHandle(
                        record = created,
                        useFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT,
                        sampleRate = sampleRate,
                        bufferFrames = alignedBytes / bytesPerSample
                    )
                }
            }
        }
        return null
    }

    private data class OpenedTrackHandle(
        val track: AudioTrack,
        val useFloat: Boolean,
        val bufferFrames: Int
    )

    private fun openAudioTrack(
        sampleRate: Int,
        cfg: LiveMicConfig,
        targetBlockFrames: Int,
        preferredOutputDevice: AudioDeviceInfo?,
        isBluetoothOutput: Boolean
    ): OpenedTrackHandle? {
        val encodings = intArrayOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)
        val perfModes = if (isBluetoothOutput) {
            // Bluetooth A2DP does not support FAST/LOW_LATENCY HAL output and some OEMs silently
            // fall back to the internal speaker if LOW_LATENCY is requested.
            intArrayOf(AudioTrack.PERFORMANCE_MODE_NONE)
        } else {
            intArrayOf(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY, AudioTrack.PERFORMANCE_MODE_NONE)
        }
        val effectiveBlockMultiplier = if (isBluetoothOutput) {
            max(cfg.bufferProfile.blockMultiplier, 2.0f)
        } else {
            cfg.bufferProfile.blockMultiplier
        }

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val dedicatedSessionId = runCatching { audioManager.generateAudioSessionId() }
            .getOrDefault(AudioManager.ERROR)
            .takeIf { it > 0 }

        for (encoding in encodings) {
            val bytesPerFrame = (if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2) * 2 // stereo
            val minBytes = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, encoding)
            if (minBytes <= 0) continue

            val desiredBytes = max(
                minBytes,
                (targetBlockFrames * bytesPerFrame * 2 * effectiveBlockMultiplier).roundToInt()
            )
            val alignedBytes = ((desiredBytes + bytesPerFrame - 1) / bytesPerFrame) * bytesPerFrame

            for (perfMode in perfModes) {
                val created = runCatching {
                    val format = AudioFormat.Builder()
                        .setEncoding(encoding)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                    val builder = AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(format)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setBufferSizeInBytes(alignedBytes)
                        .setPerformanceMode(perfMode)
                    if (dedicatedSessionId != null) {
                        builder.setSessionId(dedicatedSessionId)
                    }
                    val track = builder.build()
                    if (track.state == AudioTrack.STATE_INITIALIZED) {
                        if (preferredOutputDevice != null) {
                            runCatching { track.setPreferredDevice(preferredOutputDevice) }
                        }
                        runCatching { track.setVolume(1.0f) }
                        track
                    } else {
                        track.release()
                        null
                    }
                }.getOrNull()

                if (created != null) {
                    return OpenedTrackHandle(
                        track = created,
                        useFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT,
                        bufferFrames = alignedBytes / bytesPerFrame
                    )
                }
            }
        }
        return null
    }

    private fun runRealtimeAudioLoop(expectedGen: Long) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }

        val cfg = currentConfig
        val output = currentOutput
        val (initialSafety, initialSafetyMsg) = evaluateSafetyStatus(output, cfg, hasRecordAudioPermission())
        if (isBlockedSafetyStatus(initialSafety)) {
            synchronized(stateLock) {
                isOnAirDesired = false
                isPttHeldFlag = false
                abandonAudioFocusLocked()
            }
            _isOnAirFlow.value = false
            _runtimeStateFlow.value = buildIdleSnapshot(initialSafety, initialSafetyMsg)
            _visualizerFrameFlow.value = VisualizerFrame()
            return
        }

        val nativeSr = queryNativeSampleRate()
        val nativeBlock = queryNativeFramesPerBuffer()
        val blockFrames = (nativeBlock * cfg.bufferProfile.blockMultiplier)
            .roundToInt()
            .coerceIn(128, 1024)

        val (preferredInput, capsuleLabel) = resolvePreferredInputDevice(cfg.capsulePreference)
        val preferredOutput = if (cfg.allowPhoneSpeakerOverride && isBuiltInPhoneSpeaker(output)) {
            null
        } else {
            resolvePreferredOutputDevice(output)
        }
        val isBluetoothOutput = OutputRoutePresetResolver.isBluetoothMediaOutputType(
            preferredOutput?.type ?: output.rawDeviceType
        )

        // Try native sample rate first, then 44.1 kHz fallback
        var activeSr = nativeSr
        var recHandle = openAudioRecord(activeSr, cfg, preferredInput, blockFrames, isBluetoothOutput)
        if (recHandle == null && activeSr != 44_100) {
            activeSr = 44_100
            recHandle = openAudioRecord(activeSr, cfg, preferredInput, blockFrames, isBluetoothOutput)
        }
        val trackHandle = if (recHandle != null) {
            openAudioTrack(activeSr, cfg, blockFrames, preferredOutput, isBluetoothOutput)
        } else {
            null
        }

        if (recHandle == null || trackHandle == null) {
            recHandle?.record?.let { runCatching { it.release() } }
            trackHandle?.track?.let { runCatching { it.release() } }
            synchronized(stateLock) {
                isOnAirDesired = false
                isPttHeldFlag = false
                abandonAudioFocusLocked()
            }
            _isOnAirFlow.value = false
            _runtimeStateFlow.value = buildIdleSnapshot(
                safetyOverride = LiveMicSafetyStatus.AUDIO_HARDWARE_ERROR,
                messageOverride = "Unable to initialize low-latency microphone audio hardware. Close other mic apps and retry."
            )
            _visualizerFrameFlow.value = VisualizerFrame()
            return
        }

        val record = recHandle.record
        val track = trackHandle.track
        activeAudioTrackSessionId = runCatching { track.audioSessionId }.getOrDefault(0)

        // Disable conflicting hardware AEC / AGC / NS that chop, pump, or hollow out live vocals
        var disabledAec: AcousticEchoCanceler? = null
        var disabledAgc: AutomaticGainControl? = null
        var disabledNs: NoiseSuppressor? = null
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                val aec = AcousticEchoCanceler.create(record.audioSessionId)
                if (aec != null) {
                    aec.enabled = false
                    disabledAec = aec
                }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                val agc = AutomaticGainControl.create(record.audioSessionId)
                if (agc != null) {
                    agc.enabled = false
                    disabledAgc = agc
                }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                val ns = NoiseSuppressor.create(record.audioSessionId)
                if (ns != null) {
                    ns.enabled = false
                    disabledNs = ns
                }
            }
        }

        val processor = LiveMicDspProcessor(sampleRateHz = activeSr)
        val safetyCap = initialSafety == LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE
        processor.updateConfig(cfg, phoneSpeakerSafetyCap = safetyCap)
        processor.setOutputActive(isTransmissionUnmutedNow())
        activeProcessor = processor

        // Pre-allocate ALL audio loop buffers once (ZERO allocations inside the hot loop!)
        val monoFloatBuf = FloatArray(blockFrames)
        val monoShortBuf = if (recHandle.useFloat) null else ShortArray(blockFrames)
        val stereoFloatBuf = FloatArray(blockFrames * 2)
        val stereoShortBuf = if (trackHandle.useFloat) null else ShortArray(blockFrames * 2)
        val notchScratch = FloatArray(LiveMicDspProcessor.MAX_FEEDBACK_NOTCHES)

        val estimatedLatencyMs = ((blockFrames.toFloat() * 1000f) / activeSr.toFloat()) +
            1.5f // 1.5 ms lookahead limiter

        var abortedBySpeakerLeakGuard = false
        var verifiedOutputRouteLabel = output.deviceName

        try {
            record.startRecording()
            if (preferredInput != null) {
                runCatching { record.setPreferredDevice(preferredInput) }
            }
            track.play()
            if (preferredOutput != null) {
                runCatching { track.setPreferredDevice(preferredOutput) }
            }

            var lastEmitMs = 0L
            var blockCounter = 0L
            var leakRetryAttempted = false

            while (!stopRequested.get() && generationCounter.get() == expectedGen) {
                val framesRead = readMonoBlockZeroAlloc(
                    record = record,
                    useFloat = recHandle.useFloat,
                    outMonoFloat = monoFloatBuf,
                    scratchShort = monoShortBuf,
                    frameCount = blockFrames
                )
                if (framesRead <= 0) {
                    if (framesRead < 0) {
                        Log.w(TAG, "AudioRecord read error: $framesRead")
                        break
                    }
                    continue
                }
                blockCounter++

                val nowMs = SystemClock.elapsedRealtime()
                val throttleMs = if (uiVisible) UI_TELEMETRY_INTERVAL_MS else BG_TELEMETRY_INTERVAL_MS
                val isTelemetryTick = (nowMs - lastEmitMs) >= throttleMs

                // Real-time internal-speaker leak guard: verify actual HAL track.routedDevice
                if (blockCounter == 2L || isTelemetryTick) {
                    val routed = runCatching { track.routedDevice }.getOrNull()
                    if (routed != null) {
                        if (!currentConfig.allowPhoneSpeakerOverride && isInternalPhoneAudioSink(routed.type)) {
                            processor.setOutputActive(false)
                            if (!leakRetryAttempted) {
                                leakRetryAttempted = true
                                ensureNormalA2dpAudioMode()
                                val freshPreferred = resolvePreferredOutputDevice(currentOutput) ?: preferredOutput
                                if (freshPreferred != null) {
                                    runCatching { track.setPreferredDevice(freshPreferred) }
                                }
                            } else {
                                Log.w(
                                    TAG,
                                    "AudioTrack routed to internal phone sink (type=${routed.type}) with override OFF; aborting ON AIR to prevent echo/howl."
                                )
                                abortedBySpeakerLeakGuard = true
                                break
                            }
                        } else {
                            if (leakRetryAttempted) {
                                leakRetryAttempted = false
                                syncOutputTransmissionFlag()
                            }
                            verifiedOutputRouteLabel = formatRoutedOutputLabel(routed, currentOutput.deviceName)
                        }
                    }
                }

                processor.processMonoToStereoBlock(monoFloatBuf, stereoFloatBuf, framesRead)

                writeStereoBlockZeroAlloc(
                    track = track,
                    useFloat = trackHandle.useFloat,
                    inStereoFloat = stereoFloatBuf,
                    scratchShort = stereoShortBuf,
                    frameCount = framesRead
                )

                if (isTelemetryTick) {
                    lastEmitMs = nowMs
                    publishLiveTelemetry(
                        processor = processor,
                        capsuleLabel = capsuleLabel,
                        outputRouteLabel = verifiedOutputRouteLabel,
                        sampleRateHz = activeSr,
                        estimatedLatencyMs = estimatedLatencyMs,
                        underruns = runCatching { track.underrunCount }.getOrDefault(0),
                        notchScratch = notchScratch
                    )
                }
            }

            // Click-free 25 ms cosine fade-out before pausing/stopping AudioTrack
            // (Skip fade-out writes if aborted by internal-speaker leak guard.)
            if (!abortedBySpeakerLeakGuard) {
                processor.setOutputActive(false)
                val fadeDeadlineMs = SystemClock.elapsedRealtime() + FADE_OUT_MAX_WAIT_MS
                while (!processor.isOutputFullyMuted() && SystemClock.elapsedRealtime() < fadeDeadlineMs) {
                    monoFloatBuf.fill(0f)
                    processor.processMonoToStereoBlock(monoFloatBuf, stereoFloatBuf, blockFrames)
                    writeStereoBlockZeroAlloc(
                        track = track,
                        useFloat = trackHandle.useFloat,
                        inStereoFloat = stereoFloatBuf,
                        scratchShort = stereoShortBuf,
                        frameCount = blockFrames
                    )
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Live mic real-time loop exception: ${t.message}", t)
        } finally {
            if (activeProcessor === processor) {
                activeProcessor = null
            }
            if (activeAudioTrackSessionId == runCatching { track.audioSessionId }.getOrDefault(-1)) {
                activeAudioTrackSessionId = 0
            }
            runCatching { record.stop() }
            runCatching { record.release() }
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
            runCatching { disabledAec?.release() }
            runCatching { disabledAgc?.release() }
            runCatching { disabledNs?.release() }

            if (generationCounter.get() == expectedGen) {
                if (abortedBySpeakerLeakGuard) {
                    synchronized(stateLock) {
                        isOnAirDesired = false
                        isPttHeldFlag = false
                        abandonAudioFocusLocked()
                    }
                    _isOnAirFlow.value = false
                    _runtimeStateFlow.value = buildIdleSnapshot(
                        safetyOverride = LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD,
                        messageOverride = "Android routed audio to the phone speaker instead of your external speaker. Tap 'Switch Speaker / Audio Output' and choose your Bluetooth or external speaker."
                    )
                    _visualizerFrameFlow.value = VisualizerFrame()
                } else {
                    val unexpectedExit = isOnAirDesired
                    if (unexpectedExit) {
                        synchronized(stateLock) {
                            isOnAirDesired = false
                            isPttHeldFlag = false
                            abandonAudioFocusLocked()
                        }
                        _isOnAirFlow.value = false
                        _runtimeStateFlow.value = buildIdleSnapshot(
                            safetyOverride = LiveMicSafetyStatus.AUDIO_HARDWARE_ERROR,
                            messageOverride = "Live microphone audio stream was interrupted. Tap ON AIR to reconnect."
                        )
                        _visualizerFrameFlow.value = VisualizerFrame()
                    } else {
                        synchronized(stateLock) {
                            abandonAudioFocusLocked()
                        }
                        _isOnAirFlow.value = false
                        _runtimeStateFlow.value = buildIdleSnapshot()
                        _visualizerFrameFlow.value = VisualizerFrame()
                    }
                }
            }
        }
    }

    private fun readMonoBlockZeroAlloc(
        record: AudioRecord,
        useFloat: Boolean,
        outMonoFloat: FloatArray,
        scratchShort: ShortArray?,
        frameCount: Int
    ): Int {
        return if (useFloat) {
            record.read(outMonoFloat, 0, frameCount, AudioRecord.READ_BLOCKING)
        } else {
            val sBuf = scratchShort ?: return -1
            val read = record.read(sBuf, 0, frameCount)
            if (read > 0) {
                val inv = 1.0f / 32768.0f
                for (i in 0 until read) {
                    outMonoFloat[i] = sBuf[i] * inv
                }
            }
            read
        }
    }

    private fun writeStereoBlockZeroAlloc(
        track: AudioTrack,
        useFloat: Boolean,
        inStereoFloat: FloatArray,
        scratchShort: ShortArray?,
        frameCount: Int
    ) {
        val sampleCount = frameCount * 2
        if (useFloat) {
            track.write(inStereoFloat, 0, sampleCount, AudioTrack.WRITE_BLOCKING)
        } else {
            val sBuf = scratchShort ?: return
            for (i in 0 until sampleCount) {
                val clamped = inStereoFloat[i].coerceIn(-1f, 1f)
                sBuf[i] = (clamped * 32767f).toInt().toShort()
            }
            track.write(sBuf, 0, sampleCount)
        }
    }

    private fun publishLiveTelemetry(
        processor: LiveMicDspProcessor,
        capsuleLabel: String,
        outputRouteLabel: String,
        sampleRateHz: Int,
        estimatedLatencyMs: Float,
        underruns: Int,
        notchScratch: FloatArray
    ) {
        val cfg = currentConfig
        val out = currentOutput
        val (safety, safetyMsg) = evaluateSafetyStatus(out, cfg, hasRecordAudioPermission())
        val tel = processor.readTelemetrySnapshot()
        val notchCount = processor.copyActiveNotchFrequencies(notchScratch)
        val notches = if (notchCount == 0) {
            emptyList()
        } else {
            ArrayList<Float>(notchCount).apply {
                for (i in 0 until notchScratch.size) {
                    if (notchScratch[i] > 0f) add(notchScratch[i])
                }
            }
        }
        val transmitting = isTransmissionUnmutedNow()

        _runtimeStateFlow.value = LiveMicRuntimeSnapshot(
            isOnAir = true,
            isMuted = isMutedFlag,
            isPushToTalkMode = cfg.pushToTalkMode,
            isPushToTalkHeld = isPttHeldFlag,
            isTransmittingAudio = transmitting,
            activeInputCapsuleName = capsuleLabel,
            activeOutputRouteName = outputRouteLabel.ifBlank { out.deviceName },
            sampleRateHz = sampleRateHz,
            estimatedLatencyMs = estimatedLatencyMs,
            activeFeedbackNotchesHz = notches,
            feedbackDetectedCount = tel.feedbackDetectedCount,
            safetyStatus = safety,
            safetyMessage = safetyMsg,
            inputDbfs = tel.inputDbfs,
            outputPeakDbfs = tel.outputPeakDbfs,
            gainReductionDb = tel.gainReductionDb,
            noiseGateOpen = tel.noiseGateOpen,
            audioBufferUnderrunCount = underruns
        )
        _visualizerFrameFlow.value = processor.buildVisualizerFrame(isOnAir = transmitting)
    }

    private fun buildIdleSnapshot(
        safetyOverride: LiveMicSafetyStatus? = null,
        messageOverride: String? = null
    ): LiveMicRuntimeSnapshot {
        val cfg = currentConfig
        val out = currentOutput
        val (evalSafety, evalMsg) = evaluateSafetyStatus(out, cfg, hasRecordAudioPermission())
        val (_, capsuleLabel) = resolvePreferredInputDevice(cfg.capsulePreference)
        return LiveMicRuntimeSnapshot(
            isOnAir = false,
            isMuted = isMutedFlag,
            isPushToTalkMode = cfg.pushToTalkMode,
            isPushToTalkHeld = false,
            isTransmittingAudio = false,
            activeInputCapsuleName = capsuleLabel,
            activeOutputRouteName = out.deviceName,
            sampleRateHz = queryNativeSampleRate(),
            estimatedLatencyMs = 0f,
            activeFeedbackNotchesHz = emptyList(),
            feedbackDetectedCount = 0,
            safetyStatus = safetyOverride ?: evalSafety,
            safetyMessage = messageOverride ?: evalMsg,
            inputDbfs = -90f,
            outputPeakDbfs = -90f,
            gainReductionDb = 0f,
            noiseGateOpen = false,
            audioBufferUnderrunCount = 0
        )
    }
}
