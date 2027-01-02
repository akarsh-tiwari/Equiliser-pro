package com.equiliser.dsp.audio.mic

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRouting
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import com.equiliser.dsp.audio.AudioRouteFilter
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
 * - Guarantees strictly ONE audio engine runs at a time (either C++ Oboe OR Kotlin fallback).
 * - Enforces deterministic independent Input (Mic) & Output (Speaker/Earphone) routing
 *   (Case A: non-BT mic -> ANY output with MODE_NORMAL & no low-latency on A2DP;
 *    Case B: BT SCO/BLE mic -> ANY output with bounded SCO wait + live route verification).
 * - Protects against Phone-to-Phone feedback whenever actual routed input is TYPE_BUILTIN_MIC
 *   AND actual routed output is TYPE_BUILTIN_SPEAKER (-24 dB cap + gate + anti-howl notches).
 * - Provides a single idempotent, instant `stopLive()` teardown path used by UI, Lock-Screen HUD,
 *   Notification Stop action, and tab exit.
 */
class LiveMicController(context: Context) {

    private val appCtx = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val engineLock = Any()

    private val nativeBridge = LiveMicNativeBridge()
    private val duckingController = AudioDuckingController(appCtx) { ducked ->
        _state.update { it.copy(isMusicDucked = ducked) }
    }
    private val dspProcessor = LiveMicDspProcessor { speaking ->
        handleHumanSpeakingChanged(speaking)
    }
    private val wavRecorder = LiveMicWavRecorder(appCtx)
    val volumeObserver = SystemVolumeObserver(appCtx)
    val volumeState: StateFlow<SystemVolumeState> = volumeObserver.state

    private val nativeSpeakingListener = object : LiveMicNativeBridge.SpeakingListener {
        override fun onHumanSpeakingChanged(speaking: Boolean) {
            handleHumanSpeakingChanged(speaking)
        }
    }

    private val savedInputKey = prefs.getString(KEY_INPUT_DEVICE_KEY, AudioRouteFilter.KEY_AUTO) ?: AudioRouteFilter.KEY_AUTO
    private val savedOutputKey = prefs.getString(KEY_OUTPUT_DEVICE_KEY, AudioRouteFilter.KEY_AUTO) ?: AudioRouteFilter.KEY_AUTO

    private val _state = MutableStateFlow(
        LiveMicUiState(
            volumeTriggerEnabled = prefs.getBoolean(KEY_VOLUME_TRIGGER, false),
            lockScreenHudEnabled = prefs.getBoolean(KEY_LOCK_SCREEN_HUD, true),
            preferOboeNative = prefs.getBoolean(KEY_PREFER_OBOE, true),
            talkoverDuckingEnabled = prefs.getBoolean(KEY_TALKOVER_ENABLED, true),
            talkoverDuckLevelPercent = prefs.getFloat(KEY_TALKOVER_LEVEL_PCT, 22f).coerceIn(15f, 40f),
            talkoverStreamFallbackEnabled = prefs.getBoolean(KEY_TALKOVER_STREAM_FALLBACK, false),
            keepBroadcastInBackground = prefs.getBoolean(KEY_KEEP_BROADCAST_BG, false),
            selectedInputDeviceKey = savedInputKey,
            selectedOutputDeviceKey = savedOutputKey,
            savedRecordings = wavRecorder.listSavedRecordings()
        )
    )
    val state: StateFlow<LiveMicUiState> = _state.asStateFlow()

    private val _telemetry = MutableStateFlow(LiveMicTelemetry())
    val telemetry: StateFlow<LiveMicTelemetry> = _telemetry.asStateFlow()

    private val router = LiveMicAudioRouter(appCtx) { route, fallbackNote ->
        handleRouteUpdate(route, fallbackNote)
    }

    private val fallbackRunning = AtomicBoolean(false)
    private val mutedFlag = AtomicBoolean(false)
    private val safetyAttenFlag = AtomicBoolean(false)
    private val recordingFlag = AtomicBoolean(false)
    private val speakerOverrideAttempted = AtomicBoolean(false)

    @Volatile
    private var fallbackThread: Thread? = null
    private var telemetryJob: Job? = null
    private var recorderDrainJob: Job? = null
    private var restartJob: Job? = null
    private var recordingStartMs: Long = 0L

    private val nativeTelemetryBuf = FloatArray(27)
    private val nativeDeviceIdsBuf = IntArray(2)
    private val nativeRecBuf = FloatArray(2048)

