package com.equiliser.dsp.audio

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.equiliser.dsp.model.AudioContentCategory
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.LearnedEqTasteProfile
import com.equiliser.dsp.model.ListeningTimeBucket
import com.equiliser.dsp.model.PersistedPersonalizationState
import com.equiliser.dsp.model.VisualizerFrame
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val Context.personalizationDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "equiliser_adaptive_personalization",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/**
 * Live UI summary of Music AI Adaptive self-learning confidence for the active output device.
 */
data class MusicAiLearningStatus(
    val deviceSignature: String = "",
    val deviceLabel: String = "Active Output",
    val confidencePct: Int = 0,
    val activeProfileCount: Int = 0,
    val isDeviceProfileActive: Boolean = false
)

/**
 * Persistent on-device EMA personalization engine that learns manual user EQ tweaks
 * mapped to foreground media app, output audio device type, detected audio category,
 * and listening time-of-day context.
 */
class AdaptivePersonalizationEngine(context: Context) {

    companion object {
        private const val EMA_ALPHA = 0.28f
        private const val MAX_DELTA_PER_BAND_DB = 6.0f
        private const val MAX_COMBINED_OFFSET_DB = 4.5f
        const val MAX_AI_ADAPTIVE_DELTA_DB = AiProfileIsolationStore.MAX_MUSIC_LEARNED_DELTA_DB
        private const val MAX_APP_PROFILES = 32
        private const val MAX_DEVICE_PROFILES = 16
        private const val SAVE_DEBOUNCE_MS = 1_200L

        private val KEY_STATE_JSON = stringPreferencesKey("personalization_state_v1")

        /**
         * Pure acoustic spectral self-optimization target estimator for Music AI Adaptive:
         * computes gentle bounded corrections (±2.5 dB max) for loudness/Fletcher-Munson contour,
         * 2.5–6 kHz harshness control, sub-bass mud tightness, and vocal intelligibility.
         */
        fun computeAcousticSelfOptimizationDeltas(
            frame: VisualizerFrame,
            volumeRatio01: Float,
            outBandDeltas10: FloatArray
        ): Boolean {
            if (outBandDeltas10.size < 10) return false
            for (i in 0 until 10) outBandDeltas10[i] = 0f
            if (!frame.isAudioActive || frame.isUsingFallbackSynthesis || frame.spectrum.size < 24) {
                return false
            }
            val spec = frame.spectrum
            val subAvg = avgSlice(spec, 0, 4)
            val midBassAvg = avgSlice(spec, 5, 9)
            val vocalAvg = avgSlice(spec, 10, 17)
            val harshAvg = avgSlice(spec, 18, 25)
            val airAvg = avgSlice(spec, 26, spec.lastIndex)
            val totalEnergy = (subAvg + midBassAvg + vocalAvg + harshAvg + airAvg).coerceAtLeast(0.05f)
            val vol = volumeRatio01.coerceIn(0.05f, 1.0f)

            // 1. Volume-dependent Fletcher-Munson equal-loudness contour
            if (vol < 0.42f) {
                val quietness = ((0.42f - vol) / 0.37f).coerceIn(0f, 1f)
                outBandDeltas10[0] += 0.90f * quietness
                outBandDeltas10[1] += 0.70f * quietness
                outBandDeltas10[8] += 0.45f * quietness
                outBandDeltas10[9] += 0.65f * quietness
            } else if (vol > 0.82f) {
                val loudness = ((vol - 0.82f) / 0.18f).coerceIn(0f, 1f)
                outBandDeltas10[0] -= 0.60f * loudness
                outBandDeltas10[7] -= 0.55f * loudness
                outBandDeltas10[8] -= 0.45f * loudness
            }

            // 2. 2.5–6 kHz harshness & sibilance fatigue guard
            val harshRatio = harshAvg / totalEnergy
            if (harshRatio > 0.25f) {
                val excess = ((harshRatio - 0.25f) / 0.16f).coerceIn(0f, 1f)
                outBandDeltas10[6] -= 0.45f * excess
                outBandDeltas10[7] -= 1.05f * excess
                outBandDeltas10[8] -= 0.85f * excess
            }

            // 3. Sub-bass tightness: carve upper-bass mud (125-250 Hz) when mid-bass overwhelms clarity
            val mudRatio = midBassAvg / totalEnergy
            if (mudRatio > 0.28f && subAvg > 0.30f) {
                val mudExcess = ((mudRatio - 0.28f) / 0.18f).coerceIn(0f, 1f)
                outBandDeltas10[2] -= 0.65f * mudExcess
                outBandDeltas10[3] -= 0.95f * mudExcess
                outBandDeltas10[0] += 0.30f * mudExcess
            }

            // 4. Vocal intelligibility preservation when vocals sit recessed under bass/treble
            val vocalRatio = vocalAvg / totalEnergy
            if (vocalRatio < 0.18f && (subAvg + airAvg) > 0.55f) {
                val recess = ((0.18f - vocalRatio) / 0.12f).coerceIn(0f, 1f)
                outBandDeltas10[5] += 0.60f * recess
                outBandDeltas10[6] += 0.75f * recess
            }

            for (i in 0 until 10) {
                outBandDeltas10[i] = outBandDeltas10[i].coerceIn(-2.5f, 2.5f)
            }
            return true
        }

        private fun avgSlice(arr: FloatArray, start: Int, endInclusive: Int): Float {
            if (arr.isEmpty()) return 0f
            val lo = start.coerceIn(0, arr.lastIndex)
            val hi = endInclusive.coerceIn(lo, arr.lastIndex)
            var sum = 0f
            for (i in lo..hi) sum += arr[i].coerceAtLeast(0f)
            return sum / (hi - lo + 1)
        }

        fun updateProfileEma(
            existing: LearnedEqTasteProfile?,
            key: String,
            deltaBands10: FloatArray,
            deltaBass: Float,
            deltaVirt: Float,
            nowMs: Long,
            alpha: Float = EMA_ALPHA
        ): LearnedEqTasteProfile {
            val prevBands = existing?.bandOffsetsDb
            val nextBands = List(10) { idx ->
                val prev = prevBands?.getOrNull(idx)?.takeIf { it.isFinite() } ?: 0f
                val delta = deltaBands10.getOrElse(idx) { 0f }.coerceIn(-MAX_DELTA_PER_BAND_DB, MAX_DELTA_PER_BAND_DB)
                val updated = if (existing == null || existing.sampleCount <= 0) {
                    delta * 0.65f
                } else {
                    prev + alpha * (delta - prev)
                }
                updated.coerceIn(-MAX_DELTA_PER_BAND_DB, MAX_DELTA_PER_BAND_DB)
            }
            val prevBass = existing?.bassBoostDelta?.takeIf { it.isFinite() } ?: 0f
            val prevVirt = existing?.virtualizerDelta?.takeIf { it.isFinite() } ?: 0f
            val safeBassDelta = deltaBass.coerceIn(-30f, 30f)
            val safeVirtDelta = deltaVirt.coerceIn(-30f, 30f)
            val nextBass = if (existing == null || existing.sampleCount <= 0) {
                safeBassDelta * 0.65f
            } else {
                prevBass + alpha * (safeBassDelta - prevBass)
            }
            val nextVirt = if (existing == null || existing.sampleCount <= 0) {
                safeVirtDelta * 0.65f
            } else {
                prevVirt + alpha * (safeVirtDelta - prevVirt)
            }
            return LearnedEqTasteProfile(
                key = key,
                bandOffsetsDb = nextBands,
                bassBoostDelta = nextBass.coerceIn(-25f, 25f),
                virtualizerDelta = nextVirt.coerceIn(-25f, 25f),
                sampleCount = ((existing?.sampleCount ?: 0) + 1).coerceAtMost(500),
                updatedAtMs = nowMs
            )
        }
    }

