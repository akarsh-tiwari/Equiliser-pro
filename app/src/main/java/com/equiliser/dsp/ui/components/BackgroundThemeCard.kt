package com.equiliser.dsp.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.model.AppBackgroundTheme
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens

private val CUSTOM_ACCENT_SWATCHES = listOf(
    0xFF00E5FFL,
    0xFF00E676L,
    0xFFFF2E93L,
    0xFFB84DFFL,
    0xFFFFB300L,
    0xFFFF5252L,
    0xFF0066E5L
)

private val CUSTOM_BG_SWATCHES = listOf(
    0xFF000000L,
    0xFF0A101DL,
    0xFF140826L,
    0xFF1D1207L,
    0xFF071B18L,
    0xFFEBF0F6L
)

@Composable
fun BackgroundThemeCard(
    activeTheme: AppBackgroundTheme,
    customBgPrimaryArgb: Long,
    customBgSecondaryArgb: Long,
    customBgSolidOnly: Boolean,
    customAccentArgb: Long,
    onSelectTheme: (AppBackgroundTheme) -> Unit,
    onCustomBgPrimaryChange: (Long) -> Unit,
    onCustomBgSecondaryChange: (Long) -> Unit,
    onCustomBgSolidOnlyChange: (Boolean) -> Unit,
    onCustomAccentChange: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    var showCustom by remember(activeTheme) {
        mutableStateOf(activeTheme == AppBackgroundTheme.CUSTOM_GRADIENT)
    }

    val initialAccentHue = remember(customAccentArgb) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(customAccentArgb.toInt(), hsv)
        hsv[0]
    }
    var accentHue by remember(initialAccentHue) { mutableFloatStateOf(initialAccentHue) }

    val initialBgHue = remember(customBgPrimaryArgb) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(customBgPrimaryArgb.toInt(), hsv)
        hsv[0]
    }
    var bgHue by remember(initialBgHue) { mutableFloatStateOf(initialBgHue) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = tokens.cardSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = AppIcons.Palette,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = "BACKGROUND THEMES (${AppBackgroundTheme.entries.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${activeTheme.title} • Auto-adapts EQ, Visualizer & Edge Glow",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentSecondary,
                            maxLines = 1
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (showCustom) tokens.accentPrimary.copy(alpha = 0.18f) else tokens.elevatedSurface
                        )
                        .clickable { showCustom = !showCustom }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = if (showCustom) "Hide" else "Customize",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (showCustom) tokens.accentPrimary else tokens.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppBackgroundTheme.entries.forEach { theme ->
                    val selected = theme == activeTheme
                    val (previewTop, previewBot, previewAccent) = themePreviewColors(
                        theme = theme,
                        customBg1 = customBgPrimaryArgb,
                        customBg2 = customBgSecondaryArgb,
                        customSolid = customBgSolidOnly,
                        customAccent = customAccentArgb
                    )
                    Surface(
                        modifier = Modifier
                            .width(114.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                onSelectTheme(theme)
                                if (theme == AppBackgroundTheme.CUSTOM_GRADIENT) {
                                    showCustom = true
                                }
                            },
                        color = if (selected) tokens.elevatedSurface else tokens.bgTop,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) tokens.accentPrimary else tokens.borderSubtle
                        )
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(26.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Brush.horizontalGradient(listOf(previewTop, previewBot)))
                                    .border(1.dp, previewAccent.copy(alpha = 0.7f), RoundedCornerShape(7.dp))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 6.dp)
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(previewAccent)
                                )
                            }
                            Spacer(modifier = Modifier.height(5.dp))
                            Text(
                                text = theme.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) tokens.accentPrimary else tokens.textPrimary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (showCustom) {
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Gradient / Solid Background",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.textPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (customBgSolidOnly) "Solid Single Tone" else "Dual-Tone Vertical Gradient",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textMuted
                                )
                            }
                            Switch(
                                checked = !customBgSolidOnly,
                                onCheckedChange = { useGrad -> onCustomBgSolidOnlyChange(!useGrad) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = tokens.accentPrimary,
                                    uncheckedThumbColor = tokens.textSecondary,
                                    uncheckedTrackColor = tokens.bgTop,
                                    uncheckedBorderColor = tokens.borderSubtle
                                )
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Text("CUSTOM ACCENT COLOR", style = MaterialTheme.typography.labelSmall, color = tokens.textMuted)
                        Spacer(modifier = Modifier.height(5.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CUSTOM_ACCENT_SWATCHES.forEach { argb ->
                                val isSel = (argb and 0xFFFFFFL) == (customAccentArgb and 0xFFFFFFL)
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb.toInt() or -0x1000000))
                                        .border(if (isSel) 2.dp else 1.dp, Color.White, CircleShape)
                                        .clickable { onCustomAccentChange(argb) }
                                )
                            }
                        }
                        Slider(
                            value = accentHue,
                            onValueChange = { h ->
                                accentHue = h
                                val argb = AndroidColor.HSVToColor(floatArrayOf(h, 0.92f, 1f)).toLong() and 0xFFFFFFFFL
                                onCustomAccentChange(argb)
                            },
                            valueRange = 0f..360f,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentPrimary,
                                activeTrackColor = tokens.accentPrimary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )

                        Text("BACKGROUND TONE (PRIMARY & GRADIENT END)", style = MaterialTheme.typography.labelSmall, color = tokens.textMuted)
                        Spacer(modifier = Modifier.height(5.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CUSTOM_BG_SWATCHES.forEach { argb ->
                                val isSel = (argb and 0xFFFFFFL) == (customBgPrimaryArgb and 0xFFFFFFL)
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb.toInt() or -0x1000000))
                                        .border(if (isSel) 2.dp else 1.dp, tokens.accentPrimary, CircleShape)
                                        .clickable {
                                            onCustomBgPrimaryChange(argb)
                                            val shifted = AndroidColor.HSVToColor(
                                                FloatArray(3).also { hsv ->
                                                    AndroidColor.colorToHSV(argb.toInt() or -0x1000000, hsv)
                                                    hsv[0] = (hsv[0] + 32f) % 360f
                                                }
                                            ).toLong() and 0xFFFFFFFFL
                                            onCustomBgSecondaryChange(shifted)
                                        }
                                )
                            }
                        }
                        Slider(
                            value = bgHue,
                            onValueChange = { h ->
                                bgHue = h
                                val pArgb = AndroidColor.HSVToColor(floatArrayOf(h, 0.65f, 0.14f)).toLong() and 0xFFFFFFFFL
                                val sArgb = AndroidColor.HSVToColor(floatArrayOf((h + 38f) % 360f, 0.72f, 0.20f)).toLong() and 0xFFFFFFFFL
                                onCustomBgPrimaryChange(pArgb)
                                onCustomBgSecondaryChange(sArgb)
                            },
                            valueRange = 0f..360f,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentSecondary,
                                activeTrackColor = tokens.accentSecondary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )
                    }
                }
            }
        }
    }
}

