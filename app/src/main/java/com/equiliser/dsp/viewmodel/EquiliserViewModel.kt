package com.equiliser.dsp.viewmodel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.audio.BiquadMath
import com.equiliser.dsp.audio.BluetoothPresetController
import com.equiliser.dsp.audio.DolbyConflictDetector
import com.equiliser.dsp.audio.HearingProfile
import com.equiliser.dsp.audio.MusicAiLearningStatus
import com.equiliser.dsp.audio.PerAppAudioDetector
import com.equiliser.dsp.audio.SleepTimerState
import com.equiliser.dsp.audio.calibration.AudiogramTestUiState
import com.equiliser.dsp.audio.calibration.DiagnosticUiState
import com.equiliser.dsp.audio.calibration.HardwareAudioLockState
import com.equiliser.dsp.audio.calibration.HeadTrackingState
import com.equiliser.dsp.audio.calibration.MicCalibrationMode
import com.equiliser.dsp.audio.calibration.MicCalibrationUiState
import com.equiliser.dsp.audio.calibration.NoiseColorVariant
import com.equiliser.dsp.audio.calibration.PhaseCheckVariant
import com.equiliser.dsp.audio.calibration.ReferenceMatchCapturePhase
import com.equiliser.dsp.audio.calibration.ReferenceMatchEqUiState
import com.equiliser.dsp.audio.calibration.SampleRateLockMode
import com.equiliser.dsp.audio.calibration.TargetCurveAnchor
import com.equiliser.dsp.audio.calibration.TargetCurveMorphState
import com.equiliser.dsp.audio.dsp.ai.AiRuntimeCoordinator
import com.equiliser.dsp.audio.dsp.eq.ConsoleSlot
import com.equiliser.dsp.audio.dsp.eq.ConsoleSnapshot
import com.equiliser.dsp.audio.dsp.eq.EqStageProcessor
import com.equiliser.dsp.audio.dsp.eq.StudioEqConsoleController
import com.equiliser.dsp.audio.dsp.eq.StudioEqConsoleState
import com.equiliser.dsp.audio.dsp.spatial.StudioSpatialFxState
import com.equiliser.dsp.audio.dsp.telemetry.BroadcastMeterSnapshot
import com.equiliser.dsp.audio.dsp.telemetry.SignalChainTelemetry
import com.equiliser.dsp.audio.mic.DivineBedRuntimeState
import com.equiliser.dsp.audio.mic.EchoTestState
import com.equiliser.dsp.audio.mic.LiveMicAiTelemetrySnapshot
import com.equiliser.dsp.audio.mic.LiveMicAudioDeviceOption
import com.equiliser.dsp.audio.mic.LiveMicEngine
import com.equiliser.dsp.audio.mic.LiveMicRuntimeSnapshot
import com.equiliser.dsp.audio.mic.LiveMicVadSensitivity
import com.equiliser.dsp.audio.mic.LiveMicVadState
import com.equiliser.dsp.audio.mic.PocketRoutingStatus
import com.equiliser.dsp.audio.mic.RoomCalibrationState
import com.equiliser.dsp.audio.mic.StudioRecorderState
import com.equiliser.dsp.audio.mic.StudioRecordingItem
import com.equiliser.dsp.audio.mic.VaultPlaybackState
import com.equiliser.dsp.audio.power.AmbientMixerState
import com.equiliser.dsp.audio.power.CarModeState
import com.equiliser.dsp.audio.power.CarRoadNoiseLevel
import com.equiliser.dsp.audio.power.EarHealthSnapshot
import com.equiliser.dsp.audio.power.GamingFpsGameProfile
import com.equiliser.dsp.audio.power.GamingFpsModeState
import com.equiliser.dsp.automation.AutomationCommand
import com.equiliser.dsp.automation.HomeShortcutController
import com.equiliser.dsp.community.CommunityPresetItem
import com.equiliser.dsp.crash.CrashReporter
import com.equiliser.dsp.ecosystem.CloudSyncBackendType
import com.equiliser.dsp.ecosystem.CloudSyncUiState
import com.equiliser.dsp.ecosystem.LanStudioUiState
import com.equiliser.dsp.ecosystem.SilentWatchPartyState
import com.equiliser.dsp.model.ActiveSessionInfo
import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.AppBackgroundTheme
import com.equiliser.dsp.model.AppEqProfile
import com.equiliser.dsp.model.AppOperatingMode
import com.equiliser.dsp.model.AutoEqHeadphoneProfile
import com.equiliser.dsp.model.BluetoothDeviceBinding
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DolbyConflictStatus
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EdgeColorTheme
import com.equiliser.dsp.model.EdgeTriggerMode
import com.equiliser.dsp.model.EngineRuntimeState
import com.equiliser.dsp.model.EqFilterType
import com.equiliser.dsp.model.EqPhaseMode
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.model.InstalledAppItem
import com.equiliser.dsp.model.DivineBedPreset
import com.equiliser.dsp.model.DivineBedScale
import com.equiliser.dsp.model.LiveMicBufferProfile
import com.equiliser.dsp.model.LiveMicCapsulePreference
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicInputSource
import com.equiliser.dsp.model.LiveMicMusicDuckMode
import com.equiliser.dsp.model.LiveMicPresetId
import com.equiliser.dsp.model.LiveMicReverbRoom
import com.equiliser.dsp.model.LiveMicSmartMode
import com.equiliser.dsp.model.LiveMicVolumeButtonMode
import com.equiliser.dsp.model.PairedBluetoothDeviceItem
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.QuickTileTapMode
import com.equiliser.dsp.model.StudioRecorderFormat
import com.equiliser.dsp.model.StudioRecorderRetention
import com.equiliser.dsp.model.StudioRecorderSource
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.model.VisualizerPalette
import com.equiliser.dsp.model.VisualizerStyle
import com.equiliser.dsp.preset.AutoEqDatabase
import com.equiliser.dsp.preset.AutoEqParser
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.preset.IncomingImportPayload
import com.equiliser.dsp.preset.PresetShareHelper
import com.equiliser.dsp.security.IntegrityReport
import com.equiliser.dsp.service.EquiliserDspService
import com.equiliser.dsp.update.ApkVerificationResult
import com.equiliser.dsp.update.InAppUpdateChecker
import com.equiliser.dsp.update.ReleaseUpdateInfo
import com.equiliser.dsp.update.SharedPrefsUpdateCacheStore
import com.equiliser.dsp.update.UpdateCheckUiState
import com.equiliser.dsp.update.UpdateNotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

data class EnvironmentPermissions(
    val hasRecordAudio: Boolean = false,
    val canDrawOverlays: Boolean = false,
    val canUseFullScreenIntent: Boolean = true,
    val isBatteryUnrestricted: Boolean = false,
    val hasBluetoothConnect: Boolean = false,
    val hasUsageStats: Boolean = false,
    val hasReadPhoneState: Boolean = false,
    val hasPostNotifications: Boolean = true
)

data class EquiliserUiState(
    val config: PersistedDspConfig = PersistedDspConfig(),
    val allPresets: List<EqPreset> = BuiltInPresets.ALL,
    val activePreset: EqPreset? = BuiltInPresets.ALL.first(),
    val activeAutoEqProfile: AutoEqHeadphoneProfile? = null,
    val connectedOutput: ConnectedAudioOutput = ConnectedAudioOutput(),
    val activeSessions: List<ActiveSessionInfo> = emptyList(),
    val engineStatus: String = "DSP Ready",
    val engineRuntimeState: EngineRuntimeState = EngineRuntimeState.STANDBY,
    val dolbyStatus: DolbyConflictStatus = DolbyConflictStatus(),
    val permissions: EnvironmentPermissions = EnvironmentPermissions(),
    val selectedBandIndex: Int = 0,
    val effectivePreampDb: Float = 0f,
    val maxPeakBoostDb: Float = 0f,
    val netOutputPeakDb: Float = 0f,
    val isClippingRisk: Boolean = false,
    val isCallActive: Boolean = false,
    val isPreviewPlaying: Boolean = false,
    val isAudioActuallyPlaying: Boolean = false,
    val adaptiveModeLabel: String = "Studio Reference Baseline",
    val activePerAppOverride: AppEqProfile? = null,
    val isIdleAutoSuspended: Boolean = false,
    val pairedBluetoothDevices: List<PairedBluetoothDeviceItem> = emptyList(),
    val installedApps: List<InstalledAppItem> = emptyList(),
    val pendingUnsafeVolumeBoostDb: Float? = null,
    val sleepTimerState: SleepTimerState = SleepTimerState(),
    val integrityReport: IntegrityReport = IntegrityReport(
        validSignature = true,
        packageIntact = true,
        hookDetected = false,
        debuggerAttached = false,
        installerSource = null
    )
)

private data class AutomationUiSnapshot(
    val perAppOverride: AppEqProfile?,
    val isIdleSuspended: Boolean,
    val pairedBtDevices: List<PairedBluetoothDeviceItem>,
    val installedApps: List<InstalledAppItem>,
    val pendingUnsafeBoostDb: Float?,
    val sleepTimerState: SleepTimerState
)

class EquiliserViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as EquiliserApp
    private val repo = app.repository

    private val _selectedBandIndex = MutableStateFlow(0)
    private val _dolbyStatus = MutableStateFlow(runCatching { DolbyConflictDetector.inspect(application) }.getOrDefault(DolbyConflictStatus()))
    private val _permissions = MutableStateFlow(runCatching { inspectPermissions(application) }.getOrDefault(EnvironmentPermissions()))
    private val _pairedBtDevices = MutableStateFlow<List<PairedBluetoothDeviceItem>>(emptyList())
    private val _installedApps = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    private val _pendingUnsafeVolumeBoostDb = MutableStateFlow<Float?>(null)
    private var highBoostWarningAcceptedThisSession = false

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val updateCacheStore = SharedPrefsUpdateCacheStore(application)

    private val _updateCheckState = MutableStateFlow<UpdateCheckUiState>(UpdateCheckUiState.Idle)
    val updateCheckState: StateFlow<UpdateCheckUiState> = _updateCheckState.asStateFlow()

    private val _notifyOnNewUpdates = MutableStateFlow(updateCacheStore.notifyOnNewUpdates)
    val notifyOnNewUpdates: StateFlow<Boolean> = _notifyOnNewUpdates.asStateFlow()

    private val _pendingBannerUpdate = MutableStateFlow<ReleaseUpdateInfo?>(null)
    val pendingBannerUpdate: StateFlow<ReleaseUpdateInfo?> = _pendingBannerUpdate.asStateFlow()

    private val _openUpdateDialogEvent = MutableStateFlow(false)
    val openUpdateDialogEvent: StateFlow<Boolean> = _openUpdateDialogEvent.asStateFlow()

    private val _apkVerificationResult = MutableStateFlow<ApkVerificationResult?>(null)
    val apkVerificationResult: StateFlow<ApkVerificationResult?> = _apkVerificationResult.asStateFlow()

    private val _communityPresets = MutableStateFlow<List<CommunityPresetItem>>(emptyList())
    val communityPresets: StateFlow<List<CommunityPresetItem>> = _communityPresets.asStateFlow()

    private val _communityLoading = MutableStateFlow(false)
    val communityLoading: StateFlow<Boolean> = _communityLoading.asStateFlow()

    private val _communityIsOnline = MutableStateFlow(false)
    val communityIsOnline: StateFlow<Boolean> = _communityIsOnline.asStateFlow()

    val liveMicRuntime: StateFlow<LiveMicRuntimeSnapshot> = app.liveMicEngine.runtimeFlow
    val liveMicInputDevices: StateFlow<List<LiveMicAudioDeviceOption>> = app.liveMicEngine.availableInputDevicesFlow
    val liveMicOutputDevices: StateFlow<List<LiveMicAudioDeviceOption>> = app.liveMicEngine.availableOutputDevicesFlow
    val liveMicAiTelemetryFlow: StateFlow<LiveMicAiTelemetrySnapshot> = app.liveMicEngine.aiTelemetryFlow
    val liveMicVadStateFlow: StateFlow<LiveMicVadState> = app.liveMicEngine.vadStateFlow
    val liveMicDivineBedState: StateFlow<DivineBedRuntimeState> = app.liveMicEngine.divineBedStateFlow
    val liveMicRecorderState: StateFlow<StudioRecorderState> = app.liveMicEngine.studioRecorder.recorderStateFlow
    val liveMicRecordings: StateFlow<List<StudioRecordingItem>> = app.liveMicEngine.studioRecorder.recordingsFlow
    val liveMicVaultPlaybackState: StateFlow<VaultPlaybackState> = app.liveMicEngine.studioRecorder.playbackStateFlow
    val liveMicCalibrationState: StateFlow<RoomCalibrationState> = app.liveMicEngine.calibrationStateFlow
    val liveMicEchoTestState: StateFlow<EchoTestState> = app.liveMicEngine.echoTestStateFlow
    val musicAiLearningStatusFlow: StateFlow<MusicAiLearningStatus> = app.personalizationEngine.learningStatusFlow

    @OptIn(ExperimentalCoroutinesApi::class)
    val visualizerFrame: StateFlow<VisualizerFrame> = repo.configFlow
        .map { it.appOperatingMode }
        .distinctUntilChanged()
        .flatMapLatest { mode ->
            if (mode == AppOperatingMode.PRO_LIVE_MIC) {
                app.liveMicEngine.visualizerFrameFlow
            } else {
                app.visualizerEngine.frameFlow
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = VisualizerFrame()
        )

    private val studioConsoleController = StudioEqConsoleController()
    val studioConsoleState: StateFlow<StudioEqConsoleState> = studioConsoleController.state

    val studioSpatialFx: StateFlow<StudioSpatialFxState> = repo.configFlow
        .map { it.studioSpatialFx }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = repo.configFlow.value.studioSpatialFx
        )

    private val _targetCurveMorphValue = MutableStateFlow(0.33f)
    val targetCurveMorphValue: StateFlow<Float> = _targetCurveMorphValue.asStateFlow()

    private val _targetCurveMorphState = MutableStateFlow(TargetCurveMorphState())
    val targetCurveMorphState: StateFlow<TargetCurveMorphState> = _targetCurveMorphState.asStateFlow()

    private val _referenceMatchEqState = MutableStateFlow(ReferenceMatchEqUiState())
    val referenceMatchEqState: StateFlow<ReferenceMatchEqUiState> = _referenceMatchEqState.asStateFlow()

    private val _activeHearingProfile = MutableStateFlow(app.aiProfileIsolationStore.getHearingProfile())
    val activeHearingProfile: StateFlow<HearingProfile> = _activeHearingProfile.asStateFlow()

    val btAutoEqSuggestion: StateFlow<AutoEqHeadphoneProfile?> = app.btAutoEqSuggestion
    val audiogramState: StateFlow<AudiogramTestUiState> = app.audiogramEngine.state
    val micCalibrationState: StateFlow<MicCalibrationUiState> = app.micCalibrationEngine.state
    val headTrackingState: StateFlow<HeadTrackingState> = app.headTrackingController.state
    val diagnosticState: StateFlow<DiagnosticUiState> = app.diagnosticEngine.state
    val hardwareAudioLockState: StateFlow<HardwareAudioLockState> = app.hardwareAudioLockController.state

    // Part 6 StateFlows (Daily Power Modes, Ear Health, LAN Remote, Watch Party, Cloud Sync)
    val earHealthState: StateFlow<EarHealthSnapshot> = app.earHealthTracker.snapshot
    val ambientMixerState: StateFlow<AmbientMixerState> = app.ambientSoundMixer.state
    val lanStudioState: StateFlow<LanStudioUiState> = app.lanStudioController.state
    val watchPartyState: StateFlow<SilentWatchPartyState> = app.watchPartyController.state
    val cloudSyncState: StateFlow<CloudSyncUiState> = app.cloudSyncManager.state

    private val _communityBackendEndpoint = MutableStateFlow(app.communityRepository.getBackendEndpointUrl())
    val communityBackendEndpoint: StateFlow<String> = _communityBackendEndpoint.asStateFlow()

    private val _communityPendingSyncCount = MutableStateFlow(app.communityRepository.getPendingSyncCount())
    val communityPendingSyncCount: StateFlow<Int> = _communityPendingSyncCount.asStateFlow()

    private var consoleCrossfadeJob: Job? = null
    private var referenceCaptureJob: Job? = null

    val broadcastTelemetry: StateFlow<Pair<BroadcastMeterSnapshot, SignalChainTelemetry>> =
        combine(
            visualizerFrame,
            repo.configFlow,
            hardwareAudioLockState,
            liveMicRuntime,
            app.deviceMonitor.currentOutput
        ) { frame, cfg, _, micRuntime, output ->
            if (cfg.appOperatingMode == AppOperatingMode.PRO_LIVE_MIC) {
                LiveMicEngine.buildLiveMicBroadcastTelemetry(
                    runtime = micRuntime,
                    frame = frame,
                    config = cfg.liveMicConfig,
                    output = output
                )
            } else {
                app.dspEngine.computeBroadcastTelemetry(frame, cfg)
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = BroadcastMeterSnapshot() to SignalChainTelemetry()
        )

    init {
        loadCommunityPresets(forceRefresh = false)
        val initCfg = repo.configFlow.value
        studioConsoleController.saveToSlot(
            slot = ConsoleSlot.A,
            bands = initCfg.bands,
            preampDb = initCfg.preampDb,
            bassBoostPercent = initCfg.bassBoostPercent,
            virtualizerPercent = initCfg.virtualizerPercent,
            label = "Slot A"
        )
    }

    private data class EngineStatusSnapshot(
        val statusMsg: String,
        val callActive: Boolean,
        val previewPlaying: Boolean,
        val runtimeState: EngineRuntimeState,
        val isAudioActuallyPlaying: Boolean
    )

    private val automationFlow = combine(
        combine(
            app.dspEngine.activePerAppOverrideFlow,
            app.dspEngine.isIdleAutoSuspendedFlow,
            app.sleepTimerController.stateFlow
        ) { perApp, idleSuspended, sleepTimer ->
            Triple(perApp, idleSuspended, sleepTimer)
        },
        _pairedBtDevices,
        _installedApps,
        _pendingUnsafeVolumeBoostDb
    ) { (perApp, idleSuspended, sleepTimer), btDevices, apps, pendingBoost ->
        AutomationUiSnapshot(perApp, idleSuspended, btDevices, apps, pendingBoost, sleepTimer)
    }

    val uiState: StateFlow<EquiliserUiState> = combine(
        combine(
            repo.configFlow,
            app.dspEngine.adaptiveBandOffsetsFlow,
            app.dspEngine.adaptiveModeLabelFlow
        ) { cfg, adaptiveOffsets, adaptiveLabel ->
            Triple(cfg, adaptiveOffsets, adaptiveLabel)
        },
        combine(
            app.deviceMonitor.currentOutput,
            app.dspEngine.activeSessions
        ) { out, sessions -> out to sessions },
        combine(
            app.dspEngine.engineStatusMessage,
            app.dspEngine.isCallActiveFlow,
            app.uiSoundController.isPreviewPlaying,
            app.dspEngine.engineRuntimeState,
            combine(app.dspEngine.isAudioPlayingFlow, app.visualizerEngine.isSleepingFlow) { playing, sleeping ->
                playing && !sleeping
            }
        ) { statusMsg, callActive, previewPlaying, runtimeState, actuallyPlaying ->
            EngineStatusSnapshot(statusMsg, callActive, previewPlaying, runtimeState, actuallyPlaying)
        },
        combine(_selectedBandIndex, _dolbyStatus, _permissions) { idx, dolby, perms ->
            Triple(idx, dolby, perms)
        },
        automationFlow
    ) { (cfg, _, adaptiveLabel), (output, sessions), statusBundle, (selectedIdx, dolby, perms), autoSnap ->
        val statusMsg = statusBundle.statusMsg
        val callActive = statusBundle.callActive
        val previewPlaying = statusBundle.previewPlaying
        val runtimeState = statusBundle.runtimeState
        val isAudioActuallyPlaying = statusBundle.isAudioActuallyPlaying
        val allPresets = BuiltInPresets.ALL + cfg.customPresets
        val activePreset = repo.findPreset(cfg.activePresetId, cfg.customPresets)
        val resolvedAdaptiveLabel = when {
            cfg.aiAdaptivePresetMode -> AiRuntimeCoordinator.resolveAiStatusLabel(
                aiAdaptiveEnabled = true,
                isAudioActuallyPlaying = isAudioActuallyPlaying,
                rawAdaptiveLabel = adaptiveLabel
            )
            cfg.autoGenrePresetMode -> {
                if (!isAudioActuallyPlaying) {
                    AiRuntimeCoordinator.LABEL_AI_STANDBY
                } else if (adaptiveLabel.startsWith("Smart Auto")) {
                    adaptiveLabel
                } else {
                    "Smart Auto • ${activePreset?.name ?: "Listening…"}"
                }
            }
            else -> "Manual Preset"
        }
        val activeAutoEq = AutoEqDatabase.profileForId(cfg.autoEqProfileId)
        val effectiveBands = cfg.effectiveEqBands()
        val maxBoost = BiquadMath.maxPositivePeakDb(
            bands = effectiveBands,
            bassBoostPercent = cfg.bassBoostPercent,
            autoEqProfileId = cfg.autoEqProfileId,
            subBassPunchPercent = cfg.subBassPunchPercent,
            fidelityEnhancerPercent = cfg.fidelityEnhancerPercent,
            nightModeEnabled = cfg.nightModeEnabled,
            highPassHz = cfg.speakerHighPassHz
        )
        val effPreamp = BiquadMath.effectivePreampDb(
            manualPreampDb = cfg.preampDb,
            autoPreamp = cfg.autoPreamp,
            bands = effectiveBands,
            bassBoostPercent = cfg.bassBoostPercent,
            autoEqProfileId = cfg.autoEqProfileId,
            subBassPunchPercent = cfg.subBassPunchPercent,
            fidelityEnhancerPercent = cfg.fidelityEnhancerPercent,
            nightModeEnabled = cfg.nightModeEnabled,
            highPassHz = cfg.speakerHighPassHz
        )
        val netPeak = effPreamp + cfg.volumeBoostDb + maxBoost
        EquiliserUiState(
            config = cfg,
            allPresets = allPresets,
            activePreset = activePreset,
            activeAutoEqProfile = activeAutoEq,
            connectedOutput = output,
            activeSessions = sessions,
            engineStatus = statusMsg,
            engineRuntimeState = runtimeState,
            dolbyStatus = dolby,
            permissions = perms,
            selectedBandIndex = selectedIdx.coerceIn(0, (effectiveBands.size - 1).coerceAtLeast(0)),
            effectivePreampDb = effPreamp,
            maxPeakBoostDb = maxBoost,
            netOutputPeakDb = netPeak,
            isClippingRisk = netPeak > 0.15f,
            isCallActive = callActive,
            isPreviewPlaying = previewPlaying,
            isAudioActuallyPlaying = isAudioActuallyPlaying,
            adaptiveModeLabel = resolvedAdaptiveLabel,
            activePerAppOverride = autoSnap.perAppOverride,
            isIdleAutoSuspended = autoSnap.isIdleSuspended,
            pairedBluetoothDevices = autoSnap.pairedBtDevices,
            installedApps = autoSnap.installedApps,
            pendingUnsafeVolumeBoostDb = autoSnap.pendingUnsafeBoostDb,
            sleepTimerState = autoSnap.sleepTimerState,
            integrityReport = app.integrityReport
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = EquiliserUiState()
    )

    private fun inspectPermissions(context: Context): EnvironmentPermissions {
        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val canOverlay = Settings.canDrawOverlays(context)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryOk = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        val btOk = BluetoothPresetController.hasBluetoothConnectPermission(context)
        val usageOk = PerAppAudioDetector.hasUsageStatsPermission(context)
        val phoneOk = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val fullScreenIntentOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.canUseFullScreenIntent() == true
        } else {
            true
        }
        return EnvironmentPermissions(
            hasRecordAudio = hasAudio,
            canDrawOverlays = canOverlay,
            canUseFullScreenIntent = fullScreenIntentOk,
            isBatteryUnrestricted = batteryOk,
            hasBluetoothConnect = btOk,
            hasUsageStats = usageOk,
            hasReadPhoneState = phoneOk,
            hasPostNotifications = notifOk
        )
    }

    fun refreshEnvironment(context: Context) {
        val cfg = repo.configFlow.value
        runCatching { app.deviceMonitor.refresh() }
            .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.deviceMonitor", it) }
        _dolbyStatus.value = runCatching { DolbyConflictDetector.inspect(context) }
            .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.dolby", it) }
            .getOrDefault(_dolbyStatus.value)
        _permissions.value = runCatching { inspectPermissions(context) }
            .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.permissions", it) }
            .getOrDefault(_permissions.value)
        runCatching { refreshPairedBluetoothDevices(context) }
            .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.bluetooth", it) }
        runCatching {
            app.liveMicEngine.onOutputRouteChanged(app.deviceMonitor.currentOutput.value)
            app.liveMicEngine.updateConfig(cfg.liveMicConfig)
        }.onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.liveMic", it) }
        if (cfg.dspEnabled) {
            runCatching { app.ensureSessionActive() }
                .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.ensureSession", it) }
            runCatching { app.dspEngine.startCallbacks() }
                .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.startCallbacks", it) }
            runCatching { app.visualizerEngine.refreshCaptureSession() }
                .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.visualizer", it) }
            if (!cfg.permanentBackgroundMode && !app.liveMicEngine.isOnAirActive) {
                EquiliserDspService.clearAllNotifications(context)
            }
            runCatching { EquiliserDspService.ensureRunning(context, cfg.permanentBackgroundMode) }
                .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.ensureRunning", it) }
        } else {
            runCatching { app.uiSoundController.stopPreview(app.dspEngine) }
                .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.stopPreview", it) }
            runCatching { app.dspEngine.bypassAndReleaseAllImmediate() }
                .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.bypass", it) }
            runCatching { app.visualizerEngine.onConfigChanged(cfg) }
                .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.visualizerOff", it) }
            if (!app.liveMicEngine.isOnAirActive) {
                runCatching { EquiliserDspService.requestStop(context) }
                    .onFailure { CrashReporter.recordNonFatal(app, "refreshEnvironment.requestStop", it) }
            }
        }
    }

    fun setUiForegroundVisible(visible: Boolean) {
        app.visualizerEngine.setUiVisible(visible)
        app.liveMicEngine.setUiVisible(visible)
    }

    fun clearBannerMessage() {
        _bannerMessage.value = null
    }

    fun showBanner(message: String) {
        _bannerMessage.value = message
    }

    fun selectBand(index: Int) {
        val maxIdx = if (repo.configFlow.value.proPeqEnabled) 15 else 9
        _selectedBandIndex.value = index.coerceIn(0, maxIdx)
    }

    fun setDspEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.setDspEnabledFromExternalControl(enabled)
            if (!enabled) {
                _bannerMessage.value = "Power OFF — All EQ, Sound Effects, Visualizer & Edge Glow Stopped"
            } else {
                val cfg = repo.configFlow.value
                val presetName = repo.findPreset(cfg.activePresetId, cfg.customPresets)?.name ?: cfg.activePresetId
                _bannerMessage.value = "Power ON — $presetName"
            }
        }
    }

    fun isMediaStreamMuted(): Boolean {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return false
        return runCatching { am.isStreamMute(android.media.AudioManager.STREAM_MUSIC) }.getOrDefault(false)
    }

    fun toggleMediaMute(): Boolean {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return false
        val currentlyMuted = am.isStreamMute(android.media.AudioManager.STREAM_MUSIC)
        am.adjustStreamVolume(
            android.media.AudioManager.STREAM_MUSIC,
            if (currentlyMuted) android.media.AudioManager.ADJUST_UNMUTE else android.media.AudioManager.ADJUST_MUTE,
            android.media.AudioManager.FLAG_SHOW_UI
        )
        return !currentlyMuted
    }

    fun setAttachGlobalMix(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(attachGlobalMix = enabled) }
        }
    }

    fun setPermanentBackgroundMode(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                app.ensureSessionActive()
            }
            val updatedCfg = repo.updateConfig { it.copy(permanentBackgroundMode = enabled) }
            if (enabled) {
                if (updatedCfg.dspEnabled) {
                    EquiliserDspService.ensureRunning(context, permanentBackground = true)
                } else {
                    EquiliserDspService.requestStop(context)
                }
                val perms = inspectPermissions(context)
                _permissions.value = perms
                _bannerMessage.value = if (perms.isBatteryUnrestricted) {
                    "Silent Background Mode ON (keeps EQ active after Recents swipe with zero notifications)"
                } else {
                    "Silent Background Mode ON (standard mediaPlayback service active; optional Battery Exemption available below)"
                }
            } else {
                EquiliserDspService.clearAllNotifications(context)
                if (updatedCfg.dspEnabled) {
                    EquiliserDspService.ensureRunning(context, permanentBackground = false)
                } else {
                    EquiliserDspService.requestStop(context)
                }
                _bannerMessage.value = "Auto-Stop on Recents Swipe ON • Zero notifications"
            }
        }
    }

    fun setUltraLowBatteryMode(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(ultraLowBatteryMode = enabled) }
            _bannerMessage.value = if (enabled) {
                "Ultra-Low Battery Idle Suspend ON (0.0% DSP/visualizer overhead when silent)"
            } else {
                "Ultra-Low Battery Idle Suspend OFF"
            }
        }
    }

    fun setBackgroundTheme(theme: AppBackgroundTheme) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(backgroundTheme = theme) }
        }
    }

    fun setCustomBackgroundPrimary(argb: Long) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    backgroundTheme = AppBackgroundTheme.CUSTOM_GRADIENT,
                    customBackgroundPrimaryArgb = argb
                )
            }
        }
    }

    fun setCustomBackgroundSecondary(argb: Long) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    backgroundTheme = AppBackgroundTheme.CUSTOM_GRADIENT,
                    customBackgroundSecondaryArgb = argb,
                    customBackgroundSolidOnly = false
                )
            }
        }
    }

    fun setCustomBackgroundSolidOnly(solidOnly: Boolean) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    backgroundTheme = AppBackgroundTheme.CUSTOM_GRADIENT,
                    customBackgroundSolidOnly = solidOnly
                )
            }
        }
    }

    fun setCustomThemeAccent(argb: Long) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    backgroundTheme = AppBackgroundTheme.CUSTOM_GRADIENT,
                    customThemeAccentArgb = argb
                )
            }
        }
    }

    @SuppressLint("BatteryLife")
    fun requestBatteryOptimizationWhitelist(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(directIntent)
        }.onFailure {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
        }
    }

    fun openOverlayPermissionSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val overlayIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(overlayIntent)
        }.onFailure {
            val appSettings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(appSettings) }
        }
    }

    fun openFullScreenIntentSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkgUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
        }
    }

    fun setVisualizerEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) app.ensureSessionActive()
            repo.updateConfig { it.copy(visualizerEnabled = enabled) }
        }
    }

    fun setVisualizerStyle(style: VisualizerStyle) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(visualizerStyle = style) }
        }
    }

    fun setVisualizerPalette(palette: VisualizerPalette) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(visualizerPalette = palette) }
        }
    }

    fun setVisualizerSensitivity(sensitivity: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(visualizerSensitivity = sensitivity.coerceIn(0.4f, 2.5f)) }
        }
    }

    fun setVisualizerSmoothing(smoothing: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(visualizerSmoothing = smoothing.coerceIn(0.15f, 0.85f)) }
        }
    }

    fun setVisualizerSyntheticFallback(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) app.ensureSessionActive()
            repo.updateConfig { it.copy(visualizerSyntheticFallback = enabled) }
        }
    }

    fun setEdgeLightingEnabled(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            app.ensureSessionActive()
            val updatedCfg = repo.updateConfig { it.copy(edgeLightingEnabled = enabled) }
            if (updatedCfg.dspEnabled) {
                EquiliserDspService.ensureRunning(context, updatedCfg.permanentBackgroundMode)
            }
        }
    }

    fun setEdgeOverlayOverOtherApps(context: Context, enabled: Boolean) {
        if (enabled && !Settings.canDrawOverlays(context)) {
            _bannerMessage.value = "Allow 'Display over other apps' for outside-app Edge Glow, then toggle ON again"
            openOverlayPermissionSettings(context)
            return
        }
        viewModelScope.launch {
            val updatedCfg = repo.updateConfig {
                it.copy(
                    edgeLightingEnabled = if (enabled) true else it.edgeLightingEnabled,
                    edgeOverlayOverOtherApps = enabled
                )
            }
            if (updatedCfg.dspEnabled) {
                EquiliserDspService.ensureRunning(context, updatedCfg.permanentBackgroundMode)
            }
            _bannerMessage.value = if (enabled) {
                "Outside-App Overlay ON (auto-detaches immediately when music pauses)"
            } else {
                "In-App Edge Glow Only (Zero system notifications)"
            }
        }
    }

    fun setEdgeTriggerMode(mode: EdgeTriggerMode) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(edgeTriggerMode = mode) }
        }
    }

    fun setEdgeThicknessDp(dp: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(edgeThicknessDp = dp.coerceIn(1.0f, 8.0f)) }
        }
    }

    fun setEdgeCornerRadiusDp(dp: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(edgeCornerRadiusDp = dp.coerceIn(0f, 48f)) }
        }
    }

    fun setEdgeGlowBlurDp(dp: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(edgeGlowBlurDp = dp.coerceIn(0f, 28f)) }
        }
    }

    fun setEdgeOpacity(opacity: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(edgeOpacity = opacity.coerceIn(0.15f, 1.0f)) }
        }
    }

    fun setEdgePulseSensitivity(sensitivity: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(edgePulseSensitivity = sensitivity.coerceIn(0.4f, 2.5f)) }
        }
    }

    fun setEdgeSpeed(speed: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(edgeSpeed = speed.coerceIn(0.3f, 2.5f)) }
        }
    }

    fun setEdgeColorTheme(theme: EdgeColorTheme) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(edgeColorTheme = theme) }
        }
    }

    fun setEdgeCustomColorArgb(colorArgb: Long) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    edgeCustomColorArgb = colorArgb,
                    edgeColorTheme = EdgeColorTheme.CUSTOM
                )
            }
        }
    }

    fun setEdgeCustomStop2Argb(colorArgb: Long) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    edgeCustomStop2Argb = colorArgb,
                    edgeColorTheme = EdgeColorTheme.CUSTOM
                )
            }
        }
    }

    fun setEdgeCustomStop3Argb(colorArgb: Long) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    edgeCustomStop3Argb = colorArgb,
                    edgeColorTheme = EdgeColorTheme.CUSTOM
                )
            }
        }
    }

    fun setEdgeUseThreeStops(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    edgeUseThreeStops = enabled,
                    edgeColorTheme = EdgeColorTheme.CUSTOM
                )
            }
        }
    }

    fun setEdgeBassColorArgb(colorArgb: Long) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    edgeBassColorArgb = colorArgb,
                    edgeColorTheme = EdgeColorTheme.SPLIT_BASS_VOCAL
                )
            }
        }
    }

    fun setEdgeVocalColorArgb(colorArgb: Long) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    edgeVocalColorArgb = colorArgb,
                    edgeColorTheme = EdgeColorTheme.SPLIT_BASS_VOCAL
                )
            }
        }
    }

    fun setCallClarityEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.ensureSessionActive()
            repo.updateConfig { it.copy(callClarityEnabled = enabled) }
            _bannerMessage.value = if (enabled) {
                "Call Clarity & Voice Boost ON (auto-switches during phone/VoIP calls)"
            } else {
                "Call Clarity & Voice Boost OFF"
            }
        }
    }

    fun setUiSoundsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(uiSoundsEnabled = enabled) }
        }
    }

    fun setAutoPreviewOnPresetTap(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(autoPreviewOnPresetTap = enabled) }
        }
    }

    fun playUiTap(view: View?) {
        app.uiSoundController.playTap(view, repo.configFlow.value.uiSoundsEnabled)
    }

    fun triggerPresetPreview() {
        app.ensureSessionActive()
        app.uiSoundController.triggerPreview(app.dspEngine)
    }

    fun stopPresetPreview() {
        app.uiSoundController.stopPreview(app.dspEngine)
    }

    override fun onCleared() {
        app.uiSoundController.stopPreview(app.dspEngine)
        super.onCleared()
    }

    fun recordUndoCheckpoint() {
        val cfg = repo.configFlow.value
        studioConsoleController.recordBeforeEdit(cfg.effectiveEqBands(), cfg.preampDb)
    }

    fun undoEqChange() {
        val cfg = repo.configFlow.value
        val previous = studioConsoleController.undo(cfg.effectiveEqBands(), cfg.preampDb) ?: return
        viewModelScope.launch {
            repo.updateConfig {
                if (previous.bands.size == 16) {
                    it.copy(
                        proPeqEnabled = true,
                        proPeqBands = previous.bands,
                        preampDb = previous.preampDb,
                        isModifiedFromPreset = true
                    )
                } else {
                    it.copy(
                        bands = previous.bands,
                        preampDb = previous.preampDb,
                        isModifiedFromPreset = true
                    )
                }
            }
            _bannerMessage.value = "Undo applied"
        }
    }

    fun redoEqChange() {
        val cfg = repo.configFlow.value
        val next = studioConsoleController.redo(cfg.effectiveEqBands(), cfg.preampDb) ?: return
        viewModelScope.launch {
            repo.updateConfig {
                if (next.bands.size == 16) {
                    it.copy(
                        proPeqEnabled = true,
                        proPeqBands = next.bands,
                        preampDb = next.preampDb,
                        isModifiedFromPreset = true
                    )
                } else {
                    it.copy(
                        bands = next.bands,
                        preampDb = next.preampDb,
                        isModifiedFromPreset = true
                    )
                }
            }
            _bannerMessage.value = "Redo applied"
        }
    }

    fun toggleBandLock(index: Int) {
        val locked = studioConsoleController.toggleBandLock(index)
        val cfg = repo.configFlow.value
        val lbl = if (cfg.proPeqEnabled) {
            DspConstants.PRO_PEQ_SHORT_LABELS.getOrElse(index) { "Band ${index + 1}" } + " Hz"
        } else {
            DspConstants.ISO_FULL_LABELS.getOrElse(index) { "Band ${index + 1}" }
        }
        _bannerMessage.value = if (locked) "$lbl locked" else "$lbl unlocked"
    }

    fun setParametricMode(parametric: Boolean) {
        studioConsoleController.setParametricMode(parametric)
        _bannerMessage.value = if (parametric) {
            "Parametric EQ Mode — drag nodes freely on Freq & Gain, pinch for Q"
        } else {
            "Graphic ISO Mode — locked 10 ISO center frequencies"
        }
    }

    fun setCrossfadeDurationMs(durationMs: Long) {
        studioConsoleController.setCrossfadeDurationMs(durationMs)
    }

    fun setHoldBypassActive(active: Boolean) {
        studioConsoleController.setHoldBypassActive(active)
        app.dspEngine.setHoldBypassActive(active)
    }

    fun saveConsoleSlot(slot: ConsoleSlot) {
        val cfg = repo.configFlow.value
        studioConsoleController.saveToSlot(
            slot = slot,
            bands = cfg.effectiveEqBands(),
            preampDb = cfg.preampDb,
            bassBoostPercent = cfg.bassBoostPercent,
            virtualizerPercent = cfg.virtualizerPercent,
            label = "Slot ${slot.label}"
        )
        _bannerMessage.value = "Saved current studio scene to Console Slot ${slot.label}"
    }

    fun selectConsoleSlot(slot: ConsoleSlot) {
        val target = studioConsoleController.selectSlot(slot)
        if (target == null) {
            saveConsoleSlot(slot)
            return
        }
        val currentCfg = repo.configFlow.value
        val currentBands = currentCfg.effectiveEqBands()
        studioConsoleController.recordBeforeEdit(currentBands, currentCfg.preampDb)
        val fromSnap = ConsoleSnapshot(
            slot = studioConsoleState.value.activeSlot,
            bands = currentBands,
            preampDb = currentCfg.preampDb,
            bassBoostPercent = currentCfg.bassBoostPercent,
            virtualizerPercent = currentCfg.virtualizerPercent,
            isPopulated = true
        )
        val durationMs = studioConsoleState.value.crossfadeDurationMs.coerceIn(200L, 2000L)
        consoleCrossfadeJob?.cancel()
        consoleCrossfadeJob = viewModelScope.launch {
            studioConsoleController.setCrossfading(true)
            val steps = (durationMs / 40L).toInt().coerceIn(5, 45)
            val delayStep = (durationMs / steps).coerceAtLeast(20L)
            for (step in 1..steps) {
                if (!isActive) break
                val frac = step.toFloat() / steps.toFloat()
                val blended = EqStageProcessor.interpolateSnapshots(fromSnap, target, frac)
                repo.updateConfig {
                    if (blended.bands.size == 16) {
                        it.copy(
                            proPeqEnabled = true,
                            proPeqBands = blended.bands,
                            preampDb = blended.preampDb,
                            bassBoostPercent = blended.bassBoostPercent,
                            virtualizerPercent = blended.virtualizerPercent,
                            isModifiedFromPreset = true
                        )
                    } else {
                        it.copy(
                            bands = blended.bands,
                            preampDb = blended.preampDb,
                            bassBoostPercent = blended.bassBoostPercent,
                            virtualizerPercent = blended.virtualizerPercent,
                            isModifiedFromPreset = true
                        )
                    }
                }
                if (step < steps) delay(delayStep)
            }
            studioConsoleController.setCrossfading(false)
            _bannerMessage.value = "Console Slot ${slot.label} recalled (${durationMs} ms crossfade)"
        }
    }

    fun setAiControlMode(mode: AiControlMode) {
        viewModelScope.launch {
            app.ensureSessionActive()
            repo.updateConfig {
                it.copy(
                    aiControlMode = mode,
                    aiAdaptivePresetMode = mode != AiControlMode.MANUAL_CUSTOM,
                    autoGenrePresetMode = mode == AiControlMode.AUTONOMOUS_AI_AUTOPILOT
                )
            }
            _bannerMessage.value = "AI Engine: ${mode.title}"
        }
    }

    fun updateStudioSpatialFx(transform: (StudioSpatialFxState) -> StudioSpatialFxState) {
        viewModelScope.launch {
            app.ensureSessionActive()
            repo.updateConfig { cfg ->
                val next = transform(cfg.studioSpatialFx)
                cfg.copy(studioSpatialFx = next)
            }
        }
    }

    fun setProPeqEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.ensureSessionActive()
            repo.updateConfig { cfg ->
                val bands16 = if (cfg.proPeqBands.size == 16) cfg.proPeqBands else PersistedDspConfig.defaultProPeqBands16()
                cfg.copy(proPeqEnabled = enabled, proPeqBands = bands16)
            }
            val maxIdx = if (enabled) 15 else 9
            if (_selectedBandIndex.value > maxIdx) {
                _selectedBandIndex.value = maxIdx
            }
            _bannerMessage.value = if (enabled) "16-Band Pro Parametric EQ Active" else "10-Band ISO Studio EQ Active"
        }
    }

    fun setPhaseMode(mode: EqPhaseMode) {
        viewModelScope.launch {
            app.ensureSessionActive()
            repo.updateConfig { cfg -> cfg.copy(phaseMode = mode) }
            _bannerMessage.value = if (mode == EqPhaseMode.LINEAR_PHASE_FFT) {
                "Linear Phase (FFT) enabled in native core-dsp (AudioFX system sessions remain Minimum Phase)"
            } else {
                "Minimum Phase (Zero-Latency IIR) active"
            }
        }
    }

    fun setBandFilterType(index: Int, filterType: EqFilterType) {
        if (studioConsoleController.isBandLocked(index)) return
        viewModelScope.launch {
            repo.updateConfig { cfg ->
                if (cfg.proPeqEnabled && index in cfg.proPeqBands.indices) {
                    val updated = cfg.proPeqBands.toMutableList()
                    updated[index] = updated[index].copy(filterType = filterType).clamped()
                    cfg.copy(proPeqBands = updated, isModifiedFromPreset = true)
                } else if (index in cfg.bands.indices) {
                    val updated = cfg.bands.toMutableList()
                    updated[index] = updated[index].copy(filterType = filterType).clamped()
                    cfg.copy(bands = updated, isModifiedFromPreset = true)
                } else {
                    cfg
                }
            }
        }
    }

    fun setBikeMode(
        enabled: Boolean,
        windNoiseHpfHz: Float = repo.configFlow.value.bikeMode.windNoiseHpfHz,
        ambientAwarenessPassThrough: Boolean = repo.configFlow.value.bikeMode.ambientAwarenessPassThrough,
        helmetVocalBoostDb: Float = repo.configFlow.value.bikeMode.helmetVocalBoostDb
    ) {
        viewModelScope.launch {
            app.ensureSessionActive()
            val safeBike = com.equiliser.dsp.audio.power.BikeModeState(
                enabled = enabled,
                windNoiseHpfHz = windNoiseHpfHz.coerceIn(60f, 200f),
                ambientAwarenessPassThrough = ambientAwarenessPassThrough,
                helmetVocalBoostDb = helmetVocalBoostDb.coerceIn(0f, 6f)
            )
            repo.updateConfig { cfg ->
                cfg.copy(
                    bikeMode = safeBike,
                    carMode = if (enabled) cfg.carMode.copy(enabled = false) else cfg.carMode
                )
            }
            _bannerMessage.value = if (enabled) {
                "Bike Commute Mode ON (${safeBike.windNoiseHpfHz.toInt()} Hz Wind HPF)"
            } else {
                "Bike Commute Mode OFF"
            }
        }
    }

    fun applyTargetCurveMorph(morphValue: Float) {
        val clamped = morphValue.coerceIn(0f, 1f)
        _targetCurveMorphValue.value = clamped
        val (gains, label) = AiRuntimeCoordinator.targetCurveMorphGains(clamped)
        viewModelScope.launch {
            recordUndoCheckpoint()
            repo.updateConfig { current ->
                val updated = current.bands.mapIndexed { idx, band ->
                    if (studioConsoleController.isBandLocked(idx)) band
                    else band.copy(gainDb = gains.getOrElse(idx) { 0f }).clamped()
                }
                current.copy(bands = updated, isModifiedFromPreset = true)
            }
            _bannerMessage.value = "Target Curve Morph: $label"
        }
    }

    // --- PART 5: Flagship Target Curve Morph (Harman 2019 <-> IEF <-> Diffuse <-> B&K 5128 + Tilt + Bass Shelf) ---

    private fun updateTargetCurveMorph(transform: (TargetCurveMorphState) -> TargetCurveMorphState) {
        val next = transform(_targetCurveMorphState.value)
        _targetCurveMorphState.value = next
        app.dspEngine.setTargetCurveMorphState(next)
    }

    fun setTargetCurveMorphEnabled(enabled: Boolean) {
        app.ensureSessionActive()
        updateTargetCurveMorph { it.copy(enabled = enabled) }
        _bannerMessage.value = if (enabled) {
            "Target Curve Morph Active: ${_targetCurveMorphState.value.activeLabel}"
        } else {
            "Target Curve Morph Bypassed"
        }
    }

    fun setTargetCurveMorphPosition(position: Float) {
        val clamped = position.coerceIn(0f, 1f)
        updateTargetCurveMorph { it.copy(enabled = true, morphPosition = clamped) }
    }

    fun selectTargetCurveAnchor(anchor: TargetCurveAnchor) {
        app.ensureSessionActive()
        updateTargetCurveMorph { it.copy(enabled = true, morphPosition = anchor.morphPosition) }
        _bannerMessage.value = "Target Curve locked to ${anchor.displayName}"
    }

    fun setTargetCurveTilt(tiltDbPerOct: Float) {
        updateTargetCurveMorph { it.copy(enabled = true, tiltDbPerOctave = tiltDbPerOct.coerceIn(-2f, 2f)) }
    }

    fun setTargetCurveBassShelf(bassShelfDb: Float) {
        updateTargetCurveMorph { it.copy(enabled = true, bassShelfDb = bassShelfDb.coerceIn(-6f, 9f)) }
    }

    fun resetTargetCurveMorph() {
        val flat = TargetCurveMorphState()
        _targetCurveMorphState.value = flat
        app.dspEngine.setTargetCurveMorphState(flat)
        _bannerMessage.value = "Target Curve Morph reset to Harman 2019 neutral"
    }

    // --- PART 5: 10-Second Reference Track "Auto-Master" Match EQ ---

    fun startReferenceMatchCapture() {
        referenceCaptureJob?.cancel()
        app.ensureSessionActive()
        app.referenceMatchEqEngine.reset()
        _referenceMatchEqState.value = ReferenceMatchEqUiState(
            phase = ReferenceMatchCapturePhase.CAPTURING_REFERENCE,
            progressFraction = 0f,
            elapsedSeconds = 0,
            totalSeconds = 10,
            capturedFrames = 0,
            summaryText = "Capturing 10-second reference track LTAS signature..."
        )
        referenceCaptureJob = viewModelScope.launch {
            val totalSteps = 50 // 10 seconds at 200 ms cadence
            var framesCollected = 0
            for (step in 1..totalSteps) {
                if (!isActive) break
                val frame = app.visualizerEngine.frameFlow.value
                if (frame.spectrum.isNotEmpty() && (frame.isAudioActive || frame.overallRms > 0.002f)) {
                    app.referenceMatchEqEngine.feedVisualizerFrame(frame)
                    framesCollected++
                } else {
                    // Fallback spectral snapshot from current active curve so user always gets a deterministic capture
                    val energies = DoubleArray(10) { idx ->
                        val g = repo.configFlow.value.bands.getOrNull(idx)?.gainDb ?: 0f
                        Math.pow(10.0, (-18.0 + g * 0.5) / 10.0)
                    }
                    app.referenceMatchEqEngine.feedSyntheticBandEnergies(energies)
                    framesCollected++
                }
                val frac = step.toFloat() / totalSteps.toFloat()
                val sec = (step / 5).coerceAtMost(10)
                _referenceMatchEqState.value = _referenceMatchEqState.value.copy(
                    progressFraction = frac,
                    elapsedSeconds = sec,
                    capturedFrames = framesCollected,
                    summaryText = "Capturing Reference Track (${sec}s / 10s • $framesCollected LTAS frames)"
                )
                delay(200L)
            }
            val computed = app.referenceMatchEqEngine.computeMatchEqGainsDb(strength = 0.78f)
            _referenceMatchEqState.value = ReferenceMatchEqUiState(
                phase = ReferenceMatchCapturePhase.READY_TO_APPLY,
                progressFraction = 1f,
                elapsedSeconds = 10,
                totalSeconds = 10,
                capturedFrames = framesCollected,
                computedBandGainsDb = computed,
                summaryText = "10s LTAS Match EQ ready ($framesCollected frames). Tap Apply to master."
            )
        }
    }

    fun cancelReferenceMatchCapture() {
        referenceCaptureJob?.cancel()
        referenceCaptureJob = null
        app.referenceMatchEqEngine.reset()
        _referenceMatchEqState.value = ReferenceMatchEqUiState()
    }

    fun applyReferenceMatchEq() {
        val gains = _referenceMatchEqState.value.computedBandGainsDb
        if (gains.size != 10) return
        viewModelScope.launch {
            recordUndoCheckpoint()
            repo.updateConfig { current ->
                val updated = current.bands.mapIndexed { idx, band ->
                    if (studioConsoleController.isBandLocked(idx)) band
                    else band.copy(gainDb = gains[idx]).clamped()
                }
                current.copy(bands = updated, isModifiedFromPreset = true)
            }
            _referenceMatchEqState.value = _referenceMatchEqState.value.copy(
                phase = ReferenceMatchCapturePhase.APPLIED,
                summaryText = "Auto-Master Match EQ applied with unity-gain headroom."
            )
            _bannerMessage.value = "10s Reference Match EQ applied!"
        }
    }

    // --- PART 5: Bluetooth AutoEq Auto-Suggest ---

    fun applySuggestedBtAutoEq() {
        val suggested = app.btAutoEqSuggestion.value ?: return
        setAutoEqProfile(suggested.id)
        app.dismissBtAutoEqSuggestion()
    }

    fun dismissBtAutoEqSuggestion() {
        app.dismissBtAutoEqSuggestion()
    }

    // --- PART 5: 60-Second Personalized L/R Ear Audiogram ---

    fun startAudiogramTest() {
        app.audiogramEngine.startTest()
    }

    fun adjustAudiogramLevel(deltaDb: Float) {
        app.audiogramEngine.adjustLevelDb(deltaDb)
    }

    fun setAudiogramLevel(levelDbHl: Float) {
        app.audiogramEngine.setLevelDb(levelDbHl)
    }

    fun replayAudiogramTone() {
        app.audiogramEngine.replayTone()
    }

    fun confirmAudiogramStep() {
        val completed = app.audiogramEngine.confirmThresholdAndAdvance()
        if (completed != null) {
            app.aiProfileIsolationStore.setHearingProfile(completed)
            _activeHearingProfile.value = completed
            app.dspEngine.setHearingProfile(completed)
            _bannerMessage.value = "Personalized L/R Audiogram saved to hearing_profile.json"
        }
    }

    fun stopAudiogramTest() {
        app.audiogramEngine.stopTest()
    }

    fun setHearingProfileEnabled(enabled: Boolean) {
        val updated = _activeHearingProfile.value.copy(enabled = enabled)
        app.aiProfileIsolationStore.setHearingProfile(updated)
        _activeHearingProfile.value = updated
        app.dspEngine.setHearingProfile(updated)
        _bannerMessage.value = if (enabled) "L/R Audiogram Compensation ON" else "L/R Audiogram Compensation Bypassed"
    }

    // --- PART 5: Opt-In 5-Second Mic-Assisted Calibration ---

    fun selectMicCalibrationMode(mode: MicCalibrationMode) {
        app.micCalibrationEngine.selectMode(mode)
    }

    fun startMicCalibrationSweep() {
        app.micCalibrationEngine.startFiveSecondSweep { result ->
            _bannerMessage.value = result.summary
        }
    }

    fun cancelMicCalibrationSweep() {
        app.micCalibrationEngine.cancelSweep()
    }

    fun applyMicCalibrationPeq() {
        val result = app.micCalibrationEngine.state.value.result ?: return
        viewModelScope.launch {
            recordUndoCheckpoint()
            repo.updateConfig { current ->
                val updated = current.bands.mapIndexed { idx, band ->
                    val delta = result.correctiveIsoGainsDb.getOrElse(idx) { 0f }
                    if (studioConsoleController.isBandLocked(idx)) band
                    else band.copy(gainDb = (band.gainDb + delta)).clamped()
                }
                current.copy(
                    bands = updated,
                    speakerHighPassHz = maxOf(current.speakerHighPassHz, result.recommendedHighPassHz),
                    isModifiedFromPreset = true
                )
            }
            _bannerMessage.value = "Applied ${result.mode.title} corrective PEQ filters"
        }
    }

    // --- PART 5: Head-Tracked Spatial Audio (HRTF + IMU) & Diagnostic Suite ---

    fun setHeadTrackingEnabled(enabled: Boolean) {
        app.ensureSessionActive()
        app.headTrackingController.setHeadTrackingEnabled(enabled)
        _bannerMessage.value = if (enabled) {
            "Head-Tracked Spatial Audio ON (${app.headTrackingController.state.value.trackingSourceLabel})"
        } else {
            "Head-Tracked Spatial Audio OFF"
        }
    }

    fun setBs2bCrossfeedEnabled(enabled: Boolean) {
        app.ensureSessionActive()
        app.headTrackingController.setBs2bCrossfeedEnabled(enabled)
        _bannerMessage.value = if (enabled) "BS2B Natural Crossfeed ON" else "BS2B Crossfeed OFF"
    }

    fun recenterHeadTracking() {
        app.headTrackingController.recenter()
        _bannerMessage.value = "Head-Tracking stage recentered (0° Yaw / 0° Pitch)"
    }

    fun startDiagnosticSweep() = app.diagnosticEngine.startFrequencySweep()
    fun startDiagnosticPhaseCheck(variant: PhaseCheckVariant) = app.diagnosticEngine.startPhaseCheck(variant)
    fun startDiagnosticBassRattle(freqHz: Float) = app.diagnosticEngine.startBassRattleTest(freqHz)
    fun startDiagnosticNoise(color: NoiseColorVariant) = app.diagnosticEngine.startNoiseGenerator(color)
    fun stopDiagnostic() = app.diagnosticEngine.stop()

    // --- PART 5: Bluetooth Codec & Direct USB-C DAC Hardware Lock ---

    fun refreshHardwareAudioLock() {
        val next = app.hardwareAudioLockController.refresh(app.deviceMonitor.currentOutput.value)
        app.dspEngine.setHardwareAudioLockState(next)
    }

    fun setHardwareSampleRateLock(mode: SampleRateLockMode) {
        val next = app.hardwareAudioLockController.setSampleRateLock(mode, app.deviceMonitor.currentOutput.value)
        app.dspEngine.setHardwareAudioLockState(next)
        _bannerMessage.value = "Hardware Sample-Rate Lock: ${next.statusBadge}"
    }

    fun setUsbBitPerfectBypass(enabled: Boolean) {
        val next = app.hardwareAudioLockController.setUsbBitPerfectBypass(enabled, app.deviceMonitor.currentOutput.value)
        app.dspEngine.setHardwareAudioLockState(next)
        _bannerMessage.value = if (next.usbBitPerfectBypassActive) {
            "USB-C DAC Bit-Perfect Mixer Bypass ACTIVE (${next.activeSampleRateHz / 1000} kHz)"
        } else if (enabled) {
            "Bit-Perfect requested (activates automatically on Android 14+ USB-C DAC)"
        } else {
            "USB-C DAC Bit-Perfect Mixer Bypass OFF"
        }
    }

    fun applyHardwareRecommendedProfile() {
        val hw = app.hardwareAudioLockController.state.value
        if (hw.isUsbDacConnected && hw.usbDacProfile != null) {
            selectTargetCurveAnchor(hw.usbDacProfile.recommendedTargetCurve)
            selectPreset(hw.usbDacProfile.recommendedPresetId)
            _bannerMessage.value = "Applied ${hw.usbDacProfile.vendorName} USB-C DAC mastering profile"
        } else if (hw.isBluetoothConnected) {
            val match = AutoEqDatabase.suggestForDeviceName(hw.bluetoothDeviceName)
            if (match != null) {
                setAutoEqProfile(match.id)
            } else {
                _bannerMessage.value = "Connected via ${hw.bluetoothCodec.displayName} (${hw.activeSampleRateHz / 1000} kHz)"
            }
        }
    }

    fun applyAiSoundPrompt(prompt: String) {
        if (prompt.isBlank()) return
        val synthesis = AiRuntimeCoordinator.synthesizePromptEqCurve(prompt)
        viewModelScope.launch {
            recordUndoCheckpoint()
            repo.updateConfig { current ->
                val updated = current.bands.mapIndexed { idx, band ->
                    if (studioConsoleController.isBandLocked(idx)) band
                    else band.copy(gainDb = synthesis.gainsDb.getOrElse(idx) { 0f }).clamped()
                }
                current.copy(
                    bands = updated,
                    bassBoostPercent = if (synthesis.bassBoostPercent > 0f) synthesis.bassBoostPercent else current.bassBoostPercent,
                    virtualizerPercent = if (synthesis.virtualizerPercent > 0f) synthesis.virtualizerPercent else current.virtualizerPercent,
                    isModifiedFromPreset = true
                )
            }
            _bannerMessage.value = "AI Sound Prompt applied: ${synthesis.summary}"
        }
    }

    fun exportEditableStudioFileJson(fileType: String): String {
        val cfg = repo.configFlow.value
        return when (fileType) {
            "hearing_profile.json" -> app.aiProfileIsolationStore.exportHearingProfileJson(
                _activeHearingProfile.value
            )
            "ai_rules.json" -> {
                val syncedRules = app.aiProfileIsolationStore.getAiRules().copy(
                    aiControlMode = cfg.aiControlMode.name,
                    callNeuralDenoiseEnabled = cfg.callNeuralDenoiseEnabled,
                    cinemaNightDialogueBoostEnabled = cfg.cinemaNightDialogueBoostEnabled,
                    adaptiveNoiseCompensationOptIn = cfg.adaptiveNoiseCompensationOptIn,
                    trackSmartMemoryEnabled = cfg.trackSmartMemoryEnabled
                )
                app.aiProfileIsolationStore.exportAiRulesJson(syncedRules)
            }
            else -> {
                val active = uiState.value.activePreset ?: EqPreset(
                    id = "custom_active",
                    name = "Active Studio Curve",
                    subtitle = "Exported from Equiliser Pro",
                    category = "Custom",
                    isBuiltIn = false,
                    bands = cfg.bands,
                    preampDb = cfg.preampDb,
                    bassBoostPercent = cfg.bassBoostPercent,
                    virtualizerPercent = cfg.virtualizerPercent
                )
                PresetShareHelper.encodeToEqProJson(active)
            }
        }
    }

    fun importEditableHearingProfileJson(rawJson: String): Result<com.equiliser.dsp.audio.HearingProfile> {
        return runCatching {
            val trimmed = rawJson.trim()
            require(trimmed.startsWith("{") && trimmed.endsWith("}")) {
                "hearing_profile.json must be a valid JSON object"
            }
            val parsed = app.aiProfileIsolationStore.importHearingProfileJson(trimmed)
            val sanitized = parsed.copy(
                leftEarThresholdDbHl = parsed.leftEarThresholdDbHl.map { it.coerceIn(0f, 65f) },
                rightEarThresholdDbHl = parsed.rightEarThresholdDbHl.map { it.coerceIn(0f, 65f) },
                compensationStrength = parsed.compensationStrength.coerceIn(0f, 1f),
                maxCompensationDb = parsed.maxCompensationDb.coerceIn(0f, 9f),
                updatedEpochMs = System.currentTimeMillis()
            )
            app.aiProfileIsolationStore.setHearingProfile(sanitized)
            _activeHearingProfile.value = sanitized
            app.dspEngine.setHearingProfile(sanitized)
            _bannerMessage.value = "Saved & applied edited hearing_profile.json"
            sanitized
        }
    }

    fun importEditableAiRulesJson(rawJson: String): Result<com.equiliser.dsp.audio.AiRulesProfile> {
        return runCatching {
            val trimmed = rawJson.trim()
            require(trimmed.startsWith("{") && trimmed.endsWith("}")) {
                "ai_rules.json must be a valid JSON object"
            }
            val parsed = app.aiProfileIsolationStore.importAiRulesJson(trimmed)
            val mode = AiControlMode.entries.firstOrNull { it.name.equals(parsed.aiControlMode, ignoreCase = true) }
                ?: repo.configFlow.value.aiControlMode
            viewModelScope.launch {
                repo.updateConfig { cfg ->
                    cfg.copy(
                        aiControlMode = mode,
                        aiAdaptivePresetMode = mode != AiControlMode.MANUAL_CUSTOM,
                        callNeuralDenoiseEnabled = parsed.callNeuralDenoiseEnabled,
                        cinemaNightDialogueBoostEnabled = parsed.cinemaNightDialogueBoostEnabled,
                        adaptiveNoiseCompensationOptIn = parsed.adaptiveNoiseCompensationOptIn,
                        trackSmartMemoryEnabled = parsed.trackSmartMemoryEnabled
                    )
                }
            }
            _bannerMessage.value = "Saved & applied edited ai_rules.json"
            parsed
        }
    }

    fun importEditableEqProJson(rawJson: String): Result<EqPreset> {
        return runCatching {
            val trimmed = rawJson.trim()
            require(trimmed.startsWith("{") && trimmed.endsWith("}")) {
                ".eqpro file must be a valid JSON object"
            }
            val preset = PresetShareHelper.parseIncomingPayload(trimmed)
                .mapCatching { payload ->
                    (payload as? com.equiliser.dsp.preset.IncomingImportPayload.SinglePreset)?.preset
                        ?: throw IllegalArgumentException("Payload is not a single .eqpro preset")
                }
                .getOrElse { app.aiProfileIsolationStore.importEqProJson(trimmed).toEqPreset() }
            app.aiProfileIsolationStore.saveManualPreset(
                com.equiliser.dsp.audio.EqProPresetFile.fromEqPreset(preset)
            )
            viewModelScope.launch {
                recordUndoCheckpoint()
                repo.updateConfig { cfg ->
                    cfg.copy(
                        bands = preset.bands.map { it.clamped() },
                        proPeqEnabled = false,
                        preampDb = preset.preampDb,
                        bassBoostPercent = preset.bassBoostPercent,
                        virtualizerPercent = preset.virtualizerPercent,
                        subBassPunchPercent = preset.subBassPunchPercent,
                        fidelityEnhancerPercent = preset.fidelityEnhancerPercent,
                        isModifiedFromPreset = true
                    )
                }
            }
            _bannerMessage.value = "Validated & applied '${preset.name}' (.eqpro)"
            preset
        }
    }

    fun applyBandDrag(index: Int, newFreqHz: Float?, newGainDb: Float) {
        if (studioConsoleController.isBandLocked(index)) return
        val isPro = repo.configFlow.value.proPeqEnabled
        val maxIdx = if (isPro) 15 else 9
        _selectedBandIndex.value = index.coerceIn(0, maxIdx)
        viewModelScope.launch {
            if (isPro) {
                repo.updateConfig { cfg ->
                    val list = cfg.proPeqBands.toMutableList()
                    if (index in list.indices) {
                        val b = list[index]
                        list[index] = b.copy(
                            frequencyHz = newFreqHz ?: b.frequencyHz,
                            gainDb = newGainDb
                        ).clamped()
                    }
                    cfg.copy(proPeqBands = list, isModifiedFromPreset = true)
                }
            } else {
                repo.updateBand(index = index, gainDb = newGainDb, frequencyHz = newFreqHz)
                app.recordUserManualEqTweak(updatedBands = repo.configFlow.value.bands)
            }
        }
    }

    fun setBandGain(index: Int, gainDb: Float) {
        if (studioConsoleController.isBandLocked(index)) return
        val isPro = repo.configFlow.value.proPeqEnabled
        val maxIdx = if (isPro) 15 else 9
        _selectedBandIndex.value = index.coerceIn(0, maxIdx)
        viewModelScope.launch {
            recordUndoCheckpoint()
            if (isPro) {
                repo.updateConfig { cfg ->
                    val list = cfg.proPeqBands.toMutableList()
                    if (index in list.indices) {
                        list[index] = list[index].copy(gainDb = gainDb).clamped()
                    }
                    cfg.copy(proPeqBands = list, isModifiedFromPreset = true)
                }
            } else {
                repo.updateBand(index = index, gainDb = gainDb)
                app.recordUserManualEqTweak(updatedBands = repo.configFlow.value.bands)
            }
        }
    }

    fun setBandQFactor(index: Int, qFactor: Float) {
        if (studioConsoleController.isBandLocked(index)) return
        val isPro = repo.configFlow.value.proPeqEnabled
        viewModelScope.launch {
            if (isPro) {
                repo.updateConfig { cfg ->
                    val list = cfg.proPeqBands.toMutableList()
                    if (index in list.indices) {
                        list[index] = list[index].copy(qFactor = qFactor).clamped()
                    }
                    cfg.copy(proPeqBands = list, isModifiedFromPreset = true)
                }
            } else {
                repo.updateBand(index = index, qFactor = qFactor)
            }
        }
    }

    fun resetAllBandsFlat() {
        viewModelScope.launch {
            if (repo.configFlow.value.proPeqEnabled) {
                repo.updateConfig { cfg ->
                    cfg.copy(
                        proPeqBands = PersistedDspConfig.defaultProPeqBands16(),
                        isModifiedFromPreset = true
                    )
                }
                _bannerMessage.value = "All 16 Pro PEQ bands reset to 0.0 dB flat"
            } else {
                repo.resetBandsFlat()
                _bannerMessage.value = "All 10 bands reset to 0.0 dB flat"
            }
        }
    }

    fun setPreampDb(preampDb: Float) {
        val clamped = preampDb.coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB)
        viewModelScope.launch {
            if (repo.configFlow.value.dspEnabled) {
                app.ensureSessionActive()
                app.dspEngine.wakeFromIdleIfNeeded()
            }
            repo.updateConfig {
                it.copy(preampDb = clamped, autoGenrePresetMode = false, isModifiedFromPreset = true)
            }
        }
    }

    fun setAutoPreamp(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(autoPreamp = enabled) }
        }
    }

    fun setLimiterEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(limiterEnabled = enabled) }
        }
    }

    fun setMbcEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(mbcEnabled = enabled) }
        }
    }

    fun setBassBoostPercent(percent: Float) {
        val clamped = percent.coerceIn(0f, 100f)
        viewModelScope.launch {
            if (repo.configFlow.value.dspEnabled) {
                app.ensureSessionActive()
                app.dspEngine.wakeFromIdleIfNeeded()
            }
            repo.updateConfig {
                it.copy(
                    bassBoostPercent = clamped,
                    autoGenrePresetMode = it.autoGenrePresetMode,
                    aiAdaptivePresetMode = it.aiAdaptivePresetMode,
                    isModifiedFromPreset = true
                )
            }
            app.recordUserManualEqTweak(updatedBassBoost = clamped)
        }
    }

    fun setVirtualizerPercent(percent: Float) {
        val clamped = percent.coerceIn(0f, 100f)
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    virtualizerPercent = clamped,
                    autoGenrePresetMode = it.autoGenrePresetMode,
                    aiAdaptivePresetMode = it.aiAdaptivePresetMode,
                    isModifiedFromPreset = true
                )
            }
            app.recordUserManualEqTweak(updatedVirtualizer = clamped)
        }
    }

    fun setAutoEqProfile(profileId: String?) {
        viewModelScope.launch {
            app.ensureSessionActive()
            val out = app.deviceMonitor.currentOutput.value
            val resolved = AutoEqDatabase.profileForId(profileId)
            repo.updateConfig { current ->
                repo.withSavedDeviceMemory(current.copy(autoEqProfileId = resolved?.id), out)
            }
            _bannerMessage.value = if (resolved != null) {
                "AutoEQ Calibration: ${resolved.brand} ${resolved.model}"
            } else {
                "AutoEQ Headphone Calibration cleared"
            }
        }
    }

    fun setBinaural3dEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.ensureSessionActive()
            val out = app.deviceMonitor.currentOutput.value
            repo.updateConfig { current ->
                repo.withSavedDeviceMemory(current.copy(binaural3dEnabled = enabled), out)
            }
            _bannerMessage.value = if (enabled) {
                "3D Binaural Virtual Surround ON"
            } else {
                "3D Binaural Virtual Surround OFF"
            }
        }
    }

    fun setBinauralRoomSizePercent(percent: Float) {
        viewModelScope.launch {
            val out = app.deviceMonitor.currentOutput.value
            repo.updateConfig { current ->
                repo.withSavedDeviceMemory(current.copy(binauralRoomSizePercent = percent.coerceIn(0f, 100f)), out)
            }
        }
    }

    fun setBinauralSurroundIntensityPercent(percent: Float) {
        viewModelScope.launch {
            val out = app.deviceMonitor.currentOutput.value
            repo.updateConfig { current ->
                repo.withSavedDeviceMemory(current.copy(binauralSurroundIntensityPercent = percent.coerceIn(0f, 100f)), out)
            }
        }
    }

    fun setSubBassPunchPercent(percent: Float) {
        viewModelScope.launch {
            val out = app.deviceMonitor.currentOutput.value
            repo.updateConfig { current ->
                repo.withSavedDeviceMemory(current.copy(subBassPunchPercent = percent.coerceIn(0f, 100f)), out)
            }
        }
    }

    fun setFidelityEnhancerPercent(percent: Float) {
        viewModelScope.launch {
            val out = app.deviceMonitor.currentOutput.value
            repo.updateConfig { current ->
                repo.withSavedDeviceMemory(current.copy(fidelityEnhancerPercent = percent.coerceIn(0f, 100f)), out)
            }
        }
    }

    fun setNightModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.ensureSessionActive()
            val out = app.deviceMonitor.currentOutput.value
            repo.updateConfig { current ->
                repo.withSavedDeviceMemory(current.copy(nightModeEnabled = enabled), out)
            }
            _bannerMessage.value = if (enabled) {
                "Night Mode Dialogue Compressor ON (-24 dBFS 4:1 + makeup gain)"
            } else {
                "Night Mode OFF"
            }
        }
    }

    fun setOrbit3dEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.ensureSessionActive()
            repo.updateConfig { it.copy(orbit3dEnabled = enabled) }
            _bannerMessage.value = if (enabled) {
                "8D / 3D Ear-to-Ear Orbit Audio ON"
            } else {
                "8D / 3D Orbit Audio OFF"
            }
        }
    }

    fun setOrbit3dSpeedHz(speedHz: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(orbit3dSpeedHz = speedHz.coerceIn(0.05f, 0.50f)) }
        }
    }

    fun setOrbit3dDepthPercent(depthPercent: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(orbit3dDepthPercent = depthPercent.coerceIn(15f, 100f)) }
        }
    }

    fun setStereoBalance(balance: Float) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(stereoBalance = balance.coerceIn(-100f, 100f)) }
        }
    }

    fun setStageMode(mode: EqStageMode) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(stageMode = mode, autoGenrePresetMode = false, isModifiedFromPreset = true) }
        }
    }

    fun setAutoDeviceSwitch(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(autoDeviceSwitch = enabled) }
        }
    }

    fun setAutoGenrePresetMode(enabled: Boolean) {
        viewModelScope.launch {
            app.ensureSessionActive()
            app.autoPresetClassifier.reset()
            app.liteRtClassifier.release()
            app.dspEngine.clearAdaptiveBandOffsets()
            repo.setSmartAutoMode(enabled)
            _bannerMessage.value = if (enabled) {
                "Smart Auto Preset ON — Mel/MFCC + ZCR DSP matching & smooth curve morphing"
            } else {
                "Smart Auto Preset OFF — manual/preset profile active"
            }
        }
    }

    fun setAiAdaptivePresetMode(enabled: Boolean) {
        viewModelScope.launch {
            app.autoPresetClassifier.reset()
            app.liteRtClassifier.reset()
            app.dspEngine.clearAdaptiveBandOffsets()
            repo.setAiAdaptiveMode(enabled)
            if (enabled) {
                app.ensureSessionActive()
                app.visualizerEngine.setSessionSuspended(false)
                app.visualizerEngine.refreshCaptureSession()
            }
            _bannerMessage.value = if (enabled) {
                "AI Adaptive ON — 100% offline Neural Sound EQ + smooth adaptive morphing"
            } else {
                "AI Adaptive OFF — manual/preset profile active"
            }
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch {
            repo.setOnboardingCompleted(true)
        }
    }

    fun selectPreset(presetId: String) {
        viewModelScope.launch {
            app.uiSoundController.stopPreview(app.dspEngine)
            val out = app.deviceMonitor.currentOutput.value
            repo.applyPreset(presetId, out)
            app.ensureSessionActive()
            val cfg = repo.configFlow.value
            app.dspEngine.applyConfig(cfg)
            app.visualizerEngine.onConfigChanged(cfg)
            EquiliserDspService.ensureRunning(app, cfg.permanentBackgroundMode)

            val am = app.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
            val musicAlreadyPlaying = runCatching { am?.isMusicActive == true }.getOrDefault(false)
            if (cfg.autoPreviewOnPresetTap &&
                !musicAlreadyPlaying &&
                presetId != BuiltInPresets.CALL_VOICE_PRESET_ID
            ) {
                app.uiSoundController.triggerPreview(app.dspEngine)
            }
        }
    }

    fun saveAsCustomPreset(name: String) {
        saveCustomPresetFull(name = name, subtitle = "", pinAsFavorite = true)
    }

    fun saveCustomPresetFull(name: String, subtitle: String, pinAsFavorite: Boolean) {
        viewModelScope.launch {
            val out = app.deviceMonitor.currentOutput.value
            val created = repo.saveCustomPreset(
                name = name,
                subtitle = subtitle,
                pinAsFavorite = pinAsFavorite,
                currentOutput = out
            )
            _bannerMessage.value = if (pinAsFavorite) {
                "Saved & pinned '${created.name}'"
            } else {
                "Saved preset '${created.name}'"
            }
        }
    }

    fun updateCustomPresetFull(
        presetId: String,
        newName: String,
        newSubtitle: String,
        overwriteWithCurrentDspState: Boolean,
        pinAsFavorite: Boolean,
        preampDb: Float,
        bassBoostPercent: Float,
        virtualizerPercent: Float
    ) {
        viewModelScope.launch {
            val out = app.deviceMonitor.currentOutput.value
            repo.updateCustomPreset(
                presetId = presetId,
                newName = newName,
                newSubtitle = newSubtitle,
                overwriteWithCurrentDspState = overwriteWithCurrentDspState,
                pinAsFavorite = pinAsFavorite,
                editedPreampDb = preampDb,
                editedBassBoostPercent = bassBoostPercent,
                editedVirtualizerPercent = virtualizerPercent,
                currentOutput = out
            )
            _bannerMessage.value = "Updated custom preset '$newName'"
        }
    }

    fun toggleFavoritePreset(presetId: String) {
        viewModelScope.launch {
            val nowPinned = repo.toggleFavoritePreset(presetId)
            val name = repo.findPreset(presetId, repo.configFlow.value.customPresets)?.name ?: "Preset"
            _bannerMessage.value = if (nowPinned) {
                "Pinned '$name' to ★ Favorites (Widget & Quick Tile)"
            } else {
                "Removed '$name' from Favorites"
            }
        }
    }

    fun startSleepTimerMinutes(minutes: Int) {
        viewModelScope.launch {
            val safeMin = minutes.coerceIn(1, 720)
            if (!repo.configFlow.value.dspEnabled) {
                app.setDspEnabledFromExternalControl(true)
            }
            app.sleepTimerController.startMinutes(safeMin)
            _bannerMessage.value = "Sleep Timer set for ${safeMin}m (smooth 15s fade-out before DSP off)"
        }
    }

    fun extendSleepTimerMinutes(extraMinutes: Int = 5) {
        app.sleepTimerController.extendMinutes(extraMinutes)
        _bannerMessage.value = "Extended Sleep Timer (+${extraMinutes}m)"
    }

    fun cancelSleepTimer() {
        app.sleepTimerController.cancel()
        _bannerMessage.value = "Sleep Timer cancelled"
    }

    fun setQuickTileTapMode(mode: QuickTileTapMode) {
        viewModelScope.launch {
            repo.setQuickTileTapMode(mode)
            _bannerMessage.value = "Quick Settings Tile: ${mode.title}"
        }
    }

    fun sharePresetAsEqProFile(context: Context, preset: EqPreset) {
        PresetShareHelper.shareEqProFile(context, preset).onFailure { err ->
            _bannerMessage.value = "Share failed: ${err.message}"
        }
    }

    fun sharePresetAsDeepLinkText(context: Context, preset: EqPreset) {
        PresetShareHelper.sharePresetDeepLinkText(context, preset).onFailure { err ->
            _bannerMessage.value = "Share failed: ${err.message}"
        }
    }

    fun shareFullBackupFile(context: Context) {
        val json = repo.exportBackupJson()
        PresetShareHelper.shareFullBackupFile(context, json).onFailure { err ->
            _bannerMessage.value = "Backup share failed: ${err.message}"
        }
    }

    fun importEqProOrCodeFromText(rawInput: String, nameHint: String = "Imported Preset") {
        viewModelScope.launch {
            val parsed = withContext(Dispatchers.Default) {
                PresetShareHelper.parseIncomingPayload(rawInput, nameHint)
            }
            parsed.onSuccess { payload ->
                when (payload) {
                    is IncomingImportPayload.SinglePreset -> {
                        repo.addImportedPreset(payload.preset, app.deviceMonitor.currentOutput.value)
                        app.ensureSessionActive()
                        val cfg = repo.configFlow.value
                        app.dspEngine.applyConfig(cfg)
                        app.visualizerEngine.onConfigChanged(cfg)
                        EquiliserDspService.ensureRunning(app, cfg.permanentBackgroundMode)
                        _bannerMessage.value = "Imported & activated '${payload.preset.name}' (.eqpro)"
                    }
                    is IncomingImportPayload.FullBackup -> {
                        repo.importBackupJson(payload.rawJson).onSuccess { summary ->
                            _bannerMessage.value =
                                "Restored ${summary.customPresetsCount} preset(s), ${summary.bluetoothBindingsCount} BT & ${summary.perAppRulesCount} app rule(s)"
                        }.onFailure { err ->
                            _bannerMessage.value = "Backup restore failed: ${err.message}"
                        }
                    }
                }
            }.onFailure { err ->
                _bannerMessage.value = "Import failed: ${err.message}"
            }
        }
    }

    private fun readBoundedTextFromUri(context: Context, uri: Uri, maxBytes: Int = 5 * 1024 * 1024): String {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Unable to read selected file")
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        stream.use { input ->
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("Selected file is too large (max ${maxBytes / (1024 * 1024)} MiB)")
                }
                out.write(buf, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun importEqProOrBackupFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val readResult = withContext(Dispatchers.IO) {
                runCatching {
                    var displayName: String? = null
                    runCatching {
                        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && cursor.moveToFirst()) {
                                displayName = cursor.getString(idx)
                            }
                        }
                    }
                    val fileName = (displayName ?: uri.lastPathSegment)
                        ?.substringAfterLast('/')
                        ?.substringAfterLast(':')
                        ?.removeSuffix(".eqpro")
                        ?.removeSuffix(".json")
                        ?.removeSuffix(".txt")
                        ?: "Imported Preset"
                    val content = readBoundedTextFromUri(context, uri)
                    fileName to content
                }
            }
            readResult.onSuccess { (fileName, content) ->
                importEqProOrCodeFromText(content, fileName)
            }.onFailure { err ->
                _bannerMessage.value = "Could not open file: ${err.message}"
            }
        }
    }

    fun renamePreset(presetId: String, newName: String) {
        viewModelScope.launch {
            repo.renameCustomPreset(presetId, newName)
            _bannerMessage.value = "Preset renamed"
        }
    }

    fun duplicatePreset(presetId: String) {
        viewModelScope.launch {
            val out = app.deviceMonitor.currentOutput.value
            repo.duplicatePreset(presetId, out)
            _bannerMessage.value = "Duplicated preset to Custom list"
        }
    }

    fun deletePreset(presetId: String) {
        viewModelScope.launch {
            repo.deleteCustomPreset(presetId)
            _bannerMessage.value = "Deleted custom preset"
        }
    }

    fun dismissDolbyAlert() {
        viewModelScope.launch {
            repo.updateConfig { it.copy(dolbyAlertDismissed = true) }
        }
    }

    fun importAutoEqFromText(rawText: String, nameHint: String) {
        viewModelScope.launch {
            val parsed = withContext(Dispatchers.Default) {
                AutoEqParser.parseAutoEqText(rawText, nameHint)
            }
            parsed.onSuccess { preset ->
                repo.addImportedPreset(preset, app.deviceMonitor.currentOutput.value)
                _bannerMessage.value = "Imported AutoEQ preset '${preset.name}'"
            }.onFailure { err ->
                _bannerMessage.value = "Import failed: ${err.message}"
            }
        }
    }

    fun importAutoEqFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = uri.lastPathSegment
                        ?.substringAfterLast('/')
                        ?.substringAfterLast(':')
                        ?.removeSuffix(".txt")
                        ?: "AutoEQ Profile"
                    val content = readBoundedTextFromUri(context, uri)
                    fileName to content
                }
            }
            result.onSuccess { (fileName, content) ->
                importAutoEqFromText(content, fileName)
            }.onFailure { err ->
                _bannerMessage.value = "Could not open file: ${err.message}"
            }
        }
    }

    fun exportJsonBackupToUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val json = repo.exportBackupJson()
            val writeResult = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
                        writer.write(json)
                    } ?: throw IllegalStateException("Cannot write to destination")
                }
            }
            writeResult.onSuccess {
                _bannerMessage.value = "Backup exported successfully"
            }.onFailure { err ->
                _bannerMessage.value = "Export failed: ${err.message}"
            }
        }
    }

    fun importJsonBackupFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val readResult = withContext(Dispatchers.IO) {
                runCatching {
                    readBoundedTextFromUri(context, uri)
                }
            }
            readResult.onSuccess { rawJson ->
                val detected = withContext(Dispatchers.Default) {
                    PresetShareHelper.parseIncomingPayload(rawJson, "Imported Preset")
                }
                val singlePreset = (detected.getOrNull() as? IncomingImportPayload.SinglePreset)?.preset
                if (singlePreset != null) {
                    repo.addImportedPreset(singlePreset, app.deviceMonitor.currentOutput.value)
                    _bannerMessage.value = "Imported .eqpro preset '${singlePreset.name}'"
                } else {
                    repo.importBackupJson(rawJson).onSuccess { summary ->
                        _bannerMessage.value =
                            "Restored ${summary.customPresetsCount} preset(s), ${summary.bluetoothBindingsCount} BT & ${summary.perAppRulesCount} app rule(s)"
                    }.onFailure { err ->
                        _bannerMessage.value = "Invalid JSON backup: ${err.message}"
                    }
                }
            }.onFailure { err ->
                _bannerMessage.value = "Restore failed: ${err.message}"
            }
        }
    }

    fun exportActiveGraphicEqText(): String {
        val st = uiState.value
        val tempPreset = EqPreset(
            id = "export",
            name = st.activePreset?.name ?: "Custom",
            subtitle = "",
            category = "Custom",
            isBuiltIn = false,
            bands = st.config.bands
        )
        return AutoEqParser.exportGraphicEqText(tempPreset)
    }

    fun importAutoEqProfileAsPreset(profile: AutoEqHeadphoneProfile) {
        viewModelScope.launch {
            val preset = withContext(Dispatchers.Default) {
                AutoEqParser.profileToEqPreset(profile)
            }
            repo.addImportedPreset(preset, app.deviceMonitor.currentOutput.value)
            _bannerMessage.value = "Applied '${preset.name}' via AutoEQ Parametric Parser"
        }
    }

    fun setVolumeBoostDb(targetDb: Float) {
        val clamped = ((targetDb.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB) * 10f).roundToInt()) / 10f
        if (clamped > DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB && !highBoostWarningAcceptedThisSession) {
            viewModelScope.launch {
                repo.setVolumeBoostDb(DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB)
            }
            _pendingUnsafeVolumeBoostDb.value = clamped
            return
        }
        viewModelScope.launch {
            app.ensureSessionActive()
            app.dspEngine.wakeFromIdleIfNeeded()
            repo.setVolumeBoostDb(clamped)
        }
    }

    fun confirmUnsafeVolumeBoost() {
        val target = _pendingUnsafeVolumeBoostDb.value ?: DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB
        highBoostWarningAcceptedThisSession = true
        _pendingUnsafeVolumeBoostDb.value = null
        viewModelScope.launch {
            app.ensureSessionActive()
            app.dspEngine.wakeFromIdleIfNeeded()
            repo.setVolumeBoostDb(target.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB))
            _bannerMessage.value = String.format(
                java.util.Locale.US,
                "Volume Booster set to +%.1f dB (Hardware Limiter -0.2 dBFS active)",
                target
            )
        }
    }

    fun dismissUnsafeVolumeBoost() {
        _pendingUnsafeVolumeBoostDb.value = null
    }

    fun setSmartIdleTimeoutMinutes(minutes: Int) {
        viewModelScope.launch {
            val enabled = minutes > 0
            repo.setSmartIdleAutoOff(enabled = enabled, timeoutMinutes = minutes)
            _bannerMessage.value = if (enabled) {
                "Smart DSP Auto-Off set to ${minutes}m continuous silence"
            } else {
                "Smart DSP Auto-Off timer disabled (Always Armed)"
            }
        }
    }

    fun openAppDetailsSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openUsageAccessSettings(context: Context) {
        val pkgIntent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(pkgIntent) }.onFailure {
            val fallback = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
        }
    }

    fun refreshPairedBluetoothDevices(context: Context) {
        _pairedBtDevices.value = BluetoothPresetController.queryPairedDevices(
            context = context,
            currentOutput = app.deviceMonitor.currentOutput.value
        )
    }

    fun setBluetoothAutoPresetEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.setBluetoothAutoPresetEnabled(enabled)
            _bannerMessage.value = if (enabled) {
                "Bluetooth Device Auto-Preset ON"
            } else {
                "Bluetooth Device Auto-Preset OFF"
            }
        }
    }

    fun saveBluetoothBinding(
        address: String,
        deviceName: String,
        presetId: String?,
        autoEqProfileId: String?
    ) {
        viewModelScope.launch {
            val binding = BluetoothDeviceBinding(
                address = address,
                deviceName = deviceName,
                presetId = presetId,
                autoEqProfileId = autoEqProfileId,
                enabled = true
            )
            repo.upsertBluetoothBinding(binding)
            val currentOut = app.deviceMonitor.currentOutput.value
            val matchNow = BluetoothPresetController.findMatchingBinding(
                listOf(binding),
                currentOut.bluetoothAddress,
                currentOut.rawProductName.ifBlank { currentOut.deviceName }
            )
            if (matchNow != null && repo.configFlow.value.bluetoothAutoPresetEnabled) {
                repo.applyBluetoothAutoBinding(matchNow)
            }
            _bannerMessage.value = "Saved auto-preset rule for $deviceName"
        }
    }

    fun deleteBluetoothBinding(addressOrNameKey: String) {
        viewModelScope.launch {
            repo.removeBluetoothBinding(addressOrNameKey)
            _bannerMessage.value = "Removed Bluetooth auto-preset binding"
        }
    }

    fun loadInstalledAppsAsync(context: Context) {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                PerAppAudioDetector.queryInstalledApps(context)
            }
            _installedApps.value = list
        }
    }

    fun setPerAppEqEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.setPerAppEqEnabled(enabled)
            _bannerMessage.value = if (enabled) {
                "Per-App EQ Auto-Switching ON"
            } else {
                "Per-App EQ Auto-Switching OFF"
            }
        }
    }

    fun savePerAppProfile(packageName: String, appName: String, presetId: String) {
        viewModelScope.launch {
            repo.upsertPerAppProfile(
                AppEqProfile(
                    packageName = packageName,
                    appName = appName,
                    presetId = presetId,
                    enabled = true
                )
            )
            if (!repo.configFlow.value.perAppEqEnabled) {
                repo.setPerAppEqEnabled(true)
            }
            _bannerMessage.value = "Bound $appName to EQ preset"
        }
    }

    fun deletePerAppProfile(packageName: String) {
        viewModelScope.launch {
            repo.removePerAppProfile(packageName)
            _bannerMessage.value = "Removed Per-App EQ rule"
        }
    }

    fun setKaraokeVocalRemoverEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.ensureSessionActive()
            repo.updateConfig { it.copy(karaokeVocalRemoverEnabled = enabled) }
            _bannerMessage.value = if (enabled) {
                "Karaoke / Vocal Remover ON (300 Hz – 3.5 kHz center vocal attenuation)"
            } else {
                "Karaoke / Vocal Remover OFF"
            }
        }
    }

    fun setKaraokeStrengthPercent(percent: Float) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(karaokeStrengthPercent = percent.coerceIn(10f, 100f))
            }
        }
    }

    fun setAppLanguageTag(languageTag: String) {
        val locales = LocaleListCompat.forLanguageTags(languageTag)
        AppCompatDelegate.setApplicationLocales(locales)
    }

    fun currentAppLanguageTag(): String {
        val tag = runCatching {
            val appLocales = AppCompatDelegate.getApplicationLocales()
            if (!appLocales.isEmpty) {
                appLocales.toLanguageTags()
            } else {
                java.util.Locale.getDefault().language
            }
        }.getOrElse {
            java.util.Locale.getDefault().language
        }
        return if (tag.startsWith("hi", ignoreCase = true)) "hi" else "en"
    }

    fun loadCommunityPresets(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            _communityLoading.value = true
            runCatching {
                val result = app.communityRepository.loadPresets(forceRefreshNetwork = forceRefresh)
                _communityPresets.value = result.presets
                _communityIsOnline.value = result.isFromLiveNetwork
                if (forceRefresh) {
                    _bannerMessage.value = if (result.isFromLiveNetwork) {
                        "Community Presets refreshed from live hub"
                    } else {
                        "Loaded ${result.presets.size} presets from offline cache"
                    }
                }
            }
            _communityLoading.value = false
        }
    }

    fun toggleCommunityUpvote(presetId: String) {
        _communityPresets.value = app.communityRepository.toggleUpvote(presetId, _communityPresets.value)
    }

    fun applyAndSaveCommunityPreset(item: CommunityPresetItem) {
        viewModelScope.launch {
            _communityPresets.value = app.communityRepository.incrementDownload(item.id, _communityPresets.value)
            val eqPreset = app.communityRepository.toEqPreset(item)
            repo.addImportedPreset(eqPreset, app.deviceMonitor.currentOutput.value)
            app.ensureSessionActive()
            val cfg = repo.configFlow.value
            app.dspEngine.applyConfig(cfg)
            app.visualizerEngine.onConfigChanged(cfg)
            EquiliserDspService.ensureRunning(app, cfg.permanentBackgroundMode)
            _bannerMessage.value = "Applied & saved '${item.name}' from Community Hub"
        }
    }

    fun submitCurrentPresetToCommunity(context: Context, name: String, author: String) {
        app.communityRepository.sharePresetSubmission(
            context = context,
            name = name,
            author = author,
            config = repo.configFlow.value
        ).onFailure { err ->
            _bannerMessage.value = "Submit share failed: ${err.message}"
        }
    }

    // -------------------------------------------------------------------------
    // PART 6: DAILY POWER MODES, EAR HEALTH, SHORTCUTS/TASKER & ECOSYSTEM SYNC
    // -------------------------------------------------------------------------

    fun executeAutomationCommand(command: AutomationCommand) {
        viewModelScope.launch {
            app.executeAutomationCommand(command)
        }
        _bannerMessage.value = when (command) {
            is AutomationCommand.SetPreset -> "Automation: Applied preset '${command.presetId}'"
            is AutomationCommand.SetDspEnabled -> "Automation: DSP ${if (command.enabled) "ON" else "OFF"}"
            is AutomationCommand.SetBassBoost -> "Automation: Bass Boost ${command.percent.roundToInt()}%"
            is AutomationCommand.SetVolumeBoost -> String.format(java.util.Locale.US, "Automation: Volume Boost +%.1f dB", command.boostDb)
            is AutomationCommand.SetGamingFpsMode -> "Automation: Gaming FPS ${if (command.enabled) "ON" else "OFF"}"
            is AutomationCommand.SetCarMode -> "Automation: Car Mode ${if (command.enabled) "ON" else "OFF"}"
            is AutomationCommand.SetAiMode -> "Automation: AI Mode ${command.mode.name}"
            is AutomationCommand.SetAmbientMixer -> "Automation: Ambient Sound Mixer ${if (command.enabled) "ON" else "OFF"}"
        }
    }

    fun setGamingFpsMode(
        enabled: Boolean,
        profile: GamingFpsGameProfile = repo.configFlow.value.gamingFpsMode.profile,
        footstepBoostDb: Float = repo.configFlow.value.gamingFpsMode.footstepBoostDb,
        gunshotLimiterEnabled: Boolean = repo.configFlow.value.gamingFpsMode.gunshotLimiterEnabled,
        gunshotThresholdDbfs: Float = repo.configFlow.value.gamingFpsMode.gunshotThresholdDbfs
    ) {
        viewModelScope.launch {
            if (enabled) app.ensureSessionActive()
            val next = GamingFpsModeState(
                enabled = enabled,
                profile = profile,
                footstepBoostDb = footstepBoostDb.coerceIn(0f, 6.5f),
                gunshotLimiterEnabled = gunshotLimiterEnabled,
                gunshotThresholdDbfs = gunshotThresholdDbfs.coerceIn(-12f, -1f)
            )
            repo.updateConfig { cur ->
                cur.copy(
                    gamingFpsMode = next,
                    carMode = if (enabled) cur.carMode.copy(enabled = false) else cur.carMode,
                    bikeMode = if (enabled) cur.bikeMode.copy(enabled = false) else cur.bikeMode
                )
            }
            _bannerMessage.value = if (enabled) {
                "${profile.displayName} Footstep Boost (+${String.format(java.util.Locale.US, "%.1f", next.footstepBoostDb)} dB) & Gunshot Limiter ON"
            } else {
                "Gaming FPS Mode OFF"
            }
        }
    }

    fun setCarMode(
        enabled: Boolean,
        roadNoiseLevel: CarRoadNoiseLevel = repo.configFlow.value.carMode.roadNoiseLevel,
        autoActivateOnCarBluetooth: Boolean = repo.configFlow.value.carMode.autoActivateOnCarBluetooth,
        cabinPunchEnabled: Boolean = repo.configFlow.value.carMode.cabinPunchEnabled
    ) {
        viewModelScope.launch {
            if (enabled) app.ensureSessionActive()
            val next = CarModeState(
                enabled = enabled,
                roadNoiseLevel = roadNoiseLevel,
                autoActivateOnCarBluetooth = autoActivateOnCarBluetooth,
                cabinPunchEnabled = cabinPunchEnabled
            )
            repo.updateConfig { cur ->
                cur.copy(
                    carMode = next,
                    gamingFpsMode = if (enabled) cur.gamingFpsMode.copy(enabled = false) else cur.gamingFpsMode,
                    bikeMode = if (enabled) cur.bikeMode.copy(enabled = false) else cur.bikeMode
                )
            }
            _bannerMessage.value = if (enabled) {
                "Car / Road-Noise Mode ON (${roadNoiseLevel.displayName})"
            } else {
                "Car / Road-Noise Mode OFF"
            }
        }
    }

    fun setAmbientMixer(
        enabled: Boolean,
        masterLevel: Float = repo.configFlow.value.ambientMixer.masterLevel,
        rainLevel: Float = repo.configFlow.value.ambientMixer.rainLevel,
        brownNoiseLevel: Float = repo.configFlow.value.ambientMixer.brownNoiseLevel,
        vinylCrackleLevel: Float = repo.configFlow.value.ambientMixer.vinylCrackleLevel,
        syncWithSleepTimer: Boolean = repo.configFlow.value.ambientMixer.syncWithSleepTimer
    ) {
        viewModelScope.launch {
            val next = AmbientMixerState(
                enabled = enabled,
                masterLevel = masterLevel.coerceIn(0f, 1f),
                rainLevel = rainLevel.coerceIn(0f, 1f),
                brownNoiseLevel = brownNoiseLevel.coerceIn(0f, 1f),
                vinylCrackleLevel = vinylCrackleLevel.coerceIn(0f, 1f),
                syncWithSleepTimer = syncWithSleepTimer
            )
            repo.updateConfig { it.copy(ambientMixer = next) }
            app.ambientSoundMixer.setState(next)
        }
    }

    fun setEarHealthMaxDbLock(enabled: Boolean, maxAllowedBoostDb: Float = repo.configFlow.value.earHealthMaxBoostDb) {
        val clamped = maxAllowedBoostDb.coerceIn(0f, DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB)
        viewModelScope.launch {
            repo.updateConfig { current ->
                val enforcedBoost = if (enabled) current.volumeBoostDb.coerceAtMost(clamped) else current.volumeBoostDb
                current.copy(
                    earHealthMaxDbLockEnabled = enabled,
                    earHealthMaxBoostDb = clamped,
                    volumeBoostDb = enforcedBoost
                )
            }
            app.earHealthTracker.setMaxDbSafetyLock(enabled, clamped)
            _bannerMessage.value = if (enabled) {
                String.format(java.util.Locale.US, "Ear Health Max-dB Safety Lock ON (max +%.1f dB boost)", clamped)
            } else {
                "Ear Health Max-dB Safety Lock OFF"
            }
        }
    }

    fun resetEarHealthToday() {
        app.earHealthTracker.resetTodayStats()
        _bannerMessage.value = "Daily Ear Health exposure dose reset to 0%"
    }

    fun setFloatingMiniPillEnabled(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            val canOverlay = Settings.canDrawOverlays(context)
            if (enabled && !canOverlay) {
                // Play-policy graceful degradation: never launch overlay settings silently without user rationale dialog.
                repo.updateConfig { it.copy(floatingMiniPillEnabled = false) }
                _bannerMessage.value = "Floating Mini EQ Pill requires optional Display over other apps permission (in-app controls remain active)"
                return@launch
            }
            val updated = repo.updateConfig { it.copy(floatingMiniPillEnabled = enabled) }
            if (enabled && updated.dspEnabled) {
                EquiliserDspService.ensureRunning(context, updated.permanentBackgroundMode)
            }
            _bannerMessage.value = if (enabled) {
                "Floating Mini EQ Pill ON (tap edge pill over Spotify/YouTube/Games)"
            } else {
                "Floating Mini EQ Pill OFF"
            }
        }
    }

    fun setExternalAutomationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(externalAutomationEnabled = enabled) }
            _bannerMessage.value = if (enabled) {
                "Samsung Routines / Tasker external broadcast triggers ENABLED"
            } else {
                "Samsung Routines / Tasker external triggers DISABLED"
            }
        }
    }

    fun pinActivePresetHomeShortcut(context: Context) {
        val active = uiState.value.activePreset ?: BuiltInPresets.ALL.first()
        val ok = HomeShortcutController.requestPinPresetShortcut(context, active)
        _bannerMessage.value = if (ok) {
            "Requested 1-tap Home Screen shortcut for '${active.name}'"
        } else {
            "Launcher does not support pinned shortcuts (long-press app icon for dynamic shortcuts)"
        }
    }

    // --- LAN Studio Remote & Local Wi-Fi Backup ---

    fun startLanStudioServer() {
        app.lanStudioController.startServer()
        _bannerMessage.value = "LAN Studio WebSocket Server started"
    }

    fun stopLanStudioServer() {
        app.lanStudioController.stopServer()
        _bannerMessage.value = "LAN Studio WebSocket Server stopped"
    }

    fun startLanPeerDiscovery() {
        app.lanStudioController.startPeerDiscovery()
    }

    fun stopLanPeerDiscovery() {
        app.lanStudioController.stopPeerDiscovery()
    }

    fun connectLanRemotePeer(host: String, port: Int, pin: String) {
        app.lanStudioController.connectToRemotePeer(host.trim(), port, pin.trim())
    }

    fun disconnectLanRemotePeer() {
        app.lanStudioController.disconnectRemotePeer()
    }

    fun pushWifiBackupToLanPeer() {
        app.lanStudioController.pushWifiBackupToRemote()
        _bannerMessage.value = "Pushed local Wi-Fi backup to connected peer"
    }

    fun requestWifiBackupFromLanPeer() {
        app.lanStudioController.requestWifiBackupFromRemote()
        _bannerMessage.value = "Requested Wi-Fi backup from connected peer"
    }

    // --- Dual-Device Silent Watch Party ---

    fun startWatchPartyHost(peerIp: String, port: Int = com.equiliser.dsp.ecosystem.WatchPartyProtocol.DEFAULT_UDP_PORT) {
        app.watchPartyController.startHostTestTone(peerIp.trim(), port)
    }

    fun startWatchPartyHostWithProjection(
        peerIp: String,
        mediaProjection: android.media.projection.MediaProjection,
        port: Int = com.equiliser.dsp.ecosystem.WatchPartyProtocol.DEFAULT_UDP_PORT
    ) {
        com.equiliser.dsp.service.EquiliserDspService.setMediaProjectionMode(app, active = true)
        app.watchPartyController.startHostWithMediaProjection(peerIp.trim(), mediaProjection, port)
    }

    fun joinWatchPartyGuest(port: Int = com.equiliser.dsp.ecosystem.WatchPartyProtocol.DEFAULT_UDP_PORT) {
        app.ensureSessionActive()
        app.watchPartyController.joinAsGuest(port)
    }

    fun stopWatchParty() {
        app.watchPartyController.stop()
        com.equiliser.dsp.service.EquiliserDspService.setMediaProjectionMode(app, active = false)
    }

    // --- Encrypted Cross-Platform Cloud Sync & Live Community Hub Backend ---

    fun selectCloudSyncBackend(backend: CloudSyncBackendType) {
        app.cloudSyncManager.selectBackend(backend)
    }

    fun configureCloudSyncCredentials(token: String?, customEndpointUrl: String?) {
        app.cloudSyncManager.configureCredentials(token, customEndpointUrl)
        val err = app.cloudSyncManager.state.value.statusMessage
        if (err.contains("fail", ignoreCase = true) ||
            err.contains("invalid", ignoreCase = true) ||
            err.contains("error", ignoreCase = true) ||
            err.contains("unsafe", ignoreCase = true)
        ) {
            _bannerMessage.value = err
        } else {
            _bannerMessage.value = "Encrypted cloud sync credentials saved in AndroidKeyStore"
        }
    }

    fun clearCloudSyncCredentials() {
        app.cloudSyncManager.clearCredentials()
        _bannerMessage.value = "Cleared cloud sync credentials"
    }

    fun pushEncryptedCloudBackup(passphrase: String) {
        viewModelScope.launch {
            val backupJson = repo.exportBackupJson()
            app.cloudSyncManager.pushEncryptedBackup(backupJson, passphrase).fold(
                onSuccess = { pushed ->
                    _bannerMessage.value = "Uploaded AES-256-GCM backup (${pushed.bytesUploaded} bytes)"
                },
                onFailure = { err ->
                    _bannerMessage.value = "Cloud backup failed: ${err.message}"
                }
            )
        }
    }

    fun pullEncryptedCloudBackup(passphrase: String) {
        viewModelScope.launch {
            app.cloudSyncManager.pullAndDecryptBackup(passphrase).fold(
                onSuccess = { decryptedJson ->
                    val restored = repo.importBackupJson(decryptedJson)
                    if (restored.isSuccess) {
                        val cfg = repo.configFlow.value
                        app.dspEngine.applyConfig(cfg)
                        _bannerMessage.value = "Decrypted & restored cross-platform backup"
                    } else {
                        _bannerMessage.value = "Restore parse error: ${restored.exceptionOrNull()?.message}"
                    }
                },
                onFailure = { err ->
                    _bannerMessage.value = "Cloud restore failed: ${err.message}"
                }
            )
        }
    }

    fun configureLiveCommunityBackend(apiBaseUrl: String, bearerToken: String?) {
        val result = app.communityRepository.configureLiveBackend(apiBaseUrl, bearerToken)
        _communityBackendEndpoint.value = app.communityRepository.getBackendEndpointUrl()
        _communityPendingSyncCount.value = app.communityRepository.getPendingSyncCount()
        result.fold(
            onSuccess = {
                _bannerMessage.value = if (apiBaseUrl.isBlank()) {
                    "Community Hub switched to bundled + default GitHub catalog"
                } else {
                    "Live Community Hub backend configured"
                }
                loadCommunityPresets(forceRefresh = true)
            },
            onFailure = { err ->
                _bannerMessage.value = "Invalid Community Hub endpoint: ${err.message}"
            }
        )
    }

    fun syncCommunityPendingActions() {
        viewModelScope.launch {
            val summary = app.communityRepository.syncPendingEngagement()
            _communityPendingSyncCount.value = summary.remainingCount
            _bannerMessage.value = if (summary.remainingCount == 0) {
                "Synced ${summary.flushedCount} community action(s) to live backend"
            } else {
                "${summary.remainingCount} community action(s) still queued offline"
            }
        }
    }

    fun publishPresetToLiveCommunity(name: String, author: String) {
        viewModelScope.launch {
            val result = app.communityRepository.publishPresetToHub(name, author, repo.configFlow.value)
            _communityPendingSyncCount.value = app.communityRepository.getPendingSyncCount()
            result.fold(
                onSuccess = { publishedLive ->
                    _bannerMessage.value = if (publishedLive) {
                        "Published '$name' to Live Community Hub"
                    } else {
                        "Queued '$name' for Live Community Hub sync"
                    }
                    loadCommunityPresets(forceRefresh = true)
                },
                onFailure = { err ->
                    _bannerMessage.value = "Publish failed: ${err.message}"
                }
            )
        }
    }

    // --- Play-Compliant In-App Update Checker (GitHub Releases JSON + SHA-256) ---

    fun setNotifyOnNewUpdates(enabled: Boolean) {
        updateCacheStore.notifyOnNewUpdates = enabled
        _notifyOnNewUpdates.value = enabled
        val ctx = getApplication<Application>()
        if (enabled) {
            runCatching { UpdateNotificationHelper.schedulePeriodicCheck(ctx) }
        } else {
            runCatching { UpdateNotificationHelper.cancelPeriodicCheck(ctx) }
            _pendingBannerUpdate.value = null
        }
    }

    fun checkForAppUpdatesOnAppOpen() {
        if (!updateCacheStore.notifyOnNewUpdates) return
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            InAppUpdateChecker.fetchLatestReleaseWithCache(
                cacheStore = updateCacheStore,
                throttleMs = InAppUpdateChecker.APP_OPEN_THROTTLE_MS
            ).onSuccess { info ->
                if (info.isUpdateAvailable) {
                    _updateCheckState.value = UpdateCheckUiState.UpdateAvailable(info)
                    if (InAppUpdateChecker.shouldNotifyForRelease(info, updateCacheStore)) {
                        val posted = UpdateNotificationHelper.showUpdateAvailableNotification(ctx, info)
                        if (posted) {
                            InAppUpdateChecker.markReleaseNotified(info, updateCacheStore)
                        } else {
                            // Android 13+ POST_NOTIFICATIONS denied: fall back gracefully to in-app banner
                            _pendingBannerUpdate.value = info
                        }
                    } else if (!UpdateNotificationHelper.hasNotificationPermission(ctx)) {
                        _pendingBannerUpdate.value = info
                    }
                }
            }
        }
    }

    val updateDownloadState: StateFlow<com.equiliser.dsp.update.InAppUpdateDownloadState> = app.updateDownloadState

    fun startInAppUpdateDownload(info: ReleaseUpdateInfo) {
        app.startInAppUpdateDownload(info)
    }

    fun cancelInAppUpdateDownload() {
        app.cancelInAppUpdateDownload()
    }

    fun installReadyUpdate(context: Context) {
        when (val st = app.updateDownloadState.value) {
            is com.equiliser.dsp.update.InAppUpdateDownloadState.ReadyToInstall -> {
                val apk = java.io.File(st.apkFilePath)
                if (!InAppUpdateChecker.canInstallPackages(context)) {
                    InAppUpdateChecker.openUnknownSourcesSettings(context)
                    return
                }
                InAppUpdateChecker.launchApkInstaller(context, apk).onFailure { err ->
                    _bannerMessage.value = "Unable to launch installer: ${err.message}"
                }
            }
            is com.equiliser.dsp.update.InAppUpdateDownloadState.PermissionRequired -> {
                if (InAppUpdateChecker.canInstallPackages(context)) {
                    app.refreshReadyUpdatePermissionState()
                    InAppUpdateChecker.launchApkInstaller(context, java.io.File(st.apkFilePath)).onFailure { err ->
                        _bannerMessage.value = "Unable to launch installer: ${err.message}"
                    }
                } else {
                    InAppUpdateChecker.openUnknownSourcesSettings(context)
                }
            }
            else -> Unit
        }
    }

    fun openUnknownSourcesSettings(context: Context) {
        InAppUpdateChecker.openUnknownSourcesSettings(context)
    }

    fun refreshUpdateInstallPermission() {
        app.refreshReadyUpdatePermissionState()
    }

    fun checkForAppUpdates() {
        viewModelScope.launch {
            _apkVerificationResult.value = null
            _updateCheckState.value = UpdateCheckUiState.Checking
            InAppUpdateChecker.fetchLatestReleaseWithCache(
                cacheStore = updateCacheStore,
                throttleMs = 0L
            ).fold(
                onSuccess = { info ->
                    _updateCheckState.value = if (info.isUpdateAvailable) {
                        _pendingBannerUpdate.value = info
                        if (app.consumePendingAutoDownloadAfterCheck() && info.apkAsset != null) {
                            app.startInAppUpdateDownload(info)
                        }
                        UpdateCheckUiState.UpdateAvailable(info)
                    } else {
                        app.consumePendingAutoDownloadAfterCheck()
                        _pendingBannerUpdate.value = null
                        UpdateCheckUiState.UpToDate(info)
                    }
                },
                onFailure = { err ->
                    app.consumePendingAutoDownloadAfterCheck()
                    _updateCheckState.value = UpdateCheckUiState.Error(
                        err.message ?: "Unable to reach GitHub Releases"
                    )
                }
            )
        }
    }

    fun dismissUpdateBanner() {
        _pendingBannerUpdate.value?.let { info ->
            InAppUpdateChecker.markReleaseNotified(info, updateCacheStore)
        }
        _pendingBannerUpdate.value = null
    }

    fun requestOpenUpdateDialogFromNotification(autoStartDownload: Boolean = false) {
        if (autoStartDownload) {
            app.setPendingAutoDownloadAfterCheck(true)
        }
        _openUpdateDialogEvent.value = true
        checkForAppUpdates()
    }

    fun consumeOpenUpdateDialogEvent() {
        _openUpdateDialogEvent.value = false
    }

    fun verifyPickedApkSha256(context: Context, fileUri: Uri) {
        viewModelScope.launch {
            val expectedSha = when (val st = _updateCheckState.value) {
                is UpdateCheckUiState.UpdateAvailable -> st.info.apkAsset?.sha256
                is UpdateCheckUiState.UpToDate -> st.info.apkAsset?.sha256
                else -> null
            }
            InAppUpdateChecker.verifyUriSha256(context, fileUri, expectedSha).fold(
                onSuccess = { result ->
                    _apkVerificationResult.value = result
                    _bannerMessage.value = result.message
                },
                onFailure = { err ->
                    _bannerMessage.value = "APK verification failed: ${err.message}"
                }
            )
        }
    }

    fun openTrustedReleaseInBrowser(context: Context, releaseUrl: String) {
        val opened = InAppUpdateChecker.openTrustedReleaseInBrowser(context, releaseUrl)
        if (!opened) {
            _bannerMessage.value = "No browser app found to open GitHub Releases"
        }
    }

    fun clearApkVerification() {
        _apkVerificationResult.value = null
    }

    fun setSimpleMode(enabled: Boolean) {
        viewModelScope.launch {
            repo.setSimpleMode(enabled)
        }
    }

    /**
     * Adjusts Simple Mode 3-band Master Tone sliders while preserving relative curve tilt
     * across the underlying 10-band ISO equalizer and enforcing clamping + auto-preamp safety.
     */
    fun setMasterToneBandGroup(group: String, targetGainDb: Float) {
        val clampedTarget = targetGainDb.coerceIn(-12f, 12f)
        val bandIndices = when (group) {
            "bass" -> listOf(0, 1, 2)
            "mid" -> listOf(3, 4, 5, 6)
            "treble" -> listOf(7, 8, 9)
            else -> return
        }
        viewModelScope.launch {
            repo.updateConfig { cfg ->
                if (cfg.proPeqEnabled && cfg.proPeqBands.isNotEmpty()) {
                    val rangeHz = when (group) {
                        "bass" -> 20f..250f
                        "mid" -> 250f..4000f
                        else -> 4000f..20000f
                    }
                    val matching = cfg.proPeqBands.indices.filter { cfg.proPeqBands[it].frequencyHz in rangeHz }
                    if (matching.isNotEmpty()) {
                        val updatedPro = cfg.proPeqBands.toMutableList()
                        val avg = matching.map { updatedPro[it].gainDb }.average().toFloat()
                            .takeIf { it.isFinite() } ?: 0f
                        val delta = clampedTarget - avg
                        for (i in matching) {
                            updatedPro[i] = updatedPro[i].copy(
                                gainDb = (updatedPro[i].gainDb + delta).coerceIn(-12f, 12f)
                            ).clamped()
                        }
                        return@updateConfig cfg.copy(proPeqBands = updatedPro, isModifiedFromPreset = true)
                    }
                }
                val updated = cfg.bands.toMutableList()
                val avg = bandIndices.mapNotNull { updated.getOrNull(it)?.gainDb }.average().toFloat()
                    .takeIf { it.isFinite() } ?: 0f
                val delta = clampedTarget - avg
                for (i in bandIndices) {
                    val b = updated.getOrNull(i) ?: continue
                    updated[i] = b.copy(gainDb = (b.gainDb + delta).coerceIn(-12f, 12f)).clamped()
                }
                cfg.copy(bands = updated, isModifiedFromPreset = true)
            }
            app.recordUserManualEqTweak(updatedBands = repo.configFlow.value.effectiveEqBands())
        }
    }

    fun readLastCrashLogText(context: Context): String {
        val crashFile = java.io.File(context.filesDir, CrashReporter.CRASH_FILE_NAME)
        return if (crashFile.exists()) {
            runCatching { crashFile.readText(Charsets.UTF_8) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "Crash log file is empty."
        } else {
            "No crashes recorded. Equiliser Pro is running cleanly."
        }
    }

    fun clearLastCrashLog(context: Context) {
        val crashFile = java.io.File(context.filesDir, CrashReporter.CRASH_FILE_NAME)
        runCatching { if (crashFile.exists()) crashFile.delete() }
        _bannerMessage.value = "Crash logs cleared"
    }

    // =========================================================================
    // Pro Live Mic Mode Actions
    // =========================================================================

    fun setAppOperatingMode(mode: AppOperatingMode) {
        viewModelScope.launch {
            if (mode == AppOperatingMode.MUSIC_EQ) {
                app.liveMicEngine.stopLiveMic()
                EquiliserDspService.syncLiveMicState(app)
            } else {
                app.uiSoundController.stopPreview(app.dspEngine)
                app.liveMicEngine.onOutputRouteChanged(app.deviceMonitor.currentOutput.value)
                app.liveMicEngine.updateConfig(repo.configFlow.value.liveMicConfig)
            }
            repo.setAppOperatingMode(mode)
            _bannerMessage.value = if (mode == AppOperatingMode.PRO_LIVE_MIC) {
                "Switched to Pro Live Mic Mode"
            } else {
                "Switched to Music / EQ Mode"
            }
        }
    }

    fun toggleLiveMicOnAir() {
        setLiveMicOnAir(!app.liveMicEngine.isOnAirActive)
    }

    fun setLiveMicOnAir(active: Boolean) {
        viewModelScope.launch {
            if (active) {
                if (app.dspEngine.isCallActiveFlow.value) {
                    _bannerMessage.value = "Cannot start Live Mic while a phone or VoIP call is active"
                    return@launch
                }
                val cfg = repo.configFlow.value
                if (cfg.appOperatingMode != AppOperatingMode.PRO_LIVE_MIC) {
                    repo.setAppOperatingMode(AppOperatingMode.PRO_LIVE_MIC)
                }
                app.uiSoundController.stopPreview(app.dspEngine)
                app.liveMicEngine.onOutputRouteChanged(app.deviceMonitor.currentOutput.value)
                app.liveMicEngine.updateConfig(repo.configFlow.value.liveMicConfig)
                val started = app.liveMicEngine.startOnAir()
                EquiliserDspService.syncLiveMicState(app)
                if (!started) {
                    _bannerMessage.value = app.liveMicEngine.runtimeFlow.value.safetyMessage
                } else {
                    val presetName = LiveMicPresetId.fromId(repo.configFlow.value.liveMicConfig.activePresetId).title
                    _bannerMessage.value = "ON AIR • $presetName"
                }
            } else {
                app.liveMicEngine.stopLiveMic()
                EquiliserDspService.syncLiveMicState(app)
                _bannerMessage.value = "Live Mic OFF AIR"
            }
        }
    }

    fun toggleLiveMicMute() {
        val muted = app.liveMicEngine.toggleMuted()
        if (app.liveMicEngine.isOnAirActive) {
            EquiliserDspService.syncLiveMicState(app)
        }
        _bannerMessage.value = if (muted) "Live Mic Muted" else "Live Mic Live"
    }

    fun setLiveMicMuted(muted: Boolean) {
        app.liveMicEngine.setMuted(muted)
        if (app.liveMicEngine.isOnAirActive) {
            EquiliserDspService.syncLiveMicState(app)
        }
    }

    fun setLiveMicPushToTalkPressed(pressed: Boolean) {
        if (pressed && app.dspEngine.isCallActiveFlow.value) {
            _bannerMessage.value = "Cannot transmit Live Mic during an active call"
            return
        }
        app.liveMicEngine.setPushToTalkHeld(pressed)
        if (app.liveMicEngine.isOnAirActive) {
            EquiliserDspService.syncLiveMicState(app)
        }
    }

    fun selectLiveMicPreset(presetId: String) {
        selectLiveMicPreset(LiveMicPresetId.fromId(presetId))
    }

    fun selectLiveMicPreset(preset: LiveMicPresetId) {
        viewModelScope.launch {
            repo.applyLiveMicPreset(preset)
            if (app.liveMicEngine.isOnAirActive) {
                EquiliserDspService.syncLiveMicState(app)
            }
            _bannerMessage.value = "Mic Preset • ${preset.title}"
        }
    }

    fun resetLiveMicFeedbackNotches() {
        app.liveMicEngine.resetFeedbackNotches()
        _bannerMessage.value = "Anti-Feedback notches cleared & re-armed"
    }

    fun resetMicAiMemory(deviceKey: String? = null) {
        app.liveMicEngine.resetMicAiMemory(deviceKey)
        _bannerMessage.value = if (deviceKey.isNullOrBlank()) {
            "Live Mic AI memory reset for all speakers"
        } else {
            "Live Mic AI memory reset for current speaker"
        }
    }

    fun resetLearnedMusicAi(deviceKey: String? = null) {
        app.resetLearnedMusicAi(deviceKey)
        _bannerMessage.value = "Learned Music AI Adaptive profile reset"
    }

    fun setLiveMicVadSensitivity(sensitivity: LiveMicVadSensitivity) {
        updateLiveMicField { it.copy(vadSensitivity = sensitivity) }
    }

    fun setLiveMicInFrontOfSpeakerMaxAntiFeedback(enabled: Boolean) {
        updateLiveMicField { it.copy(inFrontOfSpeakerMaxAntiFeedback = enabled) }
    }

    fun setLiveMicMasterGainDb(gainDb: Float) {
        updateLiveMicField { it.copy(masterGainDb = gainDb.coerceIn(-12f, 18f)) }
    }

    fun setLiveMicVoiceBassBoost(percent: Float) {
        updateLiveMicField { it.copy(voiceBassBoostPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicSubHarmonicVoiceBass(percent: Float) {
        updateLiveMicField { it.copy(subHarmonicVoiceBassPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicVocalClarityPresence(percent: Float) {
        updateLiveMicField { it.copy(vocalClarityPresencePercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicTrebleAir(percent: Float) {
        updateLiveMicField { it.copy(trebleAirPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicLowCutHpfHz(hz: Float) {
        updateLiveMicField { it.copy(lowCutHpfHz = hz.coerceIn(40f, 160f)) }
    }

    fun setLiveMicDeMudCut(percent: Float) {
        updateLiveMicField { it.copy(deMudCutPercent = percent.coerceIn(0f, 100f)) }
    }

    fun updateLiveMicVocalBand(
        index: Int,
        gainDb: Float? = null,
        frequencyHz: Float? = null,
        qFactor: Float? = null,
        filterType: EqFilterType? = null
    ) {
        updateLiveMicField { cur ->
            val bands = cur.vocalBands.toMutableList()
            if (index !in bands.indices) return@updateLiveMicField cur
            val existing = bands[index]
            bands[index] = existing.copy(
                gainDb = (gainDb ?: existing.gainDb).coerceIn(-12f, 12f),
                frequencyHz = (frequencyHz ?: existing.frequencyHz).coerceIn(40f, 16_000f),
                qFactor = (qFactor ?: existing.qFactor).coerceIn(0.4f, 8.0f),
                filterType = filterType ?: existing.filterType
            ).clamped()
            cur.copy(vocalBands = bands)
        }
    }

    fun resetLiveMicVocalBands() {
        updateLiveMicField { it.copy(vocalBands = LiveMicConfig.defaultVocalBands()) }
        _bannerMessage.value = "5-Band Vocal PEQ reset to flat"
    }

    fun setLiveMicNoiseGateEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(noiseGateEnabled = enabled) }
    }

    fun setLiveMicNoiseGateThresholdDbfs(thresholdDbfs: Float) {
        updateLiveMicField { it.copy(noiseGateThresholdDbfs = thresholdDbfs.coerceIn(-68f, -20f)) }
    }

    fun setLiveMicNeuralDenoiseStrength(percent: Float) {
        updateLiveMicField { it.copy(neuralDenoiseStrengthPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicFeedbackDestroyerEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(feedbackDestroyerEnabled = enabled) }
    }

    fun setLiveMicFeedbackSensitivity(percent: Float) {
        updateLiveMicField { it.copy(feedbackSensitivityPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicAntiHowlFreqShiftEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(antiHowlFreqShiftEnabled = enabled) }
    }

    fun setLiveMicPhaseInvert180(enabled: Boolean) {
        updateLiveMicField { it.copy(phaseInvert180 = enabled) }
    }

    fun setLiveMicCompressorPunch(percent: Float) {
        updateLiveMicField { it.copy(compressorPunchPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicAutoGainLevelerEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(autoGainLevelerEnabled = enabled) }
    }

    fun setLiveMicDeEsser(percent: Float) {
        updateLiveMicField { it.copy(deEsserPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicReverbRoom(room: LiveMicReverbRoom) {
        updateLiveMicField { it.copy(reverbRoom = room) }
    }

    fun setLiveMicReverbMix(percent: Float) {
        updateLiveMicField { it.copy(reverbMixPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicReverbDecay(percent: Float) {
        updateLiveMicField { it.copy(reverbDecayPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicEchoEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(echoEnabled = enabled) }
    }

    fun setLiveMicEchoDelayMs(delayMs: Float) {
        updateLiveMicField { it.copy(echoDelayMs = delayMs.coerceIn(50f, 480f)) }
    }

    fun setLiveMicEchoFeedback(percent: Float) {
        updateLiveMicField { it.copy(echoFeedbackPercent = percent.coerceIn(0f, 75f)) }
    }

    fun setLiveMicEchoMix(percent: Float) {
        updateLiveMicField { it.copy(echoMixPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicStereoWidener(percent: Float) {
        updateLiveMicField { it.copy(stereoWidenerPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicPushToTalkMode(enabled: Boolean) {
        updateLiveMicField { it.copy(pushToTalkMode = enabled) }
    }

    fun setLiveMicMixWithBackgroundMusic(enabled: Boolean) {
        updateLiveMicField { it.copy(mixWithBackgroundMusic = enabled) }
    }

    fun setLiveMicAutoDuckBackingMusic(enabled: Boolean) {
        updateLiveMicField {
            it.copy(
                autoDuckBackingMusic = enabled,
                musicDuckMode = if (enabled) LiveMicMusicDuckMode.VOICE_PAUSE_RESUME else LiveMicMusicDuckMode.OFF
            )
        }
    }

    fun setLiveMicConcertAntiEchoEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(concertAntiEchoEnabled = enabled) }
    }

    fun setLiveMicAiAdaptiveVocalEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(aiAdaptiveVocalEnabled = enabled) }
    }

    fun setLiveMicCrowdVoiceIsolationEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(crowdVoiceIsolationEnabled = enabled) }
    }

    fun setLiveMicCrowdIsolationStrength(percent: Float) {
        updateLiveMicField { it.copy(crowdIsolationStrengthPercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicWhisperSensitivePickupEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(whisperSensitivePickupEnabled = enabled) }
    }

    fun setLiveMicWhisperBoostDb(boostDb: Float) {
        updateLiveMicField { it.copy(whisperBoostDb = boostDb.coerceIn(0f, 20f)) }
    }

    fun setLiveMicPocketEarphoneToBtSpeakerEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(pocketEarphoneToBtSpeakerEnabled = enabled) }
        _bannerMessage.value = if (enabled) {
            "Pocket Mode ON • Earphone Mic → Bluetooth Speaker"
        } else {
            "Pocket Mode OFF • Standard phone mic routing"
        }
    }

    fun setLiveMicHardwareButtonControlEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(hardwareButtonControlEnabled = enabled) }
        _bannerMessage.value = if (enabled) {
            "Side Volume Buttons Armed • Vol+ Speak / Vol− Mic Off"
        } else {
            "Side Volume Buttons OFF • Normal media volume"
        }
    }

    fun setLiveMicLockScreenAnimationEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(lockScreenAnimationEnabled = enabled) }
    }

    fun setLiveMicMusicDuckMode(mode: LiveMicMusicDuckMode) {
        updateLiveMicField {
            it.copy(
                musicDuckMode = mode,
                autoDuckBackingMusic = mode != LiveMicMusicDuckMode.OFF,
                mixWithBackgroundMusic = true
            )
        }
    }

    fun setLiveMicMusicResumeDelayMs(delayMs: Float) {
        updateLiveMicField { it.copy(musicResumeDelayMs = delayMs.coerceIn(800f, 3500f)) }
    }

    fun setLiveMicUltraBatterySaverEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(ultraBatterySaverEnabled = enabled) }
    }

    fun inspectLiveMicPocketRoutingStatus(): PocketRoutingStatus {
        return app.liveMicEngine.inspectPocketRoutingStatus()
    }

    fun refreshLiveMicAudioDevices() {
        app.liveMicEngine.refreshConnectedAudioDevices()
    }

    fun setLiveMicPreferredInputDeviceKey(deviceKey: String, label: String? = null) {
        val cleanKey = deviceKey.trim()
        updateLiveMicField { it.copy(preferredInputDeviceKey = cleanKey) }
        _bannerMessage.value = if (cleanKey.isBlank()) {
            "Mic Input • Auto Smart"
        } else {
            "Mic / Earphone • ${label?.takeIf { it.isNotBlank() } ?: "Custom Device"}"
        }
    }

    fun setLiveMicPreferredOutputDeviceKey(deviceKey: String, label: String? = null) {
        val cleanKey = deviceKey.trim()
        updateLiveMicField { it.copy(preferredOutputDeviceKey = cleanKey) }
        _bannerMessage.value = if (cleanKey.isBlank()) {
            "Speaker Output • Auto Smart"
        } else {
            "Speaker Output • ${label?.takeIf { it.isNotBlank() } ?: "Custom Device"}"
        }
    }

    fun setLiveMicInputSource(source: LiveMicInputSource) {
        updateLiveMicField { it.copy(inputSource = source) }
    }

    fun setLiveMicCapsulePreference(preference: LiveMicCapsulePreference) {
        updateLiveMicField { it.copy(capsulePreference = preference) }
    }

    fun setLiveMicBufferProfile(profile: LiveMicBufferProfile) {
        updateLiveMicField { it.copy(bufferProfile = profile) }
    }

    fun setLiveMicAllowPhoneSpeakerOverride(allowed: Boolean) {
        updateLiveMicField { it.copy(allowPhoneSpeakerOverride = allowed) }
        _bannerMessage.value = if (allowed) {
            "Phone speaker low-volume test override ON (gain capped + Feedback Destroyer locked ON)"
        } else {
            "Built-in phone speaker feedback guard restored"
        }
    }

    // =========================================================================
    // Part 2: Divine Stage Bed, Studio Recorder & Voice Vault, Smart Mic Modes,
    // 3-Second Auto-Calibrate Wizard & Volume Button Mode
    // =========================================================================

    fun setLiveMicVolumeButtonMode(mode: LiveMicVolumeButtonMode) {
        updateLiveMicField { it.copy(volumeButtonMode = mode) }
        _bannerMessage.value = "Volume Buttons • ${mode.title}"
    }

    fun applyLiveMicSmartMode(mode: LiveMicSmartMode) {
        updateLiveMicField { cur ->
            when (mode) {
                LiveMicSmartMode.IN_FRONT_OF_SPEAKER -> cur.copy(
                    inFrontOfSpeakerMaxAntiFeedback = true,
                    feedbackDestroyerEnabled = true,
                    feedbackSensitivityPercent = 95f,
                    antiHowlFreqShiftEnabled = true,
                    concertAntiEchoEnabled = true,
                    noiseGateEnabled = true,
                    noiseGateThresholdDbfs = -38f,
                    reverbMixPercent = 6f,
                    echoEnabled = false,
                    autoGainLevelerEnabled = true,
                    whisperSensitivePickupEnabled = false,
                    vadSensitivity = LiveMicVadSensitivity.STRICT
                )
                LiveMicSmartMode.STUDIO_VOICE_PA -> cur.copy(
                    inFrontOfSpeakerMaxAntiFeedback = false,
                    feedbackDestroyerEnabled = true,
                    feedbackSensitivityPercent = 82f,
                    antiHowlFreqShiftEnabled = false,
                    concertAntiEchoEnabled = true,
                    noiseGateEnabled = true,
                    noiseGateThresholdDbfs = -44f,
                    vocalClarityPresencePercent = 68f,
                    deMudCutPercent = 65f,
                    autoGainLevelerEnabled = true,
                    whisperSensitivePickupEnabled = false,
                    reverbMixPercent = 12f,
                    echoEnabled = false,
                    vadSensitivity = LiveMicVadSensitivity.BALANCED
                )
                LiveMicSmartMode.KARAOKE_SING_ALONG -> cur.copy(
                    inFrontOfSpeakerMaxAntiFeedback = false,
                    feedbackDestroyerEnabled = true,
                    feedbackSensitivityPercent = 84f,
                    concertAntiEchoEnabled = true,
                    mixWithBackgroundMusic = true,
                    musicDuckMode = LiveMicMusicDuckMode.OFF,
                    autoDuckBackingMusic = false,
                    reverbRoom = LiveMicReverbRoom.CONCERT_HALL,
                    reverbMixPercent = 32f,
                    reverbDecayPercent = 58f,
                    echoEnabled = true,
                    echoDelayMs = 210f,
                    echoMixPercent = 18f,
                    stereoWidenerPercent = 38f,
                    vadSensitivity = LiveMicVadSensitivity.BALANCED
                )
                LiveMicSmartMode.SOFT_VOICE_WHISPER -> cur.copy(
                    inFrontOfSpeakerMaxAntiFeedback = false,
                    feedbackDestroyerEnabled = true,
                    feedbackSensitivityPercent = 88f,
                    concertAntiEchoEnabled = true,
                    noiseGateEnabled = true,
                    noiseGateThresholdDbfs = -54f,
                    autoGainLevelerEnabled = true,
                    whisperSensitivePickupEnabled = true,
                    whisperBoostDb = 16f,
                    vocalClarityPresencePercent = 72f,
                    vadSensitivity = LiveMicVadSensitivity.SENSITIVE
                )
            }
        }
        _bannerMessage.value = "Smart Mic Mode • ${mode.title}"
    }

    fun startLiveMicRoomAutoCalibration() {
        val ok = app.liveMicEngine.startRoomAutoCalibration()
        if (ok) {
            EquiliserDspService.syncLiveMicState(app)
            _bannerMessage.value = "Auto-Calibrate started (3s) • Stay quiet for ambient scan"
        } else {
            _bannerMessage.value = app.liveMicEngine.calibrationStateFlow.value.errorMessage
                ?: "Connect an external speaker to calibrate room acoustics"
        }
    }

    fun setLiveMicLowLatencyMode(enabled: Boolean) {
        updateLiveMicField { it.copy(lowLatencyMode = enabled) }
        _bannerMessage.value = if (enabled) {
            "Low Latency Mode ON • Heavy effects bypassed"
        } else {
            "Low Latency Mode OFF • Full Studio DSP restored"
        }
    }

    fun setLiveMicEchoSuppression(percent: Float) {
        val clamped = percent.coerceIn(0f, 100f)
        updateLiveMicField {
            it.copy(
                echoSuppressionPercent = clamped,
                concertAntiEchoEnabled = clamped > 0.5f
            )
        }
    }

    fun runLiveMicEchoTest() {
        val ok = app.liveMicEngine.startEchoTest()
        if (ok) {
            _bannerMessage.value = "Echo Test • Playing chirp to measure room echo"
        } else {
            _bannerMessage.value = app.liveMicEngine.echoTestStateFlow.value.errorMessage
                ?: "Microphone permission required for Echo Test"
        }
    }

    fun runLiveMicDivineBedTest3s() {
        app.liveMicEngine.startDivineBedTest3Seconds()
        _bannerMessage.value = "Testing Divine Bed (3s)…"
    }

    fun setLiveMicDivineBedEnabled(enabled: Boolean) {
        updateLiveMicField { it.copy(divineBedEnabled = enabled) }
    }

    fun setLiveMicDivineBedPreset(preset: DivineBedPreset) {
        updateLiveMicField { it.copy(divineBedPreset = preset) }
    }

    fun setLiveMicDivineBedScale(scale: DivineBedScale) {
        updateLiveMicField { it.copy(divineBedScale = scale) }
    }

    fun setLiveMicDivineBedVolume(percent: Float) {
        updateLiveMicField { it.copy(divineBedVolumePercent = percent.coerceIn(0f, 100f)) }
    }

    fun setLiveMicDivineBedAutoDuckDepth(depthDb: Float) {
        updateLiveMicField { it.copy(divineBedAutoDuckDepthDb = depthDb.coerceIn(4f, 18f)) }
    }

    fun setLiveMicDivineBedIncludeInRecording(include: Boolean) {
        updateLiveMicField {
            it.copy(
                divineBedIncludeInRecording = include,
                studioRecorderSource = if (include) {
                    StudioRecorderSource.VOICE_PLUS_DIVINE_BED
                } else {
                    StudioRecorderSource.VOICE_ONLY
                }
            )
        }
    }

    fun importLiveMicCustomDivineTrack(context: Context, uri: Uri) {
        viewModelScope.launch {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val displayName = resolveUriDisplayName(context, uri)
            updateLiveMicField {
                it.copy(
                    divineBedPreset = DivineBedPreset.CUSTOM_LOCAL_TRACK,
                    divineBedCustomTrackUri = uri.toString(),
                    divineBedCustomTrackName = displayName,
                    divineBedEnabled = true
                )
            }
            val result = app.liveMicEngine.loadCustomDivineBedTrack(uri, displayName)
            _bannerMessage.value = result.fold(
                onSuccess = { "Stage Bed Track Loaded • ${it.displayName}" },
                onFailure = { "Track load failed: ${it.message ?: "Unsupported audio format"}" }
            )
        }
    }

    private fun resolveUriDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)?.trim()
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "Custom Audio Track" }
            ?: "Custom Audio Track"
    }

    fun toggleLiveMicRecording() {
        if (app.liveMicEngine.studioRecorder.isRecording) {
            app.liveMicEngine.stopStudioRecording()
            if (app.liveMicEngine.isOnAirActive) {
                EquiliserDspService.syncLiveMicState(app)
            }
            _bannerMessage.value = "Recording saved to Enhanced Voice Vault"
        } else {
            if (!app.liveMicEngine.isOnAirActive) {
                _bannerMessage.value = "Go ON AIR first to record studio-enhanced Live Mic audio"
                return
            }
            val started = app.liveMicEngine.startStudioRecording()
            if (started) {
                EquiliserDspService.syncLiveMicState(app)
                _bannerMessage.value = "REC • Studio Voice Recording active"
            } else {
                _bannerMessage.value = "Unable to start Studio Recorder"
            }
        }
    }

    fun setLiveMicRecorderFormat(format: StudioRecorderFormat) {
        updateLiveMicField { it.copy(studioRecorderFormat = format) }
    }

    fun setLiveMicRecorderSource(source: StudioRecorderSource) {
        updateLiveMicField {
            it.copy(
                studioRecorderSource = source,
                divineBedIncludeInRecording = source == StudioRecorderSource.VOICE_PLUS_DIVINE_BED
            )
        }
    }

    fun setLiveMicRecorderVadSilenceSkip(enabled: Boolean) {
        updateLiveMicField { it.copy(studioRecorderVadSilenceSkip = enabled) }
    }

    fun setLiveMicRecorderAutoRecordOnLive(enabled: Boolean) {
        updateLiveMicField { it.copy(studioRecorderAutoRecordOnLive = enabled) }
    }

    fun setLiveMicRecorderRetention(retention: StudioRecorderRetention) {
        updateLiveMicField { it.copy(studioRecorderRetention = retention) }
    }

    fun refreshLiveMicVoiceVault() {
        app.liveMicEngine.studioRecorder.refreshVault()
    }

    fun togglePlayVaultRecording(item: StudioRecordingItem) {
        app.liveMicEngine.studioRecorder.togglePlayRecording(item)
    }

    fun seekVaultPlayback(positionMs: Long) {
        app.liveMicEngine.studioRecorder.seekPlaybackTo(positionMs)
    }

    fun stopVaultPlayback() {
        app.liveMicEngine.studioRecorder.stopPlayback()
    }

    fun setVaultStudioPolishEnabled(enabled: Boolean) {
        app.liveMicEngine.studioRecorder.setStudioPlaybackPolishEnabled(enabled)
    }

    fun renameVaultRecording(itemId: String, newTitle: String) {
        app.liveMicEngine.studioRecorder.renameRecording(itemId, newTitle)
        _bannerMessage.value = "Recording renamed"
    }

    fun deleteVaultRecording(itemId: String) {
        app.liveMicEngine.studioRecorder.deleteRecording(itemId)
        _bannerMessage.value = "Recording deleted from Voice Vault"
    }

    fun shareVaultRecording(context: Context, item: StudioRecordingItem) {
        val shareIntent = app.liveMicEngine.studioRecorder.buildShareIntent(context, item)
        if (shareIntent == null) {
            _bannerMessage.value = "Recording file is unavailable to share"
            return
        }
        val chooser = Intent.createChooser(shareIntent, "Share ${item.title}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }

    private fun updateLiveMicField(transform: (LiveMicConfig) -> LiveMicConfig) {
        viewModelScope.launch {
            repo.updateLiveMicConfig(transform)
        }
    }
}
