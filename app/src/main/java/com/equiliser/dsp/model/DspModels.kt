package com.equiliser.dsp.model

import com.equiliser.dsp.audio.mic.LiveMicVadSensitivity
import com.google.gson.annotations.SerializedName
import kotlin.math.roundToInt

object DspConstants {
    val ISO_FREQUENCIES = floatArrayOf(
        31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
    )

    val ISO_SHORT_LABELS = listOf(
        "31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
    )

    val ISO_FULL_LABELS = listOf(
        "31 Hz", "62 Hz", "125 Hz", "250 Hz", "500 Hz",
        "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz"
    )

    val PRO_PEQ_FREQUENCIES = floatArrayOf(
        25f, 38f, 58f, 88f, 135f, 205f, 315f, 480f,
        740f, 1130f, 1730f, 2650f, 4050f, 6200f, 9500f, 14500f
    )

    val PRO_PEQ_SHORT_LABELS = listOf(
        "25", "38", "58", "88", "135", "205", "315", "480",
        "740", "1.1k", "1.7k", "2.6k", "4k", "6.2k", "9.5k", "14.5k"
    )

    const val MIN_BAND_GAIN_DB = -12.0f
    const val MAX_BAND_GAIN_DB = 12.0f
    const val MIN_Q_FACTOR = 0.5f
    const val MAX_Q_FACTOR = 4.0f
    const val DEFAULT_Q_FACTOR = 1.41f

    const val MIN_PREAMP_DB = -15.0f
    const val MAX_PREAMP_DB = 15.0f

    const val LIMITER_THRESHOLD_DBFS = -0.5f
    const val LIMITER_SOFT_KNEE_START_DBFS = -3.0f
    const val LIMITER_ATTACK_MS = 5.0f
    const val LIMITER_RELEASE_MS = 120.0f
    const val LIMITER_RATIO = 20.0f

    const val PRE_EQ_BAND_COUNT = 32
    const val POST_EQ_BAND_COUNT = 64
    const val MBC_BAND_COUNT = 4

    const val VISUALIZER_BIN_COUNT = 32
    const val VISUALIZER_WAVE_POINTS = 64

    const val MAX_VOLUME_BOOST_DB = 12.0f
    const val SAFE_VOLUME_BOOST_THRESHOLD_DB = 6.0f
    const val DEFAULT_IDLE_TIMEOUT_MINUTES = 15
    val IDLE_TIMEOUT_OPTIONS_MINUTES = listOf(0, 5, 15, 30, 60)
    const val GAIN_RAMP_DURATION_MS = 450L
    const val GAIN_RAMP_STEPS = 30

    const val SLEEP_TIMER_FADE_SECONDS = 15
    const val SLEEP_TIMER_FADE_MS = 15_000L
    val SLEEP_TIMER_PRESET_MINUTES = listOf(15, 30, 60)

    val DEFAULT_FAVORITE_PRESET_IDS = listOf(
        "harman_over_ear_2018",
        "bollywood_hindi_vocals",
        "hip_hop_808_boom",
        "competitive_gaming_fps"
    )
}

enum class QuickTileTapMode(val title: String, val subtitle: String) {
    @SerializedName("CYCLE_FAVORITES_AND_OFF")
    CYCLE_FAVORITES_AND_OFF(
        title = "Cycle Favorites + OFF",
        subtitle = "Each tap steps through pinned favorite presets, then turns DSP OFF"
    ),

    @SerializedName("TOGGLE_ONLY")
    TOGGLE_ONLY(
        title = "Instant ON / OFF Toggle",
        subtitle = "Single tap toggles Equiliser Pro ON or OFF on active preset"
    )
}

enum class EqStageMode(val title: String, val subtitle: String) {
    @SerializedName("DUAL_PRE_POST")
    DUAL_PRE_POST(
        title = "Pre + Post Hybrid",
        subtitle = "35% Pre-EQ warmth + sub-bass shelf, 65% Post-EQ precision before -0.1 dBFS limiter"
    ),

    @SerializedName("POST_EQ_ONLY")
    POST_EQ_ONLY(
        title = "Post-EQ Linear",
        subtitle = "100% clean parametric sculpting in 64-band Post-EQ stage"
    ),

    @SerializedName("PRE_EQ_ONLY")
    PRE_EQ_ONLY(
        title = "Pre-EQ Dynamic",
        subtitle = "100% Pre-EQ shaping feeding multi-band compressor & brickwall limiter"
    )
}

enum class VisualizerStyle(val title: String, val shortLabel: String) {
    @SerializedName("CLASSIC_BARS")
    CLASSIC_BARS("Dynamic Frequency Bars", "Freq Bars"),

    @SerializedName("CIRCULAR_HALO")
    CIRCULAR_HALO("Circular Radial Pulse", "Radial Pulse"),

    @SerializedName("BEZIER_FLUID_WAVE")
    BEZIER_FLUID_WAVE("Layered Fluid Waveform", "Fluid Wave"),

    @SerializedName("MIRROR_SYMMETRICAL")
    MIRROR_SYMMETRICAL("Mirror Symmetrical Spectrum", "Mirror Spectrum"),

    @SerializedName("RETRO_LED_VU")
    RETRO_LED_VU("LED Studio VU Matrix", "LED Matrix"),

    @SerializedName("SUB_BASS_EARTHQUAKE")
    SUB_BASS_EARTHQUAKE("Sub-Bass Earthquake Wave", "Bass Quake"),

    @SerializedName("PARTICLE_STARBURST")
    PARTICLE_STARBURST("Particle Starburst", "Starburst"),

    @SerializedName("MINIMAL_VOCAL_LINE")
    MINIMAL_VOCAL_LINE("Minimalist Vocal Line", "Vocal Line")
}

enum class VisualizerPalette(val title: String) {
    @SerializedName("MATCH_THEME")
    MATCH_THEME("Match Background Theme"),

    @SerializedName("CYAN_EMERALD")
    CYAN_EMERALD("Cyan / Emerald"),

    @SerializedName("NEON_PURPLE_PINK")
    NEON_PURPLE_PINK("Neon Purple / Pink"),

    @SerializedName("FIRE_GOLD")
    FIRE_GOLD("Fire Gold"),

    @SerializedName("ADAPTIVE_ACCENT")
    ADAPTIVE_ACCENT("Adaptive Accent")
}

enum class EdgeTriggerMode(val title: String, val shortLabel: String) {
    @SerializedName("FULL_SPECTRUM")
    FULL_SPECTRUM("Both (Bass + Vocals)", "Both"),

    @SerializedName("BASS_ONLY")
    BASS_ONLY("Bass Only (20–150 Hz)", "Bass Only"),

    @SerializedName("VOCALS_ONLY")
    VOCALS_ONLY("Vocals Only (1–8 kHz)", "Vocals Only")
}

enum class EdgeColorTheme(val title: String) {
    @SerializedName("ADAPTIVE_THEME")
    ADAPTIVE_THEME("Match Theme"),

    @SerializedName("CYBER_CYAN")
    CYBER_CYAN("Cyber Cyan"),

    @SerializedName("RGB_SPECTRUM")
    RGB_SPECTRUM("RGB Flow"),

    @SerializedName("BASS_RED_GOLD")
    BASS_RED_GOLD("Bass Crimson-Gold"),

    @SerializedName("AMOLED_WHITE")
    AMOLED_WHITE("AMOLED Pure White"),

    @SerializedName("CUSTOM")
    CUSTOM("Custom Multi-Stop"),

    @SerializedName("SPLIT_BASS_VOCAL")
    SPLIT_BASS_VOCAL("Bass vs Vocal Split"),

    @SerializedName("ESPORTS_RGB_PULSE")
    ESPORTS_RGB_PULSE("Esports RGB Pulse"),

    @SerializedName("RAZOR_TOXIC_LIME")
    RAZOR_TOXIC_LIME("Toxic Lime Neon"),

    @SerializedName("PLASMA_FPS_VIOLET")
    PLASMA_FPS_VIOLET("Plasma FPS Violet"),

    @SerializedName("STEALTH_CRIMSON_HUD")
    STEALTH_CRIMSON_HUD("Crimson HUD Tactical"),

    @SerializedName("STUDIO_PULSE")
    STUDIO_PULSE("Studio Pulse"),

    @SerializedName("OBSIDIAN_HALO")
    OBSIDIAN_HALO("Obsidian Halo")
}

enum class AppBackgroundTheme(
    val title: String,
    val shortLabel: String,
    val subtitle: String
) {
    @SerializedName("AMOLED_PITCH_BLACK")
    AMOLED_PITCH_BLACK(
        title = "Pure AMOLED Pitch Black",
        shortLabel = "AMOLED #000",
        subtitle = "Zero-glow #000000 OLED battery saver"
    ),

    @SerializedName("STUDIO_OBSIDIAN")
    STUDIO_OBSIDIAN(
        title = "Studio Obsidian",
        shortLabel = "Studio Obsidian",
        subtitle = "Matte charcoal mastering console with amber & teal accents"
    ),

    @SerializedName("FROSTED_TRANSLUCENT_GLASS")
    FROSTED_TRANSLUCENT_GLASS(
        title = "Frosted Translucent Glass",
        shortLabel = "Frosted Glass",
        subtitle = "Translucent blur glassmorphism"
    ),

    @SerializedName("MIDNIGHT_CYBERPUNK_NEON")
    MIDNIGHT_CYBERPUNK_NEON(
        title = "Midnight Cyberpunk Neon",
        shortLabel = "Cyberpunk",
        subtitle = "Deep neon violet-magenta reactive gradient"
    ),

    @SerializedName("WARM_STUDIO_AMBER")
    WARM_STUDIO_AMBER(
        title = "Warm Studio Amber / Vinyl",
        shortLabel = "Studio Amber",
        subtitle = "Analog vacuum-tube gold & warm walnut dark"
    ),

    @SerializedName("MINIMALIST_LIGHT_SILVER")
    MINIMALIST_LIGHT_SILVER(
        title = "Minimalist Light / Clean Silver",
        shortLabel = "Clean Silver",
        subtitle = "Crisp daylight studio silver & clean blue"
    ),

    @SerializedName("CUSTOM_GRADIENT")
    CUSTOM_GRADIENT(
        title = "Custom Gradient & Solid",
        shortLabel = "Custom",
        subtitle = "User-picked background gradient/solid + accent"
    ),

    @SerializedName("EMERALD_ESPORTS_DARK")
    EMERALD_ESPORTS_DARK(
        title = "Emerald Esports Matrix",
        shortLabel = "Esports Green",
        subtitle = "Tactical matte obsidian & electric emerald"
    ),

    @SerializedName("COBALT_ARCTIC_NIGHT")
    COBALT_ARCTIC_NIGHT(
        title = "Cobalt Arctic Night",
        shortLabel = "Arctic Cobalt",
        subtitle = "Deep sapphire dark & icy cyan telemetry"
    ),

    @SerializedName("CRIMSON_STEALTH_PRO")
    CRIMSON_STEALTH_PRO(
        title = "Crimson Stealth Pro",
        shortLabel = "Crimson Stealth",
        subtitle = "Carbon stealth black & laser tactical red"
    )
}

