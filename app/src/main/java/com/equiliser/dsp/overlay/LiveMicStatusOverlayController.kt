package com.equiliser.dsp.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager

/**
 * Pure JVM-testable visual surface routing target for Live Mic status animations.
 */
enum class LiveMicHudDisplayTarget {
    LOCK_SCREEN_ACTIVITY,
    FLOATING_OVERLAY,
    NONE
}

/**
 * Deterministic router selecting [LockScreenMicActivity] whenever the device keyguard is locked
 * or the screen is off (because `TYPE_APPLICATION_OVERLAY` is suppressed on Android 12+ lock screens),
 * and [LiveMicStatusOverlayView] when unlocked (if overlay permission is granted).
 */
object LiveMicOverlayRouter {
    fun resolveTarget(
        animationEnabled: Boolean,
        isKeyguardLocked: Boolean,
        isScreenInteractive: Boolean,
        canDrawOverlays: Boolean
    ): LiveMicHudDisplayTarget {
        if (!animationEnabled) return LiveMicHudDisplayTarget.NONE
        if (isKeyguardLocked || !isScreenInteractive) {
            return LiveMicHudDisplayTarget.LOCK_SCREEN_ACTIVITY
        }
        return if (canDrawOverlays) {
            LiveMicHudDisplayTarget.FLOATING_OVERLAY
        } else {
            LiveMicHudDisplayTarget.NONE
        }
    }
}

/**
 * Manages the floating non-blocking "MIC LIVE" / "MIC MUTED" system overlay HUD when the phone
 * is unlocked and the user is inside other apps.
 *
 * Checks [Settings.canDrawOverlays] on the Main Thread, configures `TYPE_APPLICATION_OVERLAY`
 * with `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN`, and detaches cleanly
 * once the closing animation finishes.
 */
class LiveMicStatusOverlayController(
    context: Context
) {
    companion object {
        private const val TAG = "LiveMicHudOverlay"
    }

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var hudView: LiveMicStatusOverlayView? = null
    private var attached: Boolean = false

    fun canDrawOverlay(): Boolean = runCatching {
        Settings.canDrawOverlays(appContext)
    }.getOrDefault(false)

    fun showMicOn(
        venueLabel: String,
        echoShieldActive: Boolean,
        isRecording: Boolean = false,
        divineBedActive: Boolean = false
    ) {
        mainHandler.post {
            if (!canDrawOverlay()) return@post
            val view = ensureAttachedOnMain() ?: return@post
            view.stayVisibleWhileMicOn = false
            view.showMicOn(
                venueLabel = venueLabel,
                echoShieldActive = echoShieldActive,
                isRecording = isRecording,
                divineBedActive = divineBedActive
            )
        }
    }

    fun showMicOff() {
        mainHandler.post {
            if (!canDrawOverlay()) {
                detachOnMain()
                return@post
            }
            val view = ensureAttachedOnMain() ?: return@post
            view.showMicOff()
        }
    }

    fun updateLiveAudio(
        inputDbfs: Float,
        isSpeaking: Boolean,
        venueLabel: String,
        echoShieldActive: Boolean,
        isRecording: Boolean = false,
        divineBedActive: Boolean = false
    ) {
        val view = hudView ?: return
        if (!attached) return
        mainHandler.post {
            view.updateLiveAudioMetrics(
                inputDbfs = inputDbfs,
                isSpeaking = isSpeaking,
                venueLabel = venueLabel,
                echoShieldActive = echoShieldActive,
                isRecording = isRecording,
                divineBedActive = divineBedActive
            )
        }
    }

    fun dismiss() {
        mainHandler.post {
            detachOnMain()
        }
    }

    private fun ensureAttachedOnMain(): LiveMicStatusOverlayView? {
        if (attached && hudView != null) return hudView
        return runCatching {
            val view = LiveMicStatusOverlayView(appContext).apply {
                stayVisibleWhileMicOn = false
                onAutoDismissComplete = { detachOnMain() }
            }
            val density = appContext.resources.displayMetrics.density
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (58f * density).toInt()
            }
            windowManager.addView(view, params)
            hudView = view
            attached = true
            view
        }.onFailure { e ->
            Log.w(TAG, "Unable to attach Live Mic HUD overlay: ${e.message}")
            detachOnMain()
        }.getOrNull()
    }

    private fun detachOnMain() {
        val view = hudView
        hudView = null
        if (attached && view != null) {
            attached = false
            runCatching {
                view.hideImmediately()
                windowManager.removeViewImmediate(view)
            }
        }
    }
}
