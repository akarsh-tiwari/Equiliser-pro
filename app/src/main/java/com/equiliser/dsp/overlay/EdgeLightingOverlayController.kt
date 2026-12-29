package com.equiliser.dsp.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.VisualizerFrame

/**
 * Manages the system-wide non-touchable `WindowManager` overlay lifecycle for Reactive Edge Glow.
 */
class EdgeLightingOverlayController(context: Context) {

    companion object {
        private const val TAG = "EdgeLightingOverlay"
    }

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var overlayView: EdgeLightingOverlayView? = null

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(appContext)

    fun sync(
        config: PersistedDspConfig,
        frame: VisualizerFrame,
        uiVisible: Boolean,
        sessionActive: Boolean,
        screenInteractive: Boolean = true,
        isAudioActuallyPlaying: Boolean = frame.isAudioActive
    ) {
        // Attach TYPE_APPLICATION_OVERLAY ONLY when user explicitly enabled Overlay Over Other Apps,
        // screen is ON, app session is active, Equiliser UI is in background, and real music is playing
        // past the RMS silence gate. Immediately removeViewImmediate on screen off, pause, silence,
        // UI foreground, or Recents swipe so zero GPU/battery is used.
        val shouldAttach = sessionActive &&
            config.dspEnabled &&
            screenInteractive &&
            config.edgeLightingEnabled &&
            config.edgeOverlayOverOtherApps &&
            !uiVisible &&
            isAudioActuallyPlaying &&
            frame.isAudioActive &&
            canDrawOverlays()
        if (!shouldAttach) {
            detach()
            return
        }

        if (overlayView == null) {
            attachInternal()
        }
        overlayView?.updateState(config, frame, isAudioActuallyPlaying = isAudioActuallyPlaying)
    }

    private fun attachInternal() {
        if (overlayView != null || !canDrawOverlays()) return
        runCatching {
            val view = EdgeLightingOverlayView(appContext)
            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                title = "EquiliserReactiveEdgeGlow"
            }

            windowManager.addView(view, params)
            overlayView = view
        }.onFailure { err ->
            Log.w(TAG, "Unable to attach EdgeLightingOverlayView: ${err.message}")
            overlayView = null
        }
    }

    fun detach() {
        val existing = overlayView ?: return
        overlayView = null
        runCatching {
            windowManager.removeViewImmediate(existing)
        }
    }
}
