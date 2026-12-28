package com.equiliser.dsp.ui.theme

import android.graphics.Color as AndroidColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.equiliser.dsp.model.AppBackgroundTheme
import com.equiliser.dsp.model.PersistedDspConfig

val AmoledPitchBlack = Color(0xFF000000)
val AmoledCardSurface = Color(0xFF090D11)
val AmoledElevatedSurface = Color(0xFF10161D)
val AmoledBorderSubtle = Color(0xFF1B2632)
val AccentCyan = Color(0xFF00E5FF)
val AccentEmerald = Color(0xFF00E676)
val AccentAmber = Color(0xFFFFB300)
val AccentCoralRed = Color(0xFFFF5252)
val TextPrimary = Color(0xFFF2F7FA)
val TextSecondary = Color(0xFF8EA0B2)
val TextMuted = Color(0xFF536577)
private val CarbonBackground = Color(0xFF0F0F11)
private val CarbonCard = Color(0xFF17171A)
private val CarbonElevated = Color(0xFF1D1D21)
private val CarbonBorder = Color(0xFF26262B)
private val VermilionOrange = Color(0xFFFF3B00)
private val ObsidianBase = Color(0xFF090B0F)
private val ObsidianCard = Color(0xFF12161F)
private val ObsidianElevated = Color(0xFF191F2C)
private val ObsidianCanvas = Color(0xFF07090D)
private val ObsidianBorder = Color(0xFF232B3A)
private val StudioAmberOrange = Color(0xFFFF7A2F)
private val StudioTealCyan = Color(0xFF14B8A6)

data class EquiliserThemeTokens(
    val theme: AppBackgroundTheme,
    val bgTop: Color,
    val bgBottom: Color,
    val cardSurface: Color,
    val elevatedSurface: Color,
    val canvasSurface: Color,
    val borderSubtle: Color,
    val accentPrimary: Color,
    val accentSecondary: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val isLight: Boolean,
    val isFrostedGlass: Boolean
)

