package com.equiliser.dsp

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import com.equiliser.dsp.audio.AudioDeviceMonitor
import com.equiliser.dsp.audio.AudioVisualizerEngine
import com.equiliser.dsp.audio.AutoAdaptiveEqController
import com.equiliser.dsp.audio.BluetoothPresetController
import com.equiliser.dsp.audio.DspEngineManager
import com.equiliser.dsp.audio.SleepTimerController
import com.equiliser.dsp.audio.SmartAutoPresetClassifier
import com.equiliser.dsp.audio.UiSoundAndPreviewController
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class EquiliserApp : Application() {

    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }
    )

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

    val autoPresetClassifier = SmartAutoPresetClassifier()
    val autoAdaptiveController = AutoAdaptiveEqController()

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
        dspEngine = DspEngineManager(this)
        visualizerEngine = AudioVisualizerEngine(this, dspEngine)
        uiSoundController = UiSoundAndPreviewController(this)
        sleepTimerController = SleepTimerController(
            context = this,
            onFadeGainChanged = { fadeDb ->
                dspEngine.setSleepFadeAttenuationDb(fadeDb)
            },
            onTimerExpired = {
                appScope.launch {
                    setDspEnabledFromExternalControl(false)
                }
            }
        )
        deviceMonitor = AudioDeviceMonitor(this) { previousOutput, newOutput ->
            dspEngine.setConnectedOutput(newOutput)
            if (isSessionActive) {
                appScope.launch {
                    val cfg = repository.configFlow.value
                    if (cfg.autoGenrePresetMode) {
                        autoPresetClassifier.reset()
                    }
                    repository.onOutputDeviceChanged(previousOutput, newOutput)
                }
            }
        }
        runCatching {
            dspEngine.setConnectedOutput(deviceMonitor.currentOutput.value)
        }.onFailure {
            CrashReporter.recordNonFatal(this, "setConnectedOutput", it)
        }

        appScope.launch {
            repository.configFlow.collect { cfg ->
                runCatching { EquiliserWidgetProvider.refreshAllWidgets(this@EquiliserApp) }
                runCatching { EquiliserTileService.requestTileSync(this@EquiliserApp) }
                if (!cfg.autoGenrePresetMode) {
                    autoPresetClassifier.reset()
                }
                if (!cfg.dspEnabled) {
                    if (sleepTimerController.stateFlow.value.isActive) {
                        sleepTimerController.cancel()
                    }
                    uiSoundController.stopPreview(dspEngine)
                    dspEngine.bypassAndReleaseAllImmediate()
                    visualizerEngine.onConfigChanged(cfg)
                    EquiliserDspService.clearAllNotifications(this@EquiliserApp)
                    runCatching { stopService(Intent(this@EquiliserApp, EquiliserDspService::class.java)) }
                    return@collect
                }
                if (cfg.permanentBackgroundMode && !isSessionActive) {
                    ensureSessionActive()
                }
                if (isSessionActive) {
                    dspEngine.applyConfig(cfg)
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
            dspEngine.isAudioPlayingFlow.collect { playing ->
                val cfg = repository.configFlow.value
                if (isSessionActive && cfg.dspEnabled && cfg.autoGenrePresetMode && !playing) {
                    autoPresetClassifier.reset()
                }
            }
        }

        appScope.launch {
            dspEngine.stereoVolumesFlow.collect { (leftVol, rightVol) ->
                uiSoundController.applyStereoVolumes(leftVol, rightVol)
            }
        }

        appScope.launch {
            combine(
                dspEngine.playbackContextFlow,
                dspEngine.isAudioPlayingFlow,
                dspEngine.isCallActiveFlow
            ) { ctx, playing, inCall ->
                Triple(ctx, playing, inCall)
            }.collect { (ctx, playing, inCall) ->
                val cfg = repository.configFlow.value
                if (isSessionActive && cfg.dspEnabled && cfg.autoGenrePresetMode && playing && !inCall) {
                    val direct = autoPresetClassifier.evaluateContextDirect(
                        ctx = ctx,
                        currentPresetId = cfg.activePresetId,
                        nowMs = SystemClock.elapsedRealtime()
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

        appScope.launch {
            visualizerEngine.frameFlow.collect { frame ->
                val cfg = repository.configFlow.value
                if (isSessionActive &&
                    cfg.dspEnabled &&
                    cfg.autoGenrePresetMode &&
                    !dspEngine.isCallActiveFlow.value &&
                    frame.isAudioActive &&
                    !frame.isUsingFallbackSynthesis
                ) {
                    val direct = autoPresetClassifier.evaluateContextDirect(
                        ctx = dspEngine.playbackContextFlow.value,
                        currentPresetId = cfg.activePresetId,
                        nowMs = SystemClock.elapsedRealtime()
                    )
                    if (direct != null) {
                        dspEngine.setSmartAutoModeLabel(direct.second)
                        val directId = direct.first
                        if (directId != null && directId != cfg.activePresetId) {
                            repository.applyAutoDetectedPreset(directId)
                        }
                        return@collect
                    }

                    val matchedId = autoPresetClassifier.evaluate(
                        frame = frame,
                        currentPresetId = cfg.activePresetId,
                        activeBands = cfg.bands,
                        bassBoostPercent = cfg.bassBoostPercent,
                        dspEnabled = cfg.dspEnabled,
                        nowMs = SystemClock.elapsedRealtime(),
                        autoEqProfileId = cfg.autoEqProfileId,
                        subBassPunchPercent = cfg.subBassPunchPercent,
                        fidelityEnhancerPercent = cfg.fidelityEnhancerPercent
                    )
                    if (matchedId != null && matchedId != cfg.activePresetId) {
                        repository.applyAutoDetectedPreset(matchedId)
                    }
                }
            }
        }
    }

    fun onBluetoothDeviceConnected(address: String?, deviceName: String?) {
        appScope.launch {
            deviceMonitor.refresh()
            val cfg = repository.configFlow.value
            if (!cfg.dspEnabled || !cfg.bluetoothAutoPresetEnabled) return@launch
            if (cfg.permanentBackgroundMode) {
                ensureSessionActive()
            }
            val currentOut = deviceMonitor.currentOutput.value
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
            deviceMonitor.refresh()
            val cfg = repository.configFlow.value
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
        if (isSessionActive) return
        isSessionActive = true
        val cfg = repository.configFlow.value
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

    suspend fun setDspEnabledFromExternalControl(enabled: Boolean) {
        if (!enabled) {
            sleepTimerController.cancel()
            uiSoundController.stopPreview(dspEngine)
            dspEngine.bypassAndReleaseAllImmediate()
            repository.updateConfig { it.copy(dspEnabled = false) }
            val offCfg = repository.configFlow.value
            visualizerEngine.onConfigChanged(offCfg)
            EquiliserDspService.clearAllNotifications(this)
            stopService(Intent(this, EquiliserDspService::class.java))
        } else {
            repository.updateConfig { it.copy(dspEnabled = true) }
            ensureSessionActive()
            val cfg = repository.configFlow.value
            dspEngine.applyConfig(cfg)
            visualizerEngine.onConfigChanged(cfg)
            EquiliserDspService.ensureRunning(this, cfg.permanentBackgroundMode)
        }
        EquiliserWidgetProvider.refreshAllWidgets(this)
        EquiliserTileService.requestTileSync(this)
    }

    suspend fun selectPresetFromExternalControl(presetId: String) {
        uiSoundController.stopPreview(dspEngine)
        val out = deviceMonitor.currentOutput.value
        repository.applyPreset(presetId, out)
        ensureSessionActive()
        val cfg = repository.configFlow.value
        dspEngine.applyConfig(cfg)
        visualizerEngine.onConfigChanged(cfg)
        EquiliserDspService.ensureRunning(this, cfg.permanentBackgroundMode)
        EquiliserWidgetProvider.refreshAllWidgets(this)
        EquiliserTileService.requestTileSync(this)
    }

    suspend fun handleQuickSettingsTileTap() {
        val cfg = repository.configFlow.value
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

    @Synchronized
    fun onSwipedFromRecents() {
        isSessionActive = false
        sleepTimerController.cancel()
        uiSoundController.stopPreview(dspEngine)
        visualizerEngine.forceStopAll()
        dspEngine.stopAndReleaseAllImmediate()
        deviceMonitor.stop()
    }
}
