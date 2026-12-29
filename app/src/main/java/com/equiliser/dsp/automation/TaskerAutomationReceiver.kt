package com.equiliser.dsp.automation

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
 * BroadcastReceiver enabling Tasker, MacroDroid, and Samsung Modes & Routines
 * to control Equiliser Pro presets, DSP power, Gaming FPS Mode, Car Mode, Bass Boost,
 * AI Mode, and Ambient Focus Mixer with validated parameters.
 */
class TaskerAutomationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? EquiliserApp ?: return
        val cfg = app.repository.configFlow.value
        if (!cfg.externalAutomationEnabled) {
            return
        }
        val parsed = TaskerCommandParser.parseAndroidIntent(intent, cfg.customPresets).getOrNull() ?: return
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })
        scope.launch {
            try {
                app.executeAutomationCommand(parsed, fromBackgroundReceiver = true)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
