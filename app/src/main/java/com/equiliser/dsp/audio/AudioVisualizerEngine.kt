package com.equiliser.dsp.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.VisualizerFrame
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time 60fps Audio Spectrum (FFT) & Waveform capture engine built on `android.media.audiofx.Visualizer`.
 *
 * - Attaches to Global Session 0 or active player session when `RECORD_AUDIO` is granted AND
 *   either the in-app visualizer is visible (`uiVisible`) or the system-wide Reactive Edge Glow
 *   overlay is enabled (`edgeLightingEnabled`).
 * - Automatically sleeps at 0% CPU when neither consumer is active or when audio is silent in background.
 * - Provides seamless, EQ-curved reactive fallback animation when `AudioManager.isMusicActive` is true
 *   but raw PCM capture is restricted by DRM/offload or `RECORD_AUDIO` has not been granted yet.
 */
class AudioVisualizerEngine(
    context: Context,
    private val dspEngine: DspEngineManager
) {
    companion object {
        private const val TAG = "AudioVisualizerEngine"
        private const val BIN_COUNT = DspConstants.VISUALIZER_BIN_COUNT
        private const val WAVE_COUNT = DspConstants.VISUALIZER_WAVE_POINTS
        const val SILENCE_SLEEP_TIMEOUT_MS = 1_200L
        const val SILENCE_RMS_DBFS_THRESHOLD = -60.0f
        const val SILENCE_RMS_THRESHOLD = 0.001f // -60 dBFS linear amplitude (20*log10(0.001) = -60)
        private const val HW_MEASUREMENT_SILENT_PEAK_MB = -5400 // -54 dBFS true pre-scaling peak
        private const val HW_MEASUREMENT_SILENT_RMS_MB = -6000  // -60 dBFS true pre-scaling RMS
        private const val WAVEFORM_MIN_AUDIBLE_RMS = 0.014f     // Safely above 8-bit 1-LSB dither (0.0078125)
        private const val WAVEFORM_MIN_AUDIBLE_PEAK = 0.025f    // Safely above 3-LSB quantization ripple
        private const val FFT_BIN_NOISE_FLOOR_MAG = 1.35f       // Rejects 1-LSB FFT noise floor
        private const val FFT_MIN_SINGLE_BIN_ENERGY = 0.14f
        private const val FFT_MIN_MULTI_BIN_ENERGY = 0.07f
        private const val FFT_ACTIVE_BIN_THRESHOLD = 0.06f
        private const val CONSECUTIVE_ACTIVE_CONFIRM_FRAMES = 2
        private const val PCM_FRESH_WINDOW_MS = 450L
        private const val DECAY_TO_ZERO_DURATION_MS = 300L
        private const val MUSIC_ACTIVE_POLL_INTERVAL_MS = 200L
        private const val SESSION_FALLBACK_PROBE_MS = 1_200L
        private const val RECONNECT_FLAT_TIMEOUT_MS = 4_000L
        private const val HW_SILENT_CHECK_INTERVAL_MS = 150L
        private const val RECONNECT_BACKOFF_INITIAL_MS = 1_500L
        private const val RECONNECT_BACKOFF_MAX_MS = 12_000L
        private const val UI_IDLE_WATCHDOG_MS = 500L

        /**
         * Returns true when the given linear RMS amplitude is strictly below -60 dBFS.
         */
        fun isBelowSilenceThreshold(rmsLinear: Float): Boolean {
            if (!rmsLinear.isFinite() || rmsLinear <= 0f) return true
            val dbfs = 20.0 * log10(rmsLinear.toDouble())
            return dbfs < SILENCE_RMS_DBFS_THRESHOLD.toDouble()
        }

        /**
         * Evaluates Android Visualizer [Visualizer.MEASUREMENT_MODE_PEAK_RMS] millibel readings
         * captured before SCALING_MODE_NORMALIZED amplification. Returns true when output is
         * digital silence or sub-noise-floor. Returns false for (0, 0) so unsupported OEM HALs
         * do not falsely mute real playback.
         */
        fun isHardwareMeasurementSilent(peakMb: Int, rmsMb: Int): Boolean {
            if (peakMb == 0 && rmsMb == 0) return false
            return peakMb <= HW_MEASUREMENT_SILENT_PEAK_MB && rmsMb <= HW_MEASUREMENT_SILENT_RMS_MB
        }

        /**
         * Returns true when DC-centered 8-bit PCM waveform exceeds quantization/dither noise floor.
         */
        fun isWaveformSignalAudible(centeredRms: Float, centeredPeak: Float): Boolean {
            if (!centeredRms.isFinite() || !centeredPeak.isFinite()) return false
            return centeredRms >= WAVEFORM_MIN_AUDIBLE_RMS && centeredPeak >= WAVEFORM_MIN_AUDIBLE_PEAK
        }

        /**
         * Returns true when FFT capture contains genuine audible spectral energy rather than idle noise.
         */
        fun isFftSignalAudible(maxBinEnergy: Float, activeBinCount: Int): Boolean {
            if (!maxBinEnergy.isFinite()) return false
            return maxBinEnergy >= FFT_MIN_SINGLE_BIN_ENERGY ||
                (maxBinEnergy >= FFT_MIN_MULTI_BIN_ENERGY && activeBinCount >= 2)
        }

        /**
         * Evaluates whether real audio playback has entered idle/silent sleep.
         */
        fun isSilenceGateTripped(
            isPlaybackActive: Boolean,
            nowMs: Long,
            lastRealSignalMs: Long,
            timeoutMs: Long = SILENCE_SLEEP_TIMEOUT_MS
        ): Boolean {
            if (!isPlaybackActive) return true
            if (lastRealSignalMs <= 0L) return true
            return (nowMs - lastRealSignalMs) >= timeoutMs
        }
    }

    private val appContext = context.applicationContext
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val engineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }
    )

    private val _frameFlow = MutableStateFlow(VisualizerFrame())
    val frameFlow: StateFlow<VisualizerFrame> = _frameFlow.asStateFlow()

    private val _uiVisibleFlow = MutableStateFlow(false)
    val uiVisibleFlow: StateFlow<Boolean> = _uiVisibleFlow.asStateFlow()

    private val _screenInteractiveFlow = MutableStateFlow(powerManager?.isInteractive ?: true)
    val screenInteractiveFlow: StateFlow<Boolean> = _screenInteractiveFlow.asStateFlow()

    private val _isSleepingFlow = MutableStateFlow(true)
    val isSleepingFlow: StateFlow<Boolean> = _isSleepingFlow.asStateFlow()

    @Volatile
    private var latestConfig: PersistedDspConfig = PersistedDspConfig()

    @Volatile
    private var uiVisible: Boolean = false

    @Volatile
    private var screenInteractive: Boolean = powerManager?.isInteractive ?: true

    @Volatile
    private var sessionSuspended: Boolean = true

    private var visualizer: Visualizer? = null
    private val measurementPeakRms = Visualizer.MeasurementPeakRms()
    @Volatile
    private var measurementModeEnabled: Boolean = false
    @Volatile
    private var cachedHwSilent: Boolean = false
    @Volatile
    private var lastHwSilentCheckMs: Long = 0L
    private var attachedSessionId: Int = -999
    private var attachedNeedWaveform: Boolean = false
    private var attachedRateMhz: Int = 0
    private var samplingRateHz: Int = 48000

    private val rawFftBins = FloatArray(BIN_COUNT)
    private val rawWave = FloatArray(WAVE_COUNT)
    private val targetBinsScratch = FloatArray(BIN_COUNT)
    private val targetWaveScratch = FloatArray(WAVE_COUNT)
    // Ping-pong pre-allocated buffers for background 4Hz capture to minimize GC churn
    private val bgSpectrumA = FloatArray(BIN_COUNT)
    private val bgPeakA = FloatArray(BIN_COUNT)
    private val bgWaveA = FloatArray(WAVE_COUNT)
    private val bgSpectrumB = FloatArray(BIN_COUNT)
    private val bgPeakB = FloatArray(BIN_COUNT)
    private val bgWaveB = FloatArray(WAVE_COUNT)
    private var bgPingPong = false
    @Volatile
    private var lastRealSignalTimeMs: Long = 0L
    @Volatile
    private var consecutiveActiveCallbacks: Int = 0
    @Volatile
    private var lastAttachTimeMs: Long = 0L
    @Volatile
    private var playbackProbeStartMs: Long = 0L
    @Volatile
    private var silenceSleepLatched: Boolean = false
    @Volatile
    private var sawRealPcmInSession: Boolean = false
    @Volatile
    private var forceGlobalSessionFallback: Boolean = false
    @Volatile
    private var triedAlternateSession: Boolean = false
    @Volatile
    private var reconnectAttemptCount: Int = 0
    @Volatile
    private var lastReconnectAttemptMs: Long = 0L
    private var lastMusicActiveCheckMs: Long = 0L
    @Volatile
    private var cachedMusicActive: Boolean = false

    private val smoothBins = FloatArray(BIN_COUNT)
    private val peakHoldBins = FloatArray(BIN_COUNT)
    private val smoothWave = FloatArray(WAVE_COUNT)
    private var smoothSubBass = 0f
    private var smoothVocalMid = 0f
    private var smoothHighShimmer = 0f
    private var smoothRms = 0f
    private var phaseAccumulator = 0f

    private var loopJob: Job? = null
    private var uiIdleWatchdogJob: Job? = null
    private var lastPlayingState: Boolean = false
    private val binEdgeFrequencies: FloatArray = computeLogBinEdges(BIN_COUNT, 24f, 17500f)

    init {
        dspEngine.onPlaybackEventWakeCallback = {
            notifyPlaybackWakeSignal()
        }
        engineScope.launch {
            dspEngine.isAudioPlayingFlow.collect { playing ->
                val wokeFromPause = playing && !lastPlayingState
                lastPlayingState = playing
                if (wokeFromPause) {
                    silenceSleepLatched = false
                    val now = SystemClock.elapsedRealtime()
                    lastAttachTimeMs = now
                    playbackProbeStartMs = now
                    forceGlobalSessionFallback = false
                    triedAlternateSession = false
                    reconnectAttemptCount = 0
                    lastReconnectAttemptMs = 0L
                }
                reconcileState()
            }
        }
    }

    fun isUiVisible(): Boolean = uiVisible

    fun notifyPlaybackWakeSignal() {
        if (sessionSuspended) return
        silenceSleepLatched = false
        forceGlobalSessionFallback = false
        triedAlternateSession = false
        reconnectAttemptCount = 0
        lastReconnectAttemptMs = 0L
        val now = SystemClock.elapsedRealtime()
        lastAttachTimeMs = now
        playbackProbeStartMs = now
        reconcileState()
    }

    fun setUiVisible(visible: Boolean) {
        uiVisible = visible
        _uiVisibleFlow.value = visible
        if (visible) {
            silenceSleepLatched = false
        }
        reconcileState()
    }

    fun setScreenInteractive(interactive: Boolean) {
        if (screenInteractive == interactive) return
        screenInteractive = interactive
        _screenInteractiveFlow.value = interactive
        if (interactive) {
            silenceSleepLatched = false
        }
        reconcileState()
    }

    fun setSessionSuspended(suspended: Boolean) {
        sessionSuspended = suspended
        if (suspended) {
            silenceSleepLatched = false
            stopLoopAndRelease()
        } else {
            silenceSleepLatched = false
            reconcileState()
        }
    }

    fun forceStopAll() {
        setSessionSuspended(true)
    }

    fun onConfigChanged(config: PersistedDspConfig) {
        val prev = latestConfig
        latestConfig = config
        if (config.dspEnabled && (
                config.isAutoOrAiActive != prev.isAutoOrAiActive ||
                    config.visualizerEnabled != prev.visualizerEnabled ||
                    config.visualizerSyntheticFallback != prev.visualizerSyntheticFallback ||
                    config.edgeLightingEnabled != prev.edgeLightingEnabled
                )
        ) {
            silenceSleepLatched = false
        }
        reconcileState()
    }

    fun refreshCaptureSession() {
        silenceSleepLatched = false
        forceGlobalSessionFallback = false
        triedAlternateSession = false
        reconnectAttemptCount = 0
        lastReconnectAttemptMs = 0L
        reconcileState()
    }

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isMusicActiveThrottled(nowMs: Long): Boolean {
        if ((nowMs - lastMusicActiveCheckMs) >= MUSIC_ACTIVE_POLL_INTERVAL_MS) {
            lastMusicActiveCheckMs = nowMs
            cachedMusicActive = dspEngine.isPlaybackLikelyActive()
        }
        return cachedMusicActive
    }

    private fun needsVisualFps(cfg: PersistedDspConfig): Boolean {
        if (!screenInteractive) return false
        val inAppVisual = uiVisible && (cfg.visualizerEnabled || cfg.edgeLightingEnabled)
        val overlayVisual = !uiVisible && cfg.edgeLightingEnabled && cfg.edgeOverlayOverOtherApps
        return inAppVisual || overlayVisual
    }

    private fun shouldRunVisualizer(cfg: PersistedDspConfig): Boolean {
        if (sessionSuspended || !cfg.dspEnabled) return false
        val nowMs = SystemClock.elapsedRealtime()
        val hasFreshPcm = (nowMs - lastRealSignalTimeMs) < PCM_FRESH_WINDOW_MS
        val rawMusicActive = dspEngine.isPlaybackLikelyActive()
        cachedMusicActive = rawMusicActive
        lastMusicActiveCheckMs = nowMs

        // Suspend and release hardware visualizer immediately whenever no active media playback exists.
        // Never allow stale PCM noise to self-sustain an idle session.
        if (!rawMusicActive) {
            silenceSleepLatched = false
            sawRealPcmInSession = false
            lastRealSignalTimeMs = 0L
            consecutiveActiveCallbacks = 0
            return false
        }

        // Strict True Sleep (foreground AND background): stay suspended after >1200ms of silence
        if (silenceSleepLatched && !hasFreshPcm) {
            return false
        }

        val inAppNeed = screenInteractive && uiVisible && (cfg.visualizerEnabled || cfg.edgeLightingEnabled || cfg.isAutoOrAiActive)
        val backgroundOverlayNeed = screenInteractive && !uiVisible && cfg.edgeLightingEnabled && cfg.edgeOverlayOverOtherApps
        val autoAdaptiveNeed = cfg.dspEnabled && cfg.isAutoOrAiActive && hasRecordAudioPermission()
        return inAppNeed || backgroundOverlayNeed || autoAdaptiveNeed
    }

    @Synchronized
    private fun reconcileState() {
        val cfg = latestConfig
        if (!shouldRunVisualizer(cfg)) {
            stopLoopAndRelease()
            if (!sessionSuspended && cfg.dspEnabled && needsVisualFps(cfg)) {
                ensureUiIdleWatchdog()
            } else {
                cancelUiIdleWatchdog()
            }
            return
        }
        cancelUiIdleWatchdog()

        if (hasRecordAudioPermission()) {
            val preferredSession = dspEngine.preferredVisualizerSessionId()
            val targetSession = if (forceGlobalSessionFallback) 0 else preferredSession
            // Capture waveform in background whenever Smart Auto or AI Adaptive runs so real ZCR & RMS work
            val needWaveform = (screenInteractive && uiVisible && cfg.visualizerEnabled) || cfg.isAutoOrAiActive
            val targetRateMhz = if (needsVisualFps(cfg)) {
                12_000.coerceAtMost(Visualizer.getMaxCaptureRate())
            } else {
                4_000.coerceAtMost(Visualizer.getMaxCaptureRate())
            }
            if (visualizer == null ||
                attachedSessionId != targetSession ||
                attachedNeedWaveform != needWaveform ||
                attachedRateMhz != targetRateMhz
            ) {
                attachHardwareVisualizer(targetSession, needWaveform, targetRateMhz)
            }
        } else {
            releaseHardwareVisualizer()
        }

        _isSleepingFlow.value = false
        if (loopJob?.isActive != true) {
            startRenderLoop()
        }
    }

    private fun ensureUiIdleWatchdog() {
        if (uiIdleWatchdogJob?.isActive == true) return
        uiIdleWatchdogJob = engineScope.launch {
            while (isActive) {
                delay(UI_IDLE_WATCHDOG_MS)
                val cfg = latestConfig
                if (sessionSuspended || !cfg.dspEnabled || !needsVisualFps(cfg) || loopJob?.isActive == true) {
                    break
                }
                if (dspEngine.isPlaybackLikelyActive()) {
                    reconcileState()
                    if (loopJob?.isActive == true) {
                        break
                    }
                }
            }
        }
    }

    private fun cancelUiIdleWatchdog() {
        uiIdleWatchdogJob?.cancel()
        uiIdleWatchdogJob = null
    }

    private fun isCurrentCaptureHardwareSilent(): Boolean {
        if (!measurementModeEnabled) return false
        val vis = visualizer ?: return false
        val nowMs = SystemClock.elapsedRealtime()
        if (lastHwSilentCheckMs > 0L && (nowMs - lastHwSilentCheckMs) < HW_SILENT_CHECK_INTERVAL_MS) {
            return cachedHwSilent
        }
        val silent = runCatching {
            synchronized(measurementPeakRms) {
                val status = vis.getMeasurementPeakRms(measurementPeakRms)
                if (status == Visualizer.SUCCESS) {
                    isHardwareMeasurementSilent(measurementPeakRms.mPeak, measurementPeakRms.mRms)
                } else {
                    false
                }
            }
        }.getOrDefault(false)
        cachedHwSilent = silent
        lastHwSilentCheckMs = nowMs
        return silent
    }

    private fun clearRawCaptureBuffers() {
        synchronized(rawFftBins) { rawFftBins.fill(0f) }
        synchronized(rawWave) { rawWave.fill(0f) }
    }

    @Synchronized
    private fun attachHardwareVisualizer(sessionId: Int, needWaveform: Boolean, rateMhz: Int) {
        releaseHardwareVisualizer()
        var measEnabled = false
        val created = runCatching {
            val range = Visualizer.getCaptureSizeRange()
            // 512-point FFT halves CPU & Binder transfer vs 1024 while keeping crisp 32-bin visuals
            val capSize = 512.coerceIn(range[0], range[1])
            val vis = Visualizer(sessionId)
            vis.enabled = false
            vis.captureSize = capSize
            runCatching {
                vis.scalingMode = Visualizer.SCALING_MODE_NORMALIZED
            }
            measEnabled = runCatching {
                vis.measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
                vis.measurementMode == Visualizer.MEASUREMENT_MODE_PEAK_RMS
            }.getOrDefault(false)
            samplingRateHz = (vis.samplingRate / 1000).coerceIn(8000, 96000)
            val maxRate = Visualizer.getMaxCaptureRate().coerceAtLeast(1_000)
            val clampedRate = rateMhz.coerceIn(min(2_000, maxRate), maxRate)
            vis.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        v: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int
                    ) {
                        if (waveform != null && waveform.isNotEmpty()) {
                            ingestWaveform(waveform)
                        }
                    }

                    override fun onFftDataCapture(
                        v: Visualizer?,
                        fft: ByteArray?,
                        samplingRate: Int
                    ) {
                        if (fft != null && fft.size >= 8) {
                            if (samplingRate > 0) {
                                samplingRateHz = (samplingRate / 1000).coerceIn(8000, 96000)
                            }
                            ingestFft(fft)
                        }
                    }
                },
                clampedRate,
                needWaveform,
                true
            )
            vis.enabled = true
            vis
        }.onFailure { err ->
            Log.w(TAG, "Hardware Visualizer attach failed on session $sessionId: ${err.message}")
            if (sessionId != 0) {
                // Fallback attempt on Global Session 0
                runCatching { attachHardwareVisualizer(0, needWaveform, rateMhz) }
                return
            }
        }.getOrNull()

        if (created != null) {
            visualizer = created
            measurementModeEnabled = measEnabled
            attachedSessionId = sessionId
            attachedNeedWaveform = needWaveform
            attachedRateMhz = rateMhz
            consecutiveActiveCallbacks = 0
            val now = SystemClock.elapsedRealtime()
            lastAttachTimeMs = now
            if (!forceGlobalSessionFallback || playbackProbeStartMs == 0L) {
                playbackProbeStartMs = now
            }
        }
    }

    @Synchronized
    private fun releaseHardwareVisualizer() {
        val old = visualizer
        visualizer = null
        measurementModeEnabled = false
        cachedHwSilent = false
        lastHwSilentCheckMs = 0L
        attachedSessionId = -999
        attachedNeedWaveform = false
        attachedRateMhz = 0
        sawRealPcmInSession = false
        consecutiveActiveCallbacks = 0
        lastRealSignalTimeMs = 0L
        clearRawCaptureBuffers()
        if (old != null) {
            runCatching {
                old.enabled = false
                old.setDataCaptureListener(null, 0, false, false)
                old.release()
            }
        }
    }

    @Synchronized
    private fun stopLoopAndRelease() {
        loopJob?.cancel()
        loopJob = null
        if (sessionSuspended || !latestConfig.dspEnabled || !needsVisualFps(latestConfig)) {
            cancelUiIdleWatchdog()
        }
        forceGlobalSessionFallback = false
        triedAlternateSession = false
        reconnectAttemptCount = 0
        lastReconnectAttemptMs = 0L
        releaseHardwareVisualizer()
        clearBuffersToZero()
        _isSleepingFlow.value = true
        _frameFlow.value = VisualizerFrame()
    }

    private fun ingestWaveform(bytes: ByteArray) {
        val playbackActive = cachedMusicActive || dspEngine.isPlaybackLikelyActive()
        if (!playbackActive || isCurrentCaptureHardwareSilent()) {
            synchronized(rawWave) { rawWave.fill(0f) }
            consecutiveActiveCallbacks = 0
            return
        }

        val step = max(1, bytes.size / WAVE_COUNT)
        var mean = 0f
        for (i in 0 until WAVE_COUNT) {
            val srcIdx = min(bytes.lastIndex, i * step)
            val unsigned = bytes[srcIdx].toInt() and 0xFF
            mean += (unsigned - 128) / 128f
        }
        mean /= WAVE_COUNT.toFloat()

        var peakDelta = 0f
        var sumSq = 0f
        for (i in 0 until WAVE_COUNT) {
            val srcIdx = min(bytes.lastIndex, i * step)
            val unsigned = bytes[srcIdx].toInt() and 0xFF
            val centered = (((unsigned - 128) / 128f) - mean).coerceIn(-1f, 1f)
            peakDelta = max(peakDelta, abs(centered))
            sumSq += centered * centered
        }
        val centeredRms = sqrt(sumSq / WAVE_COUNT.toFloat())
        if (!isWaveformSignalAudible(centeredRms, peakDelta)) {
            synchronized(rawWave) { rawWave.fill(0f) }
            consecutiveActiveCallbacks = 0
            return
        }

        synchronized(rawWave) {
            for (i in 0 until WAVE_COUNT) {
                val srcIdx = min(bytes.lastIndex, i * step)
                val unsigned = bytes[srcIdx].toInt() and 0xFF
                rawWave[i] = (((unsigned - 128) / 128f) - mean).coerceIn(-1f, 1f)
            }
        }
        val now = SystemClock.elapsedRealtime()
        val alreadyActive = (now - lastRealSignalTimeMs) < PCM_FRESH_WINDOW_MS
        consecutiveActiveCallbacks = (consecutiveActiveCallbacks + 1).coerceAtMost(8)
        if (alreadyActive || consecutiveActiveCallbacks >= CONSECUTIVE_ACTIVE_CONFIRM_FRAMES) {
            lastRealSignalTimeMs = now
            silenceSleepLatched = false
            sawRealPcmInSession = true
            reconnectAttemptCount = 0
            lastReconnectAttemptMs = 0L
        }
    }

    private fun ingestFft(fft: ByteArray) {
        val halfCount = fft.size / 2
        if (halfCount <= 2) return
        val playbackActive = cachedMusicActive || dspEngine.isPlaybackLikelyActive()
        if (!playbackActive || isCurrentCaptureHardwareSilent()) {
            synchronized(rawFftBins) { rawFftBins.fill(0f) }
            consecutiveActiveCallbacks = 0
            return
        }

        val binHzWidth = samplingRateHz.toFloat() / fft.size.toFloat()
        var maxEnergy = 0f
        var activeBinCount = 0

        synchronized(rawFftBins) {
            for (b in 0 until BIN_COUNT) {
                val lowHz = binEdgeFrequencies[b]
                val highHz = binEdgeFrequencies[b + 1]
                val startK = max(1, (lowHz / binHzWidth).toInt())
                val endK = max(startK, min(halfCount - 1, (highHz / binHzWidth).toInt()))

                var sumMag = 0f
                var count = 0
                for (k in startK..endK) {
                    val re = fft[2 * k].toFloat()
                    val im = fft[2 * k + 1].toFloat()
                    sumMag += hypot(re, im)
                    count++
                }
                val avgMag = if (count > 0) sumMag / count else 0f
                // Perceptual dB compression + slight high-frequency pink-noise tilt compensation.
                // Floor threshold > 1.35 rejects 1-LSB idle quantization & SCALING_MODE_NORMALIZED noise.
                val tilt = 1.0f + (b.toFloat() / BIN_COUNT.toFloat()) * 0.85f
                val dbScaled = if (avgMag > FFT_BIN_NOISE_FLOOR_MAG) {
                    ((20f * log10(avgMag * tilt + 1f)) / 42f).coerceIn(0f, 1f)
                } else {
                    0f
                }
                rawFftBins[b] = dbScaled
                maxEnergy = max(maxEnergy, dbScaled)
                if (dbScaled >= FFT_ACTIVE_BIN_THRESHOLD) {
                    activeBinCount++
                }
            }
            if (!isFftSignalAudible(maxEnergy, activeBinCount)) {
                rawFftBins.fill(0f)
                consecutiveActiveCallbacks = 0
                return
            }
        }
        val now = SystemClock.elapsedRealtime()
        val alreadyActive = (now - lastRealSignalTimeMs) < PCM_FRESH_WINDOW_MS
        consecutiveActiveCallbacks = (consecutiveActiveCallbacks + 1).coerceAtMost(8)
        if (alreadyActive || consecutiveActiveCallbacks >= CONSECUTIVE_ACTIVE_CONFIRM_FRAMES) {
            lastRealSignalTimeMs = now
            silenceSleepLatched = false
            sawRealPcmInSession = true
            reconnectAttemptCount = 0
            lastReconnectAttemptMs = 0L
        }
    }

    private fun startRenderLoop() {
        val currentJob = engineScope.launch {
            var lastPlaybackSeenMs = SystemClock.elapsedRealtime()
            var decayStartMs = 0L
            while (isActive) {
                val cfg = latestConfig
                val nowMs = SystemClock.elapsedRealtime()
                val musicPlaying = isMusicActiveThrottled(nowMs)
                val hardwareSilent = isCurrentCaptureHardwareSilent()
                if (!musicPlaying || hardwareSilent) {
                    clearRawCaptureBuffers()
                }
                val hasFreshPcm = musicPlaying && !hardwareSilent &&
                    (nowMs - lastRealSignalTimeMs) < PCM_FRESH_WINDOW_MS
                val visualActive = needsVisualFps(cfg)

                if (musicPlaying || hasFreshPcm) {
                    lastPlaybackSeenMs = nowMs
                }

                if (sessionSuspended) {
                    clearBuffersToZero()
                    sawRealPcmInSession = false
                    _isSleepingFlow.value = true
                    _frameFlow.value = VisualizerFrame()
                    break
                }

                val playbackStopped = !musicPlaying
                val silentAnchorMs = max(lastRealSignalTimeMs, lastAttachTimeMs)
                val silenceGateTripped = hasRecordAudioPermission() &&
                    visualizer != null &&
                    !hasFreshPcm &&
                    silentAnchorMs > 0L &&
                    (nowMs - silentAnchorMs) >= SILENCE_SLEEP_TIMEOUT_MS
                val noPermissionNoPcm = !hasRecordAudioPermission() && !hasFreshPcm &&
                    lastAttachTimeMs > 0L &&
                    (nowMs - lastAttachTimeMs) >= SILENCE_SLEEP_TIMEOUT_MS

                if (playbackStopped || silenceGateTripped || noPermissionNoPcm) {
                    if (decayStartMs == 0L) {
                        decayStartMs = nowMs
                    }
                    val decayElapsed = nowMs - decayStartMs
                    val stillVisibleEnergy = decayBuffersTowardZero(
                        elapsedMs = decayElapsed,
                        totalMs = DECAY_TO_ZERO_DURATION_MS
                    )
                    if (stillVisibleEnergy && decayElapsed < DECAY_TO_ZERO_DURATION_MS && visualActive) {
                        emitCurrentFrame(
                            cfg = cfg,
                            visualActive = true,
                            isActiveAudio = false,
                            usingFallback = false
                        )
                        delay(16L)
                        continue
                    }
                    clearBuffersToZero()
                    sawRealPcmInSession = false
                    if (silenceGateTripped || noPermissionNoPcm) {
                        silenceSleepLatched = true
                    }
                    _isSleepingFlow.value = true
                    _frameFlow.value = VisualizerFrame()
                    break
                } else {
                    decayStartMs = 0L
                }

                val hasHardwareCapture = hasRecordAudioPermission() && visualizer != null
                if (hasHardwareCapture &&
                    musicPlaying &&
                    !hasFreshPcm &&
                    !triedAlternateSession &&
                    playbackProbeStartMs > 0L &&
                    (nowMs - playbackProbeStartMs) >= SESSION_FALLBACK_PROBE_MS
                ) {
                    triedAlternateSession = true
                    if (attachedSessionId != 0) {
                        forceGlobalSessionFallback = true
                        attachHardwareVisualizer(0, attachedNeedWaveform, attachedRateMhz)
                    }
                } else if (hasHardwareCapture &&
                    musicPlaying &&
                    visualActive &&
                    !hasFreshPcm
                ) {
                    val flatAnchorMs = max(lastRealSignalTimeMs, max(lastAttachTimeMs, playbackProbeStartMs))
                    val flatElapsedMs = if (flatAnchorMs > 0L) nowMs - flatAnchorMs else 0L
                    val backoffMs = min(
                        RECONNECT_BACKOFF_MAX_MS,
                        RECONNECT_BACKOFF_INITIAL_MS shl min(reconnectAttemptCount, 3)
                    )
                    val sinceLastReconnectMs = if (lastReconnectAttemptMs > 0L) nowMs - lastReconnectAttemptMs else Long.MAX_VALUE
                    if (flatElapsedMs >= RECONNECT_FLAT_TIMEOUT_MS && sinceLastReconnectMs >= backoffMs) {
                        reconnectAttemptCount += 1
                        lastReconnectAttemptMs = nowMs
                        val preferredSession = dspEngine.preferredVisualizerSessionId()
                        val nextSession = if (preferredSession != 0 && attachedSessionId == preferredSession) {
                            forceGlobalSessionFallback = true
                            0
                        } else {
                            forceGlobalSessionFallback = false
                            preferredSession
                        }
                        val needWaveform = (screenInteractive && uiVisible && cfg.visualizerEnabled) || cfg.isAutoOrAiActive
                        val targetRateMhz = if (needsVisualFps(cfg)) {
                            12_000.coerceAtMost(Visualizer.getMaxCaptureRate())
                        } else {
                            4_000.coerceAtMost(Visualizer.getMaxCaptureRate())
                        }
                        attachHardwareVisualizer(nextSession, needWaveform, targetRateMhz)
                    }
                }
                // Synthetic sine-wave fallback is strictly disabled so idle, paused, silent, or DRM-muted
                // sessions never fabricate fake movement. Only real PCM/FFT energy activates visuals.
                val allowFallback = false

                val sensitivity = cfg.visualizerSensitivity.coerceIn(0.4f, 2.5f)
                val smoothFactor = cfg.visualizerSmoothing.coerceIn(0.15f, 0.85f)
                val attackAlpha = (0.34f + smoothFactor * 0.50f).coerceIn(0.24f, 0.90f)
                val releaseAlpha = (0.12f + smoothFactor * 0.30f).coerceIn(0.10f, 0.46f)

                val targetBins = targetBinsScratch
                val targetWave = targetWaveScratch
                targetBins.fill(0f)
                targetWave.fill(0f)
                var usingFallback = false

                if (hasFreshPcm) {
                    synchronized(rawFftBins) {
                        for (i in 0 until BIN_COUNT) {
                            targetBins[i] = (rawFftBins[i] * sensitivity).coerceIn(0f, 1f)
                        }
                    }
                    if (attachedNeedWaveform) {
                        synchronized(rawWave) {
                            for (i in 0 until WAVE_COUNT) {
                                targetWave[i] = (rawWave[i] * sensitivity).coerceIn(-1f, 1f)
                            }
                        }
                    }
                }

                var maxSmooth = 0f
                for (i in 0 until BIN_COUNT) {
                    val target = targetBins[i]
                    val current = smoothBins[i]
                    val alpha = if (target > current) attackAlpha else releaseAlpha
                    val next = current + (target - current) * alpha
                    smoothBins[i] = if (next < 0.004f) 0f else next.coerceIn(0f, 1f)

                    if (smoothBins[i] >= peakHoldBins[i]) {
                        peakHoldBins[i] = smoothBins[i]
                    } else {
                        peakHoldBins[i] = (peakHoldBins[i] - 0.022f).coerceAtLeast(smoothBins[i])
                    }
                    maxSmooth = max(maxSmooth, smoothBins[i])
                }

                if (attachedNeedWaveform || usingFallback) {
                    for (i in 0 until WAVE_COUNT) {
                        val target = targetWave[i]
                        smoothWave[i] = smoothWave[i] + (target - smoothWave[i]) * 0.52f
                        if (abs(smoothWave[i]) < 0.003f) smoothWave[i] = 0f
                    }
                }

                // Frequency-specific energy bands:
                var bassSum = 0f
                for (i in 0..7) bassSum += smoothBins[i]
                val targetBass = (bassSum / 8f * 1.22f).coerceIn(0f, 1f)

                var vocalSum = 0f
                for (i in 15..23) vocalSum += smoothBins[i]
                val targetVocal = (vocalSum / 9f * 1.18f).coerceIn(0f, 1f)

                var highSum = 0f
                for (i in 24..30) highSum += smoothBins[i]
                val targetHigh = (highSum / 7f * 1.20f).coerceIn(0f, 1f)

                smoothSubBass += (targetBass - smoothSubBass) * (if (targetBass > smoothSubBass) 0.58f else 0.24f)
                smoothVocalMid += (targetVocal - smoothVocalMid) * (if (targetVocal > smoothVocalMid) 0.54f else 0.26f)
                smoothHighShimmer += (targetHigh - smoothHighShimmer) * (if (targetHigh > smoothHighShimmer) 0.54f else 0.28f)

                val rmsRaw = sqrt((smoothSubBass * smoothSubBass * 0.45f + smoothVocalMid * smoothVocalMid * 0.35f + smoothHighShimmer * smoothHighShimmer * 0.20f))
                smoothRms = rmsRaw.coerceIn(0f, 1f)

                val isActiveAudio = hasFreshPcm && maxSmooth > 0.012f
                val speed = cfg.edgeSpeed.coerceIn(0.3f, 2.5f)
                if (isActiveAudio && visualActive) {
                    phaseAccumulator = (phaseAccumulator + (0.055f + smoothSubBass * 0.080f) * speed) % (2f * PI.toFloat())
                }

                emitCurrentFrame(
                    cfg = cfg,
                    visualActive = visualActive,
                    isActiveAudio = isActiveAudio,
                    usingFallback = usingFallback
                )

                if (!isActiveAudio) {
                    // Low-overhead wait while probing initial PCM signal before silence gate trips.
                    delay(if (visualActive) 100L else 250L)
                    continue
                }
                // Smooth 60fps (16ms) when visuals/edge light are visible on screen; 4Hz (250ms) when only Auto/AI Adaptive runs
                delay(if (visualActive) 16L else 250L)
            }
            if (!sessionSuspended && loopJob === kotlin.coroutines.coroutineContext[Job]) {
                releaseHardwareVisualizer()
                val exitCfg = latestConfig
                if (exitCfg.dspEnabled && needsVisualFps(exitCfg)) {
                    ensureUiIdleWatchdog()
                }
            }
        }
        loopJob = currentJob
    }

    private fun emitCurrentFrame(
        cfg: PersistedDspConfig,
        visualActive: Boolean,
        isActiveAudio: Boolean,
        usingFallback: Boolean
    ) {
        val outSpec: FloatArray
        val outPeak: FloatArray
        val outWave: FloatArray
        if (visualActive) {
            outSpec = smoothBins.copyOf()
            outPeak = peakHoldBins.copyOf()
            outWave = if (attachedNeedWaveform || usingFallback) smoothWave.copyOf() else bgWaveA
        } else {
            bgPingPong = !bgPingPong
            outSpec = if (bgPingPong) bgSpectrumA else bgSpectrumB
            outPeak = if (bgPingPong) bgPeakA else bgPeakB
            outWave = if (bgPingPong) bgWaveA else bgWaveB
            smoothBins.copyInto(outSpec)
            peakHoldBins.copyInto(outPeak)
            if (attachedNeedWaveform || usingFallback) {
                smoothWave.copyInto(outWave)
            } else {
                outWave.fill(0f)
            }
        }

        _frameFlow.value = VisualizerFrame(
            spectrum = outSpec,
            peakHold = outPeak,
            waveform = outWave,
            subBassLevel = if (smoothSubBass < 0.005f) 0f else smoothSubBass,
            vocalMidLevel = if (smoothVocalMid < 0.005f) 0f else smoothVocalMid,
            highShimmerLevel = if (smoothHighShimmer < 0.005f) 0f else smoothHighShimmer,
            overallRms = if (smoothRms < 0.005f) 0f else smoothRms,
            isAudioActive = isActiveAudio,
            isUsingFallbackSynthesis = usingFallback,
            phaseRad = phaseAccumulator,
            frameTimestampNs = System.nanoTime()
        )
    }

    private fun decayBuffersTowardZero(elapsedMs: Long, totalMs: Long): Boolean {
        val remaining = (1f - (elapsedMs.toFloat() / totalMs.coerceAtLeast(1L).toFloat())).coerceIn(0f, 1f)
        val factor = if (remaining <= 0f) 0f else (remaining * remaining).coerceIn(0f, 0.85f)
        var maxEnergy = 0f
        for (i in 0 until BIN_COUNT) {
            smoothBins[i] *= factor
            if (smoothBins[i] < 0.004f) smoothBins[i] = 0f
            peakHoldBins[i] *= factor
            if (peakHoldBins[i] < 0.004f) peakHoldBins[i] = 0f
            maxEnergy = max(maxEnergy, max(smoothBins[i], peakHoldBins[i]))
        }
        for (i in 0 until WAVE_COUNT) {
            smoothWave[i] *= factor
            if (abs(smoothWave[i]) < 0.003f) smoothWave[i] = 0f
            maxEnergy = max(maxEnergy, abs(smoothWave[i]))
        }
        smoothSubBass *= factor
        smoothVocalMid *= factor
        smoothHighShimmer *= factor
        smoothRms *= factor
        if (smoothSubBass < 0.004f) smoothSubBass = 0f
        if (smoothVocalMid < 0.004f) smoothVocalMid = 0f
        if (smoothHighShimmer < 0.004f) smoothHighShimmer = 0f
        if (smoothRms < 0.004f) smoothRms = 0f
        return maxEnergy > 0.004f
    }

    private fun clearBuffersToZero() {
        smoothBins.fill(0f)
        peakHoldBins.fill(0f)
        smoothWave.fill(0f)
        smoothSubBass = 0f
        smoothVocalMid = 0f
        smoothHighShimmer = 0f
        smoothRms = 0f
    }

    private fun computeLogBinEdges(binCount: Int, minHz: Float, maxHz: Float): FloatArray {
        val lnMin = ln(minHz.toDouble())
        val lnMax = ln(maxHz.toDouble())
        return FloatArray(binCount + 1) { idx ->
            val t = idx.toDouble() / binCount.toDouble()
            kotlin.math.exp(lnMin + t * (lnMax - lnMin)).toFloat()
        }
    }
}