enum class OutputDeviceProfile(
    val key: String,
    val displayName: String,
    val defaultPresetId: String
) {
    @SerializedName("SPEAKER")
    SPEAKER(
        key = "SPEAKER",
        displayName = "Phone Speaker",
        defaultPresetId = "speaker_unified"
    ),

    @SerializedName("WIRED_HEADPHONES")
    WIRED_HEADPHONES(
        key = "WIRED_HEADPHONES",
        displayName = "Wired 3.5mm / DAC",
        defaultPresetId = "harman_over_ear_2018"
    ),

    @SerializedName("BLUETOOTH")
    BLUETOOTH(
        key = "BLUETOOTH",
        displayName = "Bluetooth Audio",
        defaultPresetId = "harman_ie_tws"
    );

    companion object {
        fun fromKey(key: String?): OutputDeviceProfile {
            return entries.firstOrNull { it.key == key } ?: SPEAKER
        }
    }
}

enum class EngineRuntimeState(val badgeLabel: String) {
    STANDBY("STANDBY"),
    RECOVERING("RECOVERING"),
    ACTIVE("ACTIVE"),
    BYPASSED("STANDBY")
}

enum class EqFilterType(val nativeCode: Int, val shortLabel: String) {
    @SerializedName("PEAK")
    PEAK(0, "Peak"),

    @SerializedName("LOW_SHELF")
    LOW_SHELF(1, "Low Shelf"),

    @SerializedName("HIGH_SHELF")
    HIGH_SHELF(2, "High Shelf"),

    @SerializedName("NOTCH")
    NOTCH(3, "Notch"),

    @SerializedName("HIGH_PASS")
    HIGH_PASS(4, "HPF"),

    @SerializedName("LOW_PASS")
    LOW_PASS(5, "LPF")
}

enum class EqPhaseMode(val nativeCode: Int, val title: String, val subtitle: String) {
    @SerializedName("MINIMUM_PHASE")
    MINIMUM_PHASE(
        nativeCode = 0,
        title = "Minimum Phase",
        subtitle = "Zero-latency IIR biquad sculpting across AudioFX & core-dsp"
    ),

    @SerializedName("LINEAR_PHASE_FFT")
    LINEAR_PHASE_FFT(
        nativeCode = 1,
        title = "Linear Phase (FFT)",
        subtitle = "Zero phase-shift overlap-add FIR when native core-dsp is active (falls back to Minimum Phase on Android AudioFX)"
    )
}

data class EqBandConfig(
    @SerializedName("index") val index: Int,
    @SerializedName("frequencyHz") val frequencyHz: Float,
    @SerializedName("gainDb") val gainDb: Float = 0.0f,
    @SerializedName("qFactor") val qFactor: Float = DspConstants.DEFAULT_Q_FACTOR,
    @SerializedName("enabled") val enabled: Boolean = true,
    @SerializedName("filterType") val filterType: EqFilterType = EqFilterType.PEAK
) {
    fun clamped(): EqBandConfig {
        val safeFreq = if (frequencyHz.isFinite()) frequencyHz.coerceIn(20f, 20000f) else 1000f
        val safeGain = if (gainDb.isFinite()) gainDb.coerceIn(DspConstants.MIN_BAND_GAIN_DB, DspConstants.MAX_BAND_GAIN_DB) else 0.0f
        val safeQ = if (qFactor.isFinite()) qFactor.coerceIn(DspConstants.MIN_Q_FACTOR, DspConstants.MAX_Q_FACTOR) else DspConstants.DEFAULT_Q_FACTOR
        return copy(
            frequencyHz = safeFreq,
            gainDb = ((safeGain * 10f).roundToInt()) / 10f,
            qFactor = ((safeQ * 100f).roundToInt()) / 100f
        )
    }
}

data class AutoEqHeadphoneProfile(
    @SerializedName("id") val id: String,
    @SerializedName("brand") val brand: String,
    @SerializedName("model") val model: String,
    @SerializedName("category") val category: String,
    @SerializedName("preampDb") val preampDb: Float,
    @SerializedName("bandGainsDb") val bandGainsDb: List<Float>,
    @SerializedName("bandQs") val bandQs: List<Float> = emptyList()
)

data class BluetoothDeviceBinding(
    @SerializedName("address") val address: String,
    @SerializedName("deviceName") val deviceName: String,
    @SerializedName("presetId") val presetId: String? = null,
    @SerializedName("autoEqProfileId") val autoEqProfileId: String? = null,
    @SerializedName("enabled") val enabled: Boolean = true
)

data class AppEqProfile(
    @SerializedName("packageName") val packageName: String,
    @SerializedName("appName") val appName: String,
    @SerializedName("presetId") val presetId: String,
    @SerializedName("enabled") val enabled: Boolean = true
)

data class PairedBluetoothDeviceItem(
    val address: String,
    val name: String,
    val isConnected: Boolean = false
)

data class InstalledAppItem(
    val packageName: String,
    val appName: String,
    val isPopularMediaOrGame: Boolean = false
)

data class DeviceAudioMemory(
    @SerializedName("presetId") val presetId: String,
    @SerializedName("autoEqProfileId") val autoEqProfileId: String? = null,
    @SerializedName("binaural3dEnabled") val binaural3dEnabled: Boolean = false,
    @SerializedName("binauralRoomSizePercent") val binauralRoomSizePercent: Float = 40.0f,
    @SerializedName("binauralSurroundIntensityPercent") val binauralSurroundIntensityPercent: Float = 60.0f,
    @SerializedName("subBassPunchPercent") val subBassPunchPercent: Float = 0.0f,
    @SerializedName("fidelityEnhancerPercent") val fidelityEnhancerPercent: Float = 0.0f,
    @SerializedName("nightModeEnabled") val nightModeEnabled: Boolean = false
)

data class EqPreset(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("subtitle") val subtitle: String,
    @SerializedName("category") val category: String,
    @SerializedName("isBuiltIn") val isBuiltIn: Boolean,
    @SerializedName("bands") val bands: List<EqBandConfig>,
    @SerializedName("preampDb") val preampDb: Float = 0.0f,
    @SerializedName("autoPreamp") val autoPreamp: Boolean = true,
    @SerializedName("bassBoostPercent") val bassBoostPercent: Float = 0.0f,
    @SerializedName("virtualizerPercent") val virtualizerPercent: Float = 0.0f,
    @SerializedName("orbit3dEnabled") val orbit3dEnabled: Boolean = false,
    @SerializedName("orbit3dSpeedHz") val orbit3dSpeedHz: Float = 0.14f,
    @SerializedName("orbit3dDepthPercent") val orbit3dDepthPercent: Float = 80.0f,
    @SerializedName("stereoBalance") val stereoBalance: Float = 0.0f,
    @SerializedName("binaural3dEnabled") val binaural3dEnabled: Boolean = false,
    @SerializedName("binauralRoomSizePercent") val binauralRoomSizePercent: Float = 40.0f,
    @SerializedName("binauralSurroundIntensityPercent") val binauralSurroundIntensityPercent: Float = 60.0f,
    @SerializedName("subBassPunchPercent") val subBassPunchPercent: Float = 0.0f,
    @SerializedName("fidelityEnhancerPercent") val fidelityEnhancerPercent: Float = 0.0f,
    @SerializedName("nightModeEnabled") val nightModeEnabled: Boolean = false,
    @SerializedName("mbcEnabled") val mbcEnabled: Boolean = true,
    @SerializedName("volumeBoostDb") val volumeBoostDb: Float = 0.0f,
    @SerializedName("highPassHz") val highPassHz: Float = 0.0f,
    @SerializedName("limiterEnabled") val limiterEnabled: Boolean = true,
    @SerializedName("stageMode") val stageMode: EqStageMode = EqStageMode.DUAL_PRE_POST
)

data class ConnectedAudioOutput(
    val profile: OutputDeviceProfile = OutputDeviceProfile.SPEAKER,
    val deviceName: String = "Built-in Stereo Speaker",
    val rawDeviceType: Int = 2,
    val rawProductName: String = "",
    val bluetoothAddress: String? = null,
    val bluetoothDeviceClass: Int? = null
)

data class ActiveSessionInfo(
    val sessionId: Int,
    val packageName: String,
    val isGlobalMix: Boolean,
    val attachedAtMs: Long = System.currentTimeMillis()
)

data class DolbyConflictStatus(
    val isDetected: Boolean = false,
    val packageName: String? = null,
    val label: String = "Dolby Atmos",
    val details: String = ""
)

class VisualizerFrame(
    val spectrum: FloatArray = FloatArray(DspConstants.VISUALIZER_BIN_COUNT),
    val peakHold: FloatArray = FloatArray(DspConstants.VISUALIZER_BIN_COUNT),
    val waveform: FloatArray = FloatArray(DspConstants.VISUALIZER_WAVE_POINTS),
    val subBassLevel: Float = 0f,
    val vocalMidLevel: Float = 0f,
    val highShimmerLevel: Float = 0f,
    val overallRms: Float = 0f,
    val isAudioActive: Boolean = false,
    val isUsingFallbackSynthesis: Boolean = false,
    val phaseRad: Float = 0f,
    val frameTimestampNs: Long = 0L
)

