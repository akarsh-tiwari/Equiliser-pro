package com.equiliser.dsp.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.model.EdgeColorTheme
import com.equiliser.dsp.model.EdgeTriggerMode
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale
import kotlin.math.roundToInt

private val EDGE_SWATCH_PALETTE = listOf(
    0xFF00E5FFL,
    0xFFFF2E93L,
    0xFF00E676L,
    0xFFD500F9L,
    0xFFFF1744L,
    0xFFFFB300L,
    0xFFFFEA00L,
    0xFF536DFEL
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EdgeGlowCustomizerSheet(
    config: PersistedDspConfig,
    canDrawOverlays: Boolean,
    onDismiss: () -> Unit,
    onToggleOverlayOverOtherApps: (Boolean) -> Unit,
    onTriggerModeChange: (EdgeTriggerMode) -> Unit,
    onColorThemeChange: (EdgeColorTheme) -> Unit,
    onCustomStop1Change: (Long) -> Unit,
    onCustomStop2Change: (Long) -> Unit,
    onCustomStop3Change: (Long) -> Unit,
    onUseThreeStopsChange: (Boolean) -> Unit,
    onBassColorChange: (Long) -> Unit,
    onVocalColorChange: (Long) -> Unit,
    onThicknessChange: (Float) -> Unit,
    onCornerRadiusChange: (Float) -> Unit,
    onGlowBlurChange: (Float) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onPulseSensitivityChange: (Float) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onUiTap: (android.view.View?) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val view = LocalView.current
    var activeStopIndex by remember { mutableIntStateOf(0) }
    var activeSplitChannel by remember { mutableIntStateOf(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = AppIcons.AutoAwesome,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "4-Sided Edge-Glow Customizer",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Multi-stop gradients, bass/vocal split & geometry match",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                }
                IconButton(onClick = {
                    onUiTap(view)
                    onDismiss()
                }) {
                    Icon(AppIcons.Close, contentDescription = "Close Customizer", tint = tokens.textSecondary)
                }
            }

            // Live Mini Geometry & Palette Preview Strip
            EdgeGlowMiniPreview(config = config)

            // Outside-App Overlay Switch
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Overlay Over Other Apps",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = if (config.edgeOverlayOverOtherApps && canDrawOverlays) {
                                "Active outside Equiliser while playback runs (auto-detaches when paused)"
                            } else {
                                "In-App glow only • Zero notification badge"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted
                        )
                    }
                    Switch(
                        checked = config.edgeOverlayOverOtherApps && canDrawOverlays,
                        onCheckedChange = {
                            onUiTap(view)
                            onToggleOverlayOverOtherApps(it)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                            checkedTrackColor = tokens.accentPrimary
                        )
                    )
                }
            }

            // Trigger Mode
            Text("AUDIO TRIGGER BAND", style = MaterialTheme.typography.labelSmall, color = tokens.textMuted)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                EdgeTriggerMode.entries.forEach { mode ->
                    val sel = mode == config.edgeTriggerMode
                    FilterChip(
                        selected = sel,
                        onClick = {
                            onUiTap(view)
                            onTriggerModeChange(mode)
                        },
                        label = { Text(mode.title, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.18f),
                            selectedLabelColor = tokens.accentPrimary
                        )
                    )
                }
            }

            // Palette Theme Mode
            Text("COLOR ENGINE & PALETTE", style = MaterialTheme.typography.labelSmall, color = tokens.textMuted)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                EdgeColorTheme.entries.forEach { theme ->
                    val sel = theme == config.edgeColorTheme
                    FilterChip(
                        selected = sel,
                        onClick = {
                            onUiTap(view)
                            onColorThemeChange(theme)
                        },
                        label = { Text(theme.title, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.18f),
                            selectedLabelColor = tokens.accentSecondary
                        )
                    )
                }
            }

            if (config.edgeColorTheme == EdgeColorTheme.CUSTOM) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = tokens.elevatedSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "3-Stop Smooth Edge Gradient",
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.textPrimary
                            )
                            Switch(
                                checked = config.edgeUseThreeStops,
                                onCheckedChange = {
                                    onUiTap(view)
                                    onUseThreeStopsChange(it)
                                    if (!it && activeStopIndex > 1) activeStopIndex = 1
                                },
                                colors = SwitchDefaults.colors(checkedTrackColor = tokens.accentPrimary)
                            )
                        }

                        val stopCount = if (config.edgeUseThreeStops) 3 else 2
                        val stops = listOf(
                            config.edgeCustomColorArgb,
                            config.edgeCustomStop2Argb,
                            config.edgeCustomStop3Argb
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (i in 0 until stopCount) {
                                val selected = activeStopIndex == i
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        onUiTap(view)
                                        activeStopIndex = i
                                    },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(Color(stops[i].toInt() or -0x1000000))
                                        )
                                    },
                                    label = { Text("Stop ${i + 1}", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }

                        val currentStopColor = stops[activeStopIndex.coerceIn(0, stopCount - 1)]
                        ColorSwatchAndHuePicker(
                            selectedArgb = currentStopColor,
                            onSelectArgb = { picked ->
                                when (activeStopIndex) {
                                    0 -> onCustomStop1Change(picked)
                                    1 -> onCustomStop2Change(picked)
                                    else -> onCustomStop3Change(picked)
                                }
                            }
                        )
                    }
                }
            } else if (config.edgeColorTheme == EdgeColorTheme.SPLIT_BASS_VOCAL) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = tokens.elevatedSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = activeSplitChannel == 0,
                                onClick = {
                                    onUiTap(view)
                                    activeSplitChannel = 0
                                },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(Color(config.edgeBassColorArgb.toInt() or -0x1000000))
                                    )
                                },
                                label = { Text("Bass Color (20–150 Hz)", style = MaterialTheme.typography.labelSmall) }
                            )
                            FilterChip(
                                selected = activeSplitChannel == 1,
                                onClick = {
                                    onUiTap(view)
                                    activeSplitChannel = 1
                                },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(Color(config.edgeVocalColorArgb.toInt() or -0x1000000))
                                    )
                                },
                                label = { Text("Vocal Color (1–8 kHz)", style = MaterialTheme.typography.labelSmall) }
                            )
                        }

                        ColorSwatchAndHuePicker(
                            selectedArgb = if (activeSplitChannel == 0) config.edgeBassColorArgb else config.edgeVocalColorArgb,
                            onSelectArgb = { picked ->
                                if (activeSplitChannel == 0) onBassColorChange(picked) else onVocalColorChange(picked)
                            }
                        )
                    }
                }
            }

            // Geometry & Reactivity Sliders
            LabeledSheetSlider(
                label = "Border Thickness",
                valueText = String.format(Locale.US, "%.1f dp", config.edgeThicknessDp),
                value = config.edgeThicknessDp,
                range = 1.0f..8.0f,
                accent = tokens.accentPrimary,
                onValueChange = { onThicknessChange(((it * 10f).roundToInt()) / 10f) }
            )

            LabeledSheetSlider(
                label = "Corner Radius Match",
                valueText = if (config.edgeCornerRadiusDp <= 0.5f) "Auto (Display)" else String.format(Locale.US, "%.0f dp", config.edgeCornerRadiusDp),
                value = config.edgeCornerRadiusDp,
                range = 0f..48f,
                accent = tokens.accentSecondary,
                onValueChange = { onCornerRadiusChange(it.roundToInt().toFloat()) }
            )

            LabeledSheetSlider(
                label = "Glow Blur Spread",
                valueText = String.format(Locale.US, "%.0f dp", config.edgeGlowBlurDp),
                value = config.edgeGlowBlurDp,
                range = 0f..28f,
                accent = tokens.accentPrimary,
                onValueChange = { onGlowBlurChange(it.roundToInt().toFloat()) }
            )

            LabeledSheetSlider(
                label = "Opacity / Brightness",
                valueText = "${(config.edgeOpacity * 100f).roundToInt()}%",
                value = config.edgeOpacity,
                range = 0.15f..1.0f,
                accent = tokens.accentSecondary,
                onValueChange = onOpacityChange
            )

            LabeledSheetSlider(
                label = "Beat Pulse Sensitivity",
                valueText = String.format(Locale.US, "%.2fx", config.edgePulseSensitivity),
                value = config.edgePulseSensitivity,
                range = 0.4f..2.5f,
                accent = tokens.accentPrimary,
                onValueChange = onPulseSensitivityChange
            )

            LabeledSheetSlider(
                label = "Shimmer Flow Speed",
                valueText = String.format(Locale.US, "%.1fx", config.edgeSpeed),
                value = config.edgeSpeed,
                range = 0.3f..2.5f,
                accent = tokens.accentSecondary,
                onValueChange = onSpeedChange
            )

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@Composable
private fun EdgeGlowMiniPreview(config: PersistedDspConfig) {
    val tokens = LocalEquiliserTokens.current
    val previewColors = remember(
        config.edgeColorTheme,
        config.edgeCustomColorArgb,
        config.edgeCustomStop2Argb,
        config.edgeCustomStop3Argb,
        config.edgeUseThreeStops,
        config.edgeBassColorArgb,
        config.edgeVocalColorArgb,
        tokens.accentPrimary,
        tokens.accentSecondary
    ) {
        when (config.edgeColorTheme) {
            EdgeColorTheme.ADAPTIVE_THEME -> listOf(tokens.accentPrimary, tokens.accentSecondary, tokens.accentPrimary)
            EdgeColorTheme.CYBER_CYAN -> listOf(Color(0xFF00E5FF), Color(0xFF00E676), Color(0xFF00E5FF))
            EdgeColorTheme.RGB_SPECTRUM -> listOf(Color(0xFFFF1744), Color(0xFFFFEA00), Color(0xFF00E676), Color(0xFF00E5FF), Color(0xFFD500F9))
            EdgeColorTheme.BASS_RED_GOLD -> listOf(Color(0xFFFF1744), Color(0xFFFF9100), Color(0xFFFFD600))
            EdgeColorTheme.AMOLED_WHITE -> listOf(Color.White, Color(0xFFE0F7FA), Color.White)
            EdgeColorTheme.SPLIT_BASS_VOCAL -> listOf(
                Color(config.edgeVocalColorArgb.toInt() or -0x1000000),
                Color(config.edgeBassColorArgb.toInt() or -0x1000000),
                Color(config.edgeVocalColorArgb.toInt() or -0x1000000)
            )
            EdgeColorTheme.CUSTOM -> {
                val c1 = Color(config.edgeCustomColorArgb.toInt() or -0x1000000)
                val c2 = Color(config.edgeCustomStop2Argb.toInt() or -0x1000000)
                val c3 = Color(config.edgeCustomStop3Argb.toInt() or -0x1000000)
                if (config.edgeUseThreeStops) listOf(c1, c2, c3, c1) else listOf(c1, c2, c1)
            }
            EdgeColorTheme.ESPORTS_RGB_PULSE -> listOf(
                Color(0xFFFF0055),
                Color(0xFF00F5FF),
                Color(0xFF76FF03),
                Color(0xFF7C4DFF),
                Color(0xFFFF0055)
            )
            EdgeColorTheme.RAZOR_TOXIC_LIME -> listOf(
                Color(0xFF00E676),
                Color(0xFF76FF03),
                Color(0xFF00BFA5),
                Color(0xFF00E676)
            )
            EdgeColorTheme.PLASMA_FPS_VIOLET -> listOf(
                Color(0xFFD500F9),
                Color(0xFF651FFF),
                Color(0xFF00E5FF),
                Color(0xFFFF2E93)
            )
            EdgeColorTheme.STEALTH_CRIMSON_HUD -> listOf(
                Color(0xFFFF1744),
                Color(0xFFD50000),
                Color(0xFFFF6D00),
                Color(0xFFFF1744)
            )
            EdgeColorTheme.STUDIO_PULSE -> listOf(
                Color(0xFFFF7A2F),
                Color(0xFF14B8A6),
                Color(0xFFFF7A2F)
            )
            EdgeColorTheme.OBSIDIAN_HALO -> listOf(
                Color(0xFF334155),
                Color(0xFF64748B),
                Color(0xFF14B8A6),
                Color(0xFF38BDF8),
                Color(0xFF334155)
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF05070B))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radiusPx = (if (config.edgeCornerRadiusDp <= 0.5f) 16f else config.edgeCornerRadiusDp).coerceIn(4f, 48f) * density * 0.55f
            val strokePx = config.edgeThicknessDp.coerceIn(1f, 8f) * density
            val glowExtra = (config.edgeGlowBlurDp.coerceIn(0f, 28f) * 0.45f) * density
            if (config.edgeColorTheme == EdgeColorTheme.STUDIO_PULSE) {
                val rimBrush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color(0xFF14B8A6), Color(0xFFFF7A2F), Color(0xFF14B8A6), Color.Transparent)
                )
                val insetX = strokePx * 0.6f + 2f
                val insetY = size.height * 0.12f
                if (glowExtra > 1f) {
                    drawLine(
                        brush = rimBrush,
                        start = Offset(insetX, insetY),
                        end = Offset(insetX, size.height - insetY),
                        strokeWidth = strokePx + glowExtra * 0.85f,
                        alpha = (config.edgeOpacity * 0.34f).coerceIn(0.05f, 0.45f)
                    )
                    drawLine(
                        brush = rimBrush,
                        start = Offset(size.width - insetX, insetY),
                        end = Offset(size.width - insetX, size.height - insetY),
                        strokeWidth = strokePx + glowExtra * 0.85f,
                        alpha = (config.edgeOpacity * 0.34f).coerceIn(0.05f, 0.45f)
                    )
                }
                drawLine(
                    brush = rimBrush,
                    start = Offset(insetX, insetY),
                    end = Offset(insetX, size.height - insetY),
                    strokeWidth = strokePx,
                    alpha = config.edgeOpacity.coerceIn(0.15f, 1.0f)
                )
                drawLine(
                    brush = rimBrush,
                    start = Offset(size.width - insetX, insetY),
                    end = Offset(size.width - insetX, size.height - insetY),
                    strokeWidth = strokePx,
                    alpha = config.edgeOpacity.coerceIn(0.15f, 1.0f)
                )
            } else {
                val brush = Brush.sweepGradient(
                    colors = previewColors,
                    center = Offset(size.width * 0.5f, size.height * 0.5f)
                )
                val drawStroke = if (config.edgeColorTheme == EdgeColorTheme.OBSIDIAN_HALO) strokePx * 0.65f else strokePx
                if (glowExtra > 1f) {
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(drawStroke * 0.5f, drawStroke * 0.5f),
                        size = Size(size.width - drawStroke, size.height - drawStroke),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                        alpha = (config.edgeOpacity * (if (config.edgeColorTheme == EdgeColorTheme.OBSIDIAN_HALO) 0.22f else 0.30f)).coerceIn(0.05f, 0.45f),
                        style = Stroke(width = drawStroke + glowExtra)
                    )
                }
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(drawStroke * 0.5f, drawStroke * 0.5f),
                    size = Size(size.width - drawStroke, size.height - drawStroke),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    alpha = config.edgeOpacity.coerceIn(0.15f, 1.0f),
                    style = Stroke(width = drawStroke)
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Live Border Preview • ${config.edgeColorTheme.title}",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.9f),
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = String.format(Locale.US, "%.1fdp / %.0fdp", config.edgeThicknessDp, config.edgeGlowBlurDp),
                style = MaterialTheme.typography.labelSmall,
                color = previewColors.first()
            )
        }
    }
}

