package com.equiliser.dsp.audio

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqFilterType
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.preset.AutoEqDatabase
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * RBJ Audio-EQ-Cookbook biquad transfer-function evaluator for parametric EQ,
 * series AutoEQ headphone calibration, harmonic/sub-bass contours, DynamicsProcessing
 * Pre/Post band synthesis, and anti-clipping headroom calculation.
 */
object BiquadMath {

    private const val SAMPLE_RATE = 48000.0
    private const val SUB_BASS_SHELF_FREQ_HZ = 85.0
    private const val SUB_BASS_SHELF_SLOPE = 0.85
    private const val MAX_BASS_SHELF_DB = 7.5

    private data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a0: Double,
        val a1: Double,
        val a2: Double
    ) {
        fun magnitudeDbAt(freqHz: Double): Double {
            val w = 2.0 * PI * freqHz.coerceIn(10.0, SAMPLE_RATE * 0.49) / SAMPLE_RATE
            val cosW = cos(w)
            val sinW = sin(w)
            val cos2W = cos(2.0 * w)
            val sin2W = sin(2.0 * w)

            val numRe = b0 + b1 * cosW + b2 * cos2W
            val numIm = -(b1 * sinW + b2 * sin2W)
            val denRe = a0 + a1 * cosW + a2 * cos2W
            val denIm = -(a1 * sinW + a2 * sin2W)

            val denSq = (denRe * denRe + denIm * denIm).coerceAtLeast(1e-18)
            val magSq = ((numRe * numRe + numIm * numIm) / denSq).coerceAtLeast(1e-18)
            return 10.0 * log10(magSq)
        }
    }

    private fun peakingCoeffs(freqHz: Double, gainDb: Double, qFactor: Double): BiquadCoeffs? {
        if (abs(gainDb) < 0.01) return null
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freqHz.coerceIn(20.0, 20000.0) / SAMPLE_RATE
        val q = qFactor.coerceIn(0.4, 6.0)
        val alpha = sin(w0) / (2.0 * q)

        return BiquadCoeffs(
            b0 = 1.0 + alpha * a,
            b1 = -2.0 * cos(w0),
            b2 = 1.0 - alpha * a,
            a0 = 1.0 + alpha / a,
            a1 = -2.0 * cos(w0),
            a2 = 1.0 - alpha / a
        )
    }

    private fun lowShelfCoeffs(freqHz: Double, gainDb: Double, slope: Double): BiquadCoeffs? {
        if (abs(gainDb) < 0.01) return null
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freqHz / SAMPLE_RATE
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        return BiquadCoeffs(
            b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha),
            b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0),
            b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha),
            a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha,
            a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0),
            a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
        )
    }

    private fun highShelfCoeffs(freqHz: Double, gainDb: Double, slope: Double): BiquadCoeffs? {
        if (abs(gainDb) < 0.01) return null
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freqHz.coerceIn(200.0, 20000.0) / SAMPLE_RATE
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        return BiquadCoeffs(
            b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha),
            b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0),
            b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha),
            a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha,
            a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0),
            a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
        )
    }

    fun logSpacedFrequencies(count: Int, minHz: Float = 20f, maxHz: Float = 20000f): FloatArray {
        if (count <= 1) return floatArrayOf(maxHz)
        val lnMin = ln(minHz.toDouble())
        val lnMax = ln(maxHz.toDouble())
        return FloatArray(count) { idx ->
            val t = idx.toDouble() / (count - 1).toDouble()
            exp(lnMin + t * (lnMax - lnMin)).toFloat()
        }
    }

    fun dynamicsCutoffFrequencies(bandCount: Int): Pair<FloatArray, FloatArray> {
        val lnMin = ln(22.0)
        val lnMax = ln(20000.0)
        val centers = FloatArray(bandCount)
        val cutoffs = FloatArray(bandCount)
        val step = (lnMax - lnMin) / bandCount.toDouble()
        for (i in 0 until bandCount) {
            val centerLn = lnMin + (i + 0.5) * step
            val upperCutoffLn = lnMin + (i + 1.0) * step
            centers[i] = exp(centerLn).toFloat()
            cutoffs[i] = if (i == bandCount - 1) 20000f else exp(upperCutoffLn).toFloat()
        }
        return centers to cutoffs
    }

    private fun collectAutoEqFilters(autoEqProfileId: String?, target: MutableList<BiquadCoeffs>) {
        val profile = AutoEqDatabase.profileForId(autoEqProfileId) ?: return
        DspConstants.ISO_FREQUENCIES.forEachIndexed { idx, hz ->
            val gain = profile.bandGainsDb.getOrElse(idx) { 0f }.toDouble()
            val q = profile.bandQs.getOrElse(idx) { DspConstants.DEFAULT_Q_FACTOR }.toDouble()
            peakingCoeffs(hz.toDouble(), gain, q)?.let {
                target.add(it)
            }
        }
    }

    private fun collectPreStageContourFilters(
        bassBoostPercent: Float,
        subBassPunchPercent: Float,
        nightModeEnabled: Boolean,
        target: MutableList<BiquadCoeffs>
    ) {
        val shelfGainDb = (bassBoostPercent.coerceIn(0f, 100f) / 100.0) * MAX_BASS_SHELF_DB
        lowShelfCoeffs(SUB_BASS_SHELF_FREQ_HZ, shelfGainDb, SUB_BASS_SHELF_SLOPE)?.let {
            target.add(it)
        }

        val punchNorm = (subBassPunchPercent.coerceIn(0f, 100f) / 100.0)
        if (punchNorm > 0.01) {
            peakingCoeffs(58.0, punchNorm * 4.6, 1.15)?.let { target.add(it) }
            peakingCoeffs(116.0, punchNorm * 2.2, 1.35)?.let { target.add(it) }
            peakingCoeffs(220.0, -punchNorm * 1.4, 1.60)?.let { target.add(it) }
        }

        if (nightModeEnabled) {
            lowShelfCoeffs(95.0, -3.5, 0.80)?.let { target.add(it) }
        }
    }

    private fun collectPostStageContourFilters(
        fidelityEnhancerPercent: Float,
        nightModeEnabled: Boolean,
        karaokeVocalRemoverEnabled: Boolean = false,
        karaokeStrengthPercent: Float = 85f,
        target: MutableList<BiquadCoeffs>
    ) {
        val fidelityNorm = (fidelityEnhancerPercent.coerceIn(0f, 100f) / 100.0)
        if (fidelityNorm > 0.01) {
            peakingCoeffs(4200.0, fidelityNorm * 2.6, 1.10)?.let { target.add(it) }
            highShelfCoeffs(9500.0, fidelityNorm * 4.2, 0.85)?.let { target.add(it) }
        }

        if (nightModeEnabled) {
            peakingCoeffs(2400.0, 2.2, 0.85)?.let { target.add(it) }
        }

        if (karaokeVocalRemoverEnabled) {
            val kNorm = (karaokeStrengthPercent.coerceIn(10f, 100f) / 100.0)
            // Center vocal fundamental & formant attenuation across 300 Hz - 3.5 kHz
            peakingCoeffs(520.0, -8.5 * kNorm, 1.15)?.let { target.add(it) }
            peakingCoeffs(1350.0, -11.5 * kNorm, 1.05)?.let { target.add(it) }
            peakingCoeffs(2750.0, -8.0 * kNorm, 1.20)?.let { target.add(it) }
            // Preserve backing instrument shimmer above vocal band
            highShelfCoeffs(6500.0, 1.2 * kNorm, 0.85)?.let { target.add(it) }
        }
    }

    private fun evaluateFilters(sampleFrequencies: FloatArray, filters: List<BiquadCoeffs>): FloatArray {
        if (filters.isEmpty()) return FloatArray(sampleFrequencies.size) { 0f }
        return FloatArray(sampleFrequencies.size) { idx ->
            val f = sampleFrequencies[idx].toDouble()
            var sumDb = 0.0
            for (filter in filters) {
                sumDb += filter.magnitudeDbAt(f)
            }
            val safeDb = if (sumDb.isFinite()) sumDb.toFloat().coerceIn(-24f, 24f) else 0f
            safeDb
        }
    }

    fun evaluateAutoEqResponse(
        sampleFrequencies: FloatArray,
        autoEqProfileId: String?
    ): FloatArray {
        val filters = ArrayList<BiquadCoeffs>(10)
        collectAutoEqFilters(autoEqProfileId, filters)
        return evaluateFilters(sampleFrequencies, filters)
    }

    private fun highPassCoeffs(freqHz: Double, qFactor: Double = 0.707): BiquadCoeffs? {
        if (freqHz <= 20.5) return null
        val w0 = 2.0 * PI * freqHz.coerceIn(20.0, 18000.0) / SAMPLE_RATE
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * qFactor.coerceIn(0.4, 4.0))
        val onePlusCos = 1.0 + cosW0
        return BiquadCoeffs(
            b0 = onePlusCos / 2.0,
            b1 = -onePlusCos,
            b2 = onePlusCos / 2.0,
            a0 = 1.0 + alpha,
            a1 = -2.0 * cosW0,
            a2 = 1.0 - alpha
        )
    }

    private fun lowPassCoeffs(freqHz: Double, qFactor: Double = 0.707): BiquadCoeffs? {
        if (freqHz >= 19800.0) return null
        val w0 = 2.0 * PI * freqHz.coerceIn(40.0, 19800.0) / SAMPLE_RATE
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * qFactor.coerceIn(0.4, 4.0))
        val oneMinusCos = 1.0 - cosW0
        return BiquadCoeffs(
            b0 = oneMinusCos / 2.0,
            b1 = oneMinusCos,
            b2 = oneMinusCos / 2.0,
            a0 = 1.0 + alpha,
            a1 = -2.0 * cosW0,
            a2 = 1.0 - alpha
        )
    }

    private fun notchCoeffs(freqHz: Double, qFactor: Double): BiquadCoeffs {
        val w0 = 2.0 * PI * freqHz.coerceIn(20.0, 20000.0) / SAMPLE_RATE
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * qFactor.coerceIn(0.5, 6.0))
        return BiquadCoeffs(
            b0 = 1.0,
            b1 = -2.0 * cosW0,
            b2 = 1.0,
            a0 = 1.0 + alpha,
            a1 = -2.0 * cosW0,
            a2 = 1.0 - alpha
        )
    }

    private fun bandCoeffs(band: EqBandConfig): BiquadCoeffs? {
        if (!band.enabled) return null
        val freq = band.frequencyHz.toDouble()
        val gain = band.gainDb.toDouble()
        val q = band.qFactor.toDouble()
        return when (band.filterType) {
            EqFilterType.PEAK -> peakingCoeffs(freq, gain, q)
            EqFilterType.LOW_SHELF -> lowShelfCoeffs(freq.coerceIn(20.0, 4000.0), gain, (q / 1.41).coerceIn(0.4, 1.5))
            EqFilterType.HIGH_SHELF -> highShelfCoeffs(freq.coerceIn(200.0, 20000.0), gain, (q / 1.41).coerceIn(0.4, 1.5))
            EqFilterType.NOTCH -> notchCoeffs(freq, q.coerceAtLeast(1.0))
            EqFilterType.HIGH_PASS -> highPassCoeffs(freq, q)
            EqFilterType.LOW_PASS -> lowPassCoeffs(freq, q)
        }
    }

    fun evaluateCompositeResponse(
        sampleFrequencies: FloatArray,
        bands: List<EqBandConfig>,
        bassBoostPercent: Float,
        autoEqProfileId: String? = null,
        subBassPunchPercent: Float = 0f,
        fidelityEnhancerPercent: Float = 0f,
        nightModeEnabled: Boolean = false,
        karaokeVocalRemoverEnabled: Boolean = false,
        karaokeStrengthPercent: Float = 85f,
        highPassHz: Float = 0f
    ): FloatArray {
        val activeFilters = ArrayList<BiquadCoeffs>(bands.size + 24)
        highPassCoeffs(highPassHz.toDouble())?.let { activeFilters.add(it) }
        collectAutoEqFilters(autoEqProfileId, activeFilters)
        for (band in bands) {
            bandCoeffs(band)?.let { activeFilters.add(it) }
        }
        collectPreStageContourFilters(bassBoostPercent, subBassPunchPercent, nightModeEnabled, activeFilters)
        collectPostStageContourFilters(
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            nightModeEnabled = nightModeEnabled,
            karaokeVocalRemoverEnabled = karaokeVocalRemoverEnabled,
            karaokeStrengthPercent = karaokeStrengthPercent,
            target = activeFilters
        )
        return evaluateFilters(sampleFrequencies, activeFilters)
    }

    private fun evaluateParametricOnly(
        sampleFrequencies: FloatArray,
        bands: List<EqBandConfig>
    ): FloatArray {
        val activeFilters = ArrayList<BiquadCoeffs>(bands.size)
        for (band in bands) {
            bandCoeffs(band)?.let { activeFilters.add(it) }
        }
        return evaluateFilters(sampleFrequencies, activeFilters)
    }

    fun synthesizeStageGains(
        preCenters: FloatArray,
        postCenters: FloatArray,
        bands: List<EqBandConfig>,
        bassBoostPercent: Float,
        stageMode: EqStageMode,
        autoEqProfileId: String? = null,
        subBassPunchPercent: Float = 0f,
        fidelityEnhancerPercent: Float = 0f,
        nightModeEnabled: Boolean = false,
        karaokeVocalRemoverEnabled: Boolean = false,
        karaokeStrengthPercent: Float = 85f,
        highPassHz: Float = 0f
    ): Pair<FloatArray, FloatArray> {
        val preFixedFilters = ArrayList<BiquadCoeffs>(18)
        highPassCoeffs(highPassHz.toDouble())?.let { preFixedFilters.add(it) }
        collectAutoEqFilters(autoEqProfileId, preFixedFilters)
        collectPreStageContourFilters(bassBoostPercent, subBassPunchPercent, nightModeEnabled, preFixedFilters)
        val preFixed = evaluateFilters(preCenters, preFixedFilters)

        val postFixedFilters = ArrayList<BiquadCoeffs>(8)
        collectPostStageContourFilters(
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            nightModeEnabled = nightModeEnabled,
            karaokeVocalRemoverEnabled = karaokeVocalRemoverEnabled,
            karaokeStrengthPercent = karaokeStrengthPercent,
            target = postFixedFilters
        )
        val postFixed = evaluateFilters(postCenters, postFixedFilters)

        return when (stageMode) {
            EqStageMode.POST_EQ_ONLY -> {
                val postParametric = evaluateParametricOnly(postCenters, bands)
                val postOut = FloatArray(postCenters.size) { i ->
                    (postFixed[i] + postParametric[i]).coerceIn(-24f, 24f)
                }
                preFixed to postOut
            }
            EqStageMode.PRE_EQ_ONLY -> {
                val preParametric = evaluateParametricOnly(preCenters, bands)
                val combinedPre = FloatArray(preCenters.size) { i ->
                    (preFixed[i] + preParametric[i]).coerceIn(-24f, 24f)
                }
                combinedPre to postFixed
            }
            EqStageMode.DUAL_PRE_POST -> {
                val preParametric = evaluateParametricOnly(preCenters, bands)
                val postParametric = evaluateParametricOnly(postCenters, bands)
                val preOut = FloatArray(preCenters.size) { i ->
                    (preFixed[i] + preParametric[i] * 0.35f).coerceIn(-24f, 24f)
                }
                val postOut = FloatArray(postCenters.size) { i ->
                    (postFixed[i] + postParametric[i] * 0.65f).coerceIn(-24f, 24f)
                }
                preOut to postOut
            }
        }
    }

    private val peakScanGrid: FloatArray by lazy {
        logSpacedFrequencies(count = 160, minHz = 20f, maxHz = 20000f)
    }

    private val perceptualReferenceGrid: FloatArray by lazy {
        floatArrayOf(125f, 250f, 400f, 630f, 1000f, 1600f, 2500f, 4000f, 6300f)
    }

    fun maxPositivePeakDb(
        bands: List<EqBandConfig>,
        bassBoostPercent: Float,
        autoEqProfileId: String? = null,
        subBassPunchPercent: Float = 0f,
        fidelityEnhancerPercent: Float = 0f,
        nightModeEnabled: Boolean = false,
        highPassHz: Float = 0f
    ): Float {
        val response = evaluateCompositeResponse(
            sampleFrequencies = peakScanGrid,
            bands = bands,
            bassBoostPercent = bassBoostPercent,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            nightModeEnabled = nightModeEnabled,
            highPassHz = highPassHz
        )
        var maxBoost = 0f
        for (v in response) {
            maxBoost = max(maxBoost, v)
        }
        if (autoEqProfileId == null) {
            for (b in bands) {
                if (b.enabled) maxBoost = max(maxBoost, b.gainDb)
            }
        }
        return maxBoost
    }

    /**
     * Evaluates perceptual midrange loudness delta (125 Hz - 6.3 kHz) so unity-gain staging
     * preserves >= 0 dB perceived loudness when DSP is enabled on earphones and headphones.
     */
    fun perceptualMidbandGainDb(
        bands: List<EqBandConfig>,
        bassBoostPercent: Float,
        autoEqProfileId: String? = null,
        subBassPunchPercent: Float = 0f,
        fidelityEnhancerPercent: Float = 0f,
        nightModeEnabled: Boolean = false,
        highPassHz: Float = 0f
    ): Float {
        val response = evaluateCompositeResponse(
            sampleFrequencies = perceptualReferenceGrid,
            bands = bands,
            bassBoostPercent = bassBoostPercent,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            nightModeEnabled = nightModeEnabled,
            highPassHz = highPassHz
        )
        var linearPowerSum = 0.0
        for (db in response) {
            linearPowerSum += 10.0.pow(db.toDouble() / 10.0)
        }
        val avgPower = (linearPowerSum / response.size.coerceAtLeast(1)).coerceAtLeast(1e-6)
        return (10.0 * log10(avgPower)).toFloat()
    }

    fun effectivePreampDb(
        manualPreampDb: Float,
        autoPreamp: Boolean,
        bands: List<EqBandConfig>,
        bassBoostPercent: Float,
        autoEqProfileId: String? = null,
        subBassPunchPercent: Float = 0f,
        fidelityEnhancerPercent: Float = 0f,
        nightModeEnabled: Boolean = false,
        highPassHz: Float = 0f
    ): Float {
        val finiteManual = if (manualPreampDb.isFinite()) manualPreampDb else 0f
        val clampedManual = finiteManual.coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB)
        if (!autoPreamp) {
            return clampedManual.coerceIn(-24f, 15f)
        }
        val peakBoostDb = maxPositivePeakDb(
            bands = bands,
            bassBoostPercent = bassBoostPercent,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            nightModeEnabled = nightModeEnabled,
            highPassHz = highPassHz
        )
        val midbandDeltaDb = perceptualMidbandGainDb(
            bands = bands,
            bassBoostPercent = bassBoostPercent,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            nightModeEnabled = nightModeEnabled,
            highPassHz = highPassHz
        )
        val unityGainAdjustment = DspTuning.computeUnityGainPreampAdjustmentDb(
            perceptualMidGainDb = midbandDeltaDb,
            peakBoostDb = peakBoostDb
        )
        return (clampedManual + unityGainAdjustment).coerceIn(-12f, 15f)
    }
}