enum class AudioContentCategory(
    val index: Int,
    val displayLabel: String,
    val defaultPresetId: String
) {
    @SerializedName("VOCALS_PODCAST")
    VOCALS_PODCAST(0, "Vocals / Podcast", "podcast_clear_speech"),

    @SerializedName("HEAVY_BASS")
    HEAVY_BASS(1, "Heavy Bass", "sub_bass_cannon_808"),

    @SerializedName("EDM_CLUB")
    EDM_CLUB(2, "EDM / Club", "punchy_club_edm"),

    @SerializedName("HIP_HOP")
    HIP_HOP(3, "Hip-Hop", "hip_hop_808_boom"),

    @SerializedName("BOLLYWOOD_POP")
    BOLLYWOOD_POP(4, "Bollywood / Pop", "bollywood_hindi_vocals"),

    @SerializedName("ROCK_METAL")
    ROCK_METAL(5, "Rock / Metal", "rock_metal_clarity"),

    @SerializedName("LOFI_CHILL")
    LOFI_CHILL(6, "Lo-Fi / Chill", "lofi_chill_fletcher"),

    @SerializedName("ACOUSTIC_CLASSICAL")
    ACOUSTIC_CLASSICAL(7, "Acoustic / Classical", "acoustic_ghazal_unplugged"),

    @SerializedName("CINEMA")
    CINEMA(8, "Cinema", "dolby_cinema_pro"),

    @SerializedName("GAMING")
    GAMING(9, "Gaming", "competitive_gaming_fps");

    companion object {
        fun fromIndex(index: Int): AudioContentCategory =
            entries.firstOrNull { it.index == index } ?: BOLLYWOOD_POP

        fun fromPresetId(presetId: String): AudioContentCategory = when (presetId) {
            "podcast_clear_speech", "audiobook_warm_voice", "call_voice_clarity" -> VOCALS_PODCAST
            "sub_bass_cannon_808" -> HEAVY_BASS
            "punchy_club_edm" -> EDM_CLUB
            "hip_hop_808_boom" -> HIP_HOP
            "bollywood_hindi_vocals", "pop_modern_radio" -> BOLLYWOOD_POP
            "rock_metal_clarity" -> ROCK_METAL
            "lofi_chill_fletcher" -> LOFI_CHILL
            "acoustic_ghazal_unplugged", "classical_orchestral_hall" -> ACOUSTIC_CLASSICAL
            "dolby_cinema_pro", "speaker_home_theater" -> CINEMA
            "competitive_gaming_fps", "gaming_immersive_rpg" -> GAMING
            else -> BOLLYWOOD_POP
        }
    }
}

enum class ListeningTimeBucket(val key: String) {
    @SerializedName("MORNING")
    MORNING("MORNING"),

    @SerializedName("AFTERNOON")
    AFTERNOON("AFTERNOON"),

    @SerializedName("EVENING")
    EVENING("EVENING"),

    @SerializedName("LATE_NIGHT")
    LATE_NIGHT("LATE_NIGHT");

    companion object {
        fun fromHour(hour: Int): ListeningTimeBucket = when (hour.coerceIn(0, 23)) {
            in 5..11 -> MORNING
            in 12..16 -> AFTERNOON
            in 17..21 -> EVENING
            else -> LATE_NIGHT
        }
    }
}

data class LearnedEqTasteProfile(
    @SerializedName("key") val key: String = "",
    @SerializedName("bandOffsetsDb") val bandOffsetsDb: List<Float> = List(10) { 0f },
    @SerializedName("bassBoostDelta") val bassBoostDelta: Float = 0f,
    @SerializedName("virtualizerDelta") val virtualizerDelta: Float = 0f,
    @SerializedName("sampleCount") val sampleCount: Int = 0,
    @SerializedName("updatedAtMs") val updatedAtMs: Long = 0L
)

data class PersistedPersonalizationState(
    @SerializedName("version") val version: Int = 1,
    @SerializedName("deviceProfiles") val deviceProfiles: Map<String, LearnedEqTasteProfile> = emptyMap(),
    @SerializedName("appProfiles") val appProfiles: Map<String, LearnedEqTasteProfile> = emptyMap(),
    @SerializedName("categoryProfiles") val categoryProfiles: Map<String, LearnedEqTasteProfile> = emptyMap(),
    @SerializedName("timeProfiles") val timeProfiles: Map<String, LearnedEqTasteProfile> = emptyMap()
)

enum class AiControlMode(val title: String, val subtitle: String) {
    @SerializedName("AUTONOMOUS_AI_AUTOPILOT")
    AUTONOMOUS_AI_AUTOPILOT(
        title = "AI Adaptive",
        subtitle = "Zero-feel continuous neural calibration across bass, vocals, instruments, and dynamics"
    ),

    @SerializedName("MANUAL_CUSTOM")
    MANUAL_CUSTOM(
        title = "Manual Custom",
        subtitle = "100% isolated user-defined EQ & *.eqpro presets untouched by AI Adaptive"
    ),

    @SerializedName("HYBRID_GUIDED_AI")
    HYBRID_GUIDED_AI(
        title = "Hybrid Guided AI",
        subtitle = "Calibrates strictly inside hearing_profile.json + ai_rules.json bounds and learns overrides"
    )
}

enum class AppOperatingMode(val title: String, val subtitle: String) {
    @SerializedName("MUSIC_EQ")
    MUSIC_EQ(
        title = "Music / EQ",
        subtitle = "System-wide Music, Movie & Game EQ + Studio DSP"
    ),

    @SerializedName("PRO_LIVE_MIC")
    PRO_LIVE_MIC(
        title = "Pro Live Mic",
        subtitle = "Real-time low-latency stage & broadcast vocal microphone"
    )
}

enum class LiveMicInputSource(val title: String, val subtitle: String) {
    @SerializedName("VOICE_PERFORMANCE_LOW_LATENCY")
    VOICE_PERFORMANCE_LOW_LATENCY(
        title = "Voice Performance (Low-Latency)",
        subtitle = "Android API 29+ live singing/PA path with automatic MIC fallback"
    ),

    @SerializedName("RAW_UNPROCESSED_STUDIO")
    RAW_UNPROCESSED_STUDIO(
        title = "Raw Unprocessed Studio",
        subtitle = "Flat raw capsule capture without OEM AGC/NR coloring"
    ),

    @SerializedName("CLEAN_SPEECH_MIC")
    CLEAN_SPEECH_MIC(
        title = "Clean Speech Mic",
        subtitle = "Speech-optimized capsule input for noisy announcements"
    )
}

enum class LiveMicCapsulePreference(val title: String, val subtitle: String) {
    @SerializedName("AUTO_BUILTIN_PRIMARY")
    AUTO_BUILTIN_PRIMARY(
        title = "Auto Phone Primary Mic",
        subtitle = "Pins built-in phone mic even while outputting to Bluetooth A2DP speakers"
    ),

    @SerializedName("BUILTIN_BOTTOM_MIC")
    BUILTIN_BOTTOM_MIC(
        title = "Phone Bottom Capsule",
        subtitle = "Forces primary bottom mouthpiece capsule for handheld stage use"
    ),

    @SerializedName("BUILTIN_SECONDARY_MIC")
    BUILTIN_SECONDARY_MIC(
        title = "Phone Top / Secondary Mic",
        subtitle = "Selects top/rear secondary phone capsule for ambient or alternate grip"
    ),

    @SerializedName("WIRED_EXTERNAL_MIC")
    WIRED_EXTERNAL_MIC(
        title = "Wired / USB External Mic",
        subtitle = "Uses plugged-in 3.5mm or USB-C mic while routing output to speaker/BT"
    )
}

enum class LiveMicBufferProfile(
    val title: String,
    val blockMultiplier: Float,
    val subtitle: String
) {
    @SerializedName("ULTRA_LOW_LATENCY")
    ULTRA_LOW_LATENCY(
        title = "Ultra-Low Latency",
        blockMultiplier = 1.0f,
        subtitle = "1.0x minimum block — best for AUX, USB-C DAC & HDMI speakers"
    ),

    @SerializedName("BALANCED_STAGE")
    BALANCED_STAGE(
        title = "Balanced Stage",
        blockMultiplier = 1.5f,
        subtitle = "1.5x block — crisp stage timing with glitch protection"
    ),

    @SerializedName("BLUETOOTH_STABLE_GUARD")
    BLUETOOTH_STABLE_GUARD(
        title = "Bluetooth Stable Guard",
        blockMultiplier = 2.5f,
        subtitle = "2.5x glitch-free buffer tuned for Bluetooth A2DP speakers & PartyBoxes"
    )
}

enum class LiveMicMusicDuckMode(val title: String, val subtitle: String) {
    @SerializedName("OFF")
    OFF(
        title = "Karaoke / Mix",
        subtitle = "Never ducks or pauses background music while you speak or sing"
    ),

    @SerializedName("VOICE_DUCK_SMOOTH")
    VOICE_DUCK_SMOOTH(
        title = "Smart Duck",
        subtitle = "Gently lowers music only during confirmed speech, restores after hold"
    ),

    @SerializedName("VOICE_PAUSE_RESUME")
    VOICE_PAUSE_RESUME(
        title = "Announcement / PA",
        subtitle = "Pauses background music during confirmed speech, resumes after hold"
    )
}

enum class LiveMicReverbRoom(
    val title: String,
    val roomSize: Float,
    val damping: Float,
    val preDelayMs: Float
) {
    @SerializedName("OFF")
    OFF("Off (Dry)", 0.0f, 0.50f, 0f),

    @SerializedName("STUDIO_BOOTH")
    STUDIO_BOOTH("Studio Booth", 0.42f, 0.58f, 10f),

    @SerializedName("CONCERT_HALL")
    CONCERT_HALL("Concert Hall", 0.78f, 0.34f, 24f),

    @SerializedName("STADIUM_PA")
    STADIUM_PA("Stadium PA", 0.88f, 0.28f, 36f),

    @SerializedName("VELVET_MEHFIL")
    VELVET_MEHFIL("Velvet Mehfil", 0.72f, 0.46f, 20f)
}

data class LiveMicBandConfig(
    @SerializedName("index") val index: Int,
    @SerializedName("frequencyHz") val frequencyHz: Float,
    @SerializedName("gainDb") val gainDb: Float = 0.0f,
    @SerializedName("qFactor") val qFactor: Float = 1.2f,
    @SerializedName("filterType") val filterType: EqFilterType = EqFilterType.PEAK
) {
    @Suppress("SENSELESS_COMPARISON")
    fun clamped(): LiveMicBandConfig {
        val safeFreq = if (frequencyHz.isFinite()) frequencyHz.coerceIn(40f, 16000f) else 1000f
        val safeGain = if (gainDb.isFinite()) gainDb.coerceIn(-12f, 12f) else 0.0f
        val safeQ = if (qFactor.isFinite()) qFactor.coerceIn(0.4f, 6.0f) else 1.2f
        val safeType = (filterType as EqFilterType?) ?: EqFilterType.PEAK
        return copy(
            frequencyHz = safeFreq,
            gainDb = ((safeGain * 10f).roundToInt()) / 10f,
            qFactor = ((safeQ * 100f).roundToInt()) / 100f,
            filterType = safeType
        )
    }
}

