package com.equiliser.dsp.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.service.EquiliserDspService

/**
 * Unexported receiver strictly for internal app PendingIntents (sleep timer alarm & DSP guard).
 */
class InternalAlarmReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_RESTART_DSP_GUARD = "com.equiliser.dsp.action.RESTART_DSP_GUARD"
        const val ACTION_SLEEP_TIMER_EXPIRED = "com.equiliser.dsp.action.SLEEP_TIMER_EXPIRED"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext as? EquiliserApp ?: return
        val cfg = app.repository.configFlow.value

        when (action) {
            ACTION_RESTART_DSP_GUARD -> {
                if (cfg.permanentBackgroundMode && cfg.dspEnabled &&
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM
                ) {
                    app.ensureSessionActive()
                    EquiliserDspService.ensureRunning(
                        context = context,
                        permanentBackground = true,
                        fromBackgroundReceiver = true
                    )
                }
            }

            ACTION_SLEEP_TIMER_EXPIRED -> {
                app.sleepTimerController.onBackupAlarmFired()
            }
        }
    }
}
