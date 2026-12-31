package com.equiliser.dsp.audio.mic

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import java.io.File

/**
 * Multi-state Human Speech VAD classification for Live Mic gating, AGC freeze, and music coexistence.
 */
enum class LiveMicVadState(val label: String) {
    SILENCE("Silence"),
    AMBIENT_NOISE("Ambient Noise"),
    SPEAKER_BLEED("Speaker Bleed"),
    SPEECH_ONSET("Speech Onset"),
    CONFIRMED_SPEECH("Human Speech"),
    HANGOVER("Speech Hold")
}

/**
 * User-selectable Human Speech VAD sensitivity presets controlling SNR margin above adaptive floor.
 */
enum class LiveMicVadSensitivity(
    val title: String,
    val subtitle: String,
    val snrMarginDb: Float
) {
    STRICT(
        title = "Strict (Noisy Room)",
        subtitle = "+14 dB SNR margin • maximum rejection of fans & crowd",
        snrMarginDb = 14.0f
    ),
    BALANCED(
        title = "Balanced (Default)",
        subtitle = "+12 dB SNR margin • accurate speech vs ambient separation",
        snrMarginDb = 12.0f
    ),
    SENSITIVE(
        title = "Sensitive (Whisper / Far)",
        subtitle = "+10 dB SNR margin • captures softer distant vocals",
        snrMarginDb = 10.0f
    )
}

/**
 * Real-time telemetry snapshot emitted by Live Mic DSP & Self-Learning AI for UI and Part 2 Console.
 */
data class LiveMicAiTelemetrySnapshot(
    val vadState: LiveMicVadState = LiveMicVadState.SILENCE,
    val isHumanSpeech: Boolean = false,
    val activeNotchCount: Int = 0,
    val aecDelayMs: Float = 0f,
    val agcBoostDb: Float = 0f,
    val learningConfidencePct: Int = 0,
    val learnedDeviceLabel: String = "Default Output",
    val runawayGuardActive: Boolean = false,
    val erleDb: Float = 0f,
    val noiseFloorDb: Float = -68f,
    val vadConfidence: Float = 0f
)

/**
 * Zero-allocation post-DSP stereo audio frame tap hook reserved for Part 2 Studio Background Recorder.
 * Implementations MUST be non-blocking and lock-free because this runs on the audio playback thread.
 */
fun interface LiveMicPostDspFrameTap {
    fun onPostDspStereoFrame(interleavedStereo: FloatArray, frameCount: Int, sampleRateHz: Int)
}

/**
 * Persisted per-output-device acoustic & vocal profile learned continuously by the Live Mic AI.
 * Strictly local on-device storage; all values are sanitized & clamped within safe acoustic bounds.
 */
data class LiveMicLearnedDeviceProfile(
    val deviceKey: String = "default_output",
    val deviceLabel: String = "Default Output",
    val knownFeedbackFreqsHz: List<Float> = emptyList(),
    val measuredEchoDelayMs: Float = 0f,
    val ambientNoiseFloorDb: Float = -62f,
    val ambientSpectralTilt: Float = 0f,
    val voiceFundamentalHz: Float = 155f,
    val voiceFormantCentroidHz: Float = 1_650f,
    val voiceDynamicRangeDb: Float = 18f,
    val learnedMudTrimDb: Float = -2.5f,
    val learnedPresenceBoostDb: Float = 3.2f,
    val learnedAgcTargetOffsetDb: Float = 0f,
    val falseTriggerMarginOffsetDb: Float = 0f,
    val highConfidenceFrameCount: Int = 0,
    val learningConfidencePct: Int = 0,
    val updatedAtEpochMs: Long = 0L
) {
    fun sanitized(): LiveMicLearnedDeviceProfile = copy(
        deviceKey = deviceKey.trim().ifBlank { "default_output" }.take(96),
        deviceLabel = deviceLabel.trim().ifBlank { "Default Output" }.take(64),
        knownFeedbackFreqsHz = knownFeedbackFreqsHz
            .filter { it.isFinite() && it in 200f..9_600f }
            .take(LiveMicFeedbackNotchBank.STICKY_SLOTS),
        measuredEchoDelayMs = if (measuredEchoDelayMs.isFinite() && measuredEchoDelayMs > 0f) {
            measuredEchoDelayMs.coerceIn(15f, 450f)
        } else {
            0f
        },
        ambientNoiseFloorDb = ambientNoiseFloorDb.takeIf { it.isFinite() }?.coerceIn(-78f, -26f) ?: -62f,
        ambientSpectralTilt = ambientSpectralTilt.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f,
        voiceFundamentalHz = voiceFundamentalHz.takeIf { it.isFinite() }?.coerceIn(85f, 340f) ?: 155f,
        voiceFormantCentroidHz = voiceFormantCentroidHz.takeIf { it.isFinite() }?.coerceIn(850f, 3_600f) ?: 1_650f,
        voiceDynamicRangeDb = voiceDynamicRangeDb.takeIf { it.isFinite() }?.coerceIn(6f, 36f) ?: 18f,
        learnedMudTrimDb = learnedMudTrimDb.takeIf { it.isFinite() }?.coerceIn(-4.0f, 0.0f) ?: -2.5f,
        learnedPresenceBoostDb = learnedPresenceBoostDb.takeIf { it.isFinite() }?.coerceIn(0.0f, 4.5f) ?: 3.2f,
        learnedAgcTargetOffsetDb = learnedAgcTargetOffsetDb.takeIf { it.isFinite() }?.coerceIn(-2.5f, 2.5f) ?: 0f,
        falseTriggerMarginOffsetDb = falseTriggerMarginOffsetDb.takeIf { it.isFinite() }?.coerceIn(0f, 6.0f) ?: 0f,
        highConfidenceFrameCount = highConfidenceFrameCount.coerceAtLeast(0),
        learningConfidencePct = learningConfidencePct.coerceIn(0, 100)
    )
}

