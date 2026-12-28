package com.equiliser.dsp.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.os.SystemClock
import android.view.RoundedCorner
import android.view.View
import com.equiliser.dsp.model.AppBackgroundTheme
import com.equiliser.dsp.model.EdgeColorTheme
import com.equiliser.dsp.model.EdgeTriggerMode
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.ui.theme.resolveEdgeSweepColorsForTheme
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Ultra-low-power hardware-accelerated 4-sided screen perimeter lighting overlay.
 *
 * Battery & Visual Fixes:
 * - Zero `BlurMaskFilter` passes (avoids allocating full-screen offscreen Gaussian blur textures every frame).
 *   Instead uses a clean 2-pass translucent halo + crisp core stroke for neon glow at minimal GPU cost.
 * - Zero per-frame allocations inside `onDraw` (reuses `borderRect`, `shaderMatrix`, and cached `SweepGradient`).
 * - Capped redraw rate (~30 FPS) and immediate `View.GONE` sleep when audio pauses or screen turns off.
 * - Removed stray `displayCutout` circle, corner-clamping shimmer dots, and thick blurred corner arcs
 *   that previously caused unintended glowing dots in the screen corners.
 */
class EdgeLightingOverlayView(context: Context) : View(context) {

    companion object {
        private const val MIN_REDRAW_INTERVAL_MS = 30L // ~33 FPS cap for smooth visuals & low GPU/battery
    }

    private val density = resources.displayMetrics.density

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val borderRect = RectF()
    private val shaderMatrix = Matrix()

    private var cachedTheme: EdgeColorTheme? = null
    private var cachedBgTheme: AppBackgroundTheme? = null
    private var cachedThemeAccent: Long = 0L
    private var cachedCustomColor: Long = 0L
    private var cachedStop2: Long = 0L
    private var cachedStop3: Long = 0L
    private var cachedThreeStops: Boolean = true
    private var cachedBassArgb: Long = 0L
    private var cachedVocalArgb: Long = 0L
    private var cachedWidth: Int = 0
    private var cachedHeight: Int = 0
    private var sweepShader: SweepGradient? = null
    private var dualRimShader: LinearGradient? = null

    private var config: PersistedDspConfig = PersistedDspConfig()
    private var latestFrame: VisualizerFrame = VisualizerFrame()
    private var masterFadeAlpha: Float = 0f
    private var smoothedBassPulse: Float = 0f
    private var smoothedLoudness: Float = 0f
    private var lastInvalidateUptimeMs: Long = 0L

    fun updateState(newConfig: PersistedDspConfig, frame: VisualizerFrame) {
        val configChanged = newConfig != config
        config = newConfig
        latestFrame = frame

        val targetAlpha = if (newConfig.edgeLightingEnabled && frame.isAudioActive) 1f else 0f
        masterFadeAlpha += (targetAlpha - masterFadeAlpha) * (if (targetAlpha > masterFadeAlpha) 0.42f else 0.18f)

        val sens = newConfig.edgePulseSensitivity.coerceIn(0.4f, 2.5f)
        val rawBass = if (frame.isAudioActive) (frame.subBassLevel * sens).coerceIn(0f, 1f) else 0f
        val bassCoeff = if (rawBass > smoothedBassPulse) 0.46f else 0.14f
        smoothedBassPulse += (rawBass - smoothedBassPulse) * bassCoeff

        val rawLoud = if (frame.isAudioActive) {
            (max(frame.subBassLevel * 0.5f + frame.vocalMidLevel * 0.5f, frame.highShimmerLevel * 0.6f) * sens).coerceIn(0f, 1f)
        } else {
            0f
        }
        val loudCoeff = if (rawLoud > smoothedLoudness) 0.16f else 0.08f
        smoothedLoudness += (rawLoud - smoothedLoudness) * loudCoeff

        if (masterFadeAlpha <= 0.015f && !frame.isAudioActive) {
            masterFadeAlpha = 0f
            smoothedBassPulse = 0f
            smoothedLoudness = 0f
            if (visibility != GONE) {
                visibility = GONE
            }
            return
        }

        if (visibility != VISIBLE) {
            visibility = VISIBLE
            lastInvalidateUptimeMs = 0L
        }

        val now = SystemClock.uptimeMillis()
        if (configChanged || (now - lastInvalidateUptimeMs) >= MIN_REDRAW_INTERVAL_MS) {
            lastInvalidateUptimeMs = now
            postInvalidateOnAnimation()
        }
    }

