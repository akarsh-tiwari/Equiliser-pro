package com.equiliser.dsp.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.equiliser.dsp.audio.BlendedAdaptiveCurve
import com.equiliser.dsp.audio.BluetoothPresetController
import com.equiliser.dsp.audio.OutputRoutePresetResolver
import com.equiliser.dsp.audio.macMemoryKey
import com.equiliser.dsp.audio.memoryKey
import com.equiliser.dsp.audio.nameMemoryKey
import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.AppBackgroundTheme
import com.equiliser.dsp.model.AppEqProfile
import com.equiliser.dsp.model.AppOperatingMode
import com.equiliser.dsp.model.BackupRestoreSummary
import com.equiliser.dsp.model.BluetoothDeviceBinding
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DeviceAudioMemory
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EdgeColorTheme
import com.equiliser.dsp.model.EdgeTriggerMode
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqFilterType
import com.equiliser.dsp.model.EqPhaseMode
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.model.EquiliserBackupPayload
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicPresetId
import com.equiliser.dsp.model.LiveMicReverbRoom
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.QuickTileTapMode
import com.equiliser.dsp.model.VisualizerPalette
import com.equiliser.dsp.model.VisualizerStyle
import com.equiliser.dsp.preset.AutoEqDatabase
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.preset.PresetShareHelper
import com.equiliser.dsp.security.EncryptedPreferenceVault
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

