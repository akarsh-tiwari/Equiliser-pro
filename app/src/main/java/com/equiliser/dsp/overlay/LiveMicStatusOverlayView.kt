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
import android.view.Choreographer
import android.view.View
import com.equiliser.dsp.audio.mic.LiveMicHudMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * Hardware-accelerated, zero-allocation Studio Obsidian HUD view driven by [Choreographer.FrameCallback]
 * so animations run smoothly even when Android's system Animator duration scale is set to 0x or
 * Battery Saver is active.
 *
 *  - **MIC LIVE**: Emerald/Cyan live-amplitude sonar ripples, pulsing LIVE dot, optional pulsing
 *    crimson `REC` badge when Studio Recorder is active, 15-bar voice waveform, and Divine Bed /
 *    Zero-Echo telemetry subtitle.
 *  - **MIC MUTED**: Smooth red/amber ring collapse + animated diagonal slash across the mic emblem,
 *    auto-dismissing ~1.4 seconds after the collapse begins.
 */
class LiveMicStatusOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val FLOATING_ON_DURATION_MS = 2_400L
        const val OFF_DISMISS_DURATION_MS = 1_400L
        private const val FADE_OUT_WINDOW_MS = 320L
        private const val HUD_ENTER_MS = 140f
        private const val BAR_COUNT = 15

        private const val COLOR_CARD_BG_TOP = 0xFA0E172A.toInt()
        private const val COLOR_CARD_BG_BOT = 0xFA060A14.toInt()
        private const val COLOR_ON_PRIMARY = 0xFF00E676.toInt()
        private const val COLOR_ON_SECONDARY = 0xFF00E5FF.toInt()
        private const val COLOR_OFF_PRIMARY = 0xFFFF5252.toInt()
        private const val COLOR_OFF_SECONDARY = 0xFFFFB300.toInt()
        private const val COLOR_REC_CRIMSON = 0xFFFF1744.toInt()
        private const val COLOR_TEXT_PRIMARY = 0xFFF5F8FF.toInt()
        private const val COLOR_TEXT_MUTED = 0xFFB8C6DE.toInt()
    }

    var onAutoDismissComplete: (() -> Unit)? = null

    /**
     * When true (used by [LockScreenMicActivity]), keeps the MIC LIVE animation active on screen
     * until muted or dismissed, and auto-dismisses ~1.4s after MIC MUTED collapse completes.
     * When false (unlocked floating overlay), auto-dismisses cleanly after displaying.
     */
    var stayVisibleWhileMicOn: Boolean = false

    private var mode: LiveMicHudMode = LiveMicHudMode.HIDDEN
    private var venueSubtitle: String = "Zero-Echo Shield • AI Adaptive"
    private var hintSubtitle: String = "Press Vol − to mute"
    private var isRecordingActive: Boolean = false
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
    private val recPillRect = RectF()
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
    private val recPillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val recTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_REC_CRIMSON
        textSize = 10.5f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        letterSpacing = 0.06f
    }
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

    // Choreographer frame callback ensures 60+ FPS updates even when Animator Duration Scale == 0x
    private val choreographerCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!animating || mode == LiveMicHudMode.HIDDEN) return
            invalidate()
            if (animating && mode != LiveMicHudMode.HIDDEN) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_HARDWARE, null)
        alpha = 1f
        visibility = VISIBLE
    }

    fun showMicOn(
        venueLabel: String,
        echoShieldActive: Boolean,
        isRecording: Boolean = false,
        divineBedActive: Boolean = false
    ) {
        val echoTag = if (echoShieldActive) "Zero-Echo" else "Live Stage"
        val bedTag = if (divineBedActive) " • Divine Bed" else ""
        venueSubtitle = "$echoTag • $venueLabel$bedTag"
        hintSubtitle = "Press Vol − to mute"
        isRecordingActive = isRecording
        mode = LiveMicHudMode.MIC_ON
        modeChangedAtMs = SystemClock.elapsedRealtime()
        dismissNotified = false
        alpha = 1f
        visibility = VISIBLE
        startLoop()
    }

    fun showMicOff() {
        venueSubtitle = "Standby Armed • Ultra-Low Battery"
        hintSubtitle = "Press Vol + anytime to go Live"
        isRecordingActive = false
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
        echoShieldActive: Boolean,
        isRecording: Boolean = isRecordingActive,
        divineBedActive: Boolean = false
    ) {
        val norm = ((inputDbfs + 58f) / 48f).coerceIn(0f, 1f)
        targetVoiceLevel = max(0.08f, norm)
        isSpeakingNow = isSpeaking
        isRecordingActive = isRecording
        if (mode == LiveMicHudMode.MIC_ON) {
            val echoTag = if (echoShieldActive) "Zero-Echo" else "Live Stage"
            val bedTag = if (divineBedActive) " • Divine Bed" else ""
            venueSubtitle = "$echoTag • $venueLabel$bedTag"
        }
    }

    private fun startLoop() {
        if (!animating) {
            animating = true
            runCatching {
                Choreographer.getInstance().removeFrameCallback(choreographerCallback)
                Choreographer.getInstance().postFrameCallback(choreographerCallback)
            }.onFailure {
                invalidate()
            }
        } else {
            invalidate()
        }
    }

    private fun stopLoop() {
        animating = false
        runCatching {
            Choreographer.getInstance().removeFrameCallback(choreographerCallback)
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val screenW = resources.displayMetrics.widthPixels
        val maxScreenW = (screenW - (16f * density)).toInt().coerceAtLeast((260f * density).toInt())
        val desiredW = minOf((372f * density).toInt(), maxScreenW)
        val desiredH = (156f * density).toInt()
        val w = resolveSize(desiredW, widthMeasureSpec).coerceAtLeast((240f * density).toInt())
        val h = resolveSize(desiredH, heightMeasureSpec).coerceAtLeast((140f * density).toInt())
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
        val autoDismissDurationMs = when {
            isOn && stayVisibleWhileMicOn -> Long.MAX_VALUE
            isOn -> FLOATING_ON_DURATION_MS
            else -> OFF_DISMISS_DURATION_MS
        }

        if (elapsedMs >= autoDismissDurationMs) {
            stopLoop()
            mode = LiveMicHudMode.HIDDEN
            if (!dismissNotified) {
                dismissNotified = true
                post { onAutoDismissComplete?.invoke() }
            }
            return
        }

        var globalAlpha = 1f
        var scaleFactor = 1f

        if (elapsedMs < HUD_ENTER_MS) {
            val enterT = (elapsedMs / HUD_ENTER_MS).coerceIn(0f, 1f)
            val eased = 1f - (1f - enterT) * (1f - enterT)
            globalAlpha = eased
            scaleFactor = 0.93f + 0.07f * eased
        } else if (autoDismissDurationMs != Long.MAX_VALUE) {
            val fadeStartMs = (autoDismissDurationMs - FADE_OUT_WINDOW_MS).coerceAtLeast(0L)
            if (elapsedMs > fadeStartMs) {
                val fadeT = ((elapsedMs - fadeStartMs).toFloat() / FADE_OUT_WINDOW_MS.toFloat()).coerceIn(0f, 1f)
                globalAlpha = 1f - fadeT
                scaleFactor = 1f - 0.06f * fadeT
            }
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

        // 1. Glassmorphic obsidian card background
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
            // Red/amber smooth ring collapse
            val collapseT = (elapsedMs / 680f).coerceIn(0f, 1f)
            val radiusOuter = baseRadius + (1f - collapseT) * 26f * density
            val radiusInner = baseRadius + (1f - collapseT) * 14f * density
            ripplePaint.color = primaryColor
            ripplePaint.alpha = ((1f - collapseT) * 220f * globalAlpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(badgeCx, badgeCy, radiusOuter, ripplePaint)
            ripplePaint.color = secondaryColor
            ripplePaint.alpha = ((1f - collapseT) * 175f * globalAlpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(badgeCx, badgeCy, radiusInner, ripplePaint)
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
            val slashT = (elapsedMs / 220f).coerceIn(0f, 1f)
            val x0 = badgeCx - 12f * density
            val y0 = badgeCy - 12f * density
            val x1 = x0 + (24f * density) * slashT
            val y1 = y0 + (24f * density) * slashT
            iconPaint.color = Color.WHITE
            iconPaint.alpha = (250 * globalAlpha).toInt()
            canvas.drawLine(x0, y0, x1, y1, iconPaint)
        }

        // 4. Right text column + pulsing LIVE dot + optional REC badge + 15-bar waveform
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

        // Draw pulsing REC pill on right side of header if Studio Recorder is active
        var recReserveWidth = 0f
        if (isOn && isRecordingActive) {
            val recPillW = 54f * density
            val recPillH = 20f * density
            val recLeft = cardRect.right - innerRightPad - recPillW
            val recTop = titleY - 15.5f * density
            recPillRect.set(recLeft, recTop, recLeft + recPillW, recTop + recPillH)
            recPillBgPaint.color = COLOR_REC_CRIMSON
            recPillBgPaint.alpha = (46 * globalAlpha).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(recPillRect, recPillH * 0.5f, recPillH * 0.5f, recPillBgPaint)

            val recPulse = 0.45f + 0.55f * sin(tSec * 7.5f).toFloat()
            dotPaint.color = COLOR_REC_CRIMSON
            dotPaint.alpha = ((135 + recPulse * 120f) * globalAlpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(recLeft + 10f * density, recPillRect.centerY(), 3.6f * density, dotPaint)

            recTextPaint.alpha = (255 * globalAlpha).toInt().coerceIn(0, 255)
            canvas.drawText("REC", recLeft + 18f * density, recPillRect.centerY() + 3.8f * density, recTextPaint)
            recReserveWidth = recPillW + 8f * density
        }

        titlePaint.color = if (isOn) COLOR_TEXT_PRIMARY else COLOR_OFF_PRIMARY
        titlePaint.alpha = (255 * globalAlpha).toInt()
        val headline = if (isOn) "MIC LIVE" else "MIC MUTED"
        val titleX = if (isOn) textLeft + 14f * density else textLeft
        val titleMaxW = (cardRect.right - innerRightPad - recReserveWidth - titleX).coerceAtLeast(60f * density)
        drawFittedText(canvas, headline, titleX, titleY, titleMaxW, titlePaint)

        // Sub-label
        subPaint.alpha = (235 * globalAlpha).toInt()
        drawFittedText(canvas, venueSubtitle, textLeft, titleY + 19f * density, maxContentWidth, subPaint)

        // Live 15-bar mirrored voice equalizer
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

        // Bottom hardware-button hint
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
