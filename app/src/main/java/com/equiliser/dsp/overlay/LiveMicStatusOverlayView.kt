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
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Hardware-accelerated, zero-allocation Studio Obsidian HUD view displaying:
 *  - **SPEAK • MIC ON**: Neon Emerald/Cyan sonar ripples synced to real-time vocal amplitude,
 *    animated 9-bar voice equalizer, glowing capsule emblem, AI venue + Zero-Echo badge, and
 *    "Vol − to turn OFF" hint — stays live for the entire duration of speech.
 *  - **MIC OFF**: Crisp Coral/Amber collapsing pulse + slashed mic glyph + "MIC OFF" transition
 *    that gracefully fades out after 1.75 seconds and invokes [onAutoDismissComplete].
 */
class LiveMicStatusOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        private const val MIC_OFF_DURATION_MS = 1750L
        private const val MIC_OFF_FADE_START_MS = 1350L
        private const val BAR_COUNT = 9

        private const val COLOR_CARD_BG_TOP = 0xEE0D1524.toInt()
        private const val COLOR_CARD_BG_BOT = 0xEE070B14.toInt()
        private const val COLOR_ON_PRIMARY = 0xFF00E676.toInt()
        private const val COLOR_ON_SECONDARY = 0xFF00E5FF.toInt()
        private const val COLOR_OFF_PRIMARY = 0xFFFF5252.toInt()
        private const val COLOR_OFF_SECONDARY = 0xFFFFB300.toInt()
        private const val COLOR_TEXT_PRIMARY = 0xFFF5F8FF.toInt()
        private const val COLOR_TEXT_MUTED = 0xFFA6B4CC.toInt()
    }

    var onAutoDismissComplete: (() -> Unit)? = null

    private var mode: LiveMicHudMode = LiveMicHudMode.HIDDEN
    private var venueSubtitle: String = "Zero-Echo • AI Adaptive"
    private var hintSubtitle: String = "Press Vol − to turn Mic OFF"
    private var targetVoiceLevel: Float = 0.15f
    private var smoothVoiceLevel: Float = 0.15f
    private var isSpeakingNow: Boolean = false
    private var modeChangedAtMs: Long = 0L
    private var dismissNotified: Boolean = false
    private var animating: Boolean = false

    private val density = resources.displayMetrics.density
    private val cardRect = RectF()
    private val micCapsuleRect = RectF()
    private val barRect = RectF()
    private val barHeights = FloatArray(BAR_COUNT) { 0.2f }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val glowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.3f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_TEXT_PRIMARY
        textSize = 18.5f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        letterSpacing = 0.06f
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_TEXT_MUTED
        textSize = 12.2f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_TEXT_MUTED
        textSize = 11.2f * density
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
        val echoTag = if (echoShieldActive) "Zero-Echo Shield" else "Live Stage"
        venueSubtitle = "$echoTag • $venueLabel"
        hintSubtitle = "Press Vol − to turn Mic OFF"
        mode = LiveMicHudMode.MIC_ON
        modeChangedAtMs = SystemClock.elapsedRealtime()
        dismissNotified = false
        alpha = 1f
        visibility = VISIBLE
        startLoop()
    }

    fun showMicOff() {
        venueSubtitle = "Standby Ready • Zero Battery Drain"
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
            val echoTag = if (echoShieldActive) "Zero-Echo Shield" else "Live Stage"
            venueSubtitle = "$echoTag • $venueLabel"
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
        val desiredW = (328f * density).toInt()
        val desiredH = (128f * density).toInt()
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
        val voiceAlpha = if (targetVoiceLevel > smoothVoiceLevel) 0.34f else 0.14f
        smoothVoiceLevel += (targetVoiceLevel - smoothVoiceLevel) * voiceAlpha

        val isOn = mode == LiveMicHudMode.MIC_ON
        var globalAlpha = 1f
        var scaleFactor = 1f

        if (isOn) {
            val enterT = (elapsedMs / 240f).coerceIn(0f, 1f)
            val eased = 1f - (1f - enterT) * (1f - enterT)
            globalAlpha = eased
            scaleFactor = 0.92f + 0.08f * eased
        } else {
            if (elapsedMs >= MIC_OFF_DURATION_MS) {
                stopLoop()
                mode = LiveMicHudMode.HIDDEN
                if (!dismissNotified) {
                    dismissNotified = true
                    post { onAutoDismissComplete?.invoke() }
                }
                return
            }
            if (elapsedMs > MIC_OFF_FADE_START_MS) {
                val fadeT = ((elapsedMs - MIC_OFF_FADE_START_MS).toFloat() /
                    (MIC_OFF_DURATION_MS - MIC_OFF_FADE_START_MS).toFloat()).coerceIn(0f, 1f)
                globalAlpha = 1f - fadeT
                scaleFactor = 1f - 0.07f * fadeT
            }
        }

        val primaryColor = if (isOn) COLOR_ON_PRIMARY else COLOR_OFF_PRIMARY
        val secondaryColor = if (isOn) COLOR_ON_SECONDARY else COLOR_OFF_SECONDARY

        val pad = 8f * density
        cardRect.set(pad, pad, cachedWidth - pad, cachedHeight - pad)
        val corner = 26f * density

        canvas.save()
        canvas.scale(scaleFactor, scaleFactor, cachedWidth * 0.5f, cachedHeight * 0.5f)

        // 1. Glassmorphic obsidian card background
        bgPaint.alpha = (240 * globalAlpha).toInt()
        canvas.drawRoundRect(cardRect, corner, corner, bgPaint)

        // 2. Subtle neon accent border
        borderPaint.color = primaryColor
        borderPaint.alpha = ((if (isOn) (150 + (smoothVoiceLevel * 95f).toInt()) else 180) * globalAlpha).toInt()
        canvas.drawRoundRect(cardRect, corner, corner, borderPaint)

        // 3. Left sonar ripple + glowing microphone emblem
        val badgeCx = cardRect.left + 48f * density
        val badgeCy = cardRect.centerY()
        val baseRadius = 21f * density
        val tSec = elapsedMs / 1000f

        if (isOn) {
            for (r in 0 until 3) {
                val phase = ((tSec * (0.85f + smoothVoiceLevel * 0.8f) + r * 0.33f) % 1f)
                val radius = baseRadius + phase * (22f * density + smoothVoiceLevel * 12f * density)
                val ringAlpha = ((1f - phase) * (0.55f + smoothVoiceLevel * 0.45f) * 210f * globalAlpha).toInt()
                ripplePaint.color = if (r % 2 == 0) primaryColor else secondaryColor
                ripplePaint.alpha = ringAlpha.coerceIn(0, 255)
                canvas.drawCircle(badgeCx, badgeCy, radius, ripplePaint)
            }
        } else {
            val collapseT = (elapsedMs / 650f).coerceIn(0f, 1f)
            val radius = baseRadius + (1f - collapseT) * 22f * density
            ripplePaint.color = primaryColor
            ripplePaint.alpha = ((1f - collapseT) * 200f * globalAlpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(badgeCx, badgeCy, radius, ripplePaint)
        }

        // Emblem circle fill
        glowFillPaint.color = primaryColor
        glowFillPaint.alpha = (46 * globalAlpha).toInt()
        canvas.drawCircle(badgeCx, badgeCy, baseRadius, glowFillPaint)

        // Microphone vector glyph (clean capsule + stand + slash when OFF)
        iconPaint.color = primaryColor
        iconPaint.alpha = (255 * globalAlpha).toInt()
        iconFillPaint.color = primaryColor
        iconFillPaint.alpha = (230 * globalAlpha).toInt()

        val capW = 7.5f * density
        val capH = 12f * density
        micCapsuleRect.set(
            badgeCx - capW * 0.5f,
            badgeCy - capH * 0.72f,
            badgeCx + capW * 0.5f,
            badgeCy + capH * 0.28f
        )
        canvas.drawRoundRect(micCapsuleRect, capW * 0.5f, capW * 0.5f, iconFillPaint)

        val arcRect = RectF(
            badgeCx - 9.5f * density,
            badgeCy - 4f * density,
            badgeCx + 9.5f * density,
            badgeCy + 8.5f * density
        )
        canvas.drawArc(arcRect, 15f, 150f, false, iconPaint)
        canvas.drawLine(badgeCx, badgeCy + 8.5f * density, badgeCx, badgeCy + 13.5f * density, iconPaint)
        canvas.drawLine(badgeCx - 5f * density, badgeCy + 13.5f * density, badgeCx + 5f * density, badgeCy + 13.5f * density, iconPaint)

        if (!isOn) {
            iconPaint.color = Color.WHITE
            iconPaint.alpha = (245 * globalAlpha).toInt()
            canvas.drawLine(
                badgeCx - 11f * density,
                badgeCy - 11f * density,
                badgeCx + 11f * density,
                badgeCy + 11f * density,
                iconPaint
            )
        }

        // 4. Right text column + Live 9-bar voice equalizer
        val textLeft = cardRect.left + 94f * density
        val titleY = cardRect.top + 34f * density
        titlePaint.color = if (isOn) COLOR_TEXT_PRIMARY else COLOR_OFF_PRIMARY
        titlePaint.alpha = (255 * globalAlpha).toInt()
        val headline = if (isOn) "SPEAK • MIC ON" else "MIC OFF"
        canvas.drawText(headline, textLeft, titleY, titlePaint)

        // Sub-label (Venue / Zero-Echo Shield)
        subPaint.alpha = (225 * globalAlpha).toInt()
        canvas.drawText(venueSubtitle, textLeft, titleY + 18f * density, subPaint)

        // Live 9-bar voice equalizer when MIC ON (or flat quiet pulse when MIC OFF)
        val eqTop = titleY + 26f * density
        val eqHeight = 20f * density
        val barWidth = 5.5f * density
        val barGap = 4.5f * density
        for (i in 0 until BAR_COUNT) {
            val wave = if (isOn) {
                val centerBias = 1f - kotlin.math.abs(i - 4f) / 5.2f
                val osc = 0.5f + 0.5f * sin(tSec * (7.5f + i * 1.1f) + i * 0.8f).toFloat()
                val level = if (isSpeakingNow) {
                    (0.24f + smoothVoiceLevel * 0.85f * centerBias) * (0.55f + 0.45f * osc)
                } else {
                    (0.16f + smoothVoiceLevel * 0.45f * centerBias) * (0.6f + 0.4f * osc)
                }
                level.coerceIn(0.12f, 1f)
            } else {
                0.12f
            }
            barHeights[i] += (wave - barHeights[i]) * 0.35f
            val h = max(3f * density, barHeights[i] * eqHeight)
            val left = textLeft + i * (barWidth + barGap)
            val top = eqTop + (eqHeight - h) * 0.5f
            barRect.set(left, top, left + barWidth, top + h)
            barPaint.color = if (isOn) {
                if (i % 2 == 0) primaryColor else secondaryColor
            } else {
                secondaryColor
            }
            barPaint.alpha = ((if (isOn) 235 else 130) * globalAlpha).toInt()
            canvas.drawRoundRect(barRect, barWidth * 0.5f, barWidth * 0.5f, barPaint)
        }

        // Bottom hint ("Press Vol − to turn Mic OFF")
        hintPaint.color = if (isOn) secondaryColor else COLOR_TEXT_MUTED
        hintPaint.alpha = (210 * globalAlpha).toInt()
        canvas.drawText(hintSubtitle, textLeft, cardRect.bottom - 12f * density, hintPaint)

        canvas.restore()
    }
}