private val Context.equiliserDataStore: DataStore<Preferences> by androidx.datastore.preferences.preferencesDataStore(
    name = "equiliser_dsp_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

interface EquiliserConfigStorage {
    suspend fun readSnapshot(): StoredConfigSnapshot
    suspend fun writeSnapshot(snapshot: StoredConfigSnapshot)
}

data class StoredConfigSnapshot(
    val encryptedV5: String? = null,
    val encryptedV4: String? = null,
    val rawV3: String? = null,
    val rawV2: String? = null,
    val rawV1: String? = null,
    val shadowBackupJson: String? = null
)

class InMemoryEquiliserConfigStorage(
    @Volatile var snapshot: StoredConfigSnapshot = StoredConfigSnapshot()
) : EquiliserConfigStorage {
    override suspend fun readSnapshot(): StoredConfigSnapshot = snapshot
    override suspend fun writeSnapshot(snapshot: StoredConfigSnapshot) {
        this.snapshot = snapshot
    }
}

private class DataStoreEquiliserConfigStorage(
    private val context: Context
) : EquiliserConfigStorage {
    private object Keys {
        val ENCRYPTED_CONFIG_V5 = stringPreferencesKey("encrypted_dsp_config_v5")
        val ENCRYPTED_CONFIG_V4 = stringPreferencesKey("encrypted_dsp_config_v4")
        val CONFIG_V3_JSON = stringPreferencesKey("persisted_dsp_config_v3")
        val CONFIG_JSON = stringPreferencesKey("persisted_dsp_config_v2")
        val LEGACY_CONFIG_JSON = stringPreferencesKey("persisted_dsp_config_v1")
        val SHADOW_BACKUP_JSON = stringPreferencesKey("persisted_dsp_shadow_v5")
    }

    override suspend fun readSnapshot(): StoredConfigSnapshot {
        val prefs = context.equiliserDataStore.data
            .catch { emit(emptyPreferences()) }
            .first()
        return StoredConfigSnapshot(
            encryptedV5 = prefs[Keys.ENCRYPTED_CONFIG_V5],
            encryptedV4 = prefs[Keys.ENCRYPTED_CONFIG_V4],
            rawV3 = prefs[Keys.CONFIG_V3_JSON],
            rawV2 = prefs[Keys.CONFIG_JSON],
            rawV1 = prefs[Keys.LEGACY_CONFIG_JSON],
            shadowBackupJson = prefs[Keys.SHADOW_BACKUP_JSON]
        )
    }

    override suspend fun writeSnapshot(snapshot: StoredConfigSnapshot) {
        context.equiliserDataStore.edit { prefs ->
            if (snapshot.encryptedV5 != null) {
                prefs[Keys.ENCRYPTED_CONFIG_V5] = snapshot.encryptedV5
            }
            // Purge any legacy plaintext shadow backup from disk immediately.
            prefs.remove(Keys.SHADOW_BACKUP_JSON)
            prefs.remove(Keys.ENCRYPTED_CONFIG_V4)
            prefs.remove(Keys.CONFIG_V3_JSON)
            prefs.remove(Keys.CONFIG_JSON)
            prefs.remove(Keys.LEGACY_CONFIG_JSON)
        }
    }
}

class EquiliserRepository internal constructor(
    private val storage: EquiliserConfigStorage,
    private val encryptFn: (String) -> String = { EncryptedPreferenceVault.encrypt(it) },
    private val decryptFn: (String?) -> String? = { EncryptedPreferenceVault.decrypt(it) },
    autoHydrate: Boolean = true
) {
    constructor(appContext: Context) : this(
        storage = DataStoreEquiliserConfigStorage(appContext.applicationContext),
        encryptFn = { EncryptedPreferenceVault.encrypt(it) },
        decryptFn = { EncryptedPreferenceVault.decrypt(it) },
        autoHydrate = true
    )

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )
    private val gson: Gson = GsonBuilder().serializeNulls().create()
    private val prettyGson: Gson = GsonBuilder().setPrettyPrinting().create()

    private fun defaultInitialConfig(): PersistedDspConfig {
        val harman = BuiltInPresets.findById("harman_over_ear_2018") ?: BuiltInPresets.ALL.first()
        return PersistedDspConfig(
            dspEnabled = true,
            attachGlobalMix = true,
            activePresetId = harman.id,
            isModifiedFromPreset = false,
            bands = harman.bands,
            preampDb = harman.preampDb,
            autoPreamp = harman.autoPreamp,
            bassBoostPercent = harman.bassBoostPercent,
            virtualizerPercent = harman.virtualizerPercent,
            binaural3dEnabled = harman.binaural3dEnabled,
            binauralRoomSizePercent = harman.binauralRoomSizePercent,
            binauralSurroundIntensityPercent = harman.binauralSurroundIntensityPercent,
            subBassPunchPercent = harman.subBassPunchPercent,
            fidelityEnhancerPercent = harman.fidelityEnhancerPercent,
            nightModeEnabled = harman.nightModeEnabled,
            limiterEnabled = harman.limiterEnabled,
            mbcEnabled = harman.mbcEnabled,
            stageMode = harman.stageMode,
            permanentBackgroundMode = true,
            ultraLowBatteryMode = true,
            callClarityEnabled = true,
            autoPreviewOnPresetTap = false,
            stealthNotificationMode = true,
            schemaVersion = 10,
            volumeBoostDb = harman.volumeBoostDb,
            speakerHighPassHz = harman.highPassHz,
            smartIdleAutoOffEnabled = true,
            smartIdleTimeoutMinutes = DspConstants.DEFAULT_IDLE_TIMEOUT_MINUTES,
            bluetoothAutoPresetEnabled = true,
            backgroundTheme = AppBackgroundTheme.STUDIO_OBSIDIAN,
            customBackgroundPrimaryArgb = 0xFF0A101DL,
            customBackgroundSecondaryArgb = 0xFF1A0B2EL,
            customBackgroundSolidOnly = false,
            customThemeAccentArgb = 0xFF00E5FFL,
            visualizerEnabled = true,
            visualizerStyle = VisualizerStyle.CLASSIC_BARS,
            visualizerPalette = VisualizerPalette.MATCH_THEME,
            visualizerSensitivity = 1.15f,
            visualizerSmoothing = 0.55f,
            visualizerSyntheticFallback = false,
            edgeLightingEnabled = false,
            edgeOverlayOverOtherApps = false,
            edgeTriggerMode = EdgeTriggerMode.FULL_SPECTRUM,
            edgeThicknessDp = 2.6f,
            edgeGlowBlurDp = 12.0f,
            edgeOpacity = 0.85f,
            edgeSpeed = 1.0f,
            edgeColorTheme = EdgeColorTheme.ADAPTIVE_THEME,
            edgeCustomColorArgb = 0xFF00E5FFL
        )
    }

    private fun parseSnapshot(snap: StoredConfigSnapshot): PersistedDspConfig {
        val v5Decrypted = decryptFn(snap.encryptedV5)
        val v4Decrypted = decryptFn(snap.encryptedV4)
        val v3Raw = snap.rawV3
        val raw = v5Decrypted ?: v4Decrypted ?: v3Raw ?: snap.rawV2 ?: snap.rawV1
        return if (raw.isNullOrBlank()) {
            defaultInitialConfig()
        } else {
            runCatching {
                val sanitized = sanitizeConfig(gson.fromJson(raw, PersistedDspConfig::class.java))
                val parsed = sanitized.copy(
                    appOperatingMode = AppOperatingMode.MUSIC_EQ,
                    liveMicConfig = sanitized.liveMicConfig.copy(allowPhoneSpeakerOverride = false)
                )
                when {
                    v5Decrypted != null -> parsed
                    v4Decrypted != null || v3Raw != null -> parsed.copy(autoPreviewOnPresetTap = false)
                    else -> parsed.copy(
                        permanentBackgroundMode = true,
                        ultraLowBatteryMode = true,
                        autoPreviewOnPresetTap = false
                    )
                }
            }.getOrElse { defaultInitialConfig() }
        }
    }

    private val editMutex = Mutex()
    private val _configFlow = MutableStateFlow(defaultInitialConfig())
    val configFlow: StateFlow<PersistedDspConfig> = _configFlow.asStateFlow()
    private val _isHydratedFlow = MutableStateFlow(false)
    val isHydratedFlow: StateFlow<Boolean> = _isHydratedFlow.asStateFlow()
    private val initialLoadComplete = CompletableDeferred<PersistedDspConfig>()

    init {
        if (autoHydrate) {
            scope.launch {
                hydrateInternal()
            }
        }
    }

    private suspend fun hydrateInternal(): PersistedDspConfig {
        return editMutex.withLock {
            if (_isHydratedFlow.value) {
                return@withLock _configFlow.value
            }
            val loaded = runCatching {
                parseSnapshot(storage.readSnapshot())
            }.getOrElse { defaultInitialConfig() }
            _configFlow.value = loaded
            _isHydratedFlow.value = true
            if (!initialLoadComplete.isCompleted) {
                initialLoadComplete.complete(loaded)
            }
            loaded
        }
    }

    suspend fun awaitLoadedConfig(): PersistedDspConfig {
        if (!_isHydratedFlow.value) {
            return hydrateInternal()
        }
        return _configFlow.value
    }

    suspend fun flushPendingWrites() {
        editMutex.withLock {
            if (!_isHydratedFlow.value) {
                val loaded = runCatching { parseSnapshot(storage.readSnapshot()) }
                    .getOrElse { defaultInitialConfig() }
                _configFlow.value = loaded
                _isHydratedFlow.value = true
                if (!initialLoadComplete.isCompleted) {
                    initialLoadComplete.complete(loaded)
                }
                return@withLock
            }
            val current = sanitizeConfig(_configFlow.value)
            val encoded = gson.toJson(current)
            runCatching {
                storage.writeSnapshot(
                    StoredConfigSnapshot(
                        encryptedV5 = encryptFn(encoded),
                        shadowBackupJson = null
                    )
                )
            }
        }
    }

    private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback

    @Suppress("SENSELESS_COMPARISON", "UNCHECKED_CAST")
    private fun sanitizeConfig(cfg: PersistedDspConfig?): PersistedDspConfig {
        if (cfg == null) return defaultInitialConfig()
        val rawBands = (cfg.bands as List<EqBandConfig?>?)
        val cleanBands = if (rawBands != null && rawBands.size == 10 && rawBands.none { it == null }) {
            rawBands.mapIndexed { idx, b ->
                val band = b!!
                band.copy(
                    index = idx,
                    frequencyHz = band.frequencyHz.finiteOr(DspConstants.ISO_FREQUENCIES[idx]),
                    gainDb = band.gainDb.finiteOr(0f),
                    qFactor = band.qFactor.finiteOr(DspConstants.DEFAULT_Q_FACTOR)
                ).clamped()
            }
        } else {
            PersistedDspConfig.defaultFlatBands()
        }
        val rawMap = (cfg.devicePresetMap as Map<String?, String?>?).orEmpty()
        val migratedMap = LinkedHashMap<String, String>()
        for ((k, v) in rawMap) {
            if (!k.isNullOrBlank() && !v.isNullOrBlank()) {
                migratedMap[k] = BuiltInPresets.resolveCanonicalId(v)
            }
        }
        val mergedDeviceMap = mapOf(
            OutputDeviceProfile.SPEAKER.key to OutputDeviceProfile.SPEAKER.defaultPresetId,
            OutputDeviceProfile.WIRED_HEADPHONES.key to OutputDeviceProfile.WIRED_HEADPHONES.defaultPresetId,
            OutputDeviceProfile.BLUETOOTH.key to OutputDeviceProfile.BLUETOOTH.defaultPresetId
        ) + migratedMap

        val rawMemory = (cfg.deviceProfileMemory as Map<String?, DeviceAudioMemory?>?).orEmpty()
        val cleanDeviceMemory = LinkedHashMap<String, DeviceAudioMemory>()
        for ((k, mem) in rawMemory) {
            if (k.isNullOrBlank() || mem == null) continue
            val pid = (mem.presetId as String?)?.takeIf { it.isNotBlank() } ?: "harman_over_ear_2018"
            cleanDeviceMemory[k] = mem.copy(
                presetId = BuiltInPresets.resolveCanonicalId(pid),
                autoEqProfileId = AutoEqDatabase.profileForId(mem.autoEqProfileId)?.id,
                binauralRoomSizePercent = mem.binauralRoomSizePercent.finiteOr(40f).coerceIn(0f, 100f),
                binauralSurroundIntensityPercent = mem.binauralSurroundIntensityPercent.finiteOr(60f).coerceIn(0f, 100f),
                subBassPunchPercent = mem.subBassPunchPercent.finiteOr(0f).coerceIn(0f, 100f),
                fidelityEnhancerPercent = mem.fidelityEnhancerPercent.finiteOr(0f).coerceIn(0f, 100f)
            )
        }

        val canonicalActiveId = BuiltInPresets.resolveCanonicalId(
            if (cfg.activePresetId.isNullOrBlank()) "harman_over_ear_2018" else cfg.activePresetId
        )

        val rawSens = cfg.visualizerSensitivity.finiteOr(1.15f)
        val cleanSens = if (rawSens <= 0.05f) 1.15f else rawSens.coerceIn(0.4f, 2.5f)
        val rawSmooth = cfg.visualizerSmoothing.finiteOr(0.55f)
        val cleanSmooth = if (rawSmooth <= 0.05f) 0.55f else rawSmooth.coerceIn(0.15f, 0.85f)
        val rawThick = cfg.edgeThicknessDp.finiteOr(2.6f)
        val cleanThick = if (rawThick <= 0.2f) 2.6f else rawThick.coerceIn(1.0f, 8.0f)
        val cleanCorner = cfg.edgeCornerRadiusDp.finiteOr(0f).coerceIn(0.0f, 48.0f)
        val rawBlur = cfg.edgeGlowBlurDp.finiteOr(12.0f)
        val cleanBlur = if (rawBlur < 0f) 12.0f else rawBlur.coerceIn(0.0f, 28.0f)
        val rawOpacity = cfg.edgeOpacity.finiteOr(0.85f)
        val cleanOpacity = if (rawOpacity <= 0.05f) 0.85f else rawOpacity.coerceIn(0.15f, 1.0f)
        val rawPulse = cfg.edgePulseSensitivity.finiteOr(1.15f)
        val cleanPulseSens = if (rawPulse <= 0.05f) 1.15f else rawPulse.coerceIn(0.4f, 2.5f)
        val rawSpeed = cfg.edgeSpeed.finiteOr(1.0f)
        val cleanSpeed = if (rawSpeed <= 0.05f) 1.0f else rawSpeed.coerceIn(0.3f, 2.5f)
        val cleanCustomColor = if (cfg.edgeCustomColorArgb == 0L) 0xFF00E5FFL else cfg.edgeCustomColorArgb
        val cleanCustomStop2 = if (cfg.edgeCustomStop2Argb == 0L) 0xFFFF2E93L else cfg.edgeCustomStop2Argb
        val cleanCustomStop3 = if (cfg.edgeCustomStop3Argb == 0L) 0xFF00E676L else cfg.edgeCustomStop3Argb
        val cleanBassColor = if (cfg.edgeBassColorArgb == 0L) 0xFFFF1744L else cfg.edgeBassColorArgb
        val cleanVocalColor = if (cfg.edgeVocalColorArgb == 0L) 0xFF00E5FFL else cfg.edgeVocalColorArgb
        val cleanBgPrimary = if (cfg.customBackgroundPrimaryArgb == 0L) 0xFF0A101DL else cfg.customBackgroundPrimaryArgb
        val cleanBgSecondary = if (cfg.customBackgroundSecondaryArgb == 0L) 0xFF1A0B2EL else cfg.customBackgroundSecondaryArgb
        val cleanThemeAccent = if (cfg.customThemeAccentArgb == 0L) 0xFF00E5FFL else cfg.customThemeAccentArgb
        val rawOrbitSpeed = cfg.orbit3dSpeedHz.finiteOr(0.14f)
        val cleanOrbitSpeed = if (rawOrbitSpeed <= 0.01f) 0.14f else rawOrbitSpeed.coerceIn(0.05f, 0.50f)
        val rawOrbitDepth = cfg.orbit3dDepthPercent.finiteOr(80f)
        val cleanOrbitDepth = if (rawOrbitDepth <= 1f) 80f else rawOrbitDepth.coerceIn(15f, 100f)
        val cleanBalance = cfg.stereoBalance.finiteOr(0f).coerceIn(-100f, 100f)
        val rawRoom = cfg.binauralRoomSizePercent.finiteOr(40f)
        val cleanRoom = if (rawRoom < 0f) 40f else rawRoom.coerceIn(0f, 100f)
        val rawSurround = cfg.binauralSurroundIntensityPercent.finiteOr(60f)
        val cleanSurround = if (rawSurround < 0f) 60f else rawSurround.coerceIn(0f, 100f)
        val cleanPunch = cfg.subBassPunchPercent.finiteOr(0f).coerceIn(0f, 100f)
        val cleanFidelity = cfg.fidelityEnhancerPercent.finiteOr(0f).coerceIn(0f, 100f)
        val rawKaraoke = cfg.karaokeStrengthPercent.finiteOr(85f)
        val cleanKaraokeStrength = if (rawKaraoke < 10f) 85f else rawKaraoke.coerceIn(10f, 100f)
        val cleanAutoEq = AutoEqDatabase.profileForId(cfg.autoEqProfileId)?.id

        val isUpgradeToV6 = cfg.schemaVersion < 6
        val cleanSyntheticFallback = false
        val cleanCallClarity = if (isUpgradeToV6) true else cfg.callClarityEnabled
        val cleanBtAuto = if (isUpgradeToV6) true else cfg.bluetoothAutoPresetEnabled
        val cleanSmartIdleEnabled = if (isUpgradeToV6) true else cfg.smartIdleAutoOffEnabled
        val cleanSmartIdleMinutes = if (isUpgradeToV6) {
            DspConstants.DEFAULT_IDLE_TIMEOUT_MINUTES
        } else {
            cfg.smartIdleTimeoutMinutes.coerceIn(0, 120)
        }
        val cleanVolumeBoost = cfg.volumeBoostDb.finiteOr(0f).coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB)
        val cleanBtBindings = (cfg.bluetoothBindings as List<BluetoothDeviceBinding?>?).orEmpty()
            .filterNotNull()
            .mapNotNull { binding ->
                val addr = (binding.address as String?).orEmpty()
                val name = (binding.deviceName as String?).orEmpty()
                if (addr.isBlank() && name.isBlank()) return@mapNotNull null
                binding.copy(
                    address = addr,
                    deviceName = name,
                    presetId = binding.presetId?.takeIf { it.isNotBlank() }?.let { BuiltInPresets.resolveCanonicalId(it) },
                    autoEqProfileId = AutoEqDatabase.profileForId(binding.autoEqProfileId)?.id
                )
            }
        val cleanPerAppProfiles = (cfg.perAppProfiles as List<AppEqProfile?>?).orEmpty()
            .filterNotNull()
            .mapNotNull { profile ->
                val pkg = (profile.packageName as String?)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val appName = (profile.appName as String?)?.takeIf { it.isNotBlank() } ?: pkg
                val pid = (profile.presetId as String?)?.takeIf { it.isNotBlank() } ?: "harman_over_ear_2018"
                profile.copy(
                    packageName = pkg,
                    appName = appName,
                    presetId = BuiltInPresets.resolveCanonicalId(pid)
                )
            }

        val cleanCustomPresets = (cfg.customPresets as List<EqPreset?>?).orEmpty()
            .filterNotNull()
            .mapNotNull { cp ->
                val cpId = (cp.id as String?)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val cpBands = (cp.bands as List<EqBandConfig?>?)
                val safeBands = if (cpBands != null && cpBands.size == 10 && cpBands.none { it == null }) {
                    cpBands.mapIndexed { idx, b ->
                        val band = b!!
                        band.copy(
                            index = idx,
                            frequencyHz = band.frequencyHz.finiteOr(DspConstants.ISO_FREQUENCIES[idx]),
                            gainDb = band.gainDb.finiteOr(0f),
                            qFactor = band.qFactor.finiteOr(DspConstants.DEFAULT_Q_FACTOR)
                        ).clamped()
                    }
                } else {
                    PersistedDspConfig.defaultFlatBands()
                }
                cp.copy(
                    id = cpId,
                    name = (cp.name as String?)?.takeIf { it.isNotBlank() } ?: "Custom Preset",
                    subtitle = (cp.subtitle as String?) ?: "",
                    isBuiltIn = false,
                    category = "Custom",
                    bands = safeBands,
                    preampDb = cp.preampDb.finiteOr(0f).coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
                    bassBoostPercent = cp.bassBoostPercent.finiteOr(0f).coerceIn(0f, 100f),
                    virtualizerPercent = cp.virtualizerPercent.finiteOr(0f).coerceIn(0f, 100f),
                    orbit3dSpeedHz = cp.orbit3dSpeedHz.finiteOr(0.14f).coerceIn(0.05f, 0.50f),
                    orbit3dDepthPercent = cp.orbit3dDepthPercent.finiteOr(80f).coerceIn(15f, 100f),
                    stereoBalance = cp.stereoBalance.finiteOr(0f).coerceIn(-100f, 100f),
                    binauralRoomSizePercent = cp.binauralRoomSizePercent.finiteOr(40f).coerceIn(0f, 100f),
                    binauralSurroundIntensityPercent = cp.binauralSurroundIntensityPercent.finiteOr(60f).coerceIn(0f, 100f),
                    subBassPunchPercent = cp.subBassPunchPercent.finiteOr(0f).coerceIn(0f, 100f),
                    fidelityEnhancerPercent = cp.fidelityEnhancerPercent.finiteOr(0f).coerceIn(0f, 100f),
                    mbcEnabled = cp.mbcEnabled,
                    volumeBoostDb = cp.volumeBoostDb.finiteOr(0f).coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB),
                    highPassHz = cp.highPassHz.finiteOr(0f).coerceIn(0f, 200f),
                    stageMode = cp.stageMode ?: EqStageMode.DUAL_PRE_POST
                )
            }
        val validPresetIds = (BuiltInPresets.ALL.map { it.id } + cleanCustomPresets.map { it.id }).toSet()
        val rawFavorites = (cfg.favoritePresetIds as List<String?>?)
        val cleanFavorites = if (rawFavorites == null) {
            DspConstants.DEFAULT_FAVORITE_PRESET_IDS.filter { it in validPresetIds }
        } else {
            rawFavorites
                .filterNotNull()
                .filter { it.isNotBlank() }
                .map { BuiltInPresets.resolveCanonicalId(it) }
                .distinct()
                .filter { it in validPresetIds }
        }

        val cleanSpeakerHighPass = cfg.speakerHighPassHz.finiteOr(0f).coerceIn(0f, 200f)
        val cleanAiAdaptive = cfg.aiAdaptivePresetMode
        val cleanSmartAuto = if (cleanAiAdaptive) false else cfg.autoGenrePresetMode
        val cleanGamingFps = (cfg.gamingFpsMode as com.equiliser.dsp.audio.power.GamingFpsModeState?)?.let { g ->
            g.copy(
                profile = g.profile ?: com.equiliser.dsp.audio.power.GamingFpsGameProfile.BGMI,
                footstepBoostDb = g.footstepBoostDb.finiteOr(4.5f).coerceIn(0f, 6.5f),
                gunshotThresholdDbfs = g.gunshotThresholdDbfs.finiteOr(-9.5f).coerceIn(-16f, -3f),
                gunshotAttackMs = g.gunshotAttackMs.finiteOr(0.5f).coerceIn(0.2f, 2.0f),
                gunshotReleaseMs = g.gunshotReleaseMs.finiteOr(45f).coerceIn(25f, 120f)
            )
        } ?: com.equiliser.dsp.audio.power.GamingFpsModeState()
        val cleanCarMode = (cfg.carMode as com.equiliser.dsp.audio.power.CarModeState?)?.let { c ->
            c.copy(
                roadNoiseLevel = c.roadNoiseLevel ?: com.equiliser.dsp.audio.power.CarRoadNoiseLevel.HIGHWAY
            )
        } ?: com.equiliser.dsp.audio.power.CarModeState()
        val cleanAmbientMixer = (cfg.ambientMixer as com.equiliser.dsp.audio.power.AmbientMixerState?)?.clamped()
            ?: com.equiliser.dsp.audio.power.AmbientMixerState()
        val cleanEarMaxBoost = cfg.earHealthMaxBoostDb.finiteOr(3.0f)
            .coerceIn(0f, DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB)
        val rawProPeq = (cfg.proPeqBands as List<EqBandConfig?>?)
        val cleanProPeqBands = if (rawProPeq != null && rawProPeq.size == 16 && rawProPeq.none { it == null }) {
            rawProPeq.mapIndexed { idx, b ->
                val band = b!!
                band.copy(
                    index = idx,
                    frequencyHz = band.frequencyHz.finiteOr(DspConstants.PRO_PEQ_FREQUENCIES[idx]),
                    gainDb = band.gainDb.finiteOr(0f),
                    qFactor = band.qFactor.finiteOr(DspConstants.DEFAULT_Q_FACTOR),
                    filterType = (band.filterType as EqFilterType?) ?: EqFilterType.PEAK
                ).clamped()
            }
        } else {
            PersistedDspConfig.defaultProPeqBands16()
        }
        val cleanPhaseMode = (cfg.phaseMode as EqPhaseMode?) ?: EqPhaseMode.MINIMUM_PHASE
        val cleanStudioFx = (cfg.studioSpatialFx as com.equiliser.dsp.audio.dsp.spatial.StudioSpatialFxState?)?.let { fx ->
            fx.copy(
                dynamicEqThresholdDb = fx.dynamicEqThresholdDb.finiteOr(-18f).coerceIn(-36f, -4f),
                suppressor24BandDepthPercent = fx.suppressor24BandDepthPercent.finiteOr(35f).coerceIn(0f, 100f),
                midGainDb = fx.midGainDb.finiteOr(0f).coerceIn(-6f, 6f),
                sideGainDb = fx.sideGainDb.finiteOr(0f).coerceIn(-6f, 6f),
                analogExciterDrivePercent = fx.analogExciterDrivePercent.finiteOr(25f).coerceIn(0f, 100f),
                firConvolverIrName = (fx.firConvolverIrName as String?)?.takeIf { it.isNotBlank() }
                    ?: "Studio Reference Room (48 kHz .wav)",
                crossfeedStrengthPercent = fx.crossfeedStrengthPercent.finiteOr(30f).coerceIn(0f, 100f),
                hrtfRoomPreset = (fx.hrtfRoomPreset as String?)?.takeIf { it.isNotBlank() }
                    ?: "Nearfield Mastering Booth"
            )
        } ?: com.equiliser.dsp.audio.dsp.spatial.StudioSpatialFxState()
        val cleanBikeMode = (cfg.bikeMode as com.equiliser.dsp.audio.power.BikeModeState?)?.let { bike ->
            bike.copy(
                windNoiseHpfHz = bike.windNoiseHpfHz.finiteOr(110f).coerceIn(75f, 180f),
                helmetVocalBoostDb = bike.helmetVocalBoostDb.finiteOr(3.5f).coerceIn(0f, 6f)
            )
        } ?: com.equiliser.dsp.audio.power.BikeModeState()
        val cleanAppOperatingMode = (cfg.appOperatingMode as AppOperatingMode?) ?: AppOperatingMode.MUSIC_EQ
        val rawLiveMic = (cfg.liveMicConfig as LiveMicConfig?)?.sanitized() ?: LiveMicConfig()
        val cleanLiveMicConfig = if (
            cfg.schemaVersion < 10 &&
            rawLiveMic.activePresetId == LiveMicPresetId.STAGE_DYNAMIC_PA.id &&
            (rawLiveMic.reverbRoom == LiveMicReverbRoom.STUDIO_BOOTH || rawLiveMic.noiseGateThresholdDbfs <= -44f)
        ) {
            LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig(rawLiveMic).copy(
                allowPhoneSpeakerOverride = false
            )
        } else {
            rawLiveMic
        }

        return cfg.copy(
            schemaVersion = 10,
            autoGenrePresetMode = cleanSmartAuto,
            aiAdaptivePresetMode = cleanAiAdaptive,
            activePresetId = canonicalActiveId,
            bands = cleanBands,
            preampDb = cfg.preampDb.finiteOr(0f).coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
            bassBoostPercent = cfg.bassBoostPercent.finiteOr(0f).coerceIn(0f, 100f),
            virtualizerPercent = cfg.virtualizerPercent.finiteOr(0f).coerceIn(0f, 100f),
            orbit3dSpeedHz = cleanOrbitSpeed,
            orbit3dDepthPercent = cleanOrbitDepth,
            stereoBalance = cleanBalance,
            binauralRoomSizePercent = cleanRoom,
            binauralSurroundIntensityPercent = cleanSurround,
            subBassPunchPercent = cleanPunch,
            fidelityEnhancerPercent = cleanFidelity,
            karaokeStrengthPercent = cleanKaraokeStrength,
            autoEqProfileId = cleanAutoEq,
            callClarityEnabled = cleanCallClarity,
            volumeBoostDb = cleanVolumeBoost,
            speakerHighPassHz = cleanSpeakerHighPass,
            smartIdleAutoOffEnabled = cleanSmartIdleEnabled,
            smartIdleTimeoutMinutes = cleanSmartIdleMinutes,
            bluetoothAutoPresetEnabled = cleanBtAuto,
            bluetoothBindings = cleanBtBindings,
            perAppProfiles = cleanPerAppProfiles,
            favoritePresetIds = cleanFavorites,
            quickTileTapMode = cfg.quickTileTapMode ?: QuickTileTapMode.CYCLE_FAVORITES_AND_OFF,
            preBluetoothPresetId = cfg.preBluetoothPresetId?.let { BuiltInPresets.resolveCanonicalId(it) },
            preBluetoothAutoEqId = AutoEqDatabase.profileForId(cfg.preBluetoothAutoEqId)?.id,
            customPresets = cleanCustomPresets,
            devicePresetMap = mergedDeviceMap,
            deviceProfileMemory = cleanDeviceMemory,
            stageMode = cfg.stageMode ?: EqStageMode.DUAL_PRE_POST,
            backgroundTheme = cfg.backgroundTheme ?: AppBackgroundTheme.STUDIO_OBSIDIAN,
            customBackgroundPrimaryArgb = cleanBgPrimary,
            customBackgroundSecondaryArgb = cleanBgSecondary,
            customThemeAccentArgb = cleanThemeAccent,
            visualizerStyle = cfg.visualizerStyle ?: VisualizerStyle.CLASSIC_BARS,
            visualizerPalette = cfg.visualizerPalette ?: VisualizerPalette.MATCH_THEME,
            visualizerSensitivity = cleanSens,
            visualizerSmoothing = cleanSmooth,
            visualizerSyntheticFallback = cleanSyntheticFallback,
            edgeTriggerMode = cfg.edgeTriggerMode ?: EdgeTriggerMode.FULL_SPECTRUM,
            edgeThicknessDp = cleanThick,
            edgeCornerRadiusDp = cleanCorner,
            edgeGlowBlurDp = cleanBlur,
            edgeOpacity = cleanOpacity,
            edgePulseSensitivity = cleanPulseSens,
            edgeSpeed = cleanSpeed,
            edgeColorTheme = cfg.edgeColorTheme ?: EdgeColorTheme.ADAPTIVE_THEME,
            edgeCustomColorArgb = cleanCustomColor,
            edgeCustomStop2Argb = cleanCustomStop2,
            edgeCustomStop3Argb = cleanCustomStop3,
            edgeBassColorArgb = cleanBassColor,
            edgeVocalColorArgb = cleanVocalColor,
            gamingFpsMode = cleanGamingFps,
            carMode = cleanCarMode,
            ambientMixer = cleanAmbientMixer,
            earHealthMaxBoostDb = cleanEarMaxBoost,
            proPeqBands = cleanProPeqBands,
            phaseMode = cleanPhaseMode,
            studioSpatialFx = cleanStudioFx,
            bikeMode = cleanBikeMode,
            isSimpleMode = cfg.isSimpleMode,
            appOperatingMode = cleanAppOperatingMode,
            liveMicConfig = cleanLiveMicConfig
        )
    }

    private fun snapshotDeviceMemory(cfg: PersistedDspConfig): DeviceAudioMemory = DeviceAudioMemory(
        presetId = cfg.activePresetId,
        autoEqProfileId = cfg.autoEqProfileId,
        binaural3dEnabled = cfg.binaural3dEnabled,
        binauralRoomSizePercent = cfg.binauralRoomSizePercent,
        binauralSurroundIntensityPercent = cfg.binauralSurroundIntensityPercent,
        subBassPunchPercent = cfg.subBassPunchPercent,
        fidelityEnhancerPercent = cfg.fidelityEnhancerPercent,
        nightModeEnabled = cfg.nightModeEnabled
    )

    fun withSavedDeviceMemory(cfg: PersistedDspConfig, output: ConnectedAudioOutput?): PersistedDspConfig {
        if (output == null) return cfg
        val snapshot = snapshotDeviceMemory(cfg)
        val updatedMemory = cfg.deviceProfileMemory.toMutableMap().apply {
            put(output.memoryKey(), snapshot)
            put(output.nameMemoryKey(), snapshot)
            output.macMemoryKey()?.let { put(it, snapshot) }
        }
        return cfg.copy(
            devicePresetMap = cfg.devicePresetMap + (output.profile.key to cfg.activePresetId),
            deviceProfileMemory = updatedMemory
        )
    }

    private fun resolveSavedDeviceMemory(
        cfg: PersistedDspConfig,
        output: ConnectedAudioOutput
    ): DeviceAudioMemory? {
        output.macMemoryKey()?.let { macKey ->
            cfg.deviceProfileMemory[macKey]?.let { return it }
        }
        cfg.deviceProfileMemory[output.nameMemoryKey()]?.let { return it }
        return cfg.deviceProfileMemory[output.memoryKey()]
    }

    suspend fun updateConfig(transform: (PersistedDspConfig) -> PersistedDspConfig): PersistedDspConfig {
        return editMutex.withLock {
            val current = if (_isHydratedFlow.value) {
                _configFlow.value
            } else {
                runCatching { parseSnapshot(storage.readSnapshot()) }
                    .getOrElse { _configFlow.value }
            }
            val updated = sanitizeConfig(transform(current))
            val encoded = gson.toJson(updated)
            runCatching {
                storage.writeSnapshot(
                    StoredConfigSnapshot(
                        encryptedV5 = encryptFn(encoded),
                        shadowBackupJson = null
                    )
                )
            }
            _configFlow.value = updated
            _isHydratedFlow.value = true
            if (!initialLoadComplete.isCompleted) {
                initialLoadComplete.complete(updated)
            }
            updated
        }
    }

    fun findPreset(presetId: String, customPresets: List<EqPreset>): EqPreset? {
        return BuiltInPresets.findById(presetId) ?: customPresets.firstOrNull { it.id == presetId }
    }

    fun resolveFavoritePresets(cfg: PersistedDspConfig, fallbackIfEmpty: Boolean = true): List<EqPreset> {
        val explicit = cfg.favoritePresetIds.mapNotNull { findPreset(it, cfg.customPresets) }
        if (explicit.isNotEmpty() || !fallbackIfEmpty) return explicit
        return DspConstants.DEFAULT_FAVORITE_PRESET_IDS.mapNotNull { findPreset(it, cfg.customPresets) }
    }

    fun resolveQuickWidgetPresets(cfg: PersistedDspConfig, targetCount: Int = 4): List<EqPreset> {
        val result = ArrayList<EqPreset>(targetCount)
        for (fav in resolveFavoritePresets(cfg, fallbackIfEmpty = true)) {
            if (result.none { it.id == fav.id }) result.add(fav)
            if (result.size >= targetCount) return result
        }
        val fallbacks = DspConstants.DEFAULT_FAVORITE_PRESET_IDS.mapNotNull { BuiltInPresets.findById(it) } +
            BuiltInPresets.ALL
        for (candidate in fallbacks) {
            if (result.none { it.id == candidate.id }) result.add(candidate)
            if (result.size >= targetCount) break
        }
        return result
    }

    suspend fun toggleFavoritePreset(presetId: String): Boolean {
        val canonical = BuiltInPresets.resolveCanonicalId(presetId)
        var nowPinned = false
        updateConfig { current ->
            val exists = canonical in current.favoritePresetIds
            val updated = if (exists) {
                nowPinned = false
                current.favoritePresetIds.filterNot { it == canonical }
            } else {
                nowPinned = true
                current.favoritePresetIds + canonical
            }
            current.copy(favoritePresetIds = updated)
        }
        return nowPinned
    }

    suspend fun setQuickTileTapMode(mode: QuickTileTapMode) {
        updateConfig { it.copy(quickTileTapMode = mode) }
    }

    suspend fun setSimpleMode(enabled: Boolean) {
        updateConfig { it.copy(isSimpleMode = enabled) }
    }

    suspend fun setAppOperatingMode(mode: AppOperatingMode) {
        updateConfig { it.copy(appOperatingMode = mode) }
    }

    suspend fun updateLiveMicConfig(transform: (LiveMicConfig) -> LiveMicConfig) {
        updateConfig { current ->
            current.copy(liveMicConfig = transform(current.liveMicConfig.sanitized()).sanitized())
        }
    }

    suspend fun applyLiveMicPreset(presetId: LiveMicPresetId) {
        updateConfig { current ->
            current.copy(liveMicConfig = presetId.toLiveMicConfig(current.liveMicConfig))
        }
    }

    suspend fun applyLiveMicPreset(presetId: String) {
        applyLiveMicPreset(LiveMicPresetId.fromId(presetId))
    }

    suspend fun applyPreset(presetId: String, currentOutput: ConnectedAudioOutput?) {
        updateConfig { current ->
            val preset = findPreset(presetId, current.customPresets) ?: return@updateConfig current
            val next = current.copy(
                dspEnabled = true,
                activePresetId = preset.id,
                autoGenrePresetMode = false,
                aiAdaptivePresetMode = false,
                aiControlMode = AiControlMode.MANUAL_CUSTOM,
                isModifiedFromPreset = false,
                bands = preset.bands.map { it.clamped() },
                preampDb = preset.preampDb,
                autoPreamp = preset.autoPreamp,
                bassBoostPercent = preset.bassBoostPercent,
                virtualizerPercent = preset.virtualizerPercent,
                orbit3dEnabled = preset.orbit3dEnabled,
                orbit3dSpeedHz = preset.orbit3dSpeedHz,
                orbit3dDepthPercent = preset.orbit3dDepthPercent,
                stereoBalance = preset.stereoBalance,
                binaural3dEnabled = preset.binaural3dEnabled,
                binauralRoomSizePercent = preset.binauralRoomSizePercent,
                binauralSurroundIntensityPercent = preset.binauralSurroundIntensityPercent,
                subBassPunchPercent = preset.subBassPunchPercent,
                fidelityEnhancerPercent = preset.fidelityEnhancerPercent,
                nightModeEnabled = preset.nightModeEnabled,
                mbcEnabled = preset.mbcEnabled,
                volumeBoostDb = preset.volumeBoostDb,
                speakerHighPassHz = preset.highPassHz,
                limiterEnabled = preset.limiterEnabled,
                stageMode = preset.stageMode
            )
            withSavedDeviceMemory(next, currentOutput)
        }
    }

    suspend fun setSmartAutoMode(enabled: Boolean) {
        updateConfig {
            it.copy(
                dspEnabled = if (enabled) true else it.dspEnabled,
                autoGenrePresetMode = enabled,
                aiAdaptivePresetMode = if (enabled) false else it.aiAdaptivePresetMode,
                aiControlMode = if (enabled) AiControlMode.MANUAL_CUSTOM else if (!it.aiAdaptivePresetMode) AiControlMode.MANUAL_CUSTOM else it.aiControlMode,
                isModifiedFromPreset = if (enabled) false else it.isModifiedFromPreset
            )
        }
    }

    suspend fun setAiAdaptiveMode(enabled: Boolean) {
        updateConfig {
            it.copy(
                dspEnabled = if (enabled) true else it.dspEnabled,
                aiAdaptivePresetMode = enabled,
                autoGenrePresetMode = if (enabled) false else it.autoGenrePresetMode,
                aiControlMode = if (enabled) AiControlMode.AUTONOMOUS_AI_AUTOPILOT else AiControlMode.MANUAL_CUSTOM,
                isModifiedFromPreset = if (enabled) false else it.isModifiedFromPreset
            )
        }
    }

    suspend fun applyAutoDetectedPreset(presetId: String) {
        val snapshot = configFlow.value
        if (!snapshot.isAutoOrAiActive || !snapshot.dspEnabled) return
        if (snapshot.activePresetId == presetId && !snapshot.isModifiedFromPreset) return
        updateConfig { current ->
            if (!current.isAutoOrAiActive || !current.dspEnabled) return@updateConfig current
            val preset = findPreset(presetId, current.customPresets) ?: return@updateConfig current
            if (current.activePresetId == preset.id && !current.isModifiedFromPreset) {
                return@updateConfig current
            }
            current.copy(
                activePresetId = preset.id,
                isModifiedFromPreset = false,
                bands = preset.bands.map { it.clamped() },
                preampDb = preset.preampDb,
                autoPreamp = preset.autoPreamp,
                bassBoostPercent = preset.bassBoostPercent,
                virtualizerPercent = preset.virtualizerPercent,
                binaural3dEnabled = preset.binaural3dEnabled,
                binauralRoomSizePercent = preset.binauralRoomSizePercent,
                binauralSurroundIntensityPercent = preset.binauralSurroundIntensityPercent,
                subBassPunchPercent = preset.subBassPunchPercent,
                fidelityEnhancerPercent = preset.fidelityEnhancerPercent,
                nightModeEnabled = preset.nightModeEnabled,
                mbcEnabled = preset.mbcEnabled,
                volumeBoostDb = preset.volumeBoostDb,
                speakerHighPassHz = preset.highPassHz,
                limiterEnabled = preset.limiterEnabled,
                stageMode = preset.stageMode
            )
        }
    }

    suspend fun applyAutoBlendedCurve(dominantPresetId: String, blended: BlendedAdaptiveCurve) {
        val snapshot = configFlow.value
        if (!snapshot.isAutoOrAiActive || !snapshot.dspEnabled) return
        updateConfig { current ->
            if (!current.isAutoOrAiActive || !current.dspEnabled) return@updateConfig current
            val preset = findPreset(dominantPresetId, current.customPresets) ?: return@updateConfig current
            current.copy(
                activePresetId = preset.id,
                isModifiedFromPreset = false,
                bands = blended.bands.map { it.clamped() },
                preampDb = (preset.preampDb + blended.headroomPreampCompensationDb)
                    .coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
                autoPreamp = preset.autoPreamp,
                bassBoostPercent = blended.bassBoostPercent.coerceIn(0f, 100f),
                virtualizerPercent = blended.virtualizerPercent.coerceIn(0f, 100f),
                binaural3dEnabled = preset.binaural3dEnabled,
                binauralRoomSizePercent = preset.binauralRoomSizePercent,
                binauralSurroundIntensityPercent = preset.binauralSurroundIntensityPercent,
                subBassPunchPercent = blended.subBassPunchPercent.coerceIn(0f, 100f),
                fidelityEnhancerPercent = blended.fidelityEnhancerPercent.coerceIn(0f, 100f),
                nightModeEnabled = preset.nightModeEnabled,
                mbcEnabled = preset.mbcEnabled,
                volumeBoostDb = preset.volumeBoostDb,
                speakerHighPassHz = preset.highPassHz,
                limiterEnabled = preset.limiterEnabled,
                stageMode = preset.stageMode
            )
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean = true) {
        if (configFlow.value.hasCompletedOnboarding == completed) return
        updateConfig { current ->
            current.copy(hasCompletedOnboarding = completed)
        }
    }

    suspend fun onOutputDeviceChanged(
        previousOutput: ConnectedAudioOutput?,
        newOutput: ConnectedAudioOutput
    ) {
        updateConfig { rawCurrent ->
            val current = withSavedDeviceMemory(rawCurrent, previousOutput)

            // Check Bluetooth device-specific Auto-Preset binding first when routing to Bluetooth
            if (newOutput.profile == OutputDeviceProfile.BLUETOOTH && current.bluetoothAutoPresetEnabled) {
                val queryName = newOutput.rawProductName.ifBlank { newOutput.deviceName }
                val btMatch = BluetoothPresetController.findMatchingBinding(
                    bindings = current.bluetoothBindings,
                    address = newOutput.bluetoothAddress,
                    deviceName = queryName
                )
                if (btMatch != null) {
                    return@updateConfig applyBluetoothBindingInternal(current, btMatch)
                }
            }

            // Revert Bluetooth Auto-Preset cleanly if switching away from Bluetooth
            var baseAfterBtRevert = current
            if (newOutput.profile != OutputDeviceProfile.BLUETOOTH && current.activeBoundBluetoothKey != null) {
                baseAfterBtRevert = revertBluetoothBindingInternal(current)
                if (!baseAfterBtRevert.autoDeviceSwitch || baseAfterBtRevert.isAutoOrAiActive) {
                    return@updateConfig baseAfterBtRevert
                }
            }

            if (!baseAfterBtRevert.autoDeviceSwitch || baseAfterBtRevert.isAutoOrAiActive) {
                return@updateConfig baseAfterBtRevert
            }

            val savedMemory = resolveSavedDeviceMemory(baseAfterBtRevert, newOutput)
            val routePresetId = OutputRoutePresetResolver.resolvePresetId(newOutput)
            val targetId = savedMemory?.presetId
                ?: routePresetId.ifBlank { newOutput.profile.defaultPresetId }
            val preset = findPreset(targetId, baseAfterBtRevert.customPresets)
                ?: BuiltInPresets.findById(newOutput.profile.defaultPresetId)
                ?: return@updateConfig baseAfterBtRevert

            val isSpeakerPreset = preset.id == OutputRoutePresetResolver.PRESET_SPEAKER ||
                preset.id == OutputRoutePresetResolver.PRESET_HOME_THEATER ||
                preset.id == OutputRoutePresetResolver.PRESET_PARTY_SPEAKER ||
                preset.id == OutputRoutePresetResolver.PRESET_SMALL_SPEAKER
            val resolvedAutoEq = when {
                newOutput.profile == OutputDeviceProfile.SPEAKER -> null
                savedMemory != null -> savedMemory.autoEqProfileId
                isSpeakerPreset -> null
                else -> null
            }

            baseAfterBtRevert.copy(
                activePresetId = preset.id,
                isModifiedFromPreset = false,
                bands = preset.bands.map { it.clamped() },
                preampDb = preset.preampDb,
                autoPreamp = preset.autoPreamp,
                bassBoostPercent = preset.bassBoostPercent,
                virtualizerPercent = preset.virtualizerPercent,
                autoEqProfileId = resolvedAutoEq,
                binaural3dEnabled = savedMemory?.binaural3dEnabled ?: preset.binaural3dEnabled,
                binauralRoomSizePercent = savedMemory?.binauralRoomSizePercent ?: preset.binauralRoomSizePercent,
                binauralSurroundIntensityPercent = savedMemory?.binauralSurroundIntensityPercent ?: preset.binauralSurroundIntensityPercent,
                subBassPunchPercent = savedMemory?.subBassPunchPercent ?: preset.subBassPunchPercent,
                fidelityEnhancerPercent = savedMemory?.fidelityEnhancerPercent ?: preset.fidelityEnhancerPercent,
                nightModeEnabled = savedMemory?.nightModeEnabled ?: preset.nightModeEnabled,
                mbcEnabled = preset.mbcEnabled,
                volumeBoostDb = preset.volumeBoostDb,
                speakerHighPassHz = preset.highPassHz,
                limiterEnabled = preset.limiterEnabled,
                stageMode = preset.stageMode
            )
        }
    }

    private fun applyBluetoothBindingInternal(
        current: PersistedDspConfig,
        binding: BluetoothDeviceBinding
    ): PersistedDspConfig {
        val targetPreset = binding.presetId?.let { findPreset(it, current.customPresets) }
        val resolvedAutoEq = binding.autoEqProfileId?.let { AutoEqDatabase.profileForId(it)?.id }
            ?: current.autoEqProfileId
        val boundKey = binding.address.ifBlank { "NAME:${binding.deviceName.lowercase()}" }
        val prevPresetId = if (current.activeBoundBluetoothKey == null) current.activePresetId else current.preBluetoothPresetId
        val prevAutoEqId = if (current.activeBoundBluetoothKey == null) current.autoEqProfileId else current.preBluetoothAutoEqId

        return if (targetPreset != null) {
            current.copy(
                activePresetId = targetPreset.id,
                isModifiedFromPreset = false,
                autoGenrePresetMode = false,
                aiAdaptivePresetMode = false,
                bands = targetPreset.bands.map { it.clamped() },
                preampDb = targetPreset.preampDb,
                autoPreamp = targetPreset.autoPreamp,
                bassBoostPercent = targetPreset.bassBoostPercent,
                virtualizerPercent = targetPreset.virtualizerPercent,
                binaural3dEnabled = targetPreset.binaural3dEnabled,
                binauralRoomSizePercent = targetPreset.binauralRoomSizePercent,
                binauralSurroundIntensityPercent = targetPreset.binauralSurroundIntensityPercent,
                subBassPunchPercent = targetPreset.subBassPunchPercent,
                fidelityEnhancerPercent = targetPreset.fidelityEnhancerPercent,
                nightModeEnabled = targetPreset.nightModeEnabled,
                mbcEnabled = targetPreset.mbcEnabled,
                volumeBoostDb = targetPreset.volumeBoostDb,
                speakerHighPassHz = targetPreset.highPassHz,
                limiterEnabled = targetPreset.limiterEnabled,
                stageMode = targetPreset.stageMode,
                autoEqProfileId = resolvedAutoEq,
                activeBoundBluetoothKey = boundKey,
                preBluetoothPresetId = prevPresetId,
                preBluetoothAutoEqId = prevAutoEqId
            )
        } else {
            current.copy(
                autoEqProfileId = resolvedAutoEq,
                activeBoundBluetoothKey = boundKey,
                preBluetoothPresetId = prevPresetId,
                preBluetoothAutoEqId = prevAutoEqId
            )
        }
    }

    private fun revertBluetoothBindingInternal(current: PersistedDspConfig): PersistedDspConfig {
        if (current.activeBoundBluetoothKey == null) return current
        val restorePresetId = current.preBluetoothPresetId ?: "harman_over_ear_2018"
        val preset = findPreset(restorePresetId, current.customPresets)
            ?: BuiltInPresets.findById("harman_over_ear_2018")
        val restoredAutoEq = AutoEqDatabase.profileForId(current.preBluetoothAutoEqId)?.id

        return if (preset != null) {
            current.copy(
                activePresetId = preset.id,
                isModifiedFromPreset = false,
                bands = preset.bands.map { it.clamped() },
                preampDb = preset.preampDb,
                autoPreamp = preset.autoPreamp,
                bassBoostPercent = preset.bassBoostPercent,
                virtualizerPercent = preset.virtualizerPercent,
                binaural3dEnabled = preset.binaural3dEnabled,
                binauralRoomSizePercent = preset.binauralRoomSizePercent,
                binauralSurroundIntensityPercent = preset.binauralSurroundIntensityPercent,
                subBassPunchPercent = preset.subBassPunchPercent,
                fidelityEnhancerPercent = preset.fidelityEnhancerPercent,
                nightModeEnabled = preset.nightModeEnabled,
                mbcEnabled = preset.mbcEnabled,
                volumeBoostDb = preset.volumeBoostDb,
                speakerHighPassHz = preset.highPassHz,
                limiterEnabled = preset.limiterEnabled,
                stageMode = preset.stageMode,
                autoEqProfileId = restoredAutoEq,
                activeBoundBluetoothKey = null,
                preBluetoothPresetId = null,
                preBluetoothAutoEqId = null
            )
        } else {
            current.copy(
                autoEqProfileId = restoredAutoEq,
                activeBoundBluetoothKey = null,
                preBluetoothPresetId = null,
                preBluetoothAutoEqId = null
            )
        }
    }

    suspend fun setVolumeBoostDb(db: Float) {
        val clamped = db.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB)
        updateConfig { it.copy(volumeBoostDb = clamped) }
    }

    suspend fun setSmartIdleAutoOff(enabled: Boolean, timeoutMinutes: Int) {
        updateConfig {
            it.copy(
                smartIdleAutoOffEnabled = enabled,
                smartIdleTimeoutMinutes = timeoutMinutes.coerceIn(0, 120)
            )
        }
    }

    suspend fun setBluetoothAutoPresetEnabled(enabled: Boolean) {
        updateConfig { it.copy(bluetoothAutoPresetEnabled = enabled) }
    }

    suspend fun upsertBluetoothBinding(binding: BluetoothDeviceBinding) {
        updateConfig { current ->
            val cleanAddr = binding.address.trim()
            val cleanName = binding.deviceName.trim()
            val filtered = current.bluetoothBindings.filterNot { existing ->
                (cleanAddr.isNotBlank() && existing.address.equals(cleanAddr, ignoreCase = true)) ||
                    (cleanAddr.isBlank() && existing.deviceName.equals(cleanName, ignoreCase = true))
            }
            current.copy(bluetoothBindings = filtered + binding.copy(address = cleanAddr, deviceName = cleanName))
        }
    }

    suspend fun removeBluetoothBinding(addressOrNameKey: String) {
        updateConfig { current ->
            val filtered = current.bluetoothBindings.filterNot {
                it.address.equals(addressOrNameKey, ignoreCase = true) ||
                    "NAME:${it.deviceName.lowercase()}" == addressOrNameKey.lowercase() ||
                    it.deviceName.equals(addressOrNameKey, ignoreCase = true)
            }
            val clearedActive = if (current.activeBoundBluetoothKey?.equals(addressOrNameKey, ignoreCase = true) == true) {
                revertBluetoothBindingInternal(current)
            } else {
                current
            }
            clearedActive.copy(bluetoothBindings = filtered)
        }
    }

    suspend fun applyBluetoothAutoBinding(binding: BluetoothDeviceBinding) {
        updateConfig { current ->
            if (!current.bluetoothAutoPresetEnabled || !current.dspEnabled) return@updateConfig current
            applyBluetoothBindingInternal(current, binding)
        }
    }

    suspend fun revertBluetoothAutoBinding() {
        updateConfig { current ->
            revertBluetoothBindingInternal(current)
        }
    }

    suspend fun setPerAppEqEnabled(enabled: Boolean) {
        updateConfig { it.copy(perAppEqEnabled = enabled) }
    }

    suspend fun upsertPerAppProfile(profile: AppEqProfile) {
        updateConfig { current ->
            val filtered = current.perAppProfiles.filterNot {
                it.packageName.equals(profile.packageName, ignoreCase = true)
            }
            current.copy(perAppProfiles = filtered + profile)
        }
    }

    suspend fun removePerAppProfile(packageName: String) {
        updateConfig { current ->
            current.copy(
                perAppProfiles = current.perAppProfiles.filterNot {
                    it.packageName.equals(packageName, ignoreCase = true)
                }
            )
        }
    }

    suspend fun updateBand(
        index: Int,
        gainDb: Float? = null,
        qFactor: Float? = null,
        frequencyHz: Float? = null
    ) {
        updateConfig { current ->
            val updatedBands = current.bands.mapIndexed { i, band ->
                if (i == index) {
                    band.copy(
                        frequencyHz = frequencyHz ?: band.frequencyHz,
                        gainDb = gainDb ?: band.gainDb,
                        qFactor = qFactor ?: band.qFactor
                    ).clamped()
                } else {
                    band
                }
            }
            current.copy(
                bands = updatedBands,
                // Keep Smart Auto / AI Adaptive ON during manual band tweaks so Adaptive Learning
                // can learn user taste in real time via EMA.
                autoGenrePresetMode = current.autoGenrePresetMode,
                aiAdaptivePresetMode = current.aiAdaptivePresetMode,
                isModifiedFromPreset = true
            )
        }
    }

    suspend fun resetBandsFlat() {
        updateConfig { current ->
            current.copy(
                bands = PersistedDspConfig.defaultFlatBands(),
                autoGenrePresetMode = false,
                aiAdaptivePresetMode = false,
                isModifiedFromPreset = true
            )
        }
    }

    suspend fun saveCustomPreset(
        name: String,
        subtitle: String = "User tuned custom 10-band DSP profile",
        pinAsFavorite: Boolean = true,
        currentOutput: ConnectedAudioOutput?
    ): EqPreset {
        val newId = "custom_" + UUID.randomUUID().toString().take(8)
        var createdPreset: EqPreset? = null
        updateConfig { current ->
            val cleanSub = subtitle.trim().ifEmpty {
                String.format(
                    java.util.Locale.US,
                    "Custom 10-band EQ • Bass %.0f%% • Virt %.0f%% • Preamp %+.1f dB",
                    current.bassBoostPercent,
                    current.virtualizerPercent,
                    current.preampDb
                )
            }
            val preset = EqPreset(
                id = newId,
                name = name.trim().ifEmpty { "Custom Preset" },
                subtitle = cleanSub,
                category = "Custom",
                isBuiltIn = false,
                bands = current.bands.map { it.clamped() },
                preampDb = current.preampDb,
                autoPreamp = current.autoPreamp,
                bassBoostPercent = current.bassBoostPercent,
                virtualizerPercent = current.virtualizerPercent,
                orbit3dEnabled = current.orbit3dEnabled,
                orbit3dSpeedHz = current.orbit3dSpeedHz,
                orbit3dDepthPercent = current.orbit3dDepthPercent,
                stereoBalance = current.stereoBalance,
                binaural3dEnabled = current.binaural3dEnabled,
                binauralRoomSizePercent = current.binauralRoomSizePercent,
                binauralSurroundIntensityPercent = current.binauralSurroundIntensityPercent,
                subBassPunchPercent = current.subBassPunchPercent,
                fidelityEnhancerPercent = current.fidelityEnhancerPercent,
                nightModeEnabled = current.nightModeEnabled,
                mbcEnabled = current.mbcEnabled,
                volumeBoostDb = current.volumeBoostDb,
                highPassHz = current.speakerHighPassHz,
                limiterEnabled = current.limiterEnabled,
                stageMode = current.stageMode
            )
            createdPreset = preset
            val updatedFavs = if (pinAsFavorite) {
                (listOf(preset.id) + current.favoritePresetIds).distinct()
            } else {
                current.favoritePresetIds
            }
            val next = current.copy(
                activePresetId = preset.id,
                isModifiedFromPreset = false,
                customPresets = current.customPresets + preset,
                favoritePresetIds = updatedFavs
            )
            withSavedDeviceMemory(next, currentOutput)
        }
        return createdPreset!!
    }

    suspend fun updateCustomPreset(
        presetId: String,
        newName: String,
        newSubtitle: String,
        overwriteWithCurrentDspState: Boolean,
        pinAsFavorite: Boolean,
        editedPreampDb: Float? = null,
        editedBassBoostPercent: Float? = null,
        editedVirtualizerPercent: Float? = null,
        currentOutput: ConnectedAudioOutput?
    ) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return
        updateConfig { current ->
            var updatedTarget: EqPreset? = null
            val nextCustomList = current.customPresets.map { existing ->
                if (existing.id != presetId || existing.isBuiltIn) {
                    existing
                } else {
                    val base = if (overwriteWithCurrentDspState) {
                        existing.copy(
                            bands = current.bands.map { it.clamped() },
                            preampDb = editedPreampDb ?: current.preampDb,
                            autoPreamp = current.autoPreamp,
                            bassBoostPercent = editedBassBoostPercent ?: current.bassBoostPercent,
                            virtualizerPercent = editedVirtualizerPercent ?: current.virtualizerPercent,
                            orbit3dEnabled = current.orbit3dEnabled,
                            orbit3dSpeedHz = current.orbit3dSpeedHz,
                            orbit3dDepthPercent = current.orbit3dDepthPercent,
                            stereoBalance = current.stereoBalance,
                            binaural3dEnabled = current.binaural3dEnabled,
                            binauralRoomSizePercent = current.binauralRoomSizePercent,
                            binauralSurroundIntensityPercent = current.binauralSurroundIntensityPercent,
                            subBassPunchPercent = current.subBassPunchPercent,
                            fidelityEnhancerPercent = current.fidelityEnhancerPercent,
                            nightModeEnabled = current.nightModeEnabled,
                            mbcEnabled = current.mbcEnabled,
                            volumeBoostDb = current.volumeBoostDb,
                            highPassHz = current.speakerHighPassHz,
                            limiterEnabled = current.limiterEnabled,
                            stageMode = current.stageMode
                        )
                    } else {
                        existing.copy(
                            preampDb = (editedPreampDb ?: existing.preampDb).coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
                            bassBoostPercent = (editedBassBoostPercent ?: existing.bassBoostPercent).coerceIn(0f, 100f),
                            virtualizerPercent = (editedVirtualizerPercent ?: existing.virtualizerPercent).coerceIn(0f, 100f)
                        )
                    }
                    base.copy(
                        name = cleanName,
                        subtitle = newSubtitle.trim().ifBlank { existing.subtitle }
                    ).also { updatedTarget = it }
                }
            }
            val updatedFavs = if (pinAsFavorite) {
                if (presetId in current.favoritePresetIds) current.favoritePresetIds else current.favoritePresetIds + presetId
            } else {
                current.favoritePresetIds.filterNot { it == presetId }
            }
            val tgt = updatedTarget
            val next = if (tgt != null && current.activePresetId == presetId) {
                current.copy(
                    customPresets = nextCustomList,
                    favoritePresetIds = updatedFavs,
                    isModifiedFromPreset = false,
                    bands = tgt.bands,
                    preampDb = tgt.preampDb,
                    autoPreamp = tgt.autoPreamp,
                    bassBoostPercent = tgt.bassBoostPercent,
                    virtualizerPercent = tgt.virtualizerPercent,
                    mbcEnabled = tgt.mbcEnabled,
                    volumeBoostDb = tgt.volumeBoostDb,
                    speakerHighPassHz = tgt.highPassHz
                )
            } else {
                current.copy(
                    customPresets = nextCustomList,
                    favoritePresetIds = updatedFavs
                )
            }
            withSavedDeviceMemory(next, currentOutput)
        }
    }

    suspend fun addImportedPreset(preset: EqPreset, currentOutput: ConnectedAudioOutput?) {
        val clean = PresetShareHelper.sanitizeImportedPreset(preset, preset.name)
        updateConfig { current ->
            val next = current.copy(
                dspEnabled = true,
                activePresetId = clean.id,
                isModifiedFromPreset = false,
                bands = clean.bands.map { it.clamped() },
                preampDb = clean.preampDb,
                autoPreamp = clean.autoPreamp,
                bassBoostPercent = clean.bassBoostPercent,
                virtualizerPercent = clean.virtualizerPercent,
                orbit3dEnabled = clean.orbit3dEnabled,
                orbit3dSpeedHz = clean.orbit3dSpeedHz,
                orbit3dDepthPercent = clean.orbit3dDepthPercent,
                stereoBalance = clean.stereoBalance,
                binaural3dEnabled = clean.binaural3dEnabled,
                binauralRoomSizePercent = clean.binauralRoomSizePercent,
                binauralSurroundIntensityPercent = clean.binauralSurroundIntensityPercent,
                subBassPunchPercent = clean.subBassPunchPercent,
                fidelityEnhancerPercent = clean.fidelityEnhancerPercent,
                nightModeEnabled = clean.nightModeEnabled,
                mbcEnabled = clean.mbcEnabled,
                volumeBoostDb = clean.volumeBoostDb,
                speakerHighPassHz = clean.highPassHz,
                limiterEnabled = clean.limiterEnabled,
                stageMode = clean.stageMode,
                customPresets = current.customPresets + clean
            )
            withSavedDeviceMemory(next, currentOutput)
        }
    }

    suspend fun renameCustomPreset(presetId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        updateConfig { current ->
            current.copy(
                customPresets = current.customPresets.map { p ->
                    if (p.id == presetId && !p.isBuiltIn) p.copy(name = trimmed) else p
                }
            )
        }
    }

    suspend fun duplicatePreset(sourcePresetId: String, currentOutput: ConnectedAudioOutput?) {
        updateConfig { current ->
            val source = findPreset(sourcePresetId, current.customPresets) ?: return@updateConfig current
            val copyPreset = source.copy(
                id = "custom_" + UUID.randomUUID().toString().take(8),
                name = "${source.name} (Copy)",
                category = "Custom",
                isBuiltIn = false
            )
            val next = current.copy(
                activePresetId = copyPreset.id,
                isModifiedFromPreset = false,
                customPresets = current.customPresets + copyPreset
            )
            withSavedDeviceMemory(next, currentOutput)
        }
    }

    suspend fun deleteCustomPreset(presetId: String) {
        updateConfig { current ->
            val remaining = current.customPresets.filterNot { it.id == presetId }
            val fallbackId = if (current.activePresetId == presetId) "harman_over_ear_2018" else current.activePresetId
            val fallbackPreset = findPreset(fallbackId, remaining) ?: BuiltInPresets.ALL.first()
            val cleanedDeviceMap = current.devicePresetMap.mapValues { (k, v) ->
                if (v == presetId) OutputDeviceProfile.fromKey(k).defaultPresetId else v
            }
            val cleanedDeviceMemory = current.deviceProfileMemory.mapValues { (_, mem) ->
                if (mem.presetId == presetId) mem.copy(presetId = fallbackPreset.id) else mem
            }
            val cleanedBtBindings = current.bluetoothBindings.map { b ->
                if (b.presetId == presetId) b.copy(presetId = fallbackPreset.id) else b
            }
            val cleanedPerApp = current.perAppProfiles.map { p ->
                if (p.presetId == presetId) p.copy(presetId = fallbackPreset.id) else p
            }
            current.copy(
                activePresetId = fallbackPreset.id,
                isModifiedFromPreset = false,
                bands = if (current.activePresetId == presetId) fallbackPreset.bands else current.bands,
                preampDb = if (current.activePresetId == presetId) fallbackPreset.preampDb else current.preampDb,
                bassBoostPercent = if (current.activePresetId == presetId) fallbackPreset.bassBoostPercent else current.bassBoostPercent,
                virtualizerPercent = if (current.activePresetId == presetId) fallbackPreset.virtualizerPercent else current.virtualizerPercent,
                customPresets = remaining,
                favoritePresetIds = current.favoritePresetIds.filterNot { it == presetId },
                bluetoothBindings = cleanedBtBindings,
                perAppProfiles = cleanedPerApp,
                devicePresetMap = cleanedDeviceMap,
                deviceProfileMemory = cleanedDeviceMemory
            )
        }
    }

    fun exportBackupJson(): String {
        val current = configFlow.value
        val payload = EquiliserBackupPayload(
            version = 7,
            exportedAtEpochMs = System.currentTimeMillis(),
            activePresetId = current.activePresetId,
            autoDeviceSwitch = current.autoDeviceSwitch,
            devicePresetMap = current.devicePresetMap,
            deviceProfileMemory = current.deviceProfileMemory,
            favoritePresetIds = current.favoritePresetIds,
            customPresets = current.customPresets,
            bluetoothBindings = current.bluetoothBindings,
            perAppProfiles = current.perAppProfiles,
            currentConfig = current
        )
        return prettyGson.toJson(payload)
    }

    @Suppress("SENSELESS_COMPARISON")
    suspend fun importBackupJson(rawJson: String): Result<BackupRestoreSummary> {
        return runCatching {
            val parsed = gson.fromJson(rawJson, EquiliserBackupPayload::class.java)
                ?: throw IllegalArgumentException("Invalid JSON backup file")
            val rawPresets = parsed.customPresets ?: parsed.currentConfig?.customPresets ?: emptyList()
            val incomingPresets = rawPresets.map { p ->
                p.copy(
                    id = p.id?.takeIf { it.isNotBlank() } ?: ("custom_" + UUID.randomUUID().toString().take(8)),
                    name = (p.name ?: "Custom Preset").trim().ifEmpty { "Custom Preset" },
                    subtitle = (p.subtitle ?: "Restored custom preset").trim(),
                    category = "Custom",
                    isBuiltIn = false,
                    bands = if (p.bands != null && p.bands.size == 10) {
                        p.bands.mapIndexed { idx, b -> b.copy(index = idx).clamped() }
                    } else {
                        PersistedDspConfig.defaultFlatBands()
                    },
                    stageMode = p.stageMode ?: EqStageMode.DUAL_PRE_POST
                )
            }
            val incomingBt = ((parsed.bluetoothBindings ?: emptyList()) +
                (parsed.currentConfig?.bluetoothBindings ?: emptyList()))
                .filter { it.address.isNotBlank() || it.deviceName.isNotBlank() }
                .distinctBy { "${it.address.lowercase()}|${it.deviceName.lowercase()}" }

            val incomingPerApp = ((parsed.perAppProfiles ?: emptyList()) +
                (parsed.currentConfig?.perAppProfiles ?: emptyList()))
                .filter { it.packageName.isNotBlank() }
                .distinctBy { it.packageName.lowercase() }

            val incomingFavs = ((parsed.favoritePresetIds ?: emptyList()) +
                (parsed.currentConfig?.favoritePresetIds ?: emptyList()))
                .distinct()

            updateConfig { current ->
                val mergedPresetsMap = LinkedHashMap<String, EqPreset>()
                current.customPresets.forEach { mergedPresetsMap[it.id] = it }
                incomingPresets.forEach { mergedPresetsMap[it.id] = it }

                val mergedBtMap = LinkedHashMap<String, BluetoothDeviceBinding>()
                current.bluetoothBindings.forEach { b ->
                    val key = if (b.address.isNotBlank()) "ADDR:${b.address.lowercase()}" else "NAME:${b.deviceName.lowercase()}"
                    mergedBtMap[key] = b
                }
                incomingBt.forEach { b ->
                    val key = if (b.address.isNotBlank()) "ADDR:${b.address.lowercase()}" else "NAME:${b.deviceName.lowercase()}"
                    mergedBtMap[key] = b
                }

                val mergedAppMap = LinkedHashMap<String, AppEqProfile>()
                current.perAppProfiles.forEach { p -> mergedAppMap[p.packageName.lowercase()] = p }
                incomingPerApp.forEach { p -> mergedAppMap[p.packageName.lowercase()] = p }

                val base = if (parsed.currentConfig != null) sanitizeConfig(parsed.currentConfig) else current
                val mergedFavs = (incomingFavs + current.favoritePresetIds).distinct()

                sanitizeConfig(
                    base.copy(
                        customPresets = mergedPresetsMap.values.toList(),
                        bluetoothBindings = mergedBtMap.values.toList(),
                        bluetoothAutoPresetEnabled = base.bluetoothAutoPresetEnabled || mergedBtMap.isNotEmpty(),
                        perAppProfiles = mergedAppMap.values.toList(),
                        perAppEqEnabled = base.perAppEqEnabled || mergedAppMap.isNotEmpty(),
                        favoritePresetIds = mergedFavs,
                        devicePresetMap = current.devicePresetMap + (parsed.devicePresetMap ?: emptyMap()),
                        deviceProfileMemory = current.deviceProfileMemory + (parsed.deviceProfileMemory ?: emptyMap()),
                        autoDeviceSwitch = parsed.autoDeviceSwitch
                    )
                )
            }
            BackupRestoreSummary(
                customPresetsCount = incomingPresets.size,
                bluetoothBindingsCount = incomingBt.size,
                perAppRulesCount = incomingPerApp.size
            )
        }
    }
}
