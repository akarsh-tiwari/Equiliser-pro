package com.equiliser.dsp.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.MainActivity
import com.equiliser.dsp.R
import com.equiliser.dsp.audio.BluetoothPresetController
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.overlay.EdgeLightingOverlayController
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.receiver.AudioSessionReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Resilient Audio DSP & Edge Overlay Foreground Service (`mediaPlayback`):
 * - When `permanentBackgroundMode == true` (default):
 *   Promotes unconditionally to a silent minimal `mediaPlayback` ForegroundService with `START_STICKY`,
 *   direct `AudioPlaybackCallback`, dynamic `AudioEffect` + Bluetooth receivers, and an `onTaskRemoved`
 *   AlarmManager self-heal guard so EQ/DSP stays attached across Recents swipe and screen lock.
 * - When `permanentBackgroundMode == false`:
 *   Runs without foreground promotion and terminates completely via [onTaskRemoved].
 */
class EquiliserDspService : Service() {

    companion object {
        const val CHANNEL_ID_PERSISTENT_SILENT = "equiliser_dsp_persistent_silent_v2"
        private const val LEGACY_CHANNEL_ID_STANDARD = "equiliser_dsp_foreground_channel"
        private const val LEGACY_CHANNEL_ID_STEALTH = "equiliser_dsp_stealth_channel"
        private const val LEGACY_CHANNEL_ID_NONE = "equiliser_dsp_silent_none_channel"
        const val NOTIFICATION_ID = 4102

        const val ACTION_START_OR_SYNC = "com.equiliser.dsp.action.START_OR_SYNC"
        const val ACTION_STOP_SERVICE = "com.equiliser.dsp.action.STOP_SERVICE"
        const val ACTION_SESSION_OPENED = "com.equiliser.dsp.action.SESSION_OPENED"
        const val ACTION_SESSION_CLOSED = "com.equiliser.dsp.action.SESSION_CLOSED"

        const val EXTRA_SESSION_ID = "extra_session_id"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_FROM_BACKGROUND_START = "extra_from_background_start"

        fun ensureRunning(
            context: Context,
            permanentBackground: Boolean,
            fromBackgroundReceiver: Boolean = false
        ) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, EquiliserDspService::class.java).apply {
                action = ACTION_START_OR_SYNC
                putExtra(EXTRA_FROM_BACKGROUND_START, fromBackgroundReceiver)
            }
            if (permanentBackground) {
                runCatching {
                    ContextCompat.startForegroundService(appCtx, intent)
                }.onFailure {
                    runCatching { appCtx.startService(intent) }
                }
            } else {
                runCatching {
                    appCtx.startService(intent)
                }
            }
        }

        fun clearAllNotifications(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching {
                nm.cancel(NOTIFICATION_ID)
                nm.cancelAll()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_STANDARD)
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_STEALTH)
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_NONE)
                }
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var configSyncJob: Job? = null
    private var overlayJob: Job? = null
    private var receiverRegistered = false
    private var screenReceiverRegistered = false
    private var bluetoothReceiverRegistered = false
    private var playbackCallbackRegistered = false
    private var isForegroundPromoted = false
    private lateinit var edgeOverlayController: EdgeLightingOverlayController

    private val servicePlaybackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            val app = application as EquiliserApp
            val cfg = app.repository.configFlow.value
            if (cfg.dspEnabled && (app.isSessionActive || cfg.permanentBackgroundMode)) {
                app.ensureSessionActive()
                app.dspEngine.verifyAndReattachActiveSessions()
            }
        }
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val app = application as EquiliserApp
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    app.visualizerEngine.setScreenInteractive(false)
                    if (::edgeOverlayController.isInitialized) {
                        edgeOverlayController.detach()
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    app.visualizerEngine.setScreenInteractive(true)
                    val cfg = app.repository.configFlow.value
                    if (cfg.dspEnabled && cfg.permanentBackgroundMode) {
                        app.dspEngine.verifyAndReattachActiveSessions()
                    }
                }
            }
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val app = application as EquiliserApp
            BluetoothPresetController.handleBluetoothIntent(this@EquiliserDspService, intent, app)
        }
    }

    private val dynamicSessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val act = intent?.action ?: return
            val app = application as EquiliserApp
            if (!app.isSessionActive && !app.repository.configFlow.value.permanentBackgroundMode) {
                return
            }
            when (act) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                    val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
                    val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
                    if (sessionId > 0) {
                        app.dspEngine.onAppAudioSessionOpened(sessionId, pkg)
                        app.visualizerEngine.refreshCaptureSession()
                    }
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
                    if (sessionId > 0) {
                        app.dspEngine.onAppAudioSessionClosed(sessionId)
                        app.visualizerEngine.refreshCaptureSession()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerDynamicAudioReceiver()
        registerScreenStateReceiver()
        registerBluetoothReceiver()
        registerPlaybackCallback()

        val app = application as EquiliserApp
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        app.visualizerEngine.setScreenInteractive(pm?.isInteractive ?: true)
        edgeOverlayController = EdgeLightingOverlayController(this)

        val initialCfg = app.repository.configFlow.value
        if (initialCfg.permanentBackgroundMode && initialCfg.dspEnabled) {
            ensurePersistentChannel()
            promoteForeground(buildPersistentNotification(initialCfg, app.dspEngine.isIdleAutoSuspendedFlow.value))
            app.ensureSessionActive()
        } else {
            clearAllNotifications(this)
        }

        configSyncJob = serviceScope.launch {
            combine(
                app.repository.configFlow,
                app.dspEngine.isIdleAutoSuspendedFlow
            ) { cfg, idleSuspended ->
                cfg to idleSuspended
            }.collect { (cfg, idleSuspended) ->
                if (!cfg.dspEnabled) {
                    if (::edgeOverlayController.isInitialized) {
                        edgeOverlayController.detach()
                    }
                    demoteForegroundAndClearNotifications()
                    stopSelf()
                } else if (cfg.permanentBackgroundMode) {
                    app.ensureSessionActive()
                    ensurePersistentChannel()
                    promoteForeground(buildPersistentNotification(cfg, idleSuspended))
                } else {
                    demoteForegroundAndClearNotifications()
                }
            }
        }

        overlayJob = serviceScope.launch {
            combine(
                app.repository.configFlow,
                app.visualizerEngine.frameFlow,
                app.visualizerEngine.uiVisibleFlow,
                app.visualizerEngine.screenInteractiveFlow
            ) { cfg, frame, uiVisible, screenInteractive ->
                OverlaySyncState(cfg, frame, uiVisible, screenInteractive)
            }.collect { st ->
                edgeOverlayController.sync(
                    config = st.config,
                    frame = st.frame,
                    uiVisible = st.uiVisible,
                    sessionActive = app.isSessionActive,
                    screenInteractive = st.screenInteractive
                )
            }
        }
    }

    private data class OverlaySyncState(
        val config: PersistedDspConfig,
        val frame: com.equiliser.dsp.model.VisualizerFrame,
        val uiVisible: Boolean,
        val screenInteractive: Boolean
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as EquiliserApp
        val cfg = app.repository.configFlow.value

        if (cfg.dspEnabled && cfg.permanentBackgroundMode) {
            ensurePersistentChannel()
            promoteForeground(buildPersistentNotification(cfg, app.dspEngine.isIdleAutoSuspendedFlow.value))
            app.ensureSessionActive()
            app.dspEngine.verifyAndReattachActiveSessions()
        }

        if (!cfg.dspEnabled || (!app.isSessionActive && !cfg.permanentBackgroundMode)) {
            if (::edgeOverlayController.isInitialized) {
                edgeOverlayController.detach()
            }
            demoteForegroundAndClearNotifications()
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_SESSION_OPENED -> {
                val sid = intent.getIntExtra(EXTRA_SESSION_ID, -1)
                val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME)
                if (sid > 0) {
                    app.dspEngine.onAppAudioSessionOpened(sid, pkg)
                    app.visualizerEngine.refreshCaptureSession()
                }
            }
            ACTION_SESSION_CLOSED -> {
                val sid = intent.getIntExtra(EXTRA_SESSION_ID, -1)
                if (sid > 0) {
                    app.dspEngine.onAppAudioSessionClosed(sid)
                    app.visualizerEngine.refreshCaptureSession()
                }
            }
            ACTION_STOP_SERVICE -> {
                shutdownCompletely()
                return START_NOT_STICKY
            }
        }

        return if (cfg.permanentBackgroundMode && cfg.dspEnabled) START_STICKY else START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as EquiliserApp
        val cfg = app.repository.configFlow.value
        if (!cfg.permanentBackgroundMode || !cfg.dspEnabled) {
            shutdownCompletely()
        } else {
            app.ensureSessionActive()
            ensurePersistentChannel()
            promoteForeground(buildPersistentNotification(cfg, app.dspEngine.isIdleAutoSuspendedFlow.value))
            app.dspEngine.verifyAndReattachActiveSessions()
            scheduleRestartGuardAlarm()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        configSyncJob?.cancel()
        overlayJob?.cancel()
        if (::edgeOverlayController.isInitialized) {
            edgeOverlayController.detach()
        }
        if (receiverRegistered) {
            receiverRegistered = false
            runCatching { unregisterReceiver(dynamicSessionReceiver) }
        }
        if (screenReceiverRegistered) {
            screenReceiverRegistered = false
            runCatching { unregisterReceiver(screenStateReceiver) }
        }
        if (bluetoothReceiverRegistered) {
            bluetoothReceiverRegistered = false
            runCatching { unregisterReceiver(bluetoothReceiver) }
        }
        if (playbackCallbackRegistered) {
            playbackCallbackRegistered = false
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            runCatching { am?.unregisterAudioPlaybackCallback(servicePlaybackCallback) }
        }
        val cfg = (application as EquiliserApp).repository.configFlow.value
        if (!cfg.permanentBackgroundMode || !cfg.dspEnabled) {
            clearAllNotifications(this)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun scheduleRestartGuardAlarm() {
        runCatching {
            val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val restartIntent = Intent(this, AudioSessionReceiver::class.java).apply {
                action = AudioSessionReceiver.ACTION_RESTART_DSP_GUARD
            }
            val pi = PendingIntent.getBroadcast(
                this,
                4103,
                restartIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.set(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 1500L,
                pi
            )
        }
    }

    private fun shutdownCompletely() {
        configSyncJob?.cancel()
        overlayJob?.cancel()
        if (::edgeOverlayController.isInitialized) {
            edgeOverlayController.detach()
        }
        (application as EquiliserApp).onSwipedFromRecents()
        demoteForegroundAndClearNotifications()
        stopSelf()
    }

    private fun registerPlaybackCallback() {
        if (playbackCallbackRegistered) return
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            am.registerAudioPlaybackCallback(servicePlaybackCallback, mainHandler)
            playbackCallbackRegistered = true
        }
    }

    private fun registerDynamicAudioReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(
            this,
            dynamicSessionReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        receiverRegistered = true
    }

    private fun registerBluetoothReceiver() {
        if (bluetoothReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            bluetoothReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        bluetoothReceiverRegistered = true
    }

    private fun registerScreenStateReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(
            this,
            screenStateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        screenReceiverRegistered = true
    }

    private fun promoteForeground(notification: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundPromoted = true
        }
    }

    private fun demoteForegroundAndClearNotifications() {
        if (isForegroundPromoted) {
            isForegroundPromoted = false
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
        }
        clearAllNotifications(this)
    }

    private fun ensurePersistentChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching {
                nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_STANDARD)
                nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_STEALTH)
                nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_NONE)
            }
            val channel = NotificationChannel(
                CHANNEL_ID_PERSISTENT_SILENT,
                getString(R.string.notif_persistent_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_persistent_channel_desc)
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildPersistentNotification(cfg: PersistedDspConfig, idleSuspended: Boolean): Notification {
        val openAppPending = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val presetName = BuiltInPresets.findById(cfg.activePresetId)?.name
            ?: cfg.customPresets.firstOrNull { it.id == cfg.activePresetId }?.name
            ?: "System Audio DSP"
        val contentText = if (idleSuspended) {
            "Idle Standby (0.0% CPU • Instant Resume)"
        } else {
            presetName
        }

        return NotificationCompat.Builder(this, CHANNEL_ID_PERSISTENT_SILENT)
            .setSmallIcon(
                if (cfg.stealthNotificationMode) R.drawable.ic_stealth_pixel else R.drawable.ic_equalizer_notif
            )
            .setContentTitle(if (cfg.stealthNotificationMode) "" else "Equiliser Pro DSP")
            .setContentText(if (cfg.stealthNotificationMode) "" else contentText)
            .setShowWhen(false)
            .setContentIntent(openAppPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()
    }
}
