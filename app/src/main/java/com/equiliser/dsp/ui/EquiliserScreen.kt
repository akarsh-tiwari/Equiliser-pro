package com.equiliser.dsp.ui

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.R
import com.equiliser.dsp.audio.DolbyConflictDetector
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.overlay.EdgeLightingOverlayView
import com.equiliser.dsp.ui.components.AnimatedOnboardingDialog
import com.equiliser.dsp.ui.components.AutoEqCatalogSheet
import com.equiliser.dsp.ui.components.BackgroundThemeCard
import com.equiliser.dsp.ui.components.BluetoothAutoPresetSheet
import com.equiliser.dsp.ui.components.CreateCustomPresetDialog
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
import com.equiliser.dsp.ui.components.SubmitCommunityPresetDialog
import com.equiliser.dsp.ui.components.VolumeBoostSafetyWarningDialog
import com.equiliser.dsp.ui.components.WhatsNewUpdate3Sheet
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.ui.theme.rememberReducedMotionEnabled
import com.equiliser.dsp.ui.theme.springPressScale
import com.equiliser.dsp.viewmodel.EquiliserUiState
import com.equiliser.dsp.viewmodel.EquiliserViewModel
import kotlinx.coroutines.flow.StateFlow

private enum class AppCategoryTab(val label: String) {
    HOME("Home"),
    EQ("EQ & Graph"),
    PRESETS("AI & Presets"),
    FX("FX & Spatial"),
    VISUALS("Visuals"),
    THEMES("Themes"),
    SYSTEM("System")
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
    var activeCategory by remember { mutableStateOf(AppCategoryTab.HOME) }

