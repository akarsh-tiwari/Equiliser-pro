package com.equiliser.dsp.audio.calibration

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.VisualizerFrame
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Sonarworks / AutoEq Pro style Target Curve Anchors defined as 10-band ISO offsets (dB)
 * relative to Harman Over-Ear/In-Ear 2019 (since AutoEq database profiles target Harman 2019).
 */
enum class TargetCurveAnchor(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val morphPosition: Float,
    val isoOffsetsDb: FloatArray
) {
    HARMAN_2019(
        id = "harman_2019",
        displayName = "Harman 2019",
        shortLabel = "Harman",
        morphPosition = 0.0f,
        isoOffsetsDb = floatArrayOf(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f)
    ),
    IEF_NEUTRAL(
        id = "ief_neutral",
        displayName = "IEF Neutral",
        shortLabel = "IEF",
        morphPosition = 1f / 3f,
        isoOffsetsDb = floatArrayOf(-3.8f, -3.2f, -1.6f, -0.4f, 0.0f, 0.2f, -0.4f, -0.8f, 0.6f, 1.2f)
    ),
    DIFFUSE_FIELD(
        id = "diffuse_field",
        displayName = "Diffuse Field",
        shortLabel = "Diffuse",
        morphPosition = 2f / 3f,
        isoOffsetsDb = floatArrayOf(-4.8f, -3.8f, -2.0f, -0.8f, -0.2f, 0.6f, 1.8f, 2.2f, 1.4f, 0.8f)
    ),
    BK_5128(
        id = "bk_5128",
        displayName = "B&K 5128",
        shortLabel = "B&K 5128",
        morphPosition = 1.0f,
        isoOffsetsDb = floatArrayOf(-1.2f, -0.8f, -0.4f, 0.2f, 0.1f, 0.3f, -0.6f, -1.2f, 1.6f, 2.2f)
    )
}

data class TargetCurveMorphState(
    val enabled: Boolean = false,
    val morphPosition: Float = 0.0f, // 0.0 Harman 2019 -> 0.333 IEF Neutral -> 0.667 Diffuse Field -> 1.0 B&K 5128
    val tiltDbPerOctave: Float = 0.0f, // -2.0 (warm/dark) to +2.0 (bright/airy), pivoted at 1 kHz
    val bassShelfDb: Float = 0.0f // -6.0 to +9.0 dB below 105 Hz
) {
    val activeLabel: String
        get() = TargetCurveMorphEngine.describeMorphPosition(morphPosition)
}

data class TargetCurveMorphResult(
    val isoOffsetsDb: FloatArray,
    val unityPreampTrimDb: Float,
    val label: String
)

object TargetCurveMorphEngine {

    private val ANCHORS = listOf(
        TargetCurveAnchor.HARMAN_2019,
        TargetCurveAnchor.IEF_NEUTRAL,
        TargetCurveAnchor.DIFFUSE_FIELD,
        TargetCurveAnchor.BK_5128
    )

    fun describeMorphPosition(morphPosition: Float): String {
        val m = morphPosition.coerceIn(0f, 1f)
        val scaled = m * 3f
        val leftIdx = scaled.toInt().coerceIn(0, 2)
        val frac = (scaled - leftIdx).coerceIn(0f, 1f)
        val a = ANCHORS[leftIdx]
        val b = ANCHORS[leftIdx + 1]
        return when {
            frac < 0.08f -> a.displayName
            frac > 0.92f -> b.displayName
            else -> "${a.shortLabel} ${(100 - (frac * 100).roundToInt())}% ↔ ${b.shortLabel} ${(frac * 100).roundToInt()}%"
        }
    }

