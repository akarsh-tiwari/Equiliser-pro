package com.equiliser.dsp.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.equiliser.dsp.EquiliserApp
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Unexported receiver for Home Widget tap PendingIntents so external apps cannot
 * spoof widget toggle or preset-selection broadcasts.
 */
class WidgetActionReceiver : BroadcastReceiver() {

    private val actionScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ -> }
    )

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext as? EquiliserApp ?: return

        when (action) {
            EquiliserWidgetProvider.ACTION_WIDGET_TOGGLE_DSP -> {
                val pending = goAsync()
                actionScope.launch {
                    try {
                        val currentCfg = app.repository.awaitLoadedConfig()
                        app.setDspEnabledFromExternalControl(!currentCfg.dspEnabled)
                    } finally {
                        EquiliserWidgetProvider.refreshAllWidgets(context)
                        pending.finish()
                    }
                }
            }

            EquiliserWidgetProvider.ACTION_WIDGET_SELECT_PRESET -> {
                val presetId = intent.getStringExtra(EquiliserWidgetProvider.EXTRA_PRESET_ID) ?: return
                val pending = goAsync()
                actionScope.launch {
                    try {
                        app.repository.awaitLoadedConfig()
                        app.selectPresetFromExternalControl(presetId)
                    } finally {
                        EquiliserWidgetProvider.refreshAllWidgets(context)
                        pending.finish()
                    }
                }
            }
        }
    }
}