    BackHandler(enabled = activeCategory != AppCategoryTab.HOME) {
        activeCategory = AppCategoryTab.HOME
    }
    var showQuickGuide by remember { mutableStateOf(false) }
    var showOnboarding by remember { mutableStateOf(false) }
    var autoOpenedOnboarding by remember { mutableStateOf(false) }
    var showWhatsNew by remember { mutableStateOf(false) }
    var checkedWhatsNew by remember { mutableStateOf(false) }
    var showRatingPrompt by remember { mutableStateOf(false) }
    var checkedRatingPrompt by remember { mutableStateOf(false) }
    var showRecordAudioRationale by remember { mutableStateOf(false) }
    var showOverlayRationale by remember { mutableStateOf(false) }
    var showLaunchLoader by remember { mutableStateOf(true) }
    val launchProgress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launchProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing)
        )
        delay(120)
        showLaunchLoader = false
    }

    val anyOverlayOpen = showPresetSheet || showAutoEqSheet || showBluetoothSheet || showPerAppSheet ||
        showSleepTimerSheet || showOemBatteryGuide || showSaveDialog || showSubmitCommunityDialog ||
        editTarget != null || deleteConfirmTarget != null || shareTarget != null ||
        showImportEqProDialog || showPasteAutoEqDialog || showEdgeCustomizerSheet ||
        showPrivacySheet || showQuickGuide || showOnboarding || showWhatsNew ||
        showRatingPrompt || showRecordAudioRationale || showOverlayRationale

    // Predictive Back navigation handler (Android 14-17+)
    BackHandler(enabled = anyOverlayOpen) {
        when {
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

    LaunchedEffect(state.config.hasCompletedOnboarding) {
        if (!state.config.hasCompletedOnboarding && !autoOpenedOnboarding) {
            showOnboarding = true
            autoOpenedOnboarding = true
        } else if (state.config.hasCompletedOnboarding) {
            if (autoOpenedOnboarding) showOnboarding = false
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
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(PaddingValues(bottom = innerPadding.calculateBottomPadding()))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                var isMediaMuted by remember { mutableStateOf(viewModel.isMediaStreamMuted()) }
                HeaderBar(
                    dspEnabled = state.config.dspEnabled,
                    isCallActive = state.isCallActive && state.config.callClarityEnabled,
                    karaokeActive = state.config.dspEnabled && state.config.karaokeVocalRemoverEnabled,
                    smartAutoEnabled = state.config.autoGenrePresetMode,
                    aiAdaptiveEnabled = state.config.aiAdaptivePresetMode,
                    uiSoundsEnabled = !isMediaMuted,
                    outputProfile = state.connectedOutput.profile,
                    outputDeviceName = state.connectedOutput.deviceName,
                    onToggleUiSounds = {
                        isMediaMuted = viewModel.toggleMediaMute()
                        if (!isMediaMuted) viewModel.playUiTap(view)
                    },
                    onOpenPrivacySheet = {
                        viewModel.playUiTap(view)
                        showPrivacySheet = true
                    },
                    onOpenQuickGuide = {
                        viewModel.playUiTap(view)
                        showQuickGuide = true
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
                    }
                )

                // Category Navigation Bar (Home + dedicated feature categories)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppCategoryTab.entries.forEach { tab ->
                        val isSelected = activeCategory == tab
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    viewModel.playUiTap(view)
                                    activeCategory = tab
                                },
                            color = if (isSelected) tokens.accentPrimary.copy(alpha = 0.2f) else tokens.cardSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) tokens.accentPrimary else tokens.borderSubtle
                            )
                        ) {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) tokens.accentPrimary else tokens.textSecondary,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                if (activeCategory == AppCategoryTab.HOME && state.dolbyStatus.isDetected && !state.config.dolbyAlertDismissed) {
                    DolbyConflictCard(
                        label = state.dolbyStatus.label,
                        details = state.dolbyStatus.details,
                        onOpenDolbySettings = { DolbyConflictDetector.launchDolbyOrSoundSettings(context) },
                        onDismiss = { viewModel.dismissDolbyAlert() }
                    )
                }

                if (activeCategory == AppCategoryTab.HOME || activeCategory == AppCategoryTab.EQ) {
                    OutputPresetCards(
                        activePresetId = state.config.activePresetId,
                        onSelectPreset = {
                            viewModel.playUiTap(view)
                            viewModel.selectPreset(it)
                        },
                        onOpenAutoEq = {
                            viewModel.playUiTap(view)
                            showAutoEqSheet = true
                        },
                        onOpenBluetooth = {
                            viewModel.playUiTap(view)
                            showBluetoothSheet = true
                        }
                    )
                }

                if (activeCategory == AppCategoryTab.HOME || activeCategory == AppCategoryTab.PRESETS) {
                    PresetAndOutputCard(
                    allPresets = state.allPresets,
                    activePreset = state.activePreset,
                    favoritePresetIds = state.config.favoritePresetIds,
                    activeAutoEqLabel = state.activeAutoEqProfile?.let { "${it.brand} ${it.model}" },
                    isModified = state.config.isModifiedFromPreset,
                    autoGenrePresetMode = state.config.autoGenrePresetMode,
                    aiAdaptivePresetMode = state.config.aiAdaptivePresetMode,
                    adaptiveModeLabel = state.adaptiveModeLabel,
                    autoDeviceSwitch = state.config.autoDeviceSwitch,
                    autoPreviewOnTap = state.config.autoPreviewOnPresetTap,
                    isPreviewPlaying = state.isPreviewPlaying,
                    outputDeviceName = state.connectedOutput.deviceName,
                    activePerAppName = state.activePerAppOverride?.appName,
                    hasActiveBtBinding = state.config.activeBoundBluetoothKey != null,
                    onSelectPreset = {
                        viewModel.playUiTap(view)
                        viewModel.selectPreset(it)
                    },
                    onToggleFavoriteActive = { id ->
                        viewModel.playUiTap(view)
                        viewModel.toggleFavoritePreset(id)
                    },
                    onShareActivePreset = { preset ->
                        viewModel.playUiTap(view)
                        shareTarget = preset
                    },
                    onEditActiveCustomPreset = { preset ->
                        viewModel.playUiTap(view)
                        editTarget = preset
                    },
                    onToggleAutoGenreMode = { enabled ->
                        viewModel.playUiTap(view)
                        if (enabled && !state.permissions.hasRecordAudio) {
                            showRecordAudioRationale = true
                        }
                        viewModel.setAutoGenrePresetMode(enabled)
                    },
                    onToggleAiAdaptiveMode = { enabled ->
                        viewModel.playUiTap(view)
                        if (enabled && !state.permissions.hasRecordAudio) {
                            showRecordAudioRationale = true
                        }
                        viewModel.setAiAdaptivePresetMode(enabled)
                    },
                    onTriggerOrStopPreview = {
                        viewModel.playUiTap(view)
                        if (state.isPreviewPlaying) {
                            viewModel.stopPresetPreview()
                        } else {
                            viewModel.triggerPresetPreview()
                        }
                    },
                    onToggleAutoPreview = {
                        viewModel.playUiTap(view)
                        viewModel.setAutoPreviewOnPresetTap(it)
                    },
                    onOpenManager = {
                        viewModel.playUiTap(view)
                        presetSheetInitialTab = PresetCategoryTab.ALL
                        showPresetSheet = true
                    },
                    onOpenCommunityHub = {
                        viewModel.playUiTap(view)
                        presetSheetInitialTab = PresetCategoryTab.COMMUNITY
                        showPresetSheet = true
                    },
                    onOpenAutoEq = {
                        viewModel.playUiTap(view)
                        showAutoEqSheet = true
                    },
                    onQuickSave = {
                        viewModel.playUiTap(view)
                        showSaveDialog = true
                    },
                    onToggleAutoDevice = {
                        viewModel.playUiTap(view)
                        viewModel.setAutoDeviceSwitch(it)
                    }
                    )
                }

                if (activeCategory == AppCategoryTab.HOME) {
                    MatteCarbonMasterControls(
                        dspEnabled = state.config.dspEnabled,
                        bands = state.config.bands,
                        selectedBandIndex = state.selectedBandIndex,
                        bassBoostPercent = state.config.bassBoostPercent,
                        preampDb = state.config.preampDb,
                        effectivePreampDb = state.effectivePreampDb,
                        virtualizerPercent = state.config.virtualizerPercent,
                        autoPreamp = state.config.autoPreamp,
                        sleepTimerState = state.sleepTimerState,
                        onSelectBand = { viewModel.selectBand(it) },
                        onBandGainChange = { index, gain -> viewModel.setBandGain(index, gain) },
                        onBassBoostChange = { viewModel.setBassBoostPercent(it) },
                        onPreampChange = { viewModel.setPreampDb(it) },
                        onVirtualizerChange = { viewModel.setVirtualizerPercent(it) },
                        onToggleAutoPreamp = { viewModel.setAutoPreamp(it) },
                        onOpenSleepTimer = { showSleepTimerSheet = true },
                        onUiTap = { viewModel.playUiTap(it) }
                    )

                    // Quick Category Explorer Cards on Home
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = tokens.cardSurface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, tokens.borderSubtle)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "CATEGORIES",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted,
                                fontWeight = FontWeight.Bold
                            )
                            val quickCategories = listOf(
                                Triple(AppCategoryTab.EQ, "10-Band EQ & Graph", "Curve, Q-factor, Pre/Post"),
                                Triple(AppCategoryTab.FX, "FX & Spatial Audio", "AutoEQ, 3D, Karaoke, MBC"),
                                Triple(AppCategoryTab.VISUALS, "Visuals & Edge Light", "Live FFT & Gaming Glow"),
                                Triple(AppCategoryTab.THEMES, "Themes & Colors", "${com.equiliser.dsp.model.AppBackgroundTheme.entries.size} Studio & Gaming themes"),
                                Triple(AppCategoryTab.SYSTEM, "System & Call DSP", "Per-App, BT, Battery, About")
                            )
                            quickCategories.chunked(2).forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowItems.forEach { (tab, title, sub) ->
                                        Surface(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable {
                                                    viewModel.playUiTap(view)
                                                    activeCategory = tab
                                                },
                                            color = tokens.elevatedSurface,
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, tokens.borderSubtle)
                                        ) {
                                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                                Text(
                                                    text = title,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = tokens.textPrimary,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1
                                                )
                                                Text(
                                                    text = sub,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = tokens.textMuted,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                    if (rowItems.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                if (activeCategory == AppCategoryTab.THEMES) {
                    BackgroundThemeCard(
                        activeTheme = state.config.backgroundTheme,
                        customBgPrimaryArgb = state.config.customBackgroundPrimaryArgb,
                        customBgSecondaryArgb = state.config.customBackgroundSecondaryArgb,
                        customBgSolidOnly = state.config.customBackgroundSolidOnly,
                        customAccentArgb = state.config.customThemeAccentArgb,
                        onSelectTheme = {
                            viewModel.playUiTap(view)
                            viewModel.setBackgroundTheme(it)
                        },
                        onCustomBgPrimaryChange = { viewModel.setCustomBackgroundPrimary(it) },
                        onCustomBgSecondaryChange = { viewModel.setCustomBackgroundSecondary(it) },
                        onCustomBgSolidOnlyChange = { viewModel.setCustomBackgroundSolidOnly(it) },
                        onCustomAccentChange = { viewModel.setCustomThemeAccent(it) }
                    )
                }

                if (activeCategory == AppCategoryTab.VISUALS) {
                    LiveVisualizerCard(
                        frameFlow = viewModel.visualizerFrame,
                        enabled = state.config.dspEnabled && state.config.visualizerEnabled,
                        style = state.config.visualizerStyle,
                        palette = state.config.visualizerPalette,
                        sensitivity = state.config.visualizerSensitivity,
                        smoothing = state.config.visualizerSmoothing,
                        hasRecordAudioPermission = state.permissions.hasRecordAudio,
                        syntheticFallback = state.config.visualizerSyntheticFallback,
                        onSyntheticFallbackChange = { viewModel.setVisualizerSyntheticFallback(it) },
                        onToggleEnabled = { enabled ->
                            if (enabled && !state.permissions.hasRecordAudio) {
                                showRecordAudioRationale = true
                            }
                            viewModel.setVisualizerEnabled(enabled)
                        },
                        onSelectStyle = { viewModel.setVisualizerStyle(it) },
                        onSelectPalette = { viewModel.setVisualizerPalette(it) },
                        onSensitivityChange = { viewModel.setVisualizerSensitivity(it) },
                        onSmoothingChange = { viewModel.setVisualizerSmoothing(it) },
                        onRequestAudioPermission = { showRecordAudioRationale = true },
                        onUiTap = { viewModel.playUiTap(it) }
                    )

                    EdgeLightingCard(
                        enabled = state.config.edgeLightingEnabled,
                        overlayOverOtherApps = state.config.edgeOverlayOverOtherApps,
                        canDrawOverlays = state.permissions.canDrawOverlays,
                        triggerMode = state.config.edgeTriggerMode,
                        thicknessDp = state.config.edgeThicknessDp,
                        glowBlurDp = state.config.edgeGlowBlurDp,
                        opacity = state.config.edgeOpacity,
                        speed = state.config.edgeSpeed,
                        colorTheme = state.config.edgeColorTheme,
                        customColorArgb = state.config.edgeCustomColorArgb,
                        onToggleEnabled = { enabled ->
                            if (enabled && !state.permissions.hasRecordAudio) {
                                showRecordAudioRationale = true
                            }
                            viewModel.setEdgeLightingEnabled(context, enabled)
                        },
                        onToggleOverlayOverOtherApps = { enabled ->
                            if (enabled && !state.permissions.canDrawOverlays) {
                                showOverlayRationale = true
                            } else {
                                if (enabled && !state.permissions.hasRecordAudio) {
                                    showRecordAudioRationale = true
                                }
                                viewModel.setEdgeOverlayOverOtherApps(context, enabled)
                            }
                        },
                        onRequestOverlayPermission = { showOverlayRationale = true },
                        onTriggerModeChange = { viewModel.setEdgeTriggerMode(it) },
                        onThicknessChange = { viewModel.setEdgeThicknessDp(it) },
                        onGlowBlurChange = { viewModel.setEdgeGlowBlurDp(it) },
                        onOpacityChange = { viewModel.setEdgeOpacity(it) },
                        onSpeedChange = { viewModel.setEdgeSpeed(it) },
                        onColorThemeChange = { viewModel.setEdgeColorTheme(it) },
                        onCustomColorChange = { viewModel.setEdgeCustomColorArgb(it) },
                        onOpenFullCustomizer = { showEdgeCustomizerSheet = true },
                        onUiTap = { viewModel.playUiTap(it) }
                    )
                }

                if (activeCategory == AppCategoryTab.EQ) {
                    FrequencyResponseGraph(
                        bands = state.config.bands,
                        bassBoostPercent = state.config.bassBoostPercent,
                        effectivePreampDb = state.effectivePreampDb,
                        netOutputPeakDb = state.netOutputPeakDb,
                        limiterEnabled = state.config.limiterEnabled,
                        dspEnabled = state.config.dspEnabled,
                        stageMode = state.config.stageMode,
                        selectedBandIndex = state.selectedBandIndex,
                        onSelectBand = { viewModel.selectBand(it) },
                        autoEqProfileId = state.config.autoEqProfileId,
                        subBassPunchPercent = state.config.subBassPunchPercent,
                        fidelityEnhancerPercent = state.config.fidelityEnhancerPercent,
                        nightModeEnabled = state.config.nightModeEnabled,
                        karaokeVocalRemoverEnabled = state.config.karaokeVocalRemoverEnabled,
                        karaokeStrengthPercent = state.config.karaokeStrengthPercent,
                        visualizerFrameFlow = viewModel.visualizerFrame
                    )

                    EqualizerBandsSection(
                        bands = state.config.bands,
                        selectedBandIndex = state.selectedBandIndex,
                        stageMode = state.config.stageMode,
                        dspEnabled = state.config.dspEnabled,
                        onSelectBand = { viewModel.selectBand(it) },
                        onBandGainChange = { idx, db -> viewModel.setBandGain(idx, db) },
                        onBandQChange = { idx, q -> viewModel.setBandQFactor(idx, q) },
                        onStageModeChange = { mode -> viewModel.setStageMode(mode) },
                        onResetFlat = { viewModel.resetAllBandsFlat() }
                    )
                }

                if (activeCategory == AppCategoryTab.FX || activeCategory == AppCategoryTab.SYSTEM) {
                    DynamicsAndSpatialSection(
                        preampDb = state.config.preampDb,
                        effectivePreampDb = state.effectivePreampDb,
                        autoPreamp = state.config.autoPreamp,
                        limiterEnabled = state.config.limiterEnabled,
                        mbcEnabled = state.config.mbcEnabled,
                        bassBoostPercent = state.config.bassBoostPercent,
                        virtualizerPercent = state.config.virtualizerPercent,
                        activeAutoEqProfile = state.activeAutoEqProfile,
                        binaural3dEnabled = state.config.binaural3dEnabled,
                        binauralRoomSizePercent = state.config.binauralRoomSizePercent,
                        binauralSurroundIntensityPercent = state.config.binauralSurroundIntensityPercent,
                        subBassPunchPercent = state.config.subBassPunchPercent,
                        fidelityEnhancerPercent = state.config.fidelityEnhancerPercent,
                        nightModeEnabled = state.config.nightModeEnabled,
                        karaokeVocalRemoverEnabled = state.config.karaokeVocalRemoverEnabled,
                        karaokeStrengthPercent = state.config.karaokeStrengthPercent,
                        currentLanguageTag = viewModel.currentAppLanguageTag(),
                        orbit3dEnabled = state.config.orbit3dEnabled,
                        orbit3dSpeedHz = state.config.orbit3dSpeedHz,
                        orbit3dDepthPercent = state.config.orbit3dDepthPercent,
                        stereoBalance = state.config.stereoBalance,
                        attachGlobalMix = state.config.attachGlobalMix,
                        permanentBackgroundMode = state.config.permanentBackgroundMode,
                        ultraLowBatteryMode = state.config.ultraLowBatteryMode,
                        callClarityEnabled = state.config.callClarityEnabled,
                        isCallActive = state.isCallActive,
                        isBatteryUnrestricted = state.permissions.isBatteryUnrestricted,
                        hasReadPhoneState = state.permissions.hasReadPhoneState,
                        volumeBoostDb = state.config.volumeBoostDb,
                        smartIdleTimeoutMinutes = state.config.smartIdleTimeoutMinutes,
                        isIdleAutoSuspended = state.isIdleAutoSuspended,
                        bluetoothAutoPresetEnabled = state.config.bluetoothAutoPresetEnabled,
                        bluetoothBindingCount = state.config.bluetoothBindings.size,
                        activeBoundBluetoothKey = state.config.activeBoundBluetoothKey,
                        perAppEqEnabled = state.config.perAppEqEnabled,
                        perAppBindingCount = state.config.perAppProfiles.size,
                        activePerAppOverride = state.activePerAppOverride,
                        activeSessions = state.activeSessions,
                        engineStatus = state.engineStatus,
                        onOpenAutoEqPicker = { showAutoEqSheet = true },
                        onClearAutoEq = { viewModel.setAutoEqProfile(null) },
                        onBinaural3dEnabledChange = { viewModel.setBinaural3dEnabled(it) },
                        onBinauralRoomSizeChange = { viewModel.setBinauralRoomSizePercent(it) },
                        onBinauralSurroundIntensityChange = { viewModel.setBinauralSurroundIntensityPercent(it) },
                        onSubBassPunchChange = { viewModel.setSubBassPunchPercent(it) },
                        onFidelityEnhancerChange = { viewModel.setFidelityEnhancerPercent(it) },
                        onNightModeChange = { viewModel.setNightModeEnabled(it) },
                        onKaraokeVocalRemoverChange = { viewModel.setKaraokeVocalRemoverEnabled(it) },
                        onKaraokeStrengthChange = { viewModel.setKaraokeStrengthPercent(it) },
                        onSelectLanguageTag = { tag -> viewModel.setAppLanguageTag(tag) },
                        onOpenWhatsNew = { showWhatsNew = true },
                        onRateApp = { onLaunchInAppReview() },
                        onReplayOnboarding = { showOnboarding = true },
                        onPreampChange = { viewModel.setPreampDb(it) },
                        onAutoPreampChange = { viewModel.setAutoPreamp(it) },
                        onLimiterChange = { viewModel.setLimiterEnabled(it) },
                        onMbcChange = { viewModel.setMbcEnabled(it) },
                        onVolumeBoostChange = { viewModel.setVolumeBoostDb(it) },
                        onBassBoostChange = { viewModel.setBassBoostPercent(it) },
                        onVirtualizerChange = { viewModel.setVirtualizerPercent(it) },
                        onOrbit3dEnabledChange = { viewModel.setOrbit3dEnabled(it) },
                        onOrbit3dSpeedChange = { viewModel.setOrbit3dSpeedHz(it) },
                        onOrbit3dDepthChange = { viewModel.setOrbit3dDepthPercent(it) },
                        onStereoBalanceChange = { viewModel.setStereoBalance(it) },
                        onAttachGlobalMixChange = { viewModel.setAttachGlobalMix(it) },
                        onPermanentBackgroundChange = { viewModel.setPermanentBackgroundMode(context, it) },
                        onUltraLowBatteryChange = { viewModel.setUltraLowBatteryMode(it) },
                        onSmartIdleTimeoutChange = { viewModel.setSmartIdleTimeoutMinutes(it) },
                        onCallClarityChange = { viewModel.setCallClarityEnabled(it) },
                        onRequestPhoneStatePermission = onRequestPhoneStatePermission,
                        onRequestBatteryWhitelist = { viewModel.requestBatteryOptimizationWhitelist(context) },
                        onOpenOemBatteryGuide = { showOemBatteryGuide = true },
                        onOpenBluetoothRules = {
                            viewModel.refreshPairedBluetoothDevices(context)
                            showBluetoothSheet = true
                        },
                        onOpenPerAppRules = {
                            viewModel.loadInstalledAppsAsync(context)
                            showPerAppSheet = true
                        },
                        onUiTap = { viewModel.playUiTap(it) },
                        showAudioFx = activeCategory == AppCategoryTab.FX,
                        showSystem = activeCategory == AppCategoryTab.SYSTEM
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }

        if (state.config.dspEnabled && state.config.edgeLightingEnabled) {
            InAppEdgeGlowOverlay(
                config = state.config,
                frameFlow = viewModel.visualizerFrame
            )
        }

        AnimatedVisibility(
            visible = showLaunchLoader,
            exit = fadeOut(animationSpec = tween(durationMillis = 260))
        ) {
            LaunchLoadingOverlay(
                progress = launchProgress.value,
                accentColor = tokens.accentPrimary
            )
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
            onOpenUsageAccessSettings = { viewModel.openUsageAccessSettings(context) },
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
            onRequestDirectExemption = { viewModel.requestBatteryOptimizationWhitelist(context) },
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
            onDismiss = { showOverlayRationale = false },
            onOpenSettings = {
                showOverlayRationale = false
                viewModel.setEdgeOverlayOverOtherApps(context, true)
            }
        )
    }
}

@Composable
private fun InAppEdgeGlowOverlay(
    config: PersistedDspConfig,
    frameFlow: StateFlow<VisualizerFrame>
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
            view.updateState(config, frame)
        },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun HeaderBar(
    dspEnabled: Boolean,
    isCallActive: Boolean,
    karaokeActive: Boolean = false,
    smartAutoEnabled: Boolean,
    aiAdaptiveEnabled: Boolean,
    uiSoundsEnabled: Boolean,
    outputProfile: OutputDeviceProfile,
    outputDeviceName: String,
    onToggleUiSounds: () -> Unit,
    onOpenPrivacySheet: () -> Unit,
    onOpenQuickGuide: () -> Unit,
    onToggleSmartAuto: (Boolean) -> Unit,
    onToggleAiAdaptive: (Boolean) -> Unit,
    onToggleDsp: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val reducedMotion = rememberReducedMotionEnabled()
    val powerInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Equiliser Pro v${com.equiliser.dsp.BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.textPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .background(
                            color = when {
                                isCallActive -> Color(0xFF00E676).copy(alpha = 0.18f)
                                karaokeActive -> AccentAmber.copy(alpha = 0.20f)
                                dspEnabled -> tokens.accentSecondary.copy(alpha = 0.16f)
                                else -> tokens.elevatedSurface
                            },
                            shape = RoundedCornerShape(50)
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = when {
                            isCallActive -> stringResource(R.string.status_call_clarity_on)
                            karaokeActive -> stringResource(R.string.status_karaoke_on)
                            !dspEnabled -> stringResource(R.string.status_bypassed)
                            else -> "• DSP ACTIVE"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isCallActive -> Color(0xFF00E676)
                            karaokeActive -> AccentAmber
                            dspEnabled -> tokens.accentSecondary
                            else -> tokens.textMuted
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val outIcon = when (outputProfile) {
                    OutputDeviceProfile.BLUETOOTH -> AppIcons.BluetoothAudio
                    OutputDeviceProfile.WIRED_HEADPHONES -> AppIcons.Headphones
                    OutputDeviceProfile.SPEAKER -> AppIcons.Speaker
                }
                Icon(
                    imageVector = outIcon,
                    contentDescription = null,
                    tint = tokens.accentPrimary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = outputDeviceName,
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.textSecondary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onOpenQuickGuide),
                    color = tokens.accentPrimary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = stringResource(R.string.btn_quick_guide),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = smartAutoEnabled,
                    onClick = { onToggleSmartAuto(!smartAutoEnabled) },
                    label = {
                        Text(
                            text = "Smart Auto",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.18f),
                        selectedLabelColor = tokens.accentPrimary,
                        containerColor = tokens.elevatedSurface,
                        labelColor = tokens.textSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = smartAutoEnabled,
                        borderColor = tokens.borderSubtle,
                        selectedBorderColor = tokens.accentPrimary
                    )
                )
                Surface(
                    color = tokens.accentPrimary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = AppIcons.Shield,
                            contentDescription = null,
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "VOLUME GUARD [SAFE]",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = aiAdaptiveEnabled,
                    onClick = { onToggleAiAdaptive(!aiAdaptiveEnabled) },
                    leadingIcon = {
                        Icon(
                            imageVector = AppIcons.AutoAwesome,
                            contentDescription = null,
                            tint = if (aiAdaptiveEnabled) tokens.accentSecondary else tokens.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(R.string.chip_ai_adaptive_short),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.20f),
                        selectedLabelColor = tokens.accentSecondary,
                        containerColor = tokens.elevatedSurface,
                        labelColor = tokens.textSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = aiAdaptiveEnabled,
                        borderColor = tokens.borderSubtle,
                        selectedBorderColor = tokens.accentSecondary
                    )
                )
                if (aiAdaptiveEnabled) {
                    Surface(
                        color = tokens.accentSecondary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "100% OFFLINE AI",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentSecondary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggleUiSounds),
                color = if (uiSoundsEnabled) tokens.elevatedSurface else tokens.cardSurface,
                shape = CircleShape,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (uiSoundsEnabled) tokens.accentSecondary.copy(alpha = 0.55f) else tokens.borderSubtle
                )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (uiSoundsEnabled) AppIcons.VolumeUp else AppIcons.VolumeOff,
                        contentDescription = stringResource(if (uiSoundsEnabled) R.string.cd_mute_sounds else R.string.cd_enable_sounds),
                        tint = if (uiSoundsEnabled) tokens.accentSecondary else tokens.textMuted,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenPrivacySheet),
                color = tokens.elevatedSurface,
                shape = CircleShape,
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = AppIcons.Shield,
                        contentDescription = stringResource(R.string.cd_privacy_security),
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .size(46.dp)
                    .springPressScale(powerInteraction, pressedScale = 0.90f, reducedMotion = reducedMotion)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = powerInteraction,
                        indication = null,
                        onClick = onToggleDsp
                    ),
                color = if (dspEnabled) tokens.accentPrimary.copy(alpha = 0.18f) else tokens.cardSurface,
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
                        modifier = Modifier.size(24.dp)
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
private fun LaunchLoadingOverlay(
    progress: Float,
    accentColor: Color
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0F0F11), Color(0xFF161618))
                )
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_splash_logo),
                contentDescription = "Equiliser Pro",
                modifier = Modifier.size(92.dp)
            )
            Text(
                text = "Equiliser Pro",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = Color(0xFFF2F7FA)
            )
            Text(
                text = "v${com.equiliser.dsp.BuildConfig.VERSION_NAME} • Offline Adaptive DSP",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF8EA0B2)
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 34.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Initializing DSP Engine...",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFB6C2CF)
                )
                Text(
                    text = "${(clamped * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                val thumbSize = 14.dp
                val travelWidth = (maxWidth - thumbSize).coerceAtLeast(0.dp)
                val thumbOffset = travelWidth * clamped

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF26262B))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(clamped.coerceAtLeast(0.02f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(accentColor, Color(0xFFFF7A33))
                                )
                            )
                    )
                }

                Box(
                    modifier = Modifier
                        .offset(x = thumbOffset)
                        .size(thumbSize)
                        .clip(CircleShape)
                        .background(Color.White)
                        .padding(3.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
        }
    }
}