    private fun resolveCornerRadiusPx(cfg: PersistedDspConfig): Float {
        if (cfg.edgeCornerRadiusDp > 0.5f) {
            return cfg.edgeCornerRadiusDp.coerceIn(4f, 48f) * density
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val insets = rootWindowInsets
            val topLeft = insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius
            if (topLeft != null && topLeft > 0) {
                return topLeft.toFloat()
            }
        }
        return 26f * density
    }

    private fun ensureShader(w: Int, h: Int, cfg: PersistedDspConfig) {
        val theme = cfg.edgeColorTheme
        if (w <= 0 || h <= 0) return
        if (sweepShader != null &&
            cachedWidth == w &&
            cachedHeight == h &&
            cachedTheme == theme &&
            cachedBgTheme == cfg.backgroundTheme &&
            cachedThemeAccent == cfg.customThemeAccentArgb &&
            cachedCustomColor == cfg.edgeCustomColorArgb &&
            cachedStop2 == cfg.edgeCustomStop2Argb &&
            cachedStop3 == cfg.edgeCustomStop3Argb &&
            cachedThreeStops == cfg.edgeUseThreeStops &&
            cachedBassArgb == cfg.edgeBassColorArgb &&
            cachedVocalArgb == cfg.edgeVocalColorArgb
        ) {
            return
        }
        cachedWidth = w
        cachedHeight = h
        cachedTheme = theme
        cachedBgTheme = cfg.backgroundTheme
        cachedThemeAccent = cfg.customThemeAccentArgb
        cachedCustomColor = cfg.edgeCustomColorArgb
        cachedStop2 = cfg.edgeCustomStop2Argb
        cachedStop3 = cfg.edgeCustomStop3Argb
        cachedThreeStops = cfg.edgeUseThreeStops
        cachedBassArgb = cfg.edgeBassColorArgb
        cachedVocalArgb = cfg.edgeVocalColorArgb

        val colors = when (theme) {
            EdgeColorTheme.ADAPTIVE_THEME -> resolveEdgeSweepColorsForTheme(cfg)
            EdgeColorTheme.CYBER_CYAN -> intArrayOf(
                0xFF00E5FF.toInt(),
                0xFF00E676.toInt(),
                0xFF00B8D4.toInt(),
                0xFF1DE9B6.toInt(),
                0xFF00E5FF.toInt()
            )
            EdgeColorTheme.RGB_SPECTRUM -> intArrayOf(
                0xFF00E5FF.toInt(),
                0xFF7C4DFF.toInt(),
                0xFFFF4081.toInt(),
                0xFFFFB300.toInt(),
                0xFF00E676.toInt(),
                0xFF00E5FF.toInt()
            )
            EdgeColorTheme.BASS_RED_GOLD -> intArrayOf(
                0xFFFF1744.toInt(),
                0xFFFF6D00.toInt(),
                0xFFFFD600.toInt(),
                0xFFFF3D00.toInt(),
                0xFFFF1744.toInt()
            )
            EdgeColorTheme.AMOLED_WHITE -> intArrayOf(
                0xFFFFFFFF.toInt(),
                0xFFB0BEC5.toInt(),
                0xFFE0F7FA.toInt(),
                0xFFB0BEC5.toInt(),
                0xFFFFFFFF.toInt()
            )
            EdgeColorTheme.CUSTOM -> {
                val c1 = cfg.edgeCustomColorArgb.toInt() or -0x1000000
                val c2 = cfg.edgeCustomStop2Argb.toInt() or -0x1000000
                if (cfg.edgeUseThreeStops) {
                    val c3 = cfg.edgeCustomStop3Argb.toInt() or -0x1000000
                    intArrayOf(c1, c2, c3, c1)
                } else {
                    intArrayOf(c1, c2, c1, c2, c1)
                }
            }
            EdgeColorTheme.SPLIT_BASS_VOCAL -> {
                val bassCol = cfg.edgeBassColorArgb.toInt() or -0x1000000
                val vocalCol = cfg.edgeVocalColorArgb.toInt() or -0x1000000
                intArrayOf(bassCol, vocalCol, bassCol, vocalCol, bassCol)
            }
            EdgeColorTheme.ESPORTS_RGB_PULSE -> intArrayOf(
                0xFFFF0055.toInt(),
                0xFF00F5FF.toInt(),
                0xFF76FF03.toInt(),
                0xFF7C4DFF.toInt(),
                0xFFFF0055.toInt()
            )
            EdgeColorTheme.RAZOR_TOXIC_LIME -> intArrayOf(
                0xFF00E676.toInt(),
                0xFF76FF03.toInt(),
                0xFF00BFA5.toInt(),
                0xFFAEEA00.toInt(),
                0xFF00E676.toInt()
            )
            EdgeColorTheme.PLASMA_FPS_VIOLET -> intArrayOf(
                0xFFD500F9.toInt(),
                0xFF651FFF.toInt(),
                0xFF00E5FF.toInt(),
                0xFFFF2E93.toInt(),
                0xFFD500F9.toInt()
            )
            EdgeColorTheme.STEALTH_CRIMSON_HUD -> intArrayOf(
                0xFFFF1744.toInt(),
                0xFFD50000.toInt(),
                0xFFFF6D00.toInt(),
                0xFFB71C1C.toInt(),
                0xFFFF1744.toInt()
            )
            EdgeColorTheme.STUDIO_PULSE -> intArrayOf(
                0x0014B8A6,
                0xFF14B8A6.toInt(),
                0xFFFF7A2F.toInt(),
                0xFF14B8A6.toInt(),
                0x0014B8A6
            )
            EdgeColorTheme.OBSIDIAN_HALO -> intArrayOf(
                0xFF334155.toInt(),
                0xFF64748B.toInt(),
                0xFF14B8A6.toInt(),
                0xFF38BDF8.toInt(),
                0xFF475569.toInt(),
                0xFF334155.toInt()
            )
        }

        sweepShader = SweepGradient(w / 2f, h / 2f, colors, null)
        dualRimShader = LinearGradient(
            0f,
            0f,
            0f,
            h.toFloat(),
            intArrayOf(
                0x0014B8A6,
                0xFF14B8A6.toInt(),
                0xFFFF7A2F.toInt(),
                0xFF14B8A6.toInt(),
                0x0014B8A6
            ),
            floatArrayOf(0f, 0.24f, 0.50f, 0.76f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || masterFadeAlpha <= 0.015f) return

        val cfg = config
        val frame = latestFrame
        val sens = cfg.edgePulseSensitivity.coerceIn(0.4f, 2.5f)

        val rawBass = (frame.subBassLevel * sens).coerceIn(0f, 1f)
        val rawVocal = (max(frame.vocalMidLevel, frame.highShimmerLevel * 0.85f) * sens).coerceIn(0f, 1f)

        val bassDrive: Float
        val vocalDrive: Float
        when (cfg.edgeTriggerMode) {
            EdgeTriggerMode.BASS_ONLY -> {
                bassDrive = rawBass
                vocalDrive = 0f
            }
            EdgeTriggerMode.VOCALS_ONLY -> {
                bassDrive = rawVocal * 0.35f
                vocalDrive = rawVocal
            }
            EdgeTriggerMode.FULL_SPECTRUM -> {
                bassDrive = rawBass
                vocalDrive = rawVocal
            }
        }

        val combinedEnergy = max(bassDrive, vocalDrive).coerceIn(0f, 1f)
        val dynamicOpacity = (
            cfg.edgeOpacity.coerceIn(0.15f, 1.0f) *
                masterFadeAlpha *
                (0.32f + 0.68f * combinedEnergy)
            ).coerceIn(0f, 1f)

        if (dynamicOpacity <= 0.015f) return

        val baseThicknessPx = cfg.edgeThicknessDp.coerceIn(1.0f, 8.0f) * density
        val activeStrokePx = baseThicknessPx * (1.0f + bassDrive * 1.15f)
        val haloScale = (cfg.edgeGlowBlurDp.coerceIn(0f, 28f) / 14f).coerceIn(0f, 2.0f)

        ensureShader(w, h, cfg)

        // Mode 1: Studio Pulse — Beat-reactive dual vertical rim lights (left & right edges only)
        if (cfg.edgeColorTheme == EdgeColorTheme.STUDIO_PULSE) {
            val rimShader = dualRimShader ?: return
            val pulseEnergy = smoothedBassPulse.coerceIn(0f, 1f)
            val rimAlpha = (
                cfg.edgeOpacity.coerceIn(0.15f, 1.0f) *
                    masterFadeAlpha *
                    (0.16f + 0.84f * pulseEnergy)
                ).coerceIn(0f, 1f)
            if (rimAlpha <= 0.015f) return

            val rimStrokePx = (cfg.edgeThicknessDp.coerceIn(1.0f, 8.0f) * density) * (0.72f + pulseEnergy * 0.95f)
            val verticalMargin = h * (0.20f - pulseEnergy * 0.14f).coerceAtLeast(0.04f)
            val edgeInset = rimStrokePx * 0.5f + 1f

            if (haloScale > 0.08f) {
                haloPaint.shader = rimShader
                haloPaint.strokeWidth = rimStrokePx * (2.2f + haloScale * 1.15f + pulseEnergy * 0.85f)
                haloPaint.alpha = (rimAlpha * (46f + pulseEnergy * 48f)).toInt().coerceIn(0, 108)
                canvas.drawLine(edgeInset, verticalMargin, edgeInset, h - verticalMargin, haloPaint)
                canvas.drawLine(w - edgeInset, verticalMargin, w - edgeInset, h - verticalMargin, haloPaint)
            }

            corePaint.shader = rimShader
            corePaint.strokeWidth = rimStrokePx
            corePaint.alpha = (rimAlpha * 235f).toInt().coerceIn(0, 235)
            canvas.drawLine(edgeInset, verticalMargin, edgeInset, h - verticalMargin, corePaint)
            canvas.drawLine(w - edgeInset, verticalMargin, w - edgeInset, h - verticalMargin, corePaint)
            return
        }

        // Mode 2: Obsidian Halo — Ultra-minimal thin monochrome slate-to-cyan breathing perimeter
        if (cfg.edgeColorTheme == EdgeColorTheme.OBSIDIAN_HALO) {
            val shader = sweepShader ?: return
            val breathWave = ((sin(frame.phaseRad * 0.45f) + 1f) * 0.5f).coerceIn(0f, 1f)
            val breathLevel = (0.30f + 0.45f * smoothedLoudness + 0.25f * breathWave * (0.35f + 0.65f * smoothedLoudness)).coerceIn(0f, 1f)
            val haloAlpha = (cfg.edgeOpacity.coerceIn(0.15f, 1.0f) * masterFadeAlpha * breathLevel * 0.78f).coerceIn(0f, 1f)
            if (haloAlpha <= 0.015f) return

            val slowDegrees = (frame.phaseRad * 180f / PI.toFloat() * 0.28f) % 360f
            shaderMatrix.reset()
            shaderMatrix.postRotate(slowDegrees, w / 2f, h / 2f)
            shader.setLocalMatrix(shaderMatrix)

            val thinStrokePx = (cfg.edgeThicknessDp.coerceIn(1.0f, 8.0f) * density * 0.65f).coerceAtLeast(1.2f * density)
            val inset = thinStrokePx * 0.6f + 1f
            borderRect.set(inset, inset, w - inset, h - inset)
            val cornerRad = (resolveCornerRadiusPx(cfg) - inset).coerceAtLeast(6f * density)

            if (haloScale > 0.08f) {
                haloPaint.shader = shader
                haloPaint.strokeWidth = thinStrokePx * (2.0f + haloScale * 0.85f)
                haloPaint.alpha = (haloAlpha * 56f).toInt().coerceIn(0, 72)
                canvas.drawRoundRect(borderRect, cornerRad, cornerRad, haloPaint)
            }

            corePaint.shader = shader
            corePaint.strokeWidth = thinStrokePx
            corePaint.alpha = (haloAlpha * 210f).toInt().coerceIn(0, 210)
            canvas.drawRoundRect(borderRect, cornerRad, cornerRad, corePaint)
            return
        }

        val shader = sweepShader ?: return
        val degrees = ((frame.phaseRad * 180f / PI.toFloat()) + vocalDrive * 48f) % 360f
        shaderMatrix.reset()
        shaderMatrix.postRotate(degrees, w / 2f, h / 2f)
        shader.setLocalMatrix(shaderMatrix)

        val inset = activeStrokePx * 0.6f + 1f
        borderRect.set(inset, inset, w - inset, h - inset)
        val cornerRad = (resolveCornerRadiusPx(cfg) - inset).coerceAtLeast(6f * density)

        val isSplitMode = cfg.edgeColorTheme == EdgeColorTheme.SPLIT_BASS_VOCAL
        val bassSolid = cfg.edgeBassColorArgb.toInt() or -0x1000000
        val vocalSolid = cfg.edgeVocalColorArgb.toInt() or -0x1000000

        // Outer translucent halo stroke
        if (haloScale > 0.08f) {
            if (isSplitMode) {
                haloPaint.shader = null
                haloPaint.color = bassSolid
            } else {
                haloPaint.shader = shader
            }
            haloPaint.strokeWidth = activeStrokePx * (1.8f + haloScale * 0.9f + bassDrive * 0.6f)
            haloPaint.alpha = (dynamicOpacity * (58f + bassDrive * 44f)).toInt().coerceIn(0, 120)
            canvas.drawRoundRect(borderRect, cornerRad, cornerRad, haloPaint)
        }

        // Core 4-sided perimeter frame
        if (isSplitMode) {
            corePaint.shader = null
            corePaint.color = vocalSolid
        } else {
            corePaint.shader = shader
        }
        corePaint.strokeWidth = activeStrokePx
        corePaint.alpha = (dynamicOpacity * 255f).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(borderRect, cornerRad, cornerRad, corePaint)
    }
}
