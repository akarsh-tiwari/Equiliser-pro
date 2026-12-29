package com.equiliser.dsp.ui.components

import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.R
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.model.VisualizerPalette
import com.equiliser.dsp.model.VisualizerStyle
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.EquiliserThemeTokens
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private data class PaletteColors(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color
)

private fun resolvePalette(
    palette: VisualizerPalette,
    bassEnergy: Float,
    tokens: EquiliserThemeTokens
): PaletteColors {
    return when (palette) {
        VisualizerPalette.MATCH_THEME -> PaletteColors(
            primary = tokens.accentPrimary,
            secondary = tokens.accentSecondary,
            tertiary = Color(
                red = ((tokens.accentPrimary.red + 1f) * 0.5f).coerceIn(0f, 1f),
                green = ((tokens.accentPrimary.green + 1f) * 0.5f).coerceIn(0f, 1f),
                blue = ((tokens.accentPrimary.blue + 1f) * 0.5f).coerceIn(0f, 1f)
            )
        )
        VisualizerPalette.CYAN_EMERALD -> PaletteColors(
            primary = Color(0xFF00E5FF),
            secondary = Color(0xFF00E676),
            tertiary = Color(0xFF18FFFF)
        )
        VisualizerPalette.NEON_PURPLE_PINK -> PaletteColors(
            primary = Color(0xFFD500F9),
            secondary = Color(0xFFFF4081),
            tertiary = Color(0xFF7C4DFF)
        )
        VisualizerPalette.FIRE_GOLD -> PaletteColors(
            primary = Color(0xFFFFB300),
            secondary = Color(0xFFFF3D00),
            tertiary = Color(0xFFFFEA00)
        )
        VisualizerPalette.ADAPTIVE_ACCENT -> {
            if (bassEnergy > 0.52f) {
                PaletteColors(Color(0xFFFF4081), Color(0xFF00E5FF), Color(0xFFFFD600))
            } else {
                PaletteColors(tokens.accentSecondary, Color(0xFF536DFE), tokens.accentPrimary)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LiveVisualizerCard(
    frameFlow: StateFlow<VisualizerFrame>,
    enabled: Boolean,
    style: VisualizerStyle,
    palette: VisualizerPalette,
    sensitivity: Float,
    smoothing: Float,
    hasRecordAudioPermission: Boolean,
    syntheticFallback: Boolean = false,
    onSyntheticFallbackChange: (Boolean) -> Unit = {},
    onToggleEnabled: (Boolean) -> Unit,
    onSelectStyle: (VisualizerStyle) -> Unit,
    onSelectPalette: (VisualizerPalette) -> Unit,
    onSensitivityChange: (Float) -> Unit,
    onSmoothingChange: (Float) -> Unit,
    onRequestAudioPermission: () -> Unit,
    onUiTap: (View?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val view = LocalView.current
    var showSettings by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = tokens.cardSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = AppIcons.Equalizer,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.header_live_visualizer),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = style.title,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentSecondary
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (showSettings) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.elevatedSurface)
                            .clickable {
                                onUiTap(view)
                                showSettings = !showSettings
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (showSettings) "Hide Tune" else "Tune",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (showSettings) tokens.accentPrimary else tokens.textSecondary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Switch(
                        checked = enabled,
                        onCheckedChange = {
                            onUiTap(view)
                            onToggleEnabled(it)
                        },
                        modifier = Modifier.testTag("visualizer_toggle_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                            checkedTrackColor = tokens.accentPrimary,
                            uncheckedThumbColor = tokens.textSecondary,
                            uncheckedTrackColor = tokens.elevatedSurface,
                            uncheckedBorderColor = tokens.borderSubtle
                        )
                    )
                }
            }

            if (enabled) {
                Spacer(modifier = Modifier.height(12.dp))

                // Isolated 60fps Canvas sub-composable so slider cards never recompose on FFT ticks
                VisualizerCanvasViewport(
                    frameFlow = frameFlow,
                    style = style,
                    palette = palette,
                    hasRecordAudioPermission = hasRecordAudioPermission,
                    onRequestAudioPermission = {
                        onUiTap(view)
                        onRequestAudioPermission()
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Smooth scrollable mode selector strip (never clips the 4th+ chip)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(VisualizerStyle.entries) { mode ->
                        val selected = mode == style
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onUiTap(view)
                                onSelectStyle(mode)
                            },
                            label = {
                                Text(
                                    text = mode.shortLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.16f),
                                selectedLabelColor = tokens.accentPrimary,
                                containerColor = tokens.elevatedSurface,
                                labelColor = tokens.textSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = tokens.borderSubtle,
                                selectedBorderColor = tokens.accentPrimary.copy(alpha = 0.55f)
                            )
                        )
                    }
                }

                if (showSettings) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = tokens.elevatedSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, tokens.borderSubtle)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StudioPrecisionSlider(
                                label = "Sensitivity",
                                value = sensitivity,
                                valueRange = 0.4f..2.5f,
                                valueLabel = String.format(Locale.US, "%.2fx", sensitivity),
                                onValueChange = onSensitivityChange,
                                sliderTestTag = "visualizer_sensitivity_slider"
                            )

                            StudioPrecisionSlider(
                                label = "Response Speed (60Hz)",
                                value = smoothing,
                                valueRange = 0.15f..0.85f,
                                valueLabel = String.format(Locale.US, "%d%%", (smoothing * 100f).toInt()),
                                onValueChange = onSmoothingChange,
                                accentStart = tokens.accentSecondary,
                                accentEnd = tokens.accentPrimary,
                                sliderTestTag = "visualizer_smoothing_slider"
                            )

                            Text(
                                text = "COLOR PALETTE",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                VisualizerPalette.entries.forEach { pal ->
                                    val sel = pal == palette
                                    FilterChip(
                                        selected = sel,
                                        onClick = {
                                            onUiTap(view)
                                            onSelectPalette(pal)
                                        },
                                        label = { Text(pal.title, style = MaterialTheme.typography.labelSmall) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.18f),
                                            selectedLabelColor = tokens.accentSecondary,
                                            containerColor = tokens.cardSurface,
                                            labelColor = tokens.textSecondary
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = sel,
                                            borderColor = tokens.borderSubtle,
                                            selectedBorderColor = tokens.accentSecondary.copy(alpha = 0.7f)
                                        )
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "DRM / Offload Pulse Fallback",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (syntheticFallback) {
                                            "ON: Auto-pulses on Spotify/YouTube DRM/offload audio; AI EQ still uses real PCM only"
                                        } else {
                                            "OFF: Animates strictly on real audible PCM"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textMuted
                                    )
                                }
                                Switch(
                                    checked = syntheticFallback,
                                    onCheckedChange = {
                                        onUiTap(view)
                                        onSyntheticFallbackChange(it)
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                                        checkedTrackColor = tokens.accentPrimary,
                                        uncheckedThumbColor = tokens.textSecondary,
                                        uncheckedTrackColor = tokens.elevatedSurface,
                                        uncheckedBorderColor = tokens.borderSubtle
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VisualizerCanvasViewport(
    frameFlow: StateFlow<VisualizerFrame>,
    style: VisualizerStyle,
    palette: VisualizerPalette,
    hasRecordAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit
) {
    val frame by frameFlow.collectAsStateWithLifecycle()
    val tokens = LocalEquiliserTokens.current
    val colors = resolvePalette(palette, frame.subBassLevel, tokens)
    val pathA = remember { Path() }
    val pathB = remember { Path() }
    val gridLineColor = tokens.borderSubtle.copy(alpha = 0.55f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(tokens.canvasSurface, tokens.cardSurface.copy(alpha = 0.65f))
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 10.dp)) {
            // Subtle studio horizontal dB grid lines (0 dB, -12 dB, -24 dB, -36 dB)
            val lines = 4
            for (i in 0 until lines) {
                val y = size.height * (i.toFloat() / (lines - 1).toFloat())
                drawLine(
                    color = gridLineColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.75.dp.toPx()
                )
            }
            when (style) {
                VisualizerStyle.CLASSIC_BARS -> drawClassicSpectrumBars(frame, colors)
                VisualizerStyle.CIRCULAR_HALO -> drawCircularRadialHalo(frame, colors)
                VisualizerStyle.SUB_BASS_EARTHQUAKE -> drawSubBassEarthquake(frame, colors, pathA)
                VisualizerStyle.BEZIER_FLUID_WAVE -> drawBezierFluidWaves(frame, colors, pathA, pathB)
                VisualizerStyle.MIRROR_SYMMETRICAL -> drawMirrorSymmetricalBars(frame, colors)
                VisualizerStyle.PARTICLE_STARBURST -> drawParticleStarburst(frame, colors)
                VisualizerStyle.RETRO_LED_VU -> drawRetroLedMatrix(frame)
                VisualizerStyle.MINIMAL_VOCAL_LINE -> drawMinimalVocalLine(frame, colors, pathA)
            }
        }

        // Inline CTA when RECORD_AUDIO permission is missing (Bug 3 root-cause UX fix)
        if (!hasRecordAudioPermission) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(tokens.bgTop.copy(alpha = 0.78f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Live Audio Capture Needed",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = onRequestAudioPermission,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("enable_audio_capture_cta"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accentPrimary,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Mic,
                            contentDescription = "Enable audio capture",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Enable Audio Capture",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
            }
        }

        // Live FPS / status pill in top-right corner of glass viewport
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
            color = tokens.bgTop.copy(alpha = 0.82f),
            shape = RoundedCornerShape(50),
            border = BorderStroke(
                1.dp,
                if (frame.isAudioActive) tokens.accentSecondary.copy(alpha = 0.45f) else tokens.borderSubtle
            )
        ) {
            Text(
                text = when {
                    !hasRecordAudioPermission && !frame.isAudioActive -> "PERMISSION NEEDED"
                    !frame.isAudioActive -> "IDLE • NO AUDIO"
                    else -> "LIVE FFT • 60FPS"
                },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = if (frame.isAudioActive) tokens.accentSecondary else tokens.textMuted
            )
        }
    }
}

private fun DrawScope.drawClassicSpectrumBars(frame: VisualizerFrame, colors: PaletteColors) {
    val bins = frame.spectrum
    val peaks = frame.peakHold
    val n = bins.size
    if (n == 0) return

    val gap = 3.dp.toPx()
    val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(2f)
    val brush = Brush.verticalGradient(
        colors = listOf(colors.tertiary, colors.primary, colors.secondary),
        startY = 0f,
        endY = size.height
    )

    for (i in 0 until n) {
        val x = i * (barW + gap)
        val amp = bins[i].coerceIn(0f, 1f)
        if (!frame.isAudioActive && amp <= 0.004f) {
            drawRoundRect(
                color = colors.primary.copy(alpha = 0.22f),
                topLeft = Offset(x, size.height - 1.5.dp.toPx()),
                size = Size(barW, 1.5.dp.toPx()),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
            continue
        }
        val h = (amp * size.height * 0.92f).coerceAtLeast(2.dp.toPx())
        val topY = size.height - h
        drawRoundRect(
            brush = brush,
            topLeft = Offset(x, topY),
            size = Size(barW, h),
            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
        )

        val peakH = (peaks[i].coerceIn(0f, 1f) * size.height * 0.94f)
        val capY = (size.height - peakH - 3.dp.toPx()).coerceIn(0f, size.height - 2.dp.toPx())
        drawRoundRect(
            color = colors.tertiary.copy(alpha = 0.9f),
            topLeft = Offset(x, capY),
            size = Size(barW, 2.2.dp.toPx()),
            cornerRadius = CornerRadius(2f, 2f)
        )
    }
}

private fun DrawScope.drawCircularRadialHalo(frame: VisualizerFrame, colors: PaletteColors) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val minDim = min(size.width, size.height)
    if (minDim <= 1f) return
    val baseR = (minDim * (0.22f + frame.subBassLevel * 0.08f)).coerceAtLeast(1f)
    val maxSpike = minDim * 0.25f

    // Outer ambient halo bloom
    drawCircle(
        color = colors.primary.copy(alpha = 0.12f + frame.subBassLevel * 0.20f),
        radius = baseR * 1.45f,
        center = Offset(cx, cy)
    )
    // Center core orb
    val innerGlowRadius = (baseR * 1.15f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(colors.secondary.copy(alpha = 0.65f), colors.primary.copy(alpha = 0.15f), Color.Transparent),
            center = Offset(cx, cy),
            radius = innerGlowRadius
        ),
        radius = innerGlowRadius,
        center = Offset(cx, cy)
    )
    drawCircle(
        color = colors.primary,
        radius = baseR,
        center = Offset(cx, cy),
        style = Stroke(width = 2.dp.toPx())
    )

    val bins = frame.spectrum
    val totalSpikes = bins.size * 2
    for (i in 0 until totalSpikes) {
        val binIdx = if (i < bins.size) i else (totalSpikes - 1 - i)
        val amp = bins[binIdx].coerceIn(0f, 1f)
        val angle = (i.toFloat() / totalSpikes.toFloat()) * (2f * PI.toFloat()) + frame.phaseRad * 0.5f
        val rStart = baseR + 3.dp.toPx()
        val rEnd = rStart + amp * maxSpike
        val sx = cx + cos(angle) * rStart
        val sy = cy + sin(angle) * rStart
        val ex = cx + cos(angle) * rEnd
        val ey = cy + sin(angle) * rEnd
        drawLine(
            color = if (i % 2 == 0) colors.primary else colors.secondary,
            start = Offset(sx, sy),
            end = Offset(ex, ey),
            strokeWidth = 2.4.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawSubBassEarthquake(frame: VisualizerFrame, colors: PaletteColors, path: Path) {
    val midY = size.height / 2f
    val bass = frame.subBassLevel
    // Concentric sub-bass shockwave ellipses
    if (bass > 0.08f) {
        drawCircle(
            color = colors.secondary.copy(alpha = bass * 0.18f),
            radius = size.height * (0.28f + bass * 0.45f),
            center = Offset(size.width / 2f, midY),
            style = Stroke(width = (2f + bass * 6f).dp.toPx())
        )
    }

    val wave = frame.waveform
    if (wave.isEmpty()) return
    path.reset()
    val stepX = size.width / (wave.size - 1).coerceAtLeast(1)
    val ampScale = size.height * (0.20f + bass * 0.34f)
    for (i in wave.indices) {
        val x = i * stepX
        val lowShake = sin(i * 0.35f + frame.phaseRad * 3f) * bass * size.height * 0.16f
        val y = (midY + wave[i] * ampScale + lowShake).coerceIn(4f, size.height - 4f)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }

    // Heavy outer glow stroke + crisp inner core
    drawPath(
        path = path,
        color = colors.primary.copy(alpha = 0.28f + bass * 0.32f),
        style = Stroke(width = (5f + bass * 8f).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
    drawPath(
        path = path,
        brush = Brush.horizontalGradient(listOf(colors.secondary, colors.primary, colors.tertiary)),
        style = Stroke(width = (2.4f + bass * 2.6f).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

private fun DrawScope.drawBezierFluidWaves(
    frame: VisualizerFrame,
    colors: PaletteColors,
    curvePath: Path,
    fillPath: Path
) {
    val bins = frame.spectrum
    if (bins.size < 4) return
    val baseLineY = size.height * 0.88f

    val layerConfigs = listOf(
        Triple(colors.secondary.copy(alpha = 0.55f), 0.65f, 1.3f),
        Triple(colors.tertiary.copy(alpha = 0.65f), 0.82f, -0.9f),
        Triple(colors.primary, 1.0f, 0.0f)
    )

    for ((col, heightMul, phaseShift) in layerConfigs) {
        val count = 16
        val pts = Array(count) { idx ->
            val x = idx.toFloat() / (count - 1).toFloat() * size.width
            val binVal = bins[(idx * 2).coerceIn(0, bins.lastIndex)]
            val fluidMod = 0.85f + 0.15f * sin(frame.phaseRad * 2f + idx * 0.6f + phaseShift)
            val y = (baseLineY - binVal * size.height * 0.76f * heightMul * fluidMod).coerceIn(6f, baseLineY)
            Offset(x, y)
        }

        curvePath.reset()
        fillPath.reset()
        curvePath.moveTo(pts[0].x, pts[0].y)
        fillPath.moveTo(pts[0].x, baseLineY)
        fillPath.lineTo(pts[0].x, pts[0].y)

        for (i in 0 until pts.size - 1) {
            val p0 = pts[(i - 1).coerceAtLeast(0)]
            val p1 = pts[i]
            val p2 = pts[i + 1]
            val p3 = pts[(i + 2).coerceAtMost(pts.lastIndex)]
            val cp1x = p1.x + (p2.x - p0.x) / 6f
            val cp1y = p1.y + (p2.y - p0.y) / 6f
            val cp2x = p2.x - (p3.x - p1.x) / 6f
            val cp2y = p2.y - (p3.y - p1.y) / 6f
            curvePath.cubicTo(cp1x, cp1y, cp2x, cp2y, p2.x, p2.y)
            fillPath.cubicTo(cp1x, cp1y, cp2x, cp2y, p2.x, p2.y)
        }
        fillPath.lineTo(pts.last().x, baseLineY)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(col.copy(alpha = 0.24f), Color.Transparent),
                startY = 0f,
                endY = baseLineY
            )
        )
        drawPath(
            path = curvePath,
            color = col,
            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

private fun DrawScope.drawMirrorSymmetricalBars(frame: VisualizerFrame, colors: PaletteColors) {
    val bins = frame.spectrum
    val n = bins.size
    if (n == 0) return
    val centerY = size.height / 2f
    val gap = 2.5.dp.toPx()
    val totalCols = n
    val barW = ((size.width - gap * (totalCols - 1)) / totalCols).coerceAtLeast(2f)

    // Center horizon line
    drawLine(
        color = colors.primary.copy(alpha = 0.22f),
        start = Offset(0f, centerY),
        end = Offset(size.width, centerY),
        strokeWidth = 1.dp.toPx()
    )

    for (i in 0 until totalCols) {
        // Center-outward frequency mapping so sub-bass anchors the center spine
        val distFromCenter = kotlin.math.abs(i - (totalCols - 1) / 2f) / (totalCols / 2f)
        val binIdx = (distFromCenter * (n - 1)).toInt().coerceIn(0, n - 1)
        val halfH = (bins[binIdx].coerceIn(0.02f, 1f) * (size.height * 0.46f)).coerceAtLeast(2.dp.toPx())
        val x = i * (barW + gap)

        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(colors.tertiary, colors.primary, colors.secondary),
                startY = centerY - halfH,
                endY = centerY + halfH
            ),
            topLeft = Offset(x, centerY - halfH),
            size = Size(barW, halfH * 2f),
            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
        )
    }
}

private fun DrawScope.drawParticleStarburst(frame: VisualizerFrame, colors: PaletteColors) {
    val bins = frame.spectrum
    val n = bins.size
    if (n == 0) return

    val stepX = size.width / n
    for (i in 0 until n) {
        val amp = bins[i].coerceIn(0.02f, 1f)
        val x = stepX * (i + 0.5f)
        val floatDrift = sin(frame.phaseRad * 1.7f + i * 0.9f) * 8.dp.toPx()
        val y = (size.height * (0.86f - amp * 0.74f) + floatDrift).coerceIn(8.dp.toPx(), size.height - 8.dp.toPx())
        val radius = (2.5f + amp * 5.5f).dp.toPx()
        val col = when {
            i < 8 -> colors.primary
            i < 20 -> colors.secondary
            else -> colors.tertiary
        }

        // Glow halo
        drawCircle(
            color = col.copy(alpha = 0.22f + amp * 0.28f),
            radius = radius * 2.1f,
            center = Offset(x, y)
        )
        // Bright particle core
        drawCircle(
            color = col,
            radius = radius,
            center = Offset(x, y)
        )
        // Subtle vertical trail stem
        drawLine(
            brush = Brush.verticalGradient(listOf(col.copy(alpha = 0.45f), Color.Transparent), startY = y, endY = size.height),
            start = Offset(x, y + radius),
            end = Offset(x, size.height),
            strokeWidth = 1.2.dp.toPx()
        )
    }
}

private fun DrawScope.drawRetroLedMatrix(frame: VisualizerFrame) {
    val cols = 16
    val rows = 10
    val bins = frame.spectrum
    val colGap = 4.dp.toPx()
    val rowGap = 3.dp.toPx()
    val cellW = ((size.width - colGap * (cols - 1)) / cols).coerceAtLeast(3f)
    val cellH = ((size.height - rowGap * (rows - 1)) / rows).coerceAtLeast(3f)

    for (c in 0 until cols) {
        val bIdx = (c * 2).coerceIn(0, bins.lastIndex)
        val activeRows = (bins[bIdx] * rows).toInt().coerceIn(0, rows)
        val peakRow = (frame.peakHold[bIdx] * rows).toInt().coerceIn(0, rows - 1)
        val x = c * (cellW + colGap)

        for (r in 0 until rows) {
            val y = size.height - (r + 1) * cellH - r * rowGap
            val isLit = r < activeRows || (r == peakRow && frame.peakHold[bIdx] > 0.08f)
            val baseColor = when {
                r >= 8 -> AccentCoralRed
                r >= 6 -> AccentAmber
                else -> AccentEmerald
            }
            drawRoundRect(
                color = if (isLit) baseColor else Color(0xFF10171E),
                topLeft = Offset(x, y),
                size = Size(cellW, cellH),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }
    }
}

private fun DrawScope.drawMinimalVocalLine(frame: VisualizerFrame, colors: PaletteColors, path: Path) {
    val wave = frame.waveform
    if (wave.isEmpty()) return
    val midY = size.height / 2f
    path.reset()

    val count = wave.size
    val stepX = size.width / (count - 1).coerceAtLeast(1)
    val vocalBoost = 0.28f + frame.vocalMidLevel * 0.55f

    for (i in 0 until count) {
        val x = i * stepX
        // Gentle tapered window so left and right ends anchor gracefully to 0 line
        val window = sin((i.toFloat() / (count - 1).toFloat()) * PI.toFloat())
        val y = midY + wave[i] * size.height * vocalBoost * window
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }

    drawPath(
        path = path,
        color = colors.primary.copy(alpha = 0.25f),
        style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
    drawPath(
        path = path,
        brush = Brush.horizontalGradient(listOf(colors.secondary, colors.tertiary, colors.primary)),
        style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}
