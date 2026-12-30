package com.equiliser.dsp.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.audio.mic.LiveMicHudMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Lightweight translucent Lock-Screen HUD Activity displaying the live voice-reactive
 * **"SPEAK • MIC ON"** and **"MIC OFF"** animation directly over the Android Lock Screen
 * (waking the display when hardware Volume UP / Volume DOWN buttons are pressed).
 *
 * Works across Android 9-16 even if `SYSTEM_ALERT_WINDOW` has not been granted yet,
 * intercepts hardware Volume UP (Mic ON) / Volume DOWN (Mic OFF) directly, includes a quick
 * lock-screen tap pill to toggle Mic OFF/ON, and automatically finishes once the closing
 * "MIC OFF" animation completes.
 */
class LockScreenMicActivity : Activity() {

    companion object {
        const val EXTRA_INITIAL_MODE = "extra_initial_hud_mode"
        const val EXTRA_VENUE_LABEL = "extra_venue_label"
        const val EXTRA_ECHO_SHIELD = "extra_echo_shield"

        fun createIntent(
            context: Context,
            mode: LiveMicHudMode,
            venueLabel: String,
            echoShieldActive: Boolean
        ): Intent {
            return Intent(context, LockScreenMicActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
                putExtra(EXTRA_INITIAL_MODE, mode.name)
                putExtra(EXTRA_VENUE_LABEL, venueLabel)
                putExtra(EXTRA_ECHO_SHIELD, echoShieldActive)
            }
        }
    }

    private var hudView: LiveMicStatusOverlayView? = null
    private var quickToggleButton: TextView? = null
    private var currentMode: LiveMicHudMode = LiveMicHudMode.MIC_ON
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var telemetryJob: Job? = null
    private var hudEventJob: Job? = null
    private var lastHandledEventId: Long = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureLockScreenWindow()

        val density = resources.displayMetrics.density
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(165, 5, 9, 18))
            setOnClickListener {
                // Tapping backdrop while MIC OFF dismisses immediately
                val app = application as? EquiliserApp
                if (app?.liveMicEngine?.isMuted == true || app?.liveMicEngine?.isOnAirActive != true) {
                    finish()
                }
            }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val view = LiveMicStatusOverlayView(this).apply {
            onAutoDismissComplete = {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (!isFinishing && !isDestroyed) {
                    finish()
                }
            }
        }
        container.addView(
            view,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        // Accessible >= 48dp quick-action pill on the lock screen (works alongside Vol+/Vol-)
        val pill = TextView(this).apply {
            minHeight = (48 * density).toInt()
            minWidth = (200 * density).toInt()
            gravity = Gravity.CENTER
            setPadding((22 * density).toInt(), (10 * density).toInt(), (22 * density).toInt(), (10 * density).toInt())
            textSize = 13.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#F5F8FF"))
            contentDescription = "Toggle Live Mic On or Off"
            setOnClickListener {
                val engine = (application as? EquiliserApp)?.liveMicEngine ?: return@setOnClickListener
                if (currentMode == LiveMicHudMode.MIC_ON) {
                    engine.deactivateMicFromHardwareButton("lock_screen_tap_off")
                } else {
                    engine.activateMicFromHardwareButton("lock_screen_tap_on")
                }
            }
        }
        val pillParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = (18 * density).toInt()
        }
        container.addView(pill, pillParams)

        val containerParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        root.addView(container, containerParams)
        hudView = view
        quickToggleButton = pill
        setContentView(root)

        applyIntentMode(intent)
        startObservingLiveMic()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            applyIntentMode(intent)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val engine = (application as? EquiliserApp)?.liveMicEngine
        if (engine != null && engine.activeConfig.hardwareButtonControlEnabled) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    engine.activateMicFromHardwareButton("lock_screen_volume_up")
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    engine.deactivateMicFromHardwareButton("lock_screen_volume_down")
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        telemetryJob?.cancel()
        hudEventJob?.cancel()
        uiScope.cancel()
        hudView?.hideImmediately()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun configureLockScreenWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
    }

    private fun applyIntentMode(intent: Intent) {
        val modeName = intent.getStringExtra(EXTRA_INITIAL_MODE) ?: LiveMicHudMode.MIC_ON.name
        val mode = runCatching { LiveMicHudMode.valueOf(modeName) }.getOrDefault(LiveMicHudMode.MIC_ON)
        val venue = intent.getStringExtra(EXTRA_VENUE_LABEL) ?: "AI Adaptive"
        val echoShield = intent.getBooleanExtra(EXTRA_ECHO_SHIELD, true)
        renderMode(mode, venue, echoShield)
    }

    private fun updateQuickPillAppearance(mode: LiveMicHudMode) {
        val pill = quickToggleButton ?: return
        val density = resources.displayMetrics.density
        val isOn = mode == LiveMicHudMode.MIC_ON
        pill.text = if (isOn) "TAP TO TURN MIC OFF  •  VOL −" else "TAP TO SPEAK  •  VOL +"
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f * density
            setColor(if (isOn) Color.argb(210, 42, 16, 24) else Color.argb(210, 10, 40, 28))
            setStroke(
                (1.5f * density).toInt(),
                if (isOn) Color.parseColor("#FF5252") else Color.parseColor("#00E676")
            )
        }
        pill.background = bg
    }

    private fun renderMode(mode: LiveMicHudMode, venue: String, echoShield: Boolean) {
        val view = hudView ?: return
        currentMode = mode
        updateQuickPillAppearance(mode)
        when (mode) {
            LiveMicHudMode.MIC_ON -> {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                view.showMicOn(venue, echoShield)
            }
            LiveMicHudMode.MIC_OFF -> {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                view.showMicOff()
            }
            LiveMicHudMode.HIDDEN -> {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                finish()
            }
        }
    }

    private fun startObservingLiveMic() {
        val app = application as? EquiliserApp ?: return
        val engine = app.liveMicEngine

        lastHandledEventId = engine.liveMicHudEventFlow.value.eventId

        telemetryJob = uiScope.launch {
            engine.runtimeStateFlow.collectLatest { snap ->
                hudView?.updateLiveAudioMetrics(
                    inputDbfs = snap.inputDbfs,
                    isSpeaking = snap.isSpeechDetected || snap.noiseGateOpen,
                    venueLabel = snap.aiDetectedVenue,
                    echoShieldActive = engine.activeConfig.concertAntiEchoEnabled
                )
            }
        }

        hudEventJob = uiScope.launch {
            engine.liveMicHudEventFlow.collectLatest { evt ->
                if (evt.eventId == lastHandledEventId) return@collectLatest
                lastHandledEventId = evt.eventId
                renderMode(evt.mode, evt.venueLabel, evt.echoShieldActive)
            }
        }
    }
}
