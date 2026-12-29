package com.equiliser.dsp.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.preset.BuiltInPresets
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Callbacks invoked when the user interacts with the Floating Mini EQ Pill overlay
 * over Spotify, YouTube, BGMI, CODM, or any other app.
 */
interface FloatingPillActions {
    fun onCyclePreset()
    fun onAdjustBassBoost(deltaPercent: Float)
    fun onToggleAiMode()
    fun onAdjustVolumeBoost(deltaDb: Float)
    fun onToggleGamingFpsMode()
    fun onToggleDspPower()
    fun onHidePill()
}

/**
 * Lightweight, draggable side-edge Floating Mini EQ Pill (`TYPE_APPLICATION_OVERLAY`).
 * - Collapsed: translucent side-edge pill handle showing EQ active state.
 * - Expanded: compact HUD with 1-tap Preset cycle, Bass Boost, AI Mode, Volume Boost,
 *   Gaming FPS toggle, and DSP ON/OFF without leaving the foreground app.
 * Uses pure Android Views to stay <1 MB RAM and avoid Compose WindowManager lifecycle crashes in Services.
 */
class FloatingMiniEqPillController(
    context: Context,
    private val actions: FloatingPillActions
) {

    companion object {
        private const val TAG = "FloatingMiniEqPill"

        internal fun clampOverlayOffset(value: Int, minOffset: Int, maxOffset: Int): Int {
            return if (maxOffset < minOffset) minOffset else value.coerceIn(minOffset, maxOffset)
        }
    }

    private data class RenderSignature(
        val dspEnabled: Boolean,
        val gamingActive: Boolean,
        val aiActive: Boolean,
        val presetName: String,
        val bassInt: Int,
        val boostTenths: Int
    )

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootContainer: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isExpanded = false
    private var latestConfig: PersistedDspConfig = PersistedDspConfig()
    private var gamingModeActive = false
    private var lastRenderSignature: RenderSignature? = null
    private var lastPillBorderColor: Int = 0
    private var lastScreenWidth: Int = 0
    private var lastScreenHeight: Int = 0

    private var collapsedPillView: TextView? = null
    private var expandedPanelView: LinearLayout? = null
    private var presetValueLabel: TextView? = null
    private var bassValueLabel: TextView? = null
    private var boostValueLabel: TextView? = null
    private var aiButtonView: TextView? = null
    private var fpsButtonView: TextView? = null
    private var powerButtonView: TextView? = null

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(appContext)

    fun sync(
        config: PersistedDspConfig,
        gamingFpsEnabled: Boolean,
        uiVisible: Boolean,
        sessionActive: Boolean,
        screenInteractive: Boolean = true
    ) {
        latestConfig = config
        gamingModeActive = gamingFpsEnabled
        val shouldShow = sessionActive &&
            config.floatingMiniPillEnabled &&
            screenInteractive &&
            !uiVisible &&
            canDrawOverlays()

        if (!shouldShow) {
            detach()
            return
        }
        if (rootContainer == null) {
            attachInternal()
        } else {
            clampPositionToCurrentBounds()
        }
        renderState()
    }

    private data class UsableBounds(
        val width: Int,
        val height: Int,
        val insetTop: Int,
        val insetBottom: Int,
        val insetStart: Int,
        val insetEnd: Int
    )

    private fun currentUsableBounds(): UsableBounds {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            UsableBounds(
                width = metrics.bounds.width(),
                height = metrics.bounds.height(),
                insetTop = insets.top,
                insetBottom = insets.bottom,
                insetStart = insets.left,
                insetEnd = insets.right
            )
        } else {
            val dm = appContext.resources.displayMetrics
            UsableBounds(
                width = dm.widthPixels,
                height = dm.heightPixels,
                insetTop = dp(24f),
                insetBottom = dp(24f),
                insetStart = 0,
                insetEnd = 0
            )
        }
    }

    private fun clampLayoutParams(lp: WindowManager.LayoutParams, viewW: Int, viewH: Int) {
        val bounds = currentUsableBounds()
        val edgePad = dp(6f)
        val minX = bounds.insetEnd + edgePad
        val maxX = (bounds.width - bounds.insetStart - viewW - edgePad).coerceAtLeast(minX)
        val minY = bounds.insetTop + edgePad
        val maxY = (bounds.height - bounds.insetBottom - viewH - edgePad).coerceAtLeast(minY)
        lp.x = clampOverlayOffset(lp.x, minX, maxX)
        lp.y = clampOverlayOffset(lp.y, minY, maxY)
        lastScreenWidth = bounds.width
        lastScreenHeight = bounds.height
    }

    private fun clampPositionToCurrentBounds() {
        val container = rootContainer ?: return
        val lp = layoutParams ?: return
        val bounds = currentUsableBounds()
        if (bounds.width == lastScreenWidth && bounds.height == lastScreenHeight) return
        val oldX = lp.x
        val oldY = lp.y
        val viewW = container.width.takeIf { it > 0 } ?: dp(56f)
        val viewH = container.height.takeIf { it > 0 } ?: dp(56f)
        clampLayoutParams(lp, viewW, viewH)
        if (lp.x != oldX || lp.y != oldY) {
            runCatching { windowManager.updateViewLayout(container, lp) }
        }
    }

    private fun dp(value: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            appContext.resources.displayMetrics
        ).roundToInt()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachInternal() {
        if (rootContainer != null || !canDrawOverlays()) return
        runCatching {
            val container = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val pill = TextView(appContext).apply {
                text = "EQ"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minWidth = dp(48f)
                minHeight = dp(52f)
                setPadding(dp(10f), dp(12f), dp(10f), dp(12f))
                background = makePillDrawable(Color.parseColor("#E6141820"), Color.parseColor("#FF00E5FF"), dp(22f).toFloat())
                contentDescription = "Equiliser Pro Mini EQ Pill"
            }

            val panel = buildExpandedPanel()
            panel.visibility = if (isExpanded) View.VISIBLE else View.GONE

            container.addView(panel)
            container.addView(pill)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(6f)
                y = dp(220f)
                title = "EquiliserMiniEqPill"
            }

            var downRawX = 0f
            var downRawY = 0f
            var startX = 0
            var startY = 0
            var moved = false

            pill.setOnTouchListener { _, event ->
                val lp = layoutParams ?: return@setOnTouchListener false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = lp.x
                        startY = lp.y
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (downRawX - event.rawX).roundToInt()
                        val dy = (event.rawY - downRawY).roundToInt()
                        if (abs(dx) > dp(6f) || abs(dy) > dp(6f)) {
                            moved = true
                        }
                        if (moved) {
                            lp.x = startX + dx
                            lp.y = startY + dy
                            val viewW = container.width.takeIf { it > 0 } ?: dp(56f)
                            val viewH = container.height.takeIf { it > 0 } ?: dp(56f)
                            clampLayoutParams(lp, viewW, viewH)
                            runCatching { windowManager.updateViewLayout(container, lp) }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            isExpanded = !isExpanded
                            panel.visibility = if (isExpanded) View.VISIBLE else View.GONE
                            lastRenderSignature = null
                            renderState()
                            val viewW = container.width.takeIf { it > 0 } ?: dp(56f)
                            val viewH = container.height.takeIf { it > 0 } ?: dp(56f)
                            clampLayoutParams(lp, viewW, viewH)
                            runCatching { windowManager.updateViewLayout(container, lp) }
                        } else {
                            // Snap smoothly back to edge inside safe screen insets
                            val bounds = currentUsableBounds()
                            lp.x = bounds.insetEnd + dp(6f)
                            val viewW = container.width.takeIf { it > 0 } ?: dp(56f)
                            val viewH = container.height.takeIf { it > 0 } ?: dp(56f)
                            clampLayoutParams(lp, viewW, viewH)
                            runCatching { windowManager.updateViewLayout(container, lp) }
                        }
                        true
                    }
                    else -> false
                }
            }

            windowManager.addView(container, params)
            rootContainer = container
            layoutParams = params
            collapsedPillView = pill
            expandedPanelView = panel
        }.onFailure { err ->
            Log.w(TAG, "Unable to attach FloatingMiniEqPill: ${err.message}")
            rootContainer = null
            layoutParams = null
        }
    }

    private fun buildExpandedPanel(): LinearLayout {
        val panel = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = makePillDrawable(Color.parseColor("#F211151E"), Color.parseColor("#5500E5FF"), dp(18f).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(236f), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6f)
            }
        }

        // Header row: Title + Power + Hide
        val headerRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(appContext).apply {
            text = "MINI EQ HUD"
            setTextColor(Color.parseColor("#00E5FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val powerBtn = makeChipButton("ON", Color.parseColor("#1B4D3E"), Color.parseColor("#00E676")) {
            actions.onToggleDspPower()
        }
        val hideBtn = makeChipButton("×", Color.parseColor("#2A2D38"), Color.parseColor("#CBD5E1")) {
            isExpanded = false
            actions.onHidePill()
        }
        powerButtonView = powerBtn
        headerRow.addView(title)
        headerRow.addView(powerBtn)
        headerRow.addView(hideBtn)
        panel.addView(headerRow)

        // Preset row
        val presetLbl = TextView(appContext).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setPadding(0, dp(6f), 0, dp(4f))
        }
        presetValueLabel = presetLbl
        panel.addView(presetLbl)

        val presetCycleBtn = makeChipButton("Next Preset ▸", Color.parseColor("#1D2636"), Color.parseColor("#00E5FF")) {
            actions.onCyclePreset()
        }
        presetCycleBtn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6f) }
        panel.addView(presetCycleBtn)

        // Bass stepper row
        val bassRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), 0, dp(4f))
        }
        val bassLbl = TextView(appContext).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        bassValueLabel = bassLbl
        bassRow.addView(bassLbl)
        bassRow.addView(makeChipButton("-10%", Color.parseColor("#242936"), Color.WHITE) {
            actions.onAdjustBassBoost(-10f)
        })
        bassRow.addView(makeChipButton("+10%", Color.parseColor("#242936"), Color.parseColor("#FF7A33")) {
            actions.onAdjustBassBoost(10f)
        })
        panel.addView(bassRow)

        // Volume Boost stepper row
        val boostRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), 0, dp(6f))
        }
        val boostLbl = TextView(appContext).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        boostValueLabel = boostLbl
        boostRow.addView(boostLbl)
        boostRow.addView(makeChipButton("-1dB", Color.parseColor("#242936"), Color.WHITE) {
            actions.onAdjustVolumeBoost(-1f)
        })
        boostRow.addView(makeChipButton("+1dB", Color.parseColor("#242936"), Color.parseColor("#FFB300")) {
            actions.onAdjustVolumeBoost(1f)
        })
        panel.addView(boostRow)

        // AI Mode & Gaming FPS quick toggles
        val modeRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val aiBtn = makeChipButton("AI: OFF", Color.parseColor("#1D2636"), Color.WHITE) {
            actions.onToggleAiMode()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4f)
            }
        }
        val fpsBtn = makeChipButton("FPS: OFF", Color.parseColor("#1D2636"), Color.WHITE) {
            actions.onToggleGamingFpsMode()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        aiButtonView = aiBtn
        fpsButtonView = fpsBtn
        modeRow.addView(aiBtn)
        modeRow.addView(fpsBtn)
        panel.addView(modeRow)

        return panel
    }

    private fun makeChipButton(label: String, bgColor: Int, fgColor: Int, onClick: () -> Unit): TextView {
        return TextView(appContext).apply {
            text = label
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(48f)
            minHeight = dp(40f)
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            background = makePillDrawable(bgColor, Color.parseColor("#33FFFFFF"), dp(10f).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4f)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makePillDrawable(fillColor: Int, strokeColor: Int, radiusPx: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            setStroke(dp(1f), strokeColor)
        }
    }

    private fun renderState() {
        val cfg = latestConfig
        val presetName = BuiltInPresets.findById(cfg.activePresetId)?.name
            ?: cfg.customPresets.firstOrNull { it.id == cfg.activePresetId }?.name
            ?: "Custom"

        val sig = RenderSignature(
            dspEnabled = cfg.dspEnabled,
            gamingActive = gamingModeActive,
            aiActive = cfg.isAutoOrAiActive,
            presetName = presetName,
            bassInt = cfg.bassBoostPercent.roundToInt(),
            boostTenths = (cfg.volumeBoostDb * 10f).roundToInt()
        )
        if (sig == lastRenderSignature) return
        lastRenderSignature = sig

        val border = when {
            !cfg.dspEnabled -> Color.parseColor("#64748B")
            gamingModeActive -> Color.parseColor("#FF5252")
            cfg.isAutoOrAiActive -> Color.parseColor("#00E676")
            else -> Color.parseColor("#00E5FF")
        }
        collapsedPillView?.apply {
            text = if (cfg.dspEnabled) {
                if (gamingModeActive) "FPS" else "EQ"
            } else {
                "OFF"
            }
            if (border != lastPillBorderColor) {
                lastPillBorderColor = border
                background = makePillDrawable(Color.parseColor("#E6141820"), border, dp(22f).toFloat())
            }
        }

        presetValueLabel?.text = presetName
        bassValueLabel?.text = "Bass ${sig.bassInt}%"
        boostValueLabel?.text = String.format(java.util.Locale.US, "Boost +%.1f dB", cfg.volumeBoostDb)
        powerButtonView?.text = if (cfg.dspEnabled) "DSP ON" else "OFF"
        aiButtonView?.text = if (cfg.isAutoOrAiActive) "AI: ON" else "AI: OFF"
        fpsButtonView?.text = if (gamingModeActive) "FPS: ON" else "FPS: OFF"
    }

    fun detach() {
        val existing = rootContainer ?: return
        rootContainer = null
        layoutParams = null
        collapsedPillView = null
        expandedPanelView = null
        isExpanded = false
        lastRenderSignature = null
        lastPillBorderColor = 0
        lastScreenWidth = 0
        lastScreenHeight = 0
        runCatching {
            windowManager.removeViewImmediate(existing)
        }
    }
}