enum class LiveMicPresetId(
    val id: String,
    val title: String,
    val subtitle: String,
    val badge: String
) {
    @SerializedName("STAGE_DYNAMIC_PA")
    STAGE_DYNAMIC_PA(
        id = "stage_dynamic_pa",
        title = "Stage Dynamic PA",
        subtitle = "Authoritative chest warmth, +3.5 dB 3.5 kHz vocal cut-through, tight FET compressor & Concert Zero-Echo Shield",
        badge = "STAGE PA"
    ),

    @SerializedName("DEEP_BASS_FM_RADIO")
    DEEP_BASS_FM_RADIO(
        id = "deep_bass_fm_radio",
        title = "Deep Bass FM Radio (SM7B)",
        subtitle = "Heavy sub-harmonic voice bass + proximity chest boost, 230 Hz anti-mud carve, silky 10 kHz air & dry broadcast punch",
        badge = "FM RADIO"
    ),

    @SerializedName("DJ_PARTY_MEGAPHONE")
    DJ_PARTY_MEGAPHONE(
        id = "dj_party_megaphone",
        title = "DJ PartyBox Hype",
        subtitle = "Punchy sub-bass, high vocal exciter drive, energetic slapback echo & loud +9 dB master stage boost",
        badge = "PARTYBOX"
    ),

    @SerializedName("KARAOKE_CONCERT_HALL")
    KARAOKE_CONCERT_HALL(
        id = "karaoke_concert_hall",
        title = "Live Singing / Karaoke Hall",
        subtitle = "Lush stereo Concert Hall reverb, smooth vocal delay, de-esser, warm body & background music mix ready",
        badge = "KARAOKE"
    ),

    @SerializedName("SHAYARI_MEHFIL_STAGE")
    SHAYARI_MEHFIL_STAGE(
        id = "shayari_mehfil_stage",
        title = "Shayari / Mehfil Stage",
        subtitle = "Deep warm chest bass, Velvet Mehfil hall reverb, 210 ms soft damped echo & smooth silk highs",
        badge = "MEHFIL"
    ),

    @SerializedName("CLEAR_ANNOUNCEMENT_PA")
    CLEAR_ANNOUNCEMENT_PA(
        id = "clear_announcement_pa",
        title = "Clear Announcement / Lecture",
        subtitle = "105 Hz rumble HPF, +4.5 dB intelligibility presence, Auto-Gain Leveler, max Anti-Howling + 5 Hz frequency shift",
        badge = "SPEECH PA"
    ),

    @SerializedName("HOME_THEATRE_VOICE")
    HOME_THEATRE_VOICE(
        id = "home_theatre_voice",
        title = "Home Theatre Subwoofer Voice",
        subtitle = "Tuned crossover bass punch for soundbars & 5.1 subwoofers, wide stereo room & anti-boom dynamic EQ",
        badge = "HOME 5.1"
    ),

    @SerializedName("STUDIO_DRY_REFERENCE")
    STUDIO_DRY_REFERENCE(
        id = "studio_dry_reference",
        title = "Pure Studio Dry",
        subtitle = "Ultra-clean transparent low-latency vocal monitor with protective noise gate & -0.5 dBFS brickwall limiter",
        badge = "STUDIO DRY"
    );

    fun toLiveMicConfig(base: LiveMicConfig = LiveMicConfig()): LiveMicConfig {
        val cleanBase = base.sanitized()
        val tuned = when (this) {
            STAGE_DYNAMIC_PA -> cleanBase.copy(
                activePresetId = id,
                masterGainDb = 5.0f,
                voiceBassBoostPercent = 68f,
                subHarmonicVoiceBassPercent = 52f,
                vocalClarityPresencePercent = 56f,
                trebleAirPercent = 40f,
                lowCutHpfHz = 68f,
                deMudCutPercent = 66f,
                vocalBands = LiveMicConfig.vocalBandsWithGains(3.4f, -3.6f, 1.2f, 3.6f, 2.2f),
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -37f,
                neuralDenoiseStrengthPercent = 64f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 88f,
                antiHowlFreqShiftEnabled = true,
                phaseInvert180 = false,
                compressorPunchPercent = 52f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 46f,
                reverbRoom = LiveMicReverbRoom.OFF,
                reverbMixPercent = 0f,
                reverbDecayPercent = 30f,
                echoEnabled = false,
                echoDelayMs = 185f,
                echoFeedbackPercent = 24f,
                echoMixPercent = 0f,
                stereoWidenerPercent = 0f,
                mixWithBackgroundMusic = true,
                autoDuckBackingMusic = true,
                concertAntiEchoEnabled = true,
                aiAdaptiveVocalEnabled = true,
                whisperSensitivePickupEnabled = true,
                crowdVoiceIsolationEnabled = true
            )

            DEEP_BASS_FM_RADIO -> cleanBase.copy(
                activePresetId = id,
                masterGainDb = 5.5f,
                voiceBassBoostPercent = 82f,
                subHarmonicVoiceBassPercent = 68f,
                vocalClarityPresencePercent = 52f,
                trebleAirPercent = 44f,
                lowCutHpfHz = 58f,
                deMudCutPercent = 72f,
                vocalBands = LiveMicConfig.vocalBandsWithGains(4.8f, -4.0f, 0.8f, 2.8f, 3.0f),
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -38f,
                neuralDenoiseStrengthPercent = 68f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 84f,
                antiHowlFreqShiftEnabled = true,
                phaseInvert180 = false,
                compressorPunchPercent = 62f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 55f,
                reverbRoom = LiveMicReverbRoom.OFF,
                reverbMixPercent = 0f,
                reverbDecayPercent = 28f,
                echoEnabled = false,
                echoDelayMs = 150f,
                echoFeedbackPercent = 18f,
                echoMixPercent = 0f,
                stereoWidenerPercent = 0f,
                mixWithBackgroundMusic = true,
                autoDuckBackingMusic = true,
                concertAntiEchoEnabled = true,
                aiAdaptiveVocalEnabled = true,
                whisperSensitivePickupEnabled = true,
                crowdVoiceIsolationEnabled = true
            )

            DJ_PARTY_MEGAPHONE -> cleanBase.copy(
                activePresetId = id,
                masterGainDb = 9.0f,
                voiceBassBoostPercent = 72f,
                subHarmonicVoiceBassPercent = 56f,
                vocalClarityPresencePercent = 74f,
                trebleAirPercent = 50f,
                lowCutHpfHz = 70f,
                deMudCutPercent = 66f,
                vocalBands = LiveMicConfig.vocalBandsWithGains(3.8f, -3.6f, 1.8f, 4.4f, 3.2f),
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -36f,
                neuralDenoiseStrengthPercent = 58f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 88f,
                antiHowlFreqShiftEnabled = true,
                phaseInvert180 = false,
                compressorPunchPercent = 68f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 50f,
                reverbRoom = LiveMicReverbRoom.STADIUM_PA,
                reverbMixPercent = 12f,
                reverbDecayPercent = 38f,
                echoEnabled = true,
                echoDelayMs = 135f,
                echoFeedbackPercent = 22f,
                echoMixPercent = 14f,
                stereoWidenerPercent = 12f,
                mixWithBackgroundMusic = true,
                autoDuckBackingMusic = true,
                concertAntiEchoEnabled = true,
                aiAdaptiveVocalEnabled = true,
                whisperSensitivePickupEnabled = true,
                crowdVoiceIsolationEnabled = true
            )

            KARAOKE_CONCERT_HALL -> cleanBase.copy(
                activePresetId = id,
                masterGainDb = 5.5f,
                voiceBassBoostPercent = 56f,
                subHarmonicVoiceBassPercent = 36f,
                vocalClarityPresencePercent = 54f,
                trebleAirPercent = 42f,
                lowCutHpfHz = 72f,
                deMudCutPercent = 58f,
                vocalBands = LiveMicConfig.vocalBandsWithGains(2.6f, -3.0f, 1.6f, 3.2f, 2.6f),
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -39f,
                neuralDenoiseStrengthPercent = 55f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 84f,
                antiHowlFreqShiftEnabled = true,
                phaseInvert180 = false,
                compressorPunchPercent = 52f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 58f,
                reverbRoom = LiveMicReverbRoom.CONCERT_HALL,
                reverbMixPercent = 20f,
                reverbDecayPercent = 48f,
                echoEnabled = false,
                echoDelayMs = 220f,
                echoFeedbackPercent = 20f,
                echoMixPercent = 0f,
                stereoWidenerPercent = 15f,
                mixWithBackgroundMusic = true,
                autoDuckBackingMusic = false,
                concertAntiEchoEnabled = true,
                aiAdaptiveVocalEnabled = true,
                whisperSensitivePickupEnabled = true,
                crowdVoiceIsolationEnabled = true
            )

            SHAYARI_MEHFIL_STAGE -> cleanBase.copy(
                activePresetId = id,
                masterGainDb = 5.0f,
                voiceBassBoostPercent = 66f,
                subHarmonicVoiceBassPercent = 48f,
                vocalClarityPresencePercent = 42f,
                trebleAirPercent = 40f,
                lowCutHpfHz = 64f,
                deMudCutPercent = 60f,
                vocalBands = LiveMicConfig.vocalBandsWithGains(3.6f, -3.2f, 1.4f, 2.2f, 2.4f),
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -39f,
                neuralDenoiseStrengthPercent = 60f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 84f,
                antiHowlFreqShiftEnabled = true,
                phaseInvert180 = false,
                compressorPunchPercent = 48f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 56f,
                reverbRoom = LiveMicReverbRoom.VELVET_MEHFIL,
                reverbMixPercent = 18f,
                reverbDecayPercent = 44f,
                echoEnabled = false,
                echoDelayMs = 205f,
                echoFeedbackPercent = 20f,
                echoMixPercent = 0f,
                stereoWidenerPercent = 12f,
                mixWithBackgroundMusic = true,
                autoDuckBackingMusic = true,
                concertAntiEchoEnabled = true,
                aiAdaptiveVocalEnabled = true,
                whisperSensitivePickupEnabled = true,
                crowdVoiceIsolationEnabled = true
            )

            CLEAR_ANNOUNCEMENT_PA -> cleanBase.copy(
                activePresetId = id,
                masterGainDb = 6.5f,
                voiceBassBoostPercent = 24f,
                subHarmonicVoiceBassPercent = 0f,
                vocalClarityPresencePercent = 68f,
                trebleAirPercent = 32f,
                lowCutHpfHz = 105f,
                deMudCutPercent = 70f,
                vocalBands = LiveMicConfig.vocalBandsWithGains(-1.0f, -3.8f, 1.5f, 4.5f, 1.5f),
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -36f,
                neuralDenoiseStrengthPercent = 74f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 94f,
                antiHowlFreqShiftEnabled = true,
                phaseInvert180 = false,
                compressorPunchPercent = 58f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 52f,
                reverbRoom = LiveMicReverbRoom.OFF,
                reverbMixPercent = 0f,
                reverbDecayPercent = 25f,
                echoEnabled = false,
                echoDelayMs = 160f,
                echoFeedbackPercent = 15f,
                echoMixPercent = 0f,
                stereoWidenerPercent = 0f,
                mixWithBackgroundMusic = true,
                autoDuckBackingMusic = true,
                concertAntiEchoEnabled = true,
                aiAdaptiveVocalEnabled = true,
                whisperSensitivePickupEnabled = true,
                crowdVoiceIsolationEnabled = true
            )

            HOME_THEATRE_VOICE -> cleanBase.copy(
                activePresetId = id,
                masterGainDb = 5.5f,
                voiceBassBoostPercent = 68f,
                subHarmonicVoiceBassPercent = 54f,
                vocalClarityPresencePercent = 50f,
                trebleAirPercent = 38f,
                lowCutHpfHz = 60f,
                deMudCutPercent = 70f,
                vocalBands = LiveMicConfig.vocalBandsWithGains(3.6f, -3.8f, 1.2f, 3.0f, 2.4f),
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -38f,
                neuralDenoiseStrengthPercent = 62f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 86f,
                antiHowlFreqShiftEnabled = true,
                phaseInvert180 = false,
                compressorPunchPercent = 54f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 48f,
                reverbRoom = LiveMicReverbRoom.OFF,
                reverbMixPercent = 0f,
                reverbDecayPercent = 35f,
                echoEnabled = false,
                echoDelayMs = 185f,
                echoFeedbackPercent = 20f,
                echoMixPercent = 0f,
                stereoWidenerPercent = 18f,
                mixWithBackgroundMusic = true,
                autoDuckBackingMusic = true,
                concertAntiEchoEnabled = true,
                aiAdaptiveVocalEnabled = true,
                whisperSensitivePickupEnabled = true,
                crowdVoiceIsolationEnabled = true
            )

            STUDIO_DRY_REFERENCE -> cleanBase.copy(
                activePresetId = id,
                masterGainDb = 2.0f,
                voiceBassBoostPercent = 0f,
                subHarmonicVoiceBassPercent = 0f,
                vocalClarityPresencePercent = 0f,
                trebleAirPercent = 0f,
                lowCutHpfHz = 65f,
                deMudCutPercent = 0f,
                vocalBands = LiveMicConfig.defaultVocalBands(),
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -42f,
                neuralDenoiseStrengthPercent = 25f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 70f,
                antiHowlFreqShiftEnabled = true,
                phaseInvert180 = false,
                compressorPunchPercent = 22f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 25f,
                reverbRoom = LiveMicReverbRoom.OFF,
                reverbMixPercent = 0f,
                reverbDecayPercent = 30f,
                echoEnabled = false,
                echoDelayMs = 180f,
                echoFeedbackPercent = 20f,
                echoMixPercent = 0f,
                stereoWidenerPercent = 0f,
                mixWithBackgroundMusic = false,
                autoDuckBackingMusic = false,
                concertAntiEchoEnabled = true,
                aiAdaptiveVocalEnabled = false,
                whisperSensitivePickupEnabled = false,
                crowdVoiceIsolationEnabled = false
            )
        }
        return tuned.sanitized()
    }

    companion object {
        fun fromId(id: String?): LiveMicPresetId {
            if (id.isNullOrBlank()) return STAGE_DYNAMIC_PA
            return entries.firstOrNull {
                it.id.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true)
            } ?: STAGE_DYNAMIC_PA
        }
    }
}

