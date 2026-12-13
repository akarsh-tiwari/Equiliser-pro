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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
    0xFFFF9100L, // Amber Solar
    0xFFFFEA00L, // Volt Gold
    0xFF536DFEL  // Ultramarine
)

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
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (enabled) tokens.accentPrimary.copy(alpha = 0.55f) else tokens.borderSubtle
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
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
                                overlayOverOtherApps && canDrawOverlays ->
                                    "${triggerMode.shortLabel} • Outside-App Overlay (Auto-detaches on pause)"
                                else ->
                                    "${triggerMode.shortLabel} • In-App 4-Sided Glow (${colorTheme.title})"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (enabled) tokens.accentSecondary else tokens.textMuted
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

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "FREQUENCY TRIGGER MODE",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            EdgeTriggerMode.entries.forEach { mode ->
                                val sel = mode == triggerMode
                                FilterChip(
                                    selected = sel,
                                    onClick = { onTriggerModeChange(mode) },
                                    label = { Text(mode.shortLabel, style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.18f),
                                        selectedLabelColor = tokens.accentPrimary,
                                        containerColor = tokens.cardSurface,
                                        labelColor = tokens.textSecondary
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Line Thickness (1.0dp .. 8.0dp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Border Thickness", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            Text(
                                String.format(Locale.US, "%.1f dp", thicknessDp),
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.accentPrimary
                            )
                        }
                        Slider(
                            value = thicknessDp.coerceIn(1.0f, 8.0f),
                            onValueChange = { onThicknessChange(((it * 10f).roundToInt()) / 10f) },
                            valueRange = 1.0f..8.0f,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentPrimary,
                                activeTrackColor = tokens.accentPrimary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )

                        // Glow Blur Radius (0dp .. 28dp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Neon Glow Blur Radius", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            Text(
                                String.format(Locale.US, "%.0f dp", glowBlurDp),
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.accentSecondary
                            )
                        }
                        Slider(
                            value = glowBlurDp.coerceIn(0f, 28f),
                            onValueChange = onGlowBlurChange,
                            valueRange = 0f..28f,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentSecondary,
                                activeTrackColor = tokens.accentSecondary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )

                        // Opacity / Brightness (15% .. 100%)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Brightness / Opacity", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            Text(
                                "${(opacity * 100f).roundToInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.accentPrimary
                            )
                        }
                        Slider(
                            value = opacity,
                            onValueChange = onOpacityChange,
                            valueRange = 0.15f..1.0f,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentPrimary,
                                activeTrackColor = tokens.accentPrimary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )

                        // Animation Speed (0.3x .. 2.5x)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Shimmer & Flow Speed", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            Text(
                                String.format(Locale.US, "%.1fx", speed),
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.accentSecondary
                            )
                        }
                        Slider(
                            value = speed,
                            onValueChange = onSpeedChange,
                            valueRange = 0.3f..2.5f,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentSecondary,
                                activeTrackColor = tokens.accentSecondary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )

                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "EDGE COLOR THEME",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            EdgeColorTheme.entries.forEach { theme ->
                                val sel = theme == colorTheme
                                FilterChip(
                                    selected = sel,
                                    onClick = {
                                        onUiTap(view)
                                        onColorThemeChange(theme)
                                    },
                                    label = { Text(theme.title, style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.18f),
                                        selectedLabelColor = tokens.accentSecondary,
                                        containerColor = tokens.cardSurface,
                                        labelColor = tokens.textSecondary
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