/**
 * Local atomic JSON repository for per-device Live Mic learned acoustic & vocal profiles.
 * Pass `rootDir = null` in unit tests for pure in-memory storage.
 */
class LiveMicAiProfileStore(
    private val rootDir: File?
) {
    companion object {
        const val PROFILES_FILE_NAME = "live_mic_ai_profiles.json"
        private const val MAX_STORED_DEVICES = 24
    }

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val profiles = LinkedHashMap<String, LiveMicLearnedDeviceProfile>()

    @Synchronized
    fun loadFromDisk() {
        val dir = rootDir ?: return
        val file = File(dir, PROFILES_FILE_NAME)
        if (!file.exists()) return
        runCatching {
            val type = object : TypeToken<Map<String, LiveMicLearnedDeviceProfile>>() {}.type
            val loaded: Map<String, LiveMicLearnedDeviceProfile>? = gson.fromJson(file.readText(), type)
            profiles.clear()
            loaded?.forEach { (key, value) ->
                val clean = value.copy(deviceKey = key).sanitized()
                profiles[clean.deviceKey] = clean
            }
        }
    }

    @Synchronized
    fun getProfile(deviceKey: String): LiveMicLearnedDeviceProfile? {
        val cleanKey = deviceKey.trim().ifBlank { "default_output" }
        return profiles[cleanKey]
    }

    @Synchronized
    fun saveProfile(profile: LiveMicLearnedDeviceProfile) {
        val clean = profile.sanitized()
        profiles[clean.deviceKey] = clean
        if (profiles.size > MAX_STORED_DEVICES) {
            val oldestKey = profiles.values.minByOrNull { it.updatedAtEpochMs }?.deviceKey
            if (oldestKey != null && oldestKey != clean.deviceKey) {
                profiles.remove(oldestKey)
            }
        }
        persistToDiskLocked()
    }

    /**
     * Resets learned Live Mic AI memory for a specific [deviceKey], or all devices when null.
     */
    @Synchronized
    fun resetMicAiMemory(deviceKey: String? = null) {
        if (deviceKey.isNullOrBlank()) {
            profiles.clear()
        } else {
            profiles.remove(deviceKey.trim())
        }
        persistToDiskLocked()
    }

    @Synchronized
    fun allProfiles(): List<LiveMicLearnedDeviceProfile> = profiles.values.toList()

    @Synchronized
    fun exportJson(): String = gson.toJson(profiles)

    @Synchronized
    fun importJson(json: String) {
        val type = object : TypeToken<Map<String, LiveMicLearnedDeviceProfile>>() {}.type
        val loaded: Map<String, LiveMicLearnedDeviceProfile>? = gson.fromJson(json, type)
        profiles.clear()
        loaded?.forEach { (key, value) ->
            val clean = value.copy(deviceKey = key).sanitized()
            profiles[clean.deviceKey] = clean
        }
        persistToDiskLocked()
    }

    private fun persistToDiskLocked() {
        val dir = rootDir ?: return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, PROFILES_FILE_NAME)
            val tmp = File(dir, "$PROFILES_FILE_NAME.tmp")
            tmp.writeText(gson.toJson(profiles))
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
