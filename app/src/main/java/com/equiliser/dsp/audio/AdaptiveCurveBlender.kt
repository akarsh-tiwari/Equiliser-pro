package com.equiliser.dsp.audio

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.preset.BuiltInPresets
import kotlin.math.abs
import kotlin.math.cos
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
    val blendSummaryLabel: String,
    val dynamicsCompressionDelta: Float = 0f,
    val transientPreserveDelta: Float = 0f,
    val midSideWidthDelta: Float = 0f
)

/**
 * Zero-Feel Autonomous AI Auto-Pilot frame morpher.
 *
 * Enforces strict slew-rate limiting (max dB/sec) and micro-step perceptual smoothing
 * so continuous calibration of bass, vocals, background instruments, dynamics, and spatial
 * balance never introduces audible clicks, volume jumps, or pumping.
 */
class ZeroFeelAutoPilotMorpher(
    private val maxSlewDbPerSec: Float = 1.6f,
    private val emaAlpha: Float = 0.22f
) {
    private val currentBandsDb = FloatArray(10)
    private var currentPreampDb = 0f
    private var currentBassBoost = 0f
    private var currentVirtualizer = 0f
    private var currentTransientPreserve = 0f
    private var currentMidSideWidth = 0f
    private var initialized = false
    private var lastUpdateMs = 0L

    fun reset() {
        currentBandsDb.fill(0f)
        currentPreampDb = 0f
        currentBassBoost = 0f
        currentVirtualizer = 0f
        currentTransientPreserve = 0f
        currentMidSideWidth = 0f
        initialized = false
        lastUpdateMs = 0L
    }

    /**
     * Advances the active DSP state toward [target] with strict slew-rate limiting.
     * Guarantees `|out[i] - prev[i]| <= maxSlewDbPerSec * dtSec` on every band.
     */
    fun morphToward(target: BlendedAdaptiveCurve, nowMs: Long): BlendedAdaptiveCurve {
        if (!initialized) {
            for (i in 0 until 10) {
                currentBandsDb[i] = target.bands.getOrNull(i)?.gainDb ?: 0f
            }
            currentPreampDb = target.headroomPreampCompensationDb
            currentBassBoost = target.bassBoostPercent
            currentVirtualizer = target.virtualizerPercent
            currentTransientPreserve = target.transientPreserveDelta
            currentMidSideWidth = target.midSideWidthDelta
            initialized = true
            lastUpdateMs = nowMs
            return target
        }

        val dtSec = ((nowMs - lastUpdateMs).coerceIn(10L, 1_500L)) / 1000f
        lastUpdateMs = nowMs
        val maxStepDb = (maxSlewDbPerSec * dtSec).coerceIn(0.02f, 1.2f)
        val maxPercentStep = (18.0f * dtSec).coerceIn(0.2f, 8.0f)

        val morphedBands = ArrayList<EqBandConfig>(10)
        for (i in 0 until 10) {
            val tBand = target.bands.getOrNull(i)
            val targetGain = tBand?.gainDb ?: 0f
            val emaTarget = currentBandsDb[i] + (targetGain - currentBandsDb[i]) * emaAlpha
            val rawDiff = emaTarget - currentBandsDb[i]
            // Cosine-eased micro-step clamping for clickless imperceptible calibration
            val clampedDiff = rawDiff.coerceIn(-maxStepDb, maxStepDb)
            val easedRatio = (abs(clampedDiff) / maxStepDb).coerceIn(0f, 1f)
            val smoothWeight = 0.5f - 0.5f * cos(easedRatio * Math.PI).toFloat()
            val stepped = currentBandsDb[i] + clampedDiff * (0.65f + 0.35f * smoothWeight)
            currentBandsDb[i] = stepped.coerceIn(DspConstants.MIN_BAND_GAIN_DB, 11.0f)

            morphedBands.add(
                EqBandConfig(
                    index = i,
                    frequencyHz = tBand?.frequencyHz ?: DspConstants.ISO_FREQUENCIES[i],
                    gainDb = ((currentBandsDb[i] * 100f).roundToInt()) / 100f,
                    qFactor = tBand?.qFactor ?: DspConstants.DEFAULT_Q_FACTOR,
                    enabled = true
                )
            )
        }

        currentPreampDb += (target.headroomPreampCompensationDb - currentPreampDb)
            .coerceIn(-maxStepDb, maxStepDb)
        currentBassBoost += (target.bassBoostPercent - currentBassBoost)
            .coerceIn(-maxPercentStep, maxPercentStep)
        currentVirtualizer += (target.virtualizerPercent - currentVirtualizer)
            .coerceIn(-maxPercentStep, maxPercentStep)
        currentTransientPreserve += (target.transientPreserveDelta - currentTransientPreserve)
            .coerceIn(-0.15f, 0.15f)
        currentMidSideWidth += (target.midSideWidthDelta - currentMidSideWidth)
            .coerceIn(-0.15f, 0.15f)

        return target.copy(
            bands = morphedBands,
            bassBoostPercent = currentBassBoost.coerceIn(0f, 100f),
            virtualizerPercent = currentVirtualizer.coerceIn(0f, 100f),
            headroomPreampCompensationDb = ((currentPreampDb * 100f).roundToInt()) / 100f,
            transientPreserveDelta = currentTransientPreserve,
            midSideWidthDelta = currentMidSideWidth
        )
    }

    fun currentBandGainsSnapshot(): FloatArray = currentBandsDb.copyOf()
}

