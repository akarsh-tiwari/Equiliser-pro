package com.equiliser.dsp.ui

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.delay
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.R
import com.equiliser.dsp.audio.DolbyConflictDetector
import com.equiliser.dsp.model.AppOperatingMode
import com.equiliser.dsp.model.EngineRuntimeState
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.ui.components.StudioStatusPill
import com.equiliser.dsp.overlay.EdgeLightingOverlayView
import com.equiliser.dsp.ui.components.AnimatedOnboardingDialog
import com.equiliser.dsp.ui.components.AudiogramWizardSheet
import com.equiliser.dsp.ui.components.AutoEqCatalogSheet
import com.equiliser.dsp.ui.components.BackgroundThemeCard
import com.equiliser.dsp.ui.components.BatteryOptimizationRationaleDialog
import com.equiliser.dsp.ui.components.BluetoothAutoPresetSheet
import com.equiliser.dsp.ui.components.CreateCustomPresetDialog
import com.equiliser.dsp.ui.components.DiagnosticTesterSheet
import com.equiliser.dsp.ui.components.MicCalibrationSheet
import com.equiliser.dsp.ui.components.DelayedRatingPromptDialog
import com.equiliser.dsp.ui.components.DeletePresetConfirmDialog
import com.equiliser.dsp.ui.components.DynamicsAndSpatialSection
import com.equiliser.dsp.ui.components.EdgeGlowCustomizerSheet
import com.equiliser.dsp.ui.components.EdgeLightingCard
import com.equiliser.dsp.ui.components.EditCustomPresetDialog
import com.equiliser.dsp.ui.components.EqualizerBandsSection
import com.equiliser.dsp.ui.components.FrequencyResponseGraph
import com.equiliser.dsp.ui.components.ImportEqProOrCodeDialog
import com.equiliser.dsp.ui.components.LiveVisualizerCard
import com.equiliser.dsp.ui.components.MatteCarbonMasterControls
import com.equiliser.dsp.ui.components.OemBatteryExemptionDialog
import com.equiliser.dsp.ui.components.OverlayPermissionRationaleDialog
import com.equiliser.dsp.ui.components.OutputPresetCards
import com.equiliser.dsp.ui.components.PasteAutoEqDialog
import com.equiliser.dsp.ui.components.PerAppEqSheet
import com.equiliser.dsp.ui.components.PresetCategoryTab
import com.equiliser.dsp.ui.components.PresetManagerSheet
import com.equiliser.dsp.ui.components.PrivacyAndSecuritySheet
import com.equiliser.dsp.ui.components.QuickGuideDialog
import com.equiliser.dsp.ui.components.RecordAudioRationaleDialog
import com.equiliser.dsp.ui.components.SharePresetDialog
import com.equiliser.dsp.ui.components.SleepTimerSheet
import com.equiliser.dsp.ui.components.BackgroundThemesSheet
import com.equiliser.dsp.ui.components.CrashLogsDialog
import com.equiliser.dsp.ui.components.SpotlightGuideOverlay
import com.equiliser.dsp.ui.components.SpotlightTarget
import com.equiliser.dsp.ui.components.SubmitCommunityPresetDialog
import com.equiliser.dsp.ui.components.SystemToolsMenuSheet
import com.equiliser.dsp.ui.components.TaskerAndShortcutsDialog
import com.equiliser.dsp.ui.components.UpdateCheckerDialog
import com.equiliser.dsp.ui.components.UsageStatsRationaleDialog
import com.equiliser.dsp.ui.components.VolumeBoostSafetyWarningDialog
import com.equiliser.dsp.ui.components.WhatsNewUpdate3Sheet
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.vector.ImageVector
import com.equiliser.dsp.ui.tabs.EqTab
import com.equiliser.dsp.ui.tabs.FxSpatialTab
import com.equiliser.dsp.ui.tabs.PresetsAutoEqTab
import com.equiliser.dsp.ui.tabs.ProLiveMicConsole
import com.equiliser.dsp.ui.tabs.VisualsAutoTab
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.ui.theme.rememberReducedMotionEnabled
import com.equiliser.dsp.ui.theme.springPressScale
import com.equiliser.dsp.viewmodel.EquiliserUiState
import com.equiliser.dsp.viewmodel.EquiliserViewModel
import kotlinx.coroutines.flow.StateFlow

