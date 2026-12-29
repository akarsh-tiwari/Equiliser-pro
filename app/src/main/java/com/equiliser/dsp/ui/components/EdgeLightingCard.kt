package com.equiliser.dsp.ui.components

import android.graphics.Color as AndroidColor
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.model.EdgeColorTheme
import com.equiliser.dsp.model.EdgeTriggerMode
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale
import kotlin.math.roundToInt

private val CUSTOM_NEON_SWATCHES = listOf(
    0xFF00E5FFL, // Cyber Cyan
    0xFF00E676L, // Matrix Emerald
    0xFFD500F9L, // Electric Violet
    0xFFFF4081L, // Neon Rose
    0xFFFF1744L, // Sub-Bass Crimson
    0xFFFF7A2FL, // Studio Amber
    0xFF14B8A6L, // Studio Teal
    0xFF536DFEL  // Ultramarine
)

private fun edgeThemeDotColor(theme: EdgeColorTheme, primary: Color, secondary: Color): Color = when (theme) {
    EdgeColorTheme.ADAPTIVE_THEME -> primary
    EdgeColorTheme.STUDIO_PULSE -> Color(0xFFFF7A2F)
    EdgeColorTheme.OBSIDIAN_HALO -> Color(0xFF14B8A6)
    EdgeColorTheme.CYBER_CYAN -> Color(0xFF00E5FF)
    EdgeColorTheme.RGB_SPECTRUM -> Color(0xFFD500F9)
    EdgeColorTheme.BASS_RED_GOLD -> Color(0xFFFF1744)
    EdgeColorTheme.AMOLED_WHITE -> Color(0xFFF3F5F8)
    EdgeColorTheme.CUSTOM -> secondary
    EdgeColorTheme.SPLIT_BASS_VOCAL -> Color(0xFFFF5252)
    EdgeColorTheme.ESPORTS_RGB_PULSE -> Color(0xFF00E676)
    EdgeColorTheme.RAZOR_TOXIC_LIME -> Color(0xFF76FF03)
    EdgeColorTheme.PLASMA_FPS_VIOLET -> Color(0xFF9C4DFF)
    EdgeColorTheme.STEALTH_CRIMSON_HUD -> Color(0xFFFF1744)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EdgeLightingCard(
    enabled: Boolean,
    overlayOverOtherApps: Boolean,
    canDrawOverlays: Boolean,
    triggerMode: EdgeTriggerMode,
    thicknessDp: Float,
    glowBlurDp: Float,
    opacity: Float,
    speed: Float,
    colorTheme: EdgeColorTheme,
    customColorArgb: Long,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleOverlayOverOtherApps: (Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onTriggerModeChange: (EdgeTriggerMode) -> Unit,
    onThicknessChange: (Float) -> Unit,
    onGlowBlurChange: (Float) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onColorThemeChange: (EdgeColorTheme) -> Unit,
    onCustomColorChange: (Long) -> Unit,
    onOpenFullCustomizer: () -> Unit,
    isAudioActuallyPlaying: Boolean = true,
    onUiTap: (View?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val view = LocalView.current
    var expanded by remember { mutableStateOf(false) }

    val initialHue = remember(customColorArgb) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(customColorArgb.toInt(), hsv)
        hsv[0]
    }
    var hueSlider by remember(initialHue) { mutableFloatStateOf(initialHue) }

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
                    modifier = Modifier
                        .weight(1f)
                        .clickable { expanded = !expanded },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = AppIcons.AutoAwesome,
                        contentDescription = null,
                        tint = if (enabled) tokens.accentPrimary else tokens.textSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "REACTIVE 4-SIDED EDGE GLOW",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when {
                                !enabled -> "Theme-matched reactive border glow (Zero-battery idle suspend)"
                                !isAudioActuallyPlaying -> "STANDBY • Waiting for Audio (Auto-detaches on pause)"
                                overlayOverOtherApps && canDrawOverlays ->
                                    "${triggerMode.shortLabel} • Outside-App Overlay (Auto-detaches on pause)"
                                else ->
                                    "${triggerMode.shortLabel} • In-App 4-Sided Glow (${colorTheme.title})"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (enabled && isAudioActuallyPlaying) tokens.accentSecondary else tokens.textMuted
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (expanded) tokens.accentPrimary.copy(alpha = 0.18f) else tokens.elevatedSurface)
                            .clickable {
                                onUiTap(view)
                                expanded = !expanded
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = if (expanded) "Hide" else "Tune",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (expanded) tokens.accentPrimary else tokens.textSecondary
                        )
                    }

                    Switch(
                        checked = enabled,
                        onCheckedChange = {
                            onUiTap(view)
                            onToggleEnabled(it)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                            checkedTrackColor = tokens.accentSecondary,
                            uncheckedThumbColor = tokens.textSecondary,
                            uncheckedTrackColor = tokens.elevatedSurface,
                            uncheckedBorderColor = tokens.borderSubtle
                        )
                    )
                }
            }

            if (enabled && overlayOverOtherApps && !canDrawOverlays) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF161104),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Grant 'Display over other apps' for outside-app Edge Glow (or keep OFF for 0-notification In-App Glow).",
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentAmber,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Button(
                            onClick = onRequestOverlayPermission,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentAmber,
                                contentColor = Color.Black
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Allow", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (expanded || enabled) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = tokens.elevatedSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Overlay Over Other Apps (Spotify / YouTube)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.textPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (overlayOverOtherApps) {
                                        "ON: Shows over other apps ONLY while music plays; detaches immediately on pause"
                                    } else {
                                        "OFF: In-App Edge Glow only • Zero Android 'displayed over other apps' notification"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textMuted
                                )
                            }
                            Switch(
                                checked = overlayOverOtherApps && canDrawOverlays,
                                onCheckedChange = onToggleOverlayOverOtherApps,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                                    checkedTrackColor = tokens.accentPrimary,
                                    uncheckedThumbColor = tokens.textSecondary,
                                    uncheckedTrackColor = tokens.cardSurface,
                                    uncheckedBorderColor = tokens.borderSubtle
                                )
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "FREQUENCY TRIGGER MODE",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        StudioSegmentedControl(
                            options = listOf(
                                EdgeTriggerMode.FULL_SPECTRUM to "Both",
                                EdgeTriggerMode.BASS_ONLY to "Bass Only",
                                EdgeTriggerMode.VOCALS_ONLY to "Vocals Only"
                            ),
                            selected = triggerMode,
                            onSelect = {
                                onUiTap(view)
                                onTriggerModeChange(it)
                            }
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        StudioPrecisionSlider(
                            label = "Border Thickness",
                            value = thicknessDp.coerceIn(1.0f, 8.0f),
                            valueRange = 1.0f..8.0f,
                            valueLabel = String.format(Locale.US, "%.1f dp", thicknessDp),
                            onValueChange = { onThicknessChange(((it * 10f).roundToInt()) / 10f) },
                            sliderTestTag = "edge_thickness_slider"
                        )

                        StudioPrecisionSlider(
                            label = "Neon Glow Blur Radius",
                            value = glowBlurDp.coerceIn(0f, 28f),
                            valueRange = 0f..28f,
                            valueLabel = String.format(Locale.US, "%.0f dp", glowBlurDp),
                            onValueChange = onGlowBlurChange,
                            accentStart = tokens.accentSecondary,
                            accentEnd = tokens.accentPrimary,
                            sliderTestTag = "edge_blur_slider"
                        )

                        StudioPrecisionSlider(
                            label = "Brightness / Opacity",
                            value = opacity,
                            valueRange = 0.15f..1.0f,
                            valueLabel = "${(opacity * 100f).roundToInt()}%",
                            onValueChange = onOpacityChange,
                            sliderTestTag = "edge_opacity_slider"
                        )

                        StudioPrecisionSlider(
                            label = "Shimmer & Flow Speed",
                            value = speed,
                            valueRange = 0.3f..2.5f,
                            valueLabel = String.format(Locale.US, "%.1fx", speed),
                            onValueChange = onSpeedChange,
                            accentStart = tokens.accentSecondary,
                            accentEnd = tokens.accentPrimary,
                            sliderTestTag = "edge_speed_slider"
                        )

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "EDGE COLOR THEME",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val orderedEdgeThemes = remember {
                            listOf(
                                EdgeColorTheme.STUDIO_PULSE,
                                EdgeColorTheme.OBSIDIAN_HALO
                            ) + EdgeColorTheme.entries.filter {
                                it != EdgeColorTheme.STUDIO_PULSE && it != EdgeColorTheme.OBSIDIAN_HALO
                            }
                        }
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(orderedEdgeThemes) { theme ->
                                val sel = theme == colorTheme
                                val dotColor = edgeThemeDotColor(theme, tokens.accentPrimary, tokens.accentSecondary)
                                FilterChip(
                                    selected = sel,
                                    onClick = {
                                        onUiTap(view)
                                        onColorThemeChange(theme)
                                    },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(9.dp)
                                                .clip(CircleShape)
                                                .background(dotColor)
                                                .border(0.75.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = theme.title,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                            ),
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.16f),
                                        selectedLabelColor = tokens.accentSecondary,
                                        containerColor = tokens.cardSurface,
                                        labelColor = tokens.textSecondary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = sel,
                                        borderColor = tokens.borderSubtle,
                                        selectedBorderColor = tokens.accentSecondary.copy(alpha = 0.55f)
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = {
                                onUiTap(view)
                                onOpenFullCustomizer()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = tokens.accentPrimary.copy(alpha = 0.16f),
                                contentColor = tokens.accentPrimary
                            ),
                            border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.55f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(AppIcons.Palette, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Open Full Edge-Glow Customizer (3-Stop, Split & Corner Radius)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (colorTheme == EdgeColorTheme.CUSTOM) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "CUSTOM NEON COLOR PICKER",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CUSTOM_NEON_SWATCHES.forEach { swatchArgb ->
                                    val isChosen = (swatchArgb and 0xFFFFFFL) == (customColorArgb and 0xFFFFFFL)
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(Color(swatchArgb.toInt() or -0x1000000))
                                            .border(
                                                width = if (isChosen) 2.5.dp else 1.dp,
                                                color = if (isChosen) tokens.textPrimary else tokens.borderSubtle,
                                                shape = CircleShape
                                            )
                                            .clickable { onCustomColorChange(swatchArgb) }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color(customColorArgb.toInt() or -0x1000000))
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Slider(
                                    value = hueSlider,
                                    onValueChange = { newHue ->
                                        hueSlider = newHue
                                        val argb = AndroidColor.HSVToColor(floatArrayOf(newHue, 1f, 1f)).toLong() and 0xFFFFFFFFL
                                        onCustomColorChange(argb)
                                    },
                                    valueRange = 0f..360f,
                                    modifier = Modifier.weight(1f),
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color(customColorArgb.toInt() or -0x1000000),
                                        activeTrackColor = Color(customColorArgb.toInt() or -0x1000000),
                                        inactiveTrackColor = tokens.borderSubtle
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
