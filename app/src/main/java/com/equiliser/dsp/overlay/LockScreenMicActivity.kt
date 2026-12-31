package com.equiliser.dsp.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.audio.mic.LiveMicHudMode
import com.equiliser.dsp.model.LiveMicVolumeButtonMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Lightweight translucent Lock-Screen HUD Activity displaying the live voice-reactive
 * **"MIC LIVE"** (with optional pulsing `REC` badge) and **"MIC MUTED"** ring-collapse
 * animation directly over the Android 9–16 Lock Screen.
 *
 * - Intercepts hardware `KEYCODE_VOLUME_UP` and `KEYCODE_VOLUME_DOWN` (`ACTION_DOWN`, `repeatCount == 0`)
 *   inside [dispatchKeyEvent], routing through the shared 280 ms debounced handler and returning `true`.
 * - Observes live Mic state / RMS / REC / Divine Bed via `StateFlow` without recreating the Activity.
 * - Stays visible while Mic is LIVE with a clear 1-tap Mute/Dismiss action, and auto-dismisses
 *   ~1.4 seconds after the Mic OFF collapse animation completes.
 */
class LockScreenMicActivity : Activity() {

    companion object {
        const val EXTRA_INITIAL_MODE = "extra_initial_hud_mode"
        const val EXTRA_VENUE_LABEL = "extra_venue_label"
        const val EXTRA_ECHO_SHIELD = "extra_echo_shield"
        const val EXTRA_IS_RECORDING = "extra_is_recording"
        const val EXTRA_DIVINE_BED_ACTIVE = "extra_divine_bed_active"

        fun createIntent(
            context: Context,
            mode: LiveMicHudMode,
            venueLabel: String,
            echoShieldActive: Boolean,
            isRecording: Boolean = false,
            divineBedActive: Boolean = false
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
                putExtra(EXTRA_IS_RECORDING, isRecording)
                putExtra(EXTRA_DIVINE_BED_ACTIVE, divineBedActive)
            }
        }
    }

    private var hudView: LiveMicStatusOverlayView? = null
    private var quickToggleButton: TextView? = null
    private var dismissButton: TextView? = null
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
            setBackgroundColor(Color.argb(175, 5, 9, 18))
            setOnClickListener {
                // Tapping backdrop dismisses when muted (or hides HUD while keeping mic running)
                if (currentMode != LiveMicHudMode.MIC_ON) {
                    finish()
                }
            }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val view = LiveMicStatusOverlayView(this).apply {
            stayVisibleWhileMicOn = true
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

        // Accessible >= 48dp quick-action buttons on lock screen
        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val pill = TextView(this).apply {
            minHeight = (48 * density).toInt()
            minWidth = (180 * density).toInt()
            gravity = Gravity.CENTER
            setPadding((20 * density).toInt(), (10 * density).toInt(), (20 * density).toInt(), (10 * density).toInt())
            textSize = 13.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#F5F8FF"))
            contentDescription = "Mute or Unmute Live Mic"
            setOnClickListener {
                val engine = (application as? EquiliserApp)?.liveMicEngine ?: return@setOnClickListener
                if (currentMode == LiveMicHudMode.MIC_ON) {
                    engine.deactivateMicFromHardwareButton("lock_screen_tap_off")
                } else {
                    engine.activateMicFromHardwareButton("lock_screen_tap_on")
                }
            }
        }
        buttonRow.addView(
            pill,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val dismissBtn = TextView(this).apply {
            minHeight = (48 * density).toInt()
            minWidth = (88 * density).toInt()
            gravity = Gravity.CENTER
            setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
            textSize = 13f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            text = "DISMISS"
            setTextColor(Color.parseColor("#B8C6DE"))
            contentDescription = "Dismiss Lock Screen Mic HUD"
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f * density
                setColor(Color.argb(190, 22, 30, 48))
                setStroke((1.2f * density).toInt(), Color.argb(150, 148, 163, 184))
            }
            setOnClickListener {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                finish()
            }
        }
        val dismissParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginStart = (10 * density).toInt()
        }
        buttonRow.addView(dismissBtn, dismissParams)

        val rowParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = (18 * density).toInt()
        }
        container.addView(buttonRow, rowParams)

        val containerParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        root.addView(container, containerParams)
        hudView = view
        quickToggleButton = pill
        dismissButton = dismissBtn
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

    /**
     * Intercepts hardware Volume Up & Volume Down (`ACTION_DOWN`, `repeatCount == 0`) directly
     * via the shared 280 ms debounced handler in [LiveMicEngine] so lock-screen volume presses
     * never leak to the system ringer/media volume bar.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val engine = (application as? EquiliserApp)?.liveMicEngine
        if (engine != null && engine.activeConfig.hardwareButtonControlEnabled) {
            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                if (engine.handleLockScreenVolumeKeyEvent(
                        keyCode = event.keyCode,
                        action = event.action,
                        repeatCount = event.repeatCount,
                        nowMs = SystemClock.elapsedRealtime()
                    )
                ) {
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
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
        }
        // Keep legacy flags alongside API 27+ calls for OEM lock-screen resilience
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
    }

    private fun applyIntentMode(intent: Intent) {
        val modeName = intent.getStringExtra(EXTRA_INITIAL_MODE) ?: LiveMicHudMode.MIC_ON.name
        val mode = runCatching { LiveMicHudMode.valueOf(modeName) }.getOrDefault(LiveMicHudMode.MIC_ON)
        val venue = intent.getStringExtra(EXTRA_VENUE_LABEL) ?: "AI Adaptive"
        val echoShield = intent.getBooleanExtra(EXTRA_ECHO_SHIELD, true)
        val isRecording = intent.getBooleanExtra(EXTRA_IS_RECORDING, false)
        val divineBedActive = intent.getBooleanExtra(EXTRA_DIVINE_BED_ACTIVE, false)
        renderMode(mode, venue, echoShield, isRecording, divineBedActive)
    }

    private fun updateQuickPillAppearance(mode: LiveMicHudMode) {
        val pill = quickToggleButton ?: return
        val density = resources.displayMetrics.density
        val isOn = mode == LiveMicHudMode.MIC_ON
        val volMode = (application as? EquiliserApp)?.liveMicEngine?.activeConfig?.volumeButtonMode
            ?: LiveMicVolumeButtonMode.UP_ON_DOWN_OFF
        pill.text = if (isOn) {
            if (volMode == LiveMicVolumeButtonMode.EITHER_KEY_TOGGLES) {
                "MUTE MIC  •  VOL ±"
            } else {
                "MUTE MIC  •  VOL −"
            }
        } else {
            if (volMode == LiveMicVolumeButtonMode.EITHER_KEY_TOGGLES) {
                "GO LIVE  •  VOL ±"
            } else {
                "GO LIVE  •  VOL +"
            }
        }
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f * density
            setColor(if (isOn) Color.argb(215, 42, 16, 24) else Color.argb(215, 10, 40, 28))
            setStroke(
                (1.5f * density).toInt(),
                if (isOn) Color.parseColor("#FF5252") else Color.parseColor("#00E676")
            )
        }
        pill.background = bg
        dismissButton?.visibility = if (isOn) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun renderMode(
        mode: LiveMicHudMode,
        venue: String,
        echoShield: Boolean,
        isRecording: Boolean,
        divineBedActive: Boolean
    ) {
        val view = hudView ?: return
        currentMode = mode
        updateQuickPillAppearance(mode)
        when (mode) {
            LiveMicHudMode.MIC_ON -> {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                view.stayVisibleWhileMicOn = true
                view.showMicOn(
                    venueLabel = venue,
                    echoShieldActive = echoShield,
                    isRecording = isRecording,
                    divineBedActive = divineBedActive
                )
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
                    echoShieldActive = engine.activeConfig.concertAntiEchoEnabled,
                    isRecording = engine.studioRecorder.isRecording,
                    divineBedActive = engine.divineBedEngine.isAudiblyActive()
                )
            }
        }

        hudEventJob = uiScope.launch {
            engine.liveMicHudEventFlow.collectLatest { evt ->
                if (evt.eventId == lastHandledEventId) return@collectLatest
                lastHandledEventId = evt.eventId
                renderMode(
                    mode = evt.mode,
                    venue = evt.venueLabel,
                    echoShield = evt.echoShieldActive,
                    isRecording = evt.isRecording,
                    divineBedActive = evt.divineBedActive
                )
            }
        }
    }
}