@Composable
private fun ColorSwatchAndHuePicker(
    selectedArgb: Long,
    onSelectArgb: (Long) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val hue = remember(selectedArgb) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(selectedArgb.toInt(), hsv)
        hsv[0]
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            EDGE_SWATCH_PALETTE.forEach { swatch ->
                val isSelected = (swatch and 0xFFFFFFL) == (selectedArgb and 0xFFFFFFL)
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color(swatch.toInt() or -0x1000000))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) tokens.textPrimary else tokens.borderSubtle,
                            shape = CircleShape
                        )
                        .clickable { onSelectArgb(swatch) }
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(selectedArgb.toInt() or -0x1000000))
            )
            Spacer(modifier = Modifier.width(8.dp))
            Slider(
                value = hue,
                onValueChange = { newHue ->
                    val argb = AndroidColor.HSVToColor(floatArrayOf(newHue, 1f, 1f)).toLong() and 0xFFFFFFFFL
                    onSelectArgb(argb)
                },
                valueRange = 0f..360f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = Color(selectedArgb.toInt() or -0x1000000),
                    activeTrackColor = Color(selectedArgb.toInt() or -0x1000000),
                    inactiveTrackColor = tokens.borderSubtle
                )
            )
        }
    }
}

@Composable
private fun LabeledSheetSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accent: Color,
    onValueChange: (Float) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
            Text(valueText, style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = tokens.borderSubtle
            )
        )
    }
}