private fun themePreviewColors(
    theme: AppBackgroundTheme,
    customBg1: Long,
    customBg2: Long,
    customSolid: Boolean,
    customAccent: Long
): Triple<Color, Color, Color> {
    return when (theme) {
        AppBackgroundTheme.AMOLED_PITCH_BLACK -> Triple(Color(0xFF000000), Color(0xFF0A0E12), Color(0xFF00E5FF))
        AppBackgroundTheme.STUDIO_OBSIDIAN -> Triple(Color(0xFF0B0D11), Color(0xFF141820), Color(0xFFFF7A2F))
        AppBackgroundTheme.FROSTED_TRANSLUCENT_GLASS -> Triple(Color(0xFF102033), Color(0xFF1E3754), Color(0xFF38D4FF))
        AppBackgroundTheme.MIDNIGHT_CYBERPUNK_NEON -> Triple(Color(0xFF0E051E), Color(0xFF280B48), Color(0xFFFF2E93))
        AppBackgroundTheme.WARM_STUDIO_AMBER -> Triple(Color(0xFF150D06), Color(0xFF2B1A0C), Color(0xFFFFB300))
        AppBackgroundTheme.MINIMALIST_LIGHT_SILVER -> Triple(Color(0xFFF4F7FB), Color(0xFFDDE6F0), Color(0xFF0066E5))
        AppBackgroundTheme.CUSTOM_GRADIENT -> {
            val c1 = Color(customBg1.toInt() or -0x1000000)
            val c2 = if (customSolid) c1 else Color(customBg2.toInt() or -0x1000000)
            val acc = Color(customAccent.toInt() or -0x1000000)
            Triple(c1, c2, acc)
        }
        AppBackgroundTheme.EMERALD_ESPORTS_DARK -> Triple(Color(0xFF040D0A), Color(0xFF0B241A), Color(0xFF00E676))
        AppBackgroundTheme.COBALT_ARCTIC_NIGHT -> Triple(Color(0xFF050B18), Color(0xFF0F264A), Color(0xFF38BDF8))
        AppBackgroundTheme.CRIMSON_STEALTH_PRO -> Triple(Color(0xFF0D0406), Color(0xFF280B12), Color(0xFFFF1744))
    }
}
