package com.equiliser.dsp

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.equiliser.dsp.crash.CrashReporter
import com.equiliser.dsp.service.EquiliserDspService
import com.equiliser.dsp.ui.EquiliserScreen
import com.equiliser.dsp.ui.theme.EquiliserTheme
import com.equiliser.dsp.ui.theme.resolveThemeTokens
import com.equiliser.dsp.viewmodel.EquiliserViewModel

class MainActivity : AppCompatActivity() {

    private val viewModel: EquiliserViewModel by viewModels()
    private var openLiveMicTabEvent by mutableStateOf(false)

    private val recordAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshEnvironment(this)
        if (granted) {
            viewModel.showBanner("Live hardware FFT audio capture enabled")
        } else {
            viewModel.showBanner("Microphone/FFT denied — live visualizer will stay idle until enabled")
        }
    }

    private val bluetoothConnectPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshEnvironment(this)
        if (granted) {
            viewModel.showBanner("Bluetooth device list access enabled")
        } else {
            viewModel.showBanner("Bluetooth auto-preset can still match by device name")
        }
    }

    private val phoneStatePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshEnvironment(this)
        if (granted) {
            viewModel.showBanner("Telephony Call Clarity trigger enabled")
        }
    }

    private val postNotificationsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshEnvironment(this)
        if (granted) {
            viewModel.showBanner("Background DSP anchor permission enabled")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = runCatching { installSplashScreen() }.getOrNull()
        splashScreen?.setOnExitAnimationListener { splashProvider ->
            runCatching {
                val iconView = splashProvider.iconView
                val fadeOut = ObjectAnimator.ofFloat(splashProvider.view, View.ALPHA, 1f, 0f).apply {
                    duration = 220L
                    interpolator = DecelerateInterpolator()
                }
                val scaleX = ObjectAnimator.ofFloat(iconView, View.SCALE_X, 1f, 1.08f).apply {
                    duration = 220L
                    interpolator = DecelerateInterpolator()
                }
                val scaleY = ObjectAnimator.ofFloat(iconView, View.SCALE_Y, 1f, 1.08f).apply {
                    duration = 220L
                    interpolator = DecelerateInterpolator()
                }
                fadeOut.addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        runCatching { splashProvider.remove() }
                    }
                })
                fadeOut.start()
                scaleX.start()
                scaleY.start()
            }.onFailure {
                runCatching { splashProvider.remove() }
            }
        }

        super.onCreate(savedInstanceState)

        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            )
        }

        val app = application as EquiliserApp
        CrashReporter.install(app)

        if (savedInstanceState == null) {
            runCatching { app.engagementPrefs.recordAppLaunch() }
        }

        runCatching { handleIncomingIntent(intent) }

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
            val isLightTheme = resolveThemeTokens(state.config).isLight

            LaunchedEffect(isLightTheme) {
                runCatching {
                    enableEdgeToEdge(
                        statusBarStyle = if (isLightTheme) {
                            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        },
                        navigationBarStyle = if (isLightTheme) {
                            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        }
                    )
                }
            }

            EquiliserTheme(config = state.config) {
                val pickEqProLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        viewModel.importEqProOrBackupFromUri(this@MainActivity, uri)
                    }
                }

                val pickAutoEqLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        viewModel.importAutoEqFromUri(this@MainActivity, uri)
                    }
                }

                val createBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { uri ->
                    if (uri != null) {
                        viewModel.exportJsonBackupToUri(this@MainActivity, uri)
                    }
                }

                val openBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        viewModel.importJsonBackupFromUri(this@MainActivity, uri)
                    }
                }

                EquiliserScreen(
                    state = state,
                    bannerMessage = bannerMessage,
                    viewModel = viewModel,
                    openLiveMicTabEvent = openLiveMicTabEvent,
                    onConsumeOpenLiveMicTabEvent = { openLiveMicTabEvent = false },
                    onRequestRecordAudioPermission = {
                        recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onRequestPostNotificationsPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            postNotificationsPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.refreshEnvironment(this@MainActivity)
                        }
                    },
                    onRequestBluetoothPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            bluetoothConnectPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            viewModel.refreshEnvironment(this@MainActivity)
                        }
                    },
                    onRequestPhoneStatePermission = {
                        phoneStatePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
                    },
                    onLaunchInAppReview = {
                        app.engagementPrefs.launchInAppReviewOrStore(this@MainActivity) { usedInApp ->
                            if (usedInApp) {
                                viewModel.showBanner("Thank you for rating Equiliser Pro!")
                            }
                        }
                    },
                    onPickEqProFile = {
                        pickEqProLauncher.launch(arrayOf("application/octet-stream", "application/json", "text/*", "*/*"))
                    },
                    onPickAutoEqTxt = {
                        pickAutoEqLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
                    },
                    onCreateBackupJson = {
                        createBackupLauncher.launch("equiliser_presets_backup.json")
                    },
                    onOpenBackupJson = {
                        openBackupLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        runCatching { viewModel.setUiForegroundVisible(true) }
        val app = application as EquiliserApp
        lifecycleScope.launch {
            val cfg = runCatching { app.repository.awaitLoadedConfig() }
                .onFailure { CrashReporter.recordNonFatal(app, "onStartHydrate", it) }
                .getOrDefault(app.repository.configFlow.value)
            if (isFinishing || isDestroyed) return@launch
            runCatching {
                if (cfg.dspEnabled) {
                    app.ensureSessionActive()
                    if (!cfg.permanentBackgroundMode) {
                        EquiliserDspService.clearAllNotifications(this@MainActivity)
                    }
                    EquiliserDspService.ensureRunning(this@MainActivity, cfg.permanentBackgroundMode)
                } else {
                    EquiliserDspService.clearAllNotifications(this@MainActivity)
                }
            }.onFailure {
                CrashReporter.recordNonFatal(app, "onStartSync", it)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        runCatching {
            viewModel.setUiForegroundVisible(true)
            viewModel.refreshEnvironment(this)
            viewModel.refreshUpdateInstallPermission()
        }.onFailure {
            CrashReporter.recordNonFatal(applicationContext, "onResume", it)
        }
    }

    override fun onPause() {
        viewModel.setUiForegroundVisible(false)
        super.onPause()
    }

    override fun onStop() {
        viewModel.setUiForegroundVisible(false)
        val app = application as EquiliserApp
        app.appScope.launch {
            runCatching { app.repository.flushPendingWrites() }
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val app = application as EquiliserApp
        if (app.liveMicController.shouldInterceptVolumeKeys) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    if (app.liveMicController.hasRecordAudioPermission()) {
                        com.equiliser.dsp.service.LiveMicForegroundService.startLiveService(this)
                    } else {
                        recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    if (app.liveMicController.state.value.isLive && !app.liveMicController.state.value.isMuted) {
                        app.liveMicController.setMuted(true, triggerHaptic = true)
                    }
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(com.equiliser.dsp.service.LiveMicForegroundService.EXTRA_OPEN_LIVE_MIC_TAB, false) == true) {
            intent.removeExtra(com.equiliser.dsp.service.LiveMicForegroundService.EXTRA_OPEN_LIVE_MIC_TAB)
            openLiveMicTabEvent = true
        }
        if (intent?.getBooleanExtra(com.equiliser.dsp.update.UpdateNotificationHelper.EXTRA_OPEN_UPDATE_DIALOG, false) == true) {
            val startDownload = intent.getBooleanExtra(
                com.equiliser.dsp.update.UpdateNotificationHelper.EXTRA_START_UPDATE_DOWNLOAD,
                false
            )
            intent.removeExtra(com.equiliser.dsp.update.UpdateNotificationHelper.EXTRA_OPEN_UPDATE_DIALOG)
            intent.removeExtra(com.equiliser.dsp.update.UpdateNotificationHelper.EXTRA_START_UPDATE_DOWNLOAD)
            viewModel.requestOpenUpdateDialogFromNotification(autoStartDownload = startDownload)
        }
        val action = intent?.action ?: return
        when (action) {
            AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL -> {
                val app = application as EquiliserApp
                app.ensureSessionActive()
                val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
                val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: callingPackage
                if (session > 0) {
                    app.dspEngine.onAppAudioSessionOpened(session, pkg)
                }
                setResult(RESULT_OK)
            }

            Intent.ACTION_VIEW -> {
                if (intent.getBooleanExtra("equiliser_view_consumed", false)) return
                val dataUri = intent.data ?: return
                intent.putExtra("equiliser_view_consumed", true)
                if (dataUri.scheme.equals("eqpro", ignoreCase = true) &&
                    dataUri.host.equals("action", ignoreCase = true)
                ) {
                    val app = application as EquiliserApp
                    lifecycleScope.launch {
                        val cfg = runCatching { app.repository.awaitLoadedConfig() }
                            .getOrDefault(app.repository.configFlow.value)
                        if (!cfg.externalAutomationEnabled) {
                            viewModel.showBanner("External automation link blocked. Enable Tasker & External Automation in Settings to allow eqpro://action links.")
                            return@launch
                        }
                        val parsed = com.equiliser.dsp.automation.TaskerCommandParser.parseDeepLinkUriString(
                            rawUri = dataUri.toString(),
                            customPresets = cfg.customPresets
                        )
                        parsed.onSuccess { cmd ->
                            viewModel.executeAutomationCommand(cmd)
                        }.onFailure { err ->
                            viewModel.showBanner("Shortcut action ignored: ${err.message}")
                        }
                    }
                } else if (dataUri.scheme.equals("eqpro", ignoreCase = true)) {
                    viewModel.importEqProOrCodeFromText(dataUri.toString(), "Shared Preset")
                } else {
                    viewModel.importEqProOrBackupFromUri(this, dataUri)
                }
            }
        }
    }
}
