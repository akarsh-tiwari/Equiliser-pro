package com.equiliser.dsp.audio.dsp.dynamics

import android.media.audiofx.DynamicsProcessing
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.PersistedDspConfig
import kotlin.math.log10
import kotlin.math.max

object DynamicsStageProcessor {

    val DEFAULT_MBC_CUTOFFS_HZ = floatArrayOf(120f, 650f, 3200f, 20000f)

    fun buildStudioMbc(
        config: PersistedDspConfig,
        isCallVoice: Boolean,
        mbcBoostDb: Float = 0f,
        cutoffsHz: FloatArray = DEFAULT_MBC_CUTOFFS_HZ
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
                cutoffsHz[i],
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

    fun buildVolumeGuardLimiter(
        config: PersistedDspConfig,
        isCallVoice: Boolean,
        safeBoostDb: Float,
        powerModeModifier: com.equiliser.dsp.audio.power.PowerModeDspModifier? = null
    ): DynamicsProcessing.Limiter {
        val usePowerLimiter = !isCallVoice && powerModeModifier?.overrideLimiterThresholdDbfs != null
        val enabled = config.limiterEnabled || isCallVoice || safeBoostDb > 0.05f || usePowerLimiter
        val attackMs = if (usePowerLimiter) {
            powerModeModifier?.overrideLimiterAttackMs ?: DspConstants.LIMITER_ATTACK_MS
        } else {
            DspConstants.LIMITER_ATTACK_MS
        }
        val releaseMs = if (usePowerLimiter) {
            powerModeModifier?.overrideLimiterReleaseMs ?: DspConstants.LIMITER_RELEASE_MS
        } else {
            DspConstants.LIMITER_RELEASE_MS
        }
        val ratio = if (usePowerLimiter) {
            powerModeModifier?.overrideLimiterRatio ?: DspConstants.LIMITER_RATIO
        } else {
            DspConstants.LIMITER_RATIO
        }
        val thresholdDbfs = if (usePowerLimiter) {
            powerModeModifier?.overrideLimiterThresholdDbfs ?: DspConstants.LIMITER_THRESHOLD_DBFS
        } else {
            DspConstants.LIMITER_THRESHOLD_DBFS
        }
        return DynamicsProcessing.Limiter(
            true,
            enabled,
            0,
            attackMs,
            releaseMs,
            ratio,
            thresholdDbfs,
            0.0f
        )
    }

    /**
     * Computes live Volume Guard / Compressor Gain Reduction in negative dB (e.g. -2.4 dB).
     */
    fun computeGainReductionDb(
        inputPeakLinear: Float,
        config: PersistedDspConfig,
        isCallVoice: Boolean
    ): Float {
        if (!config.dspEnabled || inputPeakLinear <= 1e-5f) return 0f
        val safePeak = inputPeakLinear.coerceIn(1e-5f, 4.0f)
        val rawPeakDbfs = 20f * log10(safePeak)
        val boostedPeakDbfs = rawPeakDbfs + config.volumeBoostDb.coerceAtLeast(0f) +
            max(0f, config.preampDb)

        var totalGrDb = 0f

        // Multi-band compressor stage GR
        val mbcActive = isCallVoice || config.mbcEnabled || config.nightModeEnabled
        if (mbcActive) {
            val threshold = when {
                config.nightModeEnabled && !isCallVoice -> -20.0f
                isCallVoice -> -15.0f
                else -> -6.0f
            }
            val ratio = when {
                config.nightModeEnabled && !isCallVoice -> 3.8f
                isCallVoice -> 2.2f
                else -> 1.55f
            }
            val overshoot = boostedPeakDbfs - threshold
            if (overshoot > 0f) {
                totalGrDb -= overshoot * (1f - 1f / ratio)
            }
        }

        // Volume Guard Brickwall Limiter GR (-0.5 dBFS ceiling)
        if (config.limiterEnabled || isCallVoice || config.volumeBoostDb > 0.05f) {
            val postMbcDbfs = boostedPeakDbfs + totalGrDb
            val limiterOvershoot = postMbcDbfs - DspConstants.LIMITER_THRESHOLD_DBFS
            if (limiterOvershoot > 0f) {
                totalGrDb -= limiterOvershoot * (1f - 1f / DspConstants.LIMITER_RATIO)
            }
        }

        return totalGrDb.coerceIn(-24.0f, 0.0f)
    }
}