    @Volatile
    private var activeNativeOboe = false
    @Volatile
    private var currentSampleRate = 48000
    @Volatile
    private var activeRecordRef: AudioRecord? = null
    @Volatile
    private var activeTrackRef: AudioTrack? = null
    @Volatile
    private var recordRoutingListener: AudioRouting.OnRoutingChangedListener? = null
    @Volatile
    private var trackRoutingListener: AudioRouting.OnRoutingChangedListener? = null
    @Volatile
    private var userAllowedFullGainPhoneSpeaker = false

    /**
     * Hardware Volume Up/Down keys are ONLY intercepted as mic ON/MUTE triggers when the user
     * explicitly enabled that toggle AND is inside Live Mic (or keeping broadcast active).
     * When disabled (default), hardware buttons adjust STREAM_MUSIC volume smoothly everywhere.
     */
    val shouldInterceptVolumeKeys: Boolean
        get() {
            val st = _state.value
            return st.volumeTriggerEnabled && (st.isInLiveMicSection || st.keepBroadcastInBackground)
        }

    init {
        router.setExplicitDeviceKeys(savedInputKey, savedOutputKey)
        duckingController.configure(
            enabled = _state.value.talkoverDuckingEnabled,
            duckLevelPercent = _state.value.talkoverDuckLevelPercent,
            streamFallbackEnabled = _state.value.talkoverStreamFallbackEnabled
        )
        scope.launch {
            volumeObserver.state.collect { vol ->
                val targetGain = if (vol.isMuted) 0f else 1f
                dspProcessor.setOutputVolumeGain(targetGain)
            }
        }
    }

    fun attachDspEngine(dspEngine: com.equiliser.dsp.audio.DspEngineManager) {
        duckingController.attachDspEngine(dspEngine)
    }

    fun enterLiveMicSection() {
        volumeObserver.start()
        router.startMonitoring()
        _state.update { it.copy(isInLiveMicSection = true) }
        handleRouteUpdate(router.resolveCurrentRoute(), null)
    }

    fun exitLiveMicSection() {
        _state.update { it.copy(isInLiveMicSection = false) }
        if (!_state.value.keepBroadcastInBackground) {
            stopLive(triggerHaptic = false)
            router.stopMonitoring()
            com.equiliser.dsp.service.LiveMicForegroundService.stopService(appCtx)
        }
    }

    fun adjustSystemVolume(direction: Int, showSystemUi: Boolean = true) {
        volumeObserver.adjustVolume(direction, showSystemUi = showSystemUi)
    }

    fun setSystemVolumePercent(percent01: Float, showSystemUi: Boolean = false) {
        volumeObserver.setVolumePercent(percent01, showSystemUi = showSystemUi)
    }

    fun notifyVolumeKeyPulse(direction: Int) {
        volumeObserver.notifyHardwareKeyPulse(direction)
    }