fun resolveThemeTokens(config: PersistedDspConfig): EquiliserThemeTokens {
    return when (config.backgroundTheme) {
        AppBackgroundTheme.AMOLED_PITCH_BLACK -> EquiliserThemeTokens(
            theme = AppBackgroundTheme.AMOLED_PITCH_BLACK,
            bgTop = CarbonBackground,
            bgBottom = CarbonBackground,
            cardSurface = CarbonCard,
            elevatedSurface = CarbonElevated,
            canvasSurface = CarbonBackground,
            borderSubtle = CarbonBorder,
            accentPrimary = StudioAmberOrange,
            accentSecondary = StudioTealCyan,
            textPrimary = Color(0xFFF3F5F8),
            textSecondary = Color(0xFF8A94A6),
            textMuted = Color(0xFF566070),
            isLight = false,
            isFrostedGlass = false
        )

        AppBackgroundTheme.STUDIO_OBSIDIAN -> EquiliserThemeTokens(
            theme = AppBackgroundTheme.STUDIO_OBSIDIAN,
            bgTop = ObsidianBase,
            bgBottom = ObsidianBase,
            cardSurface = ObsidianCard,
            elevatedSurface = ObsidianElevated,
            canvasSurface = ObsidianCanvas,
            borderSubtle = ObsidianBorder,
            accentPrimary = StudioAmberOrange,
            accentSecondary = StudioTealCyan,
            textPrimary = Color(0xFFF3F5F8),
            textSecondary = Color(0xFF8A94A6),
            textMuted = Color(0xFF566070),
            isLight = false,
            isFrostedGlass = false
        )

        AppBackgroundTheme.FROSTED_TRANSLUCENT_GLASS -> EquiliserThemeTokens(
            theme = AppBackgroundTheme.FROSTED_TRANSLUCENT_GLASS,
            bgTop = Color(0xFF0C1524),
            bgBottom = Color(0xFF132238),
            cardSurface = Color(0xCC18263A),
            elevatedSurface = Color(0xCC22344D),
            canvasSurface = Color(0xFF08101C),
            borderSubtle = Color(0x55A7D3FF),
            accentPrimary = Color(0xFF38D4FF),
            accentSecondary = Color(0xFF5CE6B0),
            textPrimary = Color(0xFFF4F8FF),
            textSecondary = Color(0xFFADBFD6),
            textMuted = Color(0xFF778BA6),
            isLight = false,
            isFrostedGlass = true
        )

        AppBackgroundTheme.MIDNIGHT_CYBERPUNK_NEON -> EquiliserThemeTokens(
            theme = AppBackgroundTheme.MIDNIGHT_CYBERPUNK_NEON,
            bgTop = Color(0xFF0B0518),
            bgBottom = Color(0xFF1E0836),
            cardSurface = Color(0xFF150C28),
            elevatedSurface = Color(0xFF21133C),
            canvasSurface = Color(0xFF080312),
            borderSubtle = Color(0xFF432070),
            accentPrimary = Color(0xFFFF2E93),
            accentSecondary = Color(0xFF00F0FF),
            textPrimary = Color(0xFFFAF2FF),
            textSecondary = Color(0xFFC2A8E8),
            textMuted = Color(0xFF7D63A8),
            isLight = false,
            isFrostedGlass = false
        )

        AppBackgroundTheme.WARM_STUDIO_AMBER -> EquiliserThemeTokens(
            theme = AppBackgroundTheme.WARM_STUDIO_AMBER,
            bgTop = Color(0xFF120C06),
            bgBottom = Color(0xFF1E130A),
            cardSurface = Color(0xFF1C140C),
            elevatedSurface = Color(0xFF281C11),
            canvasSurface = Color(0xFF0D0804),
            borderSubtle = Color(0xFF47311B),
            accentPrimary = Color(0xFFFFB300),
            accentSecondary = Color(0xFFFF6D3F),
            textPrimary = Color(0xFFFFF5E6),
            textSecondary = Color(0xFFCBB293),
            textMuted = Color(0xFF8C7257),
            isLight = false,
            isFrostedGlass = false
        )

        AppBackgroundTheme.MINIMALIST_LIGHT_SILVER -> EquiliserThemeTokens(
            theme = AppBackgroundTheme.MINIMALIST_LIGHT_SILVER,
            bgTop = Color(0xFFF2F5F9),
            bgBottom = Color(0xFFE4EBF3),
            cardSurface = Color(0xFFFFFFFF),
            elevatedSurface = Color(0xFFEAF0F7),
            canvasSurface = Color(0xFF0E1722),
            borderSubtle = Color(0xFFC8D5E4),
            accentPrimary = Color(0xFF0066E5),
            accentSecondary = Color(0xFF009968),
            textPrimary = Color(0xFF111B27),
            textSecondary = Color(0xFF42546A),
            textMuted = Color(0xFF6B7F97),
            isLight = true,
            isFrostedGlass = false
        )

        AppBackgroundTheme.CUSTOM_GRADIENT -> {
            val topInt = config.customBackgroundPrimaryArgb.toInt() or -0x1000000
            val botRawInt = if (config.customBackgroundSolidOnly) topInt else (config.customBackgroundSecondaryArgb.toInt() or -0x1000000)
            val accentInt = config.customThemeAccentArgb.toInt() or -0x1000000

            val lum = ColorUtils.calculateLuminance(topInt)
            val isLightBg = lum > 0.48
            val cardInt = if (isLightBg) ColorUtils.blendARGB(topInt, AndroidColor.WHITE, 0.72f)
                else ColorUtils.blendARGB(topInt, AndroidColor.WHITE, 0.08f)
            val elevInt = if (isLightBg) ColorUtils.blendARGB(topInt, AndroidColor.BLACK, 0.06f)
                else ColorUtils.blendARGB(topInt, AndroidColor.WHITE, 0.14f)
            val borderInt = if (isLightBg) ColorUtils.blendARGB(topInt, accentInt, 0.25f)
                else ColorUtils.blendARGB(topInt, accentInt, 0.34f)
            val canvasInt = if (isLightBg) 0xFF101824.toInt()
                else ColorUtils.blendARGB(topInt, AndroidColor.BLACK, 0.45f)

            val hsv = FloatArray(3)
            AndroidColor.colorToHSV(accentInt, hsv)
            hsv[0] = (hsv[0] + 36f) % 360f
            hsv[1] = hsv[1].coerceIn(0.45f, 1f)
            hsv[2] = hsv[2].coerceIn(0.65f, 1f)
            val secondaryInt = AndroidColor.HSVToColor(hsv)

            EquiliserThemeTokens(
                theme = AppBackgroundTheme.CUSTOM_GRADIENT,
                bgTop = Color(topInt),
                bgBottom = Color(botRawInt),
                cardSurface = Color(cardInt),
                elevatedSurface = Color(elevInt),
                canvasSurface = Color(canvasInt),
                borderSubtle = Color(borderInt),
                accentPrimary = Color(accentInt),
                accentSecondary = Color(secondaryInt),
                textPrimary = if (isLightBg) Color(0xFF111924) else Color(0xFFF3F8FC),
                textSecondary = if (isLightBg) Color(0xFF42546A) else Color(0xFFB3C3D6),
                textMuted = if (isLightBg) Color(0xFF6B7E94) else Color(0xFF6C8198),
                isLight = isLightBg,
                isFrostedGlass = false
            )
        }

        AppBackgroundTheme.EMERALD_ESPORTS_DARK -> EquiliserThemeTokens(
            theme = AppBackgroundTheme.EMERALD_ESPORTS_DARK,
            bgTop = Color(0xFF040D0A),
            bgBottom = Color(0xFF091A14),
            cardSurface = Color(0xFF0D1F18),
            elevatedSurface = Color(0xFF142E24),
            canvasSurface = Color(0xFF020806),
            borderSubtle = Color(0xFF1E5240),
            accentPrimary = Color(0xFF00E676),
            accentSecondary = Color(0xFF00E5FF),
            textPrimary = Color(0xFFECFFF5),
            textSecondary = Color(0xFF9AC9B5),
            textMuted = Color(0xFF568270),
            isLight = false,
            isFrostedGlass = false
        )

        AppBackgroundTheme.COBALT_ARCTIC_NIGHT -> EquiliserThemeTokens(
            theme = AppBackgroundTheme.COBALT_ARCTIC_NIGHT,
            bgTop = Color(0xFF050B18),
            bgBottom = Color(0xFF0B1C38),
            cardSurface = Color(0xFF0E1D34),
            elevatedSurface = Color(0xFF162B4A),
            canvasSurface = Color(0xFF030712),
            borderSubtle = Color(0xFF234778),
            accentPrimary = Color(0xFF38BDF8),
            accentSecondary = Color(0xFF818CF8),
            textPrimary = Color(0xFFF0F7FF),
            textSecondary = Color(0xFF9EB9D8),
            textMuted = Color(0xFF5C7799),
            isLight = false,
            isFrostedGlass = false
        )

        AppBackgroundTheme.CRIMSON_STEALTH_PRO -> EquiliserThemeTokens(
            theme = AppBackgroundTheme.CRIMSON_STEALTH_PRO,
            bgTop = Color(0xFF0D0406),
            bgBottom = Color(0xFF1B070B),
            cardSurface = Color(0xFF170B0E),
            elevatedSurface = Color(0xFF261217),
            canvasSurface = Color(0xFF070203),
            borderSubtle = Color(0xFF5A1D28),
            accentPrimary = Color(0xFFFF1744),
            accentSecondary = Color(0xFFFF9100),
            textPrimary = Color(0xFFFFF1F3),
            textSecondary = Color(0xFFD6A3AC),
            textMuted = Color(0xFF8A5962),
            isLight = false,
            isFrostedGlass = false
        )
    }
}

