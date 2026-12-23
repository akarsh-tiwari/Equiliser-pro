package com.equiliser.dsp.audio

import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.VisualizerFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

data class AcousticFeatureSnapshot(
    val melBands: FloatArray,
    val mfcc: FloatArray,
    val spectralCentroid: Float,
    val bassToMidHighRatio: Float,
    val zeroCrossingRate: Float,
    val zcrModulation: Float,
    val rmsEnergy: Float,
    val crestFactor: Float,
    val dynamicRange: Float,
    val spectralFlux: Float,
    val featureVector32: FloatArray
)

/**
 * Lightweight, zero-allocation acoustic feature extractor for offline audio classification.
 * De-biases the active EQ / AutoEQ / bass / fidelity response prior to feature computation
 * so active presets cannot create a self-reinforcing feedback loop.
 */
class AudioFeatureExtractor {

    companion object {
        const val BIN_COUNT = 32
        const val MEL_BAND_COUNT = 16
        const val MFCC_COUNT = 8
        const val FEATURE_VECTOR_SIZE = 32

        private const val RMS_HISTORY_SIZE = 12
        private const val ZCR_HISTORY_SIZE = 8
        private const val ZCR_NOISE_DEADZONE = 0.008f
        private const val MIN_HZ = 24f
        private const val MAX_HZ = 17500f

        private val binCenterFreqs: FloatArray = computeBinCenterFreqs()
        private val melFilterbank: Array<FloatArray> = buildMelFilterbank()
        private val dctMatrix: Array<FloatArray> = buildDctMatrix()

        private fun computeBinCenterFreqs(): FloatArray {
            val lnMin = ln(MIN_HZ.toDouble())
            val lnMax = ln(MAX_HZ.toDouble())
            return FloatArray(BIN_COUNT) { idx ->
                val t = (idx + 0.5) / BIN_COUNT.toDouble()
                exp(lnMin + t * (lnMax - lnMin)).toFloat()
            }
        }

        private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)

        private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

        private fun buildMelFilterbank(): Array<FloatArray> {
            val melMin = hzToMel(MIN_HZ.toDouble())
            val melMax = hzToMel(MAX_HZ.toDouble())
            val points = DoubleArray(MEL_BAND_COUNT + 2) { i ->
                melToHz(melMin + (melMax - melMin) * i.toDouble() / (MEL_BAND_COUNT + 1).toDouble())
            }
            return Array(MEL_BAND_COUNT) { m ->
                val left = points[m]
                val center = points[m + 1]
                val right = points[m + 2]
                val weights = FloatArray(BIN_COUNT)
                var sumW = 0f
                for (b in 0 until BIN_COUNT) {
                    val f = binCenterFreqs[b].toDouble()
                    val w = when {
                        f <= left || f >= right -> 0.0
                        f <= center -> (f - left) / (center - left).coerceAtLeast(1.0)
                        else -> (right - f) / (right - center).coerceAtLeast(1.0)
                    }.toFloat()
                    weights[b] = w
                    sumW += w
                }
                if (sumW > 1e-5f) {
                    for (b in 0 until BIN_COUNT) weights[b] /= sumW
                } else {
                    val nearest = (0 until BIN_COUNT).minByOrNull { abs(binCenterFreqs[it] - center.toFloat()) } ?: 0
                    weights[nearest] = 1f
                }
                weights
            }
        }