    fun clearRouteFallbackAlert() {
        _state.update { it.copy(routeFallbackAlert = null) }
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

        if (_state.value.isLive && !_state.value.isMuted && (activeNativeOboe || fallbackRunning.get())) {
            return true
        }

        // If already running cleanly but muted, unmute with smooth 20ms ramp.
        if (_state.value.isLive && _state.value.isMuted && (activeNativeOboe || fallbackRunning.get())) {
            setMuted(false, triggerHaptic = triggerHaptic)
            return true
        }

        synchronized(engineLock) {
            // Ensure zero leftover engines before starting (prevents double-engine feedback!).
            stopAllEnginesLocked()

            _state.update { it.copy(isStarting = true, errorMessage = null, statusNote = null) }
            speakerOverrideAttempted.set(false)
            volumeObserver.start()

            val route = router.resolveCurrentRoute()
            val targetInput = router.findInputDeviceInfo(_state.value.inputSource, _state.value.selectedInputDeviceKey)
            val targetOutput = router.findOutputDeviceInfo(_state.value.outputTarget, _state.value.selectedOutputDeviceKey)

            val safetyAtten = shouldApplySafetyAttenuation(route)
            safetyAttenFlag.set(safetyAtten)
            mutedFlag.set(false)

            // Apply deterministic HAL mode routing (Case A MODE_NORMAL vs Case B BT SCO/BLE mic).
            router.applyHalRoutingForStart(
                targetInput = targetInput,
                targetOutput = targetOutput,
                onScoStateWaiting = { waiting ->
                    _state.update { it.copy(scoConnecting = waiting) }
                }
            )

            // Arm strict feedback guard DSP settings automatically when Phone Mic -> Phone Speaker.
            val effectiveParams = if (safetyAtten) {
                _state.value.params.copy(
                    noiseGateEnabled = true,
                    strictVoiceVadEnabled = true,
                    autoNotchEnabled = true,
                    panicDuckingEnabled = true,
                    freqShiftEnabled = true
                )
            } else {
                _state.value.params
            }

            // Use Oboe C++ engine when available & preferred (now supports BT A2DP safely via
            // PerformanceMode::None + Shared + Usage::Media + separate isBluetoothInput flag).
            val tryOboeNative = _state.value.preferOboeNative && LiveMicNativeBridge.libraryLoaded

            val started = if (tryOboeNative) {
                nativeBridge.setSpeakingListener(nativeSpeakingListener)
                nativeBridge.applyParams(effectiveParams)
                nativeBridge.setSafetyAttenuation(safetyAtten)
                nativeBridge.setMuted(false)
                val ok = nativeBridge.start(
                    inputDeviceId = route.inputDeviceId,
                    outputDeviceId = route.outputDeviceId,
                    isBluetoothInput = route.isBluetoothInput,
                    isBluetoothOutput = route.isBluetoothOutput
                )
                if (ok) {
                    activeNativeOboe = true
                    // Verify real hardware route IDs reported by Oboe streams.
                    verifyOboeHardwareRouting()
                    true
                } else {
                    nativeBridge.stop()
                    nativeBridge.setSpeakingListener(null)
                    activeNativeOboe = false
                    startFallbackEngine(route, targetInput, targetOutput, effectiveParams)
                }
            } else {
                activeNativeOboe = false
                startFallbackEngine(route, targetInput, targetOutput, effectiveParams)
            }

            if (!started) {
                stopAllEnginesLocked()
                router.releaseBluetoothMicRouting(restorePreviousMode = true)
                _state.update {
                    it.copy(
                        isLive = false,
                        isMuted = false,
                        isStarting = false,
                        scoConnecting = false,
                        usingOboeNative = false,
                        engineBackendLabel = "Standby",
                        errorMessage = "Unable to initialize microphone stream. Check if another app is using the mic."
                    )
                }
                return false
            }

            _state.update {
                it.copy(
                    isLive = true,
                    isMuted = false,
                    isStarting = false,
                    scoConnecting = false,
                    usingOboeNative = activeNativeOboe,
                    routeInfo = it.routeInfo.copy(
                        inputDeviceId = route.inputDeviceId,
                        inputDeviceType = route.inputDeviceType,
                        inputDeviceName = route.inputDeviceName,
                        inputDeviceNameHi = route.inputDeviceNameHi,
                        inputDeviceKey = route.inputDeviceKey,
                        outputDeviceId = route.outputDeviceId,
                        outputDeviceType = route.outputDeviceType,
                        outputDeviceName = route.outputDeviceName,
                        outputDeviceNameHi = route.outputDeviceNameHi,
                        outputDeviceKey = route.outputDeviceKey,
                        hasExternalSpeaker = route.hasExternalSpeaker,
                        isBluetoothInput = route.isBluetoothInput,
                        isBluetoothOutput = route.isBluetoothOutput,
                        isWiredOutput = route.isWiredOutput,
                        hasWiredMic = route.hasWiredMic,
                        hasBluetoothMic = route.hasBluetoothMic,
                        avoidLowLatencyOutput = route.avoidLowLatencyOutput,
                        availableInputsSummary = route.availableInputsSummary,
                        availableInputEndpoints = route.availableInputEndpoints,
                        availableOutputEndpoints = route.availableOutputEndpoints
                    ),
                    safetyWarningActive = route.isPhoneToPhoneFeedbackGuard,
                    safetyAttenuationApplied = safetyAtten,
                    engineBackendLabel = if (activeNativeOboe) {
                        if (route.isBluetoothOutput) "Oboe C++ • BT A2DP Media Route" else "Oboe C++ • AAudio Low-Latency"
                    } else if (route.isBluetoothOutput) {
                        "HQ Media Route • BT Anti-Leak"
                    } else {
                        "Low-Latency DSP • Verified Route"
                    },
                    statusNote = when {
                        route.isPhoneToPhoneFeedbackGuard && safetyAtten ->
                            "Phone-Speaker Feedback Guard active (-24 dB cap + gate + notches)"
                        route.isDualBtRadioConflict ->
                            "BT single-radio limitation detected — check verified route"
                        else ->
                            "ON AIR • ${route.inputDeviceName} → ${route.outputDeviceName}"
                    }
                )
            }

            startTelemetryLoop()
            if (triggerHaptic) playHapticMicOn()
            return true
        }
    }

