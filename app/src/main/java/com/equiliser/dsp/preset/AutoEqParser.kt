package com.equiliser.dsp.preset

import com.equiliser.dsp.model.AutoEqHeadphoneProfile
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.EqStageMode
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Parses standard AutoEQ formats:
 * - GraphicEQ (`GraphicEQ: 20 -6.4; 21 -6.3; ...`)
 * - Parametric filter banks (`Preamp: -X dB` + `Filter N: ON PK/LSC/HSC Fc ... Hz Gain ... dB Q ...`)
 */
object AutoEqParser {

    private data class FreqPoint(val freqHz: Double, val gainDb: Double)

    private data class ApoFilter(
        val type: String, // PK, LSC, HSC
        val fc: Double,
        val gainDb: Double,
        val q: Double
    )

    private val filterRegex = Regex(
        pattern = """Filter\s+\d+\s*:\s*ON\s+(PK|PEQ|LSC|LS|HSC|HS)\s+Fc\s+([0-9.]+)\s*Hz\s+Gain\s+([+-]?[0-9.]+)\s*dB(?:\s+(?:Q|BW\s+Oct)\s+([0-9.]+))?""",
        option = RegexOption.IGNORE_CASE
    )

    private val preampRegex = Regex(
        pattern = """Preamp\s*:\s*([+-]?[0-9.]+)\s*dB""",
        option = RegexOption.IGNORE_CASE
    )