        private fun buildDctMatrix(): Array<FloatArray> {
            val scale = sqrt(2.0 / MEL_BAND_COUNT.toDouble())
            val dcScale = sqrt(1.0 / MEL_BAND_COUNT.toDouble())
            return Array(MFCC_COUNT) { k ->
                val s = if (k == 0) dcScale else scale
                FloatArray(MEL_BAND_COUNT) { m ->
                    (s * cos(PI * k * (m + 0.5) / MEL_BAND_COUNT.toDouble())).toFloat()
                }
            }
        }
    }

    // Pre-allocated scratch buffers to avoid GC churn during playback
    private val debiasedBins = FloatArray(BIN_COUNT)
    private val melEnergies = FloatArray(MEL_BAND_COUNT)
    private val logMel = FloatArray(MEL_BAND_COUNT)
    private val prevMel = FloatArray(MEL_BAND_COUNT)
    private val mfcc = FloatArray(MFCC_COUNT)
    private val rmsHistory = FloatArray(RMS_HISTORY_SIZE)
    private val zcrHistory = FloatArray(ZCR_HISTORY_SIZE)
    private val cachedDeBiasLinear = FloatArray(BIN_COUNT) { 1f }
    private val internalFeatureVec = FloatArray(FEATURE_VECTOR_SIZE)

    private var hasPrevMel = false
    private var rmsHistIndex = 0
    private var rmsHistCount = 0
    private var zcrHistIndex = 0
    private var zcrHistCount = 0
    private var lastCurveHash = Int.MIN_VALUE

    @Synchronized
    fun reset() {
        debiasedBins.fill(0f)
        melEnergies.fill(0f)
        logMel.fill(0f)
        prevMel.fill(0f)
        mfcc.fill(0f)
        rmsHistory.fill(0f)
        zcrHistory.fill(0f)
        hasPrevMel = false
        rmsHistIndex = 0
        rmsHistCount = 0
        zcrHistIndex = 0
        zcrHistCount = 0
    }

    @Synchronized
    fun extract(
        frame: VisualizerFrame,
        activeBands: List<EqBandConfig>,
        bassBoostPercent: Float,
        dspEnabled: Boolean,
        autoEqProfileId: String? = null,
        subBassPunchPercent: Float = 0f,
        fidelityEnhancerPercent: Float = 0f,
        outVector32: FloatArray = internalFeatureVec
    ): AcousticFeatureSnapshot? {
        if (!frame.isAudioActive || frame.isUsingFallbackSynthesis || frame.spectrum.size < BIN_COUNT) {
            return null
        }

        updateDeBiasCacheIfNeeded(
            activeBands = activeBands,
            bassBoostPercent = bassBoostPercent,
            dspEnabled = dspEnabled,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent
        )

        val bins = frame.spectrum
        var rawPeak = 0f
        var linearSum = 0f
        var weightedFreqSum = 0f
        var spectralSecondMoment = 0f

        for (b in 0 until BIN_COUNT) {
            val v = bins[b].coerceIn(0f, 1f)
            if (v > rawPeak) rawPeak = v
            val tilt = 1.0f + (b.toFloat() / BIN_COUNT.toFloat()) * 0.85f
            val lin = ((10.0.pow((v * 2.1).coerceIn(0.0, 2.2)).toFloat() - 1.0f).coerceAtLeast(0f)) / tilt
            val debiased = (lin / cachedDeBiasLinear[b]).coerceAtLeast(0f)
            debiasedBins[b] = debiased
            linearSum += debiased
            val normBinPos = (b + 0.5f) / BIN_COUNT.toFloat()
            weightedFreqSum += debiased * normBinPos
            spectralSecondMoment += debiased * normBinPos * normBinPos
        }

        if (rawPeak < 0.04f || linearSum < 0.02f) {
            return null
        }

        // 1) 16-band Log-Mel energy normalized into [0, 1]
        var maxLogMel = 0.001f
        var spectralFluxRaw = 0f
        for (m in 0 until MEL_BAND_COUNT) {
            val weights = melFilterbank[m]
            var energy = 0f
            for (b in 0 until BIN_COUNT) {
                energy += debiasedBins[b] * weights[b]
            }
            val sqrtE = sqrt(energy.coerceAtLeast(0f))
            melEnergies[m] = sqrtE
            val lm = ln(1f + sqrtE * 1.35f)
            logMel[m] = lm
            if (lm > maxLogMel) maxLogMel = lm
        }
        val invMaxMel = 1f / maxLogMel.coerceAtLeast(0.05f)
        for (m in 0 until MEL_BAND_COUNT) {
            val normMel = (logMel[m] * invMaxMel).coerceIn(0f, 1f)
            logMel[m] = normMel
            if (hasPrevMel) {
                val diff = normMel - prevMel[m]
                if (diff > 0f) spectralFluxRaw += diff
            }
            prevMel[m] = normMel
        }
        val spectralFlux = if (hasPrevMel) (spectralFluxRaw / 2.2f).coerceIn(0f, 1f) else 0.30f
        hasPrevMel = true

        // 2) 8-coefficient DCT-II MFCC approximation scaled cleanly into [-1, 1]
        for (k in 0 until MFCC_COUNT) {
            val row = dctMatrix[k]
            var sum = 0f
            for (m in 0 until MEL_BAND_COUNT) {
                sum += row[m] * logMel[m]
            }
            val scale = if (k == 0) 0.28f else 0.75f
            mfcc[k] = (sum * scale).coerceIn(-1f, 1f)
        }

        // 3) Spectral Centroid [0, 1]
        val spectralCentroid = (weightedFreqSum / linearSum).coerceIn(0f, 1f)

        // 4) Bass-to-Mid/High Energy Ratio mapped via r / (1 + r) into [0, 1]
        var bassEnergy = 0f
        var midHighEnergy = 0f
        for (b in 0..8) bassEnergy += sqrt(debiasedBins[b].coerceAtLeast(0f))
        for (b in 9 until BIN_COUNT) midHighEnergy += sqrt(debiasedBins[b].coerceAtLeast(0f))
        val bassRatioRaw = bassEnergy / (midHighEnergy + 1e-4f)
        val bassToMidHighRatio = (bassRatioRaw / (1f + bassRatioRaw)).coerceIn(0f, 1f)

        // 5) RMS Energy & Crest Factor
        val wave = frame.waveform
        var waveEnergySum = 0f
        var wavePeak = 0f
        var waveMean = 0f
        if (wave.isNotEmpty()) {
            for (sample in wave) {
                waveMean += sample
            }
            waveMean /= wave.size.toFloat()
            for (sample in wave) {
                val centered = sample - waveMean
                val absC = abs(centered)
                if (absC > wavePeak) wavePeak = absC
                waveEnergySum += centered * centered
            }
        }
        val waveRms = if (wave.isNotEmpty()) sqrt(waveEnergySum / wave.size.toFloat()) else 0f
        val rmsEnergy = max(frame.overallRms, max(waveRms, rawPeak * 0.50f)).coerceIn(0f, 1f)

        val crestFactor = if (wavePeak > 0.02f && waveRms > 0.005f) {
            (((wavePeak / waveRms) - 1.2f) / 2.8f).coerceIn(0f, 1f)
        } else {
            (((rawPeak / (rmsEnergy + 0.08f)) - 1.0f) / 2.0f).coerceIn(0f, 1f)
        }

        // 6) Zero-Crossing Rate (DC-centered waveform with deadzone, Parseval fallback if wave absent)
        val zcr = if (wave.size >= 8 && waveRms > 0.01f) {
            var crossings = 0
            var prevSign = 0
            for (sample in wave) {
                val centered = sample - waveMean
                val sign = when {
                    centered > ZCR_NOISE_DEADZONE -> 1
                    centered < -ZCR_NOISE_DEADZONE -> -1
                    else -> prevSign
                }
                if (prevSign != 0 && sign != 0 && sign != prevSign) {
                    crossings++
                }
                if (sign != 0) prevSign = sign
            }
            ((crossings.toFloat() / (wave.size - 1).toFloat()) * 1.45f).coerceIn(0f, 1f)
        } else {
            sqrt((spectralSecondMoment / linearSum).coerceIn(0f, 1f)).coerceIn(0f, 1f)
        }

        // 7) Rolling ZCR Modulation (speech syllabic modulation indicator)
        zcrHistory[zcrHistIndex] = zcr
        zcrHistIndex = (zcrHistIndex + 1) % ZCR_HISTORY_SIZE
        if (zcrHistCount < ZCR_HISTORY_SIZE) zcrHistCount++
        var zcrMean = 0f
        for (i in 0 until zcrHistCount) zcrMean += zcrHistory[i]
        zcrMean /= zcrHistCount.coerceAtLeast(1).toFloat()
        var zcrVar = 0f
        for (i in 0 until zcrHistCount) {
            val d = zcrHistory[i] - zcrMean
            zcrVar += d * d
        }
        val zcrStd = sqrt(zcrVar / zcrHistCount.coerceAtLeast(1).toFloat())
        val vocalArch = ((logMel[5] + logMel[6] + logMel[7] + logMel[8]) * 0.25f -
            (logMel[0] + logMel[1]) * 0.5f).coerceIn(0f, 1f)
        val zcrModulation = (zcrStd * 4.2f + vocalArch * 0.55f).coerceIn(0f, 1f)

        // 8) Rolling Dynamic Range (maxRMS - minRMS over recent frames)
        rmsHistory[rmsHistIndex] = rmsEnergy
        rmsHistIndex = (rmsHistIndex + 1) % RMS_HISTORY_SIZE
        if (rmsHistCount < RMS_HISTORY_SIZE) rmsHistCount++
        var minRms = Float.MAX_VALUE
        var maxRms = 0f
        for (i in 0 until rmsHistCount) {
            val r = rmsHistory[i]
            if (r < minRms) minRms = r
            if (r > maxRms) maxRms = r
        }
        val dynamicRange = if (rmsHistCount >= 2) {
            (((maxRms - minRms) * 2.2f) + crestFactor * 0.35f).coerceIn(0f, 1f)
        } else {
            crestFactor
        }

        // Write normalized 32-element feature vector matching equiliser_audio_ai_v103.tflite
        for (m in 0 until MEL_BAND_COUNT) outVector32[m] = logMel[m]
        for (k in 0 until MFCC_COUNT) outVector32[MEL_BAND_COUNT + k] = mfcc[k]
        outVector32[24] = spectralCentroid
        outVector32[25] = bassToMidHighRatio
        outVector32[26] = zcr
        outVector32[27] = zcrModulation
        outVector32[28] = rmsEnergy
        outVector32[29] = crestFactor
        outVector32[30] = dynamicRange
        outVector32[31] = spectralFlux

        return AcousticFeatureSnapshot(
            melBands = logMel,
            mfcc = mfcc,
            spectralCentroid = spectralCentroid,
            bassToMidHighRatio = bassToMidHighRatio,
            zeroCrossingRate = zcr,
            zcrModulation = zcrModulation,
            rmsEnergy = rmsEnergy,
            crestFactor = crestFactor,
            dynamicRange = dynamicRange,
            spectralFlux = spectralFlux,
            featureVector32 = outVector32
        )
    }

    private fun updateDeBiasCacheIfNeeded(
        activeBands: List<EqBandConfig>,
        bassBoostPercent: Float,
        dspEnabled: Boolean,
        autoEqProfileId: String?,
        subBassPunchPercent: Float,
        fidelityEnhancerPercent: Float
    ) {
        if (!dspEnabled) {
            if (lastCurveHash != 0) {
                cachedDeBiasLinear.fill(1f)
                lastCurveHash = 0
            }
            return
        }
        var h = 17
        h = 31 * h + bassBoostPercent.toInt()
        h = 31 * h + subBassPunchPercent.toInt()
        h = 31 * h + fidelityEnhancerPercent.toInt()
        h = 31 * h + (autoEqProfileId?.hashCode() ?: 0)
        for (i in 0 until min(activeBands.size, 10)) {
            val b = activeBands[i]
            h = 31 * h + if (b.enabled) (b.gainDb * 10f).toInt() else -999
        }
        if (h == lastCurveHash) return
        lastCurveHash = h

        val dbResp = BiquadMath.evaluateCompositeResponse(
            sampleFrequencies = binCenterFreqs,
            bands = activeBands,
            bassBoostPercent = bassBoostPercent,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent
        )
        for (b in 0 until BIN_COUNT) {
            val attenuatedDb = (dbResp[b] * 0.72f).coerceIn(-12f, 14f)
            cachedDeBiasLinear[b] = 10.0.pow((attenuatedDb / 20.0)).toFloat().coerceAtLeast(0.25f)
        }
    }
}