    /**
     * Computes 10-band ISO delta gains (dB) for live morphing across
     * Harman 2019 <-> IEF Neutral <-> Diffuse Field <-> B&K 5128
     * plus real-time Spectral Tilt (dB/octave @ 1 kHz pivot) and Bass Shelf (< 105 Hz).
     *
     * Unity-gain parity: returns a compensating preamp trim so midband loudness remains stable
     * and positive peaks never clip the -0.5 dBFS soft limiter.
     */
    fun computeOffsets(state: TargetCurveMorphState): TargetCurveMorphResult {
        val m = state.morphPosition.coerceIn(0f, 1f)
        val tilt = state.tiltDbPerOctave.coerceIn(-2.0f, 2.0f)
        val bassShelf = state.bassShelfDb.coerceIn(-6.0f, 9.0f)

        if (!state.enabled && m < 0.005f && abs(tilt) < 0.01f && abs(bassShelf) < 0.01f) {
            return TargetCurveMorphResult(
                isoOffsetsDb = FloatArray(10) { 0f },
                unityPreampTrimDb = 0f,
                label = TargetCurveAnchor.HARMAN_2019.displayName
            )
        }

        val scaled = m * 3f
        val leftIdx = scaled.toInt().coerceIn(0, 2)
        val frac = (scaled - leftIdx).coerceIn(0f, 1f)
        val a = ANCHORS[leftIdx].isoOffsetsDb
        val b = ANCHORS[leftIdx + 1].isoOffsetsDb

        val out = FloatArray(10)
        var maxPositive = 0f
        var midSum = 0f

        for (i in 0 until 10) {
            val freq = DspConstants.ISO_FREQUENCIES[i]
            val curveOffset = a[i] + (b[i] - a[i]) * frac
            val octavesFrom1k = (ln(freq.toDouble() / 1000.0) / ln(2.0)).toFloat()
            val tiltOffset = tilt * octavesFrom1k
            // Smooth 2nd-order low-shelf transition centered at 105 Hz
            val shelfWeight = (1.0 / (1.0 + (freq.toDouble() / 105.0).pow(2.2))).toFloat()
            val shelfOffset = bassShelf * shelfWeight

            val combined = (curveOffset + tiltOffset + shelfOffset).coerceIn(-10.0f, 10.0f)
            out[i] = (combined * 10f).roundToInt() / 10f
            if (out[i] > maxPositive) maxPositive = out[i]
            if (i in 3..6) midSum += out[i]
        }

        // Preserve unity-gain perceived loudness and protect headroom
        val midMean = midSum / 4f
        val peakGuard = if (maxPositive > 0.5f) -(maxPositive * 0.55f) else 0f
        val unityTrim = min(peakGuard, -midMean * 0.35f).coerceIn(-6.0f, 2.0f)

        return TargetCurveMorphResult(
            isoOffsetsDb = out,
            unityPreampTrimDb = (unityTrim * 10f).roundToInt() / 10f,
            label = describeMorphPosition(m)
        )
    }

    /**
     * Evaluates the continuous Target Curve Morph + Tilt + Bass Shelf offset at an arbitrary frequency
     * so it can be layered seamlessly into the 64-band DynamicsProcessing Pre/Post EQ stage.
     */
    fun evaluateAtFrequencyDb(freqHz: Float, state: TargetCurveMorphState): Float {
        if (!state.enabled) return 0f
        val res = computeOffsets(state)
        val freqs = DspConstants.ISO_FREQUENCIES
        val f = freqHz.coerceIn(20f, 20000f)
        if (f <= freqs.first()) return res.isoOffsetsDb.first()
        if (f >= freqs.last()) return res.isoOffsetsDb.last()
        val lnF = ln(f.toDouble())
        for (i in 0 until freqs.size - 1) {
            if (f >= freqs[i] && f <= freqs[i + 1]) {
                val lnA = ln(freqs[i].toDouble())
                val lnB = ln(freqs[i + 1].toDouble())
                val t = ((lnF - lnA) / max(1e-6, lnB - lnA)).toFloat().coerceIn(0f, 1f)
                return res.isoOffsetsDb[i] + (res.isoOffsetsDb[i + 1] - res.isoOffsetsDb[i]) * t
            }
        }
        return 0f
    }
}

/**
 * 10-Second Reference Track "Auto-Master" Match EQ Engine.
 * Captures Long-Term Average Spectrum (LTAS) over 10 seconds of a reference track
 * and computes a smooth, unity-gain 10-band Match EQ curve toward a master tonal balance
 * (or against a second captured target track).
 */
enum class ReferenceMatchCapturePhase {
    IDLE,
    CAPTURING_REFERENCE,
    READY_TO_APPLY,
    APPLIED
}

