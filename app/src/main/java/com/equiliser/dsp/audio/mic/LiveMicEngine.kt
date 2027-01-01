package com.equiliser.dsp.audio.mic

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
import com.equiliser.dsp.model.LiveMicMusicDuckMode
import com.equiliser.dsp.model.LiveMicPresetId
import com.equiliser.dsp.model.StudioRecorderSource
import com.equiliser.dsp.model.VisualizerFrame
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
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

enum class LiveMicHudMode {
    HIDDEN,
    MIC_ON,
    MIC_OFF
}

data class LiveMicHudEvent(
    val mode: LiveMicHudMode = LiveMicHudMode.HIDDEN,
    val eventId: Long = 0L,
    val triggerSource: String = "ui",
    val venueLabel: String = LiveMicAiAdaptiveEngine.VENUE_HOME_SPEAKER,
    val outputRouteLabel: String = "",
    val echoShieldActive: Boolean = true,
    val isRecording: Boolean = false,
    val divineBedActive: Boolean = false
)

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
    val audioBufferUnderrunCount: Int = 0,
    val aiDetectedVenue: String = LiveMicAiAdaptiveEngine.VENUE_HOME_SPEAKER,
    val aiVoiceProfile: String = LiveMicAiAdaptiveEngine.VOICE_BALANCED,
    val echoSuppressionDb: Float = 0f,
    val estimatedEchoDelayMs: Float = 0f,
    val whisperBoostActiveDb: Float = 0f,
    val isSpeechDetected: Boolean = false,
    val isMusicDuckedOrPaused: Boolean = false,
    val isPocketModeActive: Boolean = false,
    val isStandbyArmed: Boolean = false,
    val sessionUptimeSec: Long = 0L,
    val crowdSuppressionDb: Float = 0f,
    val captureToRenderLatencyMs: Float = 0f,
    val droppedStaleBlocks: Long = 0L,
    val stageCaptureMs: Float = 0f,
    val stageAecMs: Float = 0f,
    val stageIsolatorMs: Float = 0f,
    val stageDspMs: Float = 0f,
    val stageWriteMs: Float = 0f,
    val erleDb: Float = 0f
)

enum class LiveMicDeviceRoleBadge {
    SPEAKER,
    EARPHONE_TWS,
    HEADPHONES,
    PHONE_MIC,
    PHONE_SPEAKER,
    AUX_WIRED,
    USB_AUDIO,
    HDMI_AUDIO
}

data class LiveMicAudioDeviceOption(
    val deviceKey: String,
    val deviceId: Int,
    val displayName: String,
    val subtitle: String,
    val rawType: Int,
    val badge: LiveMicDeviceRoleBadge,
    val isInternal: Boolean,
    val isBluetooth: Boolean,
    val isSelected: Boolean,
    val isActiveRouted: Boolean
)

data class PocketRoutingStatus(
    val inputDeviceLabel: String = "Built-in Phone Mic",
    val btSpeakerLabel: String? = null,
    val hasExternalMic: Boolean = false,
    val isReady: Boolean = false,
    val hasBluetoothTwsEarphone: Boolean = false,
    val detectedEarphoneLabel: String? = null,
    val outputSpeakerLabel: String? = null
)

/**
 * Pure, testable speech-triggered background music auto-pause / auto-duck timing state machine.
 */
class LiveMicMusicDuckStateMachine {
    private var duckActive: Boolean = false
    private var lastTriggerMs: Long = 0L

    fun reset() {
        duckActive = false
        lastTriggerMs = 0L
    }

    fun pulseMicOn(nowMs: Long) {
        duckActive = true
        lastTriggerMs = nowMs
    }

    /**
     * Evaluates whether background music should currently be paused/ducked.
     * Returns true while user is speaking (or within [resumeDelayMs] of silence after speaking);
     * immediately returns false when mic stops transmitting or mode is OFF.
     */
    fun evaluate(
        nowMs: Long,
        mode: LiveMicMusicDuckMode,
        mixWithBackgroundMusic: Boolean,
        isTransmitting: Boolean,
        isSpeechDetected: Boolean,
        resumeDelayMs: Long
    ): Boolean {
        if (!mixWithBackgroundMusic || mode == LiveMicMusicDuckMode.OFF || !isTransmitting) {
            duckActive = false
            return false
        }
        val clampedDelay = resumeDelayMs.coerceIn(600L, 4000L)
        if (isSpeechDetected) {
            duckActive = true
            lastTriggerMs = nowMs
            return true
        }
        if (duckActive && (nowMs - lastTriggerMs) < clampedDelay) {
            return true
        }
        duckActive = false
        return false
    }
}

/**
 * Low-latency real-time AudioRecord -> [LiveMicDspProcessor] -> AudioTrack live microphone engine.
 *
 * Key Routing & Safety Guarantees:
 * - Keeps [AudioManager.MODE_NORMAL] and NEVER enables Bluetooth SCO so Bluetooth speakers remain
 *   in full-bandwidth 48 kHz Stereo A2DP / LDAC / aptX.
 * - Explicitly pins `AudioDeviceInfo.TYPE_BUILTIN_MIC` (or wired/USB earphone mic in Pocket Mode)
 *   via `AudioRecord.setPreferredDevice(...)` so Android never hijacks input to a muffled BT HFP mic.
 * - Shrinks `AudioTrack` active buffer frames + drains stale capture buffers + enforces a real-time
 *   playback-head latency watchdog so voice latency stays ultra-low with zero drift over 5+ hours.
 * - Executes 100% zero-allocation audio processing on `Process.THREAD_PRIORITY_URGENT_AUDIO` with
 *   generation counters, ultra-low-power muted standby, Partial WakeLock, and a click-free 25 ms fade.
 */