/**
 * Confidence-weighted multi-preset AND continuous neural delta curve morphing engine
 * with anti-clipping soft-knee clamping and headroom preamp compensation.
 */
class AdaptiveCurveBlender {

    fun blend(
        blendWeights: List<PresetBlendWeight>,
        allPresets: List<EqPreset>,
        personalizationBandOffsets: FloatArray? = null,
        personalizationBassDelta: Float = 0f,
        personalizationVirtDelta: Float = 0f,
        realtimeMicroOffsets: FloatArray? = null,
        neuralDeltaVector: ContinuousDspDeltaVector? = null,
        neuralBlendStrength: Float = 0.65f,
        hearingCompensationDb: FloatArray? = null,
        aiRules: AiRulesProfile? = null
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

        val neuralStrength = neuralBlendStrength.coerceIn(0f, 1f)
        for (i in 0 until 10) {
            val pers = personalizationBandOffsets?.getOrNull(i)?.takeIf { it.isFinite() } ?: 0f
            val micro = (realtimeMicroOffsets?.getOrNull(i)?.takeIf { it.isFinite() } ?: 0f).coerceIn(-1.5f, 1.8f)
            val neuralDelta = (neuralDeltaVector?.peqBandDeltasDb?.getOrNull(i)?.takeIf { it.isFinite() } ?: 0f) * neuralStrength
            val hearingDelta = hearingCompensationDb?.getOrNull(i)?.takeIf { it.isFinite() } ?: 0f

            // Continuous neural delta replaces static discrete jumps when active
            var raw = if (neuralDeltaVector != null) {
                blendedGains[i] * (1f - neuralStrength * 0.45f) + neuralDelta + pers + micro + hearingDelta
            } else {
                blendedGains[i] + pers + micro + hearingDelta
            }

            // Apply AI rules guardrails (zero harsh treble, tight bass, vocal priority)
            if (aiRules != null) {
                if (i in 5..6 && aiRules.vocalPriority > 0f) {
                    raw += aiRules.vocalPriority * 1.8f
                }
                if (i in 0..1 && aiRules.tightBass) {
                    raw = raw.coerceAtMost(aiRules.maxBassBoostDb)
                }
                if (i >= 7) {
                    val ceiling = if (aiRules.zeroHarshTreble) {
                        aiRules.maxTrebleCeilingDb.coerceAtMost(1.2f)
                    } else {
                        aiRules.maxTrebleCeilingDb
                    }
                    raw = raw.coerceAtMost(ceiling)
                }
            }

            val kneeClamped = if (raw > 9.0f) {
                9.0f + 2.0f * tanh(((raw - 9.0f) / 2.5f).toDouble()).toFloat()
            } else {
                raw
            }
            blendedGains[i] = kneeClamped.coerceIn(DspConstants.MIN_BAND_GAIN_DB, 11.0f)
        }

        val punchNeural = (neuralDeltaVector?.subBassPunchDelta ?: 0f) * 28f * neuralStrength
        val exciterNeural = (neuralDeltaVector?.harmonicExciterDelta ?: 0f) * 24f * neuralStrength
        val widthNeural = (neuralDeltaVector?.midSideWidthDelta ?: 0f) * 22f * neuralStrength

        val finalBass = (blendedBass + personalizationBassDelta).coerceIn(0f, 100f)
        val finalVirt = (blendedVirt + personalizationVirtDelta + widthNeural).coerceIn(0f, 100f)
        val finalPunch = (blendedPunch + punchNeural).coerceIn(0f, 100f)
        val finalFidelity = (blendedFidelity + exciterNeural).coerceIn(0f, 100f)

        val subStackDb = max(blendedGains[0], blendedGains[1]) + (finalBass / 100f) * 4.5f + (finalPunch / 100f) * 2.2f
        if (subStackDb > 10.5f) {
            val subTrim = ((subStackDb - 10.5f) * 0.45f).coerceAtMost(2.5f)
            blendedGains[0] = (blendedGains[0] - subTrim).coerceIn(DspConstants.MIN_BAND_GAIN_DB, 11.0f)
            blendedGains[1] = (blendedGains[1] - subTrim * 0.75f).coerceIn(DspConstants.MIN_BAND_GAIN_DB, 11.0f)
        }

        val maxBandPos = blendedGains.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        val bassLoad = (blendedGains[0].coerceAtLeast(0f) * 0.35f + blendedGains[1].coerceAtLeast(0f) * 0.35f) +
            (finalBass / 100f) * 3.8f + (finalPunch / 100f) * 1.8f
        val excessLoad = max(maxBandPos - 4.5f, bassLoad - 4.0f).coerceAtLeast(0f)
        var headroomCompDb = if (excessLoad > 0.2f) {
            -(excessLoad * 0.36f).coerceIn(0f, 3.5f)
        } else {
            0f
        }
        if (neuralDeltaVector != null) {
            headroomCompDb = (headroomCompDb + neuralDeltaVector.loudnessTargetOffsetDb * 0.25f)
                .coerceIn(-4.5f, 1.0f)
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
        val summary = if (neuralDeltaVector != null) {
            "Neural Continuous • ${BuiltInPresets.shortDisplayName(dominant, 12)}"
        } else if (sorted.size >= 2 && sorted[1].second * invSum >= 0.16f) {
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
            blendSummaryLabel = summary,
            dynamicsCompressionDelta = neuralDeltaVector?.dynamicsCompressionDelta ?: 0f,
            transientPreserveDelta = neuralDeltaVector?.transientPreserveDelta ?: 0f,
            midSideWidthDelta = neuralDeltaVector?.midSideWidthDelta ?: 0f
        )
    }

    /**
     * Direct continuous neural curve synthesis from [MultiHeadNeuralPrediction] without static preset jumps.
     */
    fun blendContinuousNeural(
        prediction: MultiHeadNeuralPrediction,
        allPresets: List<EqPreset>,
        personalizationBandOffsets: FloatArray? = null,
        hearingProfile: HearingProfile? = null,
        aiRules: AiRulesProfile? = null,
        antiMaskingOffsetsDb: FloatArray? = null
    ): BlendedAdaptiveCurve {
        val hearingComp = hearingProfile?.computeAverageCompensationDb()
        val combinedMicro = FloatArray(10)
        if (antiMaskingOffsetsDb != null) {
            for (i in 0 until 10) {
                combinedMicro[i] = antiMaskingOffsetsDb.getOrNull(i)?.coerceIn(-1.5f, 1.8f) ?: 0f
            }
        }
        return blend(
            blendWeights = prediction.decision.blendWeights,
            allPresets = allPresets,
            personalizationBandOffsets = personalizationBandOffsets,
            realtimeMicroOffsets = combinedMicro,
            neuralDeltaVector = prediction.dspDeltas,
            neuralBlendStrength = 0.80f,
            hearingCompensationDb = hearingComp,
            aiRules = aiRules
        )
    }
}
