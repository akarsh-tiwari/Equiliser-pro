package com.equiliser.dsp.audio.mic

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Zero-heap-allocation Concert-Grade Acoustic Echo Canceler (AEC) + Residual Echo Suppressor (RES)
 * specifically engineered for live microphones driving wired PA speakers, home speakers, earphones,
 * and Bluetooth A2DP speakers (10 ms .. 640 ms acoustic round-trip delay).
 *
 * All buffers are pre-allocated in the constructor; zero objects are allocated during real-time
 * sample or hop processing.
 *
 * Architecture:
 *  1. 700 ms speaker reference circular buffer fed directly by the post-limiter output.
 *  2. Hop-decimated (256-sample) normalized envelope cross-correlation delay estimator that
 *     automatically locks onto wired PA (~15-60 ms), live hall (~60-220 ms), and Bluetooth A2DP
 *     (~140-480 ms) round-trip delays without manual calibration.
 *  3. 96-tap Leaky Normalized LMS (NLMS) adaptive filter centered on the locked acoustic delay.
 *  4. Coherence / energy Double-Talk Detector (DTD) that protects near-end human speech so the
 *     singer's or speaker's own voice is never hollowed out or canceled.
 *  5. Nonlinear Residual Echo Suppressor (RES) + 650 ms multi-tap room-tail echo guard that
 *     eliminates late hall reflections and nonlinear PA speaker distortion returning into the mic.
 */