    /**
     * Authoritative, idempotent, instant teardown path used by:
     * LiveMicTab Stop button, LiveMicLockScreenActivity Stop button,
     * Notification Stop action, and tab-exit cleanup.
     */
    fun stopLive(triggerHaptic: Boolean = true) {
        restartJob?.cancel()
        restartJob = null

        if (recordingFlag.get()) {
            stopRecording()
        }
        telemetryJob?.cancel()
        telemetryJob = null
        recorderDrainJob?.cancel()
        recorderDrainJob = null

        mutedFlag.set(true)

        synchronized(engineLock) {
            stopAllEnginesLocked()
        }

        duckingController.releaseImmediate()
        router.releaseBluetoothMicRouting(restorePreviousMode = true)
        dspProcessor.reset()

        mutedFlag.set(false)
        _telemetry.value = LiveMicTelemetry()
        _state.update {
            it.copy(
                isLive = false,
                isMuted = false,
                isStarting = false,
                scoConnecting = false,
                usingOboeNative = false,
                hardwareAecActive = false,
                hardwareNsActive = false,
                isHumanSpeaking = false,
                isMusicDucked = false,
                engineBackendLabel = "Standby",
                statusNote = "STOPPED • Engine off"
            )
        }
        if (triggerHaptic) playHapticMicOff()
    }

    private fun stopAllEnginesLocked() {
        // 1. Unconditionally stop native Oboe engine (atomic flag flip first = instant silence).
        nativeBridge.setMuted(true)
        nativeBridge.setRecordingEnabled(false)
        nativeBridge.setSpeakingListener(null)
        nativeBridge.stop()
        activeNativeOboe = false

        // 2. Immediately stop and unblock Kotlin fallback AudioRecord/AudioTrack BEFORE joining thread.
        stopFallbackEngineLocked()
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
        val effective = if (safetyAttenFlag.get()) {
            params.copy(
                noiseGateEnabled = true,
                autoNotchEnabled = true,
                panicDuckingEnabled = true,
                freqShiftEnabled = true
            )
        } else {
            params
        }
        dspProcessor.updateParams(effective)
        if (activeNativeOboe) {
            nativeBridge.applyParams(effective)
        }
    }

    fun selectInputDeviceKey(deviceKey: String) {
        prefs.edit().putString(KEY_INPUT_DEVICE_KEY, deviceKey).apply()
        val route = router.setExplicitDeviceKeys(deviceKey, _state.value.selectedOutputDeviceKey)
        val safetyAtten = shouldApplySafetyAttenuation(route)
        safetyAttenFlag.set(safetyAtten)
        if (activeNativeOboe) {
            nativeBridge.setSafetyAttenuation(safetyAtten)
        }
        _state.update {
            it.copy(
                selectedInputDeviceKey = deviceKey,
                routeInfo = route,
                safetyWarningActive = route.isPhoneToPhoneFeedbackGuard,
                safetyAttenuationApplied = safetyAtten
            )
        }
        restartLiveSmoothlyIfRunning()
    }

    fun selectOutputDeviceKey(deviceKey: String) {
        prefs.edit().putString(KEY_OUTPUT_DEVICE_KEY, deviceKey).apply()
        val route = router.setExplicitDeviceKeys(_state.value.selectedInputDeviceKey, deviceKey)
        val safetyAtten = shouldApplySafetyAttenuation(route)
        safetyAttenFlag.set(safetyAtten)
        if (activeNativeOboe) {
            nativeBridge.setSafetyAttenuation(safetyAtten)
        }
        _state.update {
            it.copy(
                selectedOutputDeviceKey = deviceKey,
                routeInfo = route,
                safetyWarningActive = route.isPhoneToPhoneFeedbackGuard,
                safetyAttenuationApplied = safetyAtten
            )
        }
        restartLiveSmoothlyIfRunning()
    }