private enum class StudioTab(
    val label: String,
    val icon: ImageVector,
    val testTagId: String
) {
    EQ("EQ", AppIcons.Equalizer, "studio_tab_eq"),
    FX_SPATIAL("FX & Spatial", AppIcons.SurroundSound, "studio_tab_fx"),
    PRESETS_AUTOEQ("Presets", AppIcons.LibraryMusic, "studio_tab_presets"),
    VISUALS_AUTO("Visuals", AppIcons.AutoAwesome, "studio_tab_visuals")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EquiliserScreen(
    state: EquiliserUiState,
    bannerMessage: String?,
    viewModel: EquiliserViewModel,
    onRequestRecordAudioPermission: () -> Unit,
    onRequestPostNotificationsPermission: () -> Unit = {},
    onRequestBluetoothPermission: () -> Unit = {},
    onRequestPhoneStatePermission: () -> Unit = {},
    onLaunchInAppReview: () -> Unit = {},
    onPickEqProFile: () -> Unit = {},
    onPickAutoEqTxt: () -> Unit,
    onCreateBackupJson: () -> Unit,
    onOpenBackupJson: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as EquiliserApp }
    val view = LocalView.current
    val snackbarHostState = remember { SnackbarHostState() }
    val tokens = LocalEquiliserTokens.current
    val communityPresets by viewModel.communityPresets.collectAsStateWithLifecycle()
    val communityIsOnline by viewModel.communityIsOnline.collectAsStateWithLifecycle()
    val studioConsoleState by viewModel.studioConsoleState.collectAsStateWithLifecycle()
    val broadcastTelemetry by viewModel.broadcastTelemetry.collectAsStateWithLifecycle()
    val studioSpatialFx by viewModel.studioSpatialFx.collectAsStateWithLifecycle()
    val targetCurveMorphValue by viewModel.targetCurveMorphValue.collectAsStateWithLifecycle()
    val liveMicRuntime by viewModel.liveMicRuntime.collectAsStateWithLifecycle()
    val isLiveMicMode = state.config.appOperatingMode == AppOperatingMode.PRO_LIVE_MIC

    var showPresetSheet by remember { mutableStateOf(false) }
    var presetSheetInitialTab by remember { mutableStateOf(PresetCategoryTab.ALL) }
    var showAutoEqSheet by remember { mutableStateOf(false) }
    var showBluetoothSheet by remember { mutableStateOf(false) }
    var showPerAppSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showOemBatteryGuide by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showSubmitCommunityDialog by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<EqPreset?>(null) }
    var deleteConfirmTarget by remember { mutableStateOf<EqPreset?>(null) }
    var shareTarget by remember { mutableStateOf<EqPreset?>(null) }
    var showImportEqProDialog by remember { mutableStateOf(false) }
    var showPasteAutoEqDialog by remember { mutableStateOf(false) }
    var showEdgeCustomizerSheet by remember { mutableStateOf(false) }
    var showPrivacySheet by remember { mutableStateOf(false) }
    var showAudiogramSheet by remember { mutableStateOf(false) }
    var showMicCalibrationSheet by remember { mutableStateOf(false) }
    var showDiagnosticSheet by remember { mutableStateOf(false) }
    var showPowerModesSheet by remember { mutableStateOf(false) }
    var showCarModeSheet by remember { mutableStateOf(false) }
    var showEcosystemSyncSheet by remember { mutableStateOf(false) }
    var showSystemToolsSheet by remember { mutableStateOf(false) }
    var showTaskerDialog by remember { mutableStateOf(false) }
    var showCrashLogsDialog by remember { mutableStateOf(false) }
    var showBackgroundThemesSheet by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(StudioTab.EQ) }

    BackHandler(enabled = !isLiveMicMode && activeTab != StudioTab.EQ) {
        activeTab = StudioTab.EQ
    }
    BackHandler(enabled = isLiveMicMode && !liveMicRuntime.isOnAir) {
        viewModel.setAppOperatingMode(AppOperatingMode.MUSIC_EQ)
    }
    var showQuickGuide by remember { mutableStateOf(false) }
    var showSpotlightGuide by remember { mutableStateOf(false) }
    var checkedSpotlightFirstOpen by remember { mutableStateOf(false) }
    val spotlightBounds = remember { mutableStateMapOf<SpotlightTarget, Rect>() }
    val mainScrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    var showOnboarding by remember { mutableStateOf(false) }
    var autoOpenedOnboarding by remember { mutableStateOf(false) }
    var showWhatsNew by remember { mutableStateOf(false) }
    var checkedWhatsNew by remember { mutableStateOf(false) }
    var showRatingPrompt by remember { mutableStateOf(false) }
    var checkedRatingPrompt by remember { mutableStateOf(false) }
    var showRecordAudioRationale by remember { mutableStateOf(false) }
    var showOverlayRationale by remember { mutableStateOf(false) }
    var overlayRationaleForMiniPill by remember { mutableStateOf(false) }
    var showUsageStatsRationale by remember { mutableStateOf(false) }
    var showBatteryOptimizationRationale by remember { mutableStateOf(false) }
    var showUpdateCheckerDialog by remember { mutableStateOf(false) }
    val updateCheckState by viewModel.updateCheckState.collectAsStateWithLifecycle()
    val updateDownloadState by viewModel.updateDownloadState.collectAsStateWithLifecycle()
    val apkVerificationResult by viewModel.apkVerificationResult.collectAsStateWithLifecycle()
    val pendingBannerUpdate by viewModel.pendingBannerUpdate.collectAsStateWithLifecycle()
    val openUpdateDialogEvent by viewModel.openUpdateDialogEvent.collectAsStateWithLifecycle()
    val pickApkForShaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.verifyPickedApkSha256(context, uri)
        }
    }
    var pendingWatchPartyPeerIp by remember { mutableStateOf("") }
    val watchPartyProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val data = res.data
        if (res.resultCode == android.app.Activity.RESULT_OK && data != null) {
            // Promote foreground service to MEDIA_PROJECTION before calling getMediaProjection (required on Android 14+)
            com.equiliser.dsp.service.EquiliserDspService.setMediaProjectionMode(context, active = true)
            val mpMgr = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as? android.media.projection.MediaProjectionManager
            val projection = runCatching { mpMgr?.getMediaProjection(res.resultCode, data) }.getOrNull()
            if (projection != null) {
                viewModel.startWatchPartyHostWithProjection(pendingWatchPartyPeerIp, projection)
            } else {
                com.equiliser.dsp.service.EquiliserDspService.setMediaProjectionMode(context, active = false)
                viewModel.showBanner("Unable to initialize MediaProjection; use Test Tone (220 Hz) or retry")
            }
        } else {
            viewModel.showBanner("System Audio Capture permission cancelled")
        }
    }
    var showLaunchLoader by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        delay(450)
        showLaunchLoader = false
        viewModel.checkForAppUpdatesOnAppOpen()
    }

    LaunchedEffect(openUpdateDialogEvent) {
        if (openUpdateDialogEvent) {
            showUpdateCheckerDialog = true
            viewModel.consumeOpenUpdateDialogEvent()
        }
    }

    val anyOverlayOpen = showPresetSheet || showAutoEqSheet || showBluetoothSheet || showPerAppSheet ||
        showSleepTimerSheet || showOemBatteryGuide || showSaveDialog || showSubmitCommunityDialog ||
        editTarget != null || deleteConfirmTarget != null || shareTarget != null ||
        showImportEqProDialog || showPasteAutoEqDialog || showEdgeCustomizerSheet ||
        showPrivacySheet || showAudiogramSheet || showMicCalibrationSheet || showDiagnosticSheet ||
        showPowerModesSheet || showCarModeSheet || showEcosystemSyncSheet ||
        showSystemToolsSheet || showTaskerDialog || showCrashLogsDialog || showBackgroundThemesSheet ||
        showQuickGuide || showSpotlightGuide || showOnboarding || showWhatsNew ||
        showRatingPrompt || showRecordAudioRationale || showOverlayRationale ||
        showUsageStatsRationale || showBatteryOptimizationRationale || showUpdateCheckerDialog

    // Predictive Back navigation handler (Android 14-17+)
    BackHandler(enabled = anyOverlayOpen) {
        when {
            showUpdateCheckerDialog -> showUpdateCheckerDialog = false
            showTaskerDialog -> showTaskerDialog = false
            showCrashLogsDialog -> showCrashLogsDialog = false
            showBackgroundThemesSheet -> showBackgroundThemesSheet = false
            showSystemToolsSheet -> showSystemToolsSheet = false
            showUsageStatsRationale -> showUsageStatsRationale = false
            showBatteryOptimizationRationale -> showBatteryOptimizationRationale = false
            showPowerModesSheet -> showPowerModesSheet = false
            showCarModeSheet -> showCarModeSheet = false
            showEcosystemSyncSheet -> showEcosystemSyncSheet = false
            showAudiogramSheet -> showAudiogramSheet = false
            showMicCalibrationSheet -> showMicCalibrationSheet = false
            showDiagnosticSheet -> showDiagnosticSheet = false
            showRecordAudioRationale -> showRecordAudioRationale = false
            showOverlayRationale -> showOverlayRationale = false
            showSubmitCommunityDialog -> showSubmitCommunityDialog = false
            showSaveDialog -> showSaveDialog = false
            editTarget != null -> editTarget = null
            deleteConfirmTarget != null -> deleteConfirmTarget = null
            shareTarget != null -> shareTarget = null
            showImportEqProDialog -> showImportEqProDialog = false
            showPasteAutoEqDialog -> showPasteAutoEqDialog = false
            showOemBatteryGuide -> showOemBatteryGuide = false
            showQuickGuide -> showQuickGuide = false
            showSpotlightGuide -> {
                app.engagementPrefs.markSpotlightGuideSeen()
                showSpotlightGuide = false
                activeTab = StudioTab.EQ
            }
            showRatingPrompt -> {
                app.engagementPrefs.snoozeRatingPrompt()
                showRatingPrompt = false
            }
            showWhatsNew -> {
                app.engagementPrefs.markWhatsNewSeen()
                showWhatsNew = false
            }
            showOnboarding -> {
                showOnboarding = false
                if (!state.config.hasCompletedOnboarding) viewModel.completeOnboarding()
            }
            showPresetSheet -> showPresetSheet = false
            showAutoEqSheet -> showAutoEqSheet = false
            showBluetoothSheet -> showBluetoothSheet = false
            showPerAppSheet -> showPerAppSheet = false
            showSleepTimerSheet -> showSleepTimerSheet = false
            showEdgeCustomizerSheet -> showEdgeCustomizerSheet = false
            showPrivacySheet -> showPrivacySheet = false
        }
    }

    LaunchedEffect(showLaunchLoader) {
        if (!showLaunchLoader && !checkedSpotlightFirstOpen) {
            checkedSpotlightFirstOpen = true
            if (app.engagementPrefs.shouldShowSpotlightGuideOnFirstOpen()) {
                activeTab = StudioTab.EQ
                mainScrollState.scrollTo(0)
                showSpotlightGuide = true
            }
        }
    }

    LaunchedEffect(state.config.hasCompletedOnboarding, showSpotlightGuide) {
        if (autoOpenedOnboarding) showOnboarding = false
        if (state.config.hasCompletedOnboarding && !showSpotlightGuide) {
            if (!checkedWhatsNew) {
                checkedWhatsNew = true
                if (app.engagementPrefs.shouldShowWhatsNewForUpdate3()) {
                    showWhatsNew = true
                }
            }
            if (!checkedRatingPrompt && !showWhatsNew) {
                checkedRatingPrompt = true
                if (app.engagementPrefs.shouldShowRatingPrompt(onboardingCompleted = true)) {
                    showRatingPrompt = true
                }
            }
        }
    }

    LaunchedEffect(bannerMessage) {
        if (!bannerMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(bannerMessage)
            viewModel.clearBannerMessage()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(tokens.bgTop, tokens.bgBottom)))
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!isLiveMicMode) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(tokens.cardSurface)
                    ) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = tokens.borderSubtle
                        )
                        NavigationBar(
                            containerColor = tokens.cardSurface,
                            contentColor = tokens.textPrimary,
                            tonalElevation = 0.dp,
                            modifier = Modifier
                                .navigationBarsPadding()
                                .testTag("studio_bottom_nav_bar")
                        ) {
                            StudioTab.entries.forEach { tab ->
                                val selected = activeTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        viewModel.playUiTap(view)
                                        activeTab = tab
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = tab.icon,
                                            contentDescription = tab.label,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = tab.label,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 10.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            ),
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = tokens.accentPrimary,
                                        selectedTextColor = tokens.accentPrimary,
                                        unselectedIconColor = tokens.textMuted,
                                        unselectedTextColor = tokens.textMuted,
                                        indicatorColor = tokens.accentPrimary.copy(alpha = 0.14f)
                                    ),
                                    modifier = Modifier.testTag(tab.testTagId)
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .imePadding()
                    .padding(PaddingValues(bottom = innerPadding.calculateBottomPadding()))
                    .verticalScroll(mainScrollState)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                var isMediaMuted by remember { mutableStateOf(viewModel.isMediaStreamMuted()) }
                HeaderBar(
                    dspEnabled = state.config.dspEnabled,
                    engineRuntimeState = state.engineRuntimeState,
                    isSimpleMode = state.config.isSimpleMode,
                    isCallActive = state.isCallActive && state.config.callClarityEnabled,
                    karaokeActive = state.config.dspEnabled && state.config.karaokeVocalRemoverEnabled,
                    smartAutoEnabled = state.config.autoGenrePresetMode,
                    aiAdaptiveEnabled = state.config.aiAdaptivePresetMode,
                    adaptiveModeLabel = state.adaptiveModeLabel,
                    uiSoundsEnabled = !isMediaMuted,
                    outputProfile = state.connectedOutput.profile,
                    outputDeviceName = state.connectedOutput.deviceName,
                    onToggleSimpleMode = { simple ->
                        viewModel.playUiTap(view)
                        viewModel.setSimpleMode(simple)
                    },
                    onOpenOutputSwitcher = {
                        viewModel.playUiTap(view)
                        viewModel.refreshPairedBluetoothDevices(context)
                        showBluetoothSheet = true
                    },
                    onOpenSystemTools = {
                        viewModel.playUiTap(view)
                        showSystemToolsSheet = true
                    },
                    onToggleUiSounds = {
                        isMediaMuted = viewModel.toggleMediaMute()
                        if (!isMediaMuted) viewModel.playUiTap(view)
                    },
                    onOpenPrivacySheet = {
                        viewModel.playUiTap(view)
                        showPrivacySheet = true
                    },
                    onToggleSmartAuto = {
                        viewModel.playUiTap(view)
                        if (it && !state.permissions.hasRecordAudio) {
                            showRecordAudioRationale = true
                        }
                        viewModel.setAutoGenrePresetMode(it)
                    },
                    onToggleAiAdaptive = {
                        viewModel.playUiTap(view)
                        if (it && !state.permissions.hasRecordAudio) {
                            showRecordAudioRationale = true
                        }
                        viewModel.setAiAdaptivePresetMode(it)
                    },
                    onToggleDsp = {
                        viewModel.playUiTap(view)
                        viewModel.setDspEnabled(!state.config.dspEnabled)
                    },
                    onRegisterSpotlightTarget = { target, rect ->
                        spotlightBounds[target] = rect
                    }
                )

                DualModeSwitcherBar(
                    activeMode = state.config.appOperatingMode,
                    isLiveMicOnAir = liveMicRuntime.isOnAir,
                    onSelectMode = { mode ->
                        viewModel.playUiTap(view)
                        viewModel.setAppOperatingMode(mode)
                    }
                )

                pendingBannerUpdate?.let { updateInfo ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("in_app_update_banner"),
                        shape = RoundedCornerShape(16.dp),
                        color = tokens.accentPrimary.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.update_banner_available, updateInfo.latestVersion),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    viewModel.playUiTap(view)
                                    showUpdateCheckerDialog = true
                                },
                                modifier = Modifier
                                    .padding(horizontal = 6.dp)
                                    .testTag("in_app_update_banner_view_btn"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = tokens.accentPrimary,
                                    contentColor = if (tokens.isLight) Color.White else Color.Black
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.update_banner_action),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            IconButton(
                                onClick = { viewModel.dismissUpdateBanner() },
                                modifier = Modifier.testTag("in_app_update_banner_dismiss_btn")
                            ) {
                                Icon(
                                    imageVector = AppIcons.Close,
                                    contentDescription = "Dismiss update banner",
                                    tint = tokens.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                if (isLiveMicMode) {
                    ProLiveMicConsole(
                        state = state,
                        runtime = liveMicRuntime,
                        meters = broadcastTelemetry.first,
                        signalChain = broadcastTelemetry.second,
                        visualizerFrameFlow = viewModel.visualizerFrame,
                        context = context,
                        viewModel = viewModel,
                        view = view,
                        isSimpleMode = state.config.isSimpleMode,
                        onRequestRecordAudioRationale = { showRecordAudioRationale = true }
                    )
                } else {
                    if (activeTab == StudioTab.EQ && state.dolbyStatus.isDetected && !state.config.dolbyAlertDismissed) {
                        DolbyConflictCard(
                            label = state.dolbyStatus.label,
                            details = state.dolbyStatus.details,
                            onOpenDolbySettings = { DolbyConflictDetector.launchDolbyOrSoundSettings(context) },
                            onDismiss = { viewModel.dismissDolbyAlert() }
                        )
                    }

                    when (activeTab) {
                    StudioTab.EQ -> {
                        EqTab(
                            state = state,
                            consoleState = studioConsoleState,
                            meters = broadcastTelemetry.first,
                            signalChain = broadcastTelemetry.second,
                            visualizerFrameFlow = viewModel.visualizerFrame,
                            viewModel = viewModel,
                            view = view,
                            isSimpleMode = state.config.isSimpleMode,
                            onSwitchToProMode = {
                                viewModel.playUiTap(view)
                                viewModel.setSimpleMode(false)
                            },
                            onRequestRecordAudioRationale = { showRecordAudioRationale = true },
                            onRegisterSpotlightTarget = { target, rect ->
                                spotlightBounds[target] = rect
                            }
                        )
                    }

                    StudioTab.FX_SPATIAL -> {
                        FxSpatialTab(
                            state = state,
                            spatialFx = studioSpatialFx,
                            context = context,
                            viewModel = viewModel,
                            view = view,
                            isSimpleMode = state.config.isSimpleMode,
                            onSwitchToProMode = {
                                viewModel.playUiTap(view)
                                viewModel.setSimpleMode(false)
                            },
                            onOpenAutoEqSheet = { showAutoEqSheet = true },
                            onOpenWhatsNew = { showWhatsNew = true },
                            onLaunchInAppReview = onLaunchInAppReview,
                            onReplayOnboarding = { showOnboarding = true },
                            onRequestPhoneStatePermission = onRequestPhoneStatePermission,
                            onRequestBatteryWhitelistRationale = { showBatteryOptimizationRationale = true },
                            onOpenOemBatteryGuide = { showOemBatteryGuide = true },
                            onOpenBluetoothRules = {
                                viewModel.refreshPairedBluetoothDevices(context)
                                showBluetoothSheet = true
                            },
                            onOpenPerAppRules = {
                                viewModel.loadInstalledAppsAsync(context)
                                showPerAppSheet = true
                            },
                            onCheckForUpdates = {
                                showUpdateCheckerDialog = true
                                viewModel.checkForAppUpdates()
                            },
                            onOpenDiagnosticSuite = { showDiagnosticSheet = true }
                        )
                    }

                    StudioTab.PRESETS_AUTOEQ -> {
                        PresetsAutoEqTab(
                            state = state,
                            targetCurveMorphValue = targetCurveMorphValue,
                            context = context,
                            viewModel = viewModel,
                            view = view,
                            isSimpleMode = state.config.isSimpleMode,
                            onSwitchToProMode = {
                                viewModel.playUiTap(view)
                                viewModel.setSimpleMode(false)
                            },
                            onOpenPresetManager = {
                                presetSheetInitialTab = PresetCategoryTab.ALL
                                showPresetSheet = true
                            },
                            onOpenCommunityHub = {
                                presetSheetInitialTab = PresetCategoryTab.COMMUNITY
                                showPresetSheet = true
                            },
                            onOpenAutoEqCatalog = { showAutoEqSheet = true },
                            onOpenBluetoothSheet = {
                                viewModel.refreshPairedBluetoothDevices(context)
                                showBluetoothSheet = true
                            },
                            onOpenSavePresetDialog = { showSaveDialog = true },
                            onShareActivePreset = { preset -> shareTarget = preset },
                            onImportEqProDialog = { showImportEqProDialog = true },
                            onPickAutoEqTxt = onPickAutoEqTxt,
                            onOpenAudiogramSheet = { showAudiogramSheet = true },
                            onOpenMicCalibrationSheet = { showMicCalibrationSheet = true },
                            onRegisterSpotlightTarget = { target, rect ->
                                spotlightBounds[target] = rect
                            }
                        )
                    }

                    StudioTab.VISUALS_AUTO -> {
                        VisualsAutoTab(
                            state = state,
                            context = context,
                            viewModel = viewModel,
                            view = view,
                            isSimpleMode = state.config.isSimpleMode,
                            onSwitchToProMode = {
                                viewModel.playUiTap(view)
                                viewModel.setSimpleMode(false)
                            },
                            onRequestRecordAudioRationale = { showRecordAudioRationale = true },
                            onRequestOverlayRationale = {
                                overlayRationaleForMiniPill = false
                                showOverlayRationale = true
                            },
                            onOpenEdgeCustomizerSheet = { showEdgeCustomizerSheet = true },
                            onOpenSleepTimerSheet = { showSleepTimerSheet = true },
                            onOpenAutoEqSheet = { showAutoEqSheet = true },
                            onOpenWhatsNew = { showWhatsNew = true },
                            onLaunchInAppReview = onLaunchInAppReview,
                            onReplayOnboarding = { showOnboarding = true },
                            onRequestPhoneStatePermission = onRequestPhoneStatePermission,
                            onRequestBatteryWhitelistRationale = { showBatteryOptimizationRationale = true },
                            onOpenOemBatteryGuide = { showOemBatteryGuide = true },
                            onOpenBluetoothRules = {
                                viewModel.refreshPairedBluetoothDevices(context)
                                showBluetoothSheet = true
                            },
                            onOpenPerAppRules = {
                                viewModel.loadInstalledAppsAsync(context)
                                showPerAppSheet = true
                            },
                            onCheckForUpdates = {
                                showUpdateCheckerDialog = true
                                viewModel.checkForAppUpdates()
                            },
                            onOpenDiagnosticSheet = { showDiagnosticSheet = true },
                            onOpenPowerModesSheet = { showPowerModesSheet = true },
                            onOpenCarModeSheet = { showCarModeSheet = true },
                            onOpenEcosystemSyncSheet = { showEcosystemSyncSheet = true },
                            onRegisterSpotlightTarget = { target, rect ->
                                spotlightBounds[target] = rect
                            }
                        )
                    }
                }
                }

                Spacer(
                    modifier = Modifier
                        .height(12.dp)
                        .let { if (isLiveMicMode) it.navigationBarsPadding() else it }
                )
            }
        }

        val edgeGlowActive = state.config.edgeLightingEnabled && (
            (isLiveMicMode && liveMicRuntime.isOnAir) ||
                (!isLiveMicMode && state.config.dspEnabled && state.isAudioActuallyPlaying)
            )
        if (edgeGlowActive) {
            InAppEdgeGlowOverlay(
                config = state.config,
                frameFlow = viewModel.visualizerFrame,
                isAudioActuallyPlaying = if (isLiveMicMode) liveMicRuntime.isOnAir else state.isAudioActuallyPlaying
            )
        }

        if (showSpotlightGuide && !showLaunchLoader) {
            SpotlightGuideOverlay(
                targetBounds = spotlightBounds,
                onStepChanged = { _, target ->
                    activeTab = when (target) {
                        SpotlightTarget.OUTPUT_PRESETS_STRIP -> StudioTab.PRESETS_AUTOEQ
                        SpotlightTarget.VISUALS_EDGE_GLOW -> StudioTab.VISUALS_AUTO
                        else -> StudioTab.EQ
                    }
                    coroutineScope.launch { mainScrollState.scrollTo(0) }
                },
                onFinish = {
                    viewModel.playUiTap(view)
                    app.engagementPrefs.markSpotlightGuideSeen()
                    showSpotlightGuide = false
                    activeTab = StudioTab.EQ
                    coroutineScope.launch { mainScrollState.scrollTo(0) }
                }
            )
        }

        AnimatedVisibility(
            visible = showLaunchLoader,
            exit = fadeOut(animationSpec = tween(durationMillis = 220))
        ) {
            LaunchLoadingOverlay()
        }
    }

    if (showPresetSheet) {
        PresetManagerSheet(
            allPresets = state.allPresets,
            activePresetId = state.config.activePresetId,
            activeAutoEqProfileId = state.config.autoEqProfileId,
            favoritePresetIds = state.config.favoritePresetIds,
            communityPresets = communityPresets,
            communityIsOnline = communityIsOnline,
            initialTab = presetSheetInitialTab,
            onDismiss = { showPresetSheet = false },
            onSelectPreset = { viewModel.selectPreset(it) },
            onToggleFavorite = { viewModel.toggleFavoritePreset(it) },
            onSelectAutoEqProfile = { viewModel.setAutoEqProfile(it) },
            onImportAutoEqAsPreset = { profile -> viewModel.importAutoEqProfileAsPreset(profile) },
            onRefreshCommunity = { viewModel.loadCommunityPresets(forceRefresh = true) },
            onToggleCommunityUpvote = { id -> viewModel.toggleCommunityUpvote(id) },
            onApplyAndSaveCommunityPreset = { item -> viewModel.applyAndSaveCommunityPreset(item) },
            onOpenSubmitCommunityDialog = {
                showPresetSheet = false
                showSubmitCommunityDialog = true
            },
            onOpenSaveNewDialog = { showSaveDialog = true },
            onEditCustomPreset = { preset -> editTarget = preset },
            onDuplicatePreset = { id -> viewModel.duplicatePreset(id) },
            onRequestDeletePreset = { preset -> deleteConfirmTarget = preset },
            onSharePreset = { preset -> shareTarget = preset },
            onOpenImportEqProDialog = {
                showPresetSheet = false
                showImportEqProDialog = true
            },
            onPickAutoEqFile = {
                showPresetSheet = false
                onPickAutoEqTxt()
            },
            onOpenPasteAutoEqDialog = {
                showPresetSheet = false
                showPasteAutoEqDialog = true
            },
            onExportBackupJson = {
                showPresetSheet = false
                onCreateBackupJson()
            },
            onShareBackupJson = {
                showPresetSheet = false
                viewModel.shareFullBackupFile(context)
            },
            onImportBackupJson = {
                showPresetSheet = false
                onOpenBackupJson()
            },
            onCopyGraphicEqString = { viewModel.exportActiveGraphicEqText() }
        )
    }

    if (showSleepTimerSheet) {
        SleepTimerSheet(
            sleepTimerState = state.sleepTimerState,
            quickTileTapMode = state.config.quickTileTapMode,
            onStartTimerMinutes = { mins -> viewModel.startSleepTimerMinutes(mins) },
            onExtendTimerMinutes = { extra -> viewModel.extendSleepTimerMinutes(extra) },
            onCancelTimer = { viewModel.cancelSleepTimer() },
            onQuickTileModeChange = { mode -> viewModel.setQuickTileTapMode(mode) },
            onDismiss = { showSleepTimerSheet = false }
        )
    }

    if (showAutoEqSheet) {
        AutoEqCatalogSheet(
            activeProfileId = state.config.autoEqProfileId,
            onDismiss = { showAutoEqSheet = false },
            onSelectProfile = { viewModel.setAutoEqProfile(it) },
            onImportAsPreset = { profile -> viewModel.importAutoEqProfileAsPreset(profile) }
        )
    }

    if (showBluetoothSheet) {
        BluetoothAutoPresetSheet(
            enabled = state.config.bluetoothAutoPresetEnabled,
            hasBluetoothPermission = state.permissions.hasBluetoothConnect,
            pairedDevices = state.pairedBluetoothDevices,
            bindings = state.config.bluetoothBindings,
            allPresets = state.allPresets,
            activeBoundKey = state.config.activeBoundBluetoothKey,
            onToggleEnabled = { viewModel.setBluetoothAutoPresetEnabled(it) },
            onRequestBluetoothPermission = onRequestBluetoothPermission,
            onRefreshDevices = { viewModel.refreshPairedBluetoothDevices(context) },
            onSaveBinding = { addr, name, presetId, aeId ->
                viewModel.saveBluetoothBinding(addr, name, presetId, aeId)
            },
            onDeleteBinding = { key -> viewModel.deleteBluetoothBinding(key) },
            onDismiss = { showBluetoothSheet = false }
        )
    }

    if (showPerAppSheet) {
        PerAppEqSheet(
            enabled = state.config.perAppEqEnabled,
            hasUsageStatsPermission = state.permissions.hasUsageStats,
            installedApps = state.installedApps,
            bindings = state.config.perAppProfiles,
            activeOverride = state.activePerAppOverride,
            allPresets = state.allPresets,
            onToggleEnabled = { viewModel.setPerAppEqEnabled(it) },
            onOpenUsageAccessSettings = { showUsageStatsRationale = true },
            onSaveAppProfile = { pkg, appName, presetId ->
                viewModel.savePerAppProfile(pkg, appName, presetId)
            },
            onDeleteAppProfile = { pkg -> viewModel.deletePerAppProfile(pkg) },
            onDismiss = { showPerAppSheet = false }
        )
    }

    if (showOemBatteryGuide) {
        OemBatteryExemptionDialog(
            isBatteryUnrestricted = state.permissions.isBatteryUnrestricted,
            onRequestDirectExemption = {
                showOemBatteryGuide = false
                showBatteryOptimizationRationale = true
            },
            onOpenAppSettings = { viewModel.openAppDetailsSettings(context) },
            onDismiss = { showOemBatteryGuide = false }
        )
    }

    state.pendingUnsafeVolumeBoostDb?.let { pendingDb ->
        VolumeBoostSafetyWarningDialog(
            targetDb = pendingDb,
            onConfirm = { viewModel.confirmUnsafeVolumeBoost() },
            onCancel = { viewModel.dismissUnsafeVolumeBoost() }
        )
    }

    if (showSaveDialog) {
        val baseName = state.activePreset?.name
            ?.substringBefore(" (")
            ?.let { "$it Custom" }
            ?: "Custom Studio Curve"
        CreateCustomPresetDialog(
            initialName = baseName,
            currentConfig = state.config,
            onDismiss = { showSaveDialog = false },
            onConfirmCreate = { name, subtitle, pinAsFavorite ->
                viewModel.saveCustomPresetFull(name, subtitle, pinAsFavorite)
            }
        )
    }

    editTarget?.let { target ->
        EditCustomPresetDialog(
            preset = target,
            isCurrentlyActivePreset = target.id == state.config.activePresetId,
            isLiveCurveModified = state.config.isModifiedFromPreset,
            isPinnedFavorite = target.id in state.config.favoritePresetIds,
            currentConfig = state.config,
            onDismiss = { editTarget = null },
            onConfirmEdit = { newName, newSubtitle, overwrite, pinFav, preamp, bass, virt ->
                viewModel.updateCustomPresetFull(
                    presetId = target.id,
                    newName = newName,
                    newSubtitle = newSubtitle,
                    overwriteWithCurrentDspState = overwrite,
                    pinAsFavorite = pinFav,
                    preampDb = preamp,
                    bassBoostPercent = bass,
                    virtualizerPercent = virt
                )
            }
        )
    }

    deleteConfirmTarget?.let { target ->
        DeletePresetConfirmDialog(
            preset = target,
            onDismiss = { deleteConfirmTarget = null },
            onConfirmDelete = { viewModel.deletePreset(target.id) }
        )
    }

    shareTarget?.let { target ->
        SharePresetDialog(
            preset = target,
            onShareEqProFile = { p -> viewModel.sharePresetAsEqProFile(context, p) },
            onShareDeepLinkText = { p -> viewModel.sharePresetAsDeepLinkText(context, p) },
            onCopiedCode = { viewModel.showBanner("Copied shareable eqpro:// preset link") },
            onDismiss = { shareTarget = null }
        )
    }

    if (showImportEqProDialog) {
        ImportEqProOrCodeDialog(
            onPickEqProFile = onPickEqProFile,
            onImportCodeOrJson = { raw -> viewModel.importEqProOrCodeFromText(raw) },
            onDismiss = { showImportEqProDialog = false }
        )
    }

    if (showPasteAutoEqDialog) {
        PasteAutoEqDialog(
            onDismiss = { showPasteAutoEqDialog = false },
            onImport = { name, raw -> viewModel.importAutoEqFromText(raw, name) }
        )
    }

    if (showEdgeCustomizerSheet) {
        EdgeGlowCustomizerSheet(
            config = state.config,
            canDrawOverlays = state.permissions.canDrawOverlays,
            onDismiss = { showEdgeCustomizerSheet = false },
            onToggleOverlayOverOtherApps = { enabled ->
                if (enabled && !state.permissions.canDrawOverlays) {
                    showEdgeCustomizerSheet = false
                    showOverlayRationale = true
                } else {
                    viewModel.setEdgeOverlayOverOtherApps(context, enabled)
                }
            },
            onTriggerModeChange = { viewModel.setEdgeTriggerMode(it) },
            onColorThemeChange = { viewModel.setEdgeColorTheme(it) },
            onCustomStop1Change = { viewModel.setEdgeCustomColorArgb(it) },
            onCustomStop2Change = { viewModel.setEdgeCustomStop2Argb(it) },
            onCustomStop3Change = { viewModel.setEdgeCustomStop3Argb(it) },
            onUseThreeStopsChange = { viewModel.setEdgeUseThreeStops(it) },
            onBassColorChange = { viewModel.setEdgeBassColorArgb(it) },
            onVocalColorChange = { viewModel.setEdgeVocalColorArgb(it) },
            onThicknessChange = { viewModel.setEdgeThicknessDp(it) },
            onCornerRadiusChange = { viewModel.setEdgeCornerRadiusDp(it) },
            onGlowBlurChange = { viewModel.setEdgeGlowBlurDp(it) },
            onOpacityChange = { viewModel.setEdgeOpacity(it) },
            onPulseSensitivityChange = { viewModel.setEdgePulseSensitivity(it) },
            onSpeedChange = { viewModel.setEdgeSpeed(it) },
            onUiTap = { viewModel.playUiTap(it) }
        )
    }

    if (showPrivacySheet) {
        PrivacyAndSecuritySheet(
            integrityReport = state.integrityReport,
            callClarityEnabled = state.config.callClarityEnabled,
            isCallActive = state.isCallActive,
            onToggleCallClarity = {
                viewModel.playUiTap(view)
                viewModel.setCallClarityEnabled(it)
            },
            onDismiss = { showPrivacySheet = false }
        )
    }

    if (showQuickGuide) {
        QuickGuideDialog(
            onGotIt = {
                viewModel.playUiTap(view)
                showQuickGuide = false
                if (!state.config.hasCompletedOnboarding) {
                    viewModel.completeOnboarding()
                }
            }
        )
    }

    if (showOnboarding) {
        AnimatedOnboardingDialog(
            activePresetId = state.config.activePresetId,
            isPreviewPlaying = state.isPreviewPlaying,
            hasRecordAudioPermission = state.permissions.hasRecordAudio,
            hasPostNotificationsPermission = state.permissions.hasPostNotifications,
            hasBluetoothPermission = state.permissions.hasBluetoothConnect,
            onSelectLiveTestPreset = { presetId ->
                viewModel.playUiTap(view)
                viewModel.selectPreset(presetId)
                if (!state.isPreviewPlaying) {
                    viewModel.triggerPresetPreview()
                }
            },
            onTogglePreviewSound = {
                viewModel.playUiTap(view)
                if (state.isPreviewPlaying) viewModel.stopPresetPreview() else viewModel.triggerPresetPreview()
            },
            onRequestRecordAudioPermission = onRequestRecordAudioPermission,
            onRequestPostNotificationsPermission = onRequestPostNotificationsPermission,
            onRequestBluetoothPermission = onRequestBluetoothPermission,
            onComplete = {
                viewModel.playUiTap(view)
                viewModel.stopPresetPreview()
                showOnboarding = false
                if (!state.config.hasCompletedOnboarding) {
                    viewModel.completeOnboarding()
                }
                if (app.engagementPrefs.shouldShowWhatsNewForUpdate3()) {
                    checkedWhatsNew = true
                    showWhatsNew = true
                }
            }
        )
    }

    if (showWhatsNew) {
        WhatsNewUpdate3Sheet(
            onDismiss = {
                viewModel.playUiTap(view)
                app.engagementPrefs.markWhatsNewSeen()
                showWhatsNew = false
            }
        )
    }

    if (showRatingPrompt) {
        DelayedRatingPromptDialog(
            onRateNow = {
                showRatingPrompt = false
                onLaunchInAppReview()
            },
            onRemindLater = {
                app.engagementPrefs.snoozeRatingPrompt()
                showRatingPrompt = false
            },
            onNoThanks = {
                app.engagementPrefs.markRatingCompletedOrDismissed()
                showRatingPrompt = false
            }
        )
    }

    if (showSubmitCommunityDialog) {
        SubmitCommunityPresetDialog(
            defaultName = state.activePreset?.name ?: "My Studio Curve",
            onDismiss = { showSubmitCommunityDialog = false },
            onSubmit = { name, author ->
                viewModel.submitCurrentPresetToCommunity(context, name, author)
            }
        )
    }

    if (showRecordAudioRationale) {
        RecordAudioRationaleDialog(
            onDismiss = { showRecordAudioRationale = false },
            onConfirmAllow = {
                showRecordAudioRationale = false
                onRequestRecordAudioPermission()
            }
        )
    }

    if (showOverlayRationale) {
        OverlayPermissionRationaleDialog(
            featureTitle = if (overlayRationaleForMiniPill) {
                "Optional Floating Mini EQ Pill"
            } else {
                "Outside-App Edge Lighting Overlay"
            },
            featureDescription = if (overlayRationaleForMiniPill) {
                "Granting optional 'Display over other apps' allows Equiliser Pro to show a compact draggable Mini EQ Pill while using Spotify, YouTube, or games."
            } else {
                "Granting optional 'Display over other apps' allows Equiliser Pro to render non-touch-blocking 4-sided glow borders while using Spotify, YouTube, or other music apps."
            },
            onDismiss = { showOverlayRationale = false },
            onOpenSettings = {
                showOverlayRationale = false
                if (overlayRationaleForMiniPill) {
                    viewModel.openOverlayPermissionSettings(context)
                } else {
                    viewModel.setEdgeOverlayOverOtherApps(context, true)
                }
            }
        )
    }

    if (showUsageStatsRationale) {
        UsageStatsRationaleDialog(
            onDismiss = { showUsageStatsRationale = false },
            onOpenSettings = {
                showUsageStatsRationale = false
                viewModel.openUsageAccessSettings(context)
            }
        )
    }

    if (showBatteryOptimizationRationale) {
        BatteryOptimizationRationaleDialog(
            onDismiss = { showBatteryOptimizationRationale = false },
            onOpenSettings = {
                showBatteryOptimizationRationale = false
                viewModel.requestBatteryOptimizationWhitelist(context)
            }
        )
    }

    if (showUpdateCheckerDialog) {
        UpdateCheckerDialog(
            updateState = updateCheckState,
            downloadState = updateDownloadState,
            verificationResult = apkVerificationResult,
            onCheckAgain = { viewModel.checkForAppUpdates() },
            onStartDownload = { info -> viewModel.startInAppUpdateDownload(info) },
            onCancelDownload = { viewModel.cancelInAppUpdateDownload() },
            onInstallReadyUpdate = { viewModel.installReadyUpdate(context) },
            onOpenUnknownSourcesSettings = { viewModel.openUnknownSourcesSettings(context) },
            onOpenReleasePage = { url -> viewModel.openTrustedReleaseInBrowser(context, url) },
            onPickApkToVerify = {
                pickApkForShaLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
            },
            onCopiedSha256 = { viewModel.showBanner("Copied official SHA-256 checksum") },
            onDismiss = {
                showUpdateCheckerDialog = false
                viewModel.clearApkVerification()
            }
        )
    }

    if (showAudiogramSheet) {
        val audiogramState by viewModel.audiogramState.collectAsStateWithLifecycle()
        val hearingProfile by viewModel.activeHearingProfile.collectAsStateWithLifecycle()
        AudiogramWizardSheet(
            state = audiogramState,
            hearingProfile = hearingProfile,
            onStart = { viewModel.startAudiogramTest() },
            onStop = { viewModel.stopAudiogramTest() },
            onAdjustLevel = { viewModel.adjustAudiogramLevel(it) },
            onSetLevel = { viewModel.setAudiogramLevel(it) },
            onReplayTone = { viewModel.replayAudiogramTone() },
            onConfirmStep = { viewModel.confirmAudiogramStep() },
            onToggleProfileEnabled = { viewModel.setHearingProfileEnabled(it) },
            onDismiss = { showAudiogramSheet = false }
        )
    }

    if (showMicCalibrationSheet) {
        val micState by viewModel.micCalibrationState.collectAsStateWithLifecycle()
        MicCalibrationSheet(
            state = micState,
            onSelectMode = { viewModel.selectMicCalibrationMode(it) },
            onStartSweep = { viewModel.startMicCalibrationSweep() },
            onCancelSweep = { viewModel.cancelMicCalibrationSweep() },
            onApplyCorrectivePeq = { viewModel.applyMicCalibrationPeq() },
            onDismiss = { showMicCalibrationSheet = false }
        )
    }

    if (showDiagnosticSheet) {
        val diagState by viewModel.diagnosticState.collectAsStateWithLifecycle()
        DiagnosticTesterSheet(
            state = diagState,
            onStartSweep = { viewModel.startDiagnosticSweep() },
            onStartPhaseCheck = { viewModel.startDiagnosticPhaseCheck(it) },
            onStartBassRattle = { viewModel.startDiagnosticBassRattle(it) },
            onStartNoise = { viewModel.startDiagnosticNoise(it) },
            onStop = { viewModel.stopDiagnostic() },
            onDismiss = { showDiagnosticSheet = false }
        )
    }

    if (showPowerModesSheet) {
        val earHealth by viewModel.earHealthState.collectAsStateWithLifecycle()
        val ambientState by viewModel.ambientMixerState.collectAsStateWithLifecycle()
        com.equiliser.dsp.ui.components.DailyPowerModesSheet(
            gamingFpsMode = state.config.gamingFpsMode,
            bikeMode = state.config.bikeMode,
            ambientMixer = ambientState,
            earHealth = earHealth,
            floatingMiniPillEnabled = state.config.floatingMiniPillEnabled,
            canDrawOverlays = state.permissions.canDrawOverlays,
            externalAutomationEnabled = state.config.externalAutomationEnabled,
            activePresetName = state.activePreset?.name ?: "Studio Reference",
            onUpdateGamingFps = { en, prof, boost, lim, th ->
                viewModel.setGamingFpsMode(en, prof, boost, lim, th)
            },
            onUpdateBikeMode = { en, hpfHz, awareness, vocalDb ->
                viewModel.setBikeMode(en, hpfHz, awareness, vocalDb)
            },
            onUpdateAmbientMixer = { en, master, rain, brown, vinyl, syncSleep ->
                viewModel.setAmbientMixer(en, master, rain, brown, vinyl, syncSleep)
            },
            onSetEarHealthLock = { en, cap -> viewModel.setEarHealthMaxDbLock(en, cap) },
            onResetEarHealthToday = { viewModel.resetEarHealthToday() },
            onToggleFloatingMiniPill = { en ->
                if (en && !state.permissions.canDrawOverlays) {
                    overlayRationaleForMiniPill = true
                    showOverlayRationale = true
                } else {
                    viewModel.setFloatingMiniPillEnabled(context, en)
                }
            },
            onToggleExternalAutomation = { en -> viewModel.setExternalAutomationEnabled(en) },
            onPinActivePresetShortcut = { viewModel.pinActivePresetHomeShortcut(context) },
            onOpenCarModeSheet = { showCarModeSheet = true },
            onDismiss = { showPowerModesSheet = false }
        )
    }

    if (showCarModeSheet) {
        com.equiliser.dsp.ui.components.CarDrivingModeSheet(
            dspEnabled = state.config.dspEnabled,
            activePresetName = state.activePreset?.name ?: "Studio Reference",
            bassBoostPercent = state.config.bassBoostPercent,
            carMode = state.config.carMode,
            onToggleDsp = { viewModel.setDspEnabled(!state.config.dspEnabled) },
            onPreviousPreset = {
                val list = state.allPresets
                val idx = list.indexOfFirst { it.id == state.config.activePresetId }.coerceAtLeast(0)
                val prev = list[(idx - 1 + list.size) % list.size]
                viewModel.selectPreset(prev.id)
            },
            onNextPreset = {
                val list = state.allPresets
                val idx = list.indexOfFirst { it.id == state.config.activePresetId }.coerceAtLeast(0)
                val next = list[(idx + 1) % list.size]
                viewModel.selectPreset(next.id)
            },
            onAdjustBassDelta = { delta ->
                viewModel.setBassBoostPercent((state.config.bassBoostPercent + delta).coerceIn(0f, 100f))
            },
            onUpdateCarMode = { en, level, autoBt, punch ->
                viewModel.setCarMode(en, level, autoBt, punch)
            },
            onDismiss = { showCarModeSheet = false }
        )
    }

    if (showEcosystemSyncSheet) {
        val lanState by viewModel.lanStudioState.collectAsStateWithLifecycle()
        val watchPartyState by viewModel.watchPartyState.collectAsStateWithLifecycle()
        val cloudSyncState by viewModel.cloudSyncState.collectAsStateWithLifecycle()
        val communityUrl by viewModel.communityBackendEndpoint.collectAsStateWithLifecycle()
        val communityPending by viewModel.communityPendingSyncCount.collectAsStateWithLifecycle()
        com.equiliser.dsp.ui.components.EcosystemSyncSheet(
            lanState = lanState,
            watchPartyState = watchPartyState,
            cloudSyncState = cloudSyncState,
            communityBackendUrl = communityUrl,
            communityPendingCount = communityPending,
            onStartLanServer = { viewModel.startLanStudioServer() },
            onStopLanServer = { viewModel.stopLanStudioServer() },
            onStartLanDiscovery = { viewModel.startLanPeerDiscovery() },
            onStopLanDiscovery = { viewModel.stopLanPeerDiscovery() },
            onConnectLanPeer = { host, port, pin -> viewModel.connectLanRemotePeer(host, port, pin) },
            onDisconnectLanPeer = { viewModel.disconnectLanRemotePeer() },
            onPushWifiBackup = { viewModel.pushWifiBackupToLanPeer() },
            onPullWifiBackup = { viewModel.requestWifiBackupFromLanPeer() },
            onStartWatchPartyHost = { ip -> viewModel.startWatchPartyHost(ip) },
            onStartWatchPartySystemCapture = { ip ->
                pendingWatchPartyPeerIp = ip
                val mpMgr = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as? android.media.projection.MediaProjectionManager
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && mpMgr != null) {
                    watchPartyProjectionLauncher.launch(mpMgr.createScreenCaptureIntent())
                } else {
                    viewModel.showBanner("System Audio Capture requires Android 10+; starting Test Tone (220 Hz)")
                    viewModel.startWatchPartyHost(ip)
                }
            },
            onJoinWatchPartyGuest = { viewModel.joinWatchPartyGuest() },
            onStopWatchParty = { viewModel.stopWatchParty() },
            onSelectCloudBackend = { backend -> viewModel.selectCloudSyncBackend(backend) },
            onSaveCloudCredentials = { token, url -> viewModel.configureCloudSyncCredentials(token, url) },
            onClearCloudCredentials = { viewModel.clearCloudSyncCredentials() },
            onPushCloudBackup = { pass -> viewModel.pushEncryptedCloudBackup(pass) },
            onPullCloudBackup = { pass -> viewModel.pullEncryptedCloudBackup(pass) },
            onConfigureCommunityBackend = { url, token -> viewModel.configureLiveCommunityBackend(url, token) },
            onFlushCommunityQueue = { viewModel.syncCommunityPendingActions() },
            onDismiss = { showEcosystemSyncSheet = false }
        )
    }

    if (showSystemToolsSheet) {
        SystemToolsMenuSheet(
            uiSoundsEnabled = state.config.uiSoundsEnabled,
            onToggleUiSounds = { enabled ->
                viewModel.setUiSoundsEnabled(enabled)
                if (enabled) viewModel.playUiTap(view)
            },
            onOpenUpdateChecker = {
                showUpdateCheckerDialog = true
                viewModel.checkForAppUpdates()
            },
            onOpenTaskerShortcuts = { showTaskerDialog = true },
            onOpenPrivacyCenter = { showPrivacySheet = true },
            onOpenCrashLogs = { showCrashLogsDialog = true },
            onOpenBackgroundThemes = { showBackgroundThemesSheet = true },
            onOpenSpotlightGuide = {
                activeTab = StudioTab.EQ
                coroutineScope.launch { mainScrollState.scrollTo(0) }
                showSpotlightGuide = true
            },
            onDismiss = { showSystemToolsSheet = false }
        )
    }

    if (showTaskerDialog) {
        TaskerAndShortcutsDialog(
            context = context,
            externalAutomationEnabled = state.config.externalAutomationEnabled,
            onToggleExternalAutomation = { enabled -> viewModel.setExternalAutomationEnabled(enabled) },
            onCopiedNotice = { msg -> viewModel.showBanner(msg) },
            onDismiss = { showTaskerDialog = false }
        )
    }

    if (showCrashLogsDialog) {
        CrashLogsDialog(
            context = context,
            logText = remember(showCrashLogsDialog) { viewModel.readLastCrashLogText(context) },
            onClearLogs = {
                viewModel.clearLastCrashLog(context)
                viewModel.showBanner("Local crash logs cleared")
            },
            onCopiedNotice = { msg -> viewModel.showBanner(msg) },
            onDismiss = { showCrashLogsDialog = false }
        )
    }

    if (showBackgroundThemesSheet) {
        BackgroundThemesSheet(
            activeTheme = state.config.backgroundTheme,
            customBgPrimaryArgb = state.config.customBackgroundPrimaryArgb,
            customBgSecondaryArgb = state.config.customBackgroundSecondaryArgb,
            customBgSolidOnly = state.config.customBackgroundSolidOnly,
            customAccentArgb = state.config.customThemeAccentArgb,
            onSelectTheme = { viewModel.setBackgroundTheme(it) },
            onCustomBgPrimaryChange = { viewModel.setCustomBackgroundPrimary(it) },
            onCustomBgSecondaryChange = { viewModel.setCustomBackgroundSecondary(it) },
            onCustomBgSolidOnlyChange = { viewModel.setCustomBackgroundSolidOnly(it) },
            onCustomAccentChange = { viewModel.setCustomThemeAccent(it) },
            onDismiss = { showBackgroundThemesSheet = false }
        )
    }
}

