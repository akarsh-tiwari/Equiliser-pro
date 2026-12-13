package com.equiliser.dsp

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Bundle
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
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.security.RuntimeIntegrityGuard
import com.equiliser.dsp.service.EquiliserDspService
import com.equiliser.dsp.ui.EquiliserScreen
import com.equiliser.dsp.ui.theme.EquiliserTheme
import com.equiliser.dsp.ui.theme.resolveThemeTokens
import com.equiliser.dsp.viewmodel.EquiliserViewModel
import kotlin.system.exitProcess

class MainActivity : AppCompatActivity() {

    private val viewModel: EquiliserViewModel by viewModels()

    private val recordAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshEnvironment(this)
        if (granted) {
            viewModel.showBanner("Live hardware FFT audio capture enabled")
        } else {
            viewModel.showBanner("Using EQ-reactive visualizer pulse")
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
        val splashScreen = installSplashScreen()
        splashScreen.setOnExitAnimationListener { splashProvider ->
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

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        // Ensure edge-to-edge WindowInsets dispatch cleanly on Android 9 through Android 16/17+
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { v, insets ->
            ViewCompat.onApplyWindowInsets(v, insets)
        }

        val app = application as EquiliserApp

        if (savedInstanceState == null) {
            app.engagementPrefs.recordAppLaunch()
        }

        val initialCfg = app.repository.configFlow.value
        if (initialCfg.dspEnabled) {
            app.ensureSessionActive()
            if (!initialCfg.permanentBackgroundMode) {
                EquiliserDspService.clearAllNotifications(this)
            }
            EquiliserDspService.ensureRunning(this, initialCfg.permanentBackgroundMode)
        } else {
            EquiliserDspService.clearAllNotifications(this)
        }

        runCatching { handleIncomingIntent(intent) }

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
            val isLightTheme = resolveThemeTokens(state.config).isLight

            LaunchedEffect(isLightTheme) {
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
        val app = application as EquiliserApp
        val cfg = app.repository.configFlow.value
        if (cfg.dspEnabled) {
            app.ensureSessionActive()
            EquiliserDspService.ensureRunning(this, cfg.permanentBackgroundMode)
        } else {
            EquiliserDspService.clearAllNotifications(this)
        }
        viewModel.setUiForegroundVisible(true)
    }

    override fun onResume() {
        super.onResume()
        viewModel.setUiForegroundVisible(true)
        viewModel.refreshEnvironment(this)
    }

    override fun onPause() {
        viewModel.setUiForegroundVisible(false)
        super.onPause()
    }

    override fun onStop() {
        viewModel.setUiForegroundVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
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
                if (dataUri.scheme.equals("eqpro", ignoreCase = true)) {
                    viewModel.importEqProOrCodeFromText(dataUri.toString(), "Shared Preset")
                } else {
                    viewModel.importEqProOrBackupFromUri(this, dataUri)
                }
            }
        }
    }
}