    fun setInputSource(source: LiveMicInputSource) {
        val mappedKey = when (source) {
            LiveMicInputSource.AUTO -> AudioRouteFilter.KEY_AUTO
            LiveMicInputSource.PHONE_BOTTOM -> AudioRouteFilter.KEY_PHONE_MIC_BOTTOM
            LiveMicInputSource.PHONE_TOP -> AudioRouteFilter.KEY_PHONE_MIC_TOP
            LiveMicInputSource.WIRED_HEADSET -> router.enumerateInputs().firstOrNull { it.isWiredOrUsb }?.key ?: AudioRouteFilter.KEY_AUTO
            LiveMicInputSource.BLUETOOTH_MIC -> router.enumerateInputs().firstOrNull { it.isBluetooth }?.key ?: AudioRouteFilter.KEY_AUTO
        }
        prefs.edit().putString(KEY_INPUT_DEVICE_KEY, mappedKey).apply()
        val route = router.setPreferences(source, _state.value.outputTarget, mappedKey, _state.value.selectedOutputDeviceKey)
        _state.update {
            it.copy(
                inputSource = source,
                selectedInputDeviceKey = mappedKey,
                routeInfo = route
            )
        }
        restartLiveSmoothlyIfRunning()
    }

    fun setOutputTarget(target: LiveMicOutputTarget) {
        val mappedKey = when (target) {
            LiveMicOutputTarget.AUTO_EXTERNAL -> AudioRouteFilter.KEY_AUTO
            LiveMicOutputTarget.PHONE_SPEAKER -> AudioRouteFilter.KEY_PHONE_SPEAKER
            LiveMicOutputTarget.BLUETOOTH_SPEAKER -> router.enumerateOutputs().firstOrNull { it.isBluetooth }?.key ?: AudioRouteFilter.KEY_AUTO
            LiveMicOutputTarget.WIRED_AUX -> router.enumerateOutputs().firstOrNull { it.isWiredOrUsb }?.key ?: AudioRouteFilter.KEY_AUTO
        }
        prefs.edit().putString(KEY_OUTPUT_DEVICE_KEY, mappedKey).apply()
        val route = router.setPreferences(_state.value.inputSource, target, _state.value.selectedInputDeviceKey, mappedKey)
        val safetyAtten = shouldApplySafetyAttenuation(route)
        safetyAttenFlag.set(safetyAtten)
        if (activeNativeOboe) {
            nativeBridge.setSafetyAttenuation(safetyAtten)
        }
        _state.update {
            it.copy(
                outputTarget = target,
                selectedOutputDeviceKey = mappedKey,
                routeInfo = route,
                safetyWarningActive = route.isPhoneToPhoneFeedbackGuard,
                safetyAttenuationApplied = safetyAtten
            )
        }
        restartLiveSmoothlyIfRunning()
    }

    private fun restartLiveSmoothlyIfRunning() {
        if (!_state.value.isLive) return
        val wasMuted = _state.value.isMuted
        restartJob?.cancel()
        mutedFlag.set(true)
        if (activeNativeOboe) {
            nativeBridge.setMuted(true)
        }
        restartJob = scope.launch(Dispatchers.Main.immediate) {
            delay(28L)
            if (!isActive) return@launch
            stopLive(triggerHaptic = false)
            startLive(triggerHaptic = false)
            if (wasMuted) setMuted(true, triggerHaptic = false)
        }
    }

    fun overrideSafetyAttenuation(allowFullGainOnPhoneSpeaker: Boolean) {
        userAllowedFullGainPhoneSpeaker = allowFullGainOnPhoneSpeaker
        val applyAtten = shouldApplySafetyAttenuation(_state.value.routeInfo)
        safetyAttenFlag.set(applyAtten)
        if (activeNativeOboe) {
            nativeBridge.setSafetyAttenuation(applyAtten)
        }
        pushParams(_state.value.params)
        _state.update { it.copy(safetyAttenuationApplied = applyAtten) }
    }

