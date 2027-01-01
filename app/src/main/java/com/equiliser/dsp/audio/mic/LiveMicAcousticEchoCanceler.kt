package com.equiliser.dsp.audio.mic

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Zero-heap-allocation Concert-Grade Acoustic Echo Canceler (AEC) + Residual Echo Suppressor (RES)
 * + Permanent Repeat-Loop Breaker engineered specifically for live microphones driving phone speakers,
 * home speakers, earphones, Bluetooth A2DP speakers, and high-SPL concert PA stacks (5 ms .. 950 ms delay).
 *
 * All buffers are pre-allocated in the constructor; zero objects are allocated during real-time
 * sample or hop processing.
 *
 * Multi-Stage Zero-Echo Architecture:
 *  1. 1,250 ms post-limiter composite mono speaker reference ring buffer (Voice + Divine Bed).
 *  2. Hardware-delay-aware Two-Stage Coarse (5.33 ms hop) + Fine (0.67 ms sub-hop) Pearson
 *     (mean-subtracted) + energy cross-correlation acoustic delay tracker that locks reliably onto
 *     close phone speakers (~8-60 ms), wired PA (~10-55 ms), hall (~55-240 ms), and Bluetooth A2DP
 *     (~120-520 ms) round-trip latencies.
 *  3. Dynamic Acoustic Coupling Gain & Loop-Gain Estimator (`couplingGainEst`, `estimatedLoopGain`).
 *  4. Dual-Rate Leaky NLMS Adaptive Filter:
 *       - Fast 128-tap full-rate (48 kHz) direct-path canceler (2.67 ms precision peak)
 *       - Wide 384-tap 4:1 decimated (12 kHz) room-reflection canceler (32.0 ms dense reverb tail)
 *     Combined coverage cancels direct speaker bleed and reverberant room tails cleanly.
 *  5. Correlation-Aware Double-Talk Detector (DTD) with anti-self-muting protection: near-end voice
 *     is never muted by AEC self-cancellation spirals.
 *  6. Adjustable Residual Echo Suppressor (RES) scaled by [suppressionStrength] (0.0..1.0) so the
 *     user's Echo Control slider directly governs suppression depth.
 */
