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
import com.equiliser.dsp.model.ActiveSessionInfo
import com.equiliser.dsp.model.AppEqProfile
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.PersistedDspConfig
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
        private const val LOOKAHEAD_FRAME_MS = 5.0f
        private val MBC_CUTOFFS_HZ = floatArrayOf(120f, 600f, 4000f, 20000f)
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
        SupervisorJob() + dspDispatcher + CoroutineExceptionHandler { _, _ -> }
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

    private val _engineStatusMessage = MutableStateFlow("DSP Ready")
    val engineStatusMessage: StateFlow<String> = _engineStatusMessage.asStateFlow()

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
    private var adaptivePreampOffsetDb: Float = 0.0f

    @Volatile
    var onPlaybackEventWakeCallback: (() -> Unit)? = null

    @Volatile
    private var sleepFadeAttenuationDb: Float = 0.0f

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

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            if (sessionSuspended) return
            updatePlaybackState(configs)
            mainHandler.removeCallbacks(delayedPlaybackCheckRunnable)
            mainHandler.postDelayed(delayedPlaybackCheckRunnable, 160L)
        }
    }

    private val modeChangedListener: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AudioManager.OnModeChangedListener {
            if (!sessionSuspended) {
                updatePlaybackState(null)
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
                    }
                }
            }
        } else {
            null
        }
    }

    private fun hasReadPhoneStatePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun detectVoiceCallActive(@Suppress("UNUSED_PARAMETER") configs: List<AudioPlaybackConfiguration>?): Boolean {
        val tm = telephonyManager
        if (telephonyCallState != TelephonyManager.CALL_STATE_IDLE) {
            // Re-verify live call state in case a CALL_STATE_IDLE callback was missed.
            if (tm != null && hasReadPhoneStatePermission()) {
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
        // Rely on AudioManager.isMusicActive rather than raw activePlaybackConfigurations for media/game,
        // because paused or idle players/browsers often retain USAGE_MEDIA/USAGE_GAME tracks without audio.
        val musicActive = runCatching { audioManager.isMusicActive }.getOrDefault(false)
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
                        val restored = preCallMusicSnapshot ?: latestConfig
                        preCallMusicSnapshot = null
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
        val pollIntervalMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 1200L else 450L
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
                !runCatching { audioManager.isMusicActive }.getOrDefault(false)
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
        if (sessionSuspended) return
        startCallbacks()
        if (_isIdleAutoSuspendedFlow.value && !runCatching { audioManager.isMusicActive }.getOrDefault(false)) {
            return
        }
        dspScope.launch {
            if (!sessionSuspended && latestConfig.dspEnabled) {
                if (_isIdleAutoSuspendedFlow.value) {
                    _isIdleAutoSuspendedFlow.value = false
                }
                reconcileSessionsInternal()
                applyParametersToAllBundles(latestConfig)
                reconcileOrbitLoop()
                publishSessionSnapshot()
            }
        }
    }

    fun startCallbacks() {
        if (!playbackCallbackRegistered) {
            playbackCallbackRegistered = true
            runCatching {
                audioManager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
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
        latestConfig = config
        sleepFadeAttenuationDb = 0.0f
        sessionSuspended = false
        _isIdleAutoSuspendedFlow.value = false
        startCallbacks()
        applyConfig(config)
    }

    fun stopAndReleaseAllImmediate() {
        sleepFadeAttenuationDb = 0.0f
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
        val snapshot = activeBundles.values.toList()
        activeBundles.clear()
        snapshot.forEach { it.releaseSafe() }
        _activeSessions.value = emptyList()
        _engineStatusMessage.value = "Stopped (Closed from Recents)"
        dspScope.launch {
            activeBundles.values.forEach { it.releaseSafe() }
            activeBundles.clear()
            publishSessionSnapshot()
        }
    }

    fun stopAndReleaseAll() {
        stopAndReleaseAllImmediate()
    }

    fun bypassAndReleaseAllImmediate() {
        sleepFadeAttenuationDb = 0.0f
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
        _activeSessions.value = emptyList()
        _engineStatusMessage.value = "DSP Engine Bypassed"
        dspScope.launch {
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

    fun setSleepFadeAttenuationDb(attenuationDb: Float) {
        val clamped = attenuationDb.coerceIn(-48.0f, 0.0f)
        if (abs(sleepFadeAttenuationDb - clamped) < 0.05f) return
        sleepFadeAttenuationDb = clamped
        if (sessionSuspended || !latestConfig.dspEnabled || _isIdleAutoSuspendedFlow.value) return
        dspScope.launch {
            if (sessionSuspended || !latestConfig.dspEnabled || _isIdleAutoSuspendedFlow.value) return@launch
            val isCallVoice = latestConfig.callClarityEnabled && _isCallActiveFlow.value
            val runtimeCfg = resolveEffectiveRuntimeConfig(latestConfig)
            val safeBoostDb = if (isCallVoice) {
                0f
            } else {
                runtimeCfg.volumeBoostDb.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB)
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
                bands = runtimeCfg.bands,
                bassBoostPercent = runtimeCfg.bassBoostPercent,
                autoEqProfileId = runtimeCfg.autoEqProfileId,
                subBassPunchPercent = runtimeCfg.subBassPunchPercent,
                fidelityEnhancerPercent = runtimeCfg.fidelityEnhancerPercent,
                nightModeEnabled = runtimeCfg.nightModeEnabled,
                highPassHz = runtimeCfg.speakerHighPassHz
            ) + boostInputDb + sleepFadeAttenuationDb
            val (leftOffDb, rightOffDb, _) = computeChannelSpatialOffsets(runtimeCfg, orbitPhaseRad, isCallVoice)
            for (bundle in activeBundles.values) {
                runCatching {
                    val dp = bundle.dynamics
                    if (dp != null) {
                        dp.setInputGainbyChannel(0, targetInputGain + leftOffDb)
                        dp.setInputGainbyChannel(1, targetInputGain + rightOffDb)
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
        if (!config.dspEnabled || isCallVoice) {
            _stereoVolumesFlow.value = 1.0f to 1.0f
            return Triple(0f, 0f, 0f)
        }
        val bal = (config.stereoBalance.coerceIn(-100f, 100f)) / 100f
        val orbitPan = if (config.orbit3dEnabled) {
            (sin(phaseRad).toFloat()) * (config.orbit3dDepthPercent.coerceIn(15f, 100f) / 100f)
        } else {
            0f
        }
        val pan = (orbitPan + bal).coerceIn(-1f, 1f)
        if (abs(pan) < 0.01f && !config.orbit3dEnabled) {
            _stereoVolumesFlow.value = 1.0f to 1.0f
            return Triple(0f, 0f, 0f)
        }

        val leftDb = if (pan > 0f) (-16.5f * pan) else (-1.8f * pan)
        val rightDb = if (pan < 0f) (16.5f * pan) else (1.8f * pan)

        val leftLin = min(1.0f, max(0.08f, if (pan > 0f) 1.0f - 0.88f * pan else 1.0f))
        val rightLin = min(1.0f, max(0.08f, if (pan < 0f) 1.0f + 0.88f * pan else 1.0f))
        _stereoVolumesFlow.value = leftLin to rightLin
        return Triple(leftDb, rightDb, pan)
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
        val binauralActive = config.binaural3dEnabled && !isCallVoice
        val orbitActive = config.orbit3dEnabled && !isCallVoice
        val karaokeActive = config.karaokeVocalRemoverEnabled && !isCallVoice

        if (!binauralActive && !orbitActive && !karaokeActive && abs(pan) < 0.02f) {
            for (i in basePostGains.indices) {
                postEqLeft.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], basePostGains[i]))
            }
            dp.setPostEqAllChannelsTo(postEqLeft)
            return
        }

        val surroundNorm = if (binauralActive) {
            (config.binauralSurroundIntensityPercent.coerceIn(0f, 100f) / 100f)
        } else 0f
        val roomNorm = if (binauralActive) {
            (config.binauralRoomSizePercent.coerceIn(0f, 100f) / 100f)
        } else 0f
        val karaokeNorm = if (karaokeActive) {
            (config.karaokeStrengthPercent.coerceIn(10f, 100f) / 100f)
        } else 0f

        for (i in basePostGains.indices) {
            val fc = postCenters[i]
            val hrtfWeight = if (fc >= 1600f) min(1f, (fc - 1600f) / 4400f) else 0f
            val elevDb = if (orbitActive) frontBack * 1.4f * hrtfWeight else 0f
            val orbitLeft = (if (pan > 0f) -5.5f * pan else -1.8f * pan) * hrtfWeight + elevDb
            val orbitRight = (if (pan < 0f) 5.5f * pan else 1.8f * pan) * hrtfWeight + elevDb

            // Binaural room early-reflection warmth + subtle L/R pinna spectral decorrelation
            var binauralLeft = 0f
            var binauralRight = 0f
            if (binauralActive) {
                val roomWarmth = if (fc in 140f..520f) roomNorm * 1.35f else 0f
                val pinnaAir = if (fc >= 2400f) surroundNorm * 1.65f * min(1f, (fc - 2400f) / 5600f) else 0f
                val combPhase = sin((i.toDouble() * (0.55 + roomNorm * 0.35))).toFloat()
                val decorrelationDb = combPhase * surroundNorm * 1.15f * (if (fc >= 320f) 1f else 0.25f)
                binauralLeft = roomWarmth + pinnaAir + decorrelationDb
                binauralRight = roomWarmth + pinnaAir - decorrelationDb
            }

            // Karaoke / Vocal Remover: attenuate center-panned 300 Hz - 3.5 kHz vocals while preserving stereo side channels
            var karaokeLeft = 0f
            var karaokeRight = 0f
            if (karaokeActive && fc in 300f..3500f) {
                val sideComb = if (i % 2 == 0) 2.6f * karaokeNorm else -2.6f * karaokeNorm
                karaokeLeft = sideComb
                karaokeRight = -sideComb
            }

            val leftGain = (basePostGains[i] + orbitLeft + binauralLeft + karaokeLeft).coerceIn(-24f, 24f)
            val rightGain = (basePostGains[i] + orbitRight + binauralRight + karaokeRight).coerceIn(-24f, 24f)
            postEqLeft.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], leftGain))
            postEqRight.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], rightGain))
        }
        dp.setPostEqByChannelIndex(0, postEqLeft)
        dp.setPostEqByChannelIndex(1, postEqRight)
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
            while (isActive && !sessionSuspended) {
                val curCfg = latestConfig
                val callNow = _isCallActiveFlow.value && curCfg.callClarityEnabled
                val activeNow = _isAudioPlayingFlow.value || knownAppSessions.isNotEmpty()
                if (!curCfg.dspEnabled || !curCfg.orbit3dEnabled || callNow || (curCfg.ultraLowBatteryMode && !activeNow)) {
                    computeChannelSpatialOffsets(curCfg, orbitPhaseRad, callNow)
                    break
                }
                val now = android.os.SystemClock.elapsedRealtime()
                val dtSec = ((now - lastOrbitTickMs).coerceIn(10L, 120L)) / 1000.0
                lastOrbitTickMs = now
                val speedHz = curCfg.orbit3dSpeedHz.coerceIn(0.05f, 0.50f).toDouble()
                orbitPhaseRad = (orbitPhaseRad + 2.0 * PI * speedHz * dtSec) % (2.0 * PI)

                val runtimeCfg = resolveEffectiveRuntimeConfig(curCfg)
                val safeBoostDb = runtimeCfg.volumeBoostDb.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB)
                val mbcOnForBoost = runtimeCfg.mbcEnabled || runtimeCfg.nightModeEnabled ||
                    runtimeCfg.subBassPunchPercent > 0.01f || runtimeCfg.fidelityEnhancerPercent > 0.01f
                val boostInputDb = if (mbcOnForBoost) safeBoostDb * 0.65f else safeBoostDb
                val effPreamp = BiquadMath.effectivePreampDb(
                    manualPreampDb = runtimeCfg.preampDb,
                    autoPreamp = runtimeCfg.autoPreamp,
                    bands = runtimeCfg.bands,
                    bassBoostPercent = runtimeCfg.bassBoostPercent,
                    autoEqProfileId = runtimeCfg.autoEqProfileId,
                    subBassPunchPercent = runtimeCfg.subBassPunchPercent,
                    fidelityEnhancerPercent = runtimeCfg.fidelityEnhancerPercent,
                    nightModeEnabled = runtimeCfg.nightModeEnabled,
                    highPassHz = runtimeCfg.speakerHighPassHz
                ) + boostInputDb + sleepFadeAttenuationDb
                val (leftOffDb, rightOffDb, pan) = computeChannelSpatialOffsets(runtimeCfg, orbitPhaseRad, false)
                val frontBack = cos(orbitPhaseRad).toFloat()
                val (_, basePostGains) = BiquadMath.synthesizeStageGains(
                    preCenters = preCenters,
                    postCenters = postCenters,
                    bands = runtimeCfg.bands,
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
                    runCatching {
                        dp.setInputGainbyChannel(0, effectiveIn + leftOffDb)
                        dp.setInputGainbyChannel(1, effectiveIn + rightOffDb)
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
                delay(40L)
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

        if (!activeBundles.containsKey(GLOBAL_SESSION_ID)) {
            attachOrUpdateSessionInternal(GLOBAL_SESSION_ID, "System Global Mix")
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
        val integrity = RuntimeIntegrityGuard.verify(appContext)
        if (integrity.isCompromised) {
            return base.copy(
                dspEnabled = false,
                bands = PersistedDspConfig.defaultFlatBands(),
                preampDb = 0f,
                bassBoostPercent = 0f,
                virtualizerPercent = 0f,
                binaural3dEnabled = false,
                subBassPunchPercent = 0f,
                fidelityEnhancerPercent = 0f,
                nightModeEnabled = false,
                autoEqProfileId = null,
                volumeBoostDb = 0f
            )
        }

        val inCallClarity = base.callClarityEnabled && _isCallActiveFlow.value
        if (inCallClarity) {
            val callPreset = BuiltInPresets.findById(BuiltInPresets.CALL_VOICE_PRESET_ID)
            if (callPreset != null) {
                return base.copy(
                    bands = callPreset.bands,
                    preampDb = callPreset.preampDb,
                    autoPreamp = true,
                    bassBoostPercent = 0f,
                    virtualizerPercent = 0f,
                    binaural3dEnabled = false,
                    orbit3dEnabled = false,
                    subBassPunchPercent = 0f,
                    fidelityEnhancerPercent = 0f,
                    nightModeEnabled = false,
                    karaokeVocalRemoverEnabled = false,
                    mbcEnabled = true,
                    limiterEnabled = true,
                    stageMode = EqStageMode.PRE_EQ_ONLY,
                    volumeBoostDb = 0f,
                    speakerHighPassHz = if (callPreset.highPassHz > 0f) callPreset.highPassHz else 100f
                )
            }
        }

        var working = base
        val perApp = if (base.perAppEqEnabled) _activePerAppOverrideFlow.value else null
        if (perApp != null) {
            val preset = BuiltInPresets.findById(perApp.presetId)
                ?: base.customPresets.firstOrNull { it.id == perApp.presetId }
            if (preset != null) {
                working = base.copy(
                    activePresetId = preset.id,
                    bands = preset.bands,
                    preampDb = preset.preampDb,
                    autoPreamp = preset.autoPreamp,
                    bassBoostPercent = preset.bassBoostPercent,
                    virtualizerPercent = preset.virtualizerPercent,
                    binaural3dEnabled = preset.binaural3dEnabled,
                    binauralRoomSizePercent = preset.binauralRoomSizePercent,
                    binauralSurroundIntensityPercent = preset.binauralSurroundIntensityPercent,
                    subBassPunchPercent = preset.subBassPunchPercent,
                    fidelityEnhancerPercent = preset.fidelityEnhancerPercent,
                    nightModeEnabled = preset.nightModeEnabled,
                    mbcEnabled = preset.mbcEnabled,
                    volumeBoostDb = preset.volumeBoostDb,
                    speakerHighPassHz = preset.highPassHz,
                    limiterEnabled = preset.limiterEnabled,
                    stageMode = preset.stageMode
                )
            }
        }

        if (working.isAutoOrAiActive && perApp == null) {
            val out = currentConnectedOutput
            val trim = SmartAutoPresetClassifier.computeOutputDeviceBandTrimDb(out.rawDeviceType, out.profile)
            val adaptive = adaptiveBandOffsetsDb
            val trimmedBands = working.bands.mapIndexed { idx, band ->
                val extra = trim.getOrElse(idx) { 0f } + adaptive.getOrElse(idx) { 0f }
                band.copy(gainDb = band.gainDb + extra).clamped()
            }
            val adjustedPreamp = (working.preampDb + adaptivePreampOffsetDb)
                .coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB)
            working = working.copy(bands = trimmedBands, preampDb = adjustedPreamp)
        }

        return working
    }

    private fun buildStudioMbc(
        config: PersistedDspConfig,
        isCallVoice: Boolean,
        mbcBoostDb: Float = 0f
    ): DynamicsProcessing.Mbc {
        val punchNorm = (config.subBassPunchPercent.coerceIn(0f, 100f) / 100f)
        val fidelityNorm = (config.fidelityEnhancerPercent.coerceIn(0f, 100f) / 100f)
        val nightActive = config.nightModeEnabled && !isCallVoice
        val mbcActive = isCallVoice || config.mbcEnabled || nightActive ||
            punchNorm > 0.01f || fidelityNorm > 0.01f || mbcBoostDb > 0.05f

        val mbc = DynamicsProcessing.Mbc(true, mbcActive, DspConstants.MBC_BAND_COUNT)
        val attacksMs = when {
            isCallVoice -> floatArrayOf(6.0f, 4.0f, 4.0f, 5.0f)
            nightActive -> floatArrayOf(5.0f, 7.0f, 6.0f, 4.0f)
            else -> floatArrayOf(8.0f - punchNorm * 2.5f, 12.0f, 10.0f, 6.0f)
        }
        val releasesMs = when {
            isCallVoice -> floatArrayOf(90.0f, 80.0f, 75.0f, 85.0f)
            nightActive -> floatArrayOf(120.0f, 140.0f, 125.0f, 95.0f)
            else -> floatArrayOf(95.0f - punchNorm * 20.0f, 110.0f, 90.0f, 75.0f)
        }
        val ratios = when {
            isCallVoice -> floatArrayOf(2.4f, 2.2f, 2.2f, 2.0f)
            nightActive -> floatArrayOf(4.0f, 3.6f, 3.8f, 3.4f)
            else -> floatArrayOf(
                1.50f + punchNorm * 0.30f,
                1.50f,
                1.50f,
                1.45f + fidelityNorm * 0.25f
            )
        }
        val thresholdsDb = when {
            isCallVoice -> floatArrayOf(-16.0f, -14.0f, -14.0f, -18.0f)
            nightActive -> floatArrayOf(-22.0f, -20.0f, -20.0f, -22.0f)
            else -> floatArrayOf(-1.5f, -1.5f, -1.5f, -1.5f)
        }
        val kneesDb = when {
            isCallVoice -> floatArrayOf(3.5f, 4.0f, 4.0f, 3.5f)
            nightActive -> floatArrayOf(5.0f, 5.0f, 5.0f, 5.0f)
            else -> floatArrayOf(3.0f, 3.0f, 3.0f, 3.0f)
        }
        val postGainsDb = when {
            isCallVoice -> floatArrayOf(-2.0f, 1.8f, 2.4f, 0.4f)
            nightActive -> floatArrayOf(
                2.2f + punchNorm * 1.4f + mbcBoostDb,
                5.4f + mbcBoostDb,
                5.8f + mbcBoostDb,
                2.8f + fidelityNorm * 1.5f + mbcBoostDb
            )
            else -> floatArrayOf(
                0.8f + punchNorm * 2.2f + mbcBoostDb,
                0.6f + mbcBoostDb,
                0.7f + mbcBoostDb,
                0.6f + fidelityNorm * 1.8f + mbcBoostDb
            )
        }

        for (i in 0 until DspConstants.MBC_BAND_COUNT) {
            val band = DynamicsProcessing.MbcBand(
                mbcActive,
                MBC_CUTOFFS_HZ[i],
                attacksMs[i],
                releasesMs[i],
                ratios[i],
                thresholdsDb[i],
                kneesDb[i],
                -72.0f,
                1.0f,
                0.0f,
                if (mbcActive) postGainsDb[i].coerceIn(-12f, 14f) else 0.0f
            )
            mbc.setBand(i, band)
        }
        return mbc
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
                .setPreferredFrameDuration(10.0f)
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
        val isCallVoice: Boolean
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

        val targets = ArrayList<ComputedBundleTarget>(activeBundles.size)
        for (bundle in activeBundles.values) {
            runCatching { computeBundleTarget(bundle, config) }.getOrNull()?.let { targets.add(it) }
        }
        if (targets.isEmpty()) return

        var maxDelta = 0f
        var allHavePreviousState = true
        for (t in targets) {
            val b = t.bundle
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

    private fun computeBundleTarget(bundle: SessionDspBundle, rawConfig: PersistedDspConfig): ComputedBundleTarget {
        val isCallVoice = rawConfig.callClarityEnabled && _isCallActiveFlow.value
        val config = resolveEffectiveRuntimeConfig(rawConfig)

        val safeBoostDb = if (isCallVoice) {
            0f
        } else {
            config.volumeBoostDb.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB)
        }
        val mbcActiveForBoost = config.mbcEnabled ||
            (config.nightModeEnabled && !isCallVoice) ||
            config.subBassPunchPercent > 0.01f ||
            config.fidelityEnhancerPercent > 0.01f ||
            safeBoostDb > 0.05f
        val boostInputDb = if (mbcActiveForBoost) safeBoostDb * 0.65f else safeBoostDb
        val boostMbcDb = if (mbcActiveForBoost) safeBoostDb * 0.35f else 0f

        val (rawPreGains, postGains) = BiquadMath.synthesizeStageGains(
            preCenters = preCenters,
            postCenters = postCenters,
            bands = config.bands,
            bassBoostPercent = config.bassBoostPercent,
            stageMode = config.stageMode,
            autoEqProfileId = config.autoEqProfileId,
            subBassPunchPercent = config.subBassPunchPercent,
            fidelityEnhancerPercent = config.fidelityEnhancerPercent,
            nightModeEnabled = config.nightModeEnabled,
            karaokeVocalRemoverEnabled = config.karaokeVocalRemoverEnabled && !isCallVoice,
            karaokeStrengthPercent = config.karaokeStrengthPercent,
            highPassHz = config.speakerHighPassHz
        )

        // Speaker hardware excursion guard when Volume Booster is active on built-in micro-speakers
        val preGains = if (!isCallVoice && safeBoostDb > 0.5f && currentConnectedOutput.profile == OutputDeviceProfile.SPEAKER) {
            val subCutDb = -(safeBoostDb * 0.45f)
            FloatArray(rawPreGains.size) { i ->
                if (preCenters[i] < 65f) (rawPreGains[i] + subCutDb).coerceIn(-24f, 24f) else rawPreGains[i]
            }
        } else {
            rawPreGains
        }

        val effectivePreamp = BiquadMath.effectivePreampDb(
            manualPreampDb = config.preampDb,
            autoPreamp = config.autoPreamp,
            bands = config.bands,
            bassBoostPercent = config.bassBoostPercent,
            autoEqProfileId = config.autoEqProfileId,
            subBassPunchPercent = config.subBassPunchPercent,
            fidelityEnhancerPercent = config.fidelityEnhancerPercent,
            nightModeEnabled = config.nightModeEnabled,
            highPassHz = config.speakerHighPassHz
        ) + boostInputDb + sleepFadeAttenuationDb

        val mbc = buildStudioMbc(config, isCallVoice, boostMbcDb)
        val limiter = DynamicsProcessing.Limiter(
            true,
            config.limiterEnabled || isCallVoice || safeBoostDb > 0.05f,
            0,
            DspConstants.LIMITER_ATTACK_MS,
            DspConstants.LIMITER_RELEASE_MS,
            DspConstants.LIMITER_RATIO,
            DspConstants.LIMITER_THRESHOLD_DBFS,
            0.0f
        )

        val baseVirt = ((config.virtualizerPercent.coerceIn(0f, 100f) / 100f) * 1000f)
            .roundToInt()
            .coerceIn(0, 1000)
        val binauralVirt = if (config.binaural3dEnabled && !isCallVoice) {
            val intensity = config.binauralSurroundIntensityPercent.coerceIn(0f, 100f) / 100f
            val room = config.binauralRoomSizePercent.coerceIn(0f, 100f) / 100f
            ((intensity * 0.78f + room * 0.22f) * 1000f).roundToInt().coerceIn(200, 1000)
        } else {
            0
        }
        val orbitVirt = if (config.orbit3dEnabled && !isCallVoice) 780 else 0
        val karaokeVirt = if (config.karaokeVocalRemoverEnabled && !isCallVoice) {
            ((config.karaokeStrengthPercent.coerceIn(10f, 100f) / 100f) * 680f).roundToInt()
        } else 0
        val virtStrength = max(max(baseVirt, karaokeVirt), max(binauralVirt, orbitVirt)).toShort()
        val bassStrength = if (isCallVoice) {
            0.toShort()
        } else {
            ((config.bassBoostPercent.coerceIn(0f, 100f) * 5.8f) +
                (config.subBassPunchPercent.coerceIn(0f, 100f) * 4.2f))
                .roundToInt()
                .coerceIn(0, 1000)
                .toShort()
        }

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
                    bands = config.bands,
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
                    ((sampledDb[idx] + sleepFadeAttenuationDb) * 100f).roundToInt().coerceIn(fallbackMinMb, fallbackMaxMb)
                }
            }
        }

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
            isCallVoice = isCallVoice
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
                bundle.preEq.isEnabled = enabled
                bundle.postEqLeft.isEnabled = enabled
                bundle.postEqRight.isEnabled = enabled
                if (dp.enabled != enabled) {
                    dp.enabled = enabled
                }

                val (leftOffDb, rightOffDb, pan) = computeChannelSpatialOffsets(runtimeConfig, orbitPhaseRad, isCallVoice)
                dp.setInputGainbyChannel(0, interpPreamp + leftOffDb)
                dp.setInputGainbyChannel(1, interpPreamp + rightOffDb)

                val stepPre = FloatArray(target.preGains.size) { i ->
                    val s = startPreGains.getOrElse(i) { target.preGains[i] }
                    s + (target.preGains[i] - s) * t
                }
                for (i in stepPre.indices) {
                    bundle.preEq.setBand(i, DynamicsProcessing.EqBand(true, preCutoffs[i], stepPre[i]))
                }
                dp.setPreEqAllChannelsTo(bundle.preEq)

                if (applyDynamicsStages) {
                    dp.setMbcAllChannelsTo(target.mbc)
                    dp.setLimiterAllChannelsTo(target.limiter)
                }

                val stepPost = FloatArray(target.postGains.size) { i ->
                    val s = startPostGains.getOrElse(i) { target.postGains[i] }
                    s + (target.postGains[i] - s) * t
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

                bundle.lastPreGains = stepPre
                bundle.lastPostGains = stepPost
                bundle.lastPreampDb = interpPreamp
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
                    if (virt.enabled != useVirt) {
                        virt.enabled = useVirt
                    }
                    if (useVirt) {
                        if (runtimeConfig.binaural3dEnabled && !isCallVoice) {
                            runCatching {
                                virt.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_BINAURAL)
                            }
                        } else {
                            runCatching {
                                virt.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_AUTO)
                            }
                        }
                        if (virt.strengthSupported) {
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
                    if (bb.enabled != useBass) {
                        bb.enabled = useBass
                    }
                    if (useBass && bb.strengthSupported) {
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
        val playbackActive = _isAudioPlayingFlow.value || inCallClarity ||
            runCatching { audioManager.isMusicActive }.getOrDefault(false)
        _engineStatusMessage.value = when {
            RuntimeIntegrityGuard.verify(appContext).isCompromised -> "Integrity Verification Failed"
            !latestConfig.dspEnabled -> "DSP Engine Bypassed"
            _isIdleAutoSuspendedFlow.value -> "Smart Auto-Off Standby (${latestConfig.smartIdleTimeoutMinutes}m Idle • Instant Resume)"
            inCallClarity -> "Call Clarity & Voice Boost Active"
            perAppActive != null -> "Per-App EQ • ${perAppActive.appName}"
            latestConfig.ultraLowBatteryMode && !playbackActive -> "Ultra-Low Battery Idle Sleep (0.0% DSP)"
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