    private fun shouldApplySafetyAttenuation(route: LiveMicRouteInfo): Boolean {
        return route.isPhoneToPhoneFeedbackGuard && !userAllowedFullGainPhoneSpeaker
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
        volumeObserver.refreshFromSystem()
        handleRouteUpdate(router.resolveCurrentRoute(), null)
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    private fun handleRouteUpdate(route: LiveMicRouteInfo, fallbackNote: String?) {
        val prevState = _state.value
        val fellBackToPhoneLoop = fallbackNote != null &&
            route.isPhoneToPhoneFeedbackGuard &&
            prevState.isLive
        val safetyAtten = fellBackToPhoneLoop || shouldApplySafetyAttenuation(route)
        safetyAttenFlag.set(safetyAtten)
        if (activeNativeOboe) {
            nativeBridge.setSafetyAttenuation(safetyAtten)
        }

        val updatedRoute = if (prevState.isLive && prevState.routeInfo.isRouteVerified) {
            route.copy(
                actualInputDeviceId = prevState.routeInfo.actualInputDeviceId,
                actualInputDeviceType = prevState.routeInfo.actualInputDeviceType,
                actualInputDeviceName = prevState.routeInfo.actualInputDeviceName,
                actualOutputDeviceId = prevState.routeInfo.actualOutputDeviceId,
                actualOutputDeviceType = prevState.routeInfo.actualOutputDeviceType,
                actualOutputDeviceName = prevState.routeInfo.actualOutputDeviceName,
                isRouteVerified = prevState.routeInfo.isRouteVerified,
                isRouteHijacked = prevState.routeInfo.isRouteHijacked
            )
        } else {
            route
        }

        _state.update {
            it.copy(
                routeInfo = updatedRoute,
                selectedInputDeviceKey = route.inputDeviceKey,
                selectedOutputDeviceKey = route.outputDeviceKey,
                safetyWarningActive = route.isPhoneToPhoneFeedbackGuard,
                safetyAttenuationApplied = if (it.isLive) safetyAtten else it.safetyAttenuationApplied,
                routeFallbackAlert = fallbackNote ?: it.routeFallbackAlert
            )
        }

        if (fallbackNote != null && prevState.isLive) {
            if (fellBackToPhoneLoop) {
                setMuted(true, triggerHaptic = true)
            }
            restartLiveSmoothlyIfRunning()
        }
    }

    private fun verifyOboeHardwareRouting() {
        if (!activeNativeOboe) return
        if (nativeBridge.getActualDeviceIds(nativeDeviceIdsBuf)) {
            val actualInDev = router.findDeviceById(nativeDeviceIdsBuf[0], isInput = true)
            val actualOutDev = router.findDeviceById(nativeDeviceIdsBuf[1], isInput = false)
            if (actualInDev != null || actualOutDev != null) {
                updateVerifiedHardwareRouting(actualInDev, actualOutDev)
            }
        }
    }

    private fun updateVerifiedHardwareRouting(
        actualInput: AudioDeviceInfo?,
        actualOutput: AudioDeviceInfo?
    ) {
        val current = _state.value.routeInfo
        val actInId = actualInput?.id ?: current.actualInputDeviceId
        val actInType = actualInput?.type ?: current.actualInputDeviceType
        val actInName = if (actualInput != null) router.formatInputName(actualInput) else current.actualInputDeviceName

        val actOutId = actualOutput?.id ?: current.actualOutputDeviceId
        val actOutType = actualOutput?.type ?: current.actualOutputDeviceType
        val actOutName = if (actualOutput != null) router.formatOutputName(actualOutput) else current.actualOutputDeviceName

        val phoneToPhone = actInType == AudioDeviceInfo.TYPE_BUILTIN_MIC &&
            actOutType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val hijacked = LiveMicRoutePolicyResolver.isRouteHijacked(
            requestedOutputType = current.outputDeviceType,
            actualOutputType = actOutType
        )

        if (hijacked &&
            current.isBluetoothInput &&
            current.outputDeviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER &&
            AudioRouteFilter.isBluetoothOutputType(actOutType) &&
            speakerOverrideAttempted.compareAndSet(false, true)
        ) {
            router.applySpeakerphoneOverride(true)
        }

        if (phoneToPhone) {
            val applyAtten = !userAllowedFullGainPhoneSpeaker
            safetyAttenFlag.set(applyAtten)
            if (activeNativeOboe) {
                nativeBridge.setSafetyAttenuation(applyAtten)
            }
        }

        val hint = when {
            hijacked -> "HAL overrode output to $actOutName (requested ${current.outputDeviceName})."
            phoneToPhone -> "Phone-to-Phone Feedback Guard Active: -24 dB cap + gate + anti-howl notches armed."
            else -> current.routeHintMessage
        }

        _state.update { st ->
            st.copy(
                safetyWarningActive = phoneToPhone,
                safetyAttenuationApplied = if (phoneToPhone) !userAllowedFullGainPhoneSpeaker else st.safetyAttenuationApplied,
                routeInfo = st.routeInfo.copy(
                    actualInputDeviceId = actInId,
                    actualInputDeviceType = actInType,
                    actualInputDeviceName = actInName,
                    actualOutputDeviceId = actOutId,
                    actualOutputDeviceType = actOutType,
                    actualOutputDeviceName = actOutName,
                    isRouteVerified = actualInput != null || actualOutput != null,
                    isRouteHijacked = hijacked,
                    isPhoneToPhoneFeedbackGuard = phoneToPhone,
                    routeHintMessage = hint
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startFallbackEngine(
        route: LiveMicRouteInfo,
        targetInput: AudioDeviceInfo?,
        targetOutput: AudioDeviceInfo?,
        params: LiveMicParams
    ): Boolean {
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

        val isBtOut = route.avoidLowLatencyOutput
        val inBufBytes = if (isBtOut) max(minInBytes, burstFrames * 4 * 4) else max(minInBytes, burstFrames * 4 * 2)
        val outBufBytes = if (isBtOut) max(minOutBytes, burstFrames * 8 * 6) else max(minOutBytes, burstFrames * 8 * 2)

        // Case A (non-BT mic): VOICE_RECOGNITION (fallback MIC) keeps HAL in MODE_NORMAL media routing.
        // Case B (BT SCO/BLE mic): VOICE_COMMUNICATION (fallback MIC).
        val primarySource = if (route.isBluetoothInput) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        }
        val fallbackSource = if (route.isBluetoothInput) {
            MediaRecorder.AudioSource.MIC
        } else {
            MediaRecorder.AudioSource.MIC
        }

        val recorder = buildAudioRecord(primarySource, sr, inBufBytes)
            ?: buildAudioRecord(fallbackSource, sr, inBufBytes)
            ?: return false

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return false
        }

        targetInput?.let { dev ->
            runCatching { recorder.setPreferredDevice(dev) }
        }

        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        var hwAgc: AutomaticGainControl? = null
        var aecActive = false
        var nsActive = false
        val wantHwAec = route.isPhoneToPhoneFeedbackGuard || route.isBluetoothInput
        if (wantHwAec) {
            runCatching {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.also {
                        it.enabled = true
                        aecActive = it.enabled
                    }
                }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(recorder.audioSessionId)?.also {
                    it.enabled = route.isBluetoothInput
                    nsActive = it.enabled
                }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                hwAgc = AutomaticGainControl.create(recorder.audioSessionId)?.also {
                    it.enabled = false
                }
            }
        }

        val isolatedSessionId = am.generateAudioSessionId()
        val trackBuilder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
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
            .setSessionId(isolatedSessionId)

        // CRITICAL: Never force PERFORMANCE_MODE_LOW_LATENCY on Bluetooth A2DP/LE/SCO.
        if (!route.avoidLowLatencyOutput) {
            trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        } else {
            trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
        }

        val track = runCatching { trackBuilder.build() }.getOrNull()
        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { aec?.release() }
            runCatching { ns?.release() }
            runCatching { hwAgc?.release() }
            runCatching { track?.release() }
            recorder.release()
            return false
        }

        targetOutput?.let { dev ->
            runCatching { track.setPreferredDevice(dev) }
        }

        activeRecordRef = recorder
        activeTrackRef = track
        val inListener = AudioRouting.OnRoutingChangedListener { routing ->
            updateVerifiedHardwareRouting(
                actualInput = routing?.routedDevice ?: activeRecordRef?.routedDevice,
                actualOutput = activeTrackRef?.routedDevice
            )
        }
        val outListener = AudioRouting.OnRoutingChangedListener { routing ->
            updateVerifiedHardwareRouting(
                actualInput = activeRecordRef?.routedDevice,
                actualOutput = routing?.routedDevice ?: activeTrackRef?.routedDevice
            )
        }
        recordRoutingListener = inListener
        trackRoutingListener = outListener
        runCatching { recorder.addOnRoutingChangedListener(inListener, mainHandler) }
        runCatching { track.addOnRoutingChangedListener(outListener, mainHandler) }

        dspProcessor.prepare(sr)
        dspProcessor.setOutputVolumeGain(if (volumeObserver.state.value.isMuted) 0f else 1f)
        dspProcessor.updateParams(params)

        _state.update {
            it.copy(
                hardwareAecActive = aecActive,
                hardwareNsActive = nsActive
            )
        }

        fallbackRunning.set(true)
        val estimatedLatencyMs = ((burstFrames * (if (isBtOut) 6f else 2f)) / sr.toFloat()) * 1000f * 1.4f
        _telemetry.update { it.copy(latencyMs = estimatedLatencyMs) }

        val writeMode = if (isBtOut) AudioTrack.WRITE_BLOCKING else AudioTrack.WRITE_NON_BLOCKING

        fallbackThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val inMono = FloatArray(burstFrames)
            val outMono = FloatArray(burstFrames)
            val outStereo = FloatArray(burstFrames * 2)

            runCatching {
                recorder.startRecording()
                // Drain stale initial buffer frames non-blocking before playback starts.
                repeat(2) {
                    val drained = recorder.read(inMono, 0, burstFrames, AudioRecord.READ_NON_BLOCKING)
                    if (drained <= 0) return@repeat
                }
                inMono.fill(0f)
                track.play()

                mainHandler.postDelayed({
                    if (fallbackRunning.get()) {
                        updateVerifiedHardwareRouting(
                            actualInput = activeRecordRef?.routedDevice,
                            actualOutput = activeTrackRef?.routedDevice
                        )
                    }
                }, 180L)

                while (fallbackRunning.get()) {
                    val read = recorder.read(inMono, 0, burstFrames, AudioRecord.READ_BLOCKING)
                    if (!fallbackRunning.get()) break
                    if (read <= 0) {
                        // Zero-fill on underrun / error so stale audio is never replayed.
                        outStereo.fill(0f)
                        continue
                    }
                    if (read < burstFrames) {
                        inMono.fill(0f, read, burstFrames)
                    }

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
                    if (fallbackRunning.get()) {
                        track.write(outStereo, 0, read * 2, writeMode)
                    }

                    if (recordingFlag.get() && fallbackRunning.get()) {
                        wavRecorder.writeFloatSamples(outMono, read)
                    }
                }
            }.onFailure { err ->
                if (fallbackRunning.get()) {
                    _state.update {
                        it.copy(errorMessage = "Audio thread stopped: ${err.message ?: "device error"}")
                    }
                }
            }.also {
                fallbackRunning.set(false)
                recordRoutingListener?.let { l -> runCatching { recorder.removeOnRoutingChangedListener(l) } }
                trackRoutingListener?.let { l -> runCatching { track.removeOnRoutingChangedListener(l) } }
                recordRoutingListener = null
                trackRoutingListener = null
                if (activeRecordRef === recorder) activeRecordRef = null
                if (activeTrackRef === track) activeTrackRef = null
                runCatching { track.pause() }
                runCatching { track.flush() }
                runCatching { track.stop() }
                runCatching { track.release() }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { hwAgc?.release() }
            }
        }, "LiveMic-LowLatency-DSP").apply {
            isDaemon = true
            start()
        }