fun resolveEdgeSweepColorsForTheme(config: PersistedDspConfig): IntArray {
    return when (config.backgroundTheme) {
        AppBackgroundTheme.STUDIO_OBSIDIAN -> intArrayOf(
            0xFFFF7A2F.toInt(),
            0xFF14B8A6.toInt(),
            0xFF334155.toInt(),
            0xFF14B8A6.toInt(),
            0xFFFF7A2F.toInt()
        )
        AppBackgroundTheme.AMOLED_PITCH_BLACK,
        AppBackgroundTheme.FROSTED_TRANSLUCENT_GLASS -> intArrayOf(
            0xFF00E5FF.toInt(),
            0xFF00E676.toInt(),
            0xFF00B8D4.toInt(),
            0xFF1DE9B6.toInt(),
            0xFF00E5FF.toInt()
        )
        AppBackgroundTheme.MIDNIGHT_CYBERPUNK_NEON -> intArrayOf(
            0xFFFF2E93.toInt(),
            0xFF00F0FF.toInt(),
            0xFFB84DFF.toInt(),
            0xFFFF2E93.toInt()
        )
        AppBackgroundTheme.WARM_STUDIO_AMBER -> intArrayOf(
            0xFFFFB300.toInt(),
            0xFFFF6D3F.toInt(),
            0xFFFFD54F.toInt(),
            0xFFFFB300.toInt()
        )
        AppBackgroundTheme.MINIMALIST_LIGHT_SILVER -> intArrayOf(
            0xFF0066E5.toInt(),
            0xFF009968.toInt(),
            0xFF38A3FF.toInt(),
            0xFF0066E5.toInt()
        )
        AppBackgroundTheme.CUSTOM_GRADIENT -> {
            val base = config.customThemeAccentArgb.toInt() or -0x1000000
            val hsv = FloatArray(3)
            AndroidColor.colorToHSV(base, hsv)
            val accentHsv = floatArrayOf((hsv[0] + 36f) % 360f, hsv[1].coerceIn(0.45f, 1f), 1f)
            val secondary = AndroidColor.HSVToColor(accentHsv)
            intArrayOf(base, secondary, base, secondary, base)
        }
        AppBackgroundTheme.EMERALD_ESPORTS_DARK -> intArrayOf(
            0xFF00E676.toInt(),
            0xFF00E5FF.toInt(),
            0xFF76FF03.toInt(),
            0xFF00E676.toInt()
        )
        AppBackgroundTheme.COBALT_ARCTIC_NIGHT -> intArrayOf(
            0xFF38BDF8.toInt(),
            0xFF818CF8.toInt(),
            0xFF22D3EE.toInt(),
            0xFF38BDF8.toInt()
        )
        AppBackgroundTheme.CRIMSON_STEALTH_PRO -> intArrayOf(
            0xFFFF1744.toInt(),
            0xFFFF9100.toInt(),
            0xFFD50000.toInt(),
            0xFFFF1744.toInt()
        )
    }
}

