package com.equiliser.dsp.ui.livemic

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.equiliser.dsp.ui.theme.AppIcons
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 60fps real-time circular neon pulse ring with radial FFT spectrum spokes.
 * Smoothly expands into a glowing active beacon when `isOnAir == true` and collapses to a
 * calm standby ring when muted.
 */
@Composable
fun LiveMicCircularPulseVisualizer(
    isOnAir: Boolean,
    isSpeaking: Boolean,
    rmsLevel: Float,
    peakLevel: Float,
    spectrum16: List<Float>,
    howlingDetected: Boolean,
    activeColor: Color,
    sizeDp: Dp = 216.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val showSignal = isOnAir && isSpeaking && rmsLevel > 0.0005f
    val normRms = if (showSignal) (rmsLevel * 3.8f).coerceIn(0f, 1f) else 0f
    val normPeak = if (showSignal) (peakLevel * 2.2f).coerceIn(0f, 1f) else 0f

    val animatedRms by animateFloatAsState(
        targetValue = if (showSignal) normRms else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "micRmsAnim"
    )
    val ringScale by animateFloatAsState(
        targetValue = if (showSignal) 1.0f + animatedRms * 0.14f else if (isOnAir) 0.94f else 0.88f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "micRingScale"
    )
    val ringColor by animateColorAsState(
        targetValue = if (howlingDetected) Color(0xFFFF5252) else if (showSignal) activeColor else if (isOnAir) activeColor.copy(alpha = 0.65f) else Color(0xFF475569),
        animationSpec = tween(220),
        label = "micRingColor"
    )

    val infinite = rememberInfiniteTransition(label = "micPulse")
    val pulsePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulsePhase"
    )

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .size(sizeDp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .testTag("live_mic_pulse_toggle_btn"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(sizeDp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension * 0.48f
            val coreR = maxR * 0.56f * ringScale

            // Outer breathing glow ONLY while real human voice is detected (zero jitter in silence)
            if (showSignal) {
                val expandingR = coreR + (maxR - coreR) * pulsePhase
                val expandAlpha = (1f - pulsePhase) * (0.25f + animatedRms * 0.35f)
                drawCircle(
                    color = ringColor.copy(alpha = expandAlpha),
                    radius = expandingR,
                    center = center,
                    style = Stroke(width = 2.5.dp.toPx())
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ringColor.copy(alpha = 0.28f + animatedRms * 0.24f),
                            ringColor.copy(alpha = 0.06f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = maxR * (0.85f + normPeak * 0.15f)
                    ),
                    radius = maxR,
                    center = center
                )
            }

            // 32 radial FFT spectrum spokes — EXACT zero protrusion in silence
            val spokeCount = 32
            val spokeStartR = coreR + 6.dp.toPx()
            val maxSpokeLen = (maxR - spokeStartR - 4.dp.toPx()).coerceAtLeast(8f)
            if (showSignal) {
                for (i in 0 until spokeCount) {
                    val bandIdx = if (i < 16) i else (31 - i)
                    val amp = spectrum16.getOrElse(bandIdx) { 0f }.coerceIn(0f, 1f)
                    if (amp <= 0.001f) continue
                    val angle = (i.toDouble() / spokeCount) * 2.0 * PI - PI / 2.0
                    val cosA = cos(angle).toFloat()
                    val sinA = sin(angle).toFloat()
                    val len = maxSpokeLen * amp * (0.35f + 0.65f * ringScale)
                    val start = Offset(center.x + cosA * spokeStartR, center.y + sinA * spokeStartR)
                    val end = Offset(center.x + cosA * (spokeStartR + len), center.y + sinA * (spokeStartR + len))
                    drawLine(
                        color = ringColor.copy(alpha = 0.45f + amp * 0.55f),
                        start = start,
                        end = end,
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            } else {
                // Calm flat baseline circle when silent or standby
                drawCircle(
                    color = ringColor.copy(alpha = if (isOnAir) 0.20f else 0.12f),
                    radius = spokeStartR,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
            }

            // Core circular button disk
            drawCircle(
                color = Color(0xFF0E131B),
                radius = coreR,
                center = center
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = if (isOnAir) 0.30f else 0.08f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = coreR
                ),
                radius = coreR,
                center = center
            )
            drawCircle(
                color = ringColor.copy(alpha = if (isOnAir) 0.9f else 0.4f),
                radius = coreR,
                center = center,
                style = Stroke(width = if (isOnAir) 3.dp.toPx() else 2.dp.toPx())
            )
        }

        Column(
            modifier = Modifier.scale(if (showSignal) 1f + animatedRms * 0.08f else 0.95f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (isOnAir) AppIcons.Mic else AppIcons.MicOff,
                contentDescription = if (isOnAir) "Mute Live Mic" else "Start Live Mic",
                tint = if (showSignal) ringColor else if (isOnAir) activeColor.copy(alpha = 0.8f) else Color(0xFF94A3B8),
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = when {
                    showSignal -> "ON AIR"
                    isOnAir -> "LISTENING"
                    else -> "STANDBY"
                },
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.4.sp,
                    fontSize = 11.sp
                ),
                color = if (showSignal) Color.White else if (isOnAir) Color(0xFFCBD5E1) else Color(0xFF94A3B8)
            )
        }
    }
}

/**
 * Mirrored 16-band live waveform visualizer driven by real-time FFT amplitude.
 * Renders an exact flat 0.0 horizontal baseline whenever no human voice is detected.
 */
@Composable
fun LiveMicWaveformBar(
    isOnAir: Boolean,
    isSpeaking: Boolean,
    spectrum16: List<Float>,
    activeColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barCount = 32
        val gap = 3.dp.toPx()
        val totalGap = gap * (barCount - 1)
        val barW = ((size.width - totalGap) / barCount).coerceAtLeast(2f)
        val midY = size.height / 2f
        val maxHalfH = size.height * 0.44f
        val flatHalfH = 1.dp.toPx()
        val showSignal = isOnAir && isSpeaking

        if (!showSignal) {
            // Exact flat zero-floor baseline — zero spikes in a silent room
            drawLine(
                color = activeColor.copy(alpha = if (isOnAir) 0.30f else 0.18f),
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            return@Canvas
        }

        for (i in 0 until barCount) {
            val bandIdx = if (i < 16) 15 - i else i - 16
            val raw = spectrum16.getOrElse(bandIdx) { 0f }.coerceIn(0f, 1f)
            val halfH = if (raw <= 0.001f) flatHalfH else (maxHalfH * raw).coerceAtLeast(flatHalfH)
            val x = i * (barW + gap)
            drawRoundRect(
                color = activeColor.copy(alpha = if (raw <= 0.001f) 0.25f else 0.40f + raw * 0.60f),
                topLeft = Offset(x, midY - halfH),
                size = Size(barW, halfH * 2f),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}
