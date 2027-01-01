@file:Suppress("DEPRECATION")

package com.equiliser.dsp.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaMetadata
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.equiliser.dsp.audio.dsp.ai.AiRuntimeCoordinator
import com.equiliser.dsp.audio.dsp.dynamics.DynamicsStageProcessor
import com.equiliser.dsp.audio.dsp.eq.EqStageProcessor
import com.equiliser.dsp.audio.dsp.spatial.SpatialStageProcessor
import com.equiliser.dsp.audio.dsp.telemetry.BroadcastMeterSnapshot
import com.equiliser.dsp.audio.dsp.telemetry.BroadcastTelemetryEngine
import com.equiliser.dsp.audio.dsp.telemetry.SignalChainTelemetry
import com.equiliser.dsp.model.ActiveSessionInfo
import com.equiliser.dsp.model.AppEqProfile
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EngineRuntimeState
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.security.RuntimeIntegrityGuard
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Low-latency system AudioFX DSP engine built on Android 9+ `DynamicsProcessing`
 * (5 ms lookahead frame buffer, 32-band Pre-EQ, 4-band MBC, 64-band per-channel Post-EQ,
 * and -0.1 dBFS lookahead limiter) with clean `Equalizer` + `LoudnessEnhancer` + `Virtualizer`
 * hardware fallback and VoIP/cellular Call Clarity routing.
 */
class DspEngineManager(context: Context) {

    companion object {
        private const val TAG = "EquiliserDspEngine"
        private const val GLOBAL_SESSION_ID = 0
        private const val EFFECT_PRIORITY = Int.MAX_VALUE
        private val MBC_CUTOFFS_HZ = DynamicsStageProcessor.DEFAULT_MBC_CUTOFFS_HZ

        /**
         * Pure state resolver separating idle standby from real active-session recovery errors.
         */
        fun resolveRuntimeState(
            dspEnabled: Boolean,
            sessionSuspended: Boolean,
            isIdleAutoSuspended: Boolean,
            playbackActive: Boolean,
            isRecovering: Boolean,
            hasVerifiedEnabledEffect: Boolean
        ): EngineRuntimeState = when {
            !dspEnabled || sessionSuspended -> EngineRuntimeState.BYPASSED
            isRecovering && playbackActive -> EngineRuntimeState.RECOVERING
            isIdleAutoSuspended || !playbackActive -> EngineRuntimeState.STANDBY
            hasVerifiedEnabledEffect -> EngineRuntimeState.ACTIVE
            else -> EngineRuntimeState.STANDBY
        }
    }

    val broadcastTelemetryEngine = BroadcastTelemetryEngine()

    @Volatile
    private var holdBypassActive: Boolean = false

    @Volatile
    private var targetCurveMorphState: com.equiliser.dsp.audio.calibration.TargetCurveMorphState =
        com.equiliser.dsp.audio.calibration.TargetCurveMorphState()

    @Volatile
    private var activeHearingProfile: HearingProfile = HearingProfile(enabled = false)

    @Volatile
    private var headTrackingState: com.equiliser.dsp.audio.calibration.HeadTrackingState =
        com.equiliser.dsp.audio.calibration.HeadTrackingState()

    @Volatile
    private var hardwareAudioLockState: com.equiliser.dsp.audio.calibration.HardwareAudioLockState? = null

    fun setTargetCurveMorphState(state: com.equiliser.dsp.audio.calibration.TargetCurveMorphState) {
        if (targetCurveMorphState == state) return
        targetCurveMorphState = state
        if (!sessionSuspended && latestConfig.dspEnabled && !_isIdleAutoSuspendedFlow.value) {
            dspScope.launch {
                applyParametersToAllBundles(latestConfig)
            }
        }
    }

    fun setHearingProfile(profile: HearingProfile) {
        if (activeHearingProfile == profile) return
        activeHearingProfile = profile
        if (!sessionSuspended && latestConfig.dspEnabled && !_isIdleAutoSuspendedFlow.value) {
            dspScope.launch {
                applyParametersToAllBundles(latestConfig)
            }
        }
    }

    fun setHeadTrackingState(state: com.equiliser.dsp.audio.calibration.HeadTrackingState) {
        headTrackingState = state
        if (!sessionSuspended && latestConfig.dspEnabled && !_isIdleAutoSuspendedFlow.value) {
            dspScope.launch {
                val isCallVoice = latestConfig.callClarityEnabled && _isCallActiveFlow.value
                val runtimeCfg = resolveEffectiveRuntimeConfig(latestConfig)
                val (_, _, pan) = computeChannelSpatialOffsets(runtimeCfg, orbitPhaseRad, isCallVoice)
                val frontBack = cos(orbitPhaseRad).toFloat()
                for (bundle in activeBundles.values) {
                    val dp = bundle.dynamics ?: continue
                    val postEqL = bundle.postEqLeft ?: continue
                    val postEqR = bundle.postEqRight ?: continue
                    val basePost = bundle.lastPostGains ?: FloatArray(postCenters.size)
                    runCatching {
                        applySpatialPostEqChannels(
                            dp = dp,
                            postEqLeft = postEqL,
                            postEqRight = postEqR,
                            basePostGains = basePost,
                            config = runtimeCfg,
                            pan = pan,
                            frontBack = frontBack,
                            isCallVoice = isCallVoice
                        )
                    }
                }
            }
        }
    }

    val coreDspBridge = CoreDspNativeBridge()

    fun setHardwareAudioLockState(state: com.equiliser.dsp.audio.calibration.HardwareAudioLockState) {
        hardwareAudioLockState = state
    }

    fun setAmbientNoiseOffsetsDb(offsets10: FloatArray) {
        val next = FloatArray(10) { i -> offsets10.getOrElse(i) { 0f }.coerceIn(-6f, 6f) }
        var maxDiff = 0f
        for (i in 0 until 10) {
            maxDiff = max(maxDiff, abs(next[i] - ambientNoiseOffsetsDb[i]))
        }
        if (maxDiff < 0.08f) return
        ambientNoiseOffsetsDb = next
        if (!sessionSuspended && latestConfig.dspEnabled && !_isIdleAutoSuspendedFlow.value) {
            dspScope.launch {
                applyParametersToAllBundles(latestConfig)
            }
        }
    }

    fun setStemCinemaOffsetsDb(offsets10: FloatArray) {
        val next = FloatArray(10) { i -> offsets10.getOrElse(i) { 0f }.coerceIn(-9f, 9f) }
        var maxDiff = 0f
        for (i in 0 until 10) {
            maxDiff = max(maxDiff, abs(next[i] - stemCinemaOffsetsDb[i]))
        }
        if (maxDiff < 0.25f) return
        stemCinemaOffsetsDb = next
        if (!sessionSuspended && latestConfig.dspEnabled && !_isIdleAutoSuspendedFlow.value) {
            dspScope.launch {
                applyParametersToAllBundles(latestConfig)
            }
        }
    }

    fun setHoldBypassActive(active: Boolean) {
        if (holdBypassActive == active) return
        holdBypassActive = active
        dspScope.launch {
            applyParametersToAllBundles(latestConfig)
        }
    }

    fun computeBroadcastTelemetry(
        frame: VisualizerFrame,
        config: PersistedDspConfig = latestConfig
    ): Pair<BroadcastMeterSnapshot, SignalChainTelemetry> {
        val isCall = config.callClarityEnabled && _isCallActiveFlow.value
        val meters = broadcastTelemetryEngine.computeBroadcastMeters(frame, config, isCall)
        val signalChain = broadcastTelemetryEngine.buildSignalChainTelemetry(
            config = config,
            output = currentConnectedOutput,
            sessions = _activeSessions.value,
            perAppOverride = _activePerAppOverrideFlow.value,
            meters = meters,
            hardwareLock = hardwareAudioLockState
        )
        return meters to signalChain
    }

