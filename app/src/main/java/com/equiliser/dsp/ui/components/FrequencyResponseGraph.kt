package com.equiliser.dsp.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.R
import com.equiliser.dsp.audio.BiquadMath
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.ui.theme.rememberReducedMotionEnabled
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln

@Composable
fun FrequencyResponseGraph(
    bands: List<EqBandConfig>,
    bassBoostPercent: Float,
    effectivePreampDb: Float,
    netOutputPeakDb: Float,
    limiterEnabled: Boolean,
    dspEnabled: Boolean,
    stageMode: EqStageMode,
    selectedBandIndex: Int,
    onSelectBand: (Int) -> Unit,
    autoEqProfileId: String? = null,
    subBassPunchPercent: Float = 0f,
    fidelityEnhancerPercent: Float = 0f,
    nightModeEnabled: Boolean = false,
    karaokeVocalRemoverEnabled: Boolean = false,
    karaokeStrengthPercent: Float = 85f,
    visualizerFrameFlow: StateFlow<VisualizerFrame>? = null,
    modifier: Modifier = Modifier
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val bandAnimSpec = remember(reducedMotion) {
        if (reducedMotion) {
            snap<Float>()
        } else {
            spring<Float>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        }
    }
    val contourAnimSpec = remember(reducedMotion) {
        if (reducedMotion) snap<Float>() else tween<Float>(durationMillis = 260, easing = FastOutSlowInEasing)
    }

    // Smoothly animate each of the 10 EQ band gains so preset & slider transitions morph at 60/120 FPS
    val animGain0 by animateFloatAsState(bands.getOrNull(0)?.gainDb ?: 0f, bandAnimSpec, label = "eq0")
    val animGain1 by animateFloatAsState(bands.getOrNull(1)?.gainDb ?: 0f, bandAnimSpec, label = "eq1")
    val animGain2 by animateFloatAsState(bands.getOrNull(2)?.gainDb ?: 0f, bandAnimSpec, label = "eq2")
    val animGain3 by animateFloatAsState(bands.getOrNull(3)?.gainDb ?: 0f, bandAnimSpec, label = "eq3")
    val animGain4 by animateFloatAsState(bands.getOrNull(4)?.gainDb ?: 0f, bandAnimSpec, label = "eq4")
    val animGain5 by animateFloatAsState(bands.getOrNull(5)?.gainDb ?: 0f, bandAnimSpec, label = "eq5")
    val animGain6 by animateFloatAsState(bands.getOrNull(6)?.gainDb ?: 0f, bandAnimSpec, label = "eq6")
    val animGain7 by animateFloatAsState(bands.getOrNull(7)?.gainDb ?: 0f, bandAnimSpec, label = "eq7")
    val animGain8 by animateFloatAsState(bands.getOrNull(8)?.gainDb ?: 0f, bandAnimSpec, label = "eq8")
    val animGain9 by animateFloatAsState(bands.getOrNull(9)?.gainDb ?: 0f, bandAnimSpec, label = "eq9")

    val animBassBoost by animateFloatAsState(bassBoostPercent, contourAnimSpec, label = "bassBoost")
    val animPreamp by animateFloatAsState(effectivePreampDb, contourAnimSpec, label = "preamp")
    val animKaraokeStrength by animateFloatAsState(
        targetValue = if (karaokeVocalRemoverEnabled) karaokeStrengthPercent else 0f,
        animationSpec = contourAnimSpec,
        label = "karaoke"
    )

    val animatedBands = remember(
        bands,
        animGain0, animGain1, animGain2, animGain3, animGain4,
        animGain5, animGain6, animGain7, animGain8, animGain9
    ) {
        val gains = floatArrayOf(
            animGain0, animGain1, animGain2, animGain3, animGain4,
            animGain5, animGain6, animGain7, animGain8, animGain9
        )
        bands.mapIndexed { idx, b ->
            b.copy(gainDb = gains.getOrElse(idx) { b.gainDb })
        }
    }

    val sampleFreqs = remember {
        BiquadMath.logSpacedFrequencies(count = 144, minHz = 20f, maxHz = 20000f)
    }

    val autoEqCurveDb = remember(autoEqProfileId) {
        if (autoEqProfileId == null) null
        else BiquadMath.evaluateAutoEqResponse(sampleFreqs, autoEqProfileId)
    }

    val curveDb = remember(
        animatedBands,
        animBassBoost,
        autoEqProfileId,
        subBassPunchPercent,
        fidelityEnhancerPercent,
        nightModeEnabled,
        animKaraokeStrength
    ) {
        BiquadMath.evaluateCompositeResponse(
            sampleFrequencies = sampleFreqs,
            bands = animatedBands,
            bassBoostPercent = animBassBoost,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            nightModeEnabled = nightModeEnabled,
            karaokeVocalRemoverEnabled = animKaraokeStrength > 1f,
            karaokeStrengthPercent = animKaraokeStrength.coerceAtLeast(10f)
        )
    }

    val bandCompositeDb = remember(
        animatedBands,
        animBassBoost,
        autoEqProfileId,
        subBassPunchPercent,
        fidelityEnhancerPercent,
        nightModeEnabled,
        animKaraokeStrength
    ) {
        BiquadMath.evaluateCompositeResponse(
            sampleFrequencies = DspConstants.ISO_FREQUENCIES,
            bands = animatedBands,
            bassBoostPercent = animBassBoost,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            nightModeEnabled = nightModeEnabled,
            karaokeVocalRemoverEnabled = animKaraokeStrength > 1f,
            karaokeStrengthPercent = animKaraokeStrength.coerceAtLeast(10f)
        )
    }

    val curvePath = remember { Path() }
    val fillPath = remember { Path() }
    val autoEqPath = remember { Path() }
    val textMeasurer = rememberTextMeasurer()
    val tokens = LocalEquiliserTokens.current
    val accentPrimary = tokens.accentPrimary
    val accentSecondary = tokens.accentSecondary
    val textSecondary = tokens.textSecondary
    val textMuted = tokens.textMuted
    val cardSurface = tokens.cardSurface
    val borderSubtle = tokens.borderSubtle
    val canvasSurface = tokens.canvasSurface
    val zeroLineColor = if (tokens.isLight) Color(0xFFB5C4D6) else Color(0xFF2B3B4E)
    val gridLineColor = if (tokens.isLight) Color(0xFFDCE5EF) else Color(0xFF141D26)
    val vertLineColor = if (tokens.isLight) Color(0xFFE3EBF4) else Color(0xFF121A22)

    val isOverZero = netOutputPeakDb > 0.15f
    val badgeColor = when {
        !dspEnabled -> textMuted
        isOverZero && !limiterEnabled -> AccentCoralRed
        isOverZero && limiterEnabled -> AccentAmber
        else -> AccentEmerald
    }
    val badgeLabel = when {
        !dspEnabled -> stringResource(R.string.status_bypassed)
        isOverZero && !limiterEnabled -> String.format(Locale.US, "CLIPPING %+.1f dB", netOutputPeakDb)
        isOverZero && limiterEnabled -> String.format(Locale.US, "LIMITER CATCH %+.1f dB", netOutputPeakDb)
        else -> String.format(Locale.US, "CLEAN %+.1f dB PRE", effectivePreampDb)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = cardSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, borderSubtle)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.header_realtime_response),
                        style = MaterialTheme.typography.labelMedium,
                        color = textSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = buildString {
                            append(
                                when (stageMode) {
                                    EqStageMode.DUAL_PRE_POST -> "PRE32 + POST64"
                                    EqStageMode.POST_EQ_ONLY -> "POST64 LINEAR"
                                    EqStageMode.PRE_EQ_ONLY -> "PRE32 DYNAMIC"
                                }
                            )
                            if (autoEqProfileId != null) append(" • AUTOEQ")
                            if (karaokeVocalRemoverEnabled) append(" • KARAOKE")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = accentPrimary.copy(alpha = 0.9f)
                    )
                }

                Box(
                    modifier = Modifier
                        .background(
                            color = badgeColor.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(50)
                        )
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(172.dp)
                    .pointerInput(bands) {
                        detectTapGestures { offset ->
                            val leftPad = 30.dp.toPx()
                            val rightPad = 8.dp.toPx()
                            val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
                            val lnMin = ln(20f)
                            val lnMax = ln(20000f)
                            var nearestIdx = 0
                            var bestDist = Float.MAX_VALUE
                            DspConstants.ISO_FREQUENCIES.forEachIndexed { idx, hz ->
                                val x = leftPad + ((ln(hz) - lnMin) / (lnMax - lnMin)) * plotW
                                val d = abs(offset.x - x)
                                if (d < bestDist) {
                                    bestDist = d
                                    nearestIdx = idx
                                }
                            }
                            onSelectBand(nearestIdx)
                        }
                    }
            ) {
                // Subtle low-CPU real-time audio reactive ambient glow layer (isolated from curve recomposition)
                if (dspEnabled && !reducedMotion && visualizerFrameFlow != null) {
                    ReactiveEqAmbientGlowLayer(
                        frameFlow = visualizerFrameFlow,
                        accentPrimary = accentPrimary,
                        accentSecondary = accentSecondary
                    )
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val leftPad = 30.dp.toPx()
                    val rightPad = 8.dp.toPx()
                    val topPad = 8.dp.toPx()
                    val bottomPad = 18.dp.toPx()

                    val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
                    val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                    val maxDbRange = 15f

                    fun dbToY(db: Float): Float {
                        val clamped = db.coerceIn(-maxDbRange, maxDbRange)
                        val norm = (maxDbRange - clamped) / (2f * maxDbRange)
                        return topPad + norm * plotH
                    }

                    val lnMin = ln(20f)
                    val lnMax = ln(20000f)
                    fun hzToX(hz: Float): Float {
                        val norm = ((ln(hz.coerceIn(20f, 20000f)) - lnMin) / (lnMax - lnMin)).coerceIn(0f, 1f)
                        return leftPad + norm * plotW
                    }

                    val labelStyle = TextStyle(
                        color = textMuted,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace
                    )

                    val dotSpacing = 9.dp.toPx()
                    var dotY = topPad + 2.dp.toPx()
                    while (dotY < topPad + plotH) {
                        var dotX = leftPad + 2.dp.toPx()
                        while (dotX < leftPad + plotW) {
                            drawCircle(
                                color = borderSubtle.copy(alpha = 0.32f),
                                radius = 0.65.dp.toPx(),
                                center = Offset(dotX, dotY)
                            )
                            dotX += dotSpacing
                        }
                        dotY += dotSpacing
                    }

                    val dbGrid = floatArrayOf(12f, 6f, 0f, -6f, -12f)
                    for (db in dbGrid) {
                        val y = dbToY(db)
                        val isZero = db == 0f
                        drawLine(
                            color = if (isZero) zeroLineColor else gridLineColor,
                            start = Offset(leftPad, y),
                            end = Offset(leftPad + plotW, y),
                            strokeWidth = if (isZero) 1.4.dp.toPx() else 0.8.dp.toPx()
                        )
                        if (db == 12f || db == 0f || db == -12f) {
                            val txt = if (db > 0) "+12" else if (db < 0) "-12" else "0dB"
                            val measured = textMeasurer.measure(txt, style = labelStyle)
                            drawText(
                                textLayoutResult = measured,
                                topLeft = Offset(0f, y - measured.size.height / 2f)
                            )
                        }
                    }

                    DspConstants.ISO_FREQUENCIES.forEachIndexed { idx, hz ->
                        val x = hzToX(hz)
                        val isSelected = idx == selectedBandIndex
                        drawLine(
                            color = if (isSelected) accentPrimary.copy(alpha = 0.34f) else vertLineColor,
                            start = Offset(x, topPad),
                            end = Offset(x, topPad + plotH),
                            strokeWidth = if (isSelected) 1.2.dp.toPx() else 0.7.dp.toPx()
                        )
                        if (idx % 2 == 0 || idx == 9) {
                            val lbl = DspConstants.ISO_SHORT_LABELS[idx]
                            val measured = textMeasurer.measure(lbl, style = labelStyle)
                            drawText(
                                textLayoutResult = measured,
                                topLeft = Offset(
                                    (x - measured.size.width / 2f).coerceIn(leftPad, size.width - measured.size.width),
                                    topPad + plotH + 3.dp.toPx()
                                )
                            )
                        }
                    }

                    if (dspEnabled && abs(animPreamp) >= 0.3f) {
                        val preY = dbToY(animPreamp)
                        drawLine(
                            color = accentSecondary.copy(alpha = 0.42f),
                            start = Offset(leftPad, preY),
                            end = Offset(leftPad + plotW, preY),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                        )
                    }

                    if (dspEnabled && autoEqCurveDb != null && autoEqCurveDb.isNotEmpty()) {
                        autoEqPath.reset()
                        for (i in sampleFreqs.indices) {
                            val x = hzToX(sampleFreqs[i])
                            val y = dbToY(autoEqCurveDb[i])
                            if (i == 0) autoEqPath.moveTo(x, y) else autoEqPath.lineTo(x, y)
                        }
                        drawPath(
                            path = autoEqPath,
                            color = AccentAmber.copy(alpha = 0.55f),
                            style = Stroke(
                                width = 1.3.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                            )
                        )
                    }

                    val pts = Array(sampleFreqs.size) { i ->
                        Offset(hzToX(sampleFreqs[i]), dbToY(curveDb[i]))
                    }

                    curvePath.reset()
                    fillPath.reset()

                    if (pts.isNotEmpty()) {
                        val zeroY = dbToY(0f)
                        curvePath.moveTo(pts[0].x, pts[0].y)
                        fillPath.moveTo(pts[0].x, zeroY)
                        fillPath.lineTo(pts[0].x, pts[0].y)

                        for (i in 0 until pts.size - 1) {
                            val p0 = pts[(i - 1).coerceAtLeast(0)]
                            val p1 = pts[i]
                            val p2 = pts[i + 1]
                            val p3 = pts[(i + 2).coerceAtMost(pts.lastIndex)]

                            val cp1x = p1.x + (p2.x - p0.x) / 6f
                            val cp1y = (p1.y + (p2.y - p0.y) / 6f).coerceIn(topPad, topPad + plotH)
                            val cp2x = p2.x - (p3.x - p1.x) / 6f
                            val cp2y = (p2.y - (p3.y - p1.y) / 6f).coerceIn(topPad, topPad + plotH)

                            curvePath.cubicTo(cp1x, cp1y, cp2x, cp2y, p2.x, p2.y)
                            fillPath.cubicTo(cp1x, cp1y, cp2x, cp2y, p2.x, p2.y)
                        }

                        fillPath.lineTo(pts.last().x, zeroY)
                        fillPath.close()

                        val activeBrush = if (dspEnabled) {
                            Brush.horizontalGradient(
                                colors = listOf(accentPrimary, accentSecondary, accentPrimary),
                                startX = leftPad,
                                endX = leftPad + plotW
                            )
                        } else {
                            Brush.horizontalGradient(
                                colors = listOf(textMuted, textMuted),
                                startX = leftPad,
                                endX = leftPad + plotW
                            )
                        }

                        val fillBrush = Brush.verticalGradient(
                            colors = if (dspEnabled) {
                                listOf(
                                    accentPrimary.copy(alpha = 0.28f),
                                    accentSecondary.copy(alpha = 0.10f),
                                    accentPrimary.copy(alpha = 0.22f)
                                )
                            } else {
                                listOf(textMuted.copy(alpha = 0.08f), Color.Transparent)
                            },
                            startY = topPad,
                            endY = topPad + plotH
                        )

                        drawPath(path = fillPath, brush = fillBrush)
                        drawPath(
                            path = curvePath,
                            brush = activeBrush,
                            style = Stroke(
                                width = 2.4.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }

                    DspConstants.ISO_FREQUENCIES.forEachIndexed { idx, hz ->
                        val nodeX = hzToX(hz)
                        val nodeY = dbToY(bandCompositeDb[idx])
                        val isSelected = idx == selectedBandIndex
                        val mainColor = if (!dspEnabled) {
                            textMuted
                        } else if (idx < 4) {
                            accentPrimary
                        } else {
                            accentSecondary
                        }

                        if (isSelected) {
                            drawCircle(
                                color = mainColor.copy(alpha = 0.28f),
                                radius = 8.dp.toPx(),
                                center = Offset(nodeX, nodeY)
                            )
                        }
                        drawCircle(
                            color = canvasSurface,
                            radius = if (isSelected) 4.5.dp.toPx() else 3.2.dp.toPx(),
                            center = Offset(nodeX, nodeY)
                        )
                        drawCircle(
                            color = mainColor,
                            radius = if (isSelected) 3.6.dp.toPx() else 2.3.dp.toPx(),
                            center = Offset(nodeX, nodeY)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReactiveEqAmbientGlowLayer(
    frameFlow: StateFlow<VisualizerFrame>,
    accentPrimary: Color,
    accentSecondary: Color
) {
    val frame by frameFlow.collectAsStateWithLifecycle()
    Canvas(modifier = Modifier.fillMaxSize()) {
        if (!frame.isAudioActive) return@Canvas
        val leftPad = 30.dp.toPx()
        val rightPad = 8.dp.toPx()
        val topPad = 8.dp.toPx()
        val bottomPad = 18.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)

        val energy = (frame.overallRms * 0.65f + frame.subBassLevel * 0.35f).coerceIn(0f, 1f)
        if (energy > 0.02f) {
            val ambientRadius = (plotW * (0.38f + energy * 0.22f)).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentPrimary.copy(alpha = 0.14f * energy),
                        accentSecondary.copy(alpha = 0.05f * energy),
                        Color.Transparent
                    ),
                    center = Offset(leftPad + plotW * 0.28f, topPad + plotH * 0.5f),
                    radius = ambientRadius
                ),
                radius = ambientRadius,
                center = Offset(leftPad + plotW * 0.28f, topPad + plotH * 0.5f)
            )
        }

        val bins = frame.spectrum
        val barCount = minOf(24, bins.size)
        if (barCount > 0) {
            val stepX = plotW / barCount.toFloat()
            val barW = (stepX * 0.55f).coerceAtLeast(2f)
            for (i in 0 until barCount) {
                val amp = bins[i].coerceIn(0f, 1f)
                val h = amp * plotH * 0.32f
                if (h > 1.5f) {
                    val x = leftPad + i * stepX + (stepX - barW) * 0.5f
                    drawLine(
                        color = (if (i < 8) accentPrimary else accentSecondary).copy(alpha = 0.14f + amp * 0.12f),
                        start = Offset(x + barW * 0.5f, topPad + plotH),
                        end = Offset(x + barW * 0.5f, topPad + plotH - h),
                        strokeWidth = barW,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}