enum class DivineBedPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val supportsScale: Boolean
) {
    SACRED_TANPURA(
        id = "sacred_tanpura",
        title = "Sacred Tanpura (Sa-Pa-Sa)",
        subtitle = "Rich jawari shimmer drone for bhajan, katha & meditation",
        supportsScale = true
    ),
    DIVINE_BANSURI_TEMPLE_PAD(
        id = "divine_bansuri_temple_pad",
        title = "Divine Bansuri & Temple Pad",
        subtitle = "Raag Yaman / Bhupali flute pad with soft distant temple bell",
        supportsScale = true
    ),
    VEDIC_OM_MEDITATIVE_DRONE(
        id = "vedic_om_meditative_drone",
        title = "Vedic Om & Meditative Drone",
        subtitle = "136.1 Hz / 432 Hz warm resonant harmonic chord pad",
        supportsScale = true
    ),
    DEVOTIONAL_SANTOOR_SHIMMER(
        id = "devotional_santoor_shimmer",
        title = "Devotional Santoor Shimmer",
        subtitle = "Delicate plucked-harmonic resonance over velvety pad",
        supportsScale = true
    ),
    GRAND_STAGE_KEYNOTE_PAD(
        id = "grand_stage_keynote_pad",
        title = "Grand Stage / Keynote Pad",
        subtitle = "Warm orchestral string pad for speeches & assemblies",
        supportsScale = false
    ),
    SOFT_PIANO_STORY_BED(
        id = "soft_piano_story_bed",
        title = "Soft Piano / Story Bed",
        subtitle = "Minimalist warm acoustic chord atmosphere for narration",
        supportsScale = false
    ),
    CUSTOM_LOCAL_TRACK(
        id = "custom_local_track",
        title = "Custom Local Track",
        subtitle = "Seamless crossfaded local instrumental loop",
        supportsScale = false
    );

    companion object {
        val BUILT_IN_SYNTH_PRESETS: List<DivineBedPreset> = listOf(
            SACRED_TANPURA,
            DIVINE_BANSURI_TEMPLE_PAD,
            VEDIC_OM_MEDITATIVE_DRONE,
            DEVOTIONAL_SANTOOR_SHIMMER,
            GRAND_STAGE_KEYNOTE_PAD,
            SOFT_PIANO_STORY_BED
        )

        fun fromId(id: String?): DivineBedPreset {
            if (id.isNullOrBlank()) return SACRED_TANPURA
            return entries.firstOrNull {
                it.id.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true)
            } ?: SACRED_TANPURA
        }
    }
}

enum class DivineBedScale(
    val label: String,
    val tonicHz: Float
) {
    C("C", 130.81f),
    C_SHARP("C#", 138.59f),
    D("D", 146.83f),
    G("G", 196.00f)
}

enum class LiveMicVolumeButtonMode(
    val title: String,
    val subtitle: String
) {
    UP_ON_DOWN_OFF(
        title = "Vol+ ON / Vol− OFF",
        subtitle = "Volume Up activates mic, Volume Down mutes mic"
    ),
    EITHER_KEY_TOGGLES(
        title = "Either Key Toggles",
        subtitle = "Pressing either Volume Up or Volume Down toggles mic ON/OFF"
    )
}

enum class LiveMicSmartMode(
    val id: String,
    val title: String,
    val badge: String,
    val subtitle: String
) {
    IN_FRONT_OF_SPEAKER(
        id = "in_front_of_speaker",
        title = "In Front of Speaker",
        badge = "MAX ANTI-FEEDBACK",
        subtitle = "8-slot fast notch bank + strong AEC + tight gate for standing near PA"
    ),
    STUDIO_VOICE_PA(
        id = "studio_voice_pa",
        title = "Studio Voice / Clear PA",
        badge = "BROADCAST PA",
        subtitle = "Rich chest warmth, 230 Hz de-mud & crisp 3.5 kHz vocal clarity"
    ),
    KARAOKE_SING_ALONG(
        id = "karaoke_sing_along",
        title = "Karaoke / Sing-Along",
        badge = "STAGE HALL",
        subtitle = "Lush concert hall reverb, warm vocal glow & smooth backing mix"
    ),
    SOFT_VOICE_WHISPER(
        id = "soft_voice_whisper",
        title = "Soft Voice / Whisper Boost",
        badge = "FAR-FIELD AGC",
        subtitle = "High-sensitivity speech-gated AGC lift without amplifying room hiss"
    )
}

enum class StudioRecorderFormat(
    val title: String,
    val extension: String,
    val mimeType: String
) {
    AAC_M4A(
        title = "AAC (.m4a)",
        extension = "m4a",
        mimeType = "audio/mp4"
    ),
    LOSSLESS_WAV(
        title = "Lossless (.wav)",
        extension = "wav",
        mimeType = "audio/wav"
    )
}

enum class StudioRecorderSource(
    val title: String,
    val subtitle: String
) {
    VOICE_ONLY(
        title = "Studio Enhanced Voice Only",
        subtitle = "Captures clean post-DSP voice without background bed"
    ),
    VOICE_PLUS_DIVINE_BED(
        title = "Voice + Divine Stage Bed",
        subtitle = "Captures full stage master mix with ducked divine bed"
    )
}

enum class StudioRecorderRetention(
    val title: String,
    val maxSessions: Int
) {
    KEEP_LAST_20("Keep Last 20", 20),
    KEEP_LAST_50("Keep Last 50", 50),
    UNLIMITED("Unlimited", 0)
}