data class ReferenceMatchEqUiState(
    val phase: ReferenceMatchCapturePhase = ReferenceMatchCapturePhase.IDLE,
    val progressFraction: Float = 0f,
    val elapsedSeconds: Int = 0,
    val totalSeconds: Int = 10,
    val capturedFrames: Int = 0,
    val computedBandGainsDb: List<Float> = List(10) { 0f },
    val summaryText: String = "Play a reference track for 10s to capture its tonal master signature."
)

class ReferenceTrackMatchEqEngine {

    private val refBandEnergy = DoubleArray(10)
    private var frameCount = 0

    // Reference studio master pink-tilted spectral profile (normalized relative dB across 10 ISO bands)
    private val studioMasterTargetDb = doubleArrayOf(
        1.8, 1.4, 0.5, -0.4, -0.2, 0.0, 0.8, 1.1, 0.4, -0.6
    )

    @Synchronized
    fun reset() {
        refBandEnergy.fill(0.0)
        frameCount = 0
    }

    @Synchronized
    fun feedVisualizerFrame(frame: VisualizerFrame) {
        val bins = frame.bins
        if (bins.isEmpty()) return
        val binCount = bins.size
        for (band in 0 until 10) {
            val startIdx = ((band * binCount) / 10).coerceIn(0, binCount - 1)
            val endIdx = ((((band + 1) * binCount) / 10) - 1).coerceIn(startIdx, binCount - 1)
            var energy = 0.0
            var cnt = 0
            for (b in startIdx..endIdx) {
                val mag = bins[b].coerceIn(0f, 1.5f).toDouble()
                energy += mag * mag + 1e-6
                cnt++
            }
            refBandEnergy[band] += energy / max(1, cnt)
        }
        frameCount++
    }

    @Synchronized
    fun feedSyntheticBandEnergies(energies10: DoubleArray) {
        for (i in 0 until min(10, energies10.size)) {
            refBandEnergy[i] += max(1e-7, energies10[i])
        }
        frameCount++
    }

    /**
     * Computes a bounded, unity-gain 10-band Match EQ curve from the captured 10-second LTAS.
     * If [compareReferenceBandDb] is provided, matches current capture toward that reference;
     * otherwise computes an Auto-Master Match EQ aligning the captured track's tonal tilt to
     * studio mastering reference balance.
     */
    @Synchronized
    fun computeMatchEqGainsDb(
        strength: Float = 0.75f,
        compareReferenceBandDb: DoubleArray? = null
    ): List<Float> {
        if (frameCount <= 0) return List(10) { 0f }
        val capturedDb = DoubleArray(10)
        var meanCaptured = 0.0
        for (i in 0 until 10) {
            val avgEnergy = max(1e-7, refBandEnergy[i] / frameCount.toDouble())
            val db = 10.0 * kotlin.math.log10(avgEnergy)
            capturedDb[i] = db
            meanCaptured += db
        }
        meanCaptured /= 10.0

        val target = compareReferenceBandDb ?: studioMasterTargetDb
        var meanTarget = 0.0
        for (i in 0 until 10) meanTarget += target[i]
        meanTarget /= 10.0

        val rawDeltas = DoubleArray(10)
        val effStrength = strength.coerceIn(0.1f, 1.0f).toDouble()
        for (i in 0 until 10) {
            val normCap = capturedDb[i] - meanCaptured
            val normTgt = target[i] - meanTarget
            rawDeltas[i] = (normTgt - normCap) * effStrength
        }

        // 3-tap acoustic smoothing for natural phase-clean transitions + zero-mean unity gain
        val smoothed = DoubleArray(10)
        var meanSmooth = 0.0
        for (i in 0 until 10) {
            val prev = rawDeltas[max(0, i - 1)]
            val curr = rawDeltas[i]
            val next = rawDeltas[min(9, i + 1)]
            smoothed[i] = (prev * 0.2 + curr * 0.6 + next * 0.2).coerceIn(-7.5, 7.5)
            meanSmooth += smoothed[i]
        }
        meanSmooth /= 10.0

        return List(10) { i ->
            val centered = (smoothed[i] - meanSmooth).coerceIn(-8.0, 8.0)
            ((centered * 10.0).roundToInt() / 10.0).toFloat()
        }
    }
}
