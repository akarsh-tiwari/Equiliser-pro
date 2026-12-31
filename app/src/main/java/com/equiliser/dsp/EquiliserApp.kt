package com.equiliser.dsp

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.equiliser.dsp.audio.AdaptiveCurveBlender
import com.equiliser.dsp.audio.AdaptiveNoiseCompensatedEq
import com.equiliser.dsp.audio.AdaptivePersonalizationEngine
import com.equiliser.dsp.audio.AiProfileIsolationStore
import com.equiliser.dsp.audio.AudioDeviceMonitor
import com.equiliser.dsp.audio.AudioVisualizerEngine
import com.equiliser.dsp.audio.AutoAdaptiveEqController
import com.equiliser.dsp.audio.AutoClassificationDecision
import com.equiliser.dsp.audio.BluetoothPresetController
import com.equiliser.dsp.audio.CallVoipNeuralDenoiser
import com.equiliser.dsp.audio.DspEngineManager
import com.equiliser.dsp.audio.LiteRtAudioClassifier
import com.equiliser.dsp.audio.MultiHeadNeuralPrediction
import com.equiliser.dsp.audio.MultiInstrumentAntiMaskingEngine
import com.equiliser.dsp.audio.SleepTimerController
import com.equiliser.dsp.audio.SmartAutoPresetClassifier
import com.equiliser.dsp.audio.StemAwareEqAndCinemaEngine
import com.equiliser.dsp.audio.TrackAlbumSmartMemory
import com.equiliser.dsp.audio.UiSoundAndPreviewController
import com.equiliser.dsp.audio.ZeroFeelAutoPilotMorpher
import com.equiliser.dsp.audio.calibration.AudioDiagnosticEngine
import com.equiliser.dsp.audio.calibration.AudiogramCalibrationEngine
import com.equiliser.dsp.audio.calibration.HardwareAudioLockController
import com.equiliser.dsp.audio.calibration.HeadTrackingSpatialController
import com.equiliser.dsp.audio.calibration.MicAcousticCalibrationEngine
import com.equiliser.dsp.audio.calibration.ReferenceTrackMatchEqEngine
import com.equiliser.dsp.audio.dsp.ai.AiRuntimeCoordinator
import com.equiliser.dsp.audio.mic.LiveMicEngine
import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.AppOperatingMode
import com.equiliser.dsp.model.AudioContentCategory
import com.equiliser.dsp.model.AutoEqHeadphoneProfile
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.preset.AutoEqDatabase
import com.equiliser.dsp.preset.BuiltInPresets
import java.io.File
import com.equiliser.dsp.community.CommunityPresetRepository
import com.equiliser.dsp.crash.CrashReporter
import com.equiliser.dsp.data.EngagementPrefsManager
import com.equiliser.dsp.data.EquiliserRepository
import com.equiliser.dsp.model.QuickTileTapMode
import com.equiliser.dsp.security.IntegrityReport
import com.equiliser.dsp.security.RuntimeIntegrityGuard
import com.equiliser.dsp.service.EquiliserDspService
import com.equiliser.dsp.tile.EquiliserTileService
import com.equiliser.dsp.widget.EquiliserWidgetProvider
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.max

class EquiliserApp : Application() {

