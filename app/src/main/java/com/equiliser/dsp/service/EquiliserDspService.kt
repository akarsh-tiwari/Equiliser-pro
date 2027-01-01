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
import com.equiliser.dsp.crash.CrashReporter
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.overlay.EdgeLightingOverlayController
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.receiver.InternalAlarmReceiver
import kotlinx.coroutines.CoroutineExceptionHandler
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
        const val CHANNEL_ID_CALL_PRIORITY = "equiliser_dsp_call_priority_v1"
        private const val LEGACY_CHANNEL_ID_STANDARD = "equiliser_dsp_foreground_channel"
        private const val LEGACY_CHANNEL_ID_STEALTH = "equiliser_dsp_stealth_channel"
        private const val LEGACY_CHANNEL_ID_NONE = "equiliser_dsp_silent_none_channel"
        const val NOTIFICATION_ID = 4102
        const val CALL_NOTIFICATION_ID = 4104

        const val ACTION_START_OR_SYNC = "com.equiliser.dsp.action.START_OR_SYNC"
        const val ACTION_STOP_SERVICE = "com.equiliser.dsp.action.STOP_SERVICE"
        const val ACTION_SESSION_OPENED = "com.equiliser.dsp.action.SESSION_OPENED"
        const val ACTION_SESSION_CLOSED = "com.equiliser.dsp.action.SESSION_CLOSED"
        const val ACTION_SET_MEDIA_PROJECTION = "com.equiliser.dsp.action.SET_MEDIA_PROJECTION"

        const val EXTRA_SESSION_ID = "extra_session_id"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_FROM_BACKGROUND_START = "extra_from_background_start"
        const val EXTRA_STARTED_AS_FOREGROUND = "extra_started_as_foreground"
        const val EXTRA_MEDIA_PROJECTION_ACTIVE = "extra_media_projection_active"

        @Volatile
        private var mediaProjectionModeActive: Boolean = false

        fun resolveForegroundServiceType(
            isMediaProjectionActive: Boolean
        ): Int {
            var fgType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            if (isMediaProjectionActive) {
                fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            return fgType
        }

        fun setMediaProjectionMode(context: Context, active: Boolean) {
            mediaProjectionModeActive = active
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, EquiliserDspService::class.java).apply {
                action = ACTION_SET_MEDIA_PROJECTION
                putExtra(EXTRA_MEDIA_PROJECTION_ACTIVE, active)
                putExtra(EXTRA_STARTED_AS_FOREGROUND, active)
            }
            runCatching {
                if (active) {
                    startTracker.onForegroundStartQueued()
                    ContextCompat.startForegroundService(appCtx, intent)
                } else {
                    appCtx.startService(intent)
                }
            }
        }

        internal val startTracker = ForegroundStartTracker()

        fun ensureRunning(
            context: Context,
            permanentBackground: Boolean,
            fromBackgroundReceiver: Boolean = false
        ) {
            val appCtx = context.applicationContext
            (appCtx as? EquiliserApp)?.let { app ->
                val cfg = app.repository.configFlow.value
                if (!cfg.dspEnabled && !app.dspEngine.isCallActiveFlow.value) {
                    requestStop(appCtx)
                    return
                }
            }
            val canStartBgFgs = !fromBackgroundReceiver ||
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                runCatching {
                    val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    pm?.isIgnoringBatteryOptimizations(appCtx.packageName) == true
                }.getOrDefault(false)

            val intent = Intent(appCtx, EquiliserDspService::class.java).apply {
                action = ACTION_START_OR_SYNC
                putExtra(EXTRA_FROM_BACKGROUND_START, fromBackgroundReceiver)
            }
            if (permanentBackground && canStartBgFgs) {
                val fgIntent = Intent(intent).putExtra(EXTRA_STARTED_AS_FOREGROUND, true)
                startTracker.onForegroundStartQueued()
                val fgOk = runCatching {
                    ContextCompat.startForegroundService(appCtx, fgIntent)
                    true
                }.getOrDefault(false)
                if (!fgOk) {
                    startTracker.onForegroundStartFailed()
                    if (!fromBackgroundReceiver || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                        startTracker.onNonForegroundStartQueued()
                        runCatching {
                            appCtx.startService(intent.putExtra(EXTRA_STARTED_AS_FOREGROUND, false))
                        }
                    }
                }
            } else if (!fromBackgroundReceiver || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                startTracker.onNonForegroundStartQueued()
                runCatching {
                    appCtx.startService(intent.putExtra(EXTRA_STARTED_AS_FOREGROUND, false))
                }
            }
        }

        fun requestStop(context: Context) {
            val appCtx = context.applicationContext
            val shouldStopNow = startTracker.onStopRequested()
            if (!shouldStopNow) {
                if (!startTracker.hasPendingForegroundStarts()) {
                    clearAllNotifications(appCtx)
                }
                return
            }
            clearAllNotifications(appCtx)
            runCatching { appCtx.stopService(Intent(appCtx, EquiliserDspService::class.java)) }
        }

        fun cancelCallNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching {
                nm.cancel(CALL_NOTIFICATION_ID)
            }
        }

        fun clearAllNotifications(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching {
                // Cancel only DSP/call/service notifications — never wipe update notification ID 4105
                nm.cancel(CALL_NOTIFICATION_ID)
                nm.cancel(NOTIFICATION_ID)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_STANDARD)
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_STEALTH)
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_NONE)
                }
            }
        }
    }

    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, err ->
            com.equiliser.dsp.crash.CrashReporter.recordNonFatal(applicationContext, "EquiliserDspService", err)
        }
    )
    private val mainHandler = Handler(Looper.getMainLooper())
    private var configSyncJob: Job? = null
    private var overlayJob: Job? = null
    private var pillOverlayJob: Job? = null
    private var callSafetyWatchdogJob: Job? = null
    private var receiverRegistered = false
    private var screenReceiverRegistered = false
    private var bluetoothReceiverRegistered = false
    private var playbackCallbackRegistered = false
    private var modeListenerRegistered = false
    private var isForegroundPromoted = false
    private var activeForegroundNotificationId: Int = 0
    private var wasCallNotificationShown: Boolean = false
    private var pendingStopRunnable: Runnable? = null
    private lateinit var edgeOverlayController: EdgeLightingOverlayController
    private lateinit var floatingMiniPillController: com.equiliser.dsp.overlay.FloatingMiniEqPillController

    private val delayedModeNormalCheckRunnable = Runnable {
        val app = application as EquiliserApp
        if (app.dspEngine.isCallActiveFlow.value || app.repository.configFlow.value.dspEnabled) {
            app.dspEngine.reconcileAudioModeNow()
        }
    }

    private val serviceModeChangedListener: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AudioManager.OnModeChangedListener { mode ->
            val app = application as EquiliserApp
            val cfg = app.repository.configFlow.value
            if (cfg.dspEnabled || app.dspEngine.isCallActiveFlow.value) {
                if (cfg.dspEnabled) {
                    app.ensureSessionActive()
                }
                app.dspEngine.reconcileAudioModeNow()
                if (mode == AudioManager.MODE_NORMAL) {
                    mainHandler.removeCallbacks(delayedModeNormalCheckRunnable)
                    mainHandler.postDelayed(delayedModeNormalCheckRunnable, 350L)
                }
            }
        }
    } else {
        null
    }

    private val servicePlaybackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            val app = application as EquiliserApp
            val cfg = app.repository.configFlow.value
            val callActive = app.dspEngine.isCallActiveFlow.value
            val playbackActive = app.dspEngine.isPlaybackLikelyActive(configs)
            if (cfg.dspEnabled && (playbackActive || callActive)) {
                app.ensureSessionActive()
                app.dspEngine.verifyAndReattachActiveSessions()
                app.visualizerEngine.notifyPlaybackWakeSignal()
            } else if (cfg.dspEnabled && (app.isSessionActive || cfg.permanentBackgroundMode)) {
                // Idle playback change: update standby state cleanly without triggering recovery retries
                app.dspEngine.verifyAndReattachActiveSessions()
            }
            if (callActive) {
                app.dspEngine.reconcileAudioModeNow()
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
                    if (::floatingMiniPillController.isInitialized) {
                        floatingMiniPillController.detach()
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    app.visualizerEngine.setScreenInteractive(true)
                    val cfg = app.repository.configFlow.value
                    if (cfg.dspEnabled && (cfg.permanentBackgroundMode || app.dspEngine.isCallActiveFlow.value)) {
                        app.dspEngine.verifyAndReattachActiveSessions()
                    }
                    if (cfg.dspEnabled) {
                        app.visualizerEngine.notifyPlaybackWakeSignal()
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
            if (!app.isSessionActive && !app.repository.configFlow.value.permanentBackgroundMode && !app.dspEngine.isCallActiveFlow.value) {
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
        registerAudioModeListener()

        val app = application as EquiliserApp
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isInteractiveNow = pm?.isInteractive ?: true
        app.visualizerEngine.setScreenInteractive(isInteractiveNow)
        runCatching {
            edgeOverlayController = EdgeLightingOverlayController(this)
        }.onFailure {
            CrashReporter.recordNonFatal(this, "edgeOverlayController.init", it)
        }
        runCatching {
            floatingMiniPillController = com.equiliser.dsp.overlay.FloatingMiniEqPillController(
                context = this,
                actions = object : com.equiliser.dsp.overlay.FloatingPillActions {
                    override fun onCyclePreset() {
                        serviceScope.launch {
                            val cfg = app.repository.configFlow.value
                            val favs = app.repository.resolveFavoritePresets(cfg, fallbackIfEmpty = true)
                            if (favs.isNotEmpty()) {
                                val idx = favs.indexOfFirst { it.id == cfg.activePresetId }
                                val next = favs[(idx + 1) % favs.size]
                                app.selectPresetFromExternalControl(next.id)
                            }
                        }
                    }

                    override fun onAdjustBassBoost(deltaPercent: Float) {
                        serviceScope.launch {
                            val cur = app.repository.configFlow.value.bassBoostPercent
                            app.repository.updateConfig {
                                it.copy(bassBoostPercent = (cur + deltaPercent).coerceIn(0f, 100f))
                            }
                        }
                    }

                    override fun onToggleAiMode() {
                        serviceScope.launch {
                            val cur = app.repository.configFlow.value
                            val nextAi = !cur.isAutoOrAiActive
                            app.repository.setAiAdaptiveMode(nextAi)
                        }
                    }

                    override fun onAdjustVolumeBoost(deltaDb: Float) {
                        serviceScope.launch {
                            val cur = app.repository.configFlow.value.volumeBoostDb
                            val safe = app.earHealthTracker.enforceSafetyLockOnBoost(cur + deltaDb)
                            app.repository.setVolumeBoostDb(safe)
                        }
                    }

                    override fun onToggleGamingFpsMode() {
                        serviceScope.launch {
                            val cur = app.repository.configFlow.value.gamingFpsMode
                            app.executeAutomationCommand(
                                com.equiliser.dsp.automation.AutomationCommand.SetGamingFpsMode(!cur.enabled)
                            )
                        }
                    }

                    override fun onToggleDspPower() {
                        serviceScope.launch {
                            val cur = app.repository.configFlow.value.dspEnabled
                            app.setDspEnabledFromExternalControl(!cur)
                        }
                    }

                    override fun onHidePill() {
                        serviceScope.launch {
                            app.repository.updateConfig { it.copy(floatingMiniPillEnabled = false) }
                        }
                    }
                }
            )
        }.onFailure {
            CrashReporter.recordNonFatal(this, "floatingMiniPillController.init", it)
        }

        val mustPromoteInOnCreate = startTracker.onServiceCreated()
        val initialCfg = app.repository.configFlow.value
        val initialCallActive = initialCfg.callClarityEnabled && app.dspEngine.isCallActiveFlow.value
        if (initialCfg.dspEnabled) {
            app.dspEngine.startCallbacks()
        }
        if (initialCfg.dspEnabled && !startTracker.isStopRequested() && (initialCfg.permanentBackgroundMode || initialCallActive)) {
            ensureNotificationChannels()
            val targetNotifId = if (initialCallActive) CALL_NOTIFICATION_ID else NOTIFICATION_ID
            promoteForeground(
                notification = buildServiceNotification(
                    cfg = initialCfg,
                    idleSuspended = app.dspEngine.isIdleAutoSuspendedFlow.value && !initialCallActive,
                    isCallActive = initialCallActive
                ),
                notifId = targetNotifId
            )
            app.ensureSessionActive()
            if (initialCallActive) {
                ensureCallSafetyWatchdog()
            }
        } else if (mustPromoteInOnCreate) {
            ensureNotificationChannels()
            promoteForeground(buildFallbackNotification(), NOTIFICATION_ID)
        } else {
            clearAllNotifications(this)
        }

        configSyncJob = serviceScope.launch {
            combine(
                app.repository.configFlow,
                app.dspEngine.isIdleAutoSuspendedFlow,
                app.dspEngine.isCallActiveFlow
            ) { cfg, idleSuspended, isCallActive ->
                ServiceNotificationState(cfg, idleSuspended, isCallActive)
            }.collect { st ->
                val cfg = st.config
                val callActiveForNotif = cfg.callClarityEnabled && st.isCallActive
                val keepForegroundForCall = cfg.dspEnabled && callActiveForNotif
                if (callActiveForNotif) {
                    ensureCallSafetyWatchdog()
                } else {
                    stopCallSafetyWatchdog()
                    if (wasCallNotificationShown) {
                        clearEndedCallNotification(keepSilentForeground = cfg.dspEnabled && !startTracker.isStopRequested() && cfg.permanentBackgroundMode)
                    } else {
                        cancelCallNotification(this@EquiliserDspService)
                    }
                }

                if (!cfg.dspEnabled) {
                    if (::edgeOverlayController.isInitialized) {
                        edgeOverlayController.detach()
                    }
                    if (startTracker.canStopFromConfigSync()) {
                        scheduleSafeStop(startId = null, demoteBeforeStop = true)
                    }
                } else if (!startTracker.isStopRequested() && (cfg.permanentBackgroundMode || keepForegroundForCall)) {
                    cancelPendingStop()
                    app.ensureSessionActive()
                    ensureNotificationChannels()
                    val targetNotifId = if (callActiveForNotif) CALL_NOTIFICATION_ID else NOTIFICATION_ID
                    promoteForeground(
                        notification = buildServiceNotification(
                            cfg = cfg,
                            idleSuspended = st.idleSuspended && !callActiveForNotif,
                            isCallActive = callActiveForNotif
                        ),
                        notifId = targetNotifId
                    )
                    if (!callActiveForNotif) {
                        cancelCallNotification(this@EquiliserDspService)
                    } else {
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        runCatching { nm?.cancel(NOTIFICATION_ID) }
                    }
                } else if (startTracker.canStopFromConfigSync()) {
                    demoteForegroundAndClearNotifications()
                }
            }
        }

        overlayJob = serviceScope.launch {
            combine(
                app.repository.configFlow,
                app.visualizerEngine.frameFlow,
                app.visualizerEngine.uiVisibleFlow,
                app.visualizerEngine.screenInteractiveFlow,
                app.dspEngine.isAudioPlayingFlow
            ) { cfg, musicFrame, uiVisible, screenInteractive, isAudioPlaying ->
                OverlaySyncState(
                    config = cfg,
                    frame = musicFrame,
                    uiVisible = uiVisible,
                    screenInteractive = screenInteractive,
                    isAudioActuallyPlaying = isAudioPlaying && musicFrame.isAudioActive
                )
            }.collect { st ->
                if (::edgeOverlayController.isInitialized) {
                    runCatching {
                        edgeOverlayController.sync(
                            config = st.config,
                            frame = st.frame,
                            uiVisible = st.uiVisible,
                            sessionActive = app.isSessionActive,
                            screenInteractive = st.screenInteractive,
                            isAudioActuallyPlaying = st.isAudioActuallyPlaying
                        )
                    }.onFailure {
                        CrashReporter.recordNonFatal(this@EquiliserDspService, "edgeOverlayController.sync", it)
                    }
                }
            }
        }

        // Decouple Floating Mini EQ Pill from 60 fps FFT frameFlow to prevent redraw storms
        pillOverlayJob = serviceScope.launch {
            combine(
                app.repository.configFlow,
                app.visualizerEngine.uiVisibleFlow,
                app.visualizerEngine.screenInteractiveFlow
            ) { cfg, uiVisible, screenInteractive ->
                PillOverlaySyncState(
                    config = cfg,
                    uiVisible = uiVisible,
                    screenInteractive = screenInteractive
                )
            }.collect { st ->
                if (::floatingMiniPillController.isInitialized) {
                    runCatching {
                        floatingMiniPillController.sync(
                            config = st.config,
                            gamingFpsEnabled = st.config.gamingFpsMode.enabled,
                            uiVisible = st.uiVisible,
                            sessionActive = app.isSessionActive,
                            screenInteractive = st.screenInteractive
                        )
                    }.onFailure {
                        CrashReporter.recordNonFatal(this@EquiliserDspService, "floatingMiniPillController.sync", it)
                    }
                }
            }
        }
    }

    private data class ServiceNotificationState(
        val config: PersistedDspConfig,
        val idleSuspended: Boolean,
        val isCallActive: Boolean
    )

    private data class OverlaySyncState(
        val config: PersistedDspConfig,
        val frame: com.equiliser.dsp.model.VisualizerFrame,
        val uiVisible: Boolean,
        val screenInteractive: Boolean,
        val isAudioActuallyPlaying: Boolean
    )

    private data class PillOverlaySyncState(
        val config: PersistedDspConfig,
        val uiVisible: Boolean,
        val screenInteractive: Boolean
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        cancelPendingStop()
        val app = application as EquiliserApp
        val cfg = app.repository.configFlow.value
        val startedAsFg = intent?.getBooleanExtra(EXTRA_STARTED_AS_FOREGROUND, false) == true
        val mustPromoteForContract = startTracker.onStartCommand(startedAsFg)

        val isCallActive = cfg.callClarityEnabled && app.dspEngine.isCallActiveFlow.value

        if (cfg.dspEnabled && !startTracker.isStopRequested() && (cfg.permanentBackgroundMode || isCallActive)) {
            ensureNotificationChannels()
            val targetNotifId = if (isCallActive) CALL_NOTIFICATION_ID else NOTIFICATION_ID
            promoteForeground(
                notification = buildServiceNotification(
                    cfg = cfg,
                    idleSuspended = app.dspEngine.isIdleAutoSuspendedFlow.value && !isCallActive,
                    isCallActive = isCallActive
                ),
                notifId = targetNotifId
            )
            if (!isCallActive) {
                cancelCallNotification(this)
            }
            app.ensureSessionActive()
            app.dspEngine.verifyAndReattachActiveSessions()
        } else if (mustPromoteForContract) {
            ensureNotificationChannels()
            promoteForeground(buildFallbackNotification(), NOTIFICATION_ID)
        }

        val shouldStayAlive = cfg.dspEnabled && !startTracker.isStopRequested() &&
            (app.isSessionActive || cfg.permanentBackgroundMode || isCallActive || mediaProjectionModeActive)
        if (!shouldStayAlive || startTracker.isStopRequested()) {
            if (::edgeOverlayController.isInitialized) {
                edgeOverlayController.detach()
            }
            if (mustPromoteForContract) {
                scheduleSafeStop(startId = startId, demoteBeforeStop = false)
            } else {
                demoteForegroundAndClearNotifications()
                stopSelf(startId)
            }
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
            ACTION_SET_MEDIA_PROJECTION -> {
                mediaProjectionModeActive = intent.getBooleanExtra(EXTRA_MEDIA_PROJECTION_ACTIVE, false)
                ensureNotificationChannels()
                promoteForeground(
                    notification = buildServiceNotification(
                        cfg = cfg,
                        idleSuspended = false,
                        isCallActive = isCallActive
                    ),
                    notifId = if (isCallActive) CALL_NOTIFICATION_ID else NOTIFICATION_ID
                )
            }
            ACTION_STOP_SERVICE -> {
                if (mustPromoteForContract) {
                    configSyncJob?.cancel()
                    overlayJob?.cancel()
                    pillOverlayJob?.cancel()
                    if (::edgeOverlayController.isInitialized) {
                        edgeOverlayController.detach()
                    }
                    if (::floatingMiniPillController.isInitialized) {
                        floatingMiniPillController.detach()
                    }
                    app.onSwipedFromRecents()
                    scheduleSafeStop(startId = startId, demoteBeforeStop = false)
                } else {
                    shutdownCompletely()
                }
                return START_NOT_STICKY
            }
        }

        val sticky = (cfg.permanentBackgroundMode || isCallActive || mediaProjectionModeActive) && cfg.dspEnabled
        return if (sticky) START_STICKY else START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as EquiliserApp
        val cfg = app.repository.configFlow.value
        val isCallActive = cfg.callClarityEnabled && app.dspEngine.isCallActiveFlow.value
        if ((!cfg.permanentBackgroundMode && !isCallActive) || !cfg.dspEnabled) {
            shutdownCompletely()
        } else {
            app.ensureSessionActive()
            ensureNotificationChannels()
            val targetNotifId = if (isCallActive) CALL_NOTIFICATION_ID else NOTIFICATION_ID
            promoteForeground(
                notification = buildServiceNotification(
                    cfg = cfg,
                    idleSuspended = app.dspEngine.isIdleAutoSuspendedFlow.value && !isCallActive,
                    isCallActive = isCallActive
                ),
                notifId = targetNotifId
            )
            if (!isCallActive) {
                cancelCallNotification(this)
            }
            app.dspEngine.verifyAndReattachActiveSessions()
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM &&
                    pm?.isIgnoringBatteryOptimizations(packageName) == true)
            ) {
                scheduleRestartGuardAlarm()
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        cancelPendingStop()
        stopCallSafetyWatchdog()
        mainHandler.removeCallbacks(delayedModeNormalCheckRunnable)
        configSyncJob?.cancel()
        overlayJob?.cancel()
        pillOverlayJob?.cancel()
        if (::edgeOverlayController.isInitialized) {
            edgeOverlayController.detach()
        }
        if (::floatingMiniPillController.isInitialized) {
            floatingMiniPillController.detach()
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && modeListenerRegistered) {
            modeListenerRegistered = false
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val listener = serviceModeChangedListener as? AudioManager.OnModeChangedListener
            if (listener != null) {
                runCatching { am?.removeOnModeChangedListener(listener) }
            }
        }
        isForegroundPromoted = false
        activeForegroundNotificationId = 0
        wasCallNotificationShown = false
        startTracker.onServiceDestroyed()
        val app = application as EquiliserApp
        val cfg = app.repository.configFlow.value
        val callActiveForNotif = cfg.callClarityEnabled && app.dspEngine.isCallActiveFlow.value
        if (!callActiveForNotif) {
            cancelCallNotification(this)
        }
        if (!startTracker.hasPendingForegroundStarts() &&
            ((!cfg.permanentBackgroundMode && !callActiveForNotif) || !cfg.dspEnabled)
        ) {
            app.liteRtClassifier.release()
            app.personalizationEngine.flushAsync()
            app.visualizerEngine.forceStopAll()
            clearAllNotifications(this)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun cancelPendingStop() {
        pendingStopRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingStopRunnable = null
    }

    private fun scheduleSafeStop(startId: Int?, demoteBeforeStop: Boolean) {
        cancelPendingStop()
        val runnable = Runnable {
            pendingStopRunnable = null
            val app = application as EquiliserApp
            val cfg = app.repository.configFlow.value
            val isCallActive = cfg.callClarityEnabled && app.dspEngine.isCallActiveFlow.value
            if (startTracker.hasPendingForegroundStarts()) {
                return@Runnable
            }
            val shouldStop = startTracker.isStopRequested() ||
                !cfg.dspEnabled ||
                (!app.isSessionActive && !cfg.permanentBackgroundMode && !isCallActive)
            if (!shouldStop) {
                return@Runnable
            }
            if (::edgeOverlayController.isInitialized) {
                edgeOverlayController.detach()
            }
            if (demoteBeforeStop) {
                demoteForegroundAndClearNotifications()
            }
            if (startId != null) {
                stopSelfResult(startId)
            } else {
                stopSelf()
            }
        }
        pendingStopRunnable = runnable
        mainHandler.post(runnable)
    }

    private fun scheduleRestartGuardAlarm() {
        runCatching {
            val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val restartIntent = Intent(this, InternalAlarmReceiver::class.java).apply {
                action = InternalAlarmReceiver.ACTION_RESTART_DSP_GUARD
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
        pillOverlayJob?.cancel()
        if (::edgeOverlayController.isInitialized) {
            edgeOverlayController.detach()
        }
        if (::floatingMiniPillController.isInitialized) {
            floatingMiniPillController.detach()
        }
        (application as EquiliserApp).onSwipedFromRecents()
        if (startTracker.hasPendingForegroundStarts()) {
            scheduleSafeStop(startId = null, demoteBeforeStop = false)
        } else {
            demoteForegroundAndClearNotifications()
            stopSelf()
        }
    }

    private fun registerAudioModeListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || modeListenerRegistered) return
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val listener = serviceModeChangedListener as? AudioManager.OnModeChangedListener ?: return
        runCatching {
            am.addOnModeChangedListener(ContextCompat.getMainExecutor(this), listener)
            modeListenerRegistered = true
        }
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
        runCatching {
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
    }

    private fun registerBluetoothReceiver() {
        if (bluetoothReceiverRegistered) return
        runCatching {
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
    }

    private fun registerScreenStateReceiver() {
        if (screenReceiverRegistered) return
        runCatching {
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
    }

    private fun ensureCallSafetyWatchdog() {
        if (callSafetyWatchdogJob?.isActive == true) return
        callSafetyWatchdogJob = serviceScope.launch {
            while (true) {
                kotlinx.coroutines.delay(1_000L)
                val app = application as EquiliserApp
                app.dspEngine.reconcileAudioModeNow()
                val cfg = app.repository.configFlow.value
                val callActive = cfg.callClarityEnabled && app.dspEngine.isCallActiveFlow.value
                if (!callActive) {
                    clearEndedCallNotification(keepSilentForeground = cfg.dspEnabled && !startTracker.isStopRequested() && cfg.permanentBackgroundMode)
                    break
                }
            }
        }
    }

    private fun stopCallSafetyWatchdog() {
        callSafetyWatchdogJob?.cancel()
        callSafetyWatchdogJob = null
    }

    private fun clearEndedCallNotification(keepSilentForeground: Boolean) {
        val wasCallFg = activeForegroundNotificationId == CALL_NOTIFICATION_ID
        wasCallNotificationShown = false
        cancelCallNotification(this)
        if (!keepSilentForeground) {
            if (isForegroundPromoted || wasCallFg) {
                isForegroundPromoted = false
                activeForegroundNotificationId = 0
                runCatching {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                }
            }
            cancelCallNotification(this)
            return
        }
        if (wasCallFg) {
            val app = application as EquiliserApp
            val cfg = app.repository.configFlow.value
            val idleSuspended = app.dspEngine.isIdleAutoSuspendedFlow.value
            ensureNotificationChannels()
            // Atomically swap back to the silent foreground notification instead of dropping FGS
            promoteForeground(
                notification = buildServiceNotification(
                    cfg = cfg,
                    idleSuspended = idleSuspended,
                    isCallActive = false
                ),
                notifId = NOTIFICATION_ID
            )
            cancelCallNotification(this)
        }
    }

    private fun promoteForeground(notification: Notification, notifId: Int = NOTIFICATION_ID) {
        val primaryResult = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val fgType = resolveForegroundServiceType(
                    isMediaProjectionActive = mediaProjectionModeActive
                )
                ServiceCompat.startForeground(
                    this,
                    notifId,
                    notification,
                    fgType
                )
            } else {
                startForeground(notifId, notification)
            }
        }.onFailure {
            CrashReporter.recordNonFatal(this, "promoteForeground.primary", it)
        }

        if (primaryResult.isSuccess) {
            isForegroundPromoted = true
            activeForegroundNotificationId = notifId
            wasCallNotificationShown = (notifId == CALL_NOTIFICATION_ID)
            return
        }

        // If MEDIA_PROJECTION FGS promotion failed (e.g. missing/revoked consent token on API 34+),
        // clear the flag so fallback cleanly restores MEDIA_PLAYBACK mode instead of looping.
        if (mediaProjectionModeActive) {
            mediaProjectionModeActive = false
        }

        val fallbackResult = runCatching {
            val safeNotif = buildFallbackNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    safeNotif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, safeNotif)
            }
        }.onFailure {
            CrashReporter.recordNonFatal(this, "promoteForeground.fallback", it)
        }
        if (fallbackResult.isSuccess) {
            isForegroundPromoted = true
            activeForegroundNotificationId = NOTIFICATION_ID
            wasCallNotificationShown = false
        }
    }

    private fun buildFallbackNotification(): Notification {
        val openAppPending = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID_PERSISTENT_SILENT)
            .setSmallIcon(R.drawable.ic_equalizer_notif)
            .setContentTitle("Equiliser Pro DSP")
            .setContentText("Audio DSP Service")
            .setShowWhen(false)
            .setContentIntent(openAppPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()
    }

    private fun demoteForegroundAndClearNotifications() {
        wasCallNotificationShown = false
        if (isForegroundPromoted || activeForegroundNotificationId != 0) {
            isForegroundPromoted = false
            activeForegroundNotificationId = 0
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
        }
        clearAllNotifications(this)
    }

    private fun ensureNotificationChannels() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                runCatching {
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_STANDARD)
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_STEALTH)
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_NONE)
                }
                val silentChannel = NotificationChannel(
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
                val callPriorityChannel = NotificationChannel(
                    CHANNEL_ID_CALL_PRIORITY,
                    "HD Call Clarity Priority DSP",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Keeps high-priority HD Voice Clarity active during cellular and VoIP calls"
                    setShowBadge(false)
                    enableVibration(false)
                    enableLights(false)
                    setSound(null, null)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                nm.createNotificationChannel(silentChannel)
                nm.createNotificationChannel(callPriorityChannel)
            }
        }.onFailure {
            CrashReporter.recordNonFatal(this, "ensureNotificationChannels", it)
        }
    }

    private fun buildServiceNotification(
        cfg: PersistedDspConfig,
        idleSuspended: Boolean,
        isCallActive: Boolean
    ): Notification {
        val openAppPending = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (isCallActive && cfg.callClarityEnabled) {
            return NotificationCompat.Builder(this, CHANNEL_ID_CALL_PRIORITY)
                .setSmallIcon(R.drawable.ic_equalizer_notif)
                .setContentTitle("Equiliser Pro • HD Call Voice")
                .setContentText("HD Call Clarity Active • 1–4 kHz Voice Presence + Low-Cut")
                .setShowWhen(false)
                .setContentIntent(openAppPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }

        val presetName = BuiltInPresets.findById(cfg.activePresetId)?.name
            ?: cfg.customPresets.firstOrNull { it.id == cfg.activePresetId }?.name
            ?: "System Audio DSP"
        val contentText = when {
            idleSuspended -> "Idle Standby (0.0% CPU • Instant Resume)"
            cfg.aiAdaptivePresetMode -> "AI Adaptive • $presetName"
            cfg.autoGenrePresetMode -> "Smart Auto • $presetName"
            else -> presetName
        }

        val strictApi33Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val useStealthVisuals = cfg.stealthNotificationMode && !strictApi33Plus
        val smallIconRes = if (useStealthVisuals) R.drawable.ic_stealth_pixel else R.drawable.ic_equalizer_notif
        val notifTitle = when {
            useStealthVisuals -> ""
            cfg.stealthNotificationMode -> "Equiliser Pro"
            else -> "Equiliser Pro DSP"
        }
        val notifText = when {
            useStealthVisuals -> ""
            cfg.stealthNotificationMode -> "Audio DSP active"
            else -> contentText
        }

        return NotificationCompat.Builder(this, CHANNEL_ID_PERSISTENT_SILENT)
            .setSmallIcon(smallIconRes)
            .setContentTitle(notifTitle)
            .setContentText(notifText)
            .setShowWhen(false)
            .setContentIntent(openAppPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()
    }
}
