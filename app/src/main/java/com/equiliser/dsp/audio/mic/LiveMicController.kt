package com.equiliser.dsp.audio.mic

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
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
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Central orchestrator for Equalizer Pro's isolated Live Mic / Megaphone engine.
 * - Uses Google Oboe C++ (`libequiliser_live_mic_jni.so`) with `PerformanceMode::LowLatency`
 *   and `SessionId::None` when native binaries are available.
 * - Falls back automatically to a low-latency Kotlin `AudioRecord` (`VOICE_COMMUNICATION` +
 *   Hardware AEC + NS) -> `LiveMicDspProcessor` -> `AudioTrack` (`PERFORMANCE_MODE_LOW_LATENCY`,
 *   dedicated `AUDIO_SESSION_ID_GENERATE`) pipeline so Equalizer Pro's global Session 0
 *   `DynamicsProcessing` is NEVER double-applied.
 */
class LiveMicController(context: Context) {

    private val appCtx = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val nativeBridge = LiveMicNativeBridge()
    private val duckingController = AudioDuckingController(appCtx) { ducked ->
        _state.update { it.copy(isMusicDucked = ducked) }
    }
    private val dspProcessor = LiveMicDspProcessor { speaking ->
        handleHumanSpeakingChanged(speaking)
    }
    private val wavRecorder = LiveMicWavRecorder(appCtx)

    private val nativeSpeakingListener = object : LiveMicNativeBridge.SpeakingListener {
        override fun onHumanSpeakingChanged(speaking: Boolean) {
            handleHumanSpeakingChanged(speaking)
        }
    }

    private val _state = MutableStateFlow(
        LiveMicUiState(
            volumeTriggerEnabled = prefs.getBoolean(KEY_VOLUME_TRIGGER, false),
            lockScreenHudEnabled = prefs.getBoolean(KEY_LOCK_SCREEN_HUD, true),
            preferOboeNative = prefs.getBoolean(KEY_PREFER_OBOE, true),
            talkoverDuckingEnabled = prefs.getBoolean(KEY_TALKOVER_ENABLED, true),
            talkoverDuckLevelPercent = prefs.getFloat(KEY_TALKOVER_LEVEL_PCT, 22f).coerceIn(15f, 40f),
            talkoverStreamFallbackEnabled = prefs.getBoolean(KEY_TALKOVER_STREAM_FALLBACK, false),
            keepBroadcastInBackground = prefs.getBoolean(KEY_KEEP_BROADCAST_BG, false),
            savedRecordings = wavRecorder.listSavedRecordings()
        )
    )
    val state: StateFlow<LiveMicUiState> = _state.asStateFlow()

    private val _telemetry = MutableStateFlow(LiveMicTelemetry())
    val telemetry: StateFlow<LiveMicTelemetry> = _telemetry.asStateFlow()

    private val router = LiveMicAudioRouter(appCtx) { route ->
        handleRouteUpdate(route)
    }

    private val fallbackRunning = AtomicBoolean(false)
    private val mutedFlag = AtomicBoolean(false)
    private val safetyAttenFlag = AtomicBoolean(false)
    private val recordingFlag = AtomicBoolean(false)

    private var fallbackThread: Thread? = null
    private var telemetryJob: Job? = null
    private var recorderDrainJob: Job? = null
    private var recordingStartMs: Long = 0L

    private val nativeTelemetryBuf = FloatArray(27)
    private val nativeRecBuf = FloatArray(2048)

    private var activeNativeOboe = false
    private var currentSampleRate = 48000

    /**
     * Strict section isolation: hardware Volume Up/Down keys are ONLY intercepted when the user
     * is inside the dedicated Live Mic section (or explicitly enabled "Keep Broadcast Active").
     */
    val shouldInterceptVolumeKeys: Boolean
        get() {
            val st = _state.value
            return st.volumeTriggerEnabled && (st.isInLiveMicSection || st.keepBroadcastInBackground)
        }

    init {
        duckingController.configure(
            enabled = _state.value.talkoverDuckingEnabled,
            duckLevelPercent = _state.value.talkoverDuckLevelPercent,
            streamFallbackEnabled = _state.value.talkoverStreamFallbackEnabled
        )
    }

    fun attachDspEngine(dspEngine: com.equiliser.dsp.audio.DspEngineManager) {
        duckingController.attachDspEngine(dspEngine)
    }