val LocalEquiliserTokens = staticCompositionLocalOf {
    resolveThemeTokens(PersistedDspConfig())
}

private val EquiliserTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp
    )
)

@Composable
fun EquiliserTheme(
    config: PersistedDspConfig = PersistedDspConfig(),
    content: @Composable () -> Unit
) {
    val tokens = resolveThemeTokens(config)
    val scheme = if (tokens.isLight) {
        lightColorScheme(
            primary = tokens.accentPrimary,
            onPrimary = Color.White,
            secondary = tokens.accentSecondary,
            onSecondary = Color.White,
            background = tokens.bgTop,
            onBackground = tokens.textPrimary,
            surface = tokens.cardSurface,
            onSurface = tokens.textPrimary,
            surfaceVariant = tokens.elevatedSurface,
            onSurfaceVariant = tokens.textSecondary,
            outline = tokens.borderSubtle,
            error = AccentCoralRed
        )
    } else {
        darkColorScheme(
            primary = tokens.accentPrimary,
            onPrimary = Color.Black,
            secondary = tokens.accentSecondary,
            onSecondary = Color.Black,
            background = tokens.bgTop,
            onBackground = tokens.textPrimary,
            surface = tokens.cardSurface,
            onSurface = tokens.textPrimary,
            surfaceVariant = tokens.elevatedSurface,
            onSurfaceVariant = tokens.textSecondary,
            outline = tokens.borderSubtle,
            error = AccentCoralRed
        )
    }

    CompositionLocalProvider(LocalEquiliserTokens provides tokens) {
        MaterialTheme(
            colorScheme = scheme,
            typography = EquiliserTypography,
            content = content
        )
    }
}