    private class SessionDspBundle(
        val sessionId: Int,
        var packageName: String,
        val dynamics: DynamicsProcessing?,
        val preEq: DynamicsProcessing.Eq?,
        val mbc: DynamicsProcessing.Mbc?,
        val postEqLeft: DynamicsProcessing.Eq?,
        val postEqRight: DynamicsProcessing.Eq?,
        val fallbackEqualizer: Equalizer?,
        val fallbackLoudness: LoudnessEnhancer?,
        val virtualizer: Virtualizer?,
        val bassBoost: BassBoost?
    ) {
        var lastPreGains: FloatArray? = null
        var lastPostGains: FloatArray? = null
        var lastPreampDb: Float = 0f
        var lastVirtStrength: Int = 0
        var lastBassStrength: Int = 0
        var lastFallbackMb: IntArray? = null
        var lastEnabled: Boolean? = null
        var lastMbcSignature: Int? = null
        var lastLimiterSignature: Int? = null
        var lastVirtMode: Int = -1
        var lastInputGainL: Float = Float.NaN
        var lastInputGainR: Float = Float.NaN
        var scratchPreGains: FloatArray? = null
        var scratchPostGains: FloatArray? = null

        fun releaseSafe() {
            runCatching {
                dynamics?.let { dp ->
                    runCatching { dp.setInputGainAllChannelsTo(0.0f) }
                    runCatching {
                        preEq?.isEnabled = false
                        if (preEq != null) dp.setPreEqAllChannelsTo(preEq)
                    }
                    runCatching {
                        mbc?.isEnabled = false
                        if (mbc != null) dp.setMbcAllChannelsTo(mbc)
                    }
                    runCatching {
                        postEqLeft?.isEnabled = false
                        if (postEqLeft != null) dp.setPostEqAllChannelsTo(postEqLeft)
                    }
                    runCatching {
                        dp.setLimiterAllChannelsTo(
                            DynamicsProcessing.Limiter(true, false, 0, 2.0f, 60.0f, 1.0f, 0.0f, 0.0f)
                        )
                    }
                    dp.enabled = false
                    dp.release()
                }
            }
            runCatching {
                fallbackEqualizer?.let { eq ->
                    val n = eq.numberOfBands.toInt().coerceAtLeast(0)
                    for (i in 0 until n) {
                        runCatching { eq.setBandLevel(i.toShort(), 0) }
                    }
                    eq.enabled = false
                    eq.release()
                }
            }
            runCatching {
                fallbackLoudness?.let { le ->
                    le.setTargetGain(0)
                    le.enabled = false
                    le.release()
                }
            }
            runCatching {
                virtualizer?.let { virt ->
                    if (virt.strengthSupported) virt.setStrength(0)
                    virt.enabled = false
                    virt.release()
                }
            }
            runCatching {
                bassBoost?.let { bb ->
                    if (bb.strengthSupported) bb.setStrength(0)
                    bb.enabled = false
                    bb.release()
                }
            }
        }
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val mediaSessionManager = appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val mainHandler = Handler(Looper.getMainLooper())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val dspDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val dspScope = CoroutineScope(
        SupervisorJob() + dspDispatcher + CoroutineExceptionHandler { _, err ->
            com.equiliser.dsp.crash.CrashReporter.recordNonFatal(appContext, "DspEngineManager", err)
        }
    )

    private val preGrid = BiquadMath.dynamicsCutoffFrequencies(DspConstants.PRE_EQ_BAND_COUNT)
    private val preCenters: FloatArray = preGrid.first
    private val preCutoffs: FloatArray = preGrid.second

    private val postGrid = BiquadMath.dynamicsCutoffFrequencies(DspConstants.POST_EQ_BAND_COUNT)
    private val postCenters: FloatArray = postGrid.first
    private val postCutoffs: FloatArray = postGrid.second

    private val activeBundles = ConcurrentHashMap<Int, SessionDspBundle>()
    private val knownAppSessions = ConcurrentHashMap<Int, String>()

    @Volatile
    private var latestConfig: PersistedDspConfig = PersistedDspConfig()

    @Volatile
    private var currentConnectedOutput: ConnectedAudioOutput = ConnectedAudioOutput()

    @Volatile
    private var sessionSuspended: Boolean = true

    @Volatile
    private var telephonyCallState: Int = TelephonyManager.CALL_STATE_IDLE

    private val _activeSessions = MutableStateFlow<List<ActiveSessionInfo>>(emptyList())
    val activeSessions: StateFlow<List<ActiveSessionInfo>> = _activeSessions.asStateFlow()

    private val engineGeneration = AtomicLong(0L)
    private val isRecovering = AtomicBoolean(false)

    private val _engineStatusMessage = MutableStateFlow("DSP Ready")
    val engineStatusMessage: StateFlow<String> = _engineStatusMessage.asStateFlow()

    private val _engineRuntimeState = MutableStateFlow(EngineRuntimeState.STANDBY)
    val engineRuntimeState: StateFlow<EngineRuntimeState> = _engineRuntimeState.asStateFlow()

    private val _isAudioPlayingFlow = MutableStateFlow(false)
    val isAudioPlayingFlow: StateFlow<Boolean> = _isAudioPlayingFlow.asStateFlow()

    private val _isCallActiveFlow = MutableStateFlow(false)
    val isCallActiveFlow: StateFlow<Boolean> = _isCallActiveFlow.asStateFlow()

    private val _isIdleAutoSuspendedFlow = MutableStateFlow(false)
    val isIdleAutoSuspendedFlow: StateFlow<Boolean> = _isIdleAutoSuspendedFlow.asStateFlow()

    private val _activePerAppOverrideFlow = MutableStateFlow<AppEqProfile?>(null)
    val activePerAppOverrideFlow: StateFlow<AppEqProfile?> = _activePerAppOverrideFlow.asStateFlow()

    private val _playbackContextFlow = MutableStateFlow(PlaybackContextSnapshot())
    val playbackContextFlow: StateFlow<PlaybackContextSnapshot> = _playbackContextFlow.asStateFlow()

    private val _stereoVolumesFlow = MutableStateFlow(1.0f to 1.0f)
    val stereoVolumesFlow: StateFlow<Pair<Float, Float>> = _stereoVolumesFlow.asStateFlow()

    @Volatile
    private var adaptiveBandOffsetsDb: FloatArray = FloatArray(10)

    @Volatile
    private var ambientNoiseOffsetsDb: FloatArray = FloatArray(10)

    @Volatile
    private var stemCinemaOffsetsDb: FloatArray = FloatArray(10)

    @Volatile
    private var adaptivePreampOffsetDb: Float = 0.0f

    @Volatile
    var onPlaybackEventWakeCallback: (() -> Unit)? = null

    @Volatile
    private var sleepFadeAttenuationDb: Float = 0.0f

    @Volatile
    private var talkoverDuckingDb: Float = 0.0f

    val isDspOutputActive: Boolean
        get() = !sessionSuspended && latestConfig.dspEnabled && !_isIdleAutoSuspendedFlow.value && activeBundles.isNotEmpty()

    private val _adaptiveBandOffsetsFlow = MutableStateFlow(FloatArray(10))
    val adaptiveBandOffsetsFlow: StateFlow<FloatArray> = _adaptiveBandOffsetsFlow.asStateFlow()

    private val _adaptiveModeLabelFlow = MutableStateFlow("Studio Reference Baseline")
    val adaptiveModeLabelFlow: StateFlow<String> = _adaptiveModeLabelFlow.asStateFlow()

    private var orbitJob: Job? = null
    private var gainRampJob: Job? = null
    private var idleAutoOffJob: Job? = null
    private var perAppMonitorJob: Job? = null
    private var callModeWatcherJob: Job? = null
    private var orbitPhaseRad: Double = 0.0
    private var lastOrbitTickMs: Long = 0L

    @Volatile
    private var preCallMusicSnapshot: PersistedDspConfig? = null

    private var playbackCallbackRegistered = false
    private var modeListenerRegistered = false
    private var telephonyCallbackRegistered = false
    private var registeredTelephonyCallback: Any? = null

    private val delayedPlaybackCheckRunnable = Runnable {
        if (!sessionSuspended) {
            updatePlaybackState(null)
        }
    }

    private val delayedCallExitCheckRunnable = Runnable {
        if (!sessionSuspended) {
            updatePlaybackState(null)
        }
    }

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            if (sessionSuspended) return
            updatePlaybackState(configs)
            mainHandler.removeCallbacks(delayedPlaybackCheckRunnable)
            mainHandler.postDelayed(delayedPlaybackCheckRunnable, 160L)
        }
    }

    private val modeChangedListener: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AudioManager.OnModeChangedListener { mode ->
            if (!sessionSuspended) {
                updatePlaybackState(null)
                if (mode == AudioManager.MODE_NORMAL) {
                    mainHandler.removeCallbacks(delayedCallExitCheckRunnable)
                    mainHandler.postDelayed(delayedCallExitCheckRunnable, 350L)
                }
            }
        }
    } else {
        null
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private inner class Api31CallStateCallback : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            telephonyCallState = state
            if (!sessionSuspended) {
                updatePlaybackState(null)
                if (state == TelephonyManager.CALL_STATE_IDLE) {
                    mainHandler.removeCallbacks(delayedCallExitCheckRunnable)
                    mainHandler.postDelayed(delayedCallExitCheckRunnable, 350L)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private val legacyPhoneStateListener: PhoneStateListener? by lazy {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            object : PhoneStateListener() {
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    telephonyCallState = state
                    if (!sessionSuspended) {
                        updatePlaybackState(null)
                        if (state == TelephonyManager.CALL_STATE_IDLE) {
                            mainHandler.removeCallbacks(delayedCallExitCheckRunnable)
                            mainHandler.postDelayed(delayedCallExitCheckRunnable, 350L)
                        }
                    }
                }
            }
        } else {
            null
        }
    }

    private val playbackConfigIsActiveMethod: java.lang.reflect.Method? by lazy {
        runCatching {
            AudioPlaybackConfiguration::class.java.getMethod("isActive")
        }.getOrNull()
    }

    internal fun isPlaybackLikelyActive(configs: List<AudioPlaybackConfiguration>? = null): Boolean {
        val rawMusicActive = runCatching { audioManager.isMusicActive }.getOrDefault(false)
        if (rawMusicActive) return true

        val activeConfigs = configs ?: runCatching { audioManager.activePlaybackConfigurations }.getOrNull()
        val isActiveMethod = playbackConfigIsActiveMethod
        if (isActiveMethod != null && !activeConfigs.isNullOrEmpty()) {
            val anyExplicitlyActive = activeConfigs.any { cfg ->
                val usage = cfg.audioAttributes.usage
                val isMediaLike = usage == AudioAttributes.USAGE_MEDIA ||
                    usage == AudioAttributes.USAGE_GAME
                isMediaLike && (runCatching { isActiveMethod.invoke(cfg) as? Boolean }.getOrNull() == true)
            }
            if (anyExplicitlyActive) return true
        }

        val msm = mediaSessionManager
        if (msm != null) {
            val anySessionPlaying = runCatching {
                msm.getActiveSessions(null).any { controller ->
                    controller.playbackState?.state == PlaybackState.STATE_PLAYING
                }
            }.getOrDefault(false)
            if (anySessionPlaying) return true
        }
        return false
    }

    fun hasActiveMediaSession(): Boolean = knownAppSessions.isNotEmpty() || isPlaybackLikelyActive()

    private fun hasReadPhoneStatePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun detectVoiceCallActive(@Suppress("UNUSED_PARAMETER") configs: List<AudioPlaybackConfiguration>?): Boolean {
        val tm = telephonyManager
        if (!hasReadPhoneStatePermission()) {
            telephonyCallState = TelephonyManager.CALL_STATE_IDLE
        } else if (telephonyCallState != TelephonyManager.CALL_STATE_IDLE) {
            // Re-verify live call state in case a CALL_STATE_IDLE callback was missed.
            if (tm != null) {
                val liveState = runCatching {
                    @Suppress("DEPRECATION")
                    tm.callState
                }.getOrNull()
                if (liveState != null) {
                    telephonyCallState = liveState
                }
            }
            if (telephonyCallState != TelephonyManager.CALL_STATE_IDLE) {
                return true
            }
        }
        // Only trust OS-managed call state / audio mode — AudioPlaybackConfiguration has no public
        // isActive() API and idle/cached USAGE_VOICE_COMMUNICATION tracks cause false-positive
        // "HD Call Voice" triggers even when no call is active.
        val mode = runCatching { audioManager.mode }.getOrDefault(AudioManager.MODE_NORMAL)
        return mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_IN_CALL
    }

    private fun extractMediaGenreHint(): String? {
        val msm = mediaSessionManager ?: return null
        return runCatching {
            val controllers = msm.getActiveSessions(null)
            for (controller in controllers) {
                if (controller.playbackState?.state != PlaybackState.STATE_PLAYING) continue
                val meta = controller.metadata ?: continue
                val genre = meta.getString(MediaMetadata.METADATA_KEY_GENRE)?.trim()
                if (!genre.isNullOrEmpty()) return@runCatching genre
            }
            null
        }.getOrNull()
    }

    private fun buildPlaybackContext(
        configs: List<AudioPlaybackConfiguration>?,
        foregroundPkgHint: String?
    ): PlaybackContextSnapshot {
        val activeConfigs = configs ?: runCatching { audioManager.activePlaybackConfigurations }.getOrNull().orEmpty()
        val chosen = activeConfigs.maxByOrNull { cfg ->
            when (cfg.audioAttributes.usage) {
                AudioAttributes.USAGE_VOICE_COMMUNICATION,
                AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING -> 5
                AudioAttributes.USAGE_GAME -> 4
                AudioAttributes.USAGE_MEDIA -> 3
                AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE -> 2
                AudioAttributes.USAGE_ASSISTANCE_SONIFICATION -> 1
                else -> 0
            }
        }
        val out = currentConnectedOutput
        val pkgHint = foregroundPkgHint ?: knownAppSessions.values.lastOrNull()
        return PlaybackContextSnapshot(
            dominantUsage = chosen?.audioAttributes?.usage ?: AudioAttributes.USAGE_MEDIA,
            dominantContentType = chosen?.audioAttributes?.contentType ?: AudioAttributes.CONTENT_TYPE_UNKNOWN,
            mediaGenreHint = extractMediaGenreHint(),
            activePackageHint = pkgHint,
            rawOutputDeviceType = out.rawDeviceType,
            outputProfile = out.profile
        )
    }

    private fun updatePlaybackState(configs: List<AudioPlaybackConfiguration>?) {
        runCatching { updatePlaybackStateInternal(configs) }
    }

    private fun updatePlaybackStateInternal(configs: List<AudioPlaybackConfiguration>?) {
        val activeConfigs = configs ?: runCatching { audioManager.activePlaybackConfigurations }.getOrNull()
        val musicActive = isPlaybackLikelyActive(activeConfigs)
        val inCallNow = detectVoiceCallActive(activeConfigs)
        val activeNow = musicActive || (inCallNow && latestConfig.callClarityEnabled)

        val cfg = latestConfig
        val matchedApp = if (cfg.perAppEqEnabled && !inCallNow && activeNow) {
            PerAppAudioDetector.resolveActiveBoundApp(appContext, cfg.perAppProfiles, knownAppSessions.values)
        } else {
            null
        }
        val fgPkgForContext = matchedApp?.packageName ?: if (cfg.isAutoOrAiActive && activeNow) {
            PerAppAudioDetector.detectForegroundPackage(appContext)
        } else {
            null
        }
        val ctxSnapshot = buildPlaybackContext(activeConfigs, fgPkgForContext)
        if (_playbackContextFlow.value != ctxSnapshot) {
            _playbackContextFlow.value = ctxSnapshot
        }

        val perAppChanged = _activePerAppOverrideFlow.value != matchedApp
        if (perAppChanged) {
            _activePerAppOverrideFlow.value = matchedApp
        }

        val callChanged = _isCallActiveFlow.value != inCallNow
        val activeChanged = _isAudioPlayingFlow.value != activeNow
        if (callChanged) {
            if (inCallNow) {
                // Capture the active music/preset configuration before switching to HD Call Clarity
                if (preCallMusicSnapshot == null) {
                    preCallMusicSnapshot = latestConfig
                }
                idleAutoOffJob?.cancel()
                idleAutoOffJob = null
                if (_isIdleAutoSuspendedFlow.value) {
                    _isIdleAutoSuspendedFlow.value = false
                }
            }
            _isCallActiveFlow.value = inCallNow
        }
        if (activeChanged) {
            _isAudioPlayingFlow.value = activeNow
        }

        if (activeNow || inCallNow) {
            idleAutoOffJob?.cancel()
            idleAutoOffJob = null
            if (_isIdleAutoSuspendedFlow.value) {
                _isIdleAutoSuspendedFlow.value = false
            }
            onPlaybackEventWakeCallback?.invoke()
        } else {
            scheduleIdleAutoOffIfNeeded()
        }

        reconcilePerAppMonitorLoop()
        reconcileCallModeWatcherLoop()

        val hasRealChange = callChanged || activeChanged || perAppChanged || (activeNow && activeBundles.isEmpty())
        if (!hasRealChange) {
            return
        }

        dspScope.launch {
            if (!sessionSuspended && !_isIdleAutoSuspendedFlow.value) {
                reconcileSessionsInternal()
                if (latestConfig.dspEnabled) {
                    val targetConfig = if (!inCallNow && callChanged) {
                        val saved = preCallMusicSnapshot
                        preCallMusicSnapshot = null
                        val current = latestConfig
                        // Preserve user EQ/mode changes made during the call instead of overwriting blindly
                        val restored = if (saved != null && current == saved) {
                            saved
                        } else if (saved != null) {
                            current.copy(
                                dspEnabled = current.dspEnabled,
                                permanentBackgroundMode = current.permanentBackgroundMode,
                                callClarityEnabled = current.callClarityEnabled
                            )
                        } else {
                            current
                        }
                        latestConfig = restored
                        restored
                    } else {
                        latestConfig
                    }
                    applyParametersToAllBundles(targetConfig)
                }
                reconcileOrbitLoop()
                publishSessionSnapshot()
            }
        }
    }

    fun reconcileAudioModeNow() {
        if (sessionSuspended || !latestConfig.dspEnabled) return
        val inCallNow = detectVoiceCallActive(null)
        if (inCallNow && _isIdleAutoSuspendedFlow.value) {
            wakeFromIdleIfNeeded()
        }
        updatePlaybackState(null)
    }

    private fun reconcileCallModeWatcherLoop() {
        val cfg = latestConfig
        val hasEventDrivenCallDetection = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || telephonyCallbackRegistered
        // Avoid idle CPU wakeups: poll only while a call is active (hangup safety check)
        // or on legacy API < 31 without READ_PHONE_STATE during active media playback.
        val needWatcher = !sessionSuspended &&
            cfg.dspEnabled &&
            cfg.callClarityEnabled &&
            (_isCallActiveFlow.value || (!hasEventDrivenCallDetection && _isAudioPlayingFlow.value))
        if (!needWatcher) {
            callModeWatcherJob?.cancel()
            callModeWatcherJob = null
            return
        }
        if (callModeWatcherJob?.isActive == true) return
        val pollIntervalMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 1000L else 450L
        callModeWatcherJob = dspScope.launch {
            while (isActive && !sessionSuspended && latestConfig.dspEnabled && latestConfig.callClarityEnabled) {
                delay(pollIntervalMs)
                val inCallNow = detectVoiceCallActive(null)
                if (inCallNow != _isCallActiveFlow.value) {
                    updatePlaybackState(null)
                }
                val stillNeed = _isCallActiveFlow.value ||
                    (!(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || telephonyCallbackRegistered) && _isAudioPlayingFlow.value)
                if (!stillNeed) break
            }
        }
    }

    private fun reconcilePerAppMonitorLoop() {
        val cfg = latestConfig
        val needMonitor = !sessionSuspended &&
            cfg.dspEnabled &&
            _isAudioPlayingFlow.value &&
            !_isCallActiveFlow.value &&
            ((cfg.perAppEqEnabled && cfg.perAppProfiles.isNotEmpty()) || cfg.isAutoOrAiActive)
        if (!needMonitor) {
            perAppMonitorJob?.cancel()
            perAppMonitorJob = null
            return
        }
        if (perAppMonitorJob?.isActive == true) return
        perAppMonitorJob = dspScope.launch {
            while (isActive && !sessionSuspended) {
                delay(2500L)
                val curCfg = latestConfig
                if (!curCfg.dspEnabled || !_isAudioPlayingFlow.value || _isCallActiveFlow.value) break
                if (curCfg.perAppEqEnabled && curCfg.perAppProfiles.isNotEmpty()) {
                    val matched = PerAppAudioDetector.resolveActiveBoundApp(
                        appContext,
                        curCfg.perAppProfiles,
                        knownAppSessions.values
                    )
                    if (matched != _activePerAppOverrideFlow.value) {
                        _activePerAppOverrideFlow.value = matched
                        if (!_isIdleAutoSuspendedFlow.value) {
                            applyParametersToAllBundles(curCfg)
                            publishSessionSnapshot()
                        }
                    }
                }
                if (curCfg.isAutoOrAiActive) {
                    val fgPkg = PerAppAudioDetector.detectForegroundPackage(appContext)
                    val nextCtx = buildPlaybackContext(null, fgPkg)
                    if (nextCtx != _playbackContextFlow.value) {
                        _playbackContextFlow.value = nextCtx
                    }
                }
            }
        }
    }

    private fun scheduleIdleAutoOffIfNeeded() {
        val cfg = latestConfig
        if (sessionSuspended || !cfg.dspEnabled || !cfg.smartIdleAutoOffEnabled || cfg.smartIdleTimeoutMinutes <= 0) {
            idleAutoOffJob?.cancel()
            idleAutoOffJob = null
            return
        }
        if (_isIdleAutoSuspendedFlow.value || idleAutoOffJob?.isActive == true) {
            return
        }
        val timeoutMs = cfg.smartIdleTimeoutMinutes * 60_000L
        idleAutoOffJob = dspScope.launch {
            delay(timeoutMs)
            val stillSilent = !_isAudioPlayingFlow.value &&
                !_isCallActiveFlow.value &&
                !isPlaybackLikelyActive()
            if (!sessionSuspended && stillSilent && latestConfig.dspEnabled && latestConfig.smartIdleAutoOffEnabled) {
                _isIdleAutoSuspendedFlow.value = true
                orbitJob?.cancel()
                orbitJob = null
                gainRampJob?.cancel()
                gainRampJob = null
                activeBundles.values.forEach { it.releaseSafe() }
                activeBundles.clear()
                _activeSessions.value = emptyList()
                publishSessionSnapshot()
            }
        }
    }

    fun wakeFromIdleIfNeeded() {
        idleAutoOffJob?.cancel()
        idleAutoOffJob = null
        if (_isIdleAutoSuspendedFlow.value) {
            _isIdleAutoSuspendedFlow.value = false
            if (!sessionSuspended && latestConfig.dspEnabled) {
                dspScope.launch {
                    reconcileSessionsInternal()
                    applyParametersToAllBundles(latestConfig)
                    reconcileOrbitLoop()
                    publishSessionSnapshot()
                }
            }
        }
        if (!_isAudioPlayingFlow.value && !_isCallActiveFlow.value) {
            scheduleIdleAutoOffIfNeeded()
        }
    }

    fun setConnectedOutput(output: ConnectedAudioOutput) {
        currentConnectedOutput = output
        if (!sessionSuspended) {
            updatePlaybackState(null)
            if (latestConfig.dspEnabled && !_isIdleAutoSuspendedFlow.value) {
                dspScope.launch {
                    if (!sessionSuspended && !_isIdleAutoSuspendedFlow.value && latestConfig.dspEnabled) {
                        applyParametersToAllBundles(latestConfig)
                    }
                }
            }
        }
    }

    fun setSmartAutoModeLabel(label: String) {
        if (_adaptiveModeLabelFlow.value != label) {
            _adaptiveModeLabelFlow.value = label
        }
    }

    fun verifyAndReattachActiveSessions() {
        val gen = engineGeneration.get()
        if (sessionSuspended || !latestConfig.dspEnabled) return
        startCallbacks()
        val inCallNow = detectVoiceCallActive(null)
        val playingNow = isPlaybackLikelyActive() || (inCallNow && latestConfig.callClarityEnabled)
        // Do NOT spin recovery retries or display RECOVERING when no media/call session is active.
        if (!playingNow && !inCallNow) {
            isRecovering.set(false)
            publishSessionSnapshot()
            return
        }
        dspScope.launch {
            var enteredRecovery = false
            try {
                if (engineGeneration.get() != gen || sessionSuspended || !latestConfig.dspEnabled) return@launch
                if (_isIdleAutoSuspendedFlow.value) {
                    _isIdleAutoSuspendedFlow.value = false
                }
                val hasHealthyEffect = activeBundles.values.any { bundle ->
                    runCatching {
                        bundle.dynamics?.enabled == true || bundle.fallbackEqualizer?.enabled == true
                    }.getOrDefault(false)
                }
                if (hasHealthyEffect) {
                    applyParametersToAllBundles(latestConfig)
                    reconcileOrbitLoop()
                    return@launch
                }
                // Only enter RECOVERING when an active playback/call session actually failed to attach
                enteredRecovery = true
                isRecovering.set(true)
                _engineRuntimeState.value = EngineRuntimeState.RECOVERING
                reconcileSessionsInternal()
                val reattached = activeBundles.values.any { bundle ->
                    runCatching {
                        bundle.dynamics?.enabled == true || bundle.fallbackEqualizer?.enabled == true
                    }.getOrDefault(false)
                }
                if (!reattached) {
                    activeBundles.values.forEach { it.releaseSafe() }
                    activeBundles.clear()
                    reconcileSessionsInternal()
                }
                applyParametersToAllBundles(latestConfig)
                reconcileOrbitLoop()
            } finally {
                if (engineGeneration.get() == gen) {
                    if (enteredRecovery) {
                        isRecovering.set(false)
                    }
                    publishSessionSnapshot()
                }
            }
        }
    }

    fun startCallbacks() {
        if (!playbackCallbackRegistered) {
            runCatching {
                audioManager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
            }.onSuccess {
                playbackCallbackRegistered = true
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !modeListenerRegistered) {
            val listener = modeChangedListener as? AudioManager.OnModeChangedListener
            if (listener != null) {
                runCatching {
                    audioManager.addOnModeChangedListener(
                        ContextCompat.getMainExecutor(appContext),
                        listener
                    )
                    modeListenerRegistered = true
                }
            }
        }
        val tm = telephonyManager
        if (!telephonyCallbackRegistered && tm != null && hasReadPhoneStatePermission()) {
            runCatching {
                @Suppress("DEPRECATION")
                telephonyCallState = tm.callState
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val cb = Api31CallStateCallback()
                    tm.registerTelephonyCallback(ContextCompat.getMainExecutor(appContext), cb)
                    registeredTelephonyCallback = cb
                } else {
                    @Suppress("DEPRECATION")
                    legacyPhoneStateListener?.let {
                        tm.listen(it, PhoneStateListener.LISTEN_CALL_STATE)
                    }
                }
                telephonyCallbackRegistered = true
            }
        }
        val inCallNow = detectVoiceCallActive(null)
        _isCallActiveFlow.value = inCallNow
        val playingNow = runCatching { audioManager.isMusicActive }.getOrDefault(false) ||
            (inCallNow && latestConfig.callClarityEnabled)
        _isAudioPlayingFlow.value = playingNow
        if (!playingNow && !inCallNow) {
            scheduleIdleAutoOffIfNeeded()
        }
        reconcilePerAppMonitorLoop()
        reconcileCallModeWatcherLoop()
    }

    fun resumeSession(config: PersistedDspConfig) {
        val gen = engineGeneration.incrementAndGet()
        latestConfig = config
        sleepFadeAttenuationDb = 0.0f
        talkoverDuckingDb = 0.0f
        sessionSuspended = false
        _isIdleAutoSuspendedFlow.value = false
        isRecovering.set(false)
        coreDspBridge.ensureInitialized()
        startCallbacks()
        val inCallNow = detectVoiceCallActive(null)
        val playingNow = isPlaybackLikelyActive() || (inCallNow && config.callClarityEnabled)
        _engineRuntimeState.value = when {
            !config.dspEnabled -> EngineRuntimeState.BYPASSED
            playingNow -> EngineRuntimeState.STANDBY
            else -> EngineRuntimeState.STANDBY
        }
        applyConfig(config)
        dspScope.launch {
            if (engineGeneration.get() != gen || sessionSuspended || !latestConfig.dspEnabled) return@launch
            reconcileSessionsInternal()
            applyParametersToAllBundles(latestConfig)
            isRecovering.set(false)
            publishSessionSnapshot()
        }
    }

    fun stopAndReleaseAllImmediate() {
        sleepFadeAttenuationDb = 0.0f
        talkoverDuckingDb = 0.0f
        sessionSuspended = true
        orbitJob?.cancel()
        orbitJob = null
        gainRampJob?.cancel()
        gainRampJob = null
        idleAutoOffJob?.cancel()
        idleAutoOffJob = null
        perAppMonitorJob?.cancel()
        perAppMonitorJob = null
        callModeWatcherJob?.cancel()
        callModeWatcherJob = null
        preCallMusicSnapshot = null
        _isIdleAutoSuspendedFlow.value = false
        _activePerAppOverrideFlow.value = null
        _stereoVolumesFlow.value = 1.0f to 1.0f
        mainHandler.removeCallbacksAndMessages(null)
        _isAudioPlayingFlow.value = false
        _isCallActiveFlow.value = false
        if (playbackCallbackRegistered) {
            playbackCallbackRegistered = false
            runCatching { audioManager.unregisterAudioPlaybackCallback(playbackCallback) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && modeListenerRegistered) {
            val listener = modeChangedListener as? AudioManager.OnModeChangedListener
            if (listener != null) {
                runCatching { audioManager.removeOnModeChangedListener(listener) }
            }
            modeListenerRegistered = false
        }
        val tm = telephonyManager
        if (telephonyCallbackRegistered && tm != null) {
            telephonyCallbackRegistered = false
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (registeredTelephonyCallback as? TelephonyCallback)?.let {
                        tm.unregisterTelephonyCallback(it)
                    }
                    registeredTelephonyCallback = null
                } else {
                    @Suppress("DEPRECATION")
                    legacyPhoneStateListener?.let {
                        tm.listen(it, PhoneStateListener.LISTEN_NONE)
                    }
                }
            }
        }
        val gen = engineGeneration.incrementAndGet()
        isRecovering.set(false)
        val snapshot = activeBundles.values.toList()
        activeBundles.clear()
        snapshot.forEach { it.releaseSafe() }
        coreDspBridge.close()
        _activeSessions.value = emptyList()
        _engineStatusMessage.value = "Stopped (Closed from Recents)"
        _engineRuntimeState.value = EngineRuntimeState.BYPASSED
        dspScope.launch {
            if (engineGeneration.get() != gen) return@launch
            activeBundles.values.forEach { it.releaseSafe() }
            activeBundles.clear()
            publishSessionSnapshot()
        }
    }

    fun stopAndReleaseAll() {
        stopAndReleaseAllImmediate()
    }

    fun bypassAndReleaseAllImmediate() {
        val gen = engineGeneration.incrementAndGet()
        isRecovering.set(false)
        sleepFadeAttenuationDb = 0.0f
        talkoverDuckingDb = 0.0f
        latestConfig = latestConfig.copy(dspEnabled = false)
        orbitJob?.cancel()
        orbitJob = null
        gainRampJob?.cancel()
        gainRampJob = null
        idleAutoOffJob?.cancel()
        idleAutoOffJob = null
        perAppMonitorJob?.cancel()
        perAppMonitorJob = null
        callModeWatcherJob?.cancel()
        callModeWatcherJob = null
        preCallMusicSnapshot = null
        _isIdleAutoSuspendedFlow.value = false
        _stereoVolumesFlow.value = 1.0f to 1.0f
        val snapshot = activeBundles.values.toList()
        activeBundles.clear()
        snapshot.forEach { it.releaseSafe() }
        coreDspBridge.reset()
        _activeSessions.value = emptyList()
        _engineStatusMessage.value = "DSP Engine Bypassed"
        _engineRuntimeState.value = EngineRuntimeState.BYPASSED
        dspScope.launch {
            if (engineGeneration.get() != gen) return@launch
            activeBundles.values.forEach { it.releaseSafe() }
            activeBundles.clear()
            publishSessionSnapshot()
        }
    }

    fun preferredVisualizerSessionId(): Int {
        return knownAppSessions.keys.maxOrNull() ?: GLOBAL_SESSION_ID
    }

    fun onAppAudioSessionOpened(sessionId: Int, packageName: String?) {
        if (sessionId <= 0) return
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: "media.session.$sessionId"
        knownAppSessions[sessionId] = pkg
        if (sessionSuspended) return
        dspScope.launch {
            if (!sessionSuspended && latestConfig.dspEnabled && !_isIdleAutoSuspendedFlow.value) {
                attachOrUpdateSessionInternal(sessionId, pkg)
                publishSessionSnapshot()
            }
        }
        updatePlaybackState(null)
    }

    fun onAppAudioSessionClosed(sessionId: Int) {
        if (sessionId <= 0) return
        knownAppSessions.remove(sessionId)
        dspScope.launch {
            activeBundles.remove(sessionId)?.releaseSafe()
            publishSessionSnapshot()
        }
        updatePlaybackState(null)
    }

    fun applyConfig(config: PersistedDspConfig) {
        latestConfig = config
        if (!config.isAutoOrAiActive) {
            adaptiveBandOffsetsDb = FloatArray(10)
            adaptivePreampOffsetDb = 0.0f
            _adaptiveBandOffsetsFlow.value = FloatArray(10)
            _adaptiveModeLabelFlow.value = "Studio Reference Baseline"
        }
        if (!config.dspEnabled) {
            bypassAndReleaseAllImmediate()
            return
        }
        if (sessionSuspended) return
        if (_isIdleAutoSuspendedFlow.value) {
            _isIdleAutoSuspendedFlow.value = false
        }
        idleAutoOffJob?.cancel()
        idleAutoOffJob = null
        dspScope.launch {
            if (sessionSuspended) return@launch
            reconcileSessionsInternal()
            if (latestConfig.dspEnabled && !_isIdleAutoSuspendedFlow.value) {
                applyParametersToAllBundles(latestConfig)
            }
            reconcileOrbitLoop()
            reconcilePerAppMonitorLoop()
            reconcileCallModeWatcherLoop()
            if (!_isAudioPlayingFlow.value && !_isCallActiveFlow.value) {
                scheduleIdleAutoOffIfNeeded()
            }
            publishSessionSnapshot()
        }
    }

    fun applyAdaptiveBandOffsets(
        offsetsDb: FloatArray,
        modeLabel: String,
        commitToDsp: Boolean,
        preampOffsetDb: Float = 0.0f
    ) {
        val copy = if (offsetsDb.size >= 10) offsetsDb.copyOf(10) else FloatArray(10)
        adaptiveBandOffsetsDb = copy
        adaptivePreampOffsetDb = preampOffsetDb.coerceIn(-4.0f, 2.0f)
        _adaptiveBandOffsetsFlow.value = copy
        if (_adaptiveModeLabelFlow.value != modeLabel) {
            _adaptiveModeLabelFlow.value = modeLabel
        }
        if (!commitToDsp || sessionSuspended) return
        val cfg = latestConfig
        if (!cfg.dspEnabled || !cfg.isAutoOrAiActive) return
        dspScope.launch {
            if (!sessionSuspended && latestConfig.dspEnabled && latestConfig.isAutoOrAiActive) {
                applyParametersToAllBundles(latestConfig)
            }
        }
    }

    fun clearAdaptiveBandOffsets() {
        val zeros = FloatArray(10)
        adaptiveBandOffsetsDb = zeros
        adaptivePreampOffsetDb = 0.0f
        _adaptiveBandOffsetsFlow.value = zeros
        _adaptiveModeLabelFlow.value = "Studio Reference Baseline"
    }

    fun setTalkoverDuckingDb(attenuationDb: Float) {
        val clamped = attenuationDb.coerceIn(-48.0f, 0.0f)
        if (abs(talkoverDuckingDb - clamped) < 0.05f) return
        talkoverDuckingDb = clamped
        pushAttenuationGainUpdate()
    }

    fun setSleepFadeAttenuationDb(attenuationDb: Float) {
        val clamped = attenuationDb.coerceIn(-48.0f, 0.0f)
        if (abs(sleepFadeAttenuationDb - clamped) < 0.05f) return
        sleepFadeAttenuationDb = clamped
        pushAttenuationGainUpdate()
    }

    private fun pushAttenuationGainUpdate() {
        val combinedAttenDb = (sleepFadeAttenuationDb + talkoverDuckingDb).coerceIn(-48.0f, 0.0f)
        if (sessionSuspended || !latestConfig.dspEnabled || _isIdleAutoSuspendedFlow.value) return
        dspScope.launch {
            if (sessionSuspended || !latestConfig.dspEnabled || _isIdleAutoSuspendedFlow.value) return@launch
            val isCallVoice = latestConfig.callClarityEnabled && _isCallActiveFlow.value
            val (runtimeCfg, powerModifier, morphUnityTrimDb) = resolveModulatedRuntimeConfig(latestConfig, isCallVoice)
            val maxAllowedBoost = if (runtimeCfg.earHealthMaxDbLockEnabled) {
                runtimeCfg.earHealthMaxBoostDb.coerceIn(0f, DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB)
            } else {
                DspConstants.MAX_VOLUME_BOOST_DB
            }
            val safeBoostDb = if (isCallVoice) {
                0f
            } else {
                runtimeCfg.volumeBoostDb.coerceIn(0f, maxAllowedBoost)
            }
            val mbcActiveForBoost = runtimeCfg.mbcEnabled ||
                (runtimeCfg.nightModeEnabled && !isCallVoice) ||
                runtimeCfg.subBassPunchPercent > 0.01f ||
                runtimeCfg.fidelityEnhancerPercent > 0.01f ||
                safeBoostDb > 0.05f
            val boostInputDb = if (mbcActiveForBoost) safeBoostDb * 0.65f else safeBoostDb
            val targetInputGain = BiquadMath.effectivePreampDb(
                manualPreampDb = runtimeCfg.preampDb,
                autoPreamp = runtimeCfg.autoPreamp,
                bands = runtimeCfg.effectiveEqBands(),
                bassBoostPercent = runtimeCfg.bassBoostPercent,
                autoEqProfileId = runtimeCfg.autoEqProfileId,
                subBassPunchPercent = runtimeCfg.subBassPunchPercent,
                fidelityEnhancerPercent = runtimeCfg.fidelityEnhancerPercent,
                nightModeEnabled = runtimeCfg.nightModeEnabled,
                highPassHz = runtimeCfg.speakerHighPassHz
            ) + boostInputDb + morphUnityTrimDb + powerModifier.preampTrimDb + combinedAttenDb
            val (leftOffDb, rightOffDb, _) = computeChannelSpatialOffsets(runtimeCfg, orbitPhaseRad, isCallVoice)
            for (bundle in activeBundles.values) {
                runCatching {
                    val dp = bundle.dynamics
                    if (dp != null) {
                        val gainL = targetInputGain + leftOffDb
                        val gainR = targetInputGain + rightOffDb
                        if (bundle.lastInputGainL.isNaN() || abs(gainL - bundle.lastInputGainL) >= 0.02f) {
                            dp.setInputGainbyChannel(0, gainL)
                            bundle.lastInputGainL = gainL
                        }
                        if (bundle.lastInputGainR.isNaN() || abs(gainR - bundle.lastInputGainR) >= 0.02f) {
                            dp.setInputGainbyChannel(1, gainR)
                            bundle.lastInputGainR = gainR
                        }
                        bundle.lastPreampDb = targetInputGain
                    } else if (bundle.fallbackEqualizer != null) {
                        applyParametersToBundle(bundle, latestConfig)
                    }
                }
            }
        }
    }

    private fun computeChannelSpatialOffsets(
        config: PersistedDspConfig,
        phaseRad: Double,
        isCallVoice: Boolean
    ): Triple<Float, Float, Float> {
        val offsets = SpatialStageProcessor.computeChannelSpatialOffsets(config, phaseRad, isCallVoice)
        _stereoVolumesFlow.value = offsets.leftLinear to offsets.rightLinear
        return Triple(offsets.leftGainDb, offsets.rightGainDb, offsets.pan)
    }

    private fun applySpatialPostEqChannels(
        dp: DynamicsProcessing,
        postEqLeft: DynamicsProcessing.Eq,
        postEqRight: DynamicsProcessing.Eq,
        basePostGains: FloatArray,
        config: PersistedDspConfig,
        pan: Float,
        frontBack: Float,
        isCallVoice: Boolean
    ) {
        SpatialStageProcessor.applySpatialPostEqChannels(
            dp = dp,
            postEqLeft = postEqLeft,
            postEqRight = postEqRight,
            postCutoffs = postCutoffs,
            postCenters = postCenters,
            basePostGains = basePostGains,
            config = config,
            pan = pan,
            frontBack = frontBack,
            isCallVoice = isCallVoice,
            targetCurveMorph = targetCurveMorphState,
            hearingProfile = activeHearingProfile,
            headTracking = headTrackingState
        )
    }

    private fun reconcileOrbitLoop() {
        val cfg = latestConfig
        val isCall = _isCallActiveFlow.value && cfg.callClarityEnabled
        val playbackActive = _isAudioPlayingFlow.value ||
            knownAppSessions.isNotEmpty() ||
            runCatching { audioManager.isMusicActive }.getOrDefault(false)

        val shouldSpin = !sessionSuspended && cfg.dspEnabled && cfg.orbit3dEnabled && !isCall &&
            (!cfg.ultraLowBatteryMode || playbackActive)

        if (!shouldSpin) {
            orbitJob?.cancel()
            orbitJob = null
            computeChannelSpatialOffsets(cfg, orbitPhaseRad, isCall)
            return
        }
        if (orbitJob?.isActive == true) return

        lastOrbitTickMs = android.os.SystemClock.elapsedRealtime()
        orbitJob = dspScope.launch {
            var lastOrbitCfg: PersistedDspConfig? = null
            var cachedEffPreamp = 0f
            var cachedBasePostGains: FloatArray? = null
            while (isActive && !sessionSuspended) {
                val curCfg = latestConfig
                val callNow = _isCallActiveFlow.value && curCfg.callClarityEnabled
                val activeNow = _isAudioPlayingFlow.value || knownAppSessions.isNotEmpty()
                if (!curCfg.dspEnabled || !curCfg.orbit3dEnabled || callNow || (curCfg.ultraLowBatteryMode && !activeNow)) {
                    computeChannelSpatialOffsets(curCfg, orbitPhaseRad, callNow)
                    break
                }
                val now = android.os.SystemClock.elapsedRealtime()
                val dtSec = ((now - lastOrbitTickMs).coerceIn(10L, 140L)) / 1000.0
                lastOrbitTickMs = now
                val speedHz = curCfg.orbit3dSpeedHz.coerceIn(0.05f, 0.50f).toDouble()
                orbitPhaseRad = (orbitPhaseRad + 2.0 * PI * speedHz * dtSec) % (2.0 * PI)

                val (runtimeCfg, powerModifier, morphUnityTrimDb) = resolveModulatedRuntimeConfig(curCfg, isCallVoice = false)
                val basePostGains = if (curCfg !== lastOrbitCfg || cachedBasePostGains == null) {
                    val maxAllowedBoost = if (runtimeCfg.earHealthMaxDbLockEnabled) {
                        runtimeCfg.earHealthMaxBoostDb.coerceIn(0f, DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB)
                    } else {
                        DspConstants.MAX_VOLUME_BOOST_DB
                    }
                    val safeBoostDb = runtimeCfg.volumeBoostDb.coerceIn(0f, maxAllowedBoost)
                    val mbcOnForBoost = runtimeCfg.mbcEnabled || runtimeCfg.nightModeEnabled ||
                        runtimeCfg.subBassPunchPercent > 0.01f || runtimeCfg.fidelityEnhancerPercent > 0.01f ||
                        safeBoostDb > 0.05f
                    val boostInputDb = if (mbcOnForBoost) safeBoostDb * 0.65f else safeBoostDb
                    cachedEffPreamp = BiquadMath.effectivePreampDb(
                        manualPreampDb = runtimeCfg.preampDb,
                        autoPreamp = runtimeCfg.autoPreamp,
                        bands = runtimeCfg.effectiveEqBands(),
                        bassBoostPercent = runtimeCfg.bassBoostPercent,
                        autoEqProfileId = runtimeCfg.autoEqProfileId,
                        subBassPunchPercent = runtimeCfg.subBassPunchPercent,
                        fidelityEnhancerPercent = runtimeCfg.fidelityEnhancerPercent,
                        nightModeEnabled = runtimeCfg.nightModeEnabled,
                        highPassHz = runtimeCfg.speakerHighPassHz
                    ) + boostInputDb + morphUnityTrimDb + powerModifier.preampTrimDb + (sleepFadeAttenuationDb + talkoverDuckingDb).coerceIn(-48.0f, 0.0f)
                    val (_, synthesizedPost) = BiquadMath.synthesizeStageGains(
                        preCenters = preCenters,
                        postCenters = postCenters,
                        bands = runtimeCfg.effectiveEqBands(),
                        bassBoostPercent = runtimeCfg.bassBoostPercent,
                        stageMode = runtimeCfg.stageMode,
                        autoEqProfileId = runtimeCfg.autoEqProfileId,
                        subBassPunchPercent = runtimeCfg.subBassPunchPercent,
                        fidelityEnhancerPercent = runtimeCfg.fidelityEnhancerPercent,
                        nightModeEnabled = runtimeCfg.nightModeEnabled,
                        karaokeVocalRemoverEnabled = runtimeCfg.karaokeVocalRemoverEnabled,
                        karaokeStrengthPercent = runtimeCfg.karaokeStrengthPercent,
                        highPassHz = runtimeCfg.speakerHighPassHz
                    )
                    lastOrbitCfg = curCfg
                    cachedBasePostGains = synthesizedPost
                    synthesizedPost
                } else {
                    cachedBasePostGains
                }
                val effPreamp = cachedEffPreamp
                val (leftOffDb, rightOffDb, pan) = computeChannelSpatialOffsets(runtimeCfg, orbitPhaseRad, false)
                val frontBack = cos(orbitPhaseRad).toFloat()

                for (bundle in activeBundles.values) {
                    val dp = bundle.dynamics ?: continue
                    val postEqL = bundle.postEqLeft ?: continue
                    val postEqR = bundle.postEqRight ?: continue
                    val effectivePost = if (gainRampJob?.isActive == true) {
                        bundle.lastPostGains ?: basePostGains
                    } else {
                        basePostGains
                    }
                    val effectiveIn = if (gainRampJob?.isActive == true) {
                        bundle.lastPreampDb
                    } else {
                        effPreamp
                    }
                    val gainL = effectiveIn + leftOffDb
                    val gainR = effectiveIn + rightOffDb
                    runCatching {
                        if (bundle.lastInputGainL.isNaN() || abs(gainL - bundle.lastInputGainL) >= 0.02f) {
                            dp.setInputGainbyChannel(0, gainL)
                            bundle.lastInputGainL = gainL
                        }
                        if (bundle.lastInputGainR.isNaN() || abs(gainR - bundle.lastInputGainR) >= 0.02f) {
                            dp.setInputGainbyChannel(1, gainR)
                            bundle.lastInputGainR = gainR
                        }
                        applySpatialPostEqChannels(
                            dp = dp,
                            postEqLeft = postEqL,
                            postEqRight = postEqR,
                            basePostGains = effectivePost,
                            config = runtimeCfg,
                            pan = pan,
                            frontBack = frontBack,
                            isCallVoice = false
                        )
                    }
                }
                delay(70L)
            }
        }
    }

    private fun reconcileSessionsInternal() {
        if (sessionSuspended) {
            activeBundles.values.forEach { it.releaseSafe() }
            activeBundles.clear()
            _engineStatusMessage.value = "Stopped (Closed from Recents)"
            publishSessionSnapshot()
            return
        }
        val cfg = latestConfig
        if (!cfg.dspEnabled) {
            activeBundles.values.forEach { it.releaseSafe() }
            activeBundles.clear()
            _engineStatusMessage.value = "DSP Bypassed"
            publishSessionSnapshot()
            return
        }
        if (_isIdleAutoSuspendedFlow.value) {
            activeBundles.values.forEach { it.releaseSafe() }
            activeBundles.clear()
            publishSessionSnapshot()
            return
        }

        if (cfg.attachGlobalMix) {
            if (!activeBundles.containsKey(GLOBAL_SESSION_ID)) {
                attachOrUpdateSessionInternal(GLOBAL_SESSION_ID, "System Global Mix")
            }
        } else {
            activeBundles.remove(GLOBAL_SESSION_ID)?.releaseSafe()
        }

        for ((sessionId, pkg) in knownAppSessions.entries) {
            if (!activeBundles.containsKey(sessionId)) {
                attachOrUpdateSessionInternal(sessionId, pkg)
            } else {
                activeBundles[sessionId]?.packageName = pkg
            }
        }
    }

    private fun resolveEffectiveRuntimeConfig(base: PersistedDspConfig): PersistedDspConfig {
        return AiRuntimeCoordinator.resolveEffectiveRuntimeConfig(
            context = appContext,
            base = base,
            isCallActive = _isCallActiveFlow.value,
            activePerAppOverride = _activePerAppOverrideFlow.value,
            connectedOutput = currentConnectedOutput,
            adaptiveBandOffsetsDb = adaptiveBandOffsetsDb,
            adaptivePreampOffsetDb = adaptivePreampOffsetDb,
            isHoldBypassActive = holdBypassActive
        )
    }

    private fun buildStudioMbc(
        config: PersistedDspConfig,
        isCallVoice: Boolean,
        mbcBoostDb: Float = 0f
    ): DynamicsProcessing.Mbc {
        return DynamicsStageProcessor.buildStudioMbc(
            config = config,
            isCallVoice = isCallVoice,
            mbcBoostDb = mbcBoostDb,
            cutoffsHz = MBC_CUTOFFS_HZ
        )
    }

    private fun attachOrUpdateSessionInternal(sessionId: Int, packageName: String) {
        val existing = activeBundles[sessionId]
        if (existing != null) {
            existing.packageName = packageName
            applyParametersToBundle(existing, latestConfig)
            return
        }

        val dpResult = runCatching {
            val dpConfig = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                true,
                DspConstants.PRE_EQ_BAND_COUNT,
                true,
                DspConstants.MBC_BAND_COUNT,
                true,
                DspConstants.POST_EQ_BAND_COUNT,
                true
            )
                .setPreferredFrameDuration(20.0f)
                .build()

            val preEq = DynamicsProcessing.Eq(true, true, DspConstants.PRE_EQ_BAND_COUNT)
            for (i in 0 until DspConstants.PRE_EQ_BAND_COUNT) {
                preEq.setBand(i, DynamicsProcessing.EqBand(true, preCutoffs[i], 0.0f))
            }

            val mbc = buildStudioMbc(latestConfig, _isCallActiveFlow.value && latestConfig.callClarityEnabled)

            val postEqLeft = DynamicsProcessing.Eq(true, true, DspConstants.POST_EQ_BAND_COUNT)
            val postEqRight = DynamicsProcessing.Eq(true, true, DspConstants.POST_EQ_BAND_COUNT)
            for (i in 0 until DspConstants.POST_EQ_BAND_COUNT) {
                postEqLeft.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], 0.0f))
                postEqRight.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], 0.0f))
            }

            val dynamics = DynamicsProcessing(EFFECT_PRIORITY, sessionId, dpConfig)
            dynamics.enabled = true

            val virtualizer = runCatching { Virtualizer(EFFECT_PRIORITY - 1, sessionId) }.getOrNull()
            val bassBoost = runCatching { BassBoost(EFFECT_PRIORITY - 2, sessionId) }.getOrNull()

            SessionDspBundle(
                sessionId = sessionId,
                packageName = packageName,
                dynamics = dynamics,
                preEq = preEq,
                mbc = mbc,
                postEqLeft = postEqLeft,
                postEqRight = postEqRight,
                fallbackEqualizer = null,
                fallbackLoudness = null,
                virtualizer = virtualizer,
                bassBoost = bassBoost
            )
        }

        dpResult.onSuccess { bundle ->
            activeBundles[sessionId] = bundle
            applyParametersToBundle(bundle, latestConfig)
        }.onFailure { err ->
            Log.w(TAG, "DynamicsProcessing unavailable on session $sessionId ($packageName): ${err.message}")
            val fallbackBundle = createFallbackBundle(sessionId, packageName)
            if (fallbackBundle != null) {
                activeBundles[sessionId] = fallbackBundle
                applyParametersToBundle(fallbackBundle, latestConfig)
            } else if (sessionId == GLOBAL_SESSION_ID) {
                _engineStatusMessage.value = "App-Session Mode (Global Session 0 restricted by HAL)"
            }
        }
    }

    private fun createFallbackBundle(sessionId: Int, packageName: String): SessionDspBundle? {
        return runCatching {
            val eq = Equalizer(EFFECT_PRIORITY, sessionId).apply { enabled = true }
            val loudness = runCatching {
                LoudnessEnhancer(sessionId).apply { enabled = false }
            }.getOrNull()
            val virt = runCatching { Virtualizer(EFFECT_PRIORITY - 1, sessionId) }.getOrNull()
            val bb = runCatching { BassBoost(EFFECT_PRIORITY - 2, sessionId) }.getOrNull()
            SessionDspBundle(
                sessionId = sessionId,
                packageName = packageName,
                dynamics = null,
                preEq = null,
                mbc = null,
                postEqLeft = null,
                postEqRight = null,
                fallbackEqualizer = eq,
                fallbackLoudness = loudness,
                virtualizer = virt,
                bassBoost = bb
            )
        }.getOrNull()
    }

    private data class ComputedBundleTarget(
        val bundle: SessionDspBundle,
        val runtimeConfig: PersistedDspConfig,
        val enabled: Boolean,
        val effectivePreampDb: Float,
        val preGains: FloatArray,
        val mbc: DynamicsProcessing.Mbc,
        val postGains: FloatArray,
        val limiter: DynamicsProcessing.Limiter,
        val virtualizerStrength: Short,
        val bassBoostStrength: Short,
        val fallbackBandMb: IntArray?,
        val fallbackMinMb: Int,
        val fallbackMaxMb: Int,
        val safeBoostDb: Float,
        val isCallVoice: Boolean,
        val mbcSignature: Int,
        val limiterSignature: Int
    )

    private data class BundleRampStart(
        val target: ComputedBundleTarget,
        val startPreGains: FloatArray?,
        val startPostGains: FloatArray?,
        val startPreampDb: Float,
        val startVirt: Int,
        val startBass: Int,
        val startFallbackMb: IntArray?
    )

    private fun applyParametersToAllBundles(config: PersistedDspConfig) {
        gainRampJob?.cancel()
        gainRampJob = null

        coreDspBridge.featureFlagEnabled = config.coreDspV2Enabled
        if (config.coreDspV2Enabled && config.dspEnabled) {
            runCatching { coreDspBridge.applyPersistedConfig(config) }
        }

        val targets = ArrayList<ComputedBundleTarget>(activeBundles.size)
        for (bundle in activeBundles.values) {
            runCatching { computeBundleTarget(bundle, config) }.getOrNull()?.let { targets.add(it) }
        }
        if (targets.isEmpty()) return

        var maxDelta = 0f
        var allHavePreviousState = true
        var allStagesUnchanged = true
        for (t in targets) {
            val b = t.bundle
            val desiredVirtMode = if (t.runtimeConfig.binaural3dEnabled && !t.isCallVoice) {
                Virtualizer.VIRTUALIZATION_MODE_BINAURAL
            } else {
                Virtualizer.VIRTUALIZATION_MODE_AUTO
            }
            if (b.lastEnabled != t.enabled ||
                b.lastMbcSignature != t.mbcSignature ||
                b.lastLimiterSignature != t.limiterSignature ||
                ((t.enabled && t.virtualizerStrength > 0) && b.lastVirtMode != desiredVirtMode)
            ) {
                allStagesUnchanged = false
            }
            maxDelta = max(maxDelta, abs(t.virtualizerStrength.toInt() - b.lastVirtStrength) / 100f)
            maxDelta = max(maxDelta, abs(t.bassBoostStrength.toInt() - b.lastBassStrength) / 100f)
            if (b.dynamics != null) {
                val prevPre = b.lastPreGains
                val prevPost = b.lastPostGains
                if (prevPre == null || prevPost == null || prevPre.size != t.preGains.size || prevPost.size != t.postGains.size) {
                    allHavePreviousState = false
                    break
                }
                maxDelta = max(maxDelta, abs(t.effectivePreampDb - b.lastPreampDb))
                for (i in t.preGains.indices) {
                    maxDelta = max(maxDelta, abs(t.preGains[i] - prevPre[i]))
                }
                for (i in t.postGains.indices) {
                    maxDelta = max(maxDelta, abs(t.postGains[i] - prevPost[i]))
                }
            } else if (b.fallbackEqualizer != null) {
                val prevMb = b.lastFallbackMb
                val targetMb = t.fallbackBandMb
                if (prevMb == null || targetMb == null || prevMb.size != targetMb.size) {
                    allHavePreviousState = false
                    break
                }
                maxDelta = max(maxDelta, abs(t.effectivePreampDb - b.lastPreampDb))
                for (i in targetMb.indices) {
                    maxDelta = max(maxDelta, abs(targetMb[i] - prevMb[i]) / 100f)
                }
            }
        }

        if (allHavePreviousState && allStagesUnchanged && maxDelta < 0.001f) {
            return
        }

        if (!allHavePreviousState || maxDelta < 0.001f) {
            val deadSessions = ArrayList<Int>()
            for (target in targets) {
                val ok = commitTargetStep(
                    target = target,
                    t = 1f,
                    startPreGains = target.preGains,
                    startPostGains = target.postGains,
                    startPreampDb = target.effectivePreampDb,
                    startVirt = target.virtualizerStrength.toInt(),
                    startBass = target.bassBoostStrength.toInt(),
                    startFallbackMb = target.fallbackBandMb,
                    applyDynamicsStages = true
                )
                if (!ok && target.bundle.sessionId != GLOBAL_SESSION_ID) {
                    deadSessions.add(target.bundle.sessionId)
                }
            }
            cleanupDeadSessions(deadSessions)
            return
        }

        val rampSnapshots = targets.map { target ->
            BundleRampStart(
                target = target,
                startPreGains = target.bundle.lastPreGains?.copyOf(),
                startPostGains = target.bundle.lastPostGains?.copyOf(),
                startPreampDb = target.bundle.lastPreampDb,
                startVirt = target.bundle.lastVirtStrength,
                startBass = target.bundle.lastBassStrength,
                startFallbackMb = target.bundle.lastFallbackMb?.copyOf()
            )
        }

        val steps = DspConstants.GAIN_RAMP_STEPS.coerceAtLeast(2)
        val stepDelayMs = (DspConstants.GAIN_RAMP_DURATION_MS / steps).coerceAtLeast(15L)

        gainRampJob = dspScope.launch {
            for (step in 1..steps) {
                if (!isActive || sessionSuspended) break
                val rawT = step.toFloat() / steps.toFloat()
                val smoothT = if (step == steps) 1f else DspTuning.smoothRampFraction(rawT)
                val deadSessions = ArrayList<Int>()
                for (snap in rampSnapshots) {
                    if (!activeBundles.containsKey(snap.target.bundle.sessionId)) continue
                    val ok = commitTargetStep(
                        target = snap.target,
                        t = smoothT,
                        startPreGains = snap.startPreGains ?: snap.target.preGains,
                        startPostGains = snap.startPostGains ?: snap.target.postGains,
                        startPreampDb = snap.startPreampDb,
                        startVirt = snap.startVirt,
                        startBass = snap.startBass,
                        startFallbackMb = snap.startFallbackMb ?: snap.target.fallbackBandMb,
                        applyDynamicsStages = (step == 1 || step == steps)
                    )
                    if (!ok && snap.target.bundle.sessionId != GLOBAL_SESSION_ID) {
                        deadSessions.add(snap.target.bundle.sessionId)
                    }
                }
                cleanupDeadSessions(deadSessions)
                if (step < steps) {
                    delay(stepDelayMs)
                }
            }
        }
    }

    private fun cleanupDeadSessions(deadSessions: List<Int>) {
        for (dead in deadSessions) {
            knownAppSessions.remove(dead)
            activeBundles.remove(dead)?.releaseSafe()
        }
    }

    private fun applyParametersToBundle(bundle: SessionDspBundle, rawConfig: PersistedDspConfig): Boolean {
        val target = computeBundleTarget(bundle, rawConfig)
        return commitTargetStep(
            target = target,
            t = 1f,
            startPreGains = target.preGains,
            startPostGains = target.postGains,
            startPreampDb = target.effectivePreampDb,
            startVirt = target.virtualizerStrength.toInt(),
            startBass = target.bassBoostStrength.toInt(),
            startFallbackMb = target.fallbackBandMb,
            applyDynamicsStages = true
        )
    }

    private fun resolveModulatedRuntimeConfig(
        rawConfig: PersistedDspConfig,
        isCallVoice: Boolean
    ): Triple<PersistedDspConfig, com.equiliser.dsp.audio.power.PowerModeDspModifier, Float> {
        val baseRuntimeConfig = resolveEffectiveRuntimeConfig(rawConfig)
        val powerModifier = if (!isCallVoice) {
            com.equiliser.dsp.audio.power.DailyPowerModesEngine.computeModifier(
                gaming = baseRuntimeConfig.gamingFpsMode,
                car = baseRuntimeConfig.carMode,
                earHealthMaxBoostLockEnabled = baseRuntimeConfig.earHealthMaxDbLockEnabled,
                bike = baseRuntimeConfig.bikeMode
            )
        } else {
            com.equiliser.dsp.audio.power.PowerModeDspModifier()
        }
        val combinedAuxOffsets = FloatArray(10) { idx ->
            (if (!isCallVoice) powerModifier.bandOffsetsDb.getOrElse(idx) { 0f } else 0f) +
                (if (!isCallVoice && baseRuntimeConfig.adaptiveNoiseCompensationOptIn) ambientNoiseOffsetsDb[idx] else 0f) +
                (if (!isCallVoice && baseRuntimeConfig.cinemaNightDialogueBoostEnabled) stemCinemaOffsetsDb[idx] else 0f)
        }
        val hasAuxBandOffset = combinedAuxOffsets.any { abs(it) > 0.01f } || powerModifier.overrideHighPassHz > 0f
        val modulated = if (!isCallVoice && hasAuxBandOffset) {
            val modulatedBands = baseRuntimeConfig.bands.mapIndexed { idx, band ->
                val delta = combinedAuxOffsets.getOrElse(idx) { 0f }
                band.copy(gainDb = (band.gainDb + delta).coerceIn(DspConstants.MIN_BAND_GAIN_DB, DspConstants.MAX_BAND_GAIN_DB))
            }
            val modulatedProBands = if (baseRuntimeConfig.proPeqEnabled && baseRuntimeConfig.proPeqBands.isNotEmpty()) {
                baseRuntimeConfig.proPeqBands.map { band ->
                    val nearestIsoIdx = DspConstants.ISO_FREQUENCIES.indices.minByOrNull { i ->
                        abs(kotlin.math.ln((band.frequencyHz / DspConstants.ISO_FREQUENCIES[i]).toDouble()))
                    } ?: 0
                    val delta = combinedAuxOffsets[nearestIsoIdx]
                    band.copy(gainDb = (band.gainDb + delta).coerceIn(DspConstants.MIN_BAND_GAIN_DB, DspConstants.MAX_BAND_GAIN_DB))
                }
            } else {
                baseRuntimeConfig.proPeqBands
            }
            val effectiveHp = max(baseRuntimeConfig.speakerHighPassHz, powerModifier.overrideHighPassHz)
            baseRuntimeConfig.copy(
                bands = modulatedBands,
                proPeqBands = modulatedProBands,
                speakerHighPassHz = effectiveHp
            )
        } else {
            baseRuntimeConfig
        }
        val morphUnityTrimDb = if (!isCallVoice && targetCurveMorphState.enabled) {
            com.equiliser.dsp.audio.calibration.TargetCurveMorphEngine
                .computeOffsets(targetCurveMorphState)
                .unityPreampTrimDb
        } else 0f
        return Triple(modulated, powerModifier, morphUnityTrimDb)
    }

    private fun computeBundleTarget(bundle: SessionDspBundle, rawConfig: PersistedDspConfig): ComputedBundleTarget {
        val isCallVoice = rawConfig.callClarityEnabled && _isCallActiveFlow.value
        val (config, powerModifier, morphUnityTrimDb) = resolveModulatedRuntimeConfig(rawConfig, isCallVoice)

        val maxAllowedBoost = if (config.earHealthMaxDbLockEnabled) {
            config.earHealthMaxBoostDb.coerceIn(0f, DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB)
        } else {
            DspConstants.MAX_VOLUME_BOOST_DB
        }
        val safeBoostDb = if (isCallVoice) {
            0f
        } else {
            config.volumeBoostDb.coerceIn(0f, maxAllowedBoost)
        }
        val mbcActiveForBoost = config.mbcEnabled ||
            (config.nightModeEnabled && !isCallVoice) ||
            config.subBassPunchPercent > 0.01f ||
            config.fidelityEnhancerPercent > 0.01f ||
            safeBoostDb > 0.05f
        val boostInputDb = if (mbcActiveForBoost) safeBoostDb * 0.65f else safeBoostDb
        val boostMbcDb = if (mbcActiveForBoost) safeBoostDb * 0.35f else 0f

        val stageResult = EqStageProcessor.synthesizeStageWithSpeakerGuard(
            preCenters = preCenters,
            postCenters = postCenters,
            config = config,
            outputProfile = currentConnectedOutput.profile,
            isCallVoice = isCallVoice,
            safeBoostDb = safeBoostDb,
            boostInputDb = boostInputDb,
            sleepFadeAttenuationDb = (sleepFadeAttenuationDb + talkoverDuckingDb).coerceIn(-48.0f, 0.0f)
        )
        val preGains = stageResult.preGains
        val postGains = stageResult.postGains
        val effectivePreamp = stageResult.effectivePreampDb + morphUnityTrimDb + powerModifier.preampTrimDb

        val mbc = buildStudioMbc(config, isCallVoice, boostMbcDb)
        val limiter = DynamicsStageProcessor.buildVolumeGuardLimiter(config, isCallVoice, safeBoostDb, powerModifier)
        val (virtStrength, bassStrength) = SpatialStageProcessor.computeVirtualizerAndBassStrength(config, isCallVoice)

        var fallbackMb: IntArray? = null
        var fallbackMinMb = -1500
        var fallbackMaxMb = 1500
        bundle.fallbackEqualizer?.let { eq ->
            runCatching {
                val bandCount = eq.numberOfBands.toInt().coerceAtLeast(0)
                val range = eq.bandLevelRange
                fallbackMinMb = range.getOrElse(0) { -1500 }.toInt()
                fallbackMaxMb = range.getOrElse(1) { 1500 }.toInt()
                val centerFreqs = FloatArray(bandCount) { idx ->
                    (eq.getCenterFreq(idx.toShort()) / 1000f).coerceIn(20f, 20000f)
                }
                val sampledDb = BiquadMath.evaluateCompositeResponse(
                    sampleFrequencies = centerFreqs,
                    bands = config.effectiveEqBands(),
                    bassBoostPercent = config.bassBoostPercent,
                    autoEqProfileId = config.autoEqProfileId,
                    subBassPunchPercent = config.subBassPunchPercent,
                    fidelityEnhancerPercent = config.fidelityEnhancerPercent,
                    nightModeEnabled = config.nightModeEnabled,
                    karaokeVocalRemoverEnabled = config.karaokeVocalRemoverEnabled && !isCallVoice,
                    karaokeStrengthPercent = config.karaokeStrengthPercent,
                    highPassHz = config.speakerHighPassHz
                )
                fallbackMb = IntArray(bandCount) { idx ->
                    ((sampledDb[idx] + (sleepFadeAttenuationDb + talkoverDuckingDb).coerceIn(-48.0f, 0.0f)) * 100f).roundToInt().coerceIn(fallbackMinMb, fallbackMaxMb)
                }
            }
        }

        var mbcSignature = if (config.mbcEnabled) 1 else 0
        mbcSignature = 31 * mbcSignature + (if (config.nightModeEnabled) 1 else 0)
        mbcSignature = 31 * mbcSignature + (config.subBassPunchPercent * 10f).roundToInt()
        mbcSignature = 31 * mbcSignature + (config.fidelityEnhancerPercent * 10f).roundToInt()
        mbcSignature = 31 * mbcSignature + (if (isCallVoice) 1 else 0)
        mbcSignature = 31 * mbcSignature + (boostMbcDb * 100f).roundToInt()
        mbcSignature = 31 * mbcSignature + powerModifier.hashCode()

        var limiterSignature = if (config.limiterEnabled) 1 else 0
        limiterSignature = 31 * limiterSignature + (if (isCallVoice) 1 else 0)
        limiterSignature = 31 * limiterSignature + (safeBoostDb * 100f).roundToInt()
        limiterSignature = 31 * limiterSignature + (if (config.earHealthMaxDbLockEnabled) 1 else 0)
        limiterSignature = 31 * limiterSignature + (config.earHealthMaxBoostDb * 10f).roundToInt()
        limiterSignature = 31 * limiterSignature + powerModifier.hashCode()

        return ComputedBundleTarget(
            bundle = bundle,
            runtimeConfig = config,
            enabled = config.dspEnabled,
            effectivePreampDb = effectivePreamp,
            preGains = preGains,
            mbc = mbc,
            postGains = postGains,
            limiter = limiter,
            virtualizerStrength = virtStrength,
            bassBoostStrength = bassStrength,
            fallbackBandMb = fallbackMb,
            fallbackMinMb = fallbackMinMb,
            fallbackMaxMb = fallbackMaxMb,
            safeBoostDb = safeBoostDb,
            isCallVoice = isCallVoice,
            mbcSignature = mbcSignature,
            limiterSignature = limiterSignature
        )
    }

    private fun commitTargetStep(
        target: ComputedBundleTarget,
        t: Float,
        startPreGains: FloatArray,
        startPostGains: FloatArray,
        startPreampDb: Float,
        startVirt: Int,
        startBass: Int,
        startFallbackMb: IntArray?,
        applyDynamicsStages: Boolean
    ): Boolean {
        val bundle = target.bundle
        val runtimeConfig = target.runtimeConfig
        val enabled = target.enabled
        val isCallVoice = target.isCallVoice
        val interpPreamp = startPreampDb + (target.effectivePreampDb - startPreampDb) * t

        return runCatching {
            val dp = bundle.dynamics
            if (dp != null && bundle.preEq != null && bundle.postEqLeft != null && bundle.postEqRight != null) {
                val enabledChanged = bundle.lastEnabled != enabled
                bundle.preEq.isEnabled = enabled
                bundle.postEqLeft.isEnabled = enabled
                bundle.postEqRight.isEnabled = enabled
                if (dp.enabled != enabled) {
                    dp.enabled = enabled
                }

                val (leftOffDb, rightOffDb, pan) = computeChannelSpatialOffsets(runtimeConfig, orbitPhaseRad, isCallVoice)
                val gainL = interpPreamp + leftOffDb
                val gainR = interpPreamp + rightOffDb
                if (enabledChanged || bundle.lastInputGainL.isNaN() || abs(gainL - bundle.lastInputGainL) >= 0.02f) {
                    dp.setInputGainbyChannel(0, gainL)
                    bundle.lastInputGainL = gainL
                }
                if (enabledChanged || bundle.lastInputGainR.isNaN() || abs(gainR - bundle.lastInputGainR) >= 0.02f) {
                    dp.setInputGainbyChannel(1, gainR)
                    bundle.lastInputGainR = gainR
                }

                val preSize = target.preGains.size
                val stepPre = bundle.scratchPreGains?.takeIf { it.size == preSize }
                    ?: FloatArray(preSize).also { bundle.scratchPreGains = it }
                val prevPre = bundle.lastPreGains
                var preDeltaMax = if (prevPre == null || prevPre.size != preSize || enabledChanged) Float.MAX_VALUE else 0f
                for (i in 0 until preSize) {
                    val s = if (i < startPreGains.size) startPreGains[i] else target.preGains[i]
                    val v = s + (target.preGains[i] - s) * t
                    stepPre[i] = v
                    if (prevPre != null && i < prevPre.size) {
                        val d = abs(v - prevPre[i])
                        if (d > preDeltaMax) preDeltaMax = d
                    }
                }
                if (preDeltaMax >= 0.02f) {
                    for (i in 0 until preSize) {
                        bundle.preEq.setBand(i, DynamicsProcessing.EqBand(true, preCutoffs[i], stepPre[i]))
                    }
                    dp.setPreEqAllChannelsTo(bundle.preEq)
                }

                if (applyDynamicsStages) {
                    if (bundle.lastMbcSignature != target.mbcSignature) {
                        dp.setMbcAllChannelsTo(target.mbc)
                        bundle.lastMbcSignature = target.mbcSignature
                    }
                    if (bundle.lastLimiterSignature != target.limiterSignature) {
                        dp.setLimiterAllChannelsTo(target.limiter)
                        bundle.lastLimiterSignature = target.limiterSignature
                    }
                }

                val postSize = target.postGains.size
                val stepPost = bundle.scratchPostGains?.takeIf { it.size == postSize }
                    ?: FloatArray(postSize).also { bundle.scratchPostGains = it }
                for (i in 0 until postSize) {
                    val s = if (i < startPostGains.size) startPostGains[i] else target.postGains[i]
                    stepPost[i] = s + (target.postGains[i] - s) * t
                }
                applySpatialPostEqChannels(
                    dp = dp,
                    postEqLeft = bundle.postEqLeft,
                    postEqRight = bundle.postEqRight,
                    basePostGains = stepPost,
                    config = runtimeConfig,
                    pan = pan,
                    frontBack = cos(orbitPhaseRad).toFloat(),
                    isCallVoice = isCallVoice
                )

                val savedPre = bundle.lastPreGains?.takeIf { it.size == preSize }
                    ?: FloatArray(preSize).also { bundle.lastPreGains = it }
                System.arraycopy(stepPre, 0, savedPre, 0, preSize)
                val savedPost = bundle.lastPostGains?.takeIf { it.size == postSize }
                    ?: FloatArray(postSize).also { bundle.lastPostGains = it }
                System.arraycopy(stepPost, 0, savedPost, 0, postSize)
                bundle.lastPreampDb = interpPreamp
                bundle.lastEnabled = enabled
            } else if (bundle.fallbackEqualizer != null) {
                val eq = bundle.fallbackEqualizer
                if (eq.enabled != enabled) {
                    eq.enabled = enabled
                }
                val targetMb = target.fallbackBandMb ?: IntArray(0)
                val stepMb = IntArray(targetMb.size) { idx ->
                    val s = startFallbackMb?.getOrElse(idx) { targetMb[idx] } ?: targetMb[idx]
                    (s + ((targetMb[idx] - s) * t).roundToInt()).coerceIn(target.fallbackMinMb, target.fallbackMaxMb)
                }
                for (idx in stepMb.indices) {
                    eq.setBandLevel(idx.toShort(), stepMb[idx].toShort())
                }
                bundle.lastFallbackMb = stepMb
                bundle.lastPreampDb = interpPreamp
                bundle.lastEnabled = enabled

                bundle.fallbackLoudness?.let { le ->
                    runCatching {
                        val nightMb = if (runtimeConfig.nightModeEnabled && !isCallVoice) 450 else 0
                        val punchMb = ((runtimeConfig.subBassPunchPercent.coerceIn(0f, 100f) / 100f) * 220f).roundToInt()
                        val preampMb = if (interpPreamp > 0f) (interpPreamp * 100f).roundToInt() else 0
                        val volumeBoostMb = (target.safeBoostDb * 100f * t).roundToInt()
                        val boostMb = when {
                            !enabled -> 0
                            isCallVoice -> 350
                            else -> max(nightMb, preampMb + punchMb + volumeBoostMb).coerceIn(0, 1200)
                        }
                        le.enabled = boostMb > 0
                        if (boostMb > 0) le.setTargetGain(boostMb)
                    }
                }
            }

            val interpVirt = (startVirt + ((target.virtualizerStrength - startVirt) * t).roundToInt()).coerceIn(0, 1000)
            bundle.virtualizer?.let { virt ->
                runCatching {
                    val useVirt = enabled && interpVirt > 0
                    val virtToggled = virt.enabled != useVirt
                    if (virtToggled) {
                        virt.enabled = useVirt
                    }
                    if (useVirt) {
                        val desiredMode = if (runtimeConfig.binaural3dEnabled && !isCallVoice) {
                            Virtualizer.VIRTUALIZATION_MODE_BINAURAL
                        } else {
                            Virtualizer.VIRTUALIZATION_MODE_AUTO
                        }
                        if (bundle.lastVirtMode != desiredMode) {
                            runCatching {
                                virt.forceVirtualizationMode(desiredMode)
                            }
                            bundle.lastVirtMode = desiredMode
                        }
                        if (virt.strengthSupported && (virtToggled || bundle.lastVirtStrength != interpVirt)) {
                            virt.setStrength(interpVirt.toShort())
                        }
                    }
                }
            }
            bundle.lastVirtStrength = interpVirt

            val interpBass = (startBass + ((target.bassBoostStrength - startBass) * t).roundToInt()).coerceIn(0, 1000)
            bundle.bassBoost?.let { bb ->
                runCatching {
                    val useBass = enabled && interpBass > 0
                    val bassToggled = bb.enabled != useBass
                    if (bassToggled) {
                        bb.enabled = useBass
                    }
                    if (useBass && bb.strengthSupported && (bassToggled || bundle.lastBassStrength != interpBass)) {
                        bb.setStrength(interpBass.toShort())
                    }
                }
            }
            bundle.lastBassStrength = interpBass
            true
        }.getOrElse { err ->
            Log.w(TAG, "Failed updating DSP bundle for session ${bundle.sessionId}: ${err.message}")
            false
        }
    }

    private fun publishSessionSnapshot() {
        val list = activeBundles.values
            .map { bundle ->
                ActiveSessionInfo(
                    sessionId = bundle.sessionId,
                    packageName = bundle.packageName,
                    isGlobalMix = bundle.sessionId == GLOBAL_SESSION_ID
                )
            }
            .sortedWith(compareByDescending<ActiveSessionInfo> { it.isGlobalMix }.thenBy { it.sessionId })
        _activeSessions.value = list

        val inCallClarity = _isCallActiveFlow.value && latestConfig.callClarityEnabled
        val perAppActive = if (latestConfig.perAppEqEnabled && !inCallClarity) _activePerAppOverrideFlow.value else null
        val playbackActive = _isAudioPlayingFlow.value || inCallClarity || isPlaybackLikelyActive()
        val activePowerLabel = when {
            latestConfig.gamingFpsMode.enabled -> "FPS ${latestConfig.gamingFpsMode.profile.displayName} • Gunshot Limiter"
            latestConfig.bikeMode.enabled -> "Bike Wind-Noise HPF (${latestConfig.bikeMode.windNoiseHpfHz.toInt()} Hz)"
            latestConfig.carMode.enabled -> "Car Mode • ${latestConfig.carMode.roadNoiseLevel.displayName}"
            else -> null
        }
        val hasVerifiedEnabledEffect = activeBundles.values.any { bundle ->
            runCatching {
                bundle.dynamics?.enabled == true || bundle.fallbackEqualizer?.enabled == true
            }.getOrDefault(false)
        }
        _engineRuntimeState.value = resolveRuntimeState(
            dspEnabled = latestConfig.dspEnabled,
            sessionSuspended = sessionSuspended,
            isIdleAutoSuspended = _isIdleAutoSuspendedFlow.value,
            playbackActive = playbackActive,
            isRecovering = isRecovering.get(),
            hasVerifiedEnabledEffect = hasVerifiedEnabledEffect
        )

        _engineStatusMessage.value = when {
            RuntimeIntegrityGuard.verify(appContext).isCompromised -> "Integrity Verification Failed"
            !latestConfig.dspEnabled -> "DSP Engine Bypassed"
            isRecovering.get() && playbackActive -> "Recovering DSP Session…"
            _isIdleAutoSuspendedFlow.value -> "Smart Auto-Off Standby (${latestConfig.smartIdleTimeoutMinutes}m Idle • Instant Resume)"
            inCallClarity -> "Call Clarity & Voice Boost Active"
            !playbackActive -> "Standby • Waiting for Audio"
            activePowerLabel != null -> activePowerLabel
            perAppActive != null -> "Per-App EQ • ${perAppActive.appName}"
            list.isEmpty() -> "Waiting for Audio Stream"
            list.any { it.isGlobalMix } -> {
                val extra = list.count { !it.isGlobalMix }
                val boostTag = if (latestConfig.volumeBoostDb > 0.1f) {
                    " • +${String.format(java.util.Locale.US, "%.1f", latestConfig.volumeBoostDb)} dB Boost"
                } else ""
                if (extra > 0) "Global Mix (0) + $extra Player Session(s)$boostTag" else "System-Wide Global Mix (Session 0)$boostTag"
            }
            else -> "${list.size} Active Player Session(s)"
        }
    }
}