data class LiveMicConfig(
    @SerializedName("activePresetId") val activePresetId: String = LiveMicPresetId.STAGE_DYNAMIC_PA.id,
    @SerializedName("masterGainDb") val masterGainDb: Float = 5.0f,
    @SerializedName("voiceBassBoostPercent") val voiceBassBoostPercent: Float = 68f,
    @SerializedName("subHarmonicVoiceBassPercent") val subHarmonicVoiceBassPercent: Float = 52f,
    @SerializedName("vocalClarityPresencePercent") val vocalClarityPresencePercent: Float = 56f,
    @SerializedName("trebleAirPercent") val trebleAirPercent: Float = 40f,
    @SerializedName("lowCutHpfHz") val lowCutHpfHz: Float = 68f,
    @SerializedName("deMudCutPercent") val deMudCutPercent: Float = 66f,
    @SerializedName("vocalBands") val vocalBands: List<LiveMicBandConfig> = vocalBandsWithGains(3.4f, -3.6f, 1.2f, 3.6f, 2.2f),
    @SerializedName("noiseGateEnabled") val noiseGateEnabled: Boolean = true,
    @SerializedName("noiseGateThresholdDbfs") val noiseGateThresholdDbfs: Float = -37f,
    @SerializedName("neuralDenoiseStrengthPercent") val neuralDenoiseStrengthPercent: Float = 64f,
    @SerializedName("feedbackDestroyerEnabled") val feedbackDestroyerEnabled: Boolean = true,
    @SerializedName("feedbackSensitivityPercent") val feedbackSensitivityPercent: Float = 88f,
    @SerializedName("antiHowlFreqShiftEnabled") val antiHowlFreqShiftEnabled: Boolean = true,
    @SerializedName("phaseInvert180") val phaseInvert180: Boolean = false,
    @SerializedName("compressorPunchPercent") val compressorPunchPercent: Float = 52f,
    @SerializedName("autoGainLevelerEnabled") val autoGainLevelerEnabled: Boolean = false,
    @SerializedName("deEsserPercent") val deEsserPercent: Float = 46f,
    @SerializedName("reverbRoom") val reverbRoom: LiveMicReverbRoom = LiveMicReverbRoom.OFF,
    @SerializedName("reverbMixPercent") val reverbMixPercent: Float = 0f,
    @SerializedName("reverbDecayPercent") val reverbDecayPercent: Float = 30f,
    @SerializedName("echoEnabled") val echoEnabled: Boolean = false,
    @SerializedName("echoDelayMs") val echoDelayMs: Float = 185f,
    @SerializedName("echoFeedbackPercent") val echoFeedbackPercent: Float = 24f,
    @SerializedName("echoMixPercent") val echoMixPercent: Float = 0f,
    @SerializedName("stereoWidenerPercent") val stereoWidenerPercent: Float = 0f,
    @SerializedName("pushToTalkMode") val pushToTalkMode: Boolean = false,
    @SerializedName("allowPhoneSpeakerOverride") val allowPhoneSpeakerOverride: Boolean = false,
    @SerializedName("mixWithBackgroundMusic") val mixWithBackgroundMusic: Boolean = true,
    @SerializedName("autoDuckBackingMusic") val autoDuckBackingMusic: Boolean = true,
    @SerializedName("inputSource") val inputSource: LiveMicInputSource = LiveMicInputSource.VOICE_PERFORMANCE_LOW_LATENCY,
    @SerializedName("capsulePreference") val capsulePreference: LiveMicCapsulePreference = LiveMicCapsulePreference.AUTO_BUILTIN_PRIMARY,
    @SerializedName("bufferProfile") val bufferProfile: LiveMicBufferProfile = LiveMicBufferProfile.ULTRA_LOW_LATENCY,
    // Pro Live Mic V2/V3: Zero-Echo Dual-Rate NLMS AEC, Pro AI Adaptive, Crowd Voice Isolation, Far-Field Whisper Pickup, Hardware Buttons & Lock-Screen HUD, Pocket Mode & Marathon Battery
    @SerializedName("concertAntiEchoEnabled") val concertAntiEchoEnabled: Boolean = true,
    @SerializedName("aiAdaptiveVocalEnabled") val aiAdaptiveVocalEnabled: Boolean = true,
    @SerializedName("whisperSensitivePickupEnabled") val whisperSensitivePickupEnabled: Boolean = true,
    @SerializedName("whisperBoostDb") val whisperBoostDb: Float = 14.0f,
    @SerializedName("crowdVoiceIsolationEnabled") val crowdVoiceIsolationEnabled: Boolean = true,
    @SerializedName("crowdIsolationStrengthPercent") val crowdIsolationStrengthPercent: Float = 78f,
    @SerializedName("hardwareButtonControlEnabled") val hardwareButtonControlEnabled: Boolean = true,
    @SerializedName("lockScreenAnimationEnabled") val lockScreenAnimationEnabled: Boolean = true,
    @SerializedName("pocketEarphoneToBtSpeakerEnabled") val pocketEarphoneToBtSpeakerEnabled: Boolean = false,
    @SerializedName("musicDuckMode") val musicDuckMode: LiveMicMusicDuckMode = LiveMicMusicDuckMode.VOICE_DUCK_SMOOTH,
    @SerializedName("musicResumeDelayMs") val musicResumeDelayMs: Float = 1500f,
    @SerializedName("ultraBatterySaverEnabled") val ultraBatterySaverEnabled: Boolean = true,
    @SerializedName("preferredInputDeviceKey") val preferredInputDeviceKey: String = "",
    @SerializedName("preferredOutputDeviceKey") val preferredOutputDeviceKey: String = "",
    @SerializedName("vadSensitivity") val vadSensitivity: LiveMicVadSensitivity = LiveMicVadSensitivity.BALANCED,
    @SerializedName("inFrontOfSpeakerMaxAntiFeedback") val inFrontOfSpeakerMaxAntiFeedback: Boolean = false,
    // Part 2: Divine Stage Background Bed, Studio Voice Recorder & Enhanced Lock-Screen Volume Control
    @SerializedName("divineBedEnabled") val divineBedEnabled: Boolean = false,
    @SerializedName("divineBedPreset") val divineBedPreset: DivineBedPreset = DivineBedPreset.SACRED_TANPURA,
    @SerializedName("divineBedScale") val divineBedScale: DivineBedScale = DivineBedScale.C,
    @SerializedName("divineBedVolumePercent") val divineBedVolumePercent: Float = 22f,
    @SerializedName("divineBedAutoDuckDepthDb") val divineBedAutoDuckDepthDb: Float = 10f,
    @SerializedName("divineBedCustomTrackUri") val divineBedCustomTrackUri: String = "",
    @SerializedName("divineBedCustomTrackName") val divineBedCustomTrackName: String = "",
    @SerializedName("divineBedIncludeInRecording") val divineBedIncludeInRecording: Boolean = false,
    @SerializedName("studioRecorderFormat") val studioRecorderFormat: StudioRecorderFormat = StudioRecorderFormat.AAC_M4A,
    @SerializedName("studioRecorderSource") val studioRecorderSource: StudioRecorderSource = StudioRecorderSource.VOICE_ONLY,
    @SerializedName("studioRecorderVadSilenceSkip") val studioRecorderVadSilenceSkip: Boolean = false,
    @SerializedName("studioRecorderAutoRecordOnLive") val studioRecorderAutoRecordOnLive: Boolean = false,
    @SerializedName("studioRecorderRetention") val studioRecorderRetention: StudioRecorderRetention = StudioRecorderRetention.KEEP_LAST_50,
    @SerializedName("volumeButtonMode") val volumeButtonMode: LiveMicVolumeButtonMode = LiveMicVolumeButtonMode.UP_ON_DOWN_OFF,
    @SerializedName("lowLatencyMode") val lowLatencyMode: Boolean = false,
    @SerializedName("echoSuppressionPercent") val echoSuppressionPercent: Float = 75f,
    @SerializedName("proV2DefaultsApplied") val proV2DefaultsApplied: Boolean = true,
    @SerializedName("proV3DefaultsApplied") val proV3DefaultsApplied: Boolean = true,
    @SerializedName("part2DefaultsApplied") val part2DefaultsApplied: Boolean = true,
    @SerializedName("v119DefaultsApplied") val v119DefaultsApplied: Boolean = true
) {
    @Suppress("SENSELESS_COMPARISON", "UNCHECKED_CAST")
    fun sanitized(): LiveMicConfig {
        fun Float.safeRange(minVal: Float, maxVal: Float, fallback: Float): Float =
            (if (isFinite()) this else fallback).coerceIn(minVal, maxVal)

        val cleanPresetId = (activePresetId as String?)?.takeIf { it.isNotBlank() }
            ?: LiveMicPresetId.STAGE_DYNAMIC_PA.id
        val rawBands = (vocalBands as List<LiveMicBandConfig?>?)
        val defaults = defaultVocalBands()
        val cleanBands = if (rawBands != null && rawBands.size == defaults.size && rawBands.none { it == null }) {
            rawBands.mapIndexed { idx, band ->
                val b = band!!
                val def = defaults[idx]
                b.copy(
                    index = idx,
                    frequencyHz = if (b.frequencyHz.isFinite() && b.frequencyHz > 0f) b.frequencyHz else def.frequencyHz,
                    gainDb = if (b.gainDb.isFinite()) b.gainDb else 0f,
                    qFactor = if (b.qFactor.isFinite() && b.qFactor > 0f) b.qFactor else def.qFactor,
                    filterType = (b.filterType as EqFilterType?) ?: def.filterType
                ).clamped()
            }
        } else {
            defaults
        }

        // Legacy JSON created before Pro V2/V3/Part 2/v1.1.9 lacks defaults-applied flags (Gson sets missing primitive Boolean to false)
        val upgradeLegacyProV2 = !proV2DefaultsApplied
        val upgradeLegacyProV3 = !proV3DefaultsApplied
        val upgradeLegacyPart2 = !part2DefaultsApplied
        val upgradeLegacyV119 = !v119DefaultsApplied
        val isDryRef = cleanPresetId == LiveMicPresetId.STUDIO_DRY_REFERENCE.id
        val cleanMusicDuckMode = (musicDuckMode as LiveMicMusicDuckMode?) ?: LiveMicMusicDuckMode.VOICE_DUCK_SMOOTH
        val cleanBufferProfile = (bufferProfile as LiveMicBufferProfile?) ?: LiveMicBufferProfile.ULTRA_LOW_LATENCY
        val cleanVadSensitivity = (vadSensitivity as LiveMicVadSensitivity?) ?: LiveMicVadSensitivity.BALANCED
        val cleanInputKey = (preferredInputDeviceKey as String?)?.trim().orEmpty()
        val cleanOutputKey = (preferredOutputDeviceKey as String?)?.trim().orEmpty()
        val cleanDivinePreset = (divineBedPreset as DivineBedPreset?) ?: DivineBedPreset.SACRED_TANPURA
        val cleanDivineScale = (divineBedScale as DivineBedScale?) ?: DivineBedScale.C
        val cleanCustomUri = (divineBedCustomTrackUri as String?)?.trim().orEmpty()
        val cleanCustomName = (divineBedCustomTrackName as String?)?.trim().orEmpty()
        val cleanRecFormat = (studioRecorderFormat as StudioRecorderFormat?) ?: StudioRecorderFormat.AAC_M4A
        val cleanRecSource = (studioRecorderSource as StudioRecorderSource?) ?: StudioRecorderSource.VOICE_ONLY
        val cleanRecRetention = (studioRecorderRetention as StudioRecorderRetention?) ?: StudioRecorderRetention.KEEP_LAST_50
        val cleanVolBtnMode = (volumeButtonMode as LiveMicVolumeButtonMode?) ?: LiveMicVolumeButtonMode.UP_ON_DOWN_OFF

        return copy(
            activePresetId = cleanPresetId,
            masterGainDb = masterGainDb.safeRange(-12f, 18f, 5.0f),
            voiceBassBoostPercent = voiceBassBoostPercent.safeRange(0f, 100f, 68f),
            subHarmonicVoiceBassPercent = subHarmonicVoiceBassPercent.safeRange(0f, 100f, 52f),
            vocalClarityPresencePercent = vocalClarityPresencePercent.safeRange(0f, 100f, 56f),
            trebleAirPercent = trebleAirPercent.safeRange(0f, 100f, 40f),
            lowCutHpfHz = lowCutHpfHz.safeRange(40f, 160f, 68f),
            deMudCutPercent = deMudCutPercent.safeRange(0f, 100f, 66f),
            vocalBands = cleanBands,
            noiseGateThresholdDbfs = noiseGateThresholdDbfs.safeRange(-68f, -20f, -37f),
            neuralDenoiseStrengthPercent = neuralDenoiseStrengthPercent.safeRange(0f, 100f, 64f),
            feedbackSensitivityPercent = feedbackSensitivityPercent.safeRange(0f, 100f, 88f),
            compressorPunchPercent = compressorPunchPercent.safeRange(0f, 100f, 52f),
            deEsserPercent = deEsserPercent.safeRange(0f, 100f, 46f),
            reverbRoom = (reverbRoom as LiveMicReverbRoom?) ?: LiveMicReverbRoom.OFF,
            reverbMixPercent = reverbMixPercent.safeRange(0f, 100f, 0f),
            reverbDecayPercent = reverbDecayPercent.safeRange(0f, 100f, 30f),
            echoDelayMs = echoDelayMs.safeRange(50f, 480f, 185f),
            echoFeedbackPercent = echoFeedbackPercent.safeRange(0f, 75f, 24f),
            echoMixPercent = echoMixPercent.safeRange(0f, 100f, 0f),
            stereoWidenerPercent = stereoWidenerPercent.safeRange(0f, 100f, 0f),
            inputSource = (inputSource as LiveMicInputSource?) ?: LiveMicInputSource.VOICE_PERFORMANCE_LOW_LATENCY,
            capsulePreference = (capsulePreference as LiveMicCapsulePreference?) ?: LiveMicCapsulePreference.AUTO_BUILTIN_PRIMARY,
            bufferProfile = cleanBufferProfile,
            concertAntiEchoEnabled = if (upgradeLegacyProV2) true else concertAntiEchoEnabled,
            aiAdaptiveVocalEnabled = if (upgradeLegacyProV2) !isDryRef else aiAdaptiveVocalEnabled,
            whisperSensitivePickupEnabled = if (upgradeLegacyProV2) !isDryRef else whisperSensitivePickupEnabled,
            whisperBoostDb = if (upgradeLegacyProV2) 14.0f else whisperBoostDb.safeRange(0f, 20f, 14.0f),
            crowdVoiceIsolationEnabled = if (upgradeLegacyProV3) !isDryRef else crowdVoiceIsolationEnabled,
            crowdIsolationStrengthPercent = if (upgradeLegacyProV3) 78f else crowdIsolationStrengthPercent.safeRange(0f, 100f, 78f),
            hardwareButtonControlEnabled = if (upgradeLegacyProV2) true else hardwareButtonControlEnabled,
            lockScreenAnimationEnabled = if (upgradeLegacyProV2) true else lockScreenAnimationEnabled,
            musicDuckMode = cleanMusicDuckMode,
            musicResumeDelayMs = if (upgradeLegacyProV2) 1500f else musicResumeDelayMs.safeRange(800f, 3500f, 1500f),
            ultraBatterySaverEnabled = if (upgradeLegacyProV2) true else ultraBatterySaverEnabled,
            preferredInputDeviceKey = cleanInputKey,
            preferredOutputDeviceKey = cleanOutputKey,
            vadSensitivity = cleanVadSensitivity,
            inFrontOfSpeakerMaxAntiFeedback = inFrontOfSpeakerMaxAntiFeedback,
            divineBedEnabled = if (upgradeLegacyPart2) false else divineBedEnabled,
            divineBedPreset = cleanDivinePreset,
            divineBedScale = cleanDivineScale,
            divineBedVolumePercent = if (upgradeLegacyPart2) 22f else divineBedVolumePercent.safeRange(0f, 100f, 22f),
            divineBedAutoDuckDepthDb = if (upgradeLegacyPart2) 10f else divineBedAutoDuckDepthDb.safeRange(4f, 18f, 10f),
            divineBedCustomTrackUri = cleanCustomUri,
            divineBedCustomTrackName = cleanCustomName,
            divineBedIncludeInRecording = if (upgradeLegacyPart2) false else divineBedIncludeInRecording,
            studioRecorderFormat = cleanRecFormat,
            studioRecorderSource = cleanRecSource,
            studioRecorderVadSilenceSkip = if (upgradeLegacyPart2) false else studioRecorderVadSilenceSkip,
            studioRecorderAutoRecordOnLive = if (upgradeLegacyPart2) false else studioRecorderAutoRecordOnLive,
            studioRecorderRetention = cleanRecRetention,
            volumeButtonMode = cleanVolBtnMode,
            lowLatencyMode = if (upgradeLegacyV119) false else lowLatencyMode,
            echoSuppressionPercent = if (upgradeLegacyV119) 75f else echoSuppressionPercent.safeRange(0f, 100f, 75f),
            proV2DefaultsApplied = true,
            proV3DefaultsApplied = true,
            part2DefaultsApplied = true,
            v119DefaultsApplied = true
        )
    }

    companion object {
        val VOCAL_BAND_FREQUENCIES = floatArrayOf(85f, 230f, 1200f, 3500f, 10000f)
        val VOCAL_BAND_LABELS = listOf("85 Hz Chest", "230 Hz Anti-Mud", "1.2 kHz Body", "3.5 kHz Presence", "10 kHz Silk Air")

        fun defaultVocalBands(): List<LiveMicBandConfig> = vocalBandsWithGains(0f, 0f, 0f, 0f, 0f)

        fun vocalBandsWithGains(
            chest85Db: Float,
            mud230Db: Float,
            body1200Db: Float,
            presence3500Db: Float,
            air10000Db: Float
        ): List<LiveMicBandConfig> = listOf(
            LiveMicBandConfig(0, 85f, chest85Db, 0.85f, EqFilterType.LOW_SHELF).clamped(),
            LiveMicBandConfig(1, 230f, mud230Db, 1.35f, EqFilterType.PEAK).clamped(),
            LiveMicBandConfig(2, 1200f, body1200Db, 1.15f, EqFilterType.PEAK).clamped(),
            LiveMicBandConfig(3, 3500f, presence3500Db, 1.25f, EqFilterType.PEAK).clamped(),
            LiveMicBandConfig(4, 10000f, air10000Db, 0.85f, EqFilterType.HIGH_SHELF).clamped()
        )
    }
}

