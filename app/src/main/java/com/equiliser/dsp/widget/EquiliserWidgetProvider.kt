package com.equiliser.dsp.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.MainActivity
import com.equiliser.dsp.R
import com.equiliser.dsp.preset.BuiltInPresets
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class EquiliserWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_WIDGET_TOGGLE_DSP = "com.equiliser.dsp.widget.ACTION_TOGGLE_DSP"
        const val ACTION_WIDGET_SELECT_PRESET = "com.equiliser.dsp.widget.ACTION_SELECT_PRESET"
        const val EXTRA_PRESET_ID = "extra_widget_preset_id"

        private val widgetScope = CoroutineScope(
            SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ -> }
        )

        private val PRESET_BUTTON_IDS = intArrayOf(
            R.id.widget_preset_1,
            R.id.widget_preset_2,
            R.id.widget_preset_3,
            R.id.widget_preset_4
        )

        fun refreshAllWidgets(context: Context) {
            runCatching {
                val appCtx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(appCtx)
                val component = ComponentName(appCtx, EquiliserWidgetProvider::class.java)
                val ids = mgr.getAppWidgetIds(component)
                if (ids != null && ids.isNotEmpty()) {
                    val views = buildRemoteViews(appCtx)
                    for (widgetId in ids) {
                        mgr.updateAppWidget(widgetId, views)
                    }
                }
            }
        }

        private fun buildRemoteViews(context: Context): RemoteViews {
            val app = context.applicationContext as EquiliserApp
            val cfg = app.repository.configFlow.value
            val sleepState = app.sleepTimerController.stateFlow.value
            val activePreset = app.repository.findPreset(cfg.activePresetId, cfg.customPresets)
            val quickPresets = app.repository.resolveQuickWidgetPresets(cfg, targetCount = 4)

            val views = RemoteViews(context.packageName, R.layout.widget_equiliser)

            // Header opens MainActivity when tapped
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPending = PendingIntent.getActivity(
                context,
                7001,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_header_area, openAppPending)

            // ON / OFF direct background toggle (does not open app)
            val toggleIntent = Intent(context, EquiliserWidgetProvider::class.java).apply {
                action = ACTION_WIDGET_TOGGLE_DSP
            }
            val togglePending = PendingIntent.getBroadcast(
                context,
                7002,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePending)

            val statusLabel = when {
                !cfg.dspEnabled -> "EQUILISER PRO • BYPASSED"
                sleepState.isActive -> "DSP ON • SLEEP ${sleepState.formattedRemaining()}"
                cfg.aiAdaptivePresetMode -> "DSP ON • AI ADAPTIVE"
                cfg.autoGenrePresetMode -> "DSP ON • SMART AUTO"
                else -> "EQUILISER PRO • ACTIVE"
            }
            val statusColor = when {
                !cfg.dspEnabled -> Color.parseColor("#6E8296")
                sleepState.isFadingOut -> Color.parseColor("#FFB300")
                else -> Color.parseColor("#00E676")
            }
            views.setTextViewText(R.id.widget_status_badge, statusLabel)
            views.setTextColor(R.id.widget_status_badge, statusColor)
            views.setInt(
                R.id.widget_status_icon,
                "setColorFilter",
                if (cfg.dspEnabled) Color.parseColor("#00E5FF") else Color.parseColor("#5C7085")
            )

            val presetTitle = buildString {
                append(activePreset?.name ?: "Custom 10-Band Curve")
                if (cfg.dspEnabled && cfg.isModifiedFromPreset && !cfg.isAutoOrAiActive) {
                    append(" • Edited")
                }
            }
            views.setTextViewText(R.id.widget_active_preset, presetTitle)
            views.setTextColor(
                R.id.widget_active_preset,
                if (cfg.dspEnabled) Color.parseColor("#F2F7FA") else Color.parseColor("#8EA0B2")
            )

            // Toggle button appearance
            views.setTextViewText(R.id.widget_toggle_btn, if (cfg.dspEnabled) "ON" else "OFF")
            views.setTextColor(
                R.id.widget_toggle_btn,
                if (cfg.dspEnabled) Color.parseColor("#00E5FF") else Color.parseColor("#8EA0B2")
            )
            views.setInt(
                R.id.widget_toggle_btn,
                "setBackgroundResource",
                if (cfg.dspEnabled) R.drawable.bg_widget_power_on else R.drawable.bg_widget_power_off
            )

            // 4 Quick-switch preset buttons updating background DSP directly
            for (slot in PRESET_BUTTON_IDS.indices) {
                val btnId = PRESET_BUTTON_IDS[slot]
                val slotPreset = quickPresets.getOrNull(slot)
                if (slotPreset != null) {
                    val isSelected = cfg.dspEnabled && cfg.activePresetId == slotPreset.id
                    views.setTextViewText(btnId, BuiltInPresets.shortDisplayName(slotPreset, maxChars = 11))
                    views.setTextColor(
                        btnId,
                        if (isSelected) Color.parseColor("#00E676") else Color.parseColor("#AFC2D4")
                    )
                    views.setInt(
                        btnId,
                        "setBackgroundResource",
                        if (isSelected) R.drawable.bg_widget_preset_active else R.drawable.bg_widget_preset_inactive
                    )
                    val presetIntent = Intent(context, EquiliserWidgetProvider::class.java).apply {
                        action = ACTION_WIDGET_SELECT_PRESET
                        putExtra(EXTRA_PRESET_ID, slotPreset.id)
                    }
                    val presetPending = PendingIntent.getBroadcast(
                        context,
                        7100 + slot,
                        presetIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(btnId, presetPending)
                }
            }

            return views
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val views = buildRemoteViews(context)
        for (appWidgetId in appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val app = context.applicationContext as? EquiliserApp ?: return
        when (intent.action) {
            ACTION_WIDGET_TOGGLE_DSP -> {
                val pending = goAsync()
                widgetScope.launch {
                    try {
                        val currentCfg = app.repository.awaitLoadedConfig()
                        val nextEnabled = !currentCfg.dspEnabled
                        app.setDspEnabledFromExternalControl(nextEnabled)
                    } finally {
                        refreshAllWidgets(context)
                        pending.finish()
                    }
                }
            }
            ACTION_WIDGET_SELECT_PRESET -> {
                val presetId = intent.getStringExtra(EXTRA_PRESET_ID) ?: return
                val pending = goAsync()
                widgetScope.launch {
                    try {
                        app.repository.awaitLoadedConfig()
                        app.selectPresetFromExternalControl(presetId)
                    } finally {
                        refreshAllWidgets(context)
                        pending.finish()
                    }
                }
            }
        }
    }
}