class LiveMicAcousticEchoCanceler(
    sampleRateHz: Int = 48_000
) {
    companion object {
        private const val MAX_REF_SECONDS = 1.25f
        private const val HOP_SIZE = 256
        private const val SUB_HOP_SIZE = 32          // 0.67 ms fine delay resolution at 48 kHz
        private const val ENV_HISTORY_HOPS = 248     // ~1,322 ms at 48 kHz
        private const val CORR_WINDOW_HOPS = 32      // ~171 ms correlation window (stable over syllable cycles)
        private const val MIN_DELAY_HOPS = 2         // ~10.7 ms minimum physical acoustic round-trip delay
        private const val MAX_DELAY_HOPS = 210       // ~1,120 ms (covers real-world Bluetooth A2DP delays)
        private const val FINE_SEARCH_HALF_SPAN = 14 // ±14 sub-hops = ±9.3 ms fine refinement

        // Full-rate direct-path NLMS (128 taps = 2.67 ms @ 48 kHz)
        private const val FAST_NLMS_TAPS = 128
        private const val FAST_NLMS_CENTER = 40

        // 4:1 decimated room-tail NLMS (384 taps = 32.0 ms @ 12 kHz)
        private const val DECIM_FACTOR = 4
        private const val TAIL_NLMS_TAPS = 384
        private const val TAIL_NLMS_CENTER = 48

        private const val NLMS_EPS = 1.5e-4f
        private const val NLMS_LEAK = 0.9994f
        private const val DENORMAL_GUARD = 1e-24f

        private fun sanitize(x: Float): Float {
            if (!x.isFinite()) return 0f
            return if (abs(x) < DENORMAL_GUARD) 0f else x
        }
    }

    val sampleRate: Int = sampleRateHz.coerceIn(16_000, 96_000)
    private val srFloat: Float = sampleRate.toFloat()

    // Full-rate circular speaker reference buffer (1,250 ms)
    private val refBufSize: Int = max(8192, (MAX_REF_SECONDS * srFloat).toInt())
    private val refBuf = FloatArray(refBufSize)
    private var refWriteIdx: Int = 0

    // 4:1 decimated speaker reference buffer for 32.0 ms dense room-tail cancellation
    private val tailRefBufSize: Int = max(2048, refBufSize / DECIM_FACTOR + 16)
    private val tailRefBuf = FloatArray(tailRefBufSize)
    private var tailRefWriteIdx: Int = 0
    private var decimRefAccum: Float = 0f
    private var decimRefCount: Int = 0
    private var decimMicAccum: Float = 0f
    private var decimCounter: Int = 0
    private var tailPredictedSmooth: Float = 0f
    private var tailPredictedTarget: Float = 0f

    // Adaptive filter weights
    private val fastWeights = FloatArray(FAST_NLMS_TAPS)
    private val tailWeights = FloatArray(TAIL_NLMS_TAPS)

    private var estimatedDelaySamples: Int = max(HOP_SIZE * 2, (0.045f * srFloat).toInt())
    private var hardwarePlaybackDelaySamples: Int = 0
    private var calibratedDelaySeeded: Boolean = false
    private var estimatedDelayConfidence: Float = 0f
    private var latestPeakCorrelation: Float = 0f
    private var latestZeroLagCorrelation: Float = 0f
    private var delayedEchoLocked: Boolean = false
    private var lockHoldHops: Int = 0
    private var lockedAnchorLagHops: Int = 0
    private var lastModCandidateLag: Int = -1
    private var modAdvantageStreak: Int = 0

    // Dynamic speaker-to-mic acoustic coupling ratio (adapts up to 3.5x on verified delayed echo)
    private var couplingGainEst: Float = 0.08f

    // User Echo Control strength (0.0 = off, 0.75 = default, 1.0 = max suppression)
    @Volatile
    var suppressionStrength: Float = 0.75f

    // Hop-decimated envelope history for coarse delay lock (5.3 ms .. 1,120 ms)
    private val refEnvHistory = FloatArray(ENV_HISTORY_HOPS)
    private val micEnvHistory = FloatArray(ENV_HISTORY_HOPS)
    private var envWriteIdx: Int = 0
    private var hopSampleCounter: Int = 0
    private var hopRefSumSq: Float = 0f
    private var hopMicSumSq: Float = 0f
    private var hopErrSumSq: Float = 0f
    private var hopOutSumSq: Float = 0f
    private var hopPeakOut: Float = 0f
    private var delaySearchCooldownHops: Int = 0

    // Short-window sub-hop ring for fine 0.67 ms delay alignment
    private val fineHistoryLen = 256
    private val fineRefEnv = FloatArray(fineHistoryLen)
    private val fineMicEnv = FloatArray(fineHistoryLen)
    private var fineWriteIdx: Int = 0
    private var fineSampleCounter: Int = 0
    private var fineRefAccum: Float = 0f
    private var fineMicAccum: Float = 0f

    // Multi-tap room reflection & BT tail envelope tracker (~1,120 ms peak + smooth decay)
    private val tailPeakRing = FloatArray(210)
    private var tailRingWrite: Int = 0
    private var recentSpeakerTailPeak: Float = 0f
    private var decayedEchoTailEnv: Float = 0f

    // Fast envelope followers for DTD, live speaker throughput, and RES
    private var micFastEnv: Float = 0f
    private var errFastEnv: Float = 0f
    private var refAlignedEnv: Float = 0f
    private var currentSpkEnv: Float = 0f
    private var resGainSmooth: Float = 1f
    private var doubleTalkHoldSamples: Int = 0

    // Short-term correlation tracker between mic and aligned speaker reference (updated per sample, sqrt per hop/decim)
    private var instDotSmooth: Float = 0f
    private var instMicSqSmooth: Float = 1e-6f
    private var instRefSqSmooth: Float = 1e-6f
    private var cachedEnvCoherence: Float = 0f

    private val fastAtkCoeff: Float = 1f - exp(-1.0 / (0.0020 * srFloat)).toFloat()
    private val fastRelCoeff: Float = 1f - exp(-1.0 / (0.036 * srFloat)).toFloat()
    private val spkRelCoeff: Float = 1f - exp(-1.0 / (0.010 * srFloat)).toFloat()
    private val resAtkCoeff: Float = 1f - exp(-1.0 / (0.0022 * srFloat)).toFloat()
    private val resRelCoeff: Float = 1f - exp(-1.0 / (0.048 * srFloat)).toFloat()
    private val corrAlpha: Float = 1f - exp(-1.0 / (0.018 * srFloat)).toFloat()
    private val dtdHoldLengthSamples: Int = max(1, (0.040f * srFloat).toInt())

    // Lock-free telemetry fields (updated on audio thread, read on UI/engine thread)
    @Volatile
    var estimatedEchoDelayMs: Float = (estimatedDelaySamples * 1000f) / srFloat
        private set

    @Volatile
    var echoSuppressionDb: Float = 0f
        private set

    @Volatile
    var echoRiskNorm: Float = 0f
        private set

    @Volatile
    var isDoubleTalkActive: Boolean = false
        private set

    @Volatile
    var recentSpeakerPeak: Float = 0f
        private set

    @Volatile
    var erleDb: Float = 0f
        private set

    @Volatile
    var echoCoherenceNorm: Float = 0f
        private set

    @Volatile
    var isSpeakerBleedDominant: Boolean = false
        private set

    @Volatile
    var isDelayLocked: Boolean = false
        private set

    @Volatile
    var estimatedLoopGain: Float = 0f
        private set

    fun reset() {
        refBuf.fill(0f)
        refWriteIdx = 0
        tailRefBuf.fill(0f)
        tailRefWriteIdx = 0
        decimRefAccum = 0f
        decimRefCount = 0
        decimMicAccum = 0f
        decimCounter = 0
        tailPredictedSmooth = 0f
        tailPredictedTarget = 0f
        fastWeights.fill(0f)
        tailWeights.fill(0f)
        estimatedDelaySamples = max(HOP_SIZE * 2, (0.045f * srFloat).toInt())
        hardwarePlaybackDelaySamples = 0
        calibratedDelaySeeded = false
        estimatedDelayConfidence = 0f
        latestPeakCorrelation = 0f
        latestZeroLagCorrelation = 0f
        delayedEchoLocked = false
        lockHoldHops = 0
        lockedAnchorLagHops = 0
        lastModCandidateLag = -1
        modAdvantageStreak = 0
        couplingGainEst = 0.08f
        refEnvHistory.fill(0f)
        micEnvHistory.fill(0f)
        envWriteIdx = 0
        hopSampleCounter = 0
        hopRefSumSq = 0f
        hopMicSumSq = 0f
        hopErrSumSq = 0f
        hopOutSumSq = 0f
        hopPeakOut = 0f
        delaySearchCooldownHops = 0
        fineRefEnv.fill(0f)
        fineMicEnv.fill(0f)
        fineWriteIdx = 0
        fineSampleCounter = 0
        fineRefAccum = 0f
        fineMicAccum = 0f
        tailPeakRing.fill(0f)
        tailRingWrite = 0
        recentSpeakerTailPeak = 0f
        decayedEchoTailEnv = 0f
        micFastEnv = 0f
        errFastEnv = 0f
        refAlignedEnv = 0f
        currentSpkEnv = 0f
        resGainSmooth = 1f
        doubleTalkHoldSamples = 0
        instDotSmooth = 0f
        instMicSqSmooth = 1e-6f
        instRefSqSmooth = 1e-6f
        cachedEnvCoherence = 0f
        estimatedEchoDelayMs = (estimatedDelaySamples * 1000f) / srFloat
        echoSuppressionDb = 0f
        echoRiskNorm = 0f
        isDoubleTalkActive = false
        recentSpeakerPeak = 0f
        erleDb = 0f
        echoCoherenceNorm = 0f
        isSpeakerBleedDominant = false
        isDelayLocked = false
        estimatedLoopGain = 0f
    }

    /**
     * Supplies real-time AudioTrack hardware playback queue delay (ms) so the reference buffer
     * stays aligned with the actual acoustic arrival from the speaker.
     */
    fun updateHardwarePlaybackDelayMs(queuedPlaybackMs: Float) {
        if (!queuedPlaybackMs.isFinite()) return
        val clampedMs = queuedPlaybackMs.coerceIn(0f, 500f)
        val newSamples = ((clampedMs / 1000f) * srFloat).toInt()
        hardwarePlaybackDelaySamples = newSamples
        // If not yet locked onto a measured echo peak and not calibrated, seed baseline near hardware queue + 8ms acoustic flight
        if (!delayedEchoLocked && !calibratedDelaySeeded && newSamples >= HOP_SIZE) {
            val hintSamples = (newSamples + (0.008f * srFloat).toInt())
                .coerceIn(HOP_SIZE * MIN_DELAY_HOPS, refBufSize - FAST_NLMS_TAPS - 8)
            estimatedDelaySamples = hintSamples
            estimatedEchoDelayMs = (hintSamples * 1000f) / srFloat
        }
    }

    /**
     * Seeds the initial round-trip echo delay estimate from calibration or a persisted per-device
     * learned profile (8 ms wired/speaker to 950 ms BT A2DP) so NLMS locks immediately.
     */
    fun seedEstimatedDelayMs(delayMs: Float) {
        if (!delayMs.isFinite() || delayMs < 6f) return
        val clampedMs = delayMs.coerceIn(6f, 950f)
        val samples = ((clampedMs / 1000f) * srFloat).toInt()
            .coerceIn(HOP_SIZE * MIN_DELAY_HOPS, refBufSize - FAST_NLMS_TAPS - 8)
        estimatedDelaySamples = samples
        estimatedEchoDelayMs = (samples * 1000f) / srFloat
        calibratedDelaySeeded = true
        lockedAnchorLagHops = (samples / HOP_SIZE).coerceAtLeast(MIN_DELAY_HOPS)
        estimatedDelayConfidence = max(estimatedDelayConfidence, 0.55f)
    }

    /**
     * Composite speaker reference block hook (Divine Stage BGM Bed + Processed Mic).
     */
    fun feedReferenceAudio(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset) {
        val safeStart = offset.coerceIn(0, samples.size)
        val safeEnd = (safeStart + length.coerceAtLeast(0)).coerceAtMost(samples.size)
        for (i in safeStart until safeEnd) {
            pushReferenceSample(samples[i])
        }
    }

    /**
     * Pushes a composite mono sample (`processedMicMono + externalBgmMono`) into the reference ring.
     */
    fun pushCompositeReferenceSample(processedMicMono: Float, externalBgmMono: Float) {
        pushReferenceSample((processedMicMono + externalBgmMono).coerceIn(-1.5f, 1.5f))
    }

    /**
     * Pushes the post-limiter mono output sample sent to the speaker into the 1,250 ms reference ring.
     * Call once per sample at the end of the DSP chain.
     */
    fun pushReferenceSample(speakerMonoOut: Float) {
        val clean = sanitize(speakerMonoOut)
        refBuf[refWriteIdx] = clean
        refWriteIdx++
        if (refWriteIdx >= refBufSize) refWriteIdx = 0

        val absRef = abs(clean)
        currentSpkEnv += (absRef - currentSpkEnv) * (if (absRef > currentSpkEnv) fastAtkCoeff else spkRelCoeff)
        hopRefSumSq += clean * clean
        if (absRef > hopPeakOut) hopPeakOut = absRef
        fineRefAccum += absRef

        // Push decimated reference in exact lockstep with DECIM_FACTOR reference samples (fixes off-by-1 phase)
        decimRefAccum += clean
        decimRefCount++
        if (decimRefCount >= DECIM_FACTOR) {
            val avgRef = sanitize(decimRefAccum * (1f / DECIM_FACTOR.toFloat()))
            tailRefBuf[tailRefWriteIdx] = avgRef
            tailRefWriteIdx++
            if (tailRefWriteIdx >= tailRefBufSize) tailRefWriteIdx = 0
            decimRefAccum = 0f
            decimRefCount = 0
        }
    }

    /**
     * Processes one mono microphone input sample (post-DC-block) through the Dual-Rate Delay-Aligned
     * NLMS Echo Canceler and Residual Echo Suppressor.
     *
     * Hot-path optimized: zero allocations, zero per-sample log10/pow/sqrt calls (telemetry dB
     * and coherence sqrt are computed on decimated/hop boundaries).
     */
    fun processMicSample(
        micSample: Float,
        enabled: Boolean,
        aggressiveConcertMode: Boolean
    ): Float {
        val cleanMic = sanitize(micSample)
        val absMic = abs(cleanMic)
        hopMicSumSq += cleanMic * cleanMic
        fineMicAccum += absMic

        fineSampleCounter++
        if (fineSampleCounter >= SUB_HOP_SIZE) {
            fineSampleCounter = 0
            fineRefEnv[fineWriteIdx] = fineRefAccum / SUB_HOP_SIZE.toFloat()
            fineMicEnv[fineWriteIdx] = fineMicAccum / SUB_HOP_SIZE.toFloat()
            fineRefAccum = 0f
            fineMicAccum = 0f
            fineWriteIdx++
            if (fineWriteIdx >= fineHistoryLen) fineWriteIdx = 0
        }

        decimCounter++
        val isDecimTick = decimCounter >= DECIM_FACTOR
        if (isDecimTick) {
            decimCounter = 0
        }

        val strength = suppressionStrength.coerceIn(0f, 1f)
        val effectivelyEnabled = enabled && strength > 0.01f

        if (!effectivelyEnabled) {
            if (isDecimTick) decimMicAccum = 0f
            hopErrSumSq += cleanMic * cleanMic
            hopOutSumSq += cleanMic * cleanMic
            hopSampleCounter++
            if (hopSampleCounter >= HOP_SIZE) {
                hopSampleCounter = 0
                onHopBoundary(enabled = false)
            }
            resGainSmooth = 1f
            echoSuppressionDb = 0f
            echoRiskNorm = 0f
            isDoubleTalkActive = false
            erleDb = 0f
            echoCoherenceNorm = 0f
            isSpeakerBleedDominant = false
            isDelayLocked = false
            estimatedLoopGain = 0f
            return cleanMic
        }

        micFastEnv += (absMic - micFastEnv) * (if (absMic > micFastEnv) fastAtkCoeff else fastRelCoeff)

        // Exact unity pass-through when speaker has been silent across the full echo window
        if (recentSpeakerTailPeak < 0.0020f && decayedEchoTailEnv < 0.0018f) {
            if (isDecimTick) decimMicAccum = 0f
            resGainSmooth += (1f - resGainSmooth) * resRelCoeff
            val passOut = cleanMic * resGainSmooth
            hopErrSumSq += cleanMic * cleanMic
            hopOutSumSq += passOut * passOut
            hopSampleCounter++
            if (hopSampleCounter >= HOP_SIZE) {
                hopSampleCounter = 0
                onHopBoundary(enabled = true)
            }
            echoRiskNorm = 0f
            isSpeakerBleedDominant = false
            isDoubleTalkActive = absMic > 0.0025f
            estimatedLoopGain *= 0.995f
            return passOut
        }

        // Effective acoustic echo lock: either dynamically delay-locked OR calibrated chirp delay with active speaker
        val nlmsActive = delayedEchoLocked || (calibratedDelaySeeded && recentSpeakerTailPeak >= 0.010f)

        // 1A. Full-rate 128-tap NLMS direct-path echo prediction
        val fastLag = max(FAST_NLMS_TAPS, estimatedDelaySamples - FAST_NLMS_CENTER)
            .coerceAtMost(refBufSize - 2)
        var fastBaseIdx = refWriteIdx - fastLag
        if (fastBaseIdx < 0) fastBaseIdx += refBufSize

        var predictedFast = 0f
        var fastNormSq = NLMS_EPS
        if (nlmsActive) {
            var rIdx = fastBaseIdx
            for (k in 0 until FAST_NLMS_TAPS) {
                val r = refBuf[rIdx]
                predictedFast += fastWeights[k] * r
                fastNormSq += r * r
                rIdx--
                if (rIdx < 0) rIdx = refBufSize - 1
            }
            predictedFast = sanitize(predictedFast)
        }

        // 1B. 4:1 Decimated 384-tap NLMS room-reflection tail prediction (orthogonal to direct-path fast NLMS)
        decimMicAccum += sanitize(cleanMic - predictedFast)
        var tailBaseIdx = 0
        var tailNormSq = NLMS_EPS
        var decimMicAvg = 0f
        if (isDecimTick) {
            decimMicAvg = sanitize(decimMicAccum * (1f / DECIM_FACTOR.toFloat()))
            decimMicAccum = 0f

            if (nlmsActive) {
                val tailLag = max(
                    TAIL_NLMS_TAPS,
                    (estimatedDelaySamples + (FAST_NLMS_TAPS / 2)) / DECIM_FACTOR
                ).coerceAtMost(tailRefBufSize - 2)
                tailBaseIdx = tailRefWriteIdx - tailLag
                if (tailBaseIdx < 0) tailBaseIdx += tailRefBufSize

                var predTail = 0f
                var tIdx = tailBaseIdx
                for (k in 0 until TAIL_NLMS_TAPS) {
                    val tr = tailRefBuf[tIdx]
                    predTail += tailWeights[k] * tr
                    tailNormSq += tr * tr
                    tIdx--
                    if (tIdx < 0) tIdx = tailRefBufSize - 1
                }
                tailPredictedTarget = sanitize(predTail)
            } else {
                tailPredictedTarget = 0f
            }

            // Refresh envelope coherence once every 4 samples (12 kHz) instead of calling sqrt at 48 kHz
            cachedEnvCoherence = (instDotSmooth / sqrt(max(instMicSqSmooth * instRefSqSmooth, 1e-10f)))
                .coerceIn(0f, 1f)
        }
        tailPredictedSmooth += (tailPredictedTarget - tailPredictedSmooth) * 0.45f

        val totalPredictedEcho = sanitize(predictedFast + tailPredictedSmooth)
        val rawLinearErr = sanitize(cleanMic - totalPredictedEcho)
        // Guard against NLMS transient divergence/crackling: apply linear subtraction when locked
        // and the filter reduces or preserves energy without wild overshoot.
        val linearErr = if (nlmsActive && abs(rawLinearErr) <= absMic * 1.15f + 0.002f) {
            rawLinearErr
        } else {
            cleanMic
        }

        // Track aligned speaker reference envelope & short-term envelope correlation
        var alignedIdx = refWriteIdx - estimatedDelaySamples.coerceIn(1, refBufSize - 2)
        if (alignedIdx < 0) alignedIdx += refBufSize
        val alignedRefSample = refBuf[alignedIdx]
        val alignedRefAbs = abs(alignedRefSample)
        refAlignedEnv += (alignedRefAbs - refAlignedEnv) *
            (if (alignedRefAbs > refAlignedEnv) fastAtkCoeff else fastRelCoeff)

        val absErr = abs(linearErr)
        errFastEnv += (absErr - errFastEnv) * (if (absErr > errFastEnv) fastAtkCoeff else fastRelCoeff)

        instDotSmooth += (absMic * alignedRefAbs - instDotSmooth) * corrAlpha
        instMicSqSmooth += (absMic * absMic - instMicSqSmooth) * corrAlpha
        instRefSqSmooth += (alignedRefAbs * alignedRefAbs - instRefSqSmooth) * corrAlpha
        val instEnvCoherence = cachedEnvCoherence

        // 2. Zero-Lag-Protected, Verified-Echo-Only Double-Talk Detector (DTD)
        // CRITICAL: Never mute real near-end speech when no genuine time-shifted acoustic echo is verified.
        val effectiveCoupling = if (delayedEchoLocked) {
            couplingGainEst.coerceIn(0.14f, 3.2f)
        } else if (calibratedDelaySeeded) {
            couplingGainEst.coerceIn(0.08f, 1.4f)
        } else {
            couplingGainEst.coerceIn(0.02f, 0.25f)
        }
        val strengthBoost = 0.55f + strength * 0.65f // 0.55x at low .. 1.20x at 100%
        val expectedDirectEcho = if (nlmsActive) {
            refAlignedEnv * effectiveCoupling * (if (aggressiveConcertMode) 1.05f else 0.78f) * strengthBoost
        } else {
            0f
        }
        val expectedTailEcho = if (nlmsActive) {
            max(
                decayedEchoTailEnv * effectiveCoupling * (if (aggressiveConcertMode) 0.58f else 0.38f) * strengthBoost,
                recentSpeakerTailPeak * min(effectiveCoupling * 0.22f, if (aggressiveConcertMode) 0.26f else 0.14f) * strength
            )
        } else {
            0f
        }
        val expectedEchoFloor = max(expectedDirectEcho, expectedTailEcho)

        // Returning acoustic echo after speaker stopped driving live speech
        val speakerPausedWithEchoTail = nlmsActive &&
            currentSpkEnv < max(refAlignedEnv, decayedEchoTailEnv) * 0.42f &&
            expectedEchoFloor > 0.0045f

        // Active near-end vocal throughput (protects real live voice from ever being muted!)
        val activeNearEndThroughput = !nlmsActive || (
            !speakerPausedWithEchoTail &&
                micFastEnv > 0.0025f &&
                !delayedEchoLocked
            )

        // Returning repeat echo: requires verified delayed acoustic peak or high aligned coherence
        val echoLoopSuspected = nlmsActive && !activeNearEndThroughput && (
            (latestPeakCorrelation >= 0.50f && instEnvCoherence >= 0.56f) ||
                speakerPausedWithEchoTail ||
                (errFastEnv < micFastEnv * 0.65f && expectedEchoFloor > 0.0045f)
            )

        val nearEndStrong = activeNearEndThroughput || (
            !echoLoopSuspected &&
                micFastEnv > max(expectedEchoFloor * (if (aggressiveConcertMode) 1.32f else 1.18f), 0.0035f) &&
                (!delayedEchoLocked || errFastEnv > micFastEnv * 0.60f)
            )

        if (nearEndStrong) {
            doubleTalkHoldSamples = dtdHoldLengthSamples
        } else if (speakerPausedWithEchoTail) {
            // Drop double-talk hold immediately when live speech ends and returning speaker echo arrives
            doubleTalkHoldSamples = 0
        } else if (doubleTalkHoldSamples > 0) {
            doubleTalkHoldSamples--
        }
        val doubleTalk = doubleTalkHoldSamples > 0
        isDoubleTalkActive = doubleTalk

        // 3A. Update Full-Rate 128-tap NLMS weights (allows gentle adaptation on coherent echo even during pauses)
        val allowFastAdapt = nlmsActive && fastNormSq > 0.0003f && (
            (!activeNearEndThroughput && !doubleTalk) ||
                (delayedEchoLocked && instEnvCoherence >= 0.68f && !nearEndStrong)
            )
        if (allowFastAdapt) {
            val baseMuFast = if (aggressiveConcertMode) 0.48f else 0.34f
            val muFast = baseMuFast * (0.5f + 0.65f * strength)
            val step = ((muFast * rawLinearErr) / fastNormSq).coerceIn(-0.55f, 0.55f)
            var rIdx = fastBaseIdx
            for (k in 0 until FAST_NLMS_TAPS) {
                var w = fastWeights[k] * NLMS_LEAK + step * refBuf[rIdx]
                if (w > 1.8f) w = 1.8f else if (w < -1.8f) w = -1.8f
                fastWeights[k] = sanitize(w)
                rIdx--
                if (rIdx < 0) rIdx = refBufSize - 1
            }
        }

        // 3B. Update Decimated 384-tap Room-Tail NLMS weights
        if (isDecimTick && allowFastAdapt && tailNormSq > 0.0003f) {
            val tailErr = sanitize(decimMicAvg - tailPredictedTarget)
            val baseMuTail = if (aggressiveConcertMode) 0.42f else 0.30f
            val muTail = baseMuTail * (0.5f + 0.65f * strength)
            val stepTail = ((muTail * tailErr) / tailNormSq).coerceIn(-0.45f, 0.45f)
            var tIdx = tailBaseIdx
            for (k in 0 until TAIL_NLMS_TAPS) {
                var w = tailWeights[k] * NLMS_LEAK + stepTail * tailRefBuf[tIdx]
                if (w > 1.6f) w = 1.6f else if (w < -1.6f) w = -1.6f
                tailWeights[k] = sanitize(w)
                tIdx--
                if (tIdx < 0) tIdx = tailRefBufSize - 1
            }
        }

        // 4. Adjustable Residual Echo Suppressor (RES) + Repeat-Loop Breaker
        val speakerEchoProxy = max(expectedDirectEcho, expectedTailEcho)
        val riskRaw = if (!nlmsActive || activeNearEndThroughput) {
            0f
        } else {
            (speakerEchoProxy / max(micFastEnv + 0.003f, 0.003f)).coerceIn(0f, 1.8f)
        }
        val clampedRisk = min(1f, max(riskRaw * 0.85f, if (echoLoopSuspected) 0.92f else 0f))
        echoRiskNorm = clampedRisk

        // Floor gain scales continuously with Echo Control slider [0..1]:
        // At 0.1 -> ~0.32 (-10 dB), at 0.75 -> ~0.006 (-44 dB), at 1.0 -> 0.003 (-50 dB)
        val minResFloor = when {
            strength >= 0.95f -> 0.003f
            aggressiveConcertMode -> (0.28f * (1f - strength) * (1f - strength) + 0.004f).coerceIn(0.004f, 0.35f)
            else -> (0.38f * (1f - strength) * (1f - strength) + 0.015f).coerceIn(0.015f, 0.45f)
        }

        val targetResGain = when {
            !nlmsActive || doubleTalk -> 1f
            echoLoopSuspected && speakerEchoProxy > 0.0030f -> minResFloor
            errFastEnv <= speakerEchoProxy * (1.15f + 0.30f * strength) && speakerEchoProxy > 0.0030f -> {
                val ratio = (errFastEnv / max(speakerEchoProxy * 1.35f, 1e-5f)).coerceIn(0f, 1f)
                val shaped = ratio * ratio * ratio * ratio
                max(minResFloor, shaped)
            }
            else -> {
                val e2 = errFastEnv * errFastEnv
                val echo2 = (speakerEchoProxy * (0.45f + 0.40f * strength)).let { it * it }
                (e2 / max(e2 + echo2, 1e-8f)).coerceIn(max(minResFloor, 0.14f), 1f)
            }
        }

        val resCoeff = if (targetResGain < resGainSmooth) resAtkCoeff else resRelCoeff
        resGainSmooth += (targetResGain - resGainSmooth) * resCoeff
        if (resGainSmooth < 0.003f) resGainSmooth = 0.003f

        val out = sanitize(linearErr * resGainSmooth)

        hopErrSumSq += linearErr * linearErr
        hopOutSumSq += out * out
        hopSampleCounter++
        if (hopSampleCounter >= HOP_SIZE) {
            hopSampleCounter = 0
            onHopBoundary(enabled = true)
        }

        isDelayLocked = (delayedEchoLocked && estimatedDelayConfidence >= 0.42f) || calibratedDelaySeeded
        isSpeakerBleedDominant = nlmsActive && !doubleTalk && (
            echoLoopSuspected ||
                clampedRisk >= 0.50f ||
                (instEnvCoherence >= 0.56f && erleDb >= 3.0f)
            )

        return out
    }

    private fun onHopBoundary(enabled: Boolean) {
        val invHop = 1f / HOP_SIZE.toFloat()
        val refRms = sqrt(hopRefSumSq * invHop)
        val micRms = sqrt(hopMicSumSq * invHop)
        val errRms = sqrt(hopErrSumSq * invHop)
        val outRms = sqrt(hopOutSumSq * invHop)
        hopRefSumSq = 0f
        hopMicSumSq = 0f
        hopErrSumSq = 0f
        hopOutSumSq = 0f

        refEnvHistory[envWriteIdx] = refRms
        micEnvHistory[envWriteIdx] = micRms
        envWriteIdx++
        if (envWriteIdx >= ENV_HISTORY_HOPS) envWriteIdx = 0

        tailPeakRing[tailRingWrite] = hopPeakOut
        hopPeakOut = 0f
        tailRingWrite++
        if (tailRingWrite >= tailPeakRing.size) tailRingWrite = 0

        var maxPeak = 0f
        for (i in 0 until tailPeakRing.size) {
            val v = tailPeakRing[i]
            if (v > maxPeak) maxPeak = v
        }
        recentSpeakerTailPeak = maxPeak
        recentSpeakerPeak = maxPeak

        // Concert hall reverb echo tail decay (~340 ms time constant per hop)
        decayedEchoTailEnv = max(refRms, decayedEchoTailEnv * 0.955f)
        if (decayedEchoTailEnv < 1e-5f) decayedEchoTailEnv = 0f

        if (!enabled) {
            echoSuppressionDb = 0f
            erleDb = 0f
            echoCoherenceNorm = 0f
            estimatedLoopGain = 0f
            return
        }

        // Compute ERLE & total Echo Suppression dB ONCE per hop (zero per-sample log10 overhead!)
        val activeLock = delayedEchoLocked || calibratedDelaySeeded
        if (activeLock && micRms > 0.0020f) {
            val instErle = (20.0 * log10((micRms / max(errRms, 1e-5f)).toDouble())).toFloat().coerceIn(0f, 36f)
            erleDb += (instErle - erleDb) * 0.22f
            val totalRatio = (outRms / max(micRms, 1e-5f)).coerceIn(0.003f, 1f)
            val instSuppDb = (-20.0 * log10(totalRatio.toDouble())).toFloat().coerceIn(0f, 50f)
            echoSuppressionDb += (instSuppDb - echoSuppressionDb) * 0.25f
        } else {
            erleDb *= 0.92f
            val resDb = (-20.0 * log10(resGainSmooth.coerceIn(0.003f, 1f).toDouble())).toFloat().coerceIn(0f, 50f)
            echoSuppressionDb += (resDb - echoSuppressionDb) * 0.20f
        }
        echoCoherenceNorm += (cachedEnvCoherence - echoCoherenceNorm) * 0.22f

        // Estimate open acoustic loop gain (approaching >= 0.85 signals howling / feedback buildup)
        val instLoop = if (delayedEchoLocked && refAlignedEnv > 0.004f) {
            (couplingGainEst * cachedEnvCoherence).coerceIn(0f, 3.0f)
        } else {
            0f
        }
        estimatedLoopGain += (instLoop - estimatedLoopGain) * (if (instLoop > estimatedLoopGain) 0.30f else 0.08f)

        // Run zero-allocation 2-stage acoustic delay + coupling estimator every 2 hops (~10.7 ms)
        delaySearchCooldownHops--
        if (maxPeak <= 0.007f || micRms <= 0.0018f) {
            delayedEchoLocked = false
            estimatedDelayConfidence *= 0.88f
        } else if (delaySearchCooldownHops <= 0) {
            delaySearchCooldownHops = 2
            estimateAcousticDelayAndCoupling()
        }
    }

    private fun estimateAcousticDelayAndCoupling() {
        var micSum = 0f
        var zeroRefSum = 0f
        var micEnergy = 0f
        var zeroDot = 0f
        var zeroRefEnergy = 0f
        for (j in 0 until CORR_WINDOW_HOPS) {
            var mIdx = envWriteIdx - 1 - j
            if (mIdx < 0) mIdx += ENV_HISTORY_HOPS
            val m = micEnvHistory[mIdx]
            val r0 = refEnvHistory[mIdx]
            micSum += m
            zeroRefSum += r0
            micEnergy += m * m
            zeroDot += m * r0
            zeroRefEnergy += r0 * r0
        }
        if (micEnergy < 1e-6f) return

        val invWin = 1f / CORR_WINDOW_HOPS.toFloat()
        val micMean = micSum * invWin
        val zeroRefMean = zeroRefSum * invWin
        var micVar = 0f
        var zeroRefVar = 0f
        var zeroCov = 0f
        for (j in 0 until CORR_WINDOW_HOPS) {
            var mIdx = envWriteIdx - 1 - j
            if (mIdx < 0) mIdx += ENV_HISTORY_HOPS
            val dm = micEnvHistory[mIdx] - micMean
            val dr0 = refEnvHistory[mIdx] - zeroRefMean
            micVar += dm * dm
            zeroRefVar += dr0 * dr0
            zeroCov += dm * dr0
        }

        val zeroLagEnergyCorr = if (zeroRefEnergy > 1e-6f) {
            (zeroDot / sqrt(micEnergy * zeroRefEnergy)).coerceIn(0f, 1f)
        } else {
            0f
        }
        val zeroLagPearson = if (micVar > 1e-8f && zeroRefVar > 1e-8f) {
            (zeroCov / sqrt(micVar * zeroRefVar)).coerceIn(0f, 1f)
        } else {
            zeroLagEnergyCorr
        }

        // Check causal forward-path correlation (mic leading ref by k = 1..8 hops = 5..42 ms):
        // Real live voice feeds mic -> DSP (gate/limiter/AGC/compressor/reverb) -> ref, so ref naturally lags mic by 0..42 ms.
        // Measuring max forward correlation prevents periodic live speech from EVER false-locking onto a delayed alias,
        // while moving FURTHER away from any true delayed echo (where ref leads mic by >= 2 hops).
        var liveForwardEnergyCorr = zeroLagEnergyCorr
        var liveForwardPearson = zeroLagPearson
        for (fwdLag in 1..8) {
            var fDot = 0f
            var fMicEnergy = 0f
            var fMicSum = 0f
            for (j in 0 until CORR_WINDOW_HOPS) {
                var rIdx = envWriteIdx - 1 - j
                if (rIdx < 0) rIdx += ENV_HISTORY_HOPS
                var mIdx = rIdx - fwdLag
                if (mIdx < 0) mIdx += ENV_HISTORY_HOPS
                val m = micEnvHistory[mIdx]
                val r = refEnvHistory[rIdx]
                fDot += m * r
                fMicEnergy += m * m
                fMicSum += m
            }
            if (fMicEnergy > 1e-6f && zeroRefEnergy > 1e-6f) {
                val fEnergyCorr = (fDot / sqrt(fMicEnergy * zeroRefEnergy)).coerceIn(0f, 1f)
                if (fEnergyCorr > liveForwardEnergyCorr) {
                    liveForwardEnergyCorr = fEnergyCorr
                }
                val fMicMean = fMicSum * invWin
                val fMicVar = max(0f, fMicEnergy - CORR_WINDOW_HOPS * fMicMean * fMicMean)
                val fCov = fDot - CORR_WINDOW_HOPS * fMicMean * zeroRefMean
                if (fMicVar > 1e-8f && zeroRefVar > 1e-8f) {
                    val fPearson = (fCov / sqrt(fMicVar * zeroRefVar)).coerceIn(0f, 1f)
                    if (fPearson > liveForwardPearson) {
                        liveForwardPearson = fPearson
                    }
                }
            }
        }
        latestZeroLagCorrelation = liveForwardEnergyCorr

        var bestLag = -1
        var bestRankedScore = -1f
        var bestScore = 0f
        var bestEnergyCorr = 0f
        var bestPearson = 0f
        var bestRefEnergy = 0f
        var bestRefVar = 0f
        val maxLag = min(MAX_DELAY_HOPS, ENV_HISTORY_HOPS - CORR_WINDOW_HOPS - 2)
        val minSearchLag = max(MIN_DELAY_HOPS, (hardwarePlaybackDelaySamples / HOP_SIZE).coerceAtMost(maxLag - 4))

        for (lag in minSearchLag..maxLag) {
            var dot = 0f
            var refEnergy = 0f
            var refSum = 0f
            for (j in 0 until CORR_WINDOW_HOPS) {
                var mIdx = envWriteIdx - 1 - j
                if (mIdx < 0) mIdx += ENV_HISTORY_HOPS
                var rIdx = mIdx - lag
                if (rIdx < 0) rIdx += ENV_HISTORY_HOPS
                val m = micEnvHistory[mIdx]
                val r = refEnvHistory[rIdx]
                dot += m * r
                refEnergy += r * r
                refSum += r
            }
            if (refEnergy > 1e-6f) {
                val energyCorr = (dot / sqrt(micEnergy * refEnergy)).coerceIn(0f, 1f)
                // Zero-mean Pearson correlation via algebraic identity: cov = dot - N*meanM*meanR
                val refMean = refSum * invWin
                val refVar = max(0f, refEnergy - CORR_WINDOW_HOPS * refMean * refMean)
                val cov = dot - CORR_WINDOW_HOPS * micMean * refMean
                val pearson = if (micVar > 1e-8f && refVar > 1e-8f) {
                    (cov / sqrt(micVar * refVar)).coerceIn(0f, 1f)
                } else {
                    0f
                }
                // Score ranks candidate lags cleanly; small causal first-arrival tie-breaker prefers the
                // shortest acoustic reflection over periodic modulation aliases (lag + k * period).
                val score = energyCorr * 0.60f + pearson * 0.40f
                val rankedScore = score - lag * 0.00035f
                if (rankedScore > bestRankedScore) {
                    bestRankedScore = rankedScore
                    bestScore = score
                    bestEnergyCorr = energyCorr
                    bestPearson = pearson
                    bestLag = lag
                    bestRefEnergy = refEnergy
                    bestRefVar = refVar
                }
            }
        }

        val bestCorr = bestEnergyCorr
        latestPeakCorrelation = bestCorr

        val measuredRatio = if (bestRefEnergy > 1e-6f) sqrt(micEnergy / bestRefEnergy) else 0f
        val anchorLagHops = if (lockedAnchorLagHops >= MIN_DELAY_HOPS) lockedAnchorLagHops else (estimatedDelaySamples / HOP_SIZE)
        val isNearLockedDelay = (delayedEchoLocked || calibratedDelaySeeded) && abs(bestLag - anchorLagHops) <= 2
        val canAcquireNewLock = resGainSmooth >= 0.35f
        val speakerMostlySilentNow = bestRefEnergy > 1e-6f && zeroRefEnergy < bestRefEnergy * 0.22f
        val latestRefRms = refEnvHistory[(envWriteIdx - 1 + ENV_HISTORY_HOPS) % ENV_HISTORY_HOPS]
        val bestRefRms = if (bestRefEnergy > 0f) sqrt(bestRefEnergy / CORR_WINDOW_HOPS.toFloat()) else 0f
        val speakerJustStopped = canAcquireNewLock && bestRefRms > 0.005f && latestRefRms < bestRefRms * 0.32f

        // Real envelope modulation check: prevents steady constant-amplitude tones from false-locking
        val hasRealEnvelopeModulation = micVar > micEnergy * 0.015f && bestRefVar > bestRefEnergy * 0.015f
        // Guard against AGC/speech-onset step-ups: if current speaker energy jumped sharply above the
        // candidate delayed window, zeroLagEnergyCorr dips artificially due to the larger denominator even on live voice!
        val refEnergyNotSpikingNow = zeroRefEnergy <= bestRefEnergy * 1.32f
        val modulationPhaseMatchesDelay = !hasRealEnvelopeModulation || (bestPearson >= liveForwardPearson + 0.04f)

        // Apples-to-apples delayed-peak verification against causal forward live-voice correlation:
        // 1. Energy-cosine advantage (bursts/pauses/distinct delayed echo — guarded against live AGC step-ups)
        // 2. Stationary continuous-speech echo detection (requires lag >= 3 hops / 16 ms beyond compressor/limiter
        //    envelope lead, high correlation, and 2 consistent lag hops)
        // 3. Anchored hysteresis lock retention while RES is actively suppressing (prevents drifting pulse chase)
        val rawModAdvantage = hasRealEnvelopeModulation &&
            bestLag >= 3 &&
            refEnergyNotSpikingNow &&
            bestCorr >= 0.88f &&
            bestCorr > liveForwardEnergyCorr + 0.012f &&
            bestPearson >= 0.88f &&
            bestPearson > liveForwardPearson + 0.05f
        if (rawModAdvantage) {
            if (lastModCandidateLag >= 3 && abs(bestLag - lastModCandidateLag) <= 1) {
                modAdvantageStreak = min(modAdvantageStreak + 1, 8)
            } else {
                modAdvantageStreak = 1
                lastModCandidateLag = bestLag
            }
        } else {
            modAdvantageStreak = 0
            lastModCandidateLag = -1
        }
        val hasDelayedModulationAdvantage = rawModAdvantage && modAdvantageStreak >= 2
        val hasMaintainedModulation = hasRealEnvelopeModulation &&
            bestCorr >= 0.82f &&
            bestCorr >= liveForwardEnergyCorr + 0.004f &&
            bestPearson >= 0.82f &&
            bestPearson > liveForwardPearson + 0.015f
        val maintainExistingLock = isNearLockedDelay &&
            bestCorr >= 0.56f &&
            measuredRatio >= 0.08f &&
            (
                (bestCorr > liveForwardEnergyCorr + 0.04f && modulationPhaseMatchesDelay) ||
                    hasDelayedModulationAdvantage ||
                    hasMaintainedModulation ||
                    speakerMostlySilentNow ||
                    (lockHoldHops > 0 && bestCorr >= 0.85f && bestCorr >= liveForwardEnergyCorr)
                )
        val energyBurstLock = refEnergyNotSpikingNow && modulationPhaseMatchesDelay && (
            bestCorr > liveForwardEnergyCorr + 0.14f ||
                (liveForwardEnergyCorr < 0.72f && bestCorr > liveForwardEnergyCorr + 0.08f)
            )
        val acquireFreshLock = canAcquireNewLock && (
            energyBurstLock ||
                (speakerJustStopped && bestCorr > liveForwardEnergyCorr + 0.06f) ||
                hasDelayedModulationAdvantage
            )
        val hasDistinctDelayedPeak = bestLag >= MIN_DELAY_HOPS &&
            bestCorr >= 0.46f &&
            measuredRatio >= 0.06f &&
            (acquireFreshLock || maintainExistingLock || (speakerMostlySilentNow && canAcquireNewLock))

        val wasLocked = delayedEchoLocked
        delayedEchoLocked = hasDistinctDelayedPeak
        if (hasDistinctDelayedPeak) {
            if (!wasLocked && !calibratedDelaySeeded) {
                lockedAnchorLagHops = bestLag
            }
            if (acquireFreshLock || hasDelayedModulationAdvantage || hasMaintainedModulation || speakerMostlySilentNow) {
                lockHoldHops = 14
            } else if (lockHoldHops > 0) {
                lockHoldHops--
            }
        } else {
            lockHoldHops = 0
            if (!calibratedDelaySeeded) {
                lockedAnchorLagHops = 0
            }
        }

        if (hasDistinctDelayedPeak) {
            var targetDelay = (bestLag * HOP_SIZE).coerceIn(
                HOP_SIZE * MIN_DELAY_HOPS,
                refBufSize - FAST_NLMS_TAPS - 8
            )

            // Fine 0.67 ms sub-hop refinement around coarse delay peak (when delay fits inside fine ring)
            val coarseSubLag = bestLag * (HOP_SIZE / SUB_HOP_SIZE)
            if (coarseSubLag + FINE_SEARCH_HALF_SPAN + 32 < fineHistoryLen) {
                val refinedSubLag = refineDelaySubHop(coarseSubLag)
                if (refinedSubLag > 0) {
                    targetDelay = (refinedSubLag * SUB_HOP_SIZE).coerceIn(
                        HOP_SIZE * MIN_DELAY_HOPS,
                        refBufSize - FAST_NLMS_TAPS - 8
                    )
                }
            }

            // Update dynamic acoustic coupling gain ONLY on verified time-shifted echo peaks
            if (bestCorr >= 0.52f && bestRefEnergy > 1e-5f) {
                val measuredCoupling = sqrt(micEnergy / bestRefEnergy).coerceIn(0.08f, 3.5f)
                val alpha = if (measuredCoupling > couplingGainEst) 0.42f else 0.12f
                couplingGainEst += (measuredCoupling - couplingGainEst) * alpha
            }

            // Snap immediately & clear adaptive weights if acoustic route delay jumped (e.g. wired <-> BT)
            if (abs(targetDelay - estimatedDelaySamples) > HOP_SIZE * 3 && bestCorr >= 0.54f) {
                estimatedDelaySamples = targetDelay
                fastWeights.fill(0f)
                tailWeights.fill(0f)
            } else {
                estimatedDelaySamples = (estimatedDelaySamples * 0.72f + targetDelay * 0.28f).toInt()
                    .coerceIn(HOP_SIZE * MIN_DELAY_HOPS, refBufSize - FAST_NLMS_TAPS - 8)
            }
            estimatedDelayConfidence = (estimatedDelayConfidence * 0.60f + bestCorr * 0.40f).coerceIn(0f, 1f)
            estimatedEchoDelayMs = (estimatedDelaySamples * 1000f) / srFloat
        } else {
            estimatedDelayConfidence *= 0.88f
        }
    }

    private fun refineDelaySubHop(coarseSubLag: Int): Int {
        val win = 48 // ~32 ms fine window
        var micSq = 0f
        for (j in 0 until win) {
            var mIdx = fineWriteIdx - 1 - j
            if (mIdx < 0) mIdx += fineHistoryLen
            val m = fineMicEnv[mIdx]
            micSq += m * m
        }
        if (micSq < 1e-6f) return -1

        val startLag = max(MIN_DELAY_HOPS * (HOP_SIZE / SUB_HOP_SIZE), coarseSubLag - FINE_SEARCH_HALF_SPAN)
        val endLag = min(fineHistoryLen - win - 2, coarseSubLag + FINE_SEARCH_HALF_SPAN)
        var bestSub = coarseSubLag
        var bestScore = 0f

        for (lag in startLag..endLag) {
            var dot = 0f
            var refSq = 0f
            for (j in 0 until win) {
                var mIdx = fineWriteIdx - 1 - j
                if (mIdx < 0) mIdx += fineHistoryLen
                var rIdx = mIdx - lag
                if (rIdx < 0) rIdx += fineHistoryLen
                val m = fineMicEnv[mIdx]
                val r = fineRefEnv[rIdx]
                dot += m * r
                refSq += r * r
            }
            if (refSq > 1e-6f) {
                val c = dot / sqrt(micSq * refSq)
                if (c > bestScore) {
                    bestScore = c
                    bestSub = lag
                }
            }
        }
        return if (bestScore >= 0.46f) bestSub else -1
    }
}
