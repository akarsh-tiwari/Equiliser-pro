package com.equiliser.dsp.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.equiliser.dsp.audio.mic.LiveMicHudMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * Hardware-accelerated, zero-allocation Studio Obsidian HUD view displaying:
 *  - **SPEAK • MIC ON**: Neon Emerald/Cyan breathing outer aura, 3 voice-reactive concentric sonar
 *    ripples, pulsing LIVE status dot, 15-bar mirrored live voice waveform equalizer, glowing mic
 *    emblem, Zero-Echo + AI Venue + Crowd Isolated badge, and "Press Vol − to turn Mic OFF" hint.
 *  - **MIC OFF**: Crisp Crimson/Amber collapsing shockwave + animated diagonal slash across the mic
 *    emblem + "MIC OFF" headline + "Standby Armed • Ultra-Low Battery".
 *
 * Both states auto-dismiss after 2 seconds and invoke [onAutoDismissComplete].
 */
class LiveMicStatusOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val HUD_DURATION_MS = 2_000L
        private const val HUD_FADE_START_MS = 1_650L
        private const val HUD_ENTER_MS = 140f
        private const val BAR_COUNT = 15

        private const val COLOR_CARD_BG_TOP = 0xFA0E172A.toInt()
        private const val COLOR_CARD_BG_BOT = 0xFA060A14.toInt()
        private const val COLOR_ON_PRIMARY = 0xFF00E676.toInt()
        private const val COLOR_ON_SECONDARY = 0xFF00E5FF.toInt()
        private const val COLOR_OFF_PRIMARY = 0xFFFF5252.toInt()
        private const val COLOR_OFF_SECONDARY = 0xFFFFB300.toInt()
        private const val COLOR_TEXT_PRIMARY = 0xFFF5F8FF.toInt()
        private const val COLOR_TEXT_MUTED = 0xFFB8C6DE.toInt()
    }

    var onAutoDismissComplete: (() -> Unit)? = null

    private var mode: LiveMicHudMode = LiveMicHudMode.HIDDEN
    private var venueSubtitle: String = "Zero-Echo Shield • AI Adaptive"
    private var hintSubtitle: String = "Press Vol − to turn Mic OFF"
    private var targetVoiceLevel: Float = 0.16f
    private var smoothVoiceLevel: Float = 0.16f
    private var isSpeakingNow: Boolean = false
    private var modeChangedAtMs: Long = 0L
    private var dismissNotified: Boolean = false
    private var animating: Boolean = false

    private val density = resources.displayMetrics.density
    private val auraRect = RectF()
    private val cardRect = RectF()
    private val micCapsuleRect = RectF()
    private val micArcRect = RectF()
    private val barRect = RectF()
    private val barHeights = FloatArray(BAR_COUNT) { 0.18f }

    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val glowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_TEXT_PRIMARY
        textSize = 18.0f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        letterSpacing = 0.04f
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_TEXT_MUTED
        textSize = 11.4f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_TEXT_MUTED
        textSize = 11.0f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private var cachedWidth = 0
    private var cachedHeight = 0

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!animating || mode == LiveMicHudMode.HIDDEN) return
            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun showMicOn(venueLabel: String, echoShieldActive: Boolean) {
        val echoTag = if (echoShieldActive) "Zero-Echo" else "Live Stage"
        venueSubtitle = "$echoTag • $venueLabel • Voice Isolated"
        hintSubtitle = "Press Vol − to turn Mic OFF"
        mode = LiveMicHudMode.MIC_ON
        modeChangedAtMs = SystemClock.elapsedRealtime()
        dismissNotified = false
        alpha = 1f
        visibility = VISIBLE
        startLoop()
    }

    fun showMicOff() {
        venueSubtitle = "Standby Armed • Ultra-Low Battery"
        hintSubtitle = "Press Vol + anytime to Speak"
        mode = LiveMicHudMode.MIC_OFF
        modeChangedAtMs = SystemClock.elapsedRealtime()
        dismissNotified = false
        alpha = 1f
        visibility = VISIBLE
        startLoop()
    }

    fun hideImmediately() {
        stopLoop()
        mode = LiveMicHudMode.HIDDEN
        visibility = GONE
    }

    fun updateLiveAudioMetrics(
        inputDbfs: Float,
        isSpeaking: Boolean,
        venueLabel: String,
        echoShieldActive: Boolean
    ) {
        val norm = ((inputDbfs + 58f) / 48f).coerceIn(0f, 1f)
        targetVoiceLevel = max(0.08f, norm)
        isSpeakingNow = isSpeaking
        if (mode == LiveMicHudMode.MIC_ON) {
            val echoTag = if (echoShieldActive) "Zero-Echo" else "Live Stage"
            venueSubtitle = "$echoTag • $venueLabel • Voice Isolated"
        }
    }

    private fun startLoop() {
        if (!animating) {
            animating = true
            removeCallbacks(frameRunnable)
            postOnAnimation(frameRunnable)
        } else {
            invalidate()
        }
    }

    private fun stopLoop() {
        animating = false
        removeCallbacks(frameRunnable)
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val screenW = resources.displayMetrics.widthPixels
        val maxScreenW = (screenW - (16f * density)).toInt().coerceAtLeast((260f * density).toInt())
        val desiredW = minOf((372f * density).toInt(), maxScreenW)
        val desiredH = (154f * density).toInt()
        val w = resolveSize(desiredW, widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cachedWidth = w
        cachedHeight = h
        bgPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h.toFloat(),
            COLOR_CARD_BG_TOP,
            COLOR_CARD_BG_BOT,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (mode == LiveMicHudMode.HIDDEN || cachedWidth <= 0 || cachedHeight <= 0) return

        val now = SystemClock.elapsedRealtime()
        val elapsedMs = max(0L, now - modeChangedAtMs)

        // Smooth voice amplitude follower
        val voiceAlpha = if (targetVoiceLevel > smoothVoiceLevel) 0.36f else 0.14f
        smoothVoiceLevel += (targetVoiceLevel - smoothVoiceLevel) * voiceAlpha

        val isOn = mode == LiveMicHudMode.MIC_ON
        var globalAlpha = 1f
        var scaleFactor = 1f

        if (elapsedMs >= HUD_DURATION_MS) {
            stopLoop()
            mode = LiveMicHudMode.HIDDEN
            if (!dismissNotified) {
                dismissNotified = true
                post { onAutoDismissComplete?.invoke() }
            }
            return
        }

        if (elapsedMs < HUD_ENTER_MS) {
            val enterT = (elapsedMs / HUD_ENTER_MS).coerceIn(0f, 1f)
            val eased = 1f - (1f - enterT) * (1f - enterT)
            globalAlpha = eased
            scaleFactor = 0.93f + 0.07f * eased
        } else if (elapsedMs > HUD_FADE_START_MS) {
            val fadeT = ((elapsedMs - HUD_FADE_START_MS).toFloat() /
                (HUD_DURATION_MS - HUD_FADE_START_MS).toFloat()).coerceIn(0f, 1f)
            globalAlpha = 1f - fadeT
            scaleFactor = 1f - 0.06f * fadeT
        }

        val primaryColor = if (isOn) COLOR_ON_PRIMARY else COLOR_OFF_PRIMARY
        val secondaryColor = if (isOn) COLOR_ON_SECONDARY else COLOR_OFF_SECONDARY
        val tSec = elapsedMs / 1000f

        val pad = 10f * density
        cardRect.set(pad, pad, cachedWidth - pad, cachedHeight - pad)
        val corner = 28f * density

        canvas.save()
        canvas.scale(scaleFactor, scaleFactor, cachedWidth * 0.5f, cachedHeight * 0.5f)

        // 0. Breathing outer neon glow aura
        val breath = 0.55f + 0.45f * sin(tSec * 3.4f).toFloat()
        val auraExpand = (3.5f + smoothVoiceLevel * 4.5f * breath) * density
        auraRect.set(
            cardRect.left - auraExpand,
            cardRect.top - auraExpand,
            cardRect.right + auraExpand,
            cardRect.bottom + auraExpand
        )
        auraPaint.color = primaryColor
        auraPaint.alpha = (((if (isOn) (28 + (smoothVoiceLevel * 38f).toInt()) else 24) * globalAlpha).toInt())
            .coerceIn(0, 255)
        canvas.drawRoundRect(auraRect, corner + auraExpand * 0.5f, corner + auraExpand * 0.5f, auraPaint)

        // 1. Glassmorphic obsidian card background (high-opacity so text stays crisp)
        bgPaint.alpha = (250 * globalAlpha).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(cardRect, corner, corner, bgPaint)

        // 2. Live reactive neon accent border
        borderPaint.color = primaryColor
        borderPaint.alpha = ((if (isOn) (165 + (smoothVoiceLevel * 90f).toInt()) else 195) * globalAlpha)
            .toInt()
            .coerceIn(0, 255)
        canvas.drawRoundRect(cardRect, corner, corner, borderPaint)

        // 3. Left voice-reactive sonar ripples + glowing microphone emblem
        val badgeCx = cardRect.left + 50f * density
        val badgeCy = cardRect.centerY()
        val baseRadius = 23f * density

        if (isOn) {
            for (r in 0 until 3) {
                val phase = ((tSec * (0.90f + smoothVoiceLevel * 0.95f) + r * 0.33f) % 1f)
                val radius = baseRadius + phase * (23f * density + smoothVoiceLevel * 14f * density)
                val ringAlpha = ((1f - phase) * (0.58f + smoothVoiceLevel * 0.42f) * 225f * globalAlpha).toInt()
                ripplePaint.color = if (r % 2 == 0) primaryColor else secondaryColor
                ripplePaint.alpha = ringAlpha.coerceIn(0, 255)
                canvas.drawCircle(badgeCx, badgeCy, radius, ripplePaint)
            }
        } else {
            val collapseT = (elapsedMs / 620f).coerceIn(0f, 1f)
            val radius = baseRadius + (1f - collapseT) * 24f * density
            ripplePaint.color = primaryColor
            ripplePaint.alpha = ((1f - collapseT) * 215f * globalAlpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(badgeCx, badgeCy, radius, ripplePaint)
        }

        // Emblem inner fill
        glowFillPaint.color = primaryColor
        glowFillPaint.alpha = ((48 + (if (isOn) (smoothVoiceLevel * 42f).toInt() else 0)) * globalAlpha).toInt()
        canvas.drawCircle(badgeCx, badgeCy, baseRadius, glowFillPaint)

        // Clean vector microphone glyph
        iconPaint.color = primaryColor
        iconPaint.alpha = (255 * globalAlpha).toInt()
        iconFillPaint.color = primaryColor
        iconFillPaint.alpha = (238 * globalAlpha).toInt()

        val capW = 8.2f * density
        val capH = 13f * density
        micCapsuleRect.set(
            badgeCx - capW * 0.5f,
            badgeCy - capH * 0.74f,
            badgeCx + capW * 0.5f,
            badgeCy + capH * 0.28f
        )
        canvas.drawRoundRect(micCapsuleRect, capW * 0.5f, capW * 0.5f, iconFillPaint)

        micArcRect.set(
            badgeCx - 10.2f * density,
            badgeCy - 4.2f * density,
            badgeCx + 10.2f * density,
            badgeCy + 9.2f * density
        )
        canvas.drawArc(micArcRect, 15f, 150f, false, iconPaint)
        canvas.drawLine(badgeCx, badgeCy + 9.2f * density, badgeCx, badgeCy + 14.4f * density, iconPaint)
        canvas.drawLine(badgeCx - 5.4f * density, badgeCy + 14.4f * density, badgeCx + 5.4f * density, badgeCy + 14.4f * density, iconPaint)

        if (!isOn) {
            // Animated diagonal slash drawing smoothly over the mic icon on MIC OFF
            val slashT = (elapsedMs / 220f).coerceIn(0f, 1f)
            val x0 = badgeCx - 12f * density
            val y0 = badgeCy - 12f * density
            val x1 = x0 + (24f * density) * slashT
            val y1 = y0 + (24f * density) * slashT
            iconPaint.color = Color.WHITE
            iconPaint.alpha = (250 * globalAlpha).toInt()
            canvas.drawLine(x0, y0, x1, y1, iconPaint)
        }

        // 4. Right text column + pulsing LIVE dot + 15-bar mirrored voice waveform
        val textLeft = cardRect.left + 94f * density
        val innerRightPad = 18f * density
        val maxContentWidth = (cardRect.right - innerRightPad - textLeft).coerceAtLeast(80f * density)
        val titleY = cardRect.top + 36f * density

        if (isOn) {
            val dotPulse = 0.45f + 0.55f * sin(tSec * 6.0f).toFloat()
            dotPaint.color = primaryColor
            dotPaint.alpha = ((140 + dotPulse * 115f) * globalAlpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(textLeft + 4.5f * density, titleY - 6.0f * density, 4.5f * density, dotPaint)
        }

        titlePaint.color = if (isOn) COLOR_TEXT_PRIMARY else COLOR_OFF_PRIMARY
        titlePaint.alpha = (255 * globalAlpha).toInt()
        val headline = if (isOn) "SPEAK • MIC ON" else "MIC OFF"
        val titleX = if (isOn) textLeft + 14f * density else textLeft
        val titleMaxW = (cardRect.right - innerRightPad - titleX).coerceAtLeast(60f * density)
        drawFittedText(canvas, headline, titleX, titleY, titleMaxW, titlePaint)

        // Sub-label (Zero-Echo + Venue + Crowd Isolated) — auto-fitted strictly inside border
        subPaint.alpha = (235 * globalAlpha).toInt()
        drawFittedText(canvas, venueSubtitle, textLeft, titleY + 19f * density, maxContentWidth, subPaint)

        // Live 15-bar mirrored voice equalizer when MIC ON (or subtle flat bars when MIC OFF)
        val eqTop = titleY + 29f * density
        val eqHeight = 28f * density
        val barWidth = 4.6f * density
        val maxBarSpan = (maxContentWidth - barWidth).coerceAtLeast(40f * density)
        val barGap = minOf(4.4f * density, (maxBarSpan / (BAR_COUNT - 1)) - barWidth).coerceAtLeast(1.8f * density)
        val effectiveBarWidth = minOf(barWidth, (maxContentWidth - barGap * (BAR_COUNT - 1)) / BAR_COUNT).coerceAtLeast(2f * density)
        val centerIndex = (BAR_COUNT - 1) * 0.5f
        for (i in 0 until BAR_COUNT) {
            val wave = if (isOn) {
                val centerBias = 1f - abs(i - centerIndex) / (centerIndex + 1.4f)
                val osc = 0.5f + 0.5f * sin(tSec * (8.2f + i * 0.85f) + i * 0.65f).toFloat()
                val level = if (isSpeakingNow) {
                    (0.22f + smoothVoiceLevel * 0.90f * centerBias) * (0.48f + 0.52f * osc)
                } else {
                    (0.14f + smoothVoiceLevel * 0.44f * centerBias) * (0.58f + 0.42f * osc)
                }
                level.coerceIn(0.12f, 1f)
            } else {
                val collapse = (1f - (elapsedMs / 450f).coerceIn(0f, 1f)) * 0.30f
                0.10f + collapse
            }
            barHeights[i] += (wave - barHeights[i]) * 0.38f
            val h = max(3.5f * density, barHeights[i] * eqHeight)
            val left = textLeft + i * (effectiveBarWidth + barGap)
            val top = eqTop + (eqHeight - h) * 0.5f
            barRect.set(left, top, left + effectiveBarWidth, top + h)
            barPaint.color = if (isOn) {
                if (i % 2 == 0) primaryColor else secondaryColor
            } else {
                secondaryColor
            }
            barPaint.alpha = ((if (isOn) 242 else 135) * globalAlpha).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(barRect, effectiveBarWidth * 0.5f, effectiveBarWidth * 0.5f, barPaint)
        }

        // Bottom hardware-button hint — auto-fitted strictly inside border
        hintPaint.color = if (isOn) secondaryColor else COLOR_TEXT_MUTED
        hintPaint.alpha = (230 * globalAlpha).toInt()
        drawFittedText(canvas, hintSubtitle, textLeft, cardRect.bottom - 14f * density, maxContentWidth, hintPaint)

        canvas.restore()
    }

    private fun drawFittedText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        maxWidth: Float,
        paint: Paint
    ) {
        if (text.isEmpty() || maxWidth <= 0f) return
        val originalSize = paint.textSize
        val measured = paint.measureText(text)
        if (measured > maxWidth) {
            val scale = (maxWidth / measured).coerceIn(0.68f, 1f)
            paint.textSize = originalSize * scale
        }
        canvas.drawText(text, x, y, paint)
        paint.textSize = originalSize
    }
}