    fun enterLiveMicSection() {
        router.startMonitoring()
        _state.update { it.copy(isInLiveMicSection = true) }
        handleRouteUpdate(router.resolveCurrentRoute())
    }

    fun exitLiveMicSection() {
        _state.update { it.copy(isInLiveMicSection = false) }
        if (!_state.value.keepBroadcastInBackground) {
            stopLive(triggerHaptic = false)
            duckingController.releaseImmediate()
            router.stopMonitoring()
            com.equiliser.dsp.service.LiveMicForegroundService.stopService(appCtx)
        }
    }

    private fun handleHumanSpeakingChanged(speaking: Boolean) {
        val activeSpeaking = speaking && _state.value.isLive && !_state.value.isMuted
        _state.update { it.copy(isHumanSpeaking = activeSpeaking) }
        duckingController.onHumanSpeakingChanged(activeSpeaking)
    }

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appCtx,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun startLive(triggerHaptic: Boolean = true): Boolean {
        if (!hasRecordAudioPermission()) {
            _state.update {
                it.copy(
                    errorMessage = "Microphone permission is required for Live Mic / Megaphone.",
                    isLive = false,
                    isStarting = false
                )
            }
            return false
        }

        if (_state.value.isLive && !_state.value.isMuted) {
            return true
        }

        // If already running but muted, unmute instantaneously (<1ms).
        if (_state.value.isLive && _state.value.isMuted) {
            setMuted(false, triggerHaptic = triggerHaptic)
            return true
        }

        _state.update { it.copy(isStarting = true, errorMessage = null, statusNote = null) }

        val route = router.resolveCurrentRoute()
        val safetyAtten = !route.hasExternalSpeaker
        safetyAttenFlag.set(safetyAtten)
        mutedFlag.set(false)

        router.applyBluetoothMicRoutingIfNeeded(_state.value.inputSource)
        val params = _state.value.params
        val useNative = _state.value.preferOboeNative && LiveMicNativeBridge.libraryLoaded

        val started = if (useNative) {
            nativeBridge.setSpeakingListener(nativeSpeakingListener)
            nativeBridge.applyParams(params)
            nativeBridge.setSafetyAttenuation(safetyAtten)
            nativeBridge.setMuted(false)
            val ok = nativeBridge.start(
                inputDeviceId = route.inputDeviceId,
                outputDeviceId = route.outputDeviceId,
                isBluetoothOutput = route.isBluetoothOutput
            )
            if (ok) {
                activeNativeOboe = true
                true
            } else {
                activeNativeOboe = false
                startFallbackEngine(route, params)
            }
        } else {
            activeNativeOboe = false
            startFallbackEngine(route, params)
        }

        if (!started) {
            router.releaseBluetoothMicRouting()
            _state.update {
                it.copy(
                    isLive = false,
                    isStarting = false,
                    errorMessage = "Unable to initialize low-latency microphone stream. Check if another app is using the mic."
                )
            }
            return false
        }

        _state.update {
            it.copy(
                isLive = true,
                isMuted = false,
                isStarting = false,
                usingOboeNative = activeNativeOboe,
                routeInfo = route,
                safetyWarningActive = !route.hasExternalSpeaker,
                safetyAttenuationApplied = safetyAtten,
                engineBackendLabel = if (activeNativeOboe) {
                    "Oboe C++ • AAudio Low-Latency"
                } else {
                    "Kotlin Low-Latency • Hardware AEC"
                },
                statusNote = if (!route.hasExternalSpeaker) {
                    "No external speaker detected — auto-attenuated -20 dB to prevent feedback"
                } else {
                    "LIVE ON AIR • ${route.inputDeviceName} → ${route.outputDeviceName}"
                }
            )
        }

        startTelemetryLoop()
        if (triggerHaptic) playHapticMicOn()
        return true
    }

    fun stopLive(triggerHaptic: Boolean = true) {
        if (recordingFlag.get()) {
            stopRecording()
        }
        telemetryJob?.cancel()
        telemetryJob = null

        if (activeNativeOboe) {
            nativeBridge.setSpeakingListener(null)
            nativeBridge.stop()
            activeNativeOboe = false
        }
        stopFallbackEngine()
        duckingController.releaseImmediate()
        router.releaseBluetoothMicRouting()

        mutedFlag.set(false)
        _telemetry.value = LiveMicTelemetry()
        _state.update {
            it.copy(
                isLive = false,
                isMuted = false,
                isStarting = false,
                usingOboeNative = false,
                hardwareAecActive = false,
                hardwareNsActive = false,
                isHumanSpeaking = false,
                isMusicDucked = false,
                engineBackendLabel = "Standby",
                statusNote = "MUTED • Engine stopped"
            )
        }
        if (triggerHaptic) playHapticMicOff()
    }