        return true
    }

    @SuppressLint("MissingPermission")
    private fun buildAudioRecord(audioSource: Int, sampleRate: Int, bufferBytes: Int): AudioRecord? {
        return runCatching {
            AudioRecord.Builder()
                .setAudioSource(audioSource)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .build()
        }.getOrNull()
    }

    private fun stopFallbackEngineLocked() {
        fallbackRunning.set(false)
        // Immediately stop active AudioRecord/AudioTrack to unblock READ_BLOCKING / WRITE_BLOCKING.
        activeTrackRef?.let { tr ->
            runCatching { tr.pause() }
            runCatching { tr.flush() }
            runCatching { tr.stop() }
        }
        activeRecordRef?.let { rec ->
            runCatching { rec.stop() }
        }
        val t = fallbackThread
        fallbackThread = null
        if (t != null && t.isAlive && Thread.currentThread() !== t) {
            runCatching { t.interrupt() }
            runCatching { t.join(600L) }
        }
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        var routeVerifyTick = 0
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
                    if (++routeVerifyTick >= 30) {
                        routeVerifyTick = 0
                        verifyOboeHardwareRouting()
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
                delay(16L)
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
        volumeObserver.stop()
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
        private const val KEY_INPUT_DEVICE_KEY = "input_device_key_v2"
        private const val KEY_OUTPUT_DEVICE_KEY = "output_device_key_v2"
    }
}