@Composable
private fun InAppEdgeGlowOverlay(
    config: PersistedDspConfig,
    frameFlow: StateFlow<VisualizerFrame>,
    isAudioActuallyPlaying: Boolean
) {
    val frame by frameFlow.collectAsStateWithLifecycle()
    AndroidView(
        factory = { ctx ->
            EdgeLightingOverlayView(ctx).apply {
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        },
        update = { view ->
            view.updateState(config, frame, isAudioActuallyPlaying = isAudioActuallyPlaying)
        },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun HeaderBar(
    dspEnabled: Boolean,
    engineRuntimeState: EngineRuntimeState,
    isSimpleMode: Boolean,
    isCallActive: Boolean,
    karaokeActive: Boolean = false,
    smartAutoEnabled: Boolean,
    aiAdaptiveEnabled: Boolean,
    adaptiveModeLabel: String,
    uiSoundsEnabled: Boolean,
    outputProfile: OutputDeviceProfile,
    outputDeviceName: String,
    onToggleSimpleMode: (Boolean) -> Unit,
    onOpenOutputSwitcher: () -> Unit,
    onOpenSystemTools: () -> Unit,
    onToggleUiSounds: () -> Unit,
    onOpenPrivacySheet: () -> Unit,
    onToggleSmartAuto: (Boolean) -> Unit,
    onToggleAiAdaptive: (Boolean) -> Unit,
    onToggleDsp: () -> Unit,
    onRegisterSpotlightTarget: (SpotlightTarget, Rect) -> Unit = { _, _ -> }
) {
    val tokens = LocalEquiliserTokens.current
    val reducedMotion = rememberReducedMotionEnabled()
    val powerInteraction = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Row 1: Brand + version tag + verified live DSP status pill | circular Power + subtle ? Quick Guide
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            ) {
                Text(
                    text = "Equiliser Pro",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    color = tokens.elevatedSurface,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Text(
                        text = "v${com.equiliser.dsp.BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.5.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = tokens.textSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                when {
                    isCallActive -> Surface(
                        color = tokens.accentSecondary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = stringResource(R.string.status_call_clarity_on),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                            color = tokens.accentSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    karaokeActive -> Surface(
                        color = tokens.accentPrimary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = stringResource(R.string.status_karaoke_on),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                            color = tokens.accentPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    else -> StudioStatusPill(
                        state = if (!dspEnabled) EngineRuntimeState.BYPASSED else engineRuntimeState
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onOpenSystemTools,
                    modifier = Modifier.testTag("header_system_tools_btn")
                ) {
                    Surface(
                        modifier = Modifier.size(36.dp),
                        color = tokens.elevatedSurface,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, tokens.borderSubtle)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = AppIcons.MoreVert,
                                contentDescription = stringResource(R.string.cd_system_tools),
                                tint = tokens.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .onGloballyPositioned { coords ->
                            onRegisterSpotlightTarget(SpotlightTarget.POWER_TOGGLE, coords.boundsInRoot())
                        }
                        .springPressScale(powerInteraction, pressedScale = 0.92f, reducedMotion = reducedMotion)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = powerInteraction,
                            indication = null,
                            onClick = onToggleDsp
                        )
                        .testTag("master_power_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(42.dp),
                        color = if (dspEnabled) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.elevatedSurface,
                        shape = CircleShape,
                        border = BorderStroke(
                            width = 1.5.dp,
                            color = if (dspEnabled) tokens.accentPrimary else tokens.borderSubtle
                        )
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = AppIcons.PowerSettingsNew,
                                contentDescription = stringResource(R.string.cd_toggle_dsp),
                                tint = if (dspEnabled) tokens.accentPrimary else tokens.textMuted,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }
            }
        }

        // Row 2: Horizontal pill bar — Simple|Pro toggle, Output Switcher, AI Status, Volume Guard
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .onGloballyPositioned { coords ->
                    onRegisterSpotlightTarget(SpotlightTarget.AI_SMART_AUTO, coords.boundsInRoot())
                },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.testTag("header_simple_pro_switch"),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Row(
                    modifier = Modifier.padding(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { if (!isSimpleMode) onToggleSimpleMode(true) }
                            .testTag("header_mode_simple_btn"),
                        color = if (isSimpleMode) tokens.accentPrimary else Color.Transparent,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = stringResource(R.string.mode_simple),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (isSimpleMode) {
                                if (tokens.isLight) Color.White else Color.Black
                            } else {
                                tokens.textSecondary
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { if (isSimpleMode) onToggleSimpleMode(false) }
                            .testTag("header_mode_pro_btn"),
                        color = if (!isSimpleMode) tokens.accentSecondary else Color.Transparent,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = stringResource(R.string.mode_pro),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (!isSimpleMode) {
                                if (tokens.isLight) Color.White else Color.Black
                            } else {
                                tokens.textSecondary
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            val outIcon = when (outputProfile) {
                OutputDeviceProfile.BLUETOOTH -> AppIcons.BluetoothAudio
                OutputDeviceProfile.WIRED_HEADPHONES -> AppIcons.Headphones
                OutputDeviceProfile.SPEAKER -> AppIcons.Speaker
            }
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onOpenOutputSwitcher)
                    .testTag("header_output_device_pill"),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = outIcon,
                        contentDescription = outputDeviceName,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = outputDeviceName,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable { onToggleAiAdaptive(!aiAdaptiveEnabled) }
                    .testTag("header_ai_adaptive_chip"),
                color = if (aiAdaptiveEnabled) tokens.accentSecondary.copy(alpha = 0.16f) else tokens.elevatedSurface,
                shape = RoundedCornerShape(50),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (aiAdaptiveEnabled) tokens.accentSecondary.copy(alpha = 0.55f) else tokens.borderSubtle
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.AutoAwesome,
                        contentDescription = "AI Adaptive",
                        tint = if (aiAdaptiveEnabled) tokens.accentSecondary else tokens.textSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (aiAdaptiveEnabled && adaptiveModeLabel.isNotBlank() && adaptiveModeLabel != "Manual Preset") {
                            adaptiveModeLabel
                        } else {
                            stringResource(R.string.chip_ai_adaptive_short)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (aiAdaptiveEnabled) tokens.accentSecondary else tokens.textSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Surface(
                color = tokens.accentSecondary.copy(alpha = 0.10f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.30f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Shield,
                        contentDescription = "Volume Guard Safe",
                        tint = tokens.accentSecondary,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Volume Guard • SAFE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = tokens.accentSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            if (smartAutoEnabled) {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { onToggleSmartAuto(false) },
                    color = tokens.accentPrimary.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "Smart Auto ON",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.accentPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onToggleUiSounds),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (uiSoundsEnabled) AppIcons.VolumeUp else AppIcons.VolumeOff,
                        contentDescription = stringResource(if (uiSoundsEnabled) R.string.cd_mute_sounds else R.string.cd_enable_sounds),
                        tint = if (uiSoundsEnabled) tokens.textSecondary else tokens.textMuted,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onOpenPrivacySheet),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Shield,
                        contentDescription = stringResource(R.string.cd_privacy_security),
                        tint = tokens.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DolbyConflictCard(
    label: String,
    details: String,
    onOpenDolbySettings: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF141005),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = AppIcons.WarningAmber,
                        contentDescription = null,
                        tint = AccentAmber,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "$label Conflict Check",
                        style = MaterialTheme.typography.titleMedium,
                        color = AccentAmber,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = "Dismiss warning",
                        tint = Color(0xFFD5C4A1),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = details,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFE5D7BC)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onOpenDolbySettings,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentAmber,
                    contentColor = Color.Black
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    imageVector = AppIcons.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Open System Sound Settings",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetAndOutputCard(
    allPresets: List<EqPreset>,
    activePreset: EqPreset?,
    favoritePresetIds: List<String>,
    activeAutoEqLabel: String?,
    isModified: Boolean,
    autoGenrePresetMode: Boolean,
    aiAdaptivePresetMode: Boolean,
    adaptiveModeLabel: String,
    autoDeviceSwitch: Boolean,
    autoPreviewOnTap: Boolean,
    isPreviewPlaying: Boolean,
    outputDeviceName: String,
    activePerAppName: String? = null,
    hasActiveBtBinding: Boolean = false,
    onSelectPreset: (String) -> Unit,
    onToggleFavoriteActive: (String) -> Unit,
    onShareActivePreset: (EqPreset) -> Unit,
    onEditActiveCustomPreset: (EqPreset) -> Unit,
    onToggleAutoGenreMode: (Boolean) -> Unit,
    onToggleAiAdaptiveMode: (Boolean) -> Unit,
    onTriggerOrStopPreview: () -> Unit,
    onToggleAutoPreview: (Boolean) -> Unit,
    onOpenManager: () -> Unit,
    onOpenCommunityHub: () -> Unit = {},
    onOpenAutoEq: () -> Unit,
    onQuickSave: () -> Unit,
    onToggleAutoDevice: (Boolean) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val reducedMotion = rememberReducedMotionEnabled()
    val favoriteSet = remember(favoritePresetIds) { favoritePresetIds.toSet() }
    val orderedPresets = remember(allPresets, favoriteSet) {
        allPresets.sortedByDescending { it.id in favoriteSet }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = tokens.cardSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onOpenManager)
                ) {
                    val isAutoOrAi = autoGenrePresetMode || aiAdaptivePresetMode
                    Text(
                        text = when {
                            activePerAppName != null -> stringResource(R.string.label_per_app_auto, activePerAppName)
                            hasActiveBtBinding -> stringResource(R.string.label_bt_auto_active)
                            isAutoOrAi -> adaptiveModeLabel.uppercase()
                            else -> stringResource(R.string.label_pro_presets, allPresets.size)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (activePerAppName != null || hasActiveBtBinding || isAutoOrAi) {
                            tokens.accentSecondary
                        } else {
                            tokens.textMuted
                        }
                    )
                    val baseTitle = activePreset?.name ?: "Custom Profile"
                    val title = when {
                        isAutoOrAi -> baseTitle
                        isModified -> "$baseTitle • Edited"
                        else -> baseTitle
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (activePreset != null) {
                            val isPinned = activePreset.id in favoriteSet
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = if (isPinned) AppIcons.Star else AppIcons.StarOutline,
                                contentDescription = if (isPinned) "Unpin Favorite" else "Pin Favorite",
                                tint = if (isPinned) AccentAmber else tokens.textMuted,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { onToggleFavoriteActive(activePreset.id) }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = AppIcons.Share,
                                contentDescription = "Share Active Preset (.eqpro)",
                                tint = tokens.accentSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { onShareActivePreset(activePreset) }
                            )
                            if (!activePreset.isBuiltIn) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = AppIcons.Edit,
                                    contentDescription = "Edit Custom Preset",
                                    tint = tokens.accentPrimary,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onEditActiveCustomPreset(activePreset) }
                                )
                            }
                        }
                    }
                    val subtitleText = when {
                        activeAutoEqLabel != null -> "AutoEQ: $activeAutoEqLabel"
                        aiAdaptivePresetMode -> activePreset?.subtitle ?: "Offline Neural Sound EQ • Smooth curve morphing"
                        autoGenrePresetMode -> activePreset?.subtitle ?: "Mel/MFCC + ZCR DSP matching • 3-window stability lock"
                        else -> activePreset?.subtitle
                    }
                    subtitleText?.takeIf { it.isNotBlank() }?.let { sub ->
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (activeAutoEqLabel != null) AccentAmber else tokens.textSecondary,
                            maxLines = 1
                        )
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenAutoEq),
                        color = if (activeAutoEqLabel != null) AccentAmber.copy(alpha = 0.16f) else tokens.elevatedSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            1.dp,
                            if (activeAutoEqLabel != null) AccentAmber.copy(alpha = 0.7f) else tokens.borderSubtle
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                AppIcons.Headphones,
                                contentDescription = null,
                                tint = if (activeAutoEqLabel != null) AccentAmber else tokens.accentSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                "AutoEQ",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (activeAutoEqLabel != null) AccentAmber else tokens.accentSecondary
                            )
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onQuickSave),
                        color = tokens.elevatedSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, tokens.borderSubtle)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(AppIcons.Add, contentDescription = null, tint = tokens.accentSecondary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("Save", style = MaterialTheme.typography.labelMedium, color = tokens.accentSecondary)
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenManager),
                        color = tokens.accentPrimary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.6f))
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
                            Text("Presets", style = MaterialTheme.typography.labelMedium, color = tokens.accentPrimary)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = autoGenrePresetMode,
                    onClick = { onToggleAutoGenreMode(!autoGenrePresetMode) },
                    label = {
                        Text(
                            text = stringResource(R.string.chip_smart_auto),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.22f),
                        selectedLabelColor = tokens.accentPrimary,
                        containerColor = tokens.elevatedSurface,
                        labelColor = tokens.textPrimary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = autoGenrePresetMode,
                        borderColor = tokens.accentPrimary.copy(alpha = 0.4f),
                        selectedBorderColor = tokens.accentPrimary
                    )
                )

                FilterChip(
                    selected = aiAdaptivePresetMode,
                    onClick = { onToggleAiAdaptiveMode(!aiAdaptivePresetMode) },
                    label = {
                        Text(
                            text = stringResource(R.string.chip_ai_adaptive_short),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.22f),
                        selectedLabelColor = tokens.accentSecondary,
                        containerColor = tokens.elevatedSurface,
                        labelColor = tokens.textPrimary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = aiAdaptivePresetMode,
                        borderColor = tokens.accentSecondary.copy(alpha = 0.45f),
                        selectedBorderColor = tokens.accentSecondary
                    )
                )

                FilterChip(
                    selected = false,
                    onClick = onOpenCommunityHub,
                    label = {
                        Text(
                            text = "🌐 " + stringResource(R.string.btn_community),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = tokens.elevatedSurface,
                        labelColor = tokens.accentSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = false,
                        borderColor = tokens.accentSecondary.copy(alpha = 0.45f)
                    )
                )

                orderedPresets.forEach { preset ->
                    val selected = preset.id == activePreset?.id
                    val isFav = preset.id in favoriteSet
                    val chipInteraction = remember(preset.id) { MutableInteractionSource() }
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectPreset(preset.id) },
                        interactionSource = chipInteraction,
                        modifier = Modifier.springPressScale(chipInteraction, pressedScale = 0.94f, reducedMotion = reducedMotion),
                        label = {
                            val shortName = preset.name.substringBefore(" (")
                            Text(
                                text = if (isFav) "★ $shortName" else shortName,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.16f),
                            selectedLabelColor = tokens.accentSecondary,
                            containerColor = tokens.elevatedSurface,
                            labelColor = tokens.textSecondary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = tokens.borderSubtle,
                            selectedBorderColor = tokens.accentSecondary.copy(alpha = 0.7f)
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onTriggerOrStopPreview),
                    color = if (isPreviewPlaying) tokens.accentSecondary.copy(alpha = 0.18f) else tokens.elevatedSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isPreviewPlaying) tokens.accentSecondary else tokens.borderSubtle
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isPreviewPlaying) AppIcons.Stop else AppIcons.PlayArrow,
                            contentDescription = null,
                            tint = if (isPreviewPlaying) tokens.accentSecondary else tokens.accentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = stringResource(if (isPreviewPlaying) R.string.btn_stop_preview else R.string.btn_preview_sound),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isPreviewPlaying) tokens.accentSecondary else tokens.accentPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.label_auto_preview),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Switch(
                        checked = autoPreviewOnTap,
                        onCheckedChange = onToggleAutoPreview,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                            checkedTrackColor = tokens.accentPrimary,
                            uncheckedThumbColor = tokens.textSecondary,
                            uncheckedTrackColor = tokens.elevatedSurface,
                            uncheckedBorderColor = tokens.borderSubtle
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.title_auto_genre),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (autoGenrePresetMode) tokens.accentPrimary else tokens.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.subtitle_auto_genre),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
                Switch(
                    checked = autoGenrePresetMode,
                    onCheckedChange = onToggleAutoGenreMode,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                        checkedTrackColor = tokens.accentPrimary,
                        uncheckedThumbColor = tokens.textSecondary,
                        uncheckedTrackColor = tokens.elevatedSurface,
                        uncheckedBorderColor = tokens.borderSubtle
                    )
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = stringResource(R.string.title_ai_adaptive),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (aiAdaptivePresetMode) tokens.accentSecondary else tokens.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.subtitle_ai_adaptive),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
                Switch(
                    checked = aiAdaptivePresetMode,
                    onCheckedChange = onToggleAiAdaptiveMode,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                        checkedTrackColor = tokens.accentSecondary,
                        uncheckedThumbColor = tokens.textSecondary,
                        uncheckedTrackColor = tokens.elevatedSurface,
                        uncheckedBorderColor = tokens.borderSubtle
                    )
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.title_auto_device, outputDeviceName),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = autoDeviceSwitch,
                    onCheckedChange = onToggleAutoDevice,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                        checkedTrackColor = tokens.accentSecondary,
                        uncheckedThumbColor = tokens.textSecondary,
                        uncheckedTrackColor = tokens.elevatedSurface,
                        uncheckedBorderColor = tokens.borderSubtle
                    )
                )
            }
        }
    }
}