    fun setMuted(muted: Boolean, triggerHaptic: Boolean = false) {
        mutedFlag.set(muted)
        if (activeNativeOboe) {
            nativeBridge.setMuted(muted)
        }
        if (muted) {
            duckingController.releaseImmediate()
            _telemetry.value = LiveMicTelemetry(latencyMs = _telemetry.value.latencyMs)
        }
        _state.update {
            it.copy(
                isMuted = muted,
                isHumanSpeaking = if (muted) false else it.isHumanSpeaking,
                isMusicDucked = if (muted) false else it.isMusicDucked,
                statusNote = if (muted) "MUTED • Standby (Instant resume)" else "LIVE ON AIR"
            )
        }
        if (triggerHaptic) {
            if (muted) playHapticMicOff() else playHapticMicOn()
        }
    }

    fun toggleLive() {
        if (_state.value.isLive && !_state.value.isMuted) {
            setMuted(true, triggerHaptic = true)
        } else {
            startLive(triggerHaptic = true)
        }
    }

    fun triggerPanicMute() {
        setMuted(true, triggerHaptic = true)
        _state.update { it.copy(statusNote = "PANIC MUTE ENGAGED — Move mic away from speaker") }
    }

    fun selectPreset(preset: LiveMicPreset) {
        _state.update {
            it.copy(
                activePreset = preset,
                params = preset.params
            )
        }
        pushParams(preset.params)
    }

    fun updateParams(transform: (LiveMicParams) -> LiveMicParams) {
        val next = transform(_state.value.params)
        _state.update { it.copy(params = next) }
        pushParams(next)
    }

    private fun pushParams(params: LiveMicParams) {
        dspProcessor.updateParams(params)
        if (activeNativeOboe) {
            nativeBridge.applyParams(params)
        }
    }

    fun setInputSource(source: LiveMicInputSource) {
        val route = router.setPreferences(source, _state.value.outputTarget)
        _state.update { it.copy(inputSource = source, routeInfo = route) }
        if (_state.value.isLive) {
            val wasMuted = _state.value.isMuted
            stopLive(triggerHaptic = false)
            startLive(triggerHaptic = false)
            if (wasMuted) setMuted(true, triggerHaptic = false)
        }
    }

    fun setOutputTarget(target: LiveMicOutputTarget) {
        val route = router.setPreferences(_state.value.inputSource, target)
        val safetyAtten = !route.hasExternalSpeaker
        safetyAttenFlag.set(safetyAtten)
        if (activeNativeOboe) {
            nativeBridge.setSafetyAttenuation(safetyAtten)
        }
        _state.update {
            it.copy(
                outputTarget = target,
                routeInfo = route,
                safetyWarningActive = !route.hasExternalSpeaker,
                safetyAttenuationApplied = safetyAtten
            )
        }
        if (_state.value.isLive) {
            val wasMuted = _state.value.isMuted
            stopLive(triggerHaptic = false)
            startLive(triggerHaptic = false)
            if (wasMuted) setMuted(true, triggerHaptic = false)
        }
    }

    fun overrideSafetyAttenuation(allowFullGainOnPhoneSpeaker: Boolean) {
        val applyAtten = !_state.value.routeInfo.hasExternalSpeaker && !allowFullGainOnPhoneSpeaker
        safetyAttenFlag.set(applyAtten)
        if (activeNativeOboe) {
            nativeBridge.setSafetyAttenuation(applyAtten)
        }
        _state.update { it.copy(safetyAttenuationApplied = applyAtten) }
    }