    fun parseAutoEqText(rawText: String, suggestedName: String = "AutoEQ Import"): Result<EqPreset> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Empty AutoEQ text file"))
        }

        val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

        // GraphicEQ format
        val graphicLine = lines.firstOrNull { it.startsWith("GraphicEQ:", ignoreCase = true) }
        if (graphicLine != null) {
            return parseGraphicEqLine(graphicLine, suggestedName)
        }

        // Parametric filter lines
        val apoFilters = ArrayList<ApoFilter>()
        var explicitPreamp = 0f
        for (line in lines) {
            preampRegex.find(line)?.let { m ->
                explicitPreamp = m.groupValues[1].toFloatOrNull() ?: 0f
            }
            filterRegex.find(line)?.let { m ->
                val type = m.groupValues[1].uppercase()
                val fc = m.groupValues[2].toDoubleOrNull() ?: return@let
                val gain = m.groupValues[3].toDoubleOrNull() ?: return@let
                val q = m.groupValues[4].toDoubleOrNull() ?: 0.707
                apoFilters.add(ApoFilter(type, fc, gain, q))
            }
        }
        if (apoFilters.isNotEmpty()) {
            return buildPresetFromApoFilters(apoFilters, explicitPreamp, suggestedName)
        }

        // Raw semicolon or newline separated `<freq> <gain>` pairs
        val fallbackPoints = parseFreqPairs(trimmed)
        if (fallbackPoints.size >= 5) {
            return buildPresetFromPoints(fallbackPoints, suggestedName)
        }

        return Result.failure(
            IllegalArgumentException(
                "Unrecognized format. Expected 'GraphicEQ: 31 -2.1; 62 1.5; ...' or AutoEQ Parametric APO filters."
            )
        )
    }

    private fun parseGraphicEqLine(graphicLine: String, suggestedName: String): Result<EqPreset> {
        val payload = graphicLine.substringAfter(":", "").trim()
        val points = parseFreqPairs(payload)
        if (points.size < 3) {
            return Result.failure(IllegalArgumentException("GraphicEQ line contains fewer than 3 valid frequency-gain pairs"))
        }
        return buildPresetFromPoints(points, suggestedName)
    }

    private fun parseFreqPairs(payload: String): List<FreqPoint> {
        return payload.split(';', '\n')
            .mapNotNull { segment ->
                val clean = segment.trim()
                if (clean.isEmpty()) return@mapNotNull null
                val tokens = clean.split(Regex("""[\s,]+""")).filter { it.isNotEmpty() }
                if (tokens.size < 2) return@mapNotNull null
                val freq = tokens[0].toDoubleOrNull() ?: return@mapNotNull null
                val gain = tokens[1].toDoubleOrNull() ?: return@mapNotNull null
                if (freq in 10.0..24000.0 && gain in -40.0..40.0) {
                    FreqPoint(freq, gain)
                } else {
                    null
                }
            }
            .sortedBy { it.freqHz }
            .distinctBy { it.freqHz }
    }

    private fun buildPresetFromPoints(points: List<FreqPoint>, suggestedName: String): Result<EqPreset> {
        // AutoEQ 127-band GraphicEQ curves often bake negative preamp headroom so max gain == 0 dB.
        // Centering around the median/midband when max <= 0.1 dB keeps the 10-band curve balanced within [-12, +12] dB
        // while our Auto-Preamp prevents clipping automatically.
        val maxGain = points.maxOf { it.gainDb }
        val minGain = points.minOf { it.gainDb }
        val normalizationOffset = if (maxGain <= 0.2 && minGain < -6.0) {
            val midPoints = points.filter { it.freqHz in 100.0..6000.0 }
            val avg = if (midPoints.isNotEmpty()) midPoints.sumOf { it.gainDb } / midPoints.size else (maxGain + minGain) / 2.0
            -avg
        } else {
            0.0
        }

        val bands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, isoFreq ->
            val rawDb = interpolateLogFreq(points, isoFreq.toDouble()) + normalizationOffset
            val rounded = ((rawDb.coerceIn(-12.0, 12.0) * 10.0).roundToInt()) / 10f
            EqBandConfig(
                index = idx,
                frequencyHz = isoFreq,
                gainDb = rounded,
                qFactor = if (points.size > 20) 1.41f else 1.35f,
                enabled = true
            )
        }

        val cleanName = suggestedName.removeSuffix(".txt").trim().ifEmpty { "AutoEQ Import" }
        return Result.success(
            EqPreset(
                id = "custom_" + UUID.randomUUID().toString().take(8),
                name = cleanName,
                subtitle = "Imported from ${points.size}-band AutoEQ GraphicEQ profile",
                category = "Imported",
                isBuiltIn = false,
                bands = bands,
                preampDb = 0.0f,
                autoPreamp = true,
                bassBoostPercent = 0f,
                virtualizerPercent = 0f,
                limiterEnabled = true,
                stageMode = EqStageMode.POST_EQ_ONLY
            )
        )
    }

    private fun buildPresetFromApoFilters(
        filters: List<ApoFilter>,
        explicitPreamp: Float,
        suggestedName: String
    ): Result<EqPreset> {
        val bands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, isoFreq ->
            var sumDb = 0.0
            for (f in filters) {
                sumDb += evaluateApoFilterDb(f, isoFreq.toDouble())
            }
            val matchingPeak = filters
                .filter { it.type == "PK" || it.type == "PEQ" }
                .minByOrNull { abs(ln(it.fc) - ln(isoFreq.toDouble())) }
            val tunedQ = if (matchingPeak != null && abs(ln(matchingPeak.fc / isoFreq.toDouble())) < 0.25) {
                matchingPeak.q.toFloat().coerceIn(DspConstants.MIN_Q_FACTOR, DspConstants.MAX_Q_FACTOR)
            } else {
                DspConstants.DEFAULT_Q_FACTOR
            }
            EqBandConfig(
                index = idx,
                frequencyHz = isoFreq,
                gainDb = ((sumDb.coerceIn(-12.0, 12.0) * 10.0).roundToInt()) / 10f,
                qFactor = ((tunedQ * 100f).roundToInt()) / 100f,
                enabled = true
            )
        }

        val cleanName = suggestedName.removeSuffix(".txt").trim().ifEmpty { "AutoEQ Parametric" }
        return Result.success(
            EqPreset(
                id = "custom_" + UUID.randomUUID().toString().take(8),
                name = cleanName,
                subtitle = "Imported from ${filters.size}-filter Parametric AutoEQ profile",
                category = "Imported",
                isBuiltIn = false,
                bands = bands,
                preampDb = if (explicitPreamp < 0f) 0f else explicitPreamp.coerceIn(-15f, 15f),
                autoPreamp = true,
                bassBoostPercent = 0f,
                virtualizerPercent = 0f,
                limiterEnabled = true,
                stageMode = EqStageMode.POST_EQ_ONLY
            )
        )
    }

    private fun interpolateLogFreq(points: List<FreqPoint>, targetHz: Double): Double {
        if (targetHz <= points.first().freqHz) return points.first().gainDb
        if (targetHz >= points.last().freqHz) return points.last().gainDb

        val targetLn = ln(targetHz)
        for (i in 0 until points.size - 1) {
            val left = points[i]
            val right = points[i + 1]
            if (targetHz in left.freqHz..right.freqHz) {
                val leftLn = ln(left.freqHz)
                val rightLn = ln(right.freqHz)
                val span = (rightLn - leftLn).coerceAtLeast(1e-9)
                val t = ((targetLn - leftLn) / span).coerceIn(0.0, 1.0)
                return left.gainDb + t * (right.gainDb - left.gainDb)
            }
        }
        return 0.0
    }

    private fun evaluateApoFilterDb(filter: ApoFilter, evalHz: Double): Double {
        if (abs(filter.gainDb) < 0.01) return 0.0
        val fs = 48000.0
        val a = 10.0.pow(filter.gainDb / 40.0)
        val w0 = 2.0 * PI * filter.fc.coerceIn(20.0, 20000.0) / fs
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val q = filter.q.coerceIn(0.2, 10.0)

        val coeffs = when (filter.type) {
            "LSC", "LS" -> {
                val alpha = sinW0 / (2.0 * q)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                doubleArrayOf(
                    a * ((a + 1) - (a - 1) * cosW0 + twoSqrtAAlpha),
                    2 * a * ((a - 1) - (a + 1) * cosW0),
                    a * ((a + 1) - (a - 1) * cosW0 - twoSqrtAAlpha),
                    (a + 1) + (a - 1) * cosW0 + twoSqrtAAlpha,
                    -2 * ((a - 1) + (a + 1) * cosW0),
                    (a + 1) + (a - 1) * cosW0 - twoSqrtAAlpha
                )
            }
            "HSC", "HS" -> {
                val alpha = sinW0 / (2.0 * q)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                doubleArrayOf(
                    a * ((a + 1) + (a - 1) * cosW0 + twoSqrtAAlpha),
                    -2 * a * ((a - 1) + (a + 1) * cosW0),
                    a * ((a + 1) + (a - 1) * cosW0 - twoSqrtAAlpha),
                    (a + 1) - (a - 1) * cosW0 + twoSqrtAAlpha,
                    2 * ((a - 1) - (a + 1) * cosW0),
                    (a + 1) - (a - 1) * cosW0 - twoSqrtAAlpha
                )
            }
            else -> {
                val alpha = sinW0 / (2.0 * q)
                doubleArrayOf(
                    1.0 + alpha * a,
                    -2.0 * cosW0,
                    1.0 - alpha * a,
                    1.0 + alpha / a,
                    -2.0 * cosW0,
                    1.0 - alpha / a
                )
            }
        }
        val b0 = coeffs[0]
        val b1 = coeffs[1]
        val b2 = coeffs[2]
        val a0 = coeffs[3]
        val a1 = coeffs[4]
        val a2 = coeffs[5]

        val w = 2.0 * PI * min(max(evalHz, 20.0), 20000.0) / fs
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)
        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = a0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)
        val magSq = ((numRe * numRe + numIm * numIm) / (denRe * denRe + denIm * denIm).coerceAtLeast(1e-18))
            .coerceAtLeast(1e-18)
        return 10.0 * log10(magSq)
    }

    /**
     * Exports any preset to standard AutoEQ `GraphicEQ:` format so it can also be shared back to Wavelet/APO.
     */
    fun exportGraphicEqText(preset: EqPreset): String {
        val pairs = preset.bands.joinToString("; ") { band ->
            "${band.frequencyHz.toInt()} ${String.format(Locale.US, "%.1f", band.gainDb)}"
        }
        return "GraphicEQ: $pairs\n"
    }

    /**
     * Converts any built-in [AutoEqHeadphoneProfile] into Parametric APO filter text and routes it through [parseAutoEqText].
     */
    fun exportParametricApoText(profile: AutoEqHeadphoneProfile): String {
        return buildString {
            appendLine(String.format(Locale.US, "Preamp: %.1f dB", profile.preampDb))
            DspConstants.ISO_FREQUENCIES.forEachIndexed { idx, hz ->
                val gain = profile.bandGainsDb.getOrElse(idx) { 0f }
                val q = profile.bandQs.getOrElse(idx) { DspConstants.DEFAULT_Q_FACTOR }
                appendLine(
                    String.format(
                        Locale.US,
                        "Filter %d: ON PK Fc %d Hz Gain %+.1f dB Q %.2f",
                        idx + 1,
                        hz.toInt(),
                        gain,
                        q
                    )
                )
            }
        }
    }

    fun profileToEqPreset(profile: AutoEqHeadphoneProfile): EqPreset {
        val title = "${profile.brand} ${profile.model} (AutoEq)"
        return parseAutoEqText(exportParametricApoText(profile), title).getOrElse {
            EqPreset(
                id = "autoeq_${profile.id}",
                name = title,
                subtitle = "${profile.category} Harman-target calibration",
                category = "AutoEQ",
                isBuiltIn = false,
                bands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, hz ->
                    EqBandConfig(
                        index = idx,
                        frequencyHz = hz,
                        gainDb = profile.bandGainsDb.getOrElse(idx) { 0f },
                        qFactor = profile.bandQs.getOrElse(idx) { DspConstants.DEFAULT_Q_FACTOR },
                        enabled = true
                    ).clamped()
                },
                preampDb = 0f,
                autoPreamp = true,
                stageMode = EqStageMode.POST_EQ_ONLY
            )
        }.copy(
            id = "autoeq_${profile.id}",
            subtitle = "AutoEq Parametric (${profile.category} • Preamp ${String.format(Locale.US, "%+.1f dB", profile.preampDb)})",
            category = "AutoEQ"
        )
    }
}
