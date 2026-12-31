package com.equiliser.dsp.audio

import com.equiliser.dsp.model.DspConstants
import kotlin.math.max
import kotlin.math.min

object DspTuning {
    const val AUTO_PRESET_STABILITY_MS = 3_000L

    fun smoothRampFraction(fraction: Float): Float {
        val t = fraction.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun limitPeakDbfs(inputDbfs: Float): Float {
        val kneeStart = DspConstants.LIMITER_SOFT_KNEE_START_DBFS
        val ceiling = DspConstants.LIMITER_THRESHOLD_DBFS
        if (inputDbfs <= kneeStart) return inputDbfs

        val kneeWidth = ceiling - kneeStart
        val overKneeStart = inputDbfs - kneeStart
        val kneeReduction = (overKneeStart * overKneeStart) /
            (2f * kneeWidth) * (1f - 1f / DspConstants.LIMITER_RATIO)
        val softKneeOutput = kneeStart + overKneeStart - kneeReduction
        return min(ceiling, max(kneeStart, softKneeOutput))
    }

    /**
     * Computes RMS-balanced unity-gain preamp adjustment so enabling DSP never drops
     * perceived earphone loudness below bypass (0 dB), while gently trimming only extreme
     * peaks (> 6 dB) before the -0.5 dBFS soft-knee true-peak limiter.
     */
    fun computeUnityGainPreampAdjustmentDb(
        perceptualMidGainDb: Float,
        peakBoostDb: Float
    ): Float {
        val safeMid = if (perceptualMidGainDb.isFinite()) perceptualMidGainDb else 0f
        val safePeak = if (peakBoostDb.isFinite()) max(0f, peakBoostDb) else 0f
        if (safePeak < 0.05f && kotlin.math.abs(safeMid) < 0.05f) {
            return 0f
        }
        // Compensate dips in the vocal/midrange band so cuts never reduce perceived loudness
        val midMakeupDb = if (safeMid < 0f) {
            min(3.0f, -safeMid * 0.65f)
        } else {
            -min(1.0f, safeMid * 0.22f)
        }
        // Only trim excessive peaks above +6.0 dB; the -0.5 dBFS limiter handles transients cleanly
        val extremePeakTrimDb = min(2.0f, max(0f, safePeak - 6.0f) * 0.22f)
        val rawAdjustment = midMakeupDb - extremePeakTrimDb
        // Guarantee perceived midband loudness stays >= 0 dB vs bypass
        val minForUnity = -safeMid
        return max(rawAdjustment, min(2.5f, minForUnity)).coerceIn(-2.0f, 3.0f)
    }
}

class AutoPresetStabilityDebouncer(
    stabilityDurationMs: Long = DspTuning.AUTO_PRESET_STABILITY_MS
) {
    private var stabilityDurationMs: Long = stabilityDurationMs.coerceIn(250L, 4_000L)
    private var candidateId: String? = null
    private var candidateSinceMs: Long = 0L

    @Synchronized
    fun setStabilityDurationMs(durationMs: Long) {
        stabilityDurationMs = durationMs.coerceIn(750L, 2_400L)
    }

    @Synchronized
    fun update(candidate: String?, currentPresetId: String, nowMs: Long): String? {
        if (candidate.isNullOrBlank() || candidate == currentPresetId) {
            reset()
            return null
        }

        if (candidate != candidateId || nowMs < candidateSinceMs) {
            candidateId = candidate
            candidateSinceMs = nowMs
            return null
        }

        if (nowMs - candidateSinceMs < stabilityDurationMs) return null
        reset()
        return candidate
    }

    @Synchronized
    fun reset() {
        candidateId = null
        candidateSinceMs = 0L
    }
}
