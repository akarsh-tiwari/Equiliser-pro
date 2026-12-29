package com.equiliser.dsp.receiver

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Build
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.audio.BluetoothPresetController
import com.equiliser.dsp.service.EquiliserDspService

/**
 * Listens for player audio sessions, boot/package-update events,
 * and Bluetooth A2DP/ACL connection events.
 */
class AudioSessionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext as? EquiliserApp ?: return
        val cfg = app.repository.configFlow.value

        when (action) {
            AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
                val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
                if (sessionId > 0) {
                    app.dspEngine.onAppAudioSessionOpened(sessionId, pkg)
                    if (!cfg.dspEnabled || (!cfg.permanentBackgroundMode && !app.isSessionActive)) {
                        return
                    }
                    if (cfg.permanentBackgroundMode) {
                        app.ensureSessionActive()
                        EquiliserDspService.ensureRunning(
                            context = context,
                            permanentBackground = true,
                            fromBackgroundReceiver = true
                        )
                    }
                }
            }

            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
                if (sessionId > 0) {
                    app.dspEngine.onAppAudioSessionClosed(sessionId)
                }
            }

            Intent.ACTION_BOOT_COMPLETED -> {
                // Android 15/16 (API 35+) forbids starting mediaPlayback FGS from BOOT_COMPLETED.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    return
                }
                if (cfg.permanentBackgroundMode && cfg.dspEnabled) {
                    app.ensureSessionActive()
                    EquiliserDspService.ensureRunning(
                        context = context,
                        permanentBackground = true,
                        fromBackgroundReceiver = true
                    )
                }
            }

            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (cfg.permanentBackgroundMode && cfg.dspEnabled) {
                    app.ensureSessionActive()
                    EquiliserDspService.ensureRunning(
                        context = context,
                        permanentBackground = true,
                        fromBackgroundReceiver = true
                    )
                }
            }

            BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                BluetoothPresetController.handleBluetoothIntent(context, intent, app)
                if (cfg.permanentBackgroundMode && cfg.dspEnabled) {
                    app.ensureSessionActive()
                    EquiliserDspService.ensureRunning(
                        context = context,
                        permanentBackground = true,
                        fromBackgroundReceiver = true
                    )
                }
            }
        }
    }
}
