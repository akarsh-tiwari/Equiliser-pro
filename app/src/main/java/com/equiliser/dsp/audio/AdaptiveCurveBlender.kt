package com.equiliser.dsp.audio

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.preset.BuiltInPresets
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.tanh

data class BlendedAdaptiveCurve(
    val dominantPresetId: String,
    val bands: List<EqBandConfig>,
    val bassBoostPercent: Float,
    val virtualizerPercent: Float,
    val subBassPunchPercent: Float,
    val fidelityEnhancerPercent: Float,
    val headroomPreampCompensationDb: Float,
    val blendSummaryLabel: String
)

/**
 * Confidence-weighted multi-preset curve morphing engine with anti-clipping
 * soft-knee clamping and bass-heavy headroom preamp compensation.
 */
class AdaptiveCurveBlender {

    fun blend(
        blendWeights: List<PresetBlendWeight>,
        allPresets: List<EqPreset>,
        personalizationBandOffsets: FloatArray? = null,
        personalizationBassDelta: Float = 0f,
        personalizationVirtDelta: Float = 0f,
        realtimeMicroOffsets: FloatArray? = null
    ): BlendedAdaptiveCurve {
        val valid = ArrayList<Pair<EqPreset, Float>>(blendWeights.size)
        var weightSum = 0f
        for (bw in blendWeights) {
            if (bw.weight <= 0.01f) continue
            val preset = allPresets.firstOrNull { it.id == bw.presetId }
                ?: BuiltInPresets.findById(bw.presetId)
                ?: continue
            valid.add(preset to bw.weight)
            weightSum += bw.weight
        }

        if (valid.isEmpty() || weightSum <= 0.001f) {
            val fallback = BuiltInPresets.findById("bollywood_hindi_vocals") ?: BuiltInPresets.ALL.first()
            return BlendedAdaptiveCurve(
                dominantPresetId = fallback.id,
                bands = fallback.bands.map { it.clamped() },
                bassBoostPercent = fallback.bassBoostPercent,
                virtualizerPercent = fallback.virtualizerPercent,
                subBassPunchPercent = fallback.subBassPunchPercent,
                fidelityEnhancerPercent = fallback.fidelityEnhancerPercent,
                headroomPreampCompensationDb = 0f,
                blendSummaryLabel = BuiltInPresets.shortDisplayName(fallback, maxChars = 16)
            )
        }

        val invSum = 1f / weightSum
        val blendedGains = FloatArray(10)
        val blendedQs = FloatArray(10)
        var blendedBass = 0f
        var blendedVirt = 0f
        var blendedPunch = 0f
        var blendedFidelity = 0f

        for ((preset, rawW) in valid) {
            val w = rawW * invSum
            for (i in 0 until 10) {
                val b = preset.bands.getOrNull(i)
                blendedGains[i] += (b?.gainDb ?: 0f) * w
                blendedQs[i] += (b?.qFactor ?: DspConstants.DEFAULT_Q_FACTOR) * w
            }
            blendedBass += preset.bassBoostPercent * w
            blendedVirt += preset.virtualizerPercent * w
            blendedPunch += preset.subBassPunchPercent * w
            blendedFidelity += preset.fidelityEnhancerPercent * w
        }

        // Apply personalized EMA offsets + subtle real-time dynamic micro-offsets
        for (i in 0 until 10) {
            val pers = personalizationBandOffsets?.getOrNull(i)?.takeIf { it.isFinite() } ?: 0f
            val micro = (realtimeMicroOffsets?.getOrNull(i)?.takeIf { it.isFinite() } ?: 0f).coerceIn(-1.5f, 1.8f)
            val raw = blendedGains[i] + pers + micro
            // Anti-clipping soft-knee clamp above +9.0 dB so stacked curves never distort
            val kneeClamped = if (raw > 9.0f) {
                9.0f + 2.0f * tanh(((raw - 9.0f) / 2.5f).toDouble()).toFloat()
            } else {
                raw
            }
            blendedGains[i] = kneeClamped.coerceIn(DspConstants.MIN_BAND_GAIN_DB, 11.0f)
        }

        val finalBass = (blendedBass + personalizationBassDelta).coerceIn(0f, 100f)
        val finalVirt = (blendedVirt + personalizationVirtDelta).coerceIn(0f, 100f)
        val finalPunch = blendedPunch.coerceIn(0f, 100f)
        val finalFidelity = blendedFidelity.coerceIn(0f, 100f)

        // Sub-bass overload protection when 31 Hz + 62 Hz + Bass Boost stack simultaneously
        val subStackDb = max(blendedGains[0], blendedGains[1]) + (finalBass / 100f) * 4.5f + (finalPunch / 100f) * 2.2f
        if (subStackDb > 10.5f) {
            val subTrim = ((subStackDb - 10.5f) * 0.45f).coerceAtMost(2.5f)
            blendedGains[0] = (blendedGains[0] - subTrim).coerceIn(DspConstants.MIN_BAND_GAIN_DB, 11.0f)
            blendedGains[1] = (blendedGains[1] - subTrim * 0.75f).coerceIn(DspConstants.MIN_BAND_GAIN_DB, 11.0f)
        }

        // Compute headroom preamp compensation for bass-heavy blended curves
        val maxBandPos = blendedGains.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        val bassLoad = (blendedGains[0].coerceAtLeast(0f) * 0.35f + blendedGains[1].coerceAtLeast(0f) * 0.35f) +
            (finalBass / 100f) * 3.8f + (finalPunch / 100f) * 1.8f
        val excessLoad = max(maxBandPos - 4.5f, bassLoad - 4.0f).coerceAtLeast(0f)
        val headroomCompDb = if (excessLoad > 0.2f) {
            -(excessLoad * 0.36f).coerceIn(0f, 3.5f)
        } else {
            0f
        }

        val finalBands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, freq ->
            EqBandConfig(
                index = idx,
                frequencyHz = freq,
                gainDb = ((blendedGains[idx] * 10f).roundToInt()) / 10f,
                qFactor = blendedQs[idx].coerceIn(DspConstants.MIN_Q_FACTOR, DspConstants.MAX_Q_FACTOR),
                enabled = true
            ).clamped()
        }

        val sorted = valid.sortedByDescending { it.second }
        val dominant = sorted.first().first
        val summary = if (sorted.size >= 2 && sorted[1].second * invSum >= 0.16f) {
            val p1 = (sorted[0].second * invSum * 100f).roundToInt()
            val p2 = (sorted[1].second * invSum * 100f).roundToInt()
            "${p1}% ${BuiltInPresets.shortDisplayName(sorted[0].first, 10)} + ${p2}% ${BuiltInPresets.shortDisplayName(sorted[1].first, 10)}"
        } else {
            BuiltInPresets.shortDisplayName(dominant, 16)
        }

        return BlendedAdaptiveCurve(
            dominantPresetId = dominant.id,
            bands = finalBands,
            bassBoostPercent = finalBass,
            virtualizerPercent = finalVirt,
            subBassPunchPercent = finalPunch,
            fidelityEnhancerPercent = finalFidelity,
            headroomPreampCompensationDb = ((headroomCompDb * 10f).roundToInt()) / 10f,
            blendSummaryLabel = summary
        )
    }
}