class LiveMicEngine(
    context: Context
) {
    companion object {
        private const val TAG = "LiveMicEngine"
        private const val UI_TELEMETRY_INTERVAL_MS = 33L   // ~30 Hz smooth UI meters (halves battery draw)
        private const val BG_TELEMETRY_INTERVAL_MS = 300L  // ~3.3 Hz in background
        private const val BATTERY_SAVER_BG_TELEMETRY_MS = 1500L // ultra-low power in screen-off marathon saver
        private const val FADE_OUT_MAX_WAIT_MS = 55L
        private const val WAKE_LOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L // 6 hours per acquire (auto-renewed every 3h)
        private const val WAKE_LOCK_RENEW_INTERVAL_MS = 3L * 60L * 60L * 1000L
        private const val MAX_TRANSIENT_RECONNECTS = 3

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
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val generationCounter = AtomicLong(0L)
    private val hudEventCounter = AtomicLong(0L)
    private val stopRequested = AtomicBoolean(false)
    private val stateLock = Any()

    @Volatile
    private var currentConfig: LiveMicConfig = LiveMicConfig().sanitized()

    @Volatile
    private var currentOutput: ConnectedAudioOutput = ConnectedAudioOutput()

    @Volatile
    private var uiVisible: Boolean = true

    @Volatile
    private var screenInteractive: Boolean = true

    @Volatile
    private var isOnAirDesired: Boolean = false

    @Volatile
    private var isMutedFlag: Boolean = false

    @Volatile
    private var isPttHeldFlag: Boolean = false

    @Volatile
    private var activeProcessor: LiveMicDspProcessor? = null

    @Volatile
    private var sessionStartElapsedMs: Long = 0L

    @Volatile
    private var transientReconnectAttempts: Int = 0

    @Volatile
    var activeAudioTrackSessionId: Int = 0
        private set

    private var audioThread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var currentAudioFocusRequest: AudioFocusRequest? = null
    private var currentFocusMode: Int = AudioManager.AUDIOFOCUS_NONE
    private val musicDuckStateMachine = LiveMicMusicDuckStateMachine()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val aiProfileStore = LiveMicAiProfileStore(File(appContext.filesDir, "profiles")).also {
        it.loadFromDisk()
    }
    private val aiProfileIoExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "EquiliserLiveMicAiIo").apply { isDaemon = true }
    }
    @Volatile
    private var postDspFrameTap: LiveMicPostDspFrameTap? = null
    @Volatile
    private var hardwareButtonControllerRef: LiveMicHardwareButtonController? = null
    @Volatile
    private var pendingCalibrationStart: Boolean = false
    @Volatile
    private var stopOnAirAfterCalibration: Boolean = false
    @Volatile
    private var pendingEchoTestStart: Boolean = false
    @Volatile
    private var bedTestSoloUntilElapsedMs: Long = 0L
    @Volatile
    private var deviceCallbackRegistered: Boolean = false
    @Volatile
    private var lastDeviceHotplugRestartMs: Long = 0L

    // Real-time zero-alloc per-stage latency tracker & >80 ms stale-buffer drop controller
    val latencyController: LiveMicLatencyController = LiveMicLatencyController()

    // Standalone Divine Bed playback worker (so Divine Bed plays audibly even while OFF AIR or on phone speaker)
    private val bedOnlyLock = Any()
    private val bedOnlyStopRequested = AtomicBoolean(false)
    private val bedOnlyGenCounter = AtomicLong(0L)
    private var bedOnlyThread: Thread? = null
    @Volatile
    private var bedOnlyTestMode: Boolean = false
    @Volatile
    private var bedOnlyTestEndMs: Long = 0L
    private var standaloneEchoTestThread: Thread? = null

    // Part 2 Engines: Zero-GC Divine & Stage Background Bed + Lock-Free Studio Voice Recorder
    val divineBedEngine: LiveMicDivineBedEngine = LiveMicDivineBedEngine(sampleRateHz = queryNativeSampleRate())
    val studioRecorder: LiveMicStudioRecorder = LiveMicStudioRecorder(appContext, sampleRateHz = queryNativeSampleRate())

    // Pre-allocated zero-GC recorder frame taps wired into LiveMicDspProcessor
    private val internalCompositeFrameTap = LiveMicPostDspFrameTap { interleavedStereo, frameCount, sampleRateHz ->
        postDspFrameTap?.onPostDspStereoFrame(interleavedStereo, frameCount, sampleRateHz)
        if (studioRecorder.isRecording) {
            val cfg = currentConfig
            val includeBed = cfg.studioRecorderSource == StudioRecorderSource.VOICE_PLUS_DIVINE_BED ||
                cfg.divineBedIncludeInRecording
            if (includeBed) {
                val speech = activeProcessor?.isHumanSpeech == true
                studioRecorder.pushStereoFramesFromAudioThread(interleavedStereo, frameCount, speech)
            }
        }
    }

    private val internalVoiceOnlyFrameTap = LiveMicPostDspFrameTap { interleavedStereo, frameCount, _ ->
        if (studioRecorder.isRecording) {
            val cfg = currentConfig
            val includeBed = cfg.studioRecorderSource == StudioRecorderSource.VOICE_PLUS_DIVINE_BED ||
                cfg.divineBedIncludeInRecording
            if (!includeBed) {
                val speech = activeProcessor?.isHumanSpeech == true
                studioRecorder.pushStereoFramesFromAudioThread(interleavedStereo, frameCount, speech)
            }
        }
    }

    private val hotplugDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            handleHotplugRouteChange(addedDevices)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            handleHotplugRouteChange(removedDevices)
        }
    }

    private fun handleHotplugRouteChange(devices: Array<out AudioDeviceInfo>?) {
        if (devices.isNullOrEmpty()) return
        val relevant = devices.any { dev ->
            dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                dev.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                dev.type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
                dev.type == AudioDeviceInfo.TYPE_LINE_DIGITAL ||
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET) ||
                OutputRoutePresetResolver.isBluetoothMediaOutputType(dev.type)
        }
        if (!relevant) return
        refreshConnectedAudioDevices()
        if (!isOnAirDesired) {
            _runtimeStateFlow.value = buildIdleSnapshot()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastDeviceHotplugRestartMs < 500L) return
        lastDeviceHotplugRestartMs = now
        // Re-pin earphone mic + speaker dynamically without killing the live session
        val restartThread = Thread(
            {
                runCatching { Thread.sleep(220L) }
                if (isOnAirDesired) {
                    restartLivePipeline()
                }
            },
            "LiveMicHotplugRepin"
        )
        restartThread.isDaemon = true
        restartThread.start()
    }

    private fun registerHotplugCallbackLocked() {
        if (deviceCallbackRegistered) return
        runCatching {
            audioManager.registerAudioDeviceCallback(hotplugDeviceCallback, mainHandler)
            deviceCallbackRegistered = true
        }
    }

    private fun unregisterHotplugCallbackLocked() {
        if (!deviceCallbackRegistered) return
        runCatching {
            audioManager.unregisterAudioDeviceCallback(hotplugDeviceCallback)
        }
        deviceCallbackRegistered = false
    }

    private fun safeDeviceAddressLower(device: AudioDeviceInfo): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { device.address?.trim()?.lowercase().orEmpty() }.getOrDefault("")
        } else {
            ""
        }

    private fun cleanDeviceProductName(device: AudioDeviceInfo): String {
        val raw = runCatching { device.productName?.toString()?.trim().orEmpty() }.getOrDefault("")
        return if (raw.isNotBlank() && !raw.equals(Build.MODEL, ignoreCase = true)) raw else ""
    }

    private fun buildDeviceKey(device: AudioDeviceInfo): String {
        val addr = safeDeviceAddressLower(device)
        val prod = cleanDeviceProductName(device).lowercase()
        val idPart = when {
            addr.isNotBlank() -> addr
            prod.isNotBlank() -> prod
            else -> "id${device.id}"
        }
        return "${device.type}:$idPart"
    }

    private fun isBluetoothInputType(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    private fun classifyInputBadge(device: AudioDeviceInfo): LiveMicDeviceRoleBadge {
        return when {
            device.type == AudioDeviceInfo.TYPE_BUILTIN_MIC -> LiveMicDeviceRoleBadge.PHONE_MIC
            isBluetoothInputType(device.type) -> LiveMicDeviceRoleBadge.EARPHONE_TWS
            device.type == AudioDeviceInfo.TYPE_USB_HEADSET || device.type == AudioDeviceInfo.TYPE_USB_DEVICE ->
                LiveMicDeviceRoleBadge.USB_AUDIO
            else -> LiveMicDeviceRoleBadge.AUX_WIRED
        }
    }

    private fun classifyOutputBadge(device: AudioDeviceInfo): LiveMicDeviceRoleBadge {
        val prod = cleanDeviceProductName(device)
        return when {
            isInternalPhoneAudioSink(device.type) -> LiveMicDeviceRoleBadge.PHONE_SPEAKER
            device.type == OutputRoutePresetResolver.TYPE_HDMI ||
                device.type == OutputRoutePresetResolver.TYPE_HDMI_ARC ||
                device.type == OutputRoutePresetResolver.TYPE_HDMI_EARC -> LiveMicDeviceRoleBadge.HDMI_AUDIO
            OutputRoutePresetResolver.isLikelyEarphoneOrHeadset(device.type, prod) -> {
                if (device.type == OutputRoutePresetResolver.TYPE_WIRED_HEADPHONES) {
                    LiveMicDeviceRoleBadge.HEADPHONES
                } else {
                    LiveMicDeviceRoleBadge.EARPHONE_TWS
                }
            }
            OutputRoutePresetResolver.isBluetoothMediaOutputType(device.type) -> LiveMicDeviceRoleBadge.SPEAKER
            device.type == OutputRoutePresetResolver.TYPE_USB_DEVICE ||
                device.type == OutputRoutePresetResolver.TYPE_USB_ACCESSORY ||
                device.type == OutputRoutePresetResolver.TYPE_USB_HEADSET -> LiveMicDeviceRoleBadge.USB_AUDIO
            device.type == OutputRoutePresetResolver.TYPE_LINE_ANALOG ||
                device.type == OutputRoutePresetResolver.TYPE_LINE_DIGITAL -> LiveMicDeviceRoleBadge.AUX_WIRED
            else -> LiveMicDeviceRoleBadge.SPEAKER
        }
    }

    private fun formatInputOptionNameAndSubtitle(device: AudioDeviceInfo): Pair<String, String> {
        val addr = safeDeviceAddressLower(device)
        val prod = cleanDeviceProductName(device)
        return when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> when {
                addr.contains("bottom") -> "Phone Bottom Mic" to "Built-in Primary Capsule"
                addr.contains("top") -> "Phone Top Mic" to "Built-in Secondary Capsule"
                addr.contains("back") || addr.contains("rear") -> "Phone Rear Mic" to "Built-in Rear Capsule"
                else -> "Built-in Phone Mic" to "Phone Internal Microphone"
            }
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> {
                val title = if (prod.isNotBlank()) prod else "Wired Earphone Mic"
                title to "3.5mm Earphone / Headset Mic"
            }
            AudioDeviceInfo.TYPE_LINE_ANALOG -> {
                val title = if (prod.isNotBlank()) prod else "AUX / Line-In Mic"
                title to "3.5mm External Line Mic"
            }
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> {
                val title = if (prod.isNotBlank()) prod else "USB-C Earphone / Mic"
                title to "USB Digital Microphone"
            }
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                val title = if (prod.isNotBlank()) prod else "Bluetooth Earphone / TWS Mic"
                title to "Bluetooth Earphone / TWS Mic (best with Wired/AUX speaker)"
            }
            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device.type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    val title = if (prod.isNotBlank()) prod else "BLE Earphone / TWS Mic"
                    title to "LE Audio Bluetooth Earphone Mic"
                } else {
                    (prod.ifBlank { "External Mic" }) to "External Audio Input"
                }
            }
        }
    }

    private fun formatOutputOptionNameAndSubtitle(device: AudioDeviceInfo): Pair<String, String> {
        val prod = cleanDeviceProductName(device)
        val isEarphone = OutputRoutePresetResolver.isLikelyEarphoneOrHeadset(device.type, prod)
        val isBt = OutputRoutePresetResolver.isBluetoothMediaOutputType(device.type)
        return when {
            isInternalPhoneAudioSink(device.type) ->
                "Built-in Phone Speaker" to "Internal Speaker (Guarded against feedback)"
            isBt && isEarphone -> {
                val title = if (prod.isNotBlank()) prod else "Bluetooth Earphone / TWS"
                title to "Detected as Bluetooth Earphone / TWS (tap to use as output)"
            }
            isBt -> {
                val title = if (prod.isNotBlank()) prod else "Bluetooth Speaker"
                title to "Bluetooth A2DP Stereo Speaker"
            }
            device.type == OutputRoutePresetResolver.TYPE_HDMI ||
                device.type == OutputRoutePresetResolver.TYPE_HDMI_ARC ||
                device.type == OutputRoutePresetResolver.TYPE_HDMI_EARC -> {
                val title = if (prod.isNotBlank()) prod else "HDMI / TV Speaker"
                title to "HDMI / eARC External Speaker"
            }
            device.type == OutputRoutePresetResolver.TYPE_USB_DEVICE ||
                device.type == OutputRoutePresetResolver.TYPE_USB_ACCESSORY -> {
                val title = if (prod.isNotBlank()) prod else "USB-C DAC / Speaker"
                title to "USB External Audio Output"
            }
            device.type == OutputRoutePresetResolver.TYPE_USB_HEADSET -> {
                val title = if (prod.isNotBlank()) prod else "USB-C Earphone / Headset"
                title to "USB-C Audio Output"
            }
            device.type == OutputRoutePresetResolver.TYPE_LINE_ANALOG ||
                device.type == OutputRoutePresetResolver.TYPE_LINE_DIGITAL -> {
                val title = if (prod.isNotBlank()) prod else "AUX / Line-Out Speaker"
                title to "3.5mm / Line-Out External Speaker"
            }
            device.type == OutputRoutePresetResolver.TYPE_WIRED_HEADSET -> {
                val title = if (prod.isNotBlank()) prod else "Wired Earphone / AUX"
                title to "3.5mm Headset / AUX Output"
            }
            device.type == OutputRoutePresetResolver.TYPE_WIRED_HEADPHONES -> {
                val title = if (prod.isNotBlank()) prod else "Wired Headphones / AUX Speaker"
                title to "3.5mm AUX / Headphone Output"
            }
            else -> (prod.ifBlank { "External Speaker" }) to "External Audio Output"
        }
    }

    private fun isSelectableInputDevice(device: AudioDeviceInfo): Boolean {
        return device.type == AudioDeviceInfo.TYPE_BUILTIN_MIC ||
            device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            device.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            device.type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
            isBluetoothInputType(device.type)
    }

    fun refreshConnectedAudioDevices() {
        val cfg = currentConfig
        val selectedInKey = cfg.preferredInputDeviceKey
        val selectedOutKey = cfg.preferredOutputDeviceKey

        val rawInputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS) }.getOrNull().orEmpty()
        val (resolvedIn, _) = resolvePreferredInputDevice(
            preference = cfg.capsulePreference,
            pocketMode = cfg.pocketEarphoneToBtSpeakerEnabled,
            preferredInputDeviceKey = selectedInKey
        )
        val activeInKey = resolvedIn?.let { buildDeviceKey(it) }.orEmpty()

        val seenInKeys = HashSet<String>()
        val inputOptions = ArrayList<LiveMicAudioDeviceOption>()
        for (dev in rawInputs) {
            if (!isSelectableInputDevice(dev)) continue
            val key = buildDeviceKey(dev)
            if (!seenInKeys.add(key)) continue
            val (name, sub) = formatInputOptionNameAndSubtitle(dev)
            inputOptions.add(
                LiveMicAudioDeviceOption(
                    deviceKey = key,
                    deviceId = dev.id,
                    displayName = name,
                    subtitle = sub,
                    rawType = dev.type,
                    badge = classifyInputBadge(dev),
                    isInternal = dev.type == AudioDeviceInfo.TYPE_BUILTIN_MIC,
                    isBluetooth = isBluetoothInputType(dev.type),
                    isSelected = selectedInKey.isNotBlank() && selectedInKey == key,
                    isActiveRouted = activeInKey.isNotBlank() && activeInKey == key
                )
            )
        }
        // Sort: external earphone/TWS/wired/USB mics first, then built-in phone mics
        inputOptions.sortWith(
            compareBy<LiveMicAudioDeviceOption> { it.isInternal }
                .thenBy { it.isBluetooth }
                .thenBy { it.displayName.lowercase() }
        )

        val rawOutputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
        val effectiveOut = resolveEffectiveOutputForSafety(currentOutput, cfg)
        val resolvedOut = resolvePreferredOutputDevice(effectiveOut, cfg)
        val activeOutKey = resolvedOut?.let { buildDeviceKey(it) }.orEmpty()

        val seenOutKeys = HashSet<String>()
        val outputOptions = ArrayList<LiveMicAudioDeviceOption>()
        for (dev in rawOutputs) {
            if (!OutputRoutePresetResolver.isExternalMediaOutputType(dev.type)) continue
            val key = buildDeviceKey(dev)
            if (!seenOutKeys.add(key)) continue
            val (name, sub) = formatOutputOptionNameAndSubtitle(dev)
            val badge = classifyOutputBadge(dev)
            outputOptions.add(
                LiveMicAudioDeviceOption(
                    deviceKey = key,
                    deviceId = dev.id,
                    displayName = name,
                    subtitle = sub,
                    rawType = dev.type,
                    badge = badge,
                    isInternal = false,
                    isBluetooth = OutputRoutePresetResolver.isBluetoothMediaOutputType(dev.type),
                    isSelected = selectedOutKey.isNotBlank() && selectedOutKey == key,
                    isActiveRouted = activeOutKey.isNotBlank() && activeOutKey == key
                )
            )
        }
        // Sort: actual external speakers (SPEAKER, AUX, USB, HDMI) first, then headphones/earphones/TWS
        outputOptions.sortWith(
            compareBy<LiveMicAudioDeviceOption> {
                it.badge == LiveMicDeviceRoleBadge.EARPHONE_TWS || it.badge == LiveMicDeviceRoleBadge.HEADPHONES
            }.thenBy { !it.isBluetooth }
                .thenBy { it.displayName.lowercase() }
        )

        _availableInputDevicesFlow.value = inputOptions
        _availableOutputDevicesFlow.value = outputOptions
    }

    /**
     * Live inspection of Earphone/Mic & Speaker routing readiness (accurately distinguishes
     * Bluetooth TWS Earphones from External Speakers and honors user manual device selection).
     */
    fun inspectPocketRoutingStatus(): PocketRoutingStatus {
        val cfg = currentConfig
        val (inDev, inLabel) = resolvePreferredInputDevice(
            preference = if (cfg.pocketEarphoneToBtSpeakerEnabled) {
                LiveMicCapsulePreference.WIRED_EXTERNAL_MIC
            } else {
                cfg.capsulePreference
            },
            pocketMode = cfg.pocketEarphoneToBtSpeakerEnabled,
            preferredInputDeviceKey = cfg.preferredInputDeviceKey
        )
        val hasExternalMic = inDev != null && inDev.type != AudioDeviceInfo.TYPE_BUILTIN_MIC

        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull().orEmpty()
        val inputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        }.getOrNull().orEmpty()

        val btTwsDev = outputs.firstOrNull { dev ->
            OutputRoutePresetResolver.isBluetoothMediaOutputType(dev.type) &&
                OutputRoutePresetResolver.isLikelyEarphoneOrHeadset(dev.type, cleanDeviceProductName(dev))
        } ?: inputs.firstOrNull { isBluetoothInputType(it.type) }
        val hasBtTws = btTwsDev != null
        val twsLabel = btTwsDev?.let { cleanDeviceProductName(it).ifBlank { "Bluetooth TWS" } }

        val manualOut = findOutputDeviceByKey(cfg.preferredOutputDeviceKey)
        val speakerSink = manualOut ?: findBestExternalSpeakerSink(preferBluetooth = true)
        val speakerLabel = speakerSink?.let { sink ->
            val (name, _) = formatOutputOptionNameAndSubtitle(sink)
            name
        }

        val effectiveEarphoneLabel = when {
            hasExternalMic -> inLabel
            twsLabel != null -> twsLabel
            else -> null
        }

        return PocketRoutingStatus(
            inputDeviceLabel = inLabel,
            btSpeakerLabel = speakerLabel,
            hasExternalMic = hasExternalMic,
            isReady = hasExternalMic && speakerSink != null,
            hasBluetoothTwsEarphone = hasBtTws,
            detectedEarphoneLabel = effectiveEarphoneLabel,
            outputSpeakerLabel = speakerLabel
        )
    }

    private val _isOnAirFlow = MutableStateFlow(false)
    val isOnAirFlow: StateFlow<Boolean> = _isOnAirFlow.asStateFlow()

    val isOnAirActive: Boolean
        get() = isOnAirDesired || _isOnAirFlow.value

    val isMuted: Boolean
        get() = isMutedFlag

    val activeConfig: LiveMicConfig
        get() = currentConfig

    private val _availableInputDevicesFlow = MutableStateFlow<List<LiveMicAudioDeviceOption>>(emptyList())
    val availableInputDevicesFlow: StateFlow<List<LiveMicAudioDeviceOption>> = _availableInputDevicesFlow.asStateFlow()

    private val _availableOutputDevicesFlow = MutableStateFlow<List<LiveMicAudioDeviceOption>>(emptyList())
    val availableOutputDevicesFlow: StateFlow<List<LiveMicAudioDeviceOption>> = _availableOutputDevicesFlow.asStateFlow()

    private val _runtimeStateFlow = MutableStateFlow(buildIdleSnapshot())
    val runtimeStateFlow: StateFlow<LiveMicRuntimeSnapshot> = _runtimeStateFlow.asStateFlow()
    val runtimeFlow: StateFlow<LiveMicRuntimeSnapshot>
        get() = runtimeStateFlow

    private val _visualizerFrameFlow = MutableStateFlow(VisualizerFrame())
    val visualizerFrameFlow: StateFlow<VisualizerFrame> = _visualizerFrameFlow.asStateFlow()

    private val _liveMicHudEventFlow = MutableStateFlow(LiveMicHudEvent())
    val liveMicHudEventFlow: StateFlow<LiveMicHudEvent> = _liveMicHudEventFlow.asStateFlow()

    private val _aiTelemetryFlow = MutableStateFlow(LiveMicAiTelemetrySnapshot())
    val aiTelemetryFlow: StateFlow<LiveMicAiTelemetrySnapshot> = _aiTelemetryFlow.asStateFlow()

    private val _vadStateFlow = MutableStateFlow(LiveMicVadState.SILENCE)
    val vadStateFlow: StateFlow<LiveMicVadState> = _vadStateFlow.asStateFlow()

    private val _divineBedStateFlow = MutableStateFlow(DivineBedRuntimeState())
    val divineBedStateFlow: StateFlow<DivineBedRuntimeState> = _divineBedStateFlow.asStateFlow()

    private val _calibrationStateFlow = MutableStateFlow(RoomCalibrationState())
    val calibrationStateFlow: StateFlow<RoomCalibrationState> = _calibrationStateFlow.asStateFlow()

    private val _echoTestStateFlow = MutableStateFlow(EchoTestState())
    val echoTestStateFlow: StateFlow<EchoTestState> = _echoTestStateFlow.asStateFlow()

    init {
        refreshConnectedAudioDevices()
        syncPart2EnginesFromConfig(currentConfig)
    }

    /**
     * Links the active service [LiveMicHardwareButtonController] so lock-screen activity key events,
     * standby silent PCM heartbeat, volume button mode, and haptic feedback share one debounced owner.
     */
    fun attachHardwareButtonController(controller: LiveMicHardwareButtonController?) {
        hardwareButtonControllerRef = controller
        controller?.volumeButtonMode = currentConfig.volumeButtonMode
        syncStandbyHeartbeatState()
    }

    /**
     * Shared 280 ms debounced volume key entry point invoked from `LockScreenMicActivity.dispatchKeyEvent`.
     */
    fun handleLockScreenVolumeKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        val controller = hardwareButtonControllerRef ?: return false
        return controller.handleActivityKeyEvent(keyCode, action, repeatCount, nowMs)
    }

    private fun syncStandbyHeartbeatState() {
        val standbyMuted = isOnAirDesired &&
            isMutedFlag &&
            currentConfig.hardwareButtonControlEnabled &&
            !divineBedEngine.isAudiblyActive()
        hardwareButtonControllerRef?.setStandbyMutedState(standbyMuted)
    }

    private fun syncPart2EnginesFromConfig(cfg: LiveMicConfig) {
        val isTestingBed = bedOnlyTestMode ||
            (bedTestSoloUntilElapsedMs > SystemClock.elapsedRealtime())
        if (!isTestingBed) {
            divineBedEngine.enabled = cfg.divineBedEnabled
            divineBedEngine.volumePercent = cfg.divineBedVolumePercent
            divineBedEngine.bypassDuckingForTest = false
        }
        divineBedEngine.preset = cfg.divineBedPreset
        divineBedEngine.scale = cfg.divineBedScale
        divineBedEngine.autoDuckDepthDb = cfg.divineBedAutoDuckDepthDb

        studioRecorder.preferredFormat = cfg.studioRecorderFormat
        studioRecorder.preferredSource = cfg.studioRecorderSource
        studioRecorder.vadSilenceSkipEnabled = cfg.studioRecorderVadSilenceSkip
        studioRecorder.retentionPolicy = cfg.studioRecorderRetention

        hardwareButtonControllerRef?.volumeButtonMode = cfg.volumeButtonMode

        val curBed = _divineBedStateFlow.value
        _divineBedStateFlow.value = curBed.copy(
            enabled = cfg.divineBedEnabled,
            preset = cfg.divineBedPreset,
            scale = cfg.divineBedScale,
            volumePercent = cfg.divineBedVolumePercent,
            autoDuckDepthDb = cfg.divineBedAutoDuckDepthDb,
            customTrackLoaded = divineBedEngine.hasCustomTrackLoaded(),
            customTrackName = divineBedEngine.currentCustomTrackName().ifBlank { cfg.divineBedCustomTrackName },
            isBedTestRunning = isTestingBed
        )
        syncStandaloneDivineBedPlayback()
    }

    /**
     * Decodes a SAF-picked local audio file into a seamless crossfaded stereo loop buffer off the
     * real-time audio thread and swaps it atomically into [divineBedEngine].
     */
    suspend fun loadCustomDivineBedTrack(uri: Uri, displayName: String): Result<DecodedStereoLoopBuffer> {
        _divineBedStateFlow.value = _divineBedStateFlow.value.copy(
            customTrackLoading = true,
            customTrackError = null
        )
        val result = divineBedEngine.loadCustomLocalTrack(appContext, uri, displayName)
        result.onSuccess { decoded ->
            _divineBedStateFlow.value = _divineBedStateFlow.value.copy(
                customTrackLoaded = true,
                customTrackName = decoded.displayName,
                customTrackLoading = false,
                customTrackError = null
            )
        }.onFailure { err ->
            _divineBedStateFlow.value = _divineBedStateFlow.value.copy(
                customTrackLoading = false,
                customTrackError = err.message ?: "Unable to decode selected audio file"
            )
        }
        return result
    }

    /**
     * Starts Studio Background Voice Recording capturing the live post-DSP stream (Voice Only or
     * Voice + Divine Bed) through the lock-free SPSC ring buffer.
     */
    fun startStudioRecording(): Boolean {
        val cfg = currentConfig
        val snap = _runtimeStateFlow.value
        val speakerTag = snap.activeOutputRouteName.ifBlank {
            resolveEffectiveOutputForSafety(currentOutput, cfg).deviceName
        }
        val modeTag = LiveMicPresetId.fromId(cfg.activePresetId).title
        val includeBed = cfg.studioRecorderSource == StudioRecorderSource.VOICE_PLUS_DIVINE_BED ||
            cfg.divineBedIncludeInRecording
        val started = studioRecorder.startRecording(
            speakerTag = speakerTag,
            modeTag = modeTag,
            format = cfg.studioRecorderFormat,
            source = cfg.studioRecorderSource,
            vadSilenceSkip = cfg.studioRecorderVadSilenceSkip,
            retention = cfg.studioRecorderRetention,
            includesDivineBed = includeBed
        )
        if (started) {
            synchronized(stateLock) { acquireWakeLockLocked() }
        }
        return started
    }

    fun stopStudioRecording() {
        studioRecorder.stopRecording()
        if (!isOnAirDesired) {
            synchronized(stateLock) { releaseWakeLockLocked() }
        }
    }

    /**
     * Triggers the 3-Second "Auto-Calibrate Speaker & Room" Wizard:
     *  - Phase 1 (1.5s): Scans ambient room noise floor.
     *  - Phase 2 (1.5s): Plays gentle -22 dBFS diagnostic pulse/chirp to measure speaker echo delay
     *    and dominant room resonance frequencies, seeding AEC & standby feedback notches + AI profile.
     */
    fun startRoomAutoCalibration(): Boolean {
        if (_calibrationStateFlow.value.isRunning) return true
        val cfg = currentConfig
        val effectiveOutput = resolveEffectiveOutputForSafety(currentOutput, cfg)
        val (safety, safetyMsg) = evaluateSafetyStatus(effectiveOutput, cfg, hasRecordAudioPermission())
        if (isBlockedSafetyStatus(safety)) {
            _calibrationStateFlow.value = RoomCalibrationState(
                isRunning = false,
                errorMessage = safetyMsg
            )
            return false
        }

        val wasOffAir = !isOnAirDesired
        stopOnAirAfterCalibration = wasOffAir
        pendingCalibrationStart = true
        _calibrationStateFlow.value = RoomCalibrationState(
            isRunning = true,
            phaseLabel = "Scanning ambient room noise floor…",
            progressFraction = 0.02f
        )

        if (wasOffAir) {
            val started = startOnAir()
            if (!started) {
                pendingCalibrationStart = false
                stopOnAirAfterCalibration = false
                _calibrationStateFlow.value = RoomCalibrationState(
                    isRunning = false,
                    errorMessage = _runtimeStateFlow.value.safetyMessage
                )
                return false
            }
        } else if (isMutedFlag) {
            setMuted(false)
        }
        return true
    }

    /**
     * Plays a short ~300 ms diagnostic chirp and measures returning acoustic echo in dB + delay in ms.
     * Works both while ON AIR (inline inside the live audio loop) and while OFF AIR (via a dedicated
     * 1-second capture+playback worker) without risking howling feedback.
     */
    fun startEchoTest(): Boolean {
        if (_echoTestStateFlow.value.isRunning) return true
        if (!hasRecordAudioPermission()) {
            _echoTestStateFlow.value = EchoTestState(
                isRunning = false,
                errorMessage = "Grant Microphone permission to run Echo Test."
            )
            return false
        }

        _echoTestStateFlow.value = EchoTestState(
            isRunning = true,
            summary = "Playing chirp & measuring echo…"
        )

        if (isOnAirDesired && audioThread?.isAlive == true) {
            pendingEchoTestStart = true
            return true
        }

        // OFF AIR quick standalone chirp test
        stopStandaloneDivineBedPlayback(waitForJoin = true)
        val worker = Thread(
            { runStandaloneEchoTest() },
            "EquiliserEchoTest"
        ).apply { isDaemon = true }
        standaloneEchoTestThread = worker
        worker.start()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun runStandaloneEchoTest() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val cfg = currentConfig
        val effectiveOutput = resolveEffectiveOutputForSafety(currentOutput, cfg)
        val preferredOutput = if (isBuiltInPhoneSpeaker(effectiveOutput)) {
            null
        } else {
            resolvePreferredOutputDevice(effectiveOutput, cfg)
        }
        val (preferredInput, _) = resolvePreferredInputDevice(
            preference = cfg.capsulePreference,
            pocketMode = cfg.pocketEarphoneToBtSpeakerEnabled,
            preferredInputDeviceKey = cfg.preferredInputDeviceKey
        )
        val isBluetoothOutput = OutputRoutePresetResolver.isBluetoothMediaOutputType(
            preferredOutput?.type ?: effectiveOutput.rawDeviceType
        )
        val activeSr = queryNativeSampleRate()
        val blockFrames = queryNativeFramesPerBuffer().coerceIn(128, 256)

        val recHandle = openAudioRecord(activeSr, cfg, preferredInput, blockFrames, isBluetoothOutput)
        val trackHandle = if (recHandle != null) {
            openAudioTrack(activeSr, cfg, blockFrames, preferredOutput, isBluetoothOutput)
        } else {
            null
        }
        if (recHandle == null || trackHandle == null) {
            recHandle?.record?.let { runCatching { it.release() } }
            trackHandle?.track?.let { runCatching { it.release() } }
            _echoTestStateFlow.value = EchoTestState(
                isRunning = false,
                errorMessage = "Unable to access mic/speaker for Echo Test."
            )
            syncStandaloneDivineBedPlayback()
            return
        }

        val record = recHandle.record
        val track = trackHandle.track
        val monoBuf = FloatArray(blockFrames)
        val monoShort = if (recHandle.useFloat) null else ShortArray(blockFrames)
        val stereoBuf = FloatArray(blockFrames * 2)
        val stereoShort = if (trackHandle.useFloat) null else ShortArray(blockFrames * 2)
        val calibrator = LiveMicRoomCalibrator(sampleRateHz = activeSr)
        calibrator.startQuickEchoTest()

        try {
            record.startRecording()
            track.play()
            drainStaleRecordBuffers(record, recHandle.useFloat, monoBuf, monoShort, blockFrames, maxAttempts = 6)

            val deadlineMs = SystemClock.elapsedRealtime() + 2_200L
            while (calibrator.isRunning && SystemClock.elapsedRealtime() < deadlineMs) {
                val read = readMonoBlockZeroAlloc(record, recHandle.useFloat, monoBuf, monoShort, blockFrames)
                if (read <= 0) break
                val finished = calibrator.processBlock(monoBuf, stereoBuf, read)
                writeStereoBlockZeroAlloc(track, trackHandle.useFloat, stereoBuf, stereoShort, read)
                if (finished) break
            }
            val result = calibrator.computeEchoTestResult()
            _echoTestStateFlow.value = EchoTestState(
                isRunning = false,
                measuredEchoDb = result.measuredEchoDb,
                measuredDelayMs = result.measuredDelayMs,
                summary = result.summary,
                errorMessage = null
            )
            Log.i(TAG, "EchoTest result: ${result.summary}")
        } catch (t: Throwable) {
            _echoTestStateFlow.value = EchoTestState(
                isRunning = false,
                errorMessage = "Echo Test interrupted: ${t.message ?: "audio error"}"
            )
        } finally {
            runCatching { record.stop(); record.release() }
            runCatching { track.pause(); track.flush(); track.stop(); track.release() }
            syncStandaloneDivineBedPlayback()
        }
    }

    /**
     * Plays 3 seconds of the selected Divine Background Bed alone (unducked) so the user can
     * verify audio output and level immediately—works both while ON AIR and while OFF AIR.
     */
    fun startDivineBedTest3Seconds(): Boolean {
        val cfg = currentConfig
        val previewVol = if (cfg.divineBedVolumePercent <= 1f) 45f else cfg.divineBedVolumePercent
        val endMs = SystemClock.elapsedRealtime() + 3_000L

        if (isOnAirDesired && audioThread?.isAlive == true) {
            divineBedEngine.volumePercent = previewVol
            divineBedEngine.enabled = true
            divineBedEngine.bypassDuckingForTest = true
            bedTestSoloUntilElapsedMs = endMs
            _divineBedStateFlow.value = _divineBedStateFlow.value.copy(isBedTestRunning = true)
            return true
        }

        divineBedEngine.volumePercent = previewVol
        divineBedEngine.enabled = true
        divineBedEngine.bypassDuckingForTest = true
        bedOnlyTestMode = true
        bedOnlyTestEndMs = endMs
        _divineBedStateFlow.value = _divineBedStateFlow.value.copy(isBedTestRunning = true)
        syncStandaloneDivineBedPlayback()
        return true
    }

    private fun syncStandaloneDivineBedPlayback() {
        val shouldRunStandalone = !isOnAirDesired && (currentConfig.divineBedEnabled || bedOnlyTestMode)
        if (shouldRunStandalone) {
            startStandaloneDivineBedPlayback()
        } else if (!isOnAirDesired && !bedOnlyTestMode) {
            // Let bed fade out smoothly (~450 ms) inside the worker if currently running
            if (bedOnlyThread?.isAlive != true) {
                divineBedEngine.enabled = false
            }
        }
    }

    private fun startStandaloneDivineBedPlayback() {
        synchronized(bedOnlyLock) {
            if (bedOnlyThread?.isAlive == true && !bedOnlyStopRequested.get()) {
                return
            }
            val gen = bedOnlyGenCounter.incrementAndGet()
            bedOnlyStopRequested.set(false)
            val worker = Thread(
                { runStandaloneDivineBedLoop(gen) },
                "EquiliserDivineBed-$gen"
            ).apply { isDaemon = true }
            bedOnlyThread = worker
            worker.start()
        }
    }

    private fun stopStandaloneDivineBedPlayback(waitForJoin: Boolean) {
        val threadToJoin: Thread?
        synchronized(bedOnlyLock) {
            bedOnlyGenCounter.incrementAndGet()
            bedOnlyStopRequested.set(true)
            bedOnlyTestMode = false
            bedOnlyTestEndMs = 0L
            threadToJoin = bedOnlyThread
            bedOnlyThread = null
        }
        divineBedEngine.bypassDuckingForTest = false
        if (waitForJoin && threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            runCatching { threadToJoin.join(350L) }
        }
        if (_divineBedStateFlow.value.isBedTestRunning && bedTestSoloUntilElapsedMs <= SystemClock.elapsedRealtime()) {
            _divineBedStateFlow.value = _divineBedStateFlow.value.copy(isBedTestRunning = false)
        }
    }

    private fun runStandaloneDivineBedLoop(expectedGen: Long) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
        val activeSr = queryNativeSampleRate()
        val blockFrames = queryNativeFramesPerBuffer().coerceIn(256, 512)
        val cfg = currentConfig
        val effectiveOutput = resolveEffectiveOutputForSafety(currentOutput, cfg)
        val preferredOutput = if (isBuiltInPhoneSpeaker(effectiveOutput)) {
            null
        } else {
            resolvePreferredOutputDevice(effectiveOutput, cfg)
        }
        val isBluetoothOutput = OutputRoutePresetResolver.isBluetoothMediaOutputType(
            preferredOutput?.type ?: effectiveOutput.rawDeviceType
        )

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val encodings = intArrayOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)
        var track: AudioTrack? = null
        var useFloat = true

        for (encoding in encodings) {
            val bytesPerFrame = (if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2) * 2
            val minBytes = AudioTrack.getMinBufferSize(activeSr, AudioFormat.CHANNEL_OUT_STEREO, encoding)
            if (minBytes <= 0) continue
            val desiredBytes = max(minBytes, blockFrames * bytesPerFrame * (if (isBluetoothOutput) 4 else 3))
            val alignedBytes = ((desiredBytes + bytesPerFrame - 1) / bytesPerFrame) * bytesPerFrame
            val created = runCatching {
                val fmt = AudioFormat.Builder()
                    .setEncoding(encoding)
                    .setSampleRate(activeSr)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
                val t = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(alignedBytes)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
                    .build()
                if (t.state == AudioTrack.STATE_INITIALIZED) {
                    if (preferredOutput != null) {
                        runCatching { t.setPreferredDevice(preferredOutput) }
                    }
                    runCatching { t.setVolume(1.0f) }
                    t
                } else {
                    t.release()
                    null
                }
            }.getOrNull()
            if (created != null) {
                track = created
                useFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT
                break
            }
        }

        if (track == null) {
            bedOnlyTestMode = false
            divineBedEngine.bypassDuckingForTest = false
            _divineBedStateFlow.value = _divineBedStateFlow.value.copy(isBedTestRunning = false)
            return
        }

        val stereoBuf = FloatArray(blockFrames * 2)
        val stereoShort = if (useFloat) null else ShortArray(blockFrames * 2)

        try {
            track.play()
            while (!bedOnlyStopRequested.get() && bedOnlyGenCounter.get() == expectedGen && !isOnAirDesired) {
                val nowMs = SystemClock.elapsedRealtime()
                if (bedOnlyTestMode && nowMs >= bedOnlyTestEndMs) {
                    bedOnlyTestMode = false
                    divineBedEngine.bypassDuckingForTest = false
                    divineBedEngine.volumePercent = currentConfig.divineBedVolumePercent
                    divineBedEngine.enabled = currentConfig.divineBedEnabled
                    _divineBedStateFlow.value = _divineBedStateFlow.value.copy(isBedTestRunning = false)
                }

                val hasAudio = divineBedEngine.renderStereoBlock(
                    outStereo = stereoBuf,
                    frameCount = blockFrames,
                    isHumanSpeech = false
                )
                if (!hasAudio && !currentConfig.divineBedEnabled && !bedOnlyTestMode) {
                    break
                }
                writeStereoBlockZeroAlloc(
                    track = track,
                    useFloat = useFloat,
                    inStereoFloat = stereoBuf,
                    scratchShort = stereoShort,
                    frameCount = blockFrames
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Standalone Divine Bed playback stopped: ${t.message}")
        } finally {
            runCatching { track.pause(); track.flush(); track.stop(); track.release() }
            if (bedOnlyGenCounter.get() == expectedGen) {
                bedOnlyTestMode = false
                divineBedEngine.bypassDuckingForTest = false
                divineBedEngine.volumePercent = currentConfig.divineBedVolumePercent
                divineBedEngine.enabled = currentConfig.divineBedEnabled
                _divineBedStateFlow.value = _divineBedStateFlow.value.copy(isBedTestRunning = false)
            }
        }
    }

    /**
     * Part 2 hook: registers an optional zero-allocation post-DSP mono/stereo frame tap.
     * Invoked directly on the audio thread after the final limiter stage.
     */
    fun setPostDspFrameTap(tap: LiveMicPostDspFrameTap?) {
        postDspFrameTap = tap
    }

    /**
     * Part 2 hook: feeds external reference audio (e.g., mixed BGM bed) into the Live Mic AEC
     * reference buffer so AEC cancels both mic playback and BGM bed speaker bleed.
     */
    fun feedCompositeAecReference(
        samples: FloatArray,
        offset: Int = 0,
        length: Int = samples.size - offset
    ) {
        activeProcessor?.feedCompositeAecReference(samples, offset, length)
    }

    /**
     * Part 2 hook: supplies a pre-allocated mono BGM bed block to be summed with the processed
     * Live Mic output into the composite AEC reference for the next DSP block.
     */
    fun setExternalBgmReferenceForNextBlock(
        bgmMono: FloatArray?,
        frameCount: Int = bgmMono?.size ?: 0
    ) {
        activeProcessor?.setExternalBgmReferenceForNextBlock(bgmMono, frameCount)
    }

    /**
     * Computes a stable output-device profile key for per-speaker acoustic/vocal AI persistence.
     */
    fun activeOutputDeviceKey(): String {
        val cfg = currentConfig
        if (cfg.preferredOutputDeviceKey.isNotBlank()) {
            return cfg.preferredOutputDeviceKey.trim()
        }
        val effective = resolveEffectiveOutputForSafety(currentOutput, cfg)
        val rawName = effective.rawProductName.ifBlank { effective.deviceName }.trim().lowercase(Locale.US)
        return "route_${effective.rawDeviceType}_${rawName.ifBlank { "default" }}"
    }

    /**
     * Resets learned Live Mic self-learning AI memory for [deviceKey] (or all devices when null).
     */
    fun resetMicAiMemory(deviceKey: String? = null) {
        val targetKey = deviceKey?.trim()?.takeIf { it.isNotEmpty() }
        val activeKey = activeOutputDeviceKey()
        aiProfileIoExecutor.execute {
            aiProfileStore.resetMicAiMemory(targetKey)
        }
        if (targetKey == null || targetKey == activeKey) {
            activeProcessor?.resetLearnedDeviceState()
            _aiTelemetryFlow.value = activeProcessor?.readAiTelemetrySnapshot(
                deviceLabel = _runtimeStateFlow.value.activeOutputRouteName
            ) ?: LiveMicAiTelemetrySnapshot(
                learnedDeviceLabel = _runtimeStateFlow.value.activeOutputRouteName
            )
        }
    }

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
        syncVisualizerPowerSavingState()
    }

    fun setScreenInteractive(interactive: Boolean) {
        screenInteractive = interactive
        syncVisualizerPowerSavingState()
    }

    private fun syncVisualizerPowerSavingState() {
        val computeViz = uiVisible && screenInteractive
        activeProcessor?.setVisualizerComputationEnabled(computeViz)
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
                    prev.bufferProfile != sanitized.bufferProfile ||
                    prev.lowLatencyMode != sanitized.lowLatencyMode ||
                    prev.pocketEarphoneToBtSpeakerEnabled != sanitized.pocketEarphoneToBtSpeakerEnabled ||
                    prev.preferredInputDeviceKey != sanitized.preferredInputDeviceKey ||
                    prev.preferredOutputDeviceKey != sanitized.preferredOutputDeviceKey
                )
            needsFocusRefresh = isOnAirDesired && (
                prev.mixWithBackgroundMusic != sanitized.mixWithBackgroundMusic ||
                    prev.autoDuckBackingMusic != sanitized.autoDuckBackingMusic ||
                    prev.musicDuckMode != sanitized.musicDuckMode
                )
        }

        refreshConnectedAudioDevices()

        val effectiveOutput = resolveEffectiveOutputForSafety(currentOutput, sanitized)
        val (safety, safetyMsg) = evaluateSafetyStatus(effectiveOutput, sanitized, hasRecordAudioPermission())
        if (isBlockedSafetyStatus(safety)) {
            if (isOnAirDesired) {
                stopOnAirInternal(safetyOverride = safety, messageOverride = safetyMsg)
                return
            }
        }

        val safetyCap = safety == LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE
        activeProcessor?.updateConfig(sanitized, phoneSpeakerSafetyCap = safetyCap)
        syncPart2EnginesFromConfig(sanitized)
        syncStandbyHeartbeatState()
        syncVisualizerPowerSavingState()
        syncOutputTransmissionFlag()

        if (needsHardwareRestart) {
            restartLivePipeline()
        } else {
            if (needsFocusRefresh) {
                updateAudioFocusForConfig(sanitized, speechDuckActive = false)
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
        refreshConnectedAudioDevices()
        val cfg = currentConfig
        val effectiveOutput = resolveEffectiveOutputForSafety(output, cfg)
        val (safety, safetyMsg) = evaluateSafetyStatus(effectiveOutput, cfg, hasRecordAudioPermission())

        val droppedFromExternalToPhoneSpeaker =
            OutputRoutePresetResolver.isExternalMediaOutputType(prevOutput.rawDeviceType) &&
                !OutputRoutePresetResolver.isExternalMediaOutputType(effectiveOutput.rawDeviceType)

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
                activeOutputRouteName = effectiveOutput.deviceName,
                safetyStatus = safety,
                safetyMessage = "External speaker disconnected — Live Mic auto-muted for safety."
            )
        }

        val safetyCap = safety == LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE
        activeProcessor?.updateConfig(cfg, phoneSpeakerSafetyCap = safetyCap)

        if (isOnAirDesired && prevOutput.rawDeviceType != output.rawDeviceType && cfg.preferredOutputDeviceKey.isBlank()) {
            // Re-pin input capsule & external output sink cleanly when speaker/headset route changes
            restartLivePipeline()
        } else if (!isOnAirDesired) {
            _runtimeStateFlow.value = buildIdleSnapshot()
        }
    }

    fun startOnAir(): Boolean {
        val cfg = currentConfig
        val effectiveOutput = resolveEffectiveOutputForSafety(currentOutput, cfg)
        val (safety, safetyMsg) = evaluateSafetyStatus(effectiveOutput, cfg, hasRecordAudioPermission())
        if (isBlockedSafetyStatus(safety)) {
            isOnAirDesired = false
            _isOnAirFlow.value = false
            _runtimeStateFlow.value = buildIdleSnapshot(safetyOverride = safety, messageOverride = safetyMsg)
            _visualizerFrameFlow.value = VisualizerFrame()
            return false
        }

        synchronized(stateLock) {
            if (isOnAirDesired && audioThread?.isAlive == true) {
                isMutedFlag = false
                _isOnAirFlow.value = true
                syncOutputTransmissionFlag()
                syncStandbyHeartbeatState()
                if (cfg.studioRecorderAutoRecordOnLive && !studioRecorder.isRecording && !pendingCalibrationStart) {
                    startStudioRecording()
                }
                return true
            }
            isOnAirDesired = true
            isMutedFlag = false
            transientReconnectAttempts = 0
            sessionStartElapsedMs = SystemClock.elapsedRealtime()
            musicDuckStateMachine.reset()
            _isOnAirFlow.value = true
            startPipelineLocked()
        }
        syncStandbyHeartbeatState()
        if (cfg.studioRecorderAutoRecordOnLive && !studioRecorder.isRecording && !pendingCalibrationStart) {
            startStudioRecording()
        }
        return true
    }

    /**
     * Hardware-button action (Volume UP / headset button): activates live voice immediately from
     * lock screen or while minimized, triggers crisp double-tick haptic feedback, auto-starts Studio
     * Recorder if configured, and emits the "MIC LIVE" HUD.
     */
    fun activateMicFromHardwareButton(triggerSource: String = "volume_up"): Boolean {
        val started = if (!isOnAirDesired || audioThread?.isAlive != true) {
            startOnAir()
        } else {
            if (isMutedFlag) {
                isMutedFlag = false
            }
            syncOutputTransmissionFlag()
            true
        }
        if (started) {
            hardwareButtonControllerRef?.triggerTransitionHaptic(isMicOn = true)
            syncStandbyHeartbeatState()
            if (currentConfig.studioRecorderAutoRecordOnLive && !studioRecorder.isRecording) {
                startStudioRecording()
            }
            val snap = _runtimeStateFlow.value
            _runtimeStateFlow.value = snap.copy(
                isOnAir = true,
                isMuted = false,
                isTransmittingAudio = isTransmissionUnmutedNow(),
                isStandbyArmed = false
            )
            emitHudEvent(LiveMicHudMode.MIC_ON, triggerSource)
        }
        return started
    }

    /**
     * Hardware-button action (Volume DOWN / headset button): transitions live mic into ultra-low-power
     * muted standby (keeping Android 14+ microphone FGS token legally alive and silent MediaSession
     * heartbeat active for instant Volume UP wake), triggers soft single-pulse haptic feedback,
     * immediately resumes paused background music, and emits the "MIC MUTED" closing HUD animation.
     */
    fun deactivateMicFromHardwareButton(triggerSource: String = "volume_down") {
        hardwareButtonControllerRef?.triggerTransitionHaptic(isMicOn = false)
        if (!isOnAirDesired) {
            emitHudEvent(LiveMicHudMode.MIC_OFF, triggerSource)
            return
        }
        isMutedFlag = true
        musicDuckStateMachine.reset()
        syncOutputTransmissionFlag()
        syncStandbyHeartbeatState()
        if (currentConfig.mixWithBackgroundMusic) {
            synchronized(stateLock) {
                abandonAudioFocusLocked()
            }
        }
        val snap = _runtimeStateFlow.value
        _runtimeStateFlow.value = snap.copy(
            isMuted = true,
            isTransmittingAudio = false,
            isMusicDuckedOrPaused = false,
            isStandbyArmed = true
        )
        emitHudEvent(LiveMicHudMode.MIC_OFF, triggerSource)
    }

    /**
     * Toggles between active voice and ultra-low-power standby (for single-button headset inline
     * remotes or `Either Key Toggles` Volume Button Mode).
     */
    fun toggleMicFromHardwareButton(triggerSource: String = "headset_button"): Boolean {
        return if (!isOnAirDesired || isMutedFlag) {
            activateMicFromHardwareButton(triggerSource)
        } else {
            deactivateMicFromHardwareButton(triggerSource)
            false
        }
    }

    private fun emitHudEvent(mode: LiveMicHudMode, triggerSource: String) {
        val snap = _runtimeStateFlow.value
        _liveMicHudEventFlow.value = LiveMicHudEvent(
            mode = mode,
            eventId = hudEventCounter.incrementAndGet(),
            triggerSource = triggerSource,
            venueLabel = snap.aiDetectedVenue,
            outputRouteLabel = snap.activeOutputRouteName,
            echoShieldActive = currentConfig.concertAntiEchoEnabled,
            isRecording = studioRecorder.isRecording,
            divineBedActive = divineBedEngine.isAudiblyActive()
        )
    }

    fun stopOnAir() {
        stopOnAirInternal(safetyOverride = null, messageOverride = null)
        syncStandaloneDivineBedPlayback()
    }

    fun stopLiveMic() {
        stopStandaloneDivineBedPlayback(waitForJoin = true)
        stopOnAirInternal(safetyOverride = null, messageOverride = null)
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
        if (muted) {
            musicDuckStateMachine.reset()
            if (currentConfig.mixWithBackgroundMusic) {
                synchronized(stateLock) { abandonAudioFocusLocked() }
            }
        }
        syncOutputTransmissionFlag()
        syncStandbyHeartbeatState()
        if (!isOnAirDesired) {
            _runtimeStateFlow.value = buildIdleSnapshot()
        } else {
            _runtimeStateFlow.value = _runtimeStateFlow.value.copy(
                isMuted = muted,
                isTransmittingAudio = isTransmissionUnmutedNow(),
                isStandbyArmed = muted && currentConfig.hardwareButtonControlEnabled,
                isMusicDuckedOrPaused = if (muted) false else _runtimeStateFlow.value.isMusicDuckedOrPaused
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
        stopLiveMic()
        studioRecorder.release()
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
        if (studioRecorder.isRecording) {
            studioRecorder.stopRecording()
        }
        pendingCalibrationStart = false
        stopOnAirAfterCalibration = false
        synchronized(stateLock) {
            isOnAirDesired = false
            isPttHeldFlag = false
            isMutedFlag = false
            musicDuckStateMachine.reset()
            _isOnAirFlow.value = false
            stopPipelineLocked(waitForJoin = true)
            unregisterHotplugCallbackLocked()
            abandonAudioFocusLocked()
            releaseWakeLockLocked()
        }
        hardwareButtonControllerRef?.setStandbyMutedState(false)
        emitHudEvent(LiveMicHudMode.HIDDEN, "stop")
        _runtimeStateFlow.value = buildIdleSnapshot(
            safetyOverride = safetyOverride,
            messageOverride = messageOverride
        )
        _visualizerFrameFlow.value = VisualizerFrame()
        _vadStateFlow.value = LiveMicVadState.SILENCE
    }

    private fun isBlockedSafetyStatus(status: LiveMicSafetyStatus): Boolean {
        return status == LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD ||
            status == LiveMicSafetyStatus.BLOCKED_BT_CALL_ONLY_NO_MEDIA ||
            status == LiveMicSafetyStatus.MISSING_RECORD_AUDIO_PERMISSION
    }

    private fun acquireWakeLockLocked() {
        runCatching {
            val wl = wakeLock ?: powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "EquiliserPro:LiveMicAudioLock"
            ).apply {
                setReferenceCounted(false)
                wakeLock = this
            }
            wl.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLockLocked() {
        runCatching {
            wakeLock?.let { wl ->
                if (wl.isHeld) wl.release()
            }
        }
    }

    private fun startPipelineLocked() {
        // Hand off Divine Bed cleanly from standalone player into composite live mic loop (no double playback)
        stopStandaloneDivineBedPlayback(waitForJoin = true)
        val gen = generationCounter.incrementAndGet()
        stopRequested.set(false)
        registerHotplugCallbackLocked()
        acquireWakeLockLocked()
        ensureNormalA2dpAudioMode()
        ensureExternalMediaVolumeAudibleLocked()
        // Never pause/duck music on idle startup; ducking/pausing triggers ONLY on confirmed speech VAD.
        updateAudioFocusForConfig(currentConfig, speechDuckActive = false)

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
     * Looks up a specific connected output device by its persistent [deviceKey].
     */
    private fun findOutputDeviceByKey(deviceKey: String): AudioDeviceInfo? {
        if (deviceKey.isBlank()) return null
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: return null
        return outputs.firstOrNull {
            OutputRoutePresetResolver.isExternalMediaOutputType(it.type) &&
                buildDeviceKey(it) == deviceKey
        }
    }

    /**
     * Finds the best connected external SPEAKER sink, explicitly avoiding misidentifying
     * Bluetooth TWS earbuds/earphones as a speaker when an actual speaker is connected.
     */
    private fun findBestExternalSpeakerSink(preferBluetooth: Boolean = true): AudioDeviceInfo? {
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: return null
        val externalSinks = outputs.filter {
            OutputRoutePresetResolver.isExternalMediaOutputType(it.type)
        }
        if (externalSinks.isEmpty()) return null

        val nonEarphoneSpeakers = externalSinks.filter { sink ->
            OutputRoutePresetResolver.isLikelyExternalSpeaker(sink.type, cleanDeviceProductName(sink))
        }
        if (preferBluetooth) {
            nonEarphoneSpeakers.firstOrNull {
                OutputRoutePresetResolver.isBluetoothMediaOutputType(it.type)
            }?.let { return it }
        }
        nonEarphoneSpeakers.firstOrNull()?.let { return it }

        // Fallback if only an AUX / HDMI / USB output exists (avoid picking BT TWS earbuds as "speaker")
        externalSinks.firstOrNull {
            !OutputRoutePresetResolver.isBluetoothMediaOutputType(it.type) &&
                !OutputRoutePresetResolver.isLikelyEarphoneOrHeadset(it.type, cleanDeviceProductName(it))
        }?.let { return it }

        return null
    }

    /**
     * Resolves the effective target output for safety evaluation & routing:
     *  1. Honors the user's explicit manual Speaker selection (`preferredOutputDeviceKey`) FIRST.
     *  2. In Pocket Mode, prefers an actual connected external speaker (not TWS earbuds).
     */
    private fun resolveEffectiveOutputForSafety(
        reportedOutput: ConnectedAudioOutput,
        cfg: LiveMicConfig
    ): ConnectedAudioOutput {
        val manualSink = findOutputDeviceByKey(cfg.preferredOutputDeviceKey)
        if (manualSink != null) {
            val prod = cleanDeviceProductName(manualSink)
            val (label, _) = formatOutputOptionNameAndSubtitle(manualSink)
            return reportedOutput.copy(
                deviceName = label,
                rawDeviceType = manualSink.type,
                rawProductName = prod
            )
        }

        if (cfg.pocketEarphoneToBtSpeakerEnabled) {
            val speakerSink = findBestExternalSpeakerSink(preferBluetooth = true)
            if (speakerSink != null) {
                val prod = cleanDeviceProductName(speakerSink)
                val (label, _) = formatOutputOptionNameAndSubtitle(speakerSink)
                return reportedOutput.copy(
                    deviceName = label,
                    rawDeviceType = speakerSink.type,
                    rawProductName = prod
                )
            }
        }
        return reportedOutput
    }

    /**
     * Resolves the exact external media AudioDeviceInfo sink to pin on AudioTrack.setPreferredDevice(...).
     * Manual user Speaker selection (`cfg.preferredOutputDeviceKey`) ALWAYS takes highest priority.
     */
    private fun resolvePreferredOutputDevice(
        targetOutput: ConnectedAudioOutput,
        cfg: LiveMicConfig
    ): AudioDeviceInfo? {
        findOutputDeviceByKey(cfg.preferredOutputDeviceKey)?.let { return it }

        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: return null

        val externalMediaSinks = outputs.filter {
            OutputRoutePresetResolver.isExternalMediaOutputType(it.type)
        }
        if (externalMediaSinks.isEmpty()) return null

        if (cfg.pocketEarphoneToBtSpeakerEnabled) {
            findBestExternalSpeakerSink(preferBluetooth = true)?.let { return it }
        }

        val cleanTargetName = targetOutput.rawProductName.trim()
        if (cleanTargetName.isNotBlank()) {
            externalMediaSinks.firstOrNull { dev ->
                dev.type == targetOutput.rawDeviceType &&
                    runCatching { dev.productName?.toString()?.trim() }.getOrNull()
                        .equals(cleanTargetName, ignoreCase = true)
            }?.let { return it }
        }

        // Prefer real external speakers over TWS earbuds when both are connected
        externalMediaSinks.firstOrNull { dev ->
            dev.type == targetOutput.rawDeviceType &&
                OutputRoutePresetResolver.isLikelyExternalSpeaker(dev.type, cleanDeviceProductName(dev))
        }?.let { return it }
        externalMediaSinks.firstOrNull { it.type == targetOutput.rawDeviceType }?.let { return it }
        findBestExternalSpeakerSink(preferBluetooth = true)?.let { return it }
        return externalMediaSinks.firstOrNull()
    }

    private fun formatRoutedOutputLabel(routed: AudioDeviceInfo?, fallback: String): String {
        if (routed == null) return fallback
        val prod = cleanDeviceProductName(routed)
        val isEarphone = OutputRoutePresetResolver.isLikelyEarphoneOrHeadset(routed.type, prod)
        return when {
            OutputRoutePresetResolver.isBluetoothMediaOutputType(routed.type) -> {
                val prefix = if (isEarphone) "BT Earphone/TWS" else "BT Speaker"
                if (prod.isNotBlank()) "$prefix • $prod" else fallback
            }
            routed.type == OutputRoutePresetResolver.TYPE_HDMI ||
                routed.type == OutputRoutePresetResolver.TYPE_HDMI_ARC ||
                routed.type == OutputRoutePresetResolver.TYPE_HDMI_EARC ->
                if (prod.isNotBlank()) "HDMI • $prod" else fallback
            routed.type == OutputRoutePresetResolver.TYPE_USB_DEVICE ||
                routed.type == OutputRoutePresetResolver.TYPE_USB_HEADSET ||
                routed.type == OutputRoutePresetResolver.TYPE_USB_ACCESSORY ->
                if (prod.isNotBlank()) "USB-C • $prod" else fallback
            routed.type == OutputRoutePresetResolver.TYPE_WIRED_HEADSET ||
                routed.type == OutputRoutePresetResolver.TYPE_WIRED_HEADPHONES ||
                routed.type == OutputRoutePresetResolver.TYPE_LINE_ANALOG ||
                routed.type == OutputRoutePresetResolver.TYPE_LINE_DIGITAL ->
                if (prod.isNotBlank()) "Wired • $prod" else fallback
            else -> fallback
        }
    }

    private fun updateAudioFocusForConfig(
        cfg: LiveMicConfig,
        speechDuckActive: Boolean = false
    ) {
        synchronized(stateLock) {
            val desiredMode = when {
                !cfg.mixWithBackgroundMusic -> AudioManager.AUDIOFOCUS_GAIN
                !speechDuckActive -> AudioManager.AUDIOFOCUS_NONE
                cfg.musicDuckMode == LiveMicMusicDuckMode.VOICE_PAUSE_RESUME ->
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                cfg.musicDuckMode == LiveMicMusicDuckMode.VOICE_DUCK_SMOOTH ->
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                else -> AudioManager.AUDIOFOCUS_NONE
            }
            if (desiredMode == currentFocusMode) return
            abandonAudioFocusLocked()
            if (desiredMode == AudioManager.AUDIOFOCUS_NONE) return

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(desiredMode)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            val granted = runCatching { audioManager.requestAudioFocus(req) }
                .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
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
        return (raw ?: 192).coerceIn(64, 512)
    }

    private fun resolvePreferredInputDevice(
        preference: LiveMicCapsulePreference,
        pocketMode: Boolean = false,
        preferredInputDeviceKey: String = ""
    ): Pair<AudioDeviceInfo?, String> {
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
        val btMics = inputs.filter { isBluetoothInputType(it.type) }

        fun labelFor(device: AudioDeviceInfo?, fallback: String): String {
            if (device == null) return fallback
            val (name, _) = formatInputOptionNameAndSubtitle(device)
            return name.ifBlank { fallback }
        }

        // 1. Honor explicit user manual Earphone / Mic selection FIRST
        if (preferredInputDeviceKey.isNotBlank()) {
            val manual = inputs.firstOrNull {
                isSelectableInputDevice(it) && buildDeviceKey(it) == preferredInputDeviceKey
            }
            if (manual != null) {
                return manual to labelFor(manual, "Selected Mic")
            }
        }

        val effectivePreference = if (pocketMode && wiredMics.isNotEmpty()) {
            LiveMicCapsulePreference.WIRED_EXTERNAL_MIC
        } else {
            preference
        }

        val chosen: AudioDeviceInfo? = when (effectivePreference) {
            LiveMicCapsulePreference.WIRED_EXTERNAL_MIC -> {
                wiredMics.firstOrNull()
                    ?: btMics.firstOrNull()
                    ?: builtInMics.firstOrNull { safeDeviceAddressLower(it).contains("bottom") }
                    ?: builtInMics.firstOrNull()
            }
            LiveMicCapsulePreference.BUILTIN_BOTTOM_MIC -> {
                builtInMics.firstOrNull { safeDeviceAddressLower(it).contains("bottom") }
                    ?: builtInMics.firstOrNull()
            }
            LiveMicCapsulePreference.BUILTIN_SECONDARY_MIC -> {
                builtInMics.firstOrNull {
                    val a = safeDeviceAddressLower(it)
                    a.contains("top") || a.contains("back") || a.contains("rear")
                } ?: builtInMics.lastOrNull()
                    ?: builtInMics.firstOrNull()
            }
            LiveMicCapsulePreference.AUTO_BUILTIN_PRIMARY -> {
                builtInMics.firstOrNull { safeDeviceAddressLower(it).contains("bottom") }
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

            // Tight glitch-free capture ring buffer (prevents 1-3s stale audio buildup when BT AudioTrack stalls)
            val minSafeBytes = (minBytes * (if (cfg.lowLatencyMode) 1.0f else 1.15f)).roundToInt()
            val captureBlocks = if (cfg.lowLatencyMode) 2 else 3
            val desiredBytes = max(minSafeBytes, targetBlockFrames * bytesPerSample * captureBlocks)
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
        // CRITICAL: On Bluetooth A2DP, NEVER request PERFORMANCE_MODE_LOW_LATENCY — OEM Qualcomm/MediaTek
        // BT HALs either crackle/stutter heavily or misroute LOW_LATENCY tracks back to the internal speaker!
        val perfModes = if (isBluetoothOutput) {
            intArrayOf(AudioTrack.PERFORMANCE_MODE_NONE)
        } else {
            intArrayOf(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY, AudioTrack.PERFORMANCE_MODE_NONE)
        }

        // USAGE_MEDIA + CONTENT_TYPE_SPEECH guarantees full-bandwidth 48 kHz Stereo A2DP / Wired / USB / HDMI
        // playback without triggering Bluetooth SCO call mode or OEM game-mode glitches.
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val dedicatedSessionId = runCatching { audioManager.generateAudioSessionId() }
            .getOrDefault(AudioManager.ERROR)
            .takeIf { it > 0 }

        // Tight low-latency playback buffer sizing: 2 blocks for Wired/Low-Latency, 3 blocks for BT A2DP
        // (always clamped safely to HAL minFrames so OEM ROMs cannot inflate buffers to 1-2+ seconds).
        val targetActiveBlocks = when {
            cfg.lowLatencyMode -> 2
            isBluetoothOutput -> 3
            else -> 2
        }

        for (encoding in encodings) {
            val bytesPerFrame = (if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2) * 2 // stereo
            val minBytes = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, encoding)
            if (minBytes <= 0) continue

            val minFrames = max(targetBlockFrames, minBytes / bytesPerFrame)
            val desiredBytes = max(minBytes, targetBlockFrames * bytesPerFrame * targetActiveBlocks)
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
                        // Tighten active buffer safely on all routes (including BT A2DP), never below HAL minFrames
                        runCatching {
                            val cap = track.bufferCapacityInFrames
                            if (cap > 0) {
                                val safeFrames = max(minFrames, targetBlockFrames * targetActiveBlocks)
                                    .coerceAtMost(cap)
                                track.setBufferSizeInFrames(safeFrames)
                            }
                        }
                        runCatching { track.setVolume(1.0f) }
                        track
                    } else {
                        track.release()
                        null
                    }
                }.getOrNull()

                if (created != null) {
                    val activeFrames = runCatching { created.bufferSizeInFrames }
                        .getOrDefault(alignedBytes / bytesPerFrame)
                        .coerceAtLeast(targetBlockFrames)
                    return OpenedTrackHandle(
                        track = created,
                        useFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT,
                        bufferFrames = activeFrames
                    )
                }
            }
        }
        return null
    }

    private fun drainStaleRecordBuffers(
        record: AudioRecord,
        useFloat: Boolean,
        monoFloatBuf: FloatArray,
        monoShortBuf: ShortArray?,
        blockFrames: Int,
        maxAttempts: Int = 8
    ): Int {
        // Flush any stale samples buffered before playback begins or after a BT A2DP write stall
        var totalDrained = 0
        for (attempt in 0 until maxAttempts) {
            val drained = if (useFloat) {
                record.read(monoFloatBuf, 0, blockFrames, AudioRecord.READ_NON_BLOCKING)
            } else {
                val sBuf = monoShortBuf ?: break
                record.read(sBuf, 0, blockFrames, AudioRecord.READ_NON_BLOCKING)
            }
            if (drained <= 0) break
            totalDrained += drained
        }
        return totalDrained
    }

    private fun runRealtimeAudioLoop(expectedGen: Long) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }

        val cfg = currentConfig
        val effectiveOutput = resolveEffectiveOutputForSafety(currentOutput, cfg)
        val (initialSafety, initialSafetyMsg) = evaluateSafetyStatus(
            effectiveOutput,
            cfg,
            hasRecordAudioPermission()
        )
        if (isBlockedSafetyStatus(initialSafety)) {
            synchronized(stateLock) {
                isOnAirDesired = false
                isPttHeldFlag = false
                abandonAudioFocusLocked()
                releaseWakeLockLocked()
            }
            _isOnAirFlow.value = false
            _runtimeStateFlow.value = buildIdleSnapshot(initialSafety, initialSafetyMsg)
            _visualizerFrameFlow.value = VisualizerFrame()
            return
        }

        val nativeSr = queryNativeSampleRate()
        val nativeBlock = queryNativeFramesPerBuffer()
        val blockFrames = if (cfg.lowLatencyMode) {
            nativeBlock.coerceIn(96, 192)
        } else {
            (nativeBlock * cfg.bufferProfile.blockMultiplier)
                .roundToInt()
                .coerceIn(96, 384)
        }

        val pocketModeRequested = cfg.pocketEarphoneToBtSpeakerEnabled
        val (preferredInput, capsuleLabel) = resolvePreferredInputDevice(
            preference = cfg.capsulePreference,
            pocketMode = pocketModeRequested,
            preferredInputDeviceKey = cfg.preferredInputDeviceKey
        )
        val preferredOutput = if (cfg.allowPhoneSpeakerOverride && isBuiltInPhoneSpeaker(effectiveOutput)) {
            null
        } else {
            resolvePreferredOutputDevice(effectiveOutput, cfg)
        }
        val isBluetoothOutput = OutputRoutePresetResolver.isBluetoothMediaOutputType(
            preferredOutput?.type ?: effectiveOutput.rawDeviceType
        )
        val isPocketModeActive = (pocketModeRequested || cfg.preferredInputDeviceKey.isNotBlank()) &&
            (preferredInput != null && preferredInput.type != AudioDeviceInfo.TYPE_BUILTIN_MIC)

        // If user explicitly chose a Bluetooth TWS / Headset mic and output is a non-classic-BT
        // speaker (e.g., AUX/3.5mm/USB/HDMI), activate BT mic routing cleanly (restored in finally).
        val btMicInputDevice = preferredInput?.takeIf {
            isBluetoothInputType(it.type) && !isBluetoothOutput
        }
        val activatedBtMicRoute = btMicInputDevice != null
        if (btMicInputDevice != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audioManager.setCommunicationDevice(btMicInputDevice)
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.startBluetoothSco()
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = true
                }
            }
        }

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
            if (activatedBtMicRoute) {
                ensureNormalA2dpAudioMode()
            }
            recHandle?.record?.let { runCatching { it.release() } }
            trackHandle?.track?.let { runCatching { it.release() } }
            synchronized(stateLock) {
                isOnAirDesired = false
                isPttHeldFlag = false
                abandonAudioFocusLocked()
                releaseWakeLockLocked()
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

        // Single AEC Authority: ALWAYS disable Android platform AcousticEchoCanceler so it never
        // fights or destabilizes our custom LiveMicAcousticEchoCanceler (which has the true composite
        // Voice + Divine Bed far-end reference and AudioTrack playback-delay time alignment).
        // Also disable hardware AGC/NS to prevent pumping and keep studio clarity.
        var hardwareAec: AcousticEchoCanceler? = null
        var disabledAgc: AutomaticGainControl? = null
        var disabledNs: NoiseSuppressor? = null
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                val aec = AcousticEchoCanceler.create(record.audioSessionId)
                if (aec != null) {
                    aec.enabled = false
                    hardwareAec = aec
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

        val activeDeviceKey = activeOutputDeviceKey()
        val processor = LiveMicDspProcessor(sampleRateHz = activeSr)
        val safetyCap = initialSafety == LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE
        processor.updateConfig(cfg, phoneSpeakerSafetyCap = safetyCap)
        aiProfileStore.getProfile(activeDeviceKey)?.let { learned ->
            processor.applyLearnedDeviceProfile(learned)
        }
        processor.setPostDspFrameTap(internalCompositeFrameTap)
        processor.setPostDspVoiceOnlyTap(internalVoiceOnlyFrameTap)
        processor.setVisualizerComputationEnabled(uiVisible && screenInteractive)
        processor.setOutputActive(isTransmissionUnmutedNow())
        activeProcessor = processor

        // Pre-allocate ALL audio loop buffers once (ZERO allocations inside the hot loop!)
        val monoFloatBuf = FloatArray(blockFrames)
        val monoShortBuf = if (recHandle.useFloat) null else ShortArray(blockFrames)
        val stereoFloatBuf = FloatArray(blockFrames * 2)
        val stereoShortBuf = if (trackHandle.useFloat) null else ShortArray(blockFrames * 2)
        val divineBedStereoBuf = FloatArray(blockFrames * 2)
        val notchScratch = FloatArray(LiveMicDspProcessor.MAX_FEEDBACK_NOTCHES)
        val roomCalibrator = LiveMicRoomCalibrator(sampleRateHz = activeSr)
        val audioTimestamp = AudioTimestamp()
        latencyController.reset()

        val basePipelineLatencyMs = ((trackHandle.bufferFrames.toFloat() * 1000f) / activeSr.toFloat()) + 1.5f

        var abortedBySpeakerLeakGuard = false
        var verifiedOutputRouteLabel = effectiveOutput.deviceName
        var shouldAttemptReconnect = false

        try {
            record.startRecording()
            if (preferredInput != null) {
                runCatching { record.setPreferredDevice(preferredInput) }
            }
            drainStaleRecordBuffers(record, recHandle.useFloat, monoFloatBuf, monoShortBuf, blockFrames)
            track.play()
            if (preferredOutput != null) {
                runCatching { track.setPreferredDevice(preferredOutput) }
            }
            // Second drain right after AudioTrack warm-up eliminates initial HAL startup skew
            drainStaleRecordBuffers(record, recHandle.useFloat, monoFloatBuf, monoShortBuf, blockFrames)

            var lastEmitMs = 0L
            var lastWakeLockRenewMs = SystemClock.elapsedRealtime()
            var lastAiProfileSaveMs = SystemClock.elapsedRealtime()
            var blockCounter = 0L
            var leakRetryAttempted = false
            var inStandbyPause = false
            var recordStoppedInStandby = false
            var lastPostedDuckMusic: Boolean? = null
            var trackWrittenFramesTotal = 0L
            var measuredLatencyMs = basePipelineLatencyMs
            var runningQuickEchoTest = false
            var bedSoloActiveInLoop = false
            val stallDrainThresholdNs = (if (isBluetoothOutput) 45_000_000L else 28_000_000L)

            while (!stopRequested.get() && generationCounter.get() == expectedGen) {
                val liveCfg = currentConfig
                val loopNowMs = SystemClock.elapsedRealtime()

                // Ultra-Low-Power Hardware-Button Standby (5-Hour Marathon Endurance):
                // When muted via Volume DOWN while armed (and neither Divine Bed nor Studio Recorder
                // needs live audio), pause+flush AudioTrack AND stop AudioRecord ADC (~0 mW capture)
                // while keeping Android 14+ mic FGS token + silent MediaSession heartbeat alive!
                val canEnterStandby = isMutedFlag &&
                    liveCfg.hardwareButtonControlEnabled &&
                    processor.isOutputFullyMuted() &&
                    !divineBedEngine.isAudiblyActive() &&
                    !studioRecorder.isRecording &&
                    !pendingCalibrationStart &&
                    !pendingEchoTestStart &&
                    !roomCalibrator.isRunning &&
                    loopNowMs >= bedTestSoloUntilElapsedMs
                if (canEnterStandby) {
                    if (!inStandbyPause) {
                        inStandbyPause = true
                        hardwareButtonControllerRef?.setStandbyMutedState(true)
                        runCatching {
                            track.pause()
                            track.flush()
                        }
                        if (liveCfg.ultraBatterySaverEnabled) {
                            recordStoppedInStandby = runCatching {
                                record.stop()
                                true
                            }.getOrDefault(false)
                        }
                        if (liveCfg.mixWithBackgroundMusic) {
                            musicDuckStateMachine.reset()
                            lastPostedDuckMusic = false
                            mainHandler.post {
                                updateAudioFocusForConfig(liveCfg, speechDuckActive = false)
                            }
                        }
                    }
                    val nowStandbyMs = SystemClock.elapsedRealtime()
                    if ((nowStandbyMs - lastWakeLockRenewMs) >= WAKE_LOCK_RENEW_INTERVAL_MS) {
                        lastWakeLockRenewMs = nowStandbyMs
                        synchronized(stateLock) { acquireWakeLockLocked() }
                    }
                    val standbyThrottle = if (uiVisible && screenInteractive) 250L else BATTERY_SAVER_BG_TELEMETRY_MS
                    if ((nowStandbyMs - lastEmitMs) >= standbyThrottle) {
                        lastEmitMs = nowStandbyMs
                        publishLiveTelemetry(
                            processor = processor,
                            capsuleLabel = capsuleLabel,
                            outputRouteLabel = verifiedOutputRouteLabel,
                            sampleRateHz = activeSr,
                            estimatedLatencyMs = basePipelineLatencyMs,
                            underruns = runCatching { track.underrunCount }.getOrDefault(0),
                            notchScratch = notchScratch,
                            isMusicDuckedOrPaused = false,
                            isPocketModeActive = isPocketModeActive
                        )
                    }
                    runCatching { Thread.sleep(40L) }
                    continue
                }

                // Instant <20 ms wake from Standby when Volume UP turns Mic ON
                if (inStandbyPause) {
                    inStandbyPause = false
                    hardwareButtonControllerRef?.setStandbyMutedState(false)
                    if (recordStoppedInStandby) {
                        recordStoppedInStandby = false
                        val restarted = runCatching {
                            record.startRecording()
                            if (preferredInput != null) {
                                record.setPreferredDevice(preferredInput)
                            }
                            record.recordingState == AudioRecord.RECORDSTATE_RECORDING
                        }.getOrDefault(false)
                        if (!restarted) {
                            Log.w(TAG, "Standby AudioRecord restart required fresh pipeline reconnect")
                            shouldAttemptReconnect = true
                            break
                        }
                    }
                    processor.resetAllState()
                    processor.setOutputActive(isTransmissionUnmutedNow())
                    drainStaleRecordBuffers(record, recHandle.useFloat, monoFloatBuf, monoShortBuf, blockFrames)
                    trackWrittenFramesTotal = 0L
                    latencyController.reset()
                    measuredLatencyMs = basePipelineLatencyMs
                    runCatching {
                        track.flush()
                        track.play()
                        if (preferredOutput != null) {
                            track.setPreferredDevice(preferredOutput)
                        }
                    }
                    drainStaleRecordBuffers(record, recHandle.useFloat, monoFloatBuf, monoShortBuf, blockFrames)
                }

                val captureStartNs = System.nanoTime()
                val framesRead = readMonoBlockZeroAlloc(
                    record = record,
                    useFloat = recHandle.useFloat,
                    outMonoFloat = monoFloatBuf,
                    scratchShort = monoShortBuf,
                    frameCount = blockFrames
                )
                val captureEndNs = System.nanoTime()
                if (framesRead <= 0) {
                    if (framesRead < 0) {
                        Log.w(TAG, "AudioRecord read error: $framesRead")
                        shouldAttemptReconnect = true
                        break
                    }
                    continue
                }
                val nowMs = SystemClock.elapsedRealtime()

                if ((nowMs - lastWakeLockRenewMs) >= WAKE_LOCK_RENEW_INTERVAL_MS) {
                    lastWakeLockRenewMs = nowMs
                    synchronized(stateLock) { acquireWakeLockLocked() }
                }

                blockCounter++
                transientReconnectAttempts = 0

                val throttleMs = when {
                    uiVisible && screenInteractive -> UI_TELEMETRY_INTERVAL_MS
                    liveCfg.ultraBatterySaverEnabled -> BATTERY_SAVER_BG_TELEMETRY_MS
                    else -> BG_TELEMETRY_INTERVAL_MS
                }
                val isTelemetryTick = (nowMs - lastEmitMs) >= throttleMs

                // Real-time internal-speaker leak guard: verify actual HAL track.routedDevice
                if (blockCounter == 2L || isTelemetryTick) {
                    val routed = runCatching { track.routedDevice }.getOrNull()
                    if (routed != null) {
                        if (!liveCfg.allowPhoneSpeakerOverride && isInternalPhoneAudioSink(routed.type)) {
                            processor.setOutputActive(false)
                            if (!leakRetryAttempted) {
                                leakRetryAttempted = true
                                if (!activatedBtMicRoute) {
                                    ensureNormalA2dpAudioMode()
                                }
                                val freshPreferred = resolvePreferredOutputDevice(
                                    resolveEffectiveOutputForSafety(currentOutput, liveCfg),
                                    liveCfg
                                ) ?: preferredOutput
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
                            verifiedOutputRouteLabel = formatRoutedOutputLabel(routed, effectiveOutput.deviceName)
                        }
                    }
                }

                // 3-Second Room Auto-Calibration OR 1-Second Quick Echo Chirp Test (zero alloc in hot loop)
                if (pendingCalibrationStart) {
                    pendingCalibrationStart = false
                    runningQuickEchoTest = false
                    roomCalibrator.start()
                } else if (pendingEchoTestStart && !roomCalibrator.isRunning) {
                    pendingEchoTestStart = false
                    runningQuickEchoTest = true
                    roomCalibrator.startQuickEchoTest()
                }
                if (roomCalibrator.isRunning) {
                    val finished = roomCalibrator.processBlock(monoFloatBuf, stereoFloatBuf, framesRead)
                    val calWritten = writeStereoBlockZeroAlloc(
                        track = track,
                        useFloat = trackHandle.useFloat,
                        inStereoFloat = stereoFloatBuf,
                        scratchShort = stereoShortBuf,
                        frameCount = framesRead
                    )
                    if (calWritten > 0) {
                        trackWrittenFramesTotal += (calWritten / 2).toLong()
                    }
                    if (isTelemetryTick || finished) {
                        lastEmitMs = nowMs
                        if (finished) {
                            if (runningQuickEchoTest) {
                                runningQuickEchoTest = false
                                val echoRes = roomCalibrator.computeEchoTestResult()
                                processor.applyAutoCalibrationResult(
                                    measuredEchoDelayMs = echoRes.measuredDelayMs,
                                    resonantFreqsHz = FloatArray(0),
                                    resonantCount = 0
                                )
                                _echoTestStateFlow.value = EchoTestState(
                                    isRunning = false,
                                    measuredEchoDb = echoRes.measuredEchoDb,
                                    measuredDelayMs = echoRes.measuredDelayMs,
                                    summary = echoRes.summary,
                                    errorMessage = null
                                )
                                Log.i(TAG, "EchoTest (live) result: ${echoRes.summary}")
                            } else {
                                val calRes = roomCalibrator.computeResult()
                                val resArr = FloatArray(calRes.resonantFrequenciesHz.size) { calRes.resonantFrequenciesHz[it] }
                                processor.applyAutoCalibrationResult(
                                    measuredEchoDelayMs = calRes.measuredEchoDelayMs,
                                    resonantFreqsHz = resArr,
                                    resonantCount = resArr.size
                                )
                                val updatedLearned = processor.exportLearnedDeviceProfile(
                                    deviceKey = activeDeviceKey,
                                    deviceLabel = verifiedOutputRouteLabel
                                ).copy(
                                    measuredEchoDelayMs = calRes.measuredEchoDelayMs,
                                    knownFeedbackFreqsHz = calRes.resonantFrequenciesHz
                                )
                                aiProfileIoExecutor.execute {
                                    aiProfileStore.saveProfile(updatedLearned)
                                }
                                val resSummary = if (calRes.resonantFrequenciesHz.isEmpty()) {
                                    "Clean room"
                                } else {
                                    "${calRes.resonantFrequenciesHz.size} room resonances locked"
                                }
                                _calibrationStateFlow.value = RoomCalibrationState(
                                    isRunning = false,
                                    phaseLabel = "Calibration Complete",
                                    progressFraction = 1f,
                                    measuredNoiseFloorDbfs = calRes.noiseFloorDbfs,
                                    measuredEchoDelayMs = calRes.measuredEchoDelayMs,
                                    lockedResonancesHz = calRes.resonantFrequenciesHz,
                                    completedSummary = "Floor ${calRes.noiseFloorDbfs.roundToInt()} dBFS • Echo ${calRes.measuredEchoDelayMs.roundToInt()} ms • $resSummary",
                                    errorMessage = null
                                )
                                if (stopOnAirAfterCalibration) {
                                    stopOnAirAfterCalibration = false
                                    mainHandler.post { stopOnAir() }
                                    break
                                }
                            }
                        } else if (!runningQuickEchoTest) {
                            val label = if (roomCalibrator.isInPhase1NoiseScan) {
                                "Phase 1/2 • Measuring ambient room noise floor…"
                            } else {
                                "Phase 2/2 • Locking speaker echo delay & room resonances…"
                            }
                            _calibrationStateFlow.value = _calibrationStateFlow.value.copy(
                                isRunning = true,
                                phaseLabel = label,
                                progressFraction = roomCalibrator.progressFraction
                            )
                        }
                    }
                    continue
                }

                // 3-Second Solo Divine Bed Test handling while ON AIR (mutes mic voice output only for 3s)
                val isBedSoloNow = nowMs < bedTestSoloUntilElapsedMs
                if (isBedSoloNow && !bedSoloActiveInLoop) {
                    bedSoloActiveInLoop = true
                    processor.setOutputActive(false)
                } else if (!isBedSoloNow && bedSoloActiveInLoop) {
                    bedSoloActiveInLoop = false
                    bedTestSoloUntilElapsedMs = 0L
                    divineBedEngine.bypassDuckingForTest = false
                    divineBedEngine.volumePercent = liveCfg.divineBedVolumePercent
                    divineBedEngine.enabled = liveCfg.divineBedEnabled
                    syncOutputTransmissionFlag()
                    _divineBedStateFlow.value = _divineBedStateFlow.value.copy(isBedTestRunning = false)
                }

                // Estimate true AudioTrack queued render backlog BEFORE DSP so AEC time-aligns its far-end
                // reference and the freshness controller can drop stale blocks BEFORE writing them.
                val renderedHeadPos = if (track.getTimestamp(audioTimestamp) && audioTimestamp.framePosition >= 0L) {
                    audioTimestamp.framePosition
                } else {
                    track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL
                }
                if (renderedHeadPos > trackWrittenFramesTotal) {
                    trackWrittenFramesTotal = renderedHeadPos
                }
                val preWriteQueuedFrames = (trackWrittenFramesTotal - renderedHeadPos).coerceIn(0L, activeSr * 4L)
                val preWriteQueuedMs = (preWriteQueuedFrames.toFloat() * 1000f) / activeSr.toFloat()
                processor.updateHardwarePlaybackDelayMs(preWriteQueuedMs)

                // Render Divine & Auditorium Stage Background Bed (zero allocations) and mix pre-limiter
                // so composite speaker output (Voice + Divine Bed) feeds AEC reference cleanly.
                val hasBed = divineBedEngine.renderStereoBlock(
                    outStereo = divineBedStereoBuf,
                    frameCount = framesRead,
                    isHumanSpeech = if (bedSoloActiveInLoop) false else processor.isVoiceActiveForBedDuck()
                )
                processor.setExternalBgmStereoForNextBlock(
                    bgmInterleavedStereo = if (hasBed) divineBedStereoBuf else null,
                    frameCount = if (hasBed) framesRead else 0
                )

                processor.processMonoToStereoBlock(monoFloatBuf, stereoFloatBuf, framesRead)
                val postDspNs = System.nanoTime()

                // BUG 1 FIX: Hard stale-buffer drop rule (>80 ms age) + render-queue flush guard.
                // NEVER play stale audio older than 80 ms or let Bluetooth stalls accumulate a 1-2s backlog!
                val freshnessAction = latencyController.evaluateBlockFreshness(
                    captureTimestampNs = captureEndNs,
                    nowNs = postDspNs,
                    queuedRenderMs = preWriteQueuedMs,
                    isBluetoothOutput = isBluetoothOutput,
                    lowLatencyMode = liveCfg.lowLatencyMode
                )
                if (freshnessAction == LiveMicLatencyAction.DROP_AND_FLUSH_TRACK) {
                    runCatching {
                        track.pause()
                        track.flush()
                        track.play()
                    }
                    trackWrittenFramesTotal = 0L
                    drainStaleRecordBuffers(
                        record = record,
                        useFloat = recHandle.useFloat,
                        monoFloatBuf = monoFloatBuf,
                        monoShortBuf = monoShortBuf,
                        blockFrames = blockFrames,
                        maxAttempts = 16
                    )
                    continue
                } else if (freshnessAction == LiveMicLatencyAction.DROP_STALE) {
                    drainStaleRecordBuffers(
                        record = record,
                        useFloat = recHandle.useFloat,
                        monoFloatBuf = monoFloatBuf,
                        monoShortBuf = monoShortBuf,
                        blockFrames = blockFrames,
                        maxAttempts = 8
                    )
                    continue
                }

                val writeStartNs = System.nanoTime()
                val writtenSamples = writeStereoBlockZeroAlloc(
                    track = track,
                    useFloat = trackHandle.useFloat,
                    inStereoFloat = stereoFloatBuf,
                    scratchShort = stereoShortBuf,
                    frameCount = framesRead
                )
                val writeEndNs = System.nanoTime()
                val writeElapsedNs = writeEndNs - writeStartNs
                if (writtenSamples > 0) {
                    trackWrittenFramesTotal += (writtenSamples / 2).toLong()
                }

                // If AudioTrack.write blocked on a Bluetooth A2DP stall, drain any stale capture frames
                // that piled up in AudioRecord during the stall immediately so latency snaps back cleanly.
                if (writeElapsedNs >= stallDrainThresholdNs) {
                    drainStaleRecordBuffers(
                        record = record,
                        useFloat = recHandle.useFloat,
                        monoFloatBuf = monoFloatBuf,
                        monoShortBuf = monoShortBuf,
                        blockFrames = blockFrames,
                        maxAttempts = 12
                    )
                }

                val postQueuedFrames = (trackWrittenFramesTotal - renderedHeadPos).coerceIn(0L, activeSr * 4L)
                val postQueuedMs = (postQueuedFrames.toFloat() * 1000f) / activeSr.toFloat()
                latencyController.recordStageTimingsNs(
                    captureNs = captureEndNs - captureStartNs,
                    aecNs = processor.lastBlockAecNs,
                    voiceIsolatorNs = processor.lastBlockVoiceIsolatorNs,
                    dspRestNs = processor.lastBlockDspRestNs,
                    trackWriteNs = writeElapsedNs,
                    queuedRenderMs = postQueuedMs,
                    baseHardwareLatencyMs = basePipelineLatencyMs
                )
                measuredLatencyMs = latencyController.captureToRenderMs.coerceIn(4f, 2500f)

                if (latencyController.shouldEmitDiagnosticLog(nowMs, intervalMs = 2_000L)) {
                    Log.i(
                        "LiveMicLatency",
                        latencyController.formatDiagnosticLog(
                            routeLabel = verifiedOutputRouteLabel,
                            sampleRateHz = activeSr,
                            blockFrames = blockFrames,
                            lowLatencyMode = liveCfg.lowLatencyMode
                        )
                    )
                    Log.i(
                        "LiveMicAec",
                        "erle=${(processor.aecErleDb * 10f).toInt() / 10f}dB " +
                            "supp=${(processor.aecSuppressionDb * 10f).toInt() / 10f}dB " +
                            "delay=${processor.aecDelayMs.roundToInt()}ms " +
                            "loopGain=${(processor.lastMeasuredLoopGain * 100f).toInt() / 100f} " +
                            "echoCtrl=${liveCfg.echoSuppressionPercent.roundToInt()}%"
                    )
                }

                // Smart Speech-Triggered Background Music Auto-Pause / Auto-Duck
                // Offloaded to mainHandler ONLY on state change -> zero Binder IPC on real-time audio thread!
                if (blockCounter % 6L == 0L || isTelemetryTick) {
                    val shouldDuckMusic = musicDuckStateMachine.evaluate(
                        nowMs = nowMs,
                        mode = liveCfg.musicDuckMode,
                        mixWithBackgroundMusic = liveCfg.mixWithBackgroundMusic,
                        isTransmitting = isTransmissionUnmutedNow(),
                        isSpeechDetected = processor.isSpeechCurrentlyDetected(),
                        resumeDelayMs = liveCfg.musicResumeDelayMs.toLong()
                    )
                    if (liveCfg.mixWithBackgroundMusic && shouldDuckMusic != lastPostedDuckMusic) {
                        lastPostedDuckMusic = shouldDuckMusic
                        mainHandler.post {
                            if (isOnAirDesired) {
                                updateAudioFocusForConfig(liveCfg, speechDuckActive = shouldDuckMusic)
                            }
                        }
                    }
                }

                if (isTelemetryTick) {
                    lastEmitMs = nowMs
                    publishLiveTelemetry(
                        processor = processor,
                        capsuleLabel = capsuleLabel,
                        outputRouteLabel = verifiedOutputRouteLabel,
                        sampleRateHz = activeSr,
                        estimatedLatencyMs = measuredLatencyMs.coerceIn(4f, 2500f),
                        underruns = runCatching { track.underrunCount }.getOrDefault(0),
                        notchScratch = notchScratch,
                        isMusicDuckedOrPaused = currentFocusMode == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT ||
                            currentFocusMode == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                        isPocketModeActive = isPocketModeActive
                    )
                    val curBedState = _divineBedStateFlow.value
                    _divineBedStateFlow.value = curBedState.copy(
                        enabled = liveCfg.divineBedEnabled,
                        preset = liveCfg.divineBedPreset,
                        scale = liveCfg.divineBedScale,
                        volumePercent = liveCfg.divineBedVolumePercent,
                        autoDuckDepthDb = liveCfg.divineBedAutoDuckDepthDb,
                        currentDuckGainDb = divineBedEngine.currentDuckGainDb,
                        isDucking = divineBedEngine.isDuckingActive && divineBedEngine.isAudiblyActive(),
                        isBlooming = !divineBedEngine.isDuckingActive && divineBedEngine.isAudiblyActive() && divineBedEngine.currentDuckGainDb < -0.5f,
                        customTrackLoaded = divineBedEngine.hasCustomTrackLoaded(),
                        customTrackName = divineBedEngine.currentCustomTrackName().ifBlank { liveCfg.divineBedCustomTrackName },
                        isBedTestRunning = bedSoloActiveInLoop
                    )
                    if ((nowMs - lastAiProfileSaveMs) >= 15_000L && processor.consumeLearnedProfileDirty()) {
                        lastAiProfileSaveMs = nowMs
                        val learnedSnapshot = processor.exportLearnedDeviceProfile(
                            deviceKey = activeDeviceKey,
                            deviceLabel = verifiedOutputRouteLabel
                        )
                        aiProfileIoExecutor.execute {
                            aiProfileStore.saveProfile(learnedSnapshot)
                        }
                    }
                }
            }

            // Click-free 25 ms cosine fade-out before pausing/stopping AudioTrack
            if (!abortedBySpeakerLeakGuard && !inStandbyPause) {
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
            shouldAttemptReconnect = true
        } finally {
            // Persist learned per-device acoustic & vocal profile asynchronously on session exit
            runCatching {
                val finalLearned = processor.exportLearnedDeviceProfile(
                    deviceKey = activeDeviceKey,
                    deviceLabel = verifiedOutputRouteLabel
                )
                if (finalLearned.highConfidenceFrameCount > 0 || finalLearned.knownFeedbackFreqsHz.isNotEmpty()) {
                    aiProfileIoExecutor.execute {
                        aiProfileStore.saveProfile(finalLearned)
                    }
                }
            }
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
            if (activatedBtMicRoute) {
                ensureNormalA2dpAudioMode()
            }
            runCatching { hardwareAec?.release() }
            runCatching { disabledAgc?.release() }
            runCatching { disabledNs?.release() }
            _vadStateFlow.value = LiveMicVadState.SILENCE

            if (generationCounter.get() == expectedGen) {
                if (abortedBySpeakerLeakGuard) {
                    synchronized(stateLock) {
                        isOnAirDesired = false
                        isPttHeldFlag = false
                        abandonAudioFocusLocked()
                        releaseWakeLockLocked()
                    }
                    _isOnAirFlow.value = false
                    _runtimeStateFlow.value = buildIdleSnapshot(
                        safetyOverride = LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD,
                        messageOverride = "Android routed audio to the phone speaker instead of your external speaker. Tap 'Select Speaker' to choose your Bluetooth or external speaker."
                    )
                    _visualizerFrameFlow.value = VisualizerFrame()
                } else {
                    val unexpectedExit = isOnAirDesired && !stopRequested.get()
                    if (unexpectedExit && shouldAttemptReconnect && transientReconnectAttempts < MAX_TRANSIENT_RECONNECTS) {
                        transientReconnectAttempts++
                        Log.w(
                            TAG,
                            "Live mic transient stream glitch — auto-reconnecting attempt $transientReconnectAttempts/$MAX_TRANSIENT_RECONNECTS"
                        )
                        runCatching { Thread.sleep(250L) }
                        synchronized(stateLock) {
                            if (isOnAirDesired && !stopRequested.get() && generationCounter.get() == expectedGen) {
                                startPipelineLocked()
                            }
                        }
                    } else if (unexpectedExit) {
                        synchronized(stateLock) {
                            isOnAirDesired = false
                            isPttHeldFlag = false
                            abandonAudioFocusLocked()
                            releaseWakeLockLocked()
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
                            releaseWakeLockLocked()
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
    ): Int {
        val sampleCount = frameCount * 2
        return if (useFloat) {
            track.write(inStereoFloat, 0, sampleCount, AudioTrack.WRITE_BLOCKING)
        } else {
            val sBuf = scratchShort ?: return 0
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
        notchScratch: FloatArray,
        isMusicDuckedOrPaused: Boolean,
        isPocketModeActive: Boolean
    ) {
        val cfg = currentConfig
        val out = resolveEffectiveOutputForSafety(currentOutput, cfg)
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
        val uptimeSec = if (sessionStartElapsedMs > 0L) {
            ((SystemClock.elapsedRealtime() - sessionStartElapsedMs) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }

        val latSnap = latencyController.snapshot()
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
            audioBufferUnderrunCount = underruns,
            aiDetectedVenue = tel.aiDetectedVenue,
            aiVoiceProfile = tel.aiVoiceProfile,
            echoSuppressionDb = tel.echoSuppressionDb,
            estimatedEchoDelayMs = tel.estimatedEchoDelayMs,
            whisperBoostActiveDb = tel.whisperBoostActiveDb,
            isSpeechDetected = tel.speechDetected,
            isMusicDuckedOrPaused = isMusicDuckedOrPaused,
            isPocketModeActive = isPocketModeActive,
            isStandbyArmed = isMutedFlag && cfg.hardwareButtonControlEnabled,
            sessionUptimeSec = uptimeSec,
            crowdSuppressionDb = tel.crowdSuppressionDb,
            captureToRenderLatencyMs = latSnap.captureToRenderMs.takeIf { it > 0f } ?: estimatedLatencyMs,
            droppedStaleBlocks = latSnap.droppedStaleBlocks,
            stageCaptureMs = latSnap.captureMs,
            stageAecMs = latSnap.aecMs,
            stageIsolatorMs = latSnap.voiceIsolatorMs,
            stageDspMs = latSnap.dspRestMs,
            stageWriteMs = latSnap.trackWriteMs,
            erleDb = processor.aecErleDb
        )
        if (uiVisible && screenInteractive) {
            _visualizerFrameFlow.value = processor.buildVisualizerFrame(isOnAir = transmitting)
        }
        val effectiveRouteName = outputRouteLabel.ifBlank { out.deviceName }
        _vadStateFlow.value = processor.vadState
        _aiTelemetryFlow.value = processor.readAiTelemetrySnapshot(deviceLabel = effectiveRouteName)
    }

    private fun buildIdleSnapshot(
        safetyOverride: LiveMicSafetyStatus? = null,
        messageOverride: String? = null
    ): LiveMicRuntimeSnapshot {
        val cfg = currentConfig
        val out = resolveEffectiveOutputForSafety(currentOutput, cfg)
        val (evalSafety, evalMsg) = evaluateSafetyStatus(out, cfg, hasRecordAudioPermission())
        val (_, capsuleLabel) = resolvePreferredInputDevice(
            preference = cfg.capsulePreference,
            pocketMode = cfg.pocketEarphoneToBtSpeakerEnabled,
            preferredInputDeviceKey = cfg.preferredInputDeviceKey
        )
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
            audioBufferUnderrunCount = 0,
            isPocketModeActive = false,
            isStandbyArmed = false,
            sessionUptimeSec = 0L
        )
    }
}