@Composable
private fun LaunchLoadingOverlay() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1319))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_splash_logo_art),
            contentDescription = stringResource(R.string.app_name),
            modifier = Modifier
                .align(Alignment.Center)
                .size(112.dp)
        )
    }
}

@Composable
private fun DualModeSwitcherBar(
    activeMode: AppOperatingMode,
    isLiveMicOnAir: Boolean,
    onSelectMode: (AppOperatingMode) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dual_mode_switcher_bar"),
        color = tokens.cardSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val musicSelected = activeMode == AppOperatingMode.MUSIC_EQ
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .testTag("mode_switcher_music_eq")
                    .clickable { onSelectMode(AppOperatingMode.MUSIC_EQ) },
                shape = RoundedCornerShape(10.dp),
                color = if (musicSelected) tokens.accentPrimary.copy(alpha = 0.16f) else Color.Transparent,
                border = if (musicSelected) {
                    BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.55f))
                } else {
                    null
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = AppIcons.Equalizer,
                        contentDescription = null,
                        tint = if (musicSelected) tokens.accentPrimary else tokens.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.mode_switcher_music_eq),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (musicSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (musicSelected) tokens.accentPrimary else tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            val micSelected = activeMode == AppOperatingMode.PRO_LIVE_MIC
            val micAccent = if (isLiveMicOnAir) AccentCoralRed else tokens.accentPrimary
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .testTag("mode_switcher_pro_live_mic")
                    .clickable { onSelectMode(AppOperatingMode.PRO_LIVE_MIC) },
                shape = RoundedCornerShape(10.dp),
                color = if (micSelected) micAccent.copy(alpha = 0.16f) else Color.Transparent,
                border = if (micSelected) {
                    BorderStroke(1.dp, micAccent.copy(alpha = 0.60f))
                } else if (isLiveMicOnAir) {
                    BorderStroke(1.dp, AccentCoralRed.copy(alpha = 0.45f))
                } else {
                    null
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = AppIcons.Mic,
                        contentDescription = null,
                        tint = if (micSelected || isLiveMicOnAir) micAccent else tokens.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.mode_switcher_pro_live_mic),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (micSelected || isLiveMicOnAir) FontWeight.Bold else FontWeight.Medium,
                        color = if (micSelected || isLiveMicOnAir) micAccent else tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isLiveMicOnAir) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = AccentCoralRed.copy(alpha = 0.22f),
                            border = BorderStroke(1.dp, AccentCoralRed.copy(alpha = 0.65f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(AccentCoralRed)
                                )
                                Text(
                                    text = stringResource(R.string.live_mic_badge_on_air),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    ),
                                    color = AccentCoralRed,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