    internal val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, err ->
            CrashReporter.recordNonFatal(this, "appScope", err)
        }
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val adaptiveDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val adaptiveScope = CoroutineScope(
        SupervisorJob() + adaptiveDispatcher + CoroutineExceptionHandler { _, err ->
            CrashReporter.recordNonFatal(this, "adaptiveScope", err)
        }
    )
    private val externalControlMutex = Mutex()
    private val tasteOffsetsScratch = FloatArray(10)
    private val lastMorphedDeltaScratch = FloatArray(10)
    private var lastAdaptiveCommitDelta = FloatArray(10)
    @Volatile
    private var lastAdaptiveSwitchElapsedMs: Long = 0L
    @Volatile
    private var lastSpectralLearnElapsedMs: Long = 0L

    lateinit var repository: EquiliserRepository
        private set

    lateinit var dspEngine: DspEngineManager
        private set

    lateinit var visualizerEngine: AudioVisualizerEngine
        private set

    lateinit var deviceMonitor: AudioDeviceMonitor
        private set

    lateinit var uiSoundController: UiSoundAndPreviewController
        private set

    lateinit var sleepTimerController: SleepTimerController
        private set

    lateinit var engagementPrefs: EngagementPrefsManager
        private set

    lateinit var communityRepository: CommunityPresetRepository
        private set

    lateinit var personalizationEngine: AdaptivePersonalizationEngine
        private set

    lateinit var liteRtClassifier: LiteRtAudioClassifier
        private set

    lateinit var aiProfileIsolationStore: AiProfileIsolationStore
        private set

    val autoPresetClassifier = SmartAutoPresetClassifier()
    val autoAdaptiveController = AutoAdaptiveEqController()
    val adaptiveCurveBlender = AdaptiveCurveBlender()
    val zeroFeelAutoPilotMorpher = ZeroFeelAutoPilotMorpher()
    val multiInstrumentAntiMasking = MultiInstrumentAntiMaskingEngine()
    val callNeuralDenoiser = CallVoipNeuralDenoiser()
    val stemAwareCinemaEngine = StemAwareEqAndCinemaEngine()
    val adaptiveNoiseCompensator = AdaptiveNoiseCompensatedEq()
    val trackSmartMemory = TrackAlbumSmartMemory()
    val audiogramEngine = AudiogramCalibrationEngine()
    val referenceMatchEqEngine = ReferenceTrackMatchEqEngine()
    val diagnosticEngine = AudioDiagnosticEngine()

    lateinit var micCalibrationEngine: MicAcousticCalibrationEngine
        private set

    lateinit var headTrackingController: HeadTrackingSpatialController
        private set

    lateinit var hardwareAudioLockController: HardwareAudioLockController
        private set

    val ambientSoundMixer = com.equiliser.dsp.audio.power.AmbientSoundMixerEngine()

    lateinit var earHealthTracker: com.equiliser.dsp.audio.power.EarHealthTracker
        private set

    lateinit var lanStudioController: com.equiliser.dsp.ecosystem.LanStudioRemoteController
        private set

    lateinit var watchPartyController: com.equiliser.dsp.ecosystem.SilentWatchPartyController
        private set

    lateinit var cloudSyncManager: com.equiliser.dsp.ecosystem.EncryptedCloudSyncManager
        private set

    lateinit var liveMicEngine: LiveMicEngine
        private set

    @Volatile
    private var liveMicBypassedMusicEq: Boolean = false

    @Volatile
    private var lastOperatingMode: AppOperatingMode = AppOperatingMode.MUSIC_EQ

    private val _btAutoEqSuggestion = MutableStateFlow<AutoEqHeadphoneProfile?>(null)
    val btAutoEqSuggestion: StateFlow<AutoEqHeadphoneProfile?> = _btAutoEqSuggestion.asStateFlow()

    private val _updateDownloadState = MutableStateFlow<com.equiliser.dsp.update.InAppUpdateDownloadState>(
        com.equiliser.dsp.update.InAppUpdateDownloadState.Idle
    )
    val updateDownloadState: StateFlow<com.equiliser.dsp.update.InAppUpdateDownloadState> =
        _updateDownloadState.asStateFlow()
    private var updateDownloadJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var pendingAutoDownloadAfterCheck = false

    fun consumePendingAutoDownloadAfterCheck(): Boolean {
        val current = pendingAutoDownloadAfterCheck
        pendingAutoDownloadAfterCheck = false
        return current
    }

    fun setPendingAutoDownloadAfterCheck(pending: Boolean) {
        pendingAutoDownloadAfterCheck = pending
    }

    fun startInAppUpdateDownload(info: com.equiliser.dsp.update.ReleaseUpdateInfo) {
        if (updateDownloadJob?.isActive == true) return
        updateDownloadJob = appScope.launch {
            _updateDownloadState.value = com.equiliser.dsp.update.InAppUpdateDownloadState.Downloading(
                version = info.latestVersion,
                bytesDownloaded = 0L,
                totalBytes = info.apkAsset?.sizeBytes ?: -1L,
                percent = 0
            )
            com.equiliser.dsp.update.UpdateNotificationHelper.showDownloadProgressNotification(
                this@EquiliserApp,
                info.latestVersion,
                0L,
                info.apkAsset?.sizeBytes ?: -1L,
                0
            )
            val result = com.equiliser.dsp.update.InAppUpdateChecker.downloadAndVerifyApk(
                context = this@EquiliserApp,
                info = info,
                onProgress = { done, total, pct ->
                    _updateDownloadState.value = com.equiliser.dsp.update.InAppUpdateDownloadState.Downloading(
                        version = info.latestVersion,
                        bytesDownloaded = done,
                        totalBytes = total,
                        percent = pct
                    )
                    com.equiliser.dsp.update.UpdateNotificationHelper.showDownloadProgressNotification(
                        this@EquiliserApp,
                        info.latestVersion,
                        done,
                        total,
                        pct
                    )
                },
                onVerifying = {
                    _updateDownloadState.value = com.equiliser.dsp.update.InAppUpdateDownloadState.Verifying(
                        info.latestVersion
                    )
                    com.equiliser.dsp.update.UpdateNotificationHelper.showVerifyingNotification(
                        this@EquiliserApp,
                        info.latestVersion
                    )
                }
            )
            result.fold(
                onSuccess = { apkFile ->
                    val expectedSha = info.apkAsset?.sha256.orEmpty()
                    if (com.equiliser.dsp.update.InAppUpdateChecker.canInstallPackages(this@EquiliserApp)) {
                        _updateDownloadState.value = com.equiliser.dsp.update.InAppUpdateDownloadState.ReadyToInstall(
                            info = info,
                            apkFilePath = apkFile.absolutePath,
                            sha256 = expectedSha
                        )
                        com.equiliser.dsp.update.UpdateNotificationHelper.showReadyToInstallNotification(
                            this@EquiliserApp,
                            info.latestVersion,
                            apkFile
                        )
                        // Automatically open Android's system package installer once verified
                        com.equiliser.dsp.update.InAppUpdateChecker.launchApkInstaller(this@EquiliserApp, apkFile)
                    } else {
                        _updateDownloadState.value = com.equiliser.dsp.update.InAppUpdateDownloadState.PermissionRequired(
                            info = info,
                            apkFilePath = apkFile.absolutePath,
                            sha256 = expectedSha
                        )
                        com.equiliser.dsp.update.UpdateNotificationHelper.showReadyToInstallNotification(
                            this@EquiliserApp,
                            info.latestVersion,
                            apkFile
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "Unable to download and verify update"
                    _updateDownloadState.value = com.equiliser.dsp.update.InAppUpdateDownloadState.Error(msg, info)
                    com.equiliser.dsp.update.UpdateNotificationHelper.showDownloadErrorNotification(
                        this@EquiliserApp,
                        msg
                    )
                }
            )
        }
    }

    fun cancelInAppUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _updateDownloadState.value = com.equiliser.dsp.update.InAppUpdateDownloadState.Idle
        com.equiliser.dsp.update.UpdateNotificationHelper.cancelUpdateNotification(this)
    }

    fun refreshReadyUpdatePermissionState() {
        val cur = _updateDownloadState.value
        if (cur is com.equiliser.dsp.update.InAppUpdateDownloadState.PermissionRequired &&
            com.equiliser.dsp.update.InAppUpdateChecker.canInstallPackages(this)
        ) {
            _updateDownloadState.value = com.equiliser.dsp.update.InAppUpdateDownloadState.ReadyToInstall(
                info = cur.info,
                apkFilePath = cur.apkFilePath,
                sha256 = cur.sha256
            )
        }
    }

    fun dismissBtAutoEqSuggestion() {
        _btAutoEqSuggestion.value = null
    }

    lateinit var integrityReport: IntegrityReport
        private set

    @Volatile
    var isSessionActive: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        if (CrashReporter.isCrashProcess(this)) {
            return
        }
        CrashReporter.install(this)

        integrityReport = runCatching {
            RuntimeIntegrityGuard.verify(this)
        }.getOrElse {
            CrashReporter.recordNonFatal(this, "integrityGuard", it)
            IntegrityReport(
                validSignature = true,
                packageIntact = true,
                hookDetected = false,
                debuggerAttached = false,
                installerSource = null
            )
        }

        repository = EquiliserRepository(this)
        engagementPrefs = EngagementPrefsManager(this)
        communityRepository = CommunityPresetRepository(this)
        personalizationEngine = AdaptivePersonalizationEngine(this)
        liteRtClassifier = LiteRtAudioClassifier(this)
        aiProfileIsolationStore = AiProfileIsolationStore(File(filesDir, "profiles")).also {
            it.loadFromDisk()
        }
        personalizationEngine.attachIsolationStore(aiProfileIsolationStore)
        dspEngine = DspEngineManager(this)
        dspEngine.setHearingProfile(aiProfileIsolationStore.getHearingProfile())
        micCalibrationEngine = MicAcousticCalibrationEngine(this)
        headTrackingController = HeadTrackingSpatialController(this) { pose ->
            dspEngine.setHeadTrackingState(pose)
        }
        hardwareAudioLockController = HardwareAudioLockController(this)
        earHealthTracker = com.equiliser.dsp.audio.power.EarHealthTracker(this)
        cloudSyncManager = com.equiliser.dsp.ecosystem.EncryptedCloudSyncManager(this)
        watchPartyController = com.equiliser.dsp.ecosystem.SilentWatchPartyController(
            onLocalAudioSessionCreated = { sessionId ->
                if (sessionId > 0) {
                    dspEngine.onAppAudioSessionOpened(sessionId, "com.equiliser.dsp.watchparty")
                }
            },
            onProjectionStopped = {
                EquiliserDspService.setMediaProjectionMode(this, active = false)
            }
        )
        lanStudioController = com.equiliser.dsp.ecosystem.LanStudioRemoteController(
            context = this,
            delegate = object : com.equiliser.dsp.ecosystem.LanStudioCommandDelegate {
                override fun currentSnapshot() = repository.configFlow.value
                override fun exportFullBackupJson() = repository.exportBackupJson()
                override suspend fun onRemoteSetBand(index: Int, gainDb: Float) {
                    repository.updateBand(index = index, gainDb = gainDb)
                }
                override suspend fun onRemoteSetPreset(presetId: String) {
                    selectPresetFromExternalControl(presetId)
                }
                override suspend fun onRemoteSetBass(percent: Float) {
                    repository.updateConfig { it.copy(bassBoostPercent = percent.coerceIn(0f, 100f)) }
                }
                override suspend fun onRemoteSetPreamp(preampDb: Float) {
                    repository.updateConfig {
                        it.copy(preampDb = preampDb.coerceIn(com.equiliser.dsp.model.DspConstants.MIN_PREAMP_DB, com.equiliser.dsp.model.DspConstants.MAX_PREAMP_DB))
                    }
                }
                override suspend fun onRemoteSetDspEnabled(enabled: Boolean) {
                    setDspEnabledFromExternalControl(enabled)
                }
                override suspend fun onRemoteSetVolumeBoost(boostDb: Float) {
                    val safe = earHealthTracker.enforceSafetyLockOnBoost(boostDb)
                    repository.setVolumeBoostDb(safe)
                }
                override suspend fun onRemoteRestoreBackup(backupJson: String) {
                    repository.importBackupJson(backupJson)
                }
            }
        )
        visualizerEngine = AudioVisualizerEngine(this, dspEngine)
        liveMicEngine = LiveMicEngine(this)
        uiSoundController = UiSoundAndPreviewController(this)
        sleepTimerController = SleepTimerController(
            context = this,
            onFadeGainChanged = { fadeDb ->
                dspEngine.setSleepFadeAttenuationDb(fadeDb)
                ambientSoundMixer.setSleepFadeAttenuationDb(fadeDb)
            },
            onTimerExpired = {
                ambientSoundMixer.onSleepTimerExpired()
                appScope.launch {
                    setDspEnabledFromExternalControl(false)
                }
            }
        )
        deviceMonitor = AudioDeviceMonitor(this) { previousOutput, newOutput ->
            dspEngine.setConnectedOutput(newOutput)
            liveMicEngine.onOutputRouteChanged(newOutput)
            val hwState = hardwareAudioLockController.refresh(newOutput)
            dspEngine.setHardwareAudioLockState(hwState)
            updateBluetoothAutoEqSuggestion(newOutput)
            appScope.launch {
                reconcileCarBluetoothAutoMode(newOutput)
            }
            if (isSessionActive) {
                appScope.launch {
                    val cfg = repository.configFlow.value
                    if (cfg.isAutoOrAiActive) {
                        autoPresetClassifier.reset()
                        liteRtClassifier.onSleep()
                    }
                    repository.onOutputDeviceChanged(previousOutput, newOutput)
                }
            }
        }
        runCatching {
            val initialOut = deviceMonitor.currentOutput.value
            dspEngine.setConnectedOutput(initialOut)
            liveMicEngine.onOutputRouteChanged(initialOut)
            liveMicEngine.updateConfig(repository.configFlow.value.liveMicConfig)
            dspEngine.setHardwareAudioLockState(hardwareAudioLockController.refresh(initialOut))
            updateBluetoothAutoEqSuggestion(initialOut)
        }.onFailure {
            CrashReporter.recordNonFatal(this, "setConnectedOutput", it)
        }

        runCatching {
            com.equiliser.dsp.update.InAppUpdateChecker.cleanupOldApks(this)
            com.equiliser.dsp.update.UpdateNotificationHelper.ensureChannel(this)
            val updateStore = com.equiliser.dsp.update.SharedPrefsUpdateCacheStore(this)
            if (updateStore.notifyOnNewUpdates) {
                com.equiliser.dsp.update.UpdateNotificationHelper.schedulePeriodicCheck(this)
            } else {
                com.equiliser.dsp.update.UpdateNotificationHelper.cancelPeriodicCheck(this)
            }
        }.onFailure {
            CrashReporter.recordNonFatal(this, "updateSchedulerInit", it)
        }

        appScope.launch {
            while (true) {
                kotlinx.coroutines.delay(5_000L)
                val cfg = repository.configFlow.value
                val playing = dspEngine.isAudioPlayingFlow.value
                if (!cfg.dspEnabled || !playing) continue
                val rms = visualizerEngine.frameFlow.value.overallRms
                earHealthTracker.recordPlaybackTick(
                    elapsedSeconds = 5f,
                    isAudioPlaying = playing,
                    config = cfg,
                    rmsLinear = rms
                )
            }
        }

        appScope.launch {
            var lastLanSpecMs = 0L
            var lastCinemaEvalMs = 0L
            var lastCinemaActive = false
            visualizerEngine.frameFlow.collect { frame ->
                val now = SystemClock.elapsedRealtime()
                if (lanStudioController.state.value.connectedClientsCount > 0) {
                    if (now - lastLanSpecMs >= 65L) {
                        lastLanSpecMs = now
                        lanStudioController.broadcastSpectrumFrame(frame.spectrum)
                    }
                }
                val cfg = repository.configFlow.value
                val cinemaOn = isSessionActive && cfg.dspEnabled &&
                    cfg.cinemaNightDialogueBoostEnabled &&
                    !dspEngine.isCallActiveFlow.value &&
                    dspEngine.isAudioPlayingFlow.value &&
                    frame.isAudioActive
                if (cinemaOn) {
                    if (now - lastCinemaEvalMs >= 250L) {
                        lastCinemaEvalMs = now
                        val spec = frame.spectrum
                        val subEnergy = ((spec.getOrElse(0) { 0f } + spec.getOrElse(1) { 0f }) * 0.5f).coerceIn(0f, 1f)
                        val midVocal = ((spec.getOrElse(4) { 0f } + spec.getOrElse(5) { 0f } + spec.getOrElse(6) { 0f }) / 3f).coerceIn(0f, 1f)
                        val highs = ((spec.getOrElse(7) { 0f } + spec.getOrElse(8) { 0f }) * 0.5f).coerceIn(0f, 1f)
                        val props = com.equiliser.dsp.audio.MultiHeadAudioProperties(
                            vocalDensity = midVocal,
                            stringsGuitar = highs,
                            tablaPercussion = spec.getOrElse(2) { 0f }.coerceIn(0f, 1f),
                            subBassEnergy = subEnergy,
                            roomAmbience = spec.getOrElse(3) { 0f }.coerceIn(0f, 1f),
                            sibilanceHarshness = spec.getOrElse(8) { 0f }.coerceIn(0f, 1f),
                            dynamicRange = ((frame.peakHold.maxOrNull() ?: frame.overallRms) - frame.overallRms).coerceIn(0f, 1f),
                            studioBrightness = highs
                        )
                        val stemOut = stemAwareCinemaEngine.compute(
                            properties = props,
                            mode = com.equiliser.dsp.audio.StemEqMode.NIGHT_CINEMA
                        )
                        dspEngine.setStemCinemaOffsetsDb(stemOut.bandDeltasDb)
                        lastCinemaActive = true
                    }
                } else if (lastCinemaActive) {
                    lastCinemaActive = false
                    dspEngine.setStemCinemaOffsetsDb(FloatArray(10))
                }
            }
        }

        // Opt-in RAM-only ambient noise masking compensator (zero disk I/O, volatile scratch wiped immediately)
        appScope.launch(Dispatchers.IO) {
            var lastAmbientActive = false
            val sampleRate = 16_000
            val transientShortBuf = ShortArray(2048)
            val transientFloatBuf = FloatArray(2048)
            while (true) {
                kotlinx.coroutines.delay(2_500L)
                val cfg = repository.configFlow.value
                val hasMicPerm = ContextCompat.checkSelfPermission(
                    this@EquiliserApp,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                val shouldSample = isSessionActive &&
                    visualizerEngine.uiVisibleFlow.value &&
                    visualizerEngine.screenInteractiveFlow.value &&
                    cfg.dspEnabled &&
                    cfg.adaptiveNoiseCompensationOptIn &&
                    hasMicPerm &&
                    !dspEngine.isCallActiveFlow.value &&
                    !liveMicEngine.isOnAirFlow.value &&
                    cfg.appOperatingMode != AppOperatingMode.PRO_LIVE_MIC

                if (!shouldSample) {
                    if (lastAmbientActive) {
                        lastAmbientActive = false
                        dspEngine.setAmbientNoiseOffsetsDb(FloatArray(10))
                    }
                    continue
                }

                adaptiveNoiseCompensator.isOptInEnabled = true
                var recorder: AudioRecord? = null
                try {
                    val minBytes = AudioRecord.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(transientShortBuf.size * 2)
                    recorder = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBytes
                    )
                    if (recorder.state == AudioRecord.STATE_INITIALIZED) {
                        recorder.startRecording()
                        val read = recorder.read(transientShortBuf, 0, transientShortBuf.size)
                        if (read > 0) {
                            for (i in 0 until read) {
                                transientFloatBuf[i] = transientShortBuf[i] / 32768.0f
                            }
                            for (i in read until transientFloatBuf.size) {
                                transientFloatBuf[i] = 0f
                            }
                            val result = adaptiveNoiseCompensator.analyzeTransientMicBufferInRamOnly(
                                transientSamples = transientFloatBuf,
                                sampleRateHz = sampleRate
                            )
                            dspEngine.setAmbientNoiseOffsetsDb(result.compensationBandsDb)
                            lastAmbientActive = true
                        }
                    }
                } catch (_: Throwable) {
                    // Fail safely if microphone is busy or denied by OS privacy toggle
                } finally {
                    transientShortBuf.fill(0)
                    transientFloatBuf.fill(0f)
                    runCatching { recorder?.stop() }
                    runCatching { recorder?.release() }
                }
            }
        }

        // Phone call auto-stop safety: cellular or VoIP calls always reclaim microphone access immediately
        appScope.launch {
            dspEngine.isCallActiveFlow.collect { inCall ->
                if (inCall && liveMicEngine.isOnAirActive) {
                    liveMicEngine.stopLiveMic()
                    EquiliserDspService.syncLiveMicState(this@EquiliserApp)
                }
            }
        }

        // Sync Foreground Service whenever Live Mic ON-AIR state transitions (start, stop, safety-guard drop)
        appScope.launch {
            var prevOnAir = false
            liveMicEngine.isOnAirFlow.collect { onAir ->
                if (onAir != prevOnAir) {
                    prevOnAir = onAir
                    EquiliserDspService.syncLiveMicState(this@EquiliserApp)
                }
            }
        }

        appScope.launch {
            deviceMonitor.currentOutput.collect { output ->
                personalizationEngine.refreshLearningStatus(output)
                autoPresetClassifier.setDeviceHysteresisHoldMs(
                    personalizationEngine.resolveDeviceHysteresisHoldMs(output)
                )
            }
        }

        appScope.launch {
            repository.awaitLoadedConfig()
            repository.configFlow.collect { cfg ->
                runCatching { EquiliserWidgetProvider.refreshAllWidgets(this@EquiliserApp) }
                runCatching { EquiliserTileService.requestTileSync(this@EquiliserApp) }
                runCatching { com.equiliser.dsp.automation.HomeShortcutController.syncDynamicShortcuts(this@EquiliserApp, cfg) }
                ambientSoundMixer.setState(cfg.ambientMixer)
                earHealthTracker.setMaxDbSafetyLock(cfg.earHealthMaxDbLockEnabled, cfg.earHealthMaxBoostDb)
                adaptiveNoiseCompensator.isOptInEnabled = cfg.adaptiveNoiseCompensationOptIn
                liveMicEngine.updateConfig(cfg.liveMicConfig)

                // Zero Mic & Music DSP Conflict Orchestration
                val prevMode = lastOperatingMode
                lastOperatingMode = cfg.appOperatingMode
                if (cfg.appOperatingMode == AppOperatingMode.PRO_LIVE_MIC) {
                    uiSoundController.stopPreview(dspEngine)
                    if (!cfg.liveMicConfig.mixWithBackgroundMusic) {
                        if (!liveMicBypassedMusicEq) {
                            liveMicBypassedMusicEq = true
                            dspEngine.setHoldBypassActive(true)
                        }
                    } else if (liveMicBypassedMusicEq) {
                        liveMicBypassedMusicEq = false
                        dspEngine.setHoldBypassActive(false)
                    }
                } else {
                    if (prevMode == AppOperatingMode.PRO_LIVE_MIC || liveMicEngine.isOnAirActive) {
                        liveMicEngine.stopLiveMic()
                    }
                    if (liveMicBypassedMusicEq) {
                        liveMicBypassedMusicEq = false
                        dspEngine.setHoldBypassActive(false)
                    }
                }

                val effectiveMode = when {
                    cfg.aiControlMode != AiControlMode.MANUAL_CUSTOM -> cfg.aiControlMode
                    cfg.aiAdaptivePresetMode -> AiControlMode.AUTONOMOUS_AI_AUTOPILOT
                    else -> AiControlMode.MANUAL_CUSTOM
                }
                aiProfileIsolationStore.setMode(effectiveMode)
                if (!cfg.isAutoOrAiActive) {
                    autoPresetClassifier.reset()
                    zeroFeelAutoPilotMorpher.reset()
                    liteRtClassifier.release()
                    lastAdaptiveCommitDelta.fill(0f)
                } else if (!cfg.aiAdaptivePresetMode && effectiveMode == AiControlMode.MANUAL_CUSTOM) {
                    // Strict mode separation: free LiteRT native memory when Smart Auto DSP is selected
                    liteRtClassifier.release()
                }
                if (!cfg.dspEnabled) {
                    if (sleepTimerController.stateFlow.value.isActive) {
                        sleepTimerController.cancel()
                    }
                    ambientSoundMixer.stop()
                    uiSoundController.stopPreview(dspEngine)
                    isSessionActive = false
                    visualizerEngine.setSessionSuspended(true)
                    dspEngine.bypassAndReleaseAllImmediate()
                    visualizerEngine.onConfigChanged(cfg)
                    if (!liveMicEngine.isOnAirActive) {
                        EquiliserDspService.requestStop(this@EquiliserApp)
                    }
                    return@collect
                }
                if (cfg.permanentBackgroundMode && !isSessionActive) {
                    ensureSessionActive()
                }
                if (isSessionActive) {
                    dspEngine.applyConfig(cfg)
                    visualizerEngine.setSessionSuspended(false)
                    visualizerEngine.onConfigChanged(cfg)
                }
            }
        }

        appScope.launch {
            var lastWidgetMinute = -1L
            sleepTimerController.stateFlow.collect { st ->
                val curMin = if (st.isActive) (st.remainingMs / 60_000L) else -1L
                if (curMin != lastWidgetMinute || st.isFadingOut) {
                    lastWidgetMinute = curMin
                    EquiliserWidgetProvider.refreshAllWidgets(this@EquiliserApp)
                }
            }
        }

        appScope.launch {
            combine(
                dspEngine.isAudioPlayingFlow,
                visualizerEngine.isSleepingFlow
            ) { playing, sleeping -> playing && !sleeping }
                .collect { activelyProcessing ->
                    val cfg = repository.configFlow.value
                    if (isSessionActive && cfg.dspEnabled && cfg.isAutoOrAiActive && !activelyProcessing) {
                        autoPresetClassifier.onSleep()
                        liteRtClassifier.onSleep()
                    }
                }
        }

        appScope.launch {
            dspEngine.stereoVolumesFlow.collect { (leftVol, rightVol) ->
                uiSoundController.applyStereoVolumes(leftVol, rightVol)
            }
        }

        adaptiveScope.launch {
            combine(
                dspEngine.playbackContextFlow,
                dspEngine.isAudioPlayingFlow,
                dspEngine.isCallActiveFlow
            ) { ctx, playing, inCall ->
                Triple(ctx, playing, inCall)
            }.collect { (ctx, playing, inCall) ->
                val cfg = repository.configFlow.value
                if (isSessionActive && cfg.dspEnabled && cfg.isAutoOrAiActive && playing && !inCall) {
                    val modePrefix = if (cfg.aiAdaptivePresetMode) "AI Adaptive" else "Smart Auto"
                    val direct = autoPresetClassifier.evaluateContextDirect(
                        ctx = ctx,
                        currentPresetId = cfg.activePresetId,
                        nowMs = SystemClock.elapsedRealtime(),
                        modePrefix = modePrefix
                    )
                    if (direct != null) {
                        val (matchedId, modeLabel) = direct
                        dspEngine.setSmartAutoModeLabel(modeLabel)
                        if (matchedId != null && matchedId != cfg.activePresetId) {
                            repository.applyAutoDetectedPreset(matchedId)
                        }
                    }
                }
            }
        }

        adaptiveScope.launch {
            visualizerEngine.frameFlow.collect { frame ->
                val cfg = repository.configFlow.value
                if (!isSessionActive ||
                    !cfg.dspEnabled ||
                    !cfg.isAutoOrAiActive ||
                    dspEngine.isCallActiveFlow.value
                ) {
                    return@collect
                }
                val canInfer = AiRuntimeCoordinator.shouldRunInference(
                    isAudioPlaying = dspEngine.isAudioPlayingFlow.value,
                    isAudioActive = frame.isAudioActive && !frame.isUsingFallbackSynthesis,
                    isCallActive = dspEngine.isCallActiveFlow.value
                )
                if (!canInfer || visualizerEngine.isSleepingFlow.value) {
                    autoPresetClassifier.onSleep()
                    liteRtClassifier.onSleep()
                    if (cfg.aiAdaptivePresetMode) {
                        dspEngine.setSmartAutoModeLabel(AiRuntimeCoordinator.LABEL_AI_STANDBY)
                    }
                    return@collect
                }
                val nowMs = SystemClock.elapsedRealtime()
                val ctx = dspEngine.playbackContextFlow.value
                val modePrefix = if (cfg.aiAdaptivePresetMode) "AI Adapting" else "Smart Auto"
                val direct = autoPresetClassifier.evaluateContextDirect(
                    ctx = ctx,
                    currentPresetId = cfg.activePresetId,
                    nowMs = nowMs,
                    modePrefix = modePrefix
                )
                if (direct != null) {
                    val directId = direct.first
                    val directLabel = direct.second
                    if (directId != null) {
                        dspEngine.setSmartAutoModeLabel(directLabel)
                        if (directId != cfg.activePresetId) {
                            repository.applyAutoDetectedPreset(directId)
                        }
                        return@collect
                    }
                    val isStabilizing = directLabel.contains("Stabilizing", ignoreCase = true)
                    if (!isStabilizing) {
                        dspEngine.setSmartAutoModeLabel(directLabel)
                        return@collect
                    }
                }

                var neuralPrediction: MultiHeadNeuralPrediction? = null
                val useNeuralV2 = cfg.aiAdaptivePresetMode ||
                    cfg.aiControlMode == AiControlMode.AUTONOMOUS_AI_AUTOPILOT ||
                    cfg.aiControlMode == AiControlMode.HYBRID_GUIDED_AI

                val decision: AutoClassificationDecision? = if (useNeuralV2) {
                    liteRtClassifier.ingestFrame(
                        frame = frame,
                        activeBands = cfg.bands,
                        bassBoostPercent = cfg.bassBoostPercent,
                        dspEnabled = cfg.dspEnabled,
                        autoEqProfileId = cfg.autoEqProfileId,
                        subBassPunchPercent = cfg.subBassPunchPercent,
                        fidelityEnhancerPercent = cfg.fidelityEnhancerPercent,
                        nowMs = nowMs,
                        visualizerSensitivity = cfg.visualizerSensitivity
                    )
                    neuralPrediction = liteRtClassifier.runMultiHeadInferenceIfDue(
                        nowMs = nowMs,
                        currentPresetId = cfg.activePresetId,
                        frame = frame,
                        activeBands = cfg.bands,
                        bassBoostPercent = cfg.bassBoostPercent,
                        dspEnabled = cfg.dspEnabled,
                        autoEqProfileId = cfg.autoEqProfileId,
                        subBassPunchPercent = cfg.subBassPunchPercent,
                        fidelityEnhancerPercent = cfg.fidelityEnhancerPercent,
                        fallbackClassifier = autoPresetClassifier,
                        visualizerSensitivity = cfg.visualizerSensitivity
                    )
                    neuralPrediction?.decision
                } else {
                    autoPresetClassifier.evaluateDetailed(
                        frame = frame,
                        currentPresetId = cfg.activePresetId,
                        activeBands = cfg.bands,
                        bassBoostPercent = cfg.bassBoostPercent,
                        dspEnabled = cfg.dspEnabled,
                        nowMs = nowMs,
                        autoEqProfileId = cfg.autoEqProfileId,
                        subBassPunchPercent = cfg.subBassPunchPercent,
                        fidelityEnhancerPercent = cfg.fidelityEnhancerPercent,
                        visualizerSensitivity = cfg.visualizerSensitivity
                    )
                }

                if (decision != null) {
                    val activeOutput = deviceMonitor.currentOutput.value
                    val isAiAdaptiveActive = cfg.aiAdaptivePresetMode ||
                        cfg.aiControlMode != AiControlMode.MANUAL_CUSTOM
                    autoPresetClassifier.setDeviceHysteresisHoldMs(
                        personalizationEngine.resolveDeviceHysteresisHoldMs(activeOutput)
                    )
                    val microResult = autoAdaptiveController.process(frame, nowMs, cfg.autoEqProfileId)
                    val (persBassDelta, persVirtDelta) = personalizationEngine.resolveAiAdaptiveOffsets(
                        appPackage = ctx.activePackageHint,
                        output = activeOutput,
                        category = decision.category,
                        isAiAdaptiveActive = isAiAdaptiveActive,
                        outBandOffsets10 = tasteOffsetsScratch
                    )
                    if (isAiAdaptiveActive && (nowMs - lastSpectralLearnElapsedMs) >= 2_000L) {
                        val dwellSec = if (lastSpectralLearnElapsedMs > 0L) {
                            ((nowMs - lastSpectralLearnElapsedMs) / 1000f).coerceIn(0.5f, 10f)
                        } else {
                            2.0f
                        }
                        lastSpectralLearnElapsedMs = nowMs
                        val volRatio = readMusicVolumeRatio01()
                        personalizationEngine.recordSpectralSelfOptimization(
                            frame = frame,
                            output = activeOutput,
                            category = decision.category,
                            volumeRatio01 = volRatio,
                            dwellDeltaSec = dwellSec,
                            isAiAdaptiveActive = true
                        )
                    }
                    val allPresets = BuiltInPresets.ALL + cfg.customPresets
                    val rawBlended = if (neuralPrediction != null) {
                        val clarity = multiInstrumentAntiMasking.compute(
                            properties = neuralPrediction.properties,
                            clarityStrength = aiProfileIsolationStore.getAiRules().instrumentClarityBoost
                        )
                        adaptiveCurveBlender.blendContinuousNeural(
                            prediction = neuralPrediction,
                            allPresets = allPresets,
                            personalizationBandOffsets = tasteOffsetsScratch,
                            hearingProfile = aiProfileIsolationStore.getHearingProfile(),
                            aiRules = aiProfileIsolationStore.getAiRules(),
                            antiMaskingOffsetsDb = clarity.antiMaskingBandDeltasDb
                        )
                    } else {
                        adaptiveCurveBlender.blend(
                            blendWeights = decision.blendWeights,
                            allPresets = allPresets,
                            personalizationBandOffsets = tasteOffsetsScratch,
                            personalizationBassDelta = persBassDelta,
                            personalizationVirtDelta = persVirtDelta,
                            realtimeMicroOffsets = microResult?.bandOffsetsDb
                        )
                    }

                    val modeIsolated = aiProfileIsolationStore.resolveEffectiveCurve(rawBlended)
                    val blended = zeroFeelAutoPilotMorpher.morphToward(modeIsolated, nowMs)

                    val confPct = (decision.dominantConfidence * 100f).toInt().coerceIn(1, 99)
                    val blendedLabel = if (neuralPrediction != null) {
                        "$modePrefix • ${blended.blendSummaryLabel} ($confPct%)"
                    } else if (decision.blendWeights.size >= 2) {
                        "$modePrefix • ${blended.blendSummaryLabel} ($confPct%)"
                    } else {
                        decision.modeLabel
                    }

                    val aiCanSwitch = cfg.aiAdaptivePresetMode ||
                        cfg.autoGenrePresetMode ||
                        cfg.aiControlMode != AiControlMode.MANUAL_CUSTOM
                    if (decision.shouldSwitchDominant &&
                        decision.dominantPresetId != cfg.activePresetId &&
                        aiCanSwitch
                    ) {
                        lastAdaptiveSwitchElapsedMs = nowMs
                        lastAdaptiveCommitDelta.fill(0f)
                        repository.applyAutoBlendedCurve(decision.dominantPresetId, blended)
                        dspEngine.applyAdaptiveBandOffsets(
                            offsetsDb = FloatArray(10),
                            modeLabel = blendedLabel,
                            commitToDsp = false,
                            preampOffsetDb = blended.headroomPreampCompensationDb
                        )
                    } else {
                        var maxDelta = 0f
                        for (i in 0 until 10) {
                            val d = (blended.bands.getOrNull(i)?.gainDb ?: 0f) - (cfg.bands.getOrNull(i)?.gainDb ?: 0f)
                            lastMorphedDeltaScratch[i] = d.coerceIn(-4.5f, 4.5f)
                            maxDelta = max(maxDelta, abs(lastMorphedDeltaScratch[i] - lastAdaptiveCommitDelta[i]))
                        }
                        val shouldCommit = maxDelta >= 0.25f || (microResult?.shouldCommitToDsp == true)
                        if (shouldCommit) {
                            lastMorphedDeltaScratch.copyInto(lastAdaptiveCommitDelta)
                        }
                        dspEngine.applyAdaptiveBandOffsets(
                            offsetsDb = lastMorphedDeltaScratch,
                            modeLabel = blendedLabel,
                            commitToDsp = shouldCommit,
                            preampOffsetDb = blended.headroomPreampCompensationDb
                        )
                    }
                }
            }
        }
    }

    private fun readMusicVolumeRatio01(): Float {
        return runCatching {
            val am = getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
            val cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            val maxVol = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            (cur.toFloat() / maxVol.toFloat()).coerceIn(0.05f, 1.0f)
        }.getOrDefault(0.65f)
    }

    fun resetLearnedMusicAi(deviceSignature: String? = null) {
        personalizationEngine.resetLearnedMusicAi(deviceSignature)
        lastAdaptiveCommitDelta.fill(0f)
        dspEngine.applyAdaptiveBandOffsets(
            offsetsDb = FloatArray(10),
            modeLabel = "AI Adaptive • Reset",
            commitToDsp = true,
            preampOffsetDb = 0f
        )
    }

    fun recordUserManualEqTweak(
        updatedBands: List<EqBandConfig>? = null,
        updatedBassBoost: Float? = null,
        updatedVirtualizer: Float? = null
    ) {
        appScope.launch {
            val cfg = repository.configFlow.value
            val isAiAdaptiveActive = cfg.aiAdaptivePresetMode ||
                cfg.aiControlMode != AiControlMode.MANUAL_CUSTOM
            // Strict isolation: edits made in Manual Custom / AutoEQ mode never alter AI Adaptive memory.
            if (!isAiAdaptiveActive) return@launch
            val refPreset = repository.findPreset(cfg.activePresetId, cfg.customPresets) ?: return@launch
            val ctx = dspEngine.playbackContextFlow.value
            val activeOutput = deviceMonitor.currentOutput.value
            val category = AudioContentCategory.fromPresetId(cfg.activePresetId)
            val wasRapidRevert = lastAdaptiveSwitchElapsedMs > 0L &&
                (SystemClock.elapsedRealtime() - lastAdaptiveSwitchElapsedMs) < 12_000L

            personalizationEngine.recordAiAdaptiveUserCorrection(
                currentBands = updatedBands ?: cfg.bands,
                referenceBands = refPreset.bands,
                bassBoostPercent = updatedBassBoost ?: cfg.bassBoostPercent,
                referenceBassBoost = refPreset.bassBoostPercent,
                virtualizerPercent = updatedVirtualizer ?: cfg.virtualizerPercent,
                referenceVirtualizer = refPreset.virtualizerPercent,
                output = activeOutput,
                category = category,
                isAiAdaptiveActive = true,
                wasRapidRevert = wasRapidRevert
            )
            personalizationEngine.recordManualTweak(
                currentBands = updatedBands ?: cfg.bands,
                referenceBands = refPreset.bands,
                bassBoostPercent = updatedBassBoost ?: cfg.bassBoostPercent,
                referenceBassBoost = refPreset.bassBoostPercent,
                virtualizerPercent = updatedVirtualizer ?: cfg.virtualizerPercent,
                referenceVirtualizer = refPreset.virtualizerPercent,
                appPackage = ctx.activePackageHint,
                output = activeOutput,
                category = category
            )
        }
    }

    private fun updateBluetoothAutoEqSuggestion(output: com.equiliser.dsp.model.ConnectedAudioOutput, nameOverride: String? = null) {
        if (output.profile != OutputDeviceProfile.BLUETOOTH) {
            _btAutoEqSuggestion.value = null
            return
        }
        val query = nameOverride?.takeIf { it.isNotBlank() }
            ?: output.rawProductName.ifBlank { output.deviceName }
        val suggested = AutoEqDatabase.suggestForDeviceName(query)
        val currentId = repository.configFlow.value.autoEqProfileId
        _btAutoEqSuggestion.value = if (suggested != null && suggested.id != currentId) suggested else null
    }

    fun onBluetoothDeviceConnected(address: String?, deviceName: String?) {
        appScope.launch {
            val cfg = repository.awaitLoadedConfig()
            deviceMonitor.refresh()
            val currentOut = deviceMonitor.currentOutput.value
            dspEngine.setHardwareAudioLockState(hardwareAudioLockController.refresh(currentOut))
            updateBluetoothAutoEqSuggestion(currentOut, deviceName)
            if (!cfg.dspEnabled || !cfg.bluetoothAutoPresetEnabled) return@launch
            if (cfg.permanentBackgroundMode) {
                ensureSessionActive()
            }
            val lookupAddr = address ?: currentOut.bluetoothAddress
            val lookupName = deviceName ?: currentOut.rawProductName.ifBlank { currentOut.deviceName }
            val match = BluetoothPresetController.findMatchingBinding(
                bindings = cfg.bluetoothBindings,
                address = lookupAddr,
                deviceName = lookupName
            )
            if (match != null) {
                repository.applyBluetoothAutoBinding(match)
            }
        }
    }

    fun onBluetoothDeviceDisconnected(address: String?, deviceName: String?) {
        appScope.launch {
            val cfg = repository.awaitLoadedConfig()
            deviceMonitor.refresh()
            if (cfg.activeBoundBluetoothKey == null) return@launch
            val stillConnectedOther = BluetoothPresetController.findMatchingBinding(
                bindings = cfg.bluetoothBindings,
                address = address,
                deviceName = deviceName
            )
            val boundMatchesDisconnected = stillConnectedOther != null ||
                deviceMonitor.currentOutput.value.profile != com.equiliser.dsp.model.OutputDeviceProfile.BLUETOOTH
            if (boundMatchesDisconnected) {
                repository.revertBluetoothAutoBinding()
            }
        }
    }

    @Synchronized
    fun ensureSessionActive() {
        val cfg = repository.configFlow.value
        if (isSessionActive) {
            if (cfg.dspEnabled) {
                runCatching { visualizerEngine.setSessionSuspended(false) }
                runCatching { dspEngine.startCallbacks() }
            }
            return
        }
        isSessionActive = true
        runCatching {
            deviceMonitor.start()
        }.onFailure {
            CrashReporter.recordNonFatal(this, "deviceMonitor.start", it)
        }
        runCatching {
            dspEngine.resumeSession(cfg)
        }.onFailure {
            CrashReporter.recordNonFatal(this, "dspEngine.resumeSession", it)
        }
        runCatching {
            visualizerEngine.onConfigChanged(cfg)
        }.onFailure {
            CrashReporter.recordNonFatal(this, "visualizerEngine.onConfigChanged", it)
        }
        runCatching {
            visualizerEngine.setSessionSuspended(false)
        }.onFailure {
            CrashReporter.recordNonFatal(this, "visualizerEngine.setSessionSuspended", it)
        }
    }

    suspend fun setDspEnabledFromExternalControl(
        enabled: Boolean,
        fromBackgroundReceiver: Boolean = false
    ) {
        externalControlMutex.withLock {
            if (!enabled) {
                sleepTimerController.cancel()
                uiSoundController.stopPreview(dspEngine)
                autoPresetClassifier.onSleep()
                liteRtClassifier.onSleep()
                isSessionActive = false
                visualizerEngine.setSessionSuspended(true)
                dspEngine.bypassAndReleaseAllImmediate()
                val offCfg = repository.updateConfig { it.copy(dspEnabled = false) }
                repository.flushPendingWrites()
                visualizerEngine.onConfigChanged(offCfg)
                EquiliserDspService.requestStop(this)
            } else {
                val cfg = repository.updateConfig { it.copy(dspEnabled = true) }
                repository.flushPendingWrites()
                isSessionActive = false
                ensureSessionActive()
                dspEngine.verifyAndReattachActiveSessions()
                visualizerEngine.onConfigChanged(cfg)
                visualizerEngine.setSessionSuspended(false)
                visualizerEngine.refreshCaptureSession()
                EquiliserDspService.ensureRunning(
                    this,
                    cfg.permanentBackgroundMode,
                    fromBackgroundReceiver = fromBackgroundReceiver
                )
            }
            EquiliserWidgetProvider.refreshAllWidgets(this)
            EquiliserTileService.requestTileSync(this)
        }
    }

    suspend fun selectPresetFromExternalControl(
        presetId: String,
        fromBackgroundReceiver: Boolean = false
    ) {
        externalControlMutex.withLock {
            uiSoundController.stopPreview(dspEngine)
            val out = deviceMonitor.currentOutput.value
            repository.applyPreset(presetId, out)
            ensureSessionActive()
            val cfg = repository.configFlow.value
            dspEngine.applyConfig(cfg)
            visualizerEngine.onConfigChanged(cfg)
            EquiliserDspService.ensureRunning(
                this,
                cfg.permanentBackgroundMode,
                fromBackgroundReceiver = fromBackgroundReceiver
            )
            EquiliserWidgetProvider.refreshAllWidgets(this)
            EquiliserTileService.requestTileSync(this)
        }
    }

    suspend fun handleQuickSettingsTileTap() {
        val cfg = repository.awaitLoadedConfig()
        if (cfg.quickTileTapMode == QuickTileTapMode.TOGGLE_ONLY) {
            setDspEnabledFromExternalControl(!cfg.dspEnabled)
            return
        }
        val favorites = repository.resolveFavoritePresets(cfg, fallbackIfEmpty = true)
        if (favorites.isEmpty()) {
            setDspEnabledFromExternalControl(!cfg.dspEnabled)
            return
        }
        if (!cfg.dspEnabled) {
            selectPresetFromExternalControl(favorites.first().id)
            return
        }
        val currentIdx = favorites.indexOfFirst { it.id == cfg.activePresetId }
        when {
            currentIdx < 0 -> selectPresetFromExternalControl(favorites.first().id)
            currentIdx < favorites.lastIndex -> selectPresetFromExternalControl(favorites[currentIdx + 1].id)
            else -> setDspEnabledFromExternalControl(false)
        }
    }

    private suspend fun reconcileCarBluetoothAutoMode(output: com.equiliser.dsp.model.ConnectedAudioOutput) {
        val cfg = repository.configFlow.value
        val car = cfg.carMode
        if (!car.autoActivateOnCarBluetooth) return
        val isCarBt = com.equiliser.dsp.audio.power.DailyPowerModesEngine.isCarBluetoothOutput(output)
        if (isCarBt && !car.enabled) {
            val devName = output.rawProductName.ifBlank { output.deviceName }
            repository.updateConfig { cur ->
                cur.copy(
                    dspEnabled = true,
                    gamingFpsMode = cur.gamingFpsMode.copy(enabled = false),
                    carMode = cur.carMode.copy(enabled = true, autoActivatedByDeviceName = devName)
                )
            }
        } else if (!isCarBt && car.enabled && car.autoActivatedByDeviceName != null) {
            repository.updateConfig { cur ->
                cur.copy(
                    carMode = cur.carMode.copy(enabled = false, autoActivatedByDeviceName = null)
                )
            }
        }
    }

    suspend fun executeAutomationCommand(
        command: com.equiliser.dsp.automation.AutomationCommand,
        fromBackgroundReceiver: Boolean = false
    ) {
        externalControlMutex.withLock {
            repository.awaitLoadedConfig()
            when (command) {
                is com.equiliser.dsp.automation.AutomationCommand.SetPreset -> {
                    val out = deviceMonitor.currentOutput.value
                    repository.applyPreset(command.presetId, out)
                    ensureSessionActive()
                }
                is com.equiliser.dsp.automation.AutomationCommand.SetDspEnabled -> {
                    if (!command.enabled) {
                        sleepTimerController.cancel()
                        dspEngine.bypassAndReleaseAllImmediate()
                        repository.updateConfig { it.copy(dspEnabled = false) }
                        EquiliserDspService.requestStop(this)
                    } else {
                        repository.updateConfig { it.copy(dspEnabled = true) }
                        ensureSessionActive()
                    }
                }
                is com.equiliser.dsp.automation.AutomationCommand.SetGamingFpsMode -> {
                    repository.updateConfig { cur ->
                        cur.copy(
                            dspEnabled = if (command.enabled) true else cur.dspEnabled,
                            gamingFpsMode = cur.gamingFpsMode.copy(
                                enabled = command.enabled,
                                footstepBoostDb = command.footstepBoostDb ?: cur.gamingFpsMode.footstepBoostDb
                            ),
                            carMode = if (command.enabled) cur.carMode.copy(enabled = false) else cur.carMode
                        )
                    }
                    if (command.enabled) ensureSessionActive()
                }
                is com.equiliser.dsp.automation.AutomationCommand.SetCarMode -> {
                    repository.updateConfig { cur ->
                        cur.copy(
                            dspEnabled = if (command.enabled) true else cur.dspEnabled,
                            carMode = cur.carMode.copy(enabled = command.enabled, autoActivatedByDeviceName = null),
                            gamingFpsMode = if (command.enabled) cur.gamingFpsMode.copy(enabled = false) else cur.gamingFpsMode
                        )
                    }
                    if (command.enabled) ensureSessionActive()
                }
                is com.equiliser.dsp.automation.AutomationCommand.SetBassBoost -> {
                    repository.updateConfig { it.copy(bassBoostPercent = command.percent.coerceIn(0f, 100f)) }
                }
                is com.equiliser.dsp.automation.AutomationCommand.SetVolumeBoost -> {
                    val safe = earHealthTracker.enforceSafetyLockOnBoost(command.boostDb)
                    repository.setVolumeBoostDb(safe)
                }
                is com.equiliser.dsp.automation.AutomationCommand.SetAiMode -> {
                    repository.updateConfig { cur ->
                        cur.copy(
                            dspEnabled = if (command.mode != AiControlMode.MANUAL_CUSTOM) true else cur.dspEnabled,
                            aiControlMode = command.mode,
                            aiAdaptivePresetMode = command.mode != AiControlMode.MANUAL_CUSTOM,
                            autoGenrePresetMode = false
                        )
                    }
                    if (command.mode != AiControlMode.MANUAL_CUSTOM) ensureSessionActive()
                }
                is com.equiliser.dsp.automation.AutomationCommand.SetAmbientMixer -> {
                    repository.updateConfig { cur ->
                        val nextAmb = cur.ambientMixer.copy(
                            enabled = command.enabled,
                            rainLevel = command.rainLevel ?: cur.ambientMixer.rainLevel,
                            brownNoiseLevel = command.brownNoiseLevel ?: cur.ambientMixer.brownNoiseLevel,
                            vinylCrackleLevel = command.vinylLevel ?: cur.ambientMixer.vinylCrackleLevel
                        ).clamped()
                        cur.copy(ambientMixer = nextAmb)
                    }
                }
            }
            val cfg = repository.configFlow.value
            if (cfg.dspEnabled) {
                dspEngine.applyConfig(cfg)
                visualizerEngine.onConfigChanged(cfg)
                EquiliserDspService.ensureRunning(
                    this,
                    cfg.permanentBackgroundMode,
                    fromBackgroundReceiver = fromBackgroundReceiver
                )
            }
            EquiliserWidgetProvider.refreshAllWidgets(this)
            EquiliserTileService.requestTileSync(this)
        }
    }

    @Synchronized
    fun onSwipedFromRecents() {
        isSessionActive = false
        if (!liveMicEngine.isOnAirActive) {
            liveMicEngine.stopLiveMic()
        }
        if (liveMicBypassedMusicEq) {
            liveMicBypassedMusicEq = false
            dspEngine.setHoldBypassActive(false)
        }
        sleepTimerController.cancel()
        ambientSoundMixer.stop()
        lanStudioController.release()
        watchPartyController.stop()
        audiogramEngine.stopTest()
        micCalibrationEngine.cancelSweep()
        diagnosticEngine.stop()
        headTrackingController.release()
        hardwareAudioLockController.release()
        uiSoundController.stopPreview(dspEngine)
        visualizerEngine.forceStopAll()
        liteRtClassifier.release()
        personalizationEngine.flushAsync()
        dspEngine.stopAndReleaseAllImmediate()
        if (!liveMicEngine.isOnAirActive) {
            deviceMonitor.stop()
        }
    }
}