data class PersistedDspConfig(
    @SerializedName("dspEnabled") val dspEnabled: Boolean = true,
    @SerializedName("attachGlobalMix") val attachGlobalMix: Boolean = true,
    @SerializedName("activePresetId") val activePresetId: String = "harman_over_ear_2018",
    @SerializedName("isModifiedFromPreset") val isModifiedFromPreset: Boolean = false,
    @SerializedName("bands") val bands: List<EqBandConfig> = defaultFlatBands(),
    @SerializedName("preampDb") val preampDb: Float = 0.0f,
    @SerializedName("autoPreamp") val autoPreamp: Boolean = true,
    @SerializedName("bassBoostPercent") val bassBoostPercent: Float = 0.0f,
    @SerializedName("virtualizerPercent") val virtualizerPercent: Float = 0.0f,
    @SerializedName("orbit3dEnabled") val orbit3dEnabled: Boolean = false,
    @SerializedName("orbit3dSpeedHz") val orbit3dSpeedHz: Float = 0.14f,
    @SerializedName("orbit3dDepthPercent") val orbit3dDepthPercent: Float = 80.0f,
    @SerializedName("stereoBalance") val stereoBalance: Float = 0.0f,
    @SerializedName("limiterEnabled") val limiterEnabled: Boolean = true,
    @SerializedName("mbcEnabled") val mbcEnabled: Boolean = true,
    @SerializedName("stageMode") val stageMode: EqStageMode = EqStageMode.DUAL_PRE_POST,
    @SerializedName("permanentBackgroundMode") val permanentBackgroundMode: Boolean = true,
    @SerializedName("ultraLowBatteryMode") val ultraLowBatteryMode: Boolean = true,
    @SerializedName("callClarityEnabled") val callClarityEnabled: Boolean = true,
    @SerializedName("uiSoundsEnabled") val uiSoundsEnabled: Boolean = true,
    @SerializedName("autoPreviewOnPresetTap") val autoPreviewOnPresetTap: Boolean = false,
    @SerializedName("stealthNotificationMode") val stealthNotificationMode: Boolean = true,
    @SerializedName("backgroundTheme") val backgroundTheme: AppBackgroundTheme = AppBackgroundTheme.STUDIO_OBSIDIAN,
    @SerializedName("customBackgroundPrimaryArgb") val customBackgroundPrimaryArgb: Long = 0xFF0A101DL,
    @SerializedName("customBackgroundSecondaryArgb") val customBackgroundSecondaryArgb: Long = 0xFF1A0B2EL,
    @SerializedName("customBackgroundSolidOnly") val customBackgroundSolidOnly: Boolean = false,
    @SerializedName("customThemeAccentArgb") val customThemeAccentArgb: Long = 0xFF00E5FFL,
    @SerializedName("visualizerEnabled") val visualizerEnabled: Boolean = true,
    @SerializedName("visualizerStyle") val visualizerStyle: VisualizerStyle = VisualizerStyle.CLASSIC_BARS,
    @SerializedName("visualizerPalette") val visualizerPalette: VisualizerPalette = VisualizerPalette.MATCH_THEME,
    @SerializedName("visualizerSensitivity") val visualizerSensitivity: Float = 1.15f,
    @SerializedName("visualizerSmoothing") val visualizerSmoothing: Float = 0.55f,
    @SerializedName("visualizerSyntheticFallback") val visualizerSyntheticFallback: Boolean = false,
    @SerializedName("edgeLightingEnabled") val edgeLightingEnabled: Boolean = false,
    @SerializedName("edgeOverlayOverOtherApps") val edgeOverlayOverOtherApps: Boolean = false,
    @SerializedName("edgeTriggerMode") val edgeTriggerMode: EdgeTriggerMode = EdgeTriggerMode.FULL_SPECTRUM,
    @SerializedName("edgeThicknessDp") val edgeThicknessDp: Float = 2.6f,
    @SerializedName("edgeCornerRadiusDp") val edgeCornerRadiusDp: Float = 0.0f,
    @SerializedName("edgeGlowBlurDp") val edgeGlowBlurDp: Float = 12.0f,
    @SerializedName("edgeOpacity") val edgeOpacity: Float = 0.85f,
    @SerializedName("edgePulseSensitivity") val edgePulseSensitivity: Float = 1.15f,
    @SerializedName("edgeSpeed") val edgeSpeed: Float = 1.0f,
    @SerializedName("edgeColorTheme") val edgeColorTheme: EdgeColorTheme = EdgeColorTheme.ADAPTIVE_THEME,
    @SerializedName("edgeCustomColorArgb") val edgeCustomColorArgb: Long = 0xFF00E5FFL,
    @SerializedName("edgeCustomStop2Argb") val edgeCustomStop2Argb: Long = 0xFFFF2E93L,
    @SerializedName("edgeCustomStop3Argb") val edgeCustomStop3Argb: Long = 0xFF00E676L,
    @SerializedName("edgeUseThreeStops") val edgeUseThreeStops: Boolean = true,
    @SerializedName("edgeBassColorArgb") val edgeBassColorArgb: Long = 0xFFFF1744L,
    @SerializedName("edgeVocalColorArgb") val edgeVocalColorArgb: Long = 0xFF00E5FFL,
    @SerializedName("autoDeviceSwitch") val autoDeviceSwitch: Boolean = true,
    @SerializedName("autoGenrePresetMode") val autoGenrePresetMode: Boolean = false,
    @SerializedName("aiAdaptivePresetMode") val aiAdaptivePresetMode: Boolean = false,
    @SerializedName("devicePresetMap") val devicePresetMap: Map<String, String> = mapOf(
        OutputDeviceProfile.SPEAKER.key to OutputDeviceProfile.SPEAKER.defaultPresetId,
        OutputDeviceProfile.WIRED_HEADPHONES.key to OutputDeviceProfile.WIRED_HEADPHONES.defaultPresetId,
        OutputDeviceProfile.BLUETOOTH.key to OutputDeviceProfile.BLUETOOTH.defaultPresetId
    ),
    @SerializedName("deviceProfileMemory") val deviceProfileMemory: Map<String, DeviceAudioMemory> = emptyMap(),
    @SerializedName("customPresets") val customPresets: List<EqPreset> = emptyList(),
    @SerializedName("dolbyAlertDismissed") val dolbyAlertDismissed: Boolean = false,
    @SerializedName("binaural3dEnabled") val binaural3dEnabled: Boolean = false,
    @SerializedName("binauralRoomSizePercent") val binauralRoomSizePercent: Float = 40.0f,
    @SerializedName("binauralSurroundIntensityPercent") val binauralSurroundIntensityPercent: Float = 60.0f,
    @SerializedName("subBassPunchPercent") val subBassPunchPercent: Float = 0.0f,
    @SerializedName("fidelityEnhancerPercent") val fidelityEnhancerPercent: Float = 0.0f,
    @SerializedName("nightModeEnabled") val nightModeEnabled: Boolean = false,
    @SerializedName("karaokeVocalRemoverEnabled") val karaokeVocalRemoverEnabled: Boolean = false,
    @SerializedName("karaokeStrengthPercent") val karaokeStrengthPercent: Float = 85.0f,
    @SerializedName("autoEqProfileId") val autoEqProfileId: String? = null,
    @SerializedName("hasCompletedOnboarding") val hasCompletedOnboarding: Boolean = false,
    @SerializedName("schemaVersion") val schemaVersion: Int = 10,
    @SerializedName("volumeBoostDb") val volumeBoostDb: Float = 0.0f,
    @SerializedName("speakerHighPassHz") val speakerHighPassHz: Float = 0.0f,
    @SerializedName("smartIdleAutoOffEnabled") val smartIdleAutoOffEnabled: Boolean = true,
    @SerializedName("smartIdleTimeoutMinutes") val smartIdleTimeoutMinutes: Int = DspConstants.DEFAULT_IDLE_TIMEOUT_MINUTES,
    @SerializedName("bluetoothAutoPresetEnabled") val bluetoothAutoPresetEnabled: Boolean = true,
    @SerializedName("bluetoothBindings") val bluetoothBindings: List<BluetoothDeviceBinding> = emptyList(),
    @SerializedName("activeBoundBluetoothKey") val activeBoundBluetoothKey: String? = null,
    @SerializedName("preBluetoothPresetId") val preBluetoothPresetId: String? = null,
    @SerializedName("preBluetoothAutoEqId") val preBluetoothAutoEqId: String? = null,
    @SerializedName("perAppEqEnabled") val perAppEqEnabled: Boolean = false,
    @SerializedName("perAppProfiles") val perAppProfiles: List<AppEqProfile> = emptyList(),
    @SerializedName("favoritePresetIds") val favoritePresetIds: List<String> = DspConstants.DEFAULT_FAVORITE_PRESET_IDS,
    @SerializedName("quickTileTapMode") val quickTileTapMode: QuickTileTapMode = QuickTileTapMode.CYCLE_FAVORITES_AND_OFF,
    @SerializedName("aiControlMode") val aiControlMode: AiControlMode = AiControlMode.MANUAL_CUSTOM,
    @SerializedName("adaptiveNoiseCompensationOptIn") val adaptiveNoiseCompensationOptIn: Boolean = false,
    @SerializedName("trackSmartMemoryEnabled") val trackSmartMemoryEnabled: Boolean = true,
    @SerializedName("cinemaNightDialogueBoostEnabled") val cinemaNightDialogueBoostEnabled: Boolean = false,
    @SerializedName("callNeuralDenoiseEnabled") val callNeuralDenoiseEnabled: Boolean = true,
    @SerializedName("floatingMiniPillEnabled") val floatingMiniPillEnabled: Boolean = false,
    @SerializedName("externalAutomationEnabled") val externalAutomationEnabled: Boolean = false,
    @SerializedName("gamingFpsMode") val gamingFpsMode: com.equiliser.dsp.audio.power.GamingFpsModeState = com.equiliser.dsp.audio.power.GamingFpsModeState(),
    @SerializedName("carMode") val carMode: com.equiliser.dsp.audio.power.CarModeState = com.equiliser.dsp.audio.power.CarModeState(),
    @SerializedName("ambientMixer") val ambientMixer: com.equiliser.dsp.audio.power.AmbientMixerState = com.equiliser.dsp.audio.power.AmbientMixerState(),
    @SerializedName("earHealthMaxDbLockEnabled") val earHealthMaxDbLockEnabled: Boolean = false,
    @SerializedName("earHealthMaxBoostDb") val earHealthMaxBoostDb: Float = 3.0f,
    @SerializedName("proPeqEnabled") val proPeqEnabled: Boolean = false,
    @SerializedName("proPeqBands") val proPeqBands: List<EqBandConfig> = defaultProPeqBands16(),
    @SerializedName("phaseMode") val phaseMode: EqPhaseMode = EqPhaseMode.MINIMUM_PHASE,
    @SerializedName("studioSpatialFx") val studioSpatialFx: com.equiliser.dsp.audio.dsp.spatial.StudioSpatialFxState = com.equiliser.dsp.audio.dsp.spatial.StudioSpatialFxState(),
    @SerializedName("bikeMode") val bikeMode: com.equiliser.dsp.audio.power.BikeModeState = com.equiliser.dsp.audio.power.BikeModeState(),
    @SerializedName("coreDspV2Enabled") val coreDspV2Enabled: Boolean = false,
    @SerializedName("isSimpleMode") val isSimpleMode: Boolean = true,
    @SerializedName("appOperatingMode") val appOperatingMode: AppOperatingMode = AppOperatingMode.MUSIC_EQ,
    @SerializedName("liveMicConfig") val liveMicConfig: LiveMicConfig = LiveMicConfig()
) {
    val isAutoOrAiActive: Boolean
        get() = autoGenrePresetMode || aiAdaptivePresetMode ||
            aiControlMode == AiControlMode.AUTONOMOUS_AI_AUTOPILOT ||
            aiControlMode == AiControlMode.HYBRID_GUIDED_AI

    fun effectiveEqBands(): List<EqBandConfig> =
        if (proPeqEnabled && proPeqBands.size == 16) proPeqBands else bands

    companion object {
        fun defaultFlatBands(): List<EqBandConfig> =
            DspConstants.ISO_FREQUENCIES.mapIndexed { idx, freq ->
                EqBandConfig(
                    index = idx,
                    frequencyHz = freq,
                    gainDb = 0.0f,
                    qFactor = DspConstants.DEFAULT_Q_FACTOR,
                    enabled = true,
                    filterType = EqFilterType.PEAK
                )
            }

        fun defaultProPeqBands16(): List<EqBandConfig> =
            DspConstants.PRO_PEQ_FREQUENCIES.mapIndexed { idx, freq ->
                val defaultType = when (idx) {
                    0 -> EqFilterType.LOW_SHELF
                    15 -> EqFilterType.HIGH_SHELF
                    else -> EqFilterType.PEAK
                }
                EqBandConfig(
                    index = idx,
                    frequencyHz = freq,
                    gainDb = 0.0f,
                    qFactor = DspConstants.DEFAULT_Q_FACTOR,
                    enabled = true,
                    filterType = defaultType
                )
            }
    }
}