    fun setVolumeTriggerEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOLUME_TRIGGER, enabled).apply()
        _state.update { it.copy(volumeTriggerEnabled = enabled) }
    }

    fun setLockScreenHudEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOCK_SCREEN_HUD, enabled).apply()
        _state.update { it.copy(lockScreenHudEnabled = enabled) }
    }

    fun setPreferOboeNative(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_OBOE, enabled).apply()
        _state.update { it.copy(preferOboeNative = enabled) }
    }

    fun setKeepBroadcastInBackground(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_BROADCAST_BG, enabled).apply()
        _state.update { it.copy(keepBroadcastInBackground = enabled) }
    }

    fun setTalkoverDuckingEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_TALKOVER_ENABLED, enabled).apply()
        _state.update { it.copy(talkoverDuckingEnabled = enabled) }
        duckingController.configure(
            enabled = enabled,
            duckLevelPercent = _state.value.talkoverDuckLevelPercent,
            streamFallbackEnabled = _state.value.talkoverStreamFallbackEnabled
        )
    }

    fun setTalkoverDuckLevelPercent(percent: Float) {
        val clamped = percent.coerceIn(15f, 40f)
        prefs.edit().putFloat(KEY_TALKOVER_LEVEL_PCT, clamped).apply()
        _state.update { it.copy(talkoverDuckLevelPercent = clamped) }
        duckingController.configure(
            enabled = _state.value.talkoverDuckingEnabled,
            duckLevelPercent = clamped,
            streamFallbackEnabled = _state.value.talkoverStreamFallbackEnabled
        )
    }

    fun setTalkoverStreamFallbackEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_TALKOVER_STREAM_FALLBACK, enabled).apply()
        _state.update { it.copy(talkoverStreamFallbackEnabled = enabled) }
        duckingController.configure(
            enabled = _state.value.talkoverDuckingEnabled,
            duckLevelPercent = _state.value.talkoverDuckLevelPercent,
            streamFallbackEnabled = enabled
        )
    }

    fun toggleRecording(): Boolean {
        return if (_state.value.isRecording) {
            stopRecording()
            false
        } else {
            startRecording()
        }
    }

    fun startRecording(): Boolean {
        if (!_state.value.isLive) {
            _state.update { it.copy(errorMessage = "Start Live Mic before enabling local recording.") }
            return false
        }
        val out = wavRecorder.start(currentSampleRate) ?: run {
            _state.update { it.copy(errorMessage = "Unable to create WAV recording file.") }
            return false
        }
        recordingStartMs = SystemClock.elapsedRealtime()
        recordingFlag.set(true)
        if (activeNativeOboe) {
            nativeBridge.setRecordingEnabled(true)
            recorderDrainJob?.cancel()
            recorderDrainJob = scope.launch(Dispatchers.IO) {
                while (isActive && recordingFlag.get() && activeNativeOboe) {
                    val read = nativeBridge.readRecordedPcm(nativeRecBuf, nativeRecBuf.size)
                    if (read > 0) {
                        wavRecorder.writeFloatSamples(nativeRecBuf, read)
                    } else {
                        delay(15L)
                    }
                }
            }
        }
        _state.update {
            it.copy(
                isRecording = true,
                recordingElapsedSec = 0L,
                statusNote = "Recording live boosted vocal → ${out.name}"
            )
        }
        return true
    }

    fun stopRecording() {
        recordingFlag.set(false)
        if (activeNativeOboe) {
            nativeBridge.setRecordingEnabled(false)
        }
        recorderDrainJob?.cancel()
        recorderDrainJob = null
        val saved = wavRecorder.stop()
        _state.update {
            it.copy(
                isRecording = false,
                recordingElapsedSec = 0L,
                lastSavedRecordingPath = saved?.absolutePath ?: it.lastSavedRecordingPath,
                savedRecordings = wavRecorder.listSavedRecordings(),
                statusNote = if (saved != null) "Saved WAV: ${saved.name}" else it.statusNote
            )
        }
    }

    fun deleteRecording(path: String) {
        if (wavRecorder.deleteRecording(path)) {
            _state.update { it.copy(savedRecordings = wavRecorder.listSavedRecordings()) }
        }
    }

    fun refreshRoutes() {
        handleRouteUpdate(router.resolveCurrentRoute())
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    private fun handleRouteUpdate(route: LiveMicRouteInfo) {
        val safetyAtten = !route.hasExternalSpeaker
        safetyAttenFlag.set(safetyAtten)
        if (activeNativeOboe) {
            nativeBridge.setSafetyAttenuation(safetyAtten)
        }
        _state.update {
            it.copy(
                routeInfo = route,
                safetyWarningActive = !route.hasExternalSpeaker,
                safetyAttenuationApplied = if (it.isLive) safetyAtten else it.safetyAttenuationApplied
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startFallbackEngine(route: LiveMicRouteInfo, params: LiveMicParams): Boolean {
        if (fallbackRunning.get()) return true

        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nativeSr = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
        val nativeFramesPerBurst = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()
        val sr = (nativeSr ?: 48000).coerceIn(16000, 48000)
        val burstFrames = (nativeFramesPerBurst ?: 192).coerceIn(64, 1024)
        currentSampleRate = sr

        val minInBytes = AudioRecord.getMinBufferSize(
            sr,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(burstFrames * 4 * 2)
        val minOutBytes = AudioTrack.getMinBufferSize(
            sr,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(burstFrames * 8 * 2)

        val inBufBytes = if (route.isBluetoothOutput) max(minInBytes, burstFrames * 4 * 4) else max(minInBytes, burstFrames * 4 * 2)
        val outBufBytes = if (route.isBluetoothOutput) max(minOutBytes, burstFrames * 8 * 4) else max(minOutBytes, burstFrames * 8 * 2)

        val recorder = runCatching {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .build()
                )
                .setBufferSizeInBytes(inBufBytes)
                .build()
        }.getOrNull() ?: return false

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return false
        }

        // Attach preferred microphone input device when available.
        router.findInputDeviceInfo(_state.value.inputSource)?.let { dev ->
            runCatching { recorder.setPreferredDevice(dev) }
        }

        // Attach Hardware Acoustic Echo Canceler & Noise Suppressor on input session.
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        var hwAgc: AutomaticGainControl? = null
        var aecActive = false
        var nsActive = false
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.also {
                    it.enabled = true
                    aecActive = it.enabled
                }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(recorder.audioSessionId)?.also {
                    it.enabled = true
                    nsActive = it.enabled
                }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                // Disable OS AGC so our custom whisper-boost AGC+compressor controls gain smoothly.
                hwAgc = AutomaticGainControl.create(recorder.audioSessionId)?.also {
                    it.enabled = false
                }
            }
        }

        // Use a dedicated isolated session ID so Equalizer Pro's global Session 0 DynamicsProcessing
        // does not add latency or double-boost the Live Mic voice.
        val isolatedSessionId = am.generateAudioSessionId()
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .build()
                )
                .setBufferSizeInBytes(outBufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setSessionId(isolatedSessionId)
                .build()
        }.getOrNull()

        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { aec?.release() }
            runCatching { ns?.release() }
            runCatching { hwAgc?.release() }
            runCatching { track?.release() }
            recorder.release()
            return false
        }

        router.findOutputDeviceInfo(_state.value.outputTarget)?.let { dev ->
            runCatching { track.setPreferredDevice(dev) }
        }

        dspProcessor.prepare(sr)
        dspProcessor.updateParams(params)

        _state.update {
            it.copy(
                hardwareAecActive = aecActive,
                hardwareNsActive = nsActive
            )
        }

        fallbackRunning.set(true)
        val estimatedLatencyMs = ((burstFrames * (if (route.isBluetoothOutput) 4f else 2f)) / sr.toFloat()) * 1000f * 1.6f
        _telemetry.update { it.copy(latencyMs = estimatedLatencyMs) }

        fallbackThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val inMono = FloatArray(burstFrames)
            val outMono = FloatArray(burstFrames)
            val outStereo = FloatArray(burstFrames * 2)

            runCatching {
                recorder.startRecording()
                track.play()
                while (fallbackRunning.get()) {
                    val read = recorder.read(inMono, 0, burstFrames, AudioRecord.READ_BLOCKING)
                    if (read <= 0) continue

                    dspProcessor.processBlock(
                        input = inMono,
                        output = outMono,
                        numFrames = read,
                        muted = mutedFlag.get(),
                        safetyAttenuation = safetyAttenFlag.get()
                    )

                    var dst = 0
                    for (i in 0 until read) {
                        val s = outMono[i]
                        outStereo[dst++] = s
                        outStereo[dst++] = s
                    }
                    track.write(outStereo, 0, read * 2, AudioTrack.WRITE_NON_BLOCKING)

                    if (recordingFlag.get()) {
                        wavRecorder.writeFloatSamples(outMono, read)
                    }
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(errorMessage = "Audio thread stopped: ${err.message ?: "device error"}")
                }
            }.also {
                runCatching { track.stop() }
                runCatching { track.release() }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { hwAgc?.release() }
                fallbackRunning.set(false)
            }
        }, "LiveMic-LowLatency-DSP").apply {
            isDaemon = true
            start()
        }

        return true
    }

    private fun stopFallbackEngine() {
        fallbackRunning.set(false)
        val t = fallbackThread
        fallbackThread = null
        if (t != null && t.isAlive) {
            runCatching { t.join(450L) }
        }
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            while (isActive && _state.value.isLive) {
                if (activeNativeOboe) {
                    if (nativeBridge.readTelemetry(nativeTelemetryBuf)) {
                        val speaking = nativeTelemetryBuf[26] > 0.5f && !_state.value.isMuted
                        _telemetry.value = LiveMicTelemetry(
                            inputRms = nativeTelemetryBuf[0],
                            outputRms = if (speaking) nativeTelemetryBuf[1] else 0f,
                            outputPeak = if (speaking) nativeTelemetryBuf[2] else 0f,
                            gainReductionDb = nativeTelemetryBuf[3],
                            agcBoostDb = nativeTelemetryBuf[4],
                            feedbackFreqHz = nativeTelemetryBuf[5],
                            activeNotches = nativeTelemetryBuf[6].toInt(),
                            howlingDetected = nativeTelemetryBuf[7] > 0.5f,
                            gateOpen = nativeTelemetryBuf[8] > 0.5f && speaking,
                            isHumanSpeaking = speaking,
                            latencyMs = nativeTelemetryBuf[9],
                            spectrum16 = if (speaking) {
                                List(16) { idx -> nativeTelemetryBuf[10 + idx] }
                            } else {
                                List(16) { 0f }
                            }
                        )
                    }
                } else {
                    val speaking = dspProcessor.isHumanSpeaking && !_state.value.isMuted
                    _telemetry.value = _telemetry.value.copy(
                        inputRms = dspProcessor.lastInputRms,
                        outputRms = if (speaking) dspProcessor.lastOutputRms else 0f,
                        outputPeak = if (speaking) dspProcessor.lastOutputPeak else 0f,
                        gainReductionDb = dspProcessor.lastGainReductionDb,
                        agcBoostDb = dspProcessor.lastAgcBoostDb,
                        feedbackFreqHz = dspProcessor.lastDetectedFeedbackHz,
                        activeNotches = dspProcessor.lastActiveNotches,
                        howlingDetected = dspProcessor.isHowling,
                        gateOpen = dspProcessor.isGateOpen && speaking,
                        isHumanSpeaking = speaking,
                        spectrum16 = if (speaking) {
                            List(16) { idx -> dspProcessor.spectrum16[idx] }
                        } else {
                            List(16) { 0f }
                        }
                    )
                }

                if (_state.value.isRecording && recordingStartMs > 0L) {
                    val elapsedSec = ((SystemClock.elapsedRealtime() - recordingStartMs) / 1000L).coerceAtLeast(0L)
                    if (elapsedSec != _state.value.recordingElapsedSec) {
                        _state.update { it.copy(recordingElapsedSec = elapsedSec) }
                    }
                }
                delay(16L) // ~60fps visualizer & telemetry cadence
            }
        }
    }

    /** Double crisp tick for Mic ON. */
    fun playHapticMicOn() {
        runCatching {
            val vib = resolveVibrator() ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val timings = longArrayOf(0L, 28L, 65L, 38L)
                val amplitudes = intArrayOf(0, 190, 0, 255)
                vib.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(longArrayOf(0L, 28L, 65L, 38L), -1)
            }
        }
    }

    /** Single longer tick for Mic OFF / Muted. */
    fun playHapticMicOff() {
        runCatching {
            val vib = resolveVibrator() ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(95L, 175))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(95L)
            }
        }
    }

    private fun resolveVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = appCtx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appCtx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    fun release() {
        stopLive(triggerHaptic = false)
        duckingController.releaseImmediate()
        router.stopMonitoring()
        nativeBridge.setSpeakingListener(null)
        nativeBridge.close()
    }

    companion object {
        private const val PREFS_NAME = "live_mic_prefs"
        private const val KEY_VOLUME_TRIGGER = "volume_trigger_enabled"
        private const val KEY_LOCK_SCREEN_HUD = "lock_screen_hud_enabled"
        private const val KEY_PREFER_OBOE = "prefer_oboe_native"
        private const val KEY_TALKOVER_ENABLED = "talkover_ducking_enabled"
        private const val KEY_TALKOVER_LEVEL_PCT = "talkover_duck_level_pct"
        private const val KEY_TALKOVER_STREAM_FALLBACK = "talkover_stream_fallback_enabled"
        private const val KEY_KEEP_BROADCAST_BG = "keep_broadcast_in_background"
    }
}
