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
 * Manages the floating non-touchable "SPEAK • MIC ON" / "MIC OFF" system overlay HUD
 * when the phone is unlocked and the user is inside other apps.
 *
 * Automatically checks [Settings.canDrawOverlays] and detaches cleanly once the closing
 * "MIC OFF" animation finishes so zero windows or GPU resources linger in memory.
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

    fun showMicOn(venueLabel: String, echoShieldActive: Boolean) {
        mainHandler.post {
            if (!canDrawOverlay()) return@post
            val view = ensureAttachedOnMain() ?: return@post
            view.showMicOn(venueLabel, echoShieldActive)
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
        echoShieldActive: Boolean
    ) {
        val view = hudView ?: return
        if (!attached) return
        mainHandler.post {
            view.updateLiveAudioMetrics(inputDbfs, isSpeaking, venueLabel, echoShieldActive)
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
                onAutoDismissComplete = { detachOnMain() }
            }
            val density = appContext.resources.displayMetrics.density
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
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