data class EquiliserBackupPayload(
    @SerializedName("version") val version: Int = 7,
    @SerializedName("exportedAtEpochMs") val exportedAtEpochMs: Long = System.currentTimeMillis(),
    @SerializedName("activePresetId") val activePresetId: String,
    @SerializedName("autoDeviceSwitch") val autoDeviceSwitch: Boolean,
    @SerializedName("devicePresetMap") val devicePresetMap: Map<String, String>,
    @SerializedName("deviceProfileMemory") val deviceProfileMemory: Map<String, DeviceAudioMemory> = emptyMap(),
    @SerializedName("favoritePresetIds") val favoritePresetIds: List<String> = emptyList(),
    @SerializedName("customPresets") val customPresets: List<EqPreset>,
    @SerializedName("bluetoothBindings") val bluetoothBindings: List<BluetoothDeviceBinding> = emptyList(),
    @SerializedName("perAppProfiles") val perAppProfiles: List<AppEqProfile> = emptyList(),
    @SerializedName("currentConfig") val currentConfig: PersistedDspConfig? = null
)

data class EquiliserPresetSharePayload(
    @SerializedName("format") val format: String = "equiliser_pro_preset",
    @SerializedName("version") val version: Int = 1,
    @SerializedName("exportedAtEpochMs") val exportedAtEpochMs: Long = System.currentTimeMillis(),
    @SerializedName("preset") val preset: EqPreset
)

data class BackupRestoreSummary(
    val customPresetsCount: Int,
    val bluetoothBindingsCount: Int,
    val perAppRulesCount: Int
)