    private val appContext = context.applicationContext
    private val gson = Gson()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )

    @Volatile
    private var currentState = PersistedPersonalizationState()
    @Volatile
    private var isolationStore: AiProfileIsolationStore? = null
    @Volatile
    private var lastActiveOutput: ConnectedAudioOutput = ConnectedAudioOutput()
    private var pendingSaveJob: Job? = null
    private val spectralScratch10 = FloatArray(10)
    private val storeOffsetsScratch10 = FloatArray(10)
    private val legacyOffsetsScratch10 = FloatArray(10)

    private val _learnedCountFlow = MutableStateFlow(0)
    val learnedCountFlow: StateFlow<Int> = _learnedCountFlow.asStateFlow()

    private val _learningStatusFlow = MutableStateFlow(MusicAiLearningStatus())
    val learningStatusFlow: StateFlow<MusicAiLearningStatus> = _learningStatusFlow.asStateFlow()

    fun attachIsolationStore(store: AiProfileIsolationStore) {
        isolationStore = store
        refreshLearningStatus(lastActiveOutput)
    }

    init {
        scope.launch {
            val loaded = runCatching {
                val prefs = appContext.personalizationDataStore.data
                    .catch { emit(emptyPreferences()) }
                    .first()
                val raw = prefs[KEY_STATE_JSON]
                if (raw.isNullOrBlank()) {
                    PersistedPersonalizationState()
                } else {
                    sanitize(gson.fromJson(raw, PersistedPersonalizationState::class.java))
                }
            }.getOrDefault(PersistedPersonalizationState())
            currentState = loaded
            _learnedCountFlow.value = totalSamples(loaded)
        }
    }

    fun recordManualTweak(
        currentBands: List<EqBandConfig>,
        referenceBands: List<EqBandConfig>,
        bassBoostPercent: Float,
        referenceBassBoost: Float,
        virtualizerPercent: Float,
        referenceVirtualizer: Float,
        appPackage: String?,
        output: ConnectedAudioOutput,
        category: AudioContentCategory,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    ) {
        if (currentBands.size < 10 || referenceBands.size < 10) return
        val deltaBands = FloatArray(10) { idx ->
            (currentBands[idx].gainDb - referenceBands[idx].gainDb)
                .coerceIn(-MAX_DELTA_PER_BAND_DB, MAX_DELTA_PER_BAND_DB)
        }
        val deltaBass = (bassBoostPercent - referenceBassBoost).coerceIn(-30f, 30f)
        val deltaVirt = (virtualizerPercent - referenceVirtualizer).coerceIn(-30f, 30f)
        val nowMs = System.currentTimeMillis()

        val state = currentState
        val nextDevices = LinkedHashMap(state.deviceProfiles)
        val profileKey = output.profile.key
        nextDevices[profileKey] = updateProfileEma(nextDevices[profileKey], profileKey, deltaBands, deltaBass, deltaVirt, nowMs)
        val specificKey = output.memoryKey()
        if (specificKey != profileKey && output.rawProductName.isNotBlank()) {
            nextDevices[specificKey] = updateProfileEma(nextDevices[specificKey], specificKey, deltaBands, deltaBass, deltaVirt, nowMs)
        }
        trimMapIfNeeded(nextDevices, MAX_DEVICE_PROFILES)

        val nextApps = LinkedHashMap(state.appProfiles)
        val cleanPkg = appPackage?.trim()?.lowercase()?.takeIf {
            it.isNotEmpty() && it != appContext.packageName.lowercase() && it != "com.android.systemui"
        }
        if (cleanPkg != null) {
            nextApps[cleanPkg] = updateProfileEma(nextApps[cleanPkg], cleanPkg, deltaBands, deltaBass, deltaVirt, nowMs)
            trimMapIfNeeded(nextApps, MAX_APP_PROFILES)
        }

        val nextCategories = LinkedHashMap(state.categoryProfiles)
        val catKey = category.name
        nextCategories[catKey] = updateProfileEma(nextCategories[catKey], catKey, deltaBands, deltaBass, deltaVirt, nowMs)

        val nextTimes = LinkedHashMap(state.timeProfiles)
        val timeKey = ListeningTimeBucket.fromHour(hourOfDay).key
        nextTimes[timeKey] = updateProfileEma(nextTimes[timeKey], timeKey, deltaBands, deltaBass, deltaVirt, nowMs)

        val updated = PersistedPersonalizationState(
            version = 1,
            deviceProfiles = nextDevices,
            appProfiles = nextApps,
            categoryProfiles = nextCategories,
            timeProfiles = nextTimes
        )
        currentState = updated
        _learnedCountFlow.value = totalSamples(updated)
        scheduleSave()
    }

    /**
     * Zero-allocation lookup filling [outBandOffsets10] with weighted EMA taste offsets (in dB),
     * returning `Pair(bassBoostDeltaPercent, virtualizerDeltaPercent)`.
     */
    fun resolveTasteOffsets(
        appPackage: String?,
        output: ConnectedAudioOutput,
        category: AudioContentCategory,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
        outBandOffsets10: FloatArray
    ): Pair<Float, Float> {
        for (i in 0 until 10) outBandOffsets10[i] = 0f
        val state = currentState
        val specificDevice = state.deviceProfiles[output.memoryKey()]
        val genericDevice = state.deviceProfiles[output.profile.key]
        val devProfile = specificDevice ?: genericDevice
        val appProfile = appPackage?.trim()?.lowercase()?.let { state.appProfiles[it] }
        val catProfile = state.categoryProfiles[category.name]
        val timeProfile = state.timeProfiles[ListeningTimeBucket.fromHour(hourOfDay).key]

        var weightSum = 0f
        var bassAccum = 0f
        var virtAccum = 0f

        fun accumulate(profile: LearnedEqTasteProfile?, baseWeight: Float) {
            if (profile == null || profile.sampleCount <= 0) return
            val conf = min(1f, profile.sampleCount / 3f)
            val w = baseWeight * conf
            weightSum += w
            for (i in 0 until 10) {
                val v = profile.bandOffsetsDb.getOrNull(i) ?: 0f
                if (v.isFinite()) outBandOffsets10[i] += v * w
            }
            if (profile.bassBoostDelta.isFinite()) bassAccum += profile.bassBoostDelta * w
            if (profile.virtualizerDelta.isFinite()) virtAccum += profile.virtualizerDelta * w
        }

        accumulate(devProfile, 0.40f)
        accumulate(appProfile, 0.25f)
        accumulate(catProfile, 0.25f)
        accumulate(timeProfile, 0.10f)

        if (weightSum <= 0.001f) return 0f to 0f

        val inv = 1f / weightSum
        for (i in 0 until 10) {
            outBandOffsets10[i] = (outBandOffsets10[i] * inv).coerceIn(-MAX_COMBINED_OFFSET_DB, MAX_COMBINED_OFFSET_DB)
        }
        return (bassAccum * inv).coerceIn(-18f, 18f) to (virtAccum * inv).coerceIn(-18f, 18f)
    }

    /**
     * Resolves Music AI Adaptive continuous learned offsets strictly clamped to ±3.5 dB.
     * Strictly returns zeros when [isAiAdaptiveActive] is false so Manual & AutoEQ presets remain pure.
     */
    fun resolveAiAdaptiveOffsets(
        appPackage: String?,
        output: ConnectedAudioOutput,
        category: AudioContentCategory,
        isAiAdaptiveActive: Boolean,
        outBandOffsets10: FloatArray,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    ): Pair<Float, Float> {
        lastActiveOutput = output
        for (i in 0 until min(10, outBandOffsets10.size)) outBandOffsets10[i] = 0f
        if (!isAiAdaptiveActive) return 0f to 0f

        val store = isolationStore
        val devSig = output.memoryKey()
        val (storeBass, storeVirt) = if (store != null) {
            store.resolveLearnedDeviceGenreOffsets(
                deviceSignature = devSig,
                contentClass = category.name,
                outBandOffsets10 = storeOffsetsScratch10,
                aiAdaptiveActive = true
            )
        } else {
            storeOffsetsScratch10.fill(0f)
            0f to 0f
        }
        val (legacyBass, legacyVirt) = resolveTasteOffsets(
            appPackage = appPackage,
            output = output,
            category = category,
            hourOfDay = hourOfDay,
            outBandOffsets10 = legacyOffsetsScratch10
        )

        val hasStore = storeOffsetsScratch10.any { abs(it) > 0.01f }
        val hasLegacy = legacyOffsetsScratch10.any { abs(it) > 0.01f }
        val wStore = if (hasStore) 0.68f else 0f
        val wLegacy = if (hasLegacy) (if (hasStore) 0.32f else 0.70f) else 0f
        val norm = (wStore + wLegacy).coerceAtLeast(1f)

        for (i in 0 until min(10, outBandOffsets10.size)) {
            val blended = (storeOffsetsScratch10[i] * wStore + legacyOffsetsScratch10[i] * wLegacy) / norm
            outBandOffsets10[i] = blended.coerceIn(-MAX_AI_ADAPTIVE_DELTA_DB, MAX_AI_ADAPTIVE_DELTA_DB)
        }
        val outBass = ((storeBass * wStore + legacyBass * wLegacy) / norm).coerceIn(-15f, 15f)
        val outVirt = ((storeVirt * wStore + legacyVirt * wLegacy) / norm).coerceIn(-15f, 15f)
        return outBass to outVirt
    }

    /**
     * Records a user correction made specifically while Music AI Adaptive is active.
     * Strictly no-op when [isAiAdaptiveActive] is false so Manual/AutoEQ sessions remain isolated.
     */
    fun recordAiAdaptiveUserCorrection(
        currentBands: List<EqBandConfig>,
        referenceBands: List<EqBandConfig>,
        bassBoostPercent: Float,
        referenceBassBoost: Float,
        virtualizerPercent: Float,
        referenceVirtualizer: Float,
        output: ConnectedAudioOutput,
        category: AudioContentCategory,
        isAiAdaptiveActive: Boolean,
        wasRapidRevert: Boolean = false
    ) {
        lastActiveOutput = output
        if (!isAiAdaptiveActive || currentBands.size < 10 || referenceBands.size < 10) return
        val deltaBands = FloatArray(10) { idx ->
            (currentBands[idx].gainDb - referenceBands[idx].gainDb)
                .coerceIn(-MAX_AI_ADAPTIVE_DELTA_DB, MAX_AI_ADAPTIVE_DELTA_DB)
        }
        val deltaBass = (bassBoostPercent - referenceBassBoost).coerceIn(-15f, 15f)
        val deltaVirt = (virtualizerPercent - referenceVirtualizer).coerceIn(-15f, 15f)
        val devSig = output.memoryKey()
        isolationStore?.recordMusicDeviceGenreDelta(
            deviceSignature = devSig,
            contentClass = category.name,
            rawBandDeltas10 = deltaBands,
            bassDeltaPercent = deltaBass,
            virtualizerDeltaPercent = deltaVirt,
            alpha = 0.16f,
            aiAdaptiveActive = true,
            persistImmediately = true
        )
        if (wasRapidRevert) {
            isolationStore?.recordDwellStability(
                deviceSignature = devSig,
                contentClass = category.name,
                dwellDeltaSec = 0f,
                wasUserReverted = true,
                aiAdaptiveActive = true
            )
        }
        refreshLearningStatus(output)
    }

    /**
     * Continuous acoustic spectral self-optimization and dwell-stability reinforcement while
     * Music AI Adaptive is active. Runs gently (~2 s cadence) and persists batched updates locally.
     */
    fun recordSpectralSelfOptimization(
        frame: VisualizerFrame,
        output: ConnectedAudioOutput,
        category: AudioContentCategory,
        volumeRatio01: Float,
        dwellDeltaSec: Float,
        isAiAdaptiveActive: Boolean
    ) {
        lastActiveOutput = output
        if (!isAiAdaptiveActive) return
        val store = isolationStore ?: return
        val devSig = output.memoryKey()
        if (computeAcousticSelfOptimizationDeltas(frame, volumeRatio01, spectralScratch10)) {
            store.recordMusicDeviceGenreDelta(
                deviceSignature = devSig,
                contentClass = category.name,
                rawBandDeltas10 = spectralScratch10,
                alpha = 0.045f,
                aiAdaptiveActive = true,
                persistImmediately = false
            )
        }
        if (dwellDeltaSec > 0f) {
            store.recordDwellStability(
                deviceSignature = devSig,
                contentClass = category.name,
                dwellDeltaSec = dwellDeltaSec,
                wasUserReverted = false,
                aiAdaptiveActive = true
            )
        }
        refreshLearningStatus(output)
    }

    fun resolveDeviceHysteresisHoldMs(
        output: ConnectedAudioOutput,
        defaultHoldMs: Long = 1_000L
    ): Long {
        return isolationStore?.getDeviceHysteresisHoldMs(output.memoryKey(), defaultHoldMs) ?: defaultHoldMs
    }

    fun refreshLearningStatus(output: ConnectedAudioOutput = lastActiveOutput) {
        lastActiveOutput = output
        val devSig = output.memoryKey()
        val store = isolationStore
        val storeConf = store?.getDeviceLearningConfidencePct(devSig) ?: 0
        val storeProfiles = store?.listMusicLearnedProfiles(devSig).orEmpty()
        val legacyDevSamples = (currentState.deviceProfiles[devSig]?.sampleCount ?: 0) +
            (currentState.deviceProfiles[output.profile.key]?.sampleCount ?: 0)
        val legacyConf = (min(1f, legacyDevSamples / 10f) * 65f).roundToInt()
        val combinedConf = max(storeConf, legacyConf).coerceIn(0, 100)
        val devLabel = output.rawProductName.ifBlank { output.deviceName }.ifBlank { "Active Output" }
        _learningStatusFlow.value = MusicAiLearningStatus(
            deviceSignature = devSig,
            deviceLabel = devLabel,
            confidencePct = combinedConf,
            activeProfileCount = storeProfiles.size,
            isDeviceProfileActive = combinedConf >= 15 || storeProfiles.isNotEmpty()
        )
    }

    /**
     * 1-tap reset of learned Music AI Adaptive memory for [deviceSignature] (or all devices if null).
     * Never modifies Manual Custom presets or AutoEQ catalog profiles.
     */
    fun resetLearnedMusicAi(deviceSignature: String? = null) {
        val cleanSig = deviceSignature?.trim()?.takeIf { it.isNotEmpty() }
        isolationStore?.resetLearnedMusicAi(cleanSig)
        val state = currentState
        val updated = if (cleanSig == null) {
            PersistedPersonalizationState()
        } else {
            val nextDevices = LinkedHashMap(state.deviceProfiles).apply {
                remove(cleanSig)
            }
            state.copy(deviceProfiles = nextDevices)
        }
        currentState = updated
        _learnedCountFlow.value = totalSamples(updated)
        flushAsync()
        refreshLearningStatus(lastActiveOutput)
    }

    fun getSnapshot(): PersistedPersonalizationState = currentState

    fun flushAsync() {
        pendingSaveJob?.cancel()
        pendingSaveJob = null
        isolationStore?.flushMusicLearnedProfiles()
        val snapshot = currentState
        scope.launch {
            runCatching {
                appContext.personalizationDataStore.edit { prefs ->
                    prefs[KEY_STATE_JSON] = gson.toJson(snapshot)
                }
            }
        }
    }

    private fun scheduleSave() {
        pendingSaveJob?.cancel()
        pendingSaveJob = scope.launch {
            delay(SAVE_DEBOUNCE_MS)
            val snapshot = currentState
            runCatching {
                appContext.personalizationDataStore.edit { prefs ->
                    prefs[KEY_STATE_JSON] = gson.toJson(snapshot)
                }
            }
        }
    }

    private fun trimMapIfNeeded(map: LinkedHashMap<String, LearnedEqTasteProfile>, maxEntries: Int) {
        while (map.size > maxEntries) {
            val oldestKey = map.entries.minByOrNull { it.value.updatedAtMs }?.key ?: break
            map.remove(oldestKey)
        }
    }

    private fun totalSamples(state: PersistedPersonalizationState): Int {
        var sum = 0
        state.deviceProfiles.values.forEach { sum += it.sampleCount }
        state.appProfiles.values.forEach { sum += it.sampleCount }
        state.categoryProfiles.values.forEach { sum += it.sampleCount }
        state.timeProfiles.values.forEach { sum += it.sampleCount }
        return sum
    }

    @Suppress("SENSELESS_COMPARISON")
    private fun sanitize(raw: PersistedPersonalizationState?): PersistedPersonalizationState {
        if (raw == null) return PersistedPersonalizationState()
        fun cleanMap(src: Map<*, *>?): Map<String, LearnedEqTasteProfile> {
            val out = LinkedHashMap<String, LearnedEqTasteProfile>()
            for ((rawKey, rawVal) in src.orEmpty()) {
                val k = rawKey as? String ?: continue
                if (k.isBlank()) continue
                val v = rawVal as? LearnedEqTasteProfile ?: continue
                val rawBands: List<*> = (v.bandOffsetsDb as? List<*>).orEmpty()
                val safeBands = List(10) { idx ->
                    val b = (rawBands.getOrNull(idx) as? Number)?.toFloat() ?: 0f
                    if (b.isFinite()) b.coerceIn(-MAX_DELTA_PER_BAND_DB, MAX_DELTA_PER_BAND_DB) else 0f
                }
                out[k] = v.copy(
                    key = k,
                    bandOffsetsDb = safeBands,
                    bassBoostDelta = if (v.bassBoostDelta.isFinite()) v.bassBoostDelta.coerceIn(-25f, 25f) else 0f,
                    virtualizerDelta = if (v.virtualizerDelta.isFinite()) v.virtualizerDelta.coerceIn(-25f, 25f) else 0f,
                    sampleCount = v.sampleCount.coerceIn(0, 500)
                )
            }
            return out
        }
        return PersistedPersonalizationState(
            version = 1,
            deviceProfiles = cleanMap(raw.deviceProfiles),
            appProfiles = cleanMap(raw.appProfiles),
            categoryProfiles = cleanMap(raw.categoryProfiles),
            timeProfiles = cleanMap(raw.timeProfiles)
        )
    }
}
