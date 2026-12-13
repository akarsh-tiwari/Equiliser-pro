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
}

class AutoPresetStabilityDebouncer(
    private val stabilityDurationMs: Long = DspTuning.AUTO_PRESET_STABILITY_MS
) {
    private var candidateId: String? = null
    private var candidateSinceMs: Long = 0L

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