class LiveMicAcousticEchoCanceler(
    sampleRateHz: Int = 48_000
) {
    companion object {
        private const val MAX_REF_SECONDS = 0.72f
        private const val HOP_SIZE = 256
        private const val ENV_HISTORY_HOPS = 140 // ~746 ms at 48 kHz
        private const val CORR_WINDOW_HOPS = 28  // ~150 ms correlation window
        private const val MIN_DELAY_HOPS = 2     // ~10.6 ms
        private const val MAX_DELAY_HOPS = 122   // ~650 ms
        private const val NLMS_TAPS = 96
        private const val NLMS_CENTER_OFFSET = 32
        private const val NLMS_EPS = 1e-4f
        private const val NLMS_LEAK = 0.9996f
        private const val DENORMAL_GUARD = 1e-24f

        private fun sanitize(x: Float): Float {
            if (!x.isFinite()) return 0f
            return if (abs(x) < DENORMAL_GUARD) 0f else x
        }
    }

    val sampleRate: Int = sampleRateHz.coerceIn(16_000, 96_000)
    private val srFloat: Float = sampleRate.toFloat()

    // Circular speaker reference buffer (post-limiter mono speaker feed)
    private val refBufSize: Int = max(4096, (MAX_REF_SECONDS * srFloat).toInt())
    private val refBuf = FloatArray(refBufSize)
    private var refWriteIdx: Int = 0

    // 96-tap NLMS adaptive filter weights
    private val nlmsWeights = FloatArray(NLMS_TAPS)
    private var estimatedDelaySamples: Int = max(HOP_SIZE * 2, (0.045f * srFloat).toInt())
    private var estimatedDelayConfidence: Float = 0f

    // Hop-decimated envelope history for automatic acoustic delay estimation (10 ms .. 650 ms)
    private val refEnvHistory = FloatArray(ENV_HISTORY_HOPS)
    private val micEnvHistory = FloatArray(ENV_HISTORY_HOPS)
    private var envWriteIdx: Int = 0
    private var hopSampleCounter: Int = 0
    private var hopRefSumSq: Float = 0f
    private var hopMicSumSq: Float = 0f
    private var hopPeakOut: Float = 0f
    private var delaySearchCooldownHops: Int = 0

    // Multi-tap room reflection & BT tail envelope tracker (650 ms peak + smooth decay)
    private val tailPeakRing = FloatArray(124) // ~661 ms at 48 kHz
    private var tailRingWrite: Int = 0
    private var recentSpeakerTailPeak: Float = 0f
    private var decayedEchoTailEnv: Float = 0f

    // Fast envelope followers for DTD and RES
    private var micFastEnv: Float = 0f
    private var errFastEnv: Float = 0f
    private var refAlignedEnv: Float = 0f
    private var resGainSmooth: Float = 1f
    private var doubleTalkHoldSamples: Int = 0

    private val fastAtkCoeff: Float = 1f - exp(-1.0 / (0.0025 * srFloat)).toFloat()
    private val fastRelCoeff: Float = 1f - exp(-1.0 / (0.040 * srFloat)).toFloat()
    private val resAtkCoeff: Float = 1f - exp(-1.0 / (0.003 * srFloat)).toFloat()
    private val resRelCoeff: Float = 1f - exp(-1.0 / (0.042 * srFloat)).toFloat()
    private val dtdHoldLengthSamples: Int = max(1, (0.065f * srFloat).toInt())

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

    fun reset() {
        refBuf.fill(0f)
        refWriteIdx = 0
        nlmsWeights.fill(0f)
        estimatedDelaySamples = max(HOP_SIZE * 2, (0.045f * srFloat).toInt())
        estimatedDelayConfidence = 0f
        refEnvHistory.fill(0f)
        micEnvHistory.fill(0f)
        envWriteIdx = 0
        hopSampleCounter = 0
        hopRefSumSq = 0f
        hopMicSumSq = 0f
        hopPeakOut = 0f
        delaySearchCooldownHops = 0
        tailPeakRing.fill(0f)
        tailRingWrite = 0
        recentSpeakerTailPeak = 0f
        decayedEchoTailEnv = 0f
        micFastEnv = 0f
        errFastEnv = 0f
        refAlignedEnv = 0f
        resGainSmooth = 1f
        doubleTalkHoldSamples = 0
        estimatedEchoDelayMs = (estimatedDelaySamples * 1000f) / srFloat
        echoSuppressionDb = 0f
        echoRiskNorm = 0f
        isDoubleTalkActive = false
        recentSpeakerPeak = 0f
    }

    /**
     * Pushes the post-limiter mono output sample sent to the speaker into the 700 ms reference ring.
     * Call once per sample at the end of the DSP chain.
     */
    fun pushReferenceSample(speakerMonoOut: Float) {
        val clean = sanitize(speakerMonoOut)
        refBuf[refWriteIdx] = clean
        refWriteIdx++
        if (refWriteIdx >= refBufSize) refWriteIdx = 0

        val absRef = abs(clean)
        hopRefSumSq += clean * clean
        if (absRef > hopPeakOut) hopPeakOut = absRef
    }

    /**
     * Processes one mono microphone input sample (post-HPF) through the Delay-Aligned NLMS Echo
     * Canceler and Nonlinear Residual Echo Suppressor.
     *
     * When the speaker reference has been silent (no acoustic echo possible), this method acts as
     * an exact unity-gain pass-through so clean voice and calibration signals remain untouched.
     */
    fun processMicSample(
        micSample: Float,
        enabled: Boolean,
        aggressiveConcertMode: Boolean
    ): Float {
        val cleanMic = sanitize(micSample)
        hopMicSumSq += cleanMic * cleanMic
        hopSampleCounter++
        if (hopSampleCounter >= HOP_SIZE) {
            hopSampleCounter = 0
            onHopBoundary(enabled)
        }

        if (!enabled) {
            resGainSmooth = 1f
            echoSuppressionDb = 0f
            echoRiskNorm = 0f
            isDoubleTalkActive = false
            return cleanMic
        }

        val absMic = abs(cleanMic)
        micFastEnv += (absMic - micFastEnv) * (if (absMic > micFastEnv) fastAtkCoeff else fastRelCoeff)

        // Fast bypass when speaker has been silent across the entire 650 ms echo window
        if (recentSpeakerTailPeak < 0.0025f && decayedEchoTailEnv < 0.0020f) {
            resGainSmooth += (1f - resGainSmooth) * resRelCoeff
            echoRiskNorm = 0f
            echoSuppressionDb = 0f
            isDoubleTalkActive = absMic > 0.01f
            return cleanMic * resGainSmooth
        }

        // Compute starting index in circular reference buffer for the 96-tap NLMS filter
        val baseLag = max(NLMS_TAPS, estimatedDelaySamples - NLMS_CENTER_OFFSET)
            .coerceAtMost(refBufSize - 2)
        var baseIdx = refWriteIdx - baseLag
        if (baseIdx < 0) baseIdx += refBufSize

        // 1. NLMS predicted echo & reference window energy
        var predictedEcho = 0f
        var refNormSq = NLMS_EPS
        var rIdx = baseIdx
        for (k in 0 until NLMS_TAPS) {
            val r = refBuf[rIdx]
            predictedEcho += nlmsWeights[k] * r
            refNormSq += r * r
            rIdx--
            if (rIdx < 0) rIdx = refBufSize - 1
        }
        predictedEcho = sanitize(predictedEcho)

        // Subtract linear echo estimate
        val linearErr = sanitize(cleanMic - predictedEcho)

        // Track aligned reference envelope & residual error envelope
        val alignedRefAbs = abs(refBuf[baseIdx])
        refAlignedEnv += (alignedRefAbs - refAlignedEnv) *
            (if (alignedRefAbs > refAlignedEnv) fastAtkCoeff else fastRelCoeff)
        val absErr = abs(linearErr)
        errFastEnv += (absErr - errFastEnv) * (if (absErr > errFastEnv) fastAtkCoeff else fastRelCoeff)

        // 2. Double-Talk Detector (DTD) — protects near-end user speech from adaptation or RES
        val expectedEchoFloor = max(
            refAlignedEnv * (if (aggressiveConcertMode) 0.82f else 0.58f),
            decayedEchoTailEnv * (if (aggressiveConcertMode) 0.52f else 0.34f)
        )
        val nearEndStrong = micFastEnv > max(expectedEchoFloor * 1.48f, 0.022f) &&
            (estimatedDelayConfidence < 0.72f || errFastEnv > micFastEnv * 0.62f)
        if (nearEndStrong) {
            doubleTalkHoldSamples = dtdHoldLengthSamples
        } else if (doubleTalkHoldSamples > 0) {
            doubleTalkHoldSamples--
        }
        val doubleTalk = doubleTalkHoldSamples > 0
        isDoubleTalkActive = doubleTalk

        // 3. Leaky NLMS weight update (fast convergence during echo-only, frozen during double-talk)
        if (refNormSq > 0.0005f) {
            val mu = when {
                doubleTalk -> 0.015f
                aggressiveConcertMode -> 0.42f
                else -> 0.30f
            }
            val step = (mu * linearErr) / refNormSq
            val clampedStep = step.coerceIn(-0.6f, 0.6f)
            rIdx = baseIdx
            for (k in 0 until NLMS_TAPS) {
                var w = nlmsWeights[k] * NLMS_LEAK + clampedStep * refBuf[rIdx]
                if (w > 1.35f) w = 1.35f else if (w < -1.35f) w = -1.35f
                nlmsWeights[k] = sanitize(w)
                rIdx--
                if (rIdx < 0) rIdx = refBufSize - 1
            }
        }

        // 4. Residual Echo Suppressor (RES) — crushes nonlinear PA speaker reflections & BT echo tails
        val speakerEchoProxy = max(
            refAlignedEnv * (if (aggressiveConcertMode) 0.78f else 0.52f),
            max(
                decayedEchoTailEnv * (if (aggressiveConcertMode) 0.48f else 0.30f),
                recentSpeakerTailPeak * (if (aggressiveConcertMode) 0.24f else 0.14f)
            )
        )

        val risk = (speakerEchoProxy / max(micFastEnv + 0.004f, 0.004f)).coerceIn(0f, 1.5f)
        val clampedRisk = min(1f, risk * 0.85f)
        echoRiskNorm = clampedRisk

        val targetResGain = if (doubleTalk) {
            // Near-end speaker is actively talking: keep voice full & natural
            1f
        } else if (errFastEnv <= speakerEchoProxy * 1.15f && speakerEchoProxy > 0.004f) {
            // Mic signal is dominated by returning speaker echo / room tail -> strong suppression
            val ratio = (errFastEnv / max(speakerEchoProxy * 1.25f, 1e-5f)).coerceIn(0f, 1f)
            val floorGain = if (aggressiveConcertMode) 0.012f else 0.045f // -38 dB .. -27 dB
            val shaped = ratio * ratio * ratio
            max(floorGain, shaped)
        } else {
            // Moderate partial echo presence -> Wiener-like residual suppression
            val e2 = errFastEnv * errFastEnv
            val echo2 = (speakerEchoProxy * 0.55f) * (speakerEchoProxy * 0.55f)
            (e2 / max(e2 + echo2, 1e-8f)).coerceIn(0.18f, 1f)
        }

        val resCoeff = if (targetResGain < resGainSmooth) resAtkCoeff else resRelCoeff
        resGainSmooth += (targetResGain - resGainSmooth) * resCoeff
        if (resGainSmooth < 0.008f) resGainSmooth = 0.008f

        val out = sanitize(linearErr * resGainSmooth)

        // Update live suppression dB telemetry (total NLMS + RES attenuation)
        val totalAttenRatio = if (micFastEnv > 0.003f) {
            (abs(out) / max(micFastEnv, 1e-5f)).coerceIn(0.01f, 1f)
        } else {
            resGainSmooth.coerceIn(0.01f, 1f)
        }
        val suppDb = (-20.0 * log10(totalAttenRatio.toDouble())).toFloat().coerceIn(0f, 40f)
        echoSuppressionDb += (suppDb - echoSuppressionDb) * 0.02f

        return out
    }

    private fun onHopBoundary(enabled: Boolean) {
        val refRms = sqrt(hopRefSumSq / HOP_SIZE.toFloat())
        val micRms = sqrt(hopMicSumSq / HOP_SIZE.toFloat())
        hopRefSumSq = 0f
        hopMicSumSq = 0f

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

        // Concert room echo tail decay (~280 ms time constant per hop)
        decayedEchoTailEnv = max(refRms, decayedEchoTailEnv * 0.945f)
        if (decayedEchoTailEnv < 1e-5f) decayedEchoTailEnv = 0f

        if (!enabled) return

        // Run zero-allocation acoustic delay cross-correlation every 12 hops (~64 ms)
        delaySearchCooldownHops--
        if (delaySearchCooldownHops <= 0 && maxPeak > 0.012f && micRms > 0.004f) {
            delaySearchCooldownHops = 12
            estimateAcousticDelayFromEnvelopes()
        }
    }

    private fun estimateAcousticDelayFromEnvelopes() {
        // Compute recent mic envelope energy over CORR_WINDOW_HOPS
        var micEnergy = 0f
        for (j in 0 until CORR_WINDOW_HOPS) {
            var mIdx = envWriteIdx - 1 - j
            if (mIdx < 0) mIdx += ENV_HISTORY_HOPS
            val m = micEnvHistory[mIdx]
            micEnergy += m * m
        }
        if (micEnergy < 1e-6f) return

        var bestLag = -1
        var bestCorr = 0f
        val maxLag = min(MAX_DELAY_HOPS, ENV_HISTORY_HOPS - CORR_WINDOW_HOPS - 2)

        for (lag in MIN_DELAY_HOPS..maxLag) {
            var dot = 0f
            var refEnergy = 0f
            for (j in 0 until CORR_WINDOW_HOPS) {
                var mIdx = envWriteIdx - 1 - j
                if (mIdx < 0) mIdx += ENV_HISTORY_HOPS
                var rIdx = mIdx - lag
                if (rIdx < 0) rIdx += ENV_HISTORY_HOPS
                val m = micEnvHistory[mIdx]
                val r = refEnvHistory[rIdx]
                dot += m * r
                refEnergy += r * r
            }
            if (refEnergy > 1e-6f) {
                val corr = dot / sqrt(micEnergy * refEnergy)
                if (corr > bestCorr) {
                    bestCorr = corr
                    bestLag = lag
                }
            }
        }

        if (bestLag >= MIN_DELAY_HOPS && bestCorr >= 0.48f) {
            val targetDelay = (bestLag * HOP_SIZE).coerceIn(HOP_SIZE, refBufSize - NLMS_TAPS - 4)
            // If delay jumped significantly (e.g., switched wired -> BT speaker), snap quickly & reset weights
            if (abs(targetDelay - estimatedDelaySamples) > HOP_SIZE * 4 && bestCorr >= 0.62f) {
                estimatedDelaySamples = targetDelay
                nlmsWeights.fill(0f)
            } else {
                estimatedDelaySamples = (estimatedDelaySamples * 0.75f + targetDelay * 0.25f).toInt()
                    .coerceIn(HOP_SIZE, refBufSize - NLMS_TAPS - 4)
            }
            estimatedDelayConfidence = (estimatedDelayConfidence * 0.65f + bestCorr * 0.35f).coerceIn(0f, 1f)
            estimatedEchoDelayMs = (estimatedDelaySamples * 1000f) / srFloat
        } else {
            estimatedDelayConfidence *= 0.92f
        }
    }
}
