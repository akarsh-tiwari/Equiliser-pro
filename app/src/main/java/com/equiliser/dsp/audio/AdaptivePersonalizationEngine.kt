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
import kotlin.math.min

private val Context.personalizationDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "equiliser_adaptive_personalization",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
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
        private const val MAX_APP_PROFILES = 32
        private const val MAX_DEVICE_PROFILES = 16
        private const val SAVE_DEBOUNCE_MS = 1_200L

        private val KEY_STATE_JSON = stringPreferencesKey("personalization_state_v1")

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
    private var pendingSaveJob: Job? = null

    private val _learnedCountFlow = MutableStateFlow(0)
    val learnedCountFlow: StateFlow<Int> = _learnedCountFlow.asStateFlow()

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

    fun getSnapshot(): PersistedPersonalizationState = currentState

    fun flushAsync() {
        pendingSaveJob?.cancel()
        pendingSaveJob = null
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
        fun cleanMap(src: Map<String?, LearnedEqTasteProfile?>?): Map<String, LearnedEqTasteProfile> {
            val out = LinkedHashMap<String, LearnedEqTasteProfile>()
            for ((k, v) in src.orEmpty()) {
                if (k.isNullOrBlank() || v == null) continue
                val rawBands = (v.bandOffsetsDb as List<Float?>?).orEmpty()
                val safeBands = List(10) { idx ->
                    val b = rawBands.getOrNull(idx) ?: 0f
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
            deviceProfiles = cleanMap(raw.deviceProfiles as Map<String?, LearnedEqTasteProfile?>?),
            appProfiles = cleanMap(raw.appProfiles as Map<String?, LearnedEqTasteProfile?>?),
            categoryProfiles = cleanMap(raw.categoryProfiles as Map<String?, LearnedEqTasteProfile?>?),
            timeProfiles = cleanMap(raw.timeProfiles as Map<String?, LearnedEqTasteProfile?>?)
        )
    }
}
