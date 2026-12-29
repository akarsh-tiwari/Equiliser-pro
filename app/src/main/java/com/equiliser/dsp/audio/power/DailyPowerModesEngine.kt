package com.equiliser.dsp.audio.power

import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.OutputDeviceProfile
import com.google.gson.annotations.SerializedName
import kotlin.math.abs

enum class GamingFpsGameProfile(
    val id: String,
    val displayName: String,
    val footstepBoostDb: Float,
    val gunshotThresholdDbfs: Float,
    val gunshotAttackMs: Float,
    val gunshotReleaseMs: Float,
    val lowEndTrimDb: Float
) {
    @SerializedName("BGMI")
    BGMI(
        id = "bgmi",
        displayName = "BGMI / PUBG Mobile",
        footstepBoostDb = 4.5f,
        gunshotThresholdDbfs = -9.5f,
        gunshotAttackMs = 0.5f,
        gunshotReleaseMs = 45.0f,
        lowEndTrimDb = -3.0f
    ),

    @SerializedName("CODM")
    CODM(
        id = "codm",
        displayName = "COD Mobile",
        footstepBoostDb = 5.0f,
        gunshotThresholdDbfs = -10.0f,
        gunshotAttackMs = 0.4f,
        gunshotReleaseMs = 40.0f,
        lowEndTrimDb = -3.5f
    ),

    @SerializedName("TACTICAL_FPS")
    TACTICAL_FPS(
        id = "tactical_fps",
        displayName = "Tactical FPS (Val / CS)",
        footstepBoostDb = 4.0f,
        gunshotThresholdDbfs = -8.5f,
        gunshotAttackMs = 0.5f,
        gunshotReleaseMs = 50.0f,
        lowEndTrimDb = -2.5f
    )
}

data class GamingFpsModeState(
    @SerializedName("enabled") val enabled: Boolean = false,
    @SerializedName("profile") val profile: GamingFpsGameProfile = GamingFpsGameProfile.BGMI,
    @SerializedName("footstepBoostDb") val footstepBoostDb: Float = 4.5f,
    @SerializedName("gunshotLimiterEnabled") val gunshotLimiterEnabled: Boolean = true,
    @SerializedName("gunshotThresholdDbfs") val gunshotThresholdDbfs: Float = -9.5f,
    @SerializedName("gunshotAttackMs") val gunshotAttackMs: Float = 0.5f,
    @SerializedName("gunshotReleaseMs") val gunshotReleaseMs: Float = 45.0f
)

enum class CarRoadNoiseLevel(
    val displayName: String,
    val vocalBoostDb: Float,
    val punchBoostDb: Float,
    val highPassHz: Float
) {
    @SerializedName("CITY")
    CITY("City Cruise", vocalBoostDb = 2.5f, punchBoostDb = 2.0f, highPassHz = 45f),

    @SerializedName("HIGHWAY")
    HIGHWAY("Highway Road-Noise", vocalBoostDb = 4.0f, punchBoostDb = 3.0f, highPassHz = 55f),

    @SerializedName("OPEN_CABIN")
    OPEN_CABIN("Windows Down / Rough Road", vocalBoostDb = 5.5f, punchBoostDb = 3.5f, highPassHz = 65f),

    @SerializedName("METRO_TRANSIT")
    METRO_TRANSIT("Metro / Train Commute", vocalBoostDb = 4.5f, punchBoostDb = 2.0f, highPassHz = 70f)
}

data class CarModeState(
    @SerializedName("enabled") val enabled: Boolean = false,
    @SerializedName("autoActivateOnCarBluetooth") val autoActivateOnCarBluetooth: Boolean = true,
    @SerializedName("autoActivatedByDeviceName") val autoActivatedByDeviceName: String? = null,
    @SerializedName("roadNoiseLevel") val roadNoiseLevel: CarRoadNoiseLevel = CarRoadNoiseLevel.HIGHWAY,
    @SerializedName("cabinPunchEnabled") val cabinPunchEnabled: Boolean = true
)

data class BikeModeState(
    @SerializedName("enabled") val enabled: Boolean = false,
    @SerializedName("windNoiseHpfHz") val windNoiseHpfHz: Float = 110f,
    @SerializedName("ambientAwarenessPassThrough") val ambientAwarenessPassThrough: Boolean = true,
    @SerializedName("helmetVocalBoostDb") val helmetVocalBoostDb: Float = 3.5f
)

data class PowerModeDspModifier(
    val bandOffsetsDb: FloatArray = FloatArray(10),
    val overrideHighPassHz: Float = 0f,
    val overrideLimiterThresholdDbfs: Float? = null,
    val overrideLimiterAttackMs: Float? = null,
    val overrideLimiterReleaseMs: Float? = null,
    val overrideLimiterRatio: Float? = null,
    val preampTrimDb: Float = 0f,
    val activeModeLabel: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PowerModeDspModifier) return false
        return bandOffsetsDb.contentEquals(other.bandOffsetsDb) &&
            overrideHighPassHz == other.overrideHighPassHz &&
            overrideLimiterThresholdDbfs == other.overrideLimiterThresholdDbfs &&
            overrideLimiterAttackMs == other.overrideLimiterAttackMs &&
            overrideLimiterReleaseMs == other.overrideLimiterReleaseMs &&
            overrideLimiterRatio == other.overrideLimiterRatio &&
            preampTrimDb == other.preampTrimDb &&
            activeModeLabel == other.activeModeLabel
    }

    override fun hashCode(): Int {
        var result = bandOffsetsDb.contentHashCode()
        result = 31 * result + overrideHighPassHz.hashCode()
        result = 31 * result + (overrideLimiterThresholdDbfs?.hashCode() ?: 0)
        result = 31 * result + (overrideLimiterAttackMs?.hashCode() ?: 0)
        result = 31 * result + (overrideLimiterReleaseMs?.hashCode() ?: 0)
        result = 31 * result + (overrideLimiterRatio?.hashCode() ?: 0)
        result = 31 * result + preampTrimDb.hashCode()
        result = 31 * result + (activeModeLabel?.hashCode() ?: 0)
        return result
    }
}

/**
 * Pure deterministic DSP modifier & detector for Part 6 Daily Power Modes:
 * - Gaming Footstep Boost (1.5–4 kHz) & Ultra-Fast Gunshot Limiter (BGMI / CODM / Tactical FPS)
 * - Car / Road-Noise Mode with Car Bluetooth head-unit auto-detection
 */
object DailyPowerModesEngine {

    private val CAR_BLUETOOTH_KEYWORDS = listOf(
        "car", "auto", "android auto", "carplay", "handsfreelink", "hfl",
        "sync", "mylink", "uconnect", "toyota", "honda", "hyundai", "kia",
        "maruti", "suzuki", "tata", "mahindra", "nexon", "creta", "seltos",
        "bmw", "audi", "mercedes", "mb bluetooth", "volkswagen", "vw ", "skoda",
        "ford", "chevrolet", "nissan", "mazda", "subaru", "jeep", "volvo",
        "lexus", "mg ", "renault", "pioneer", "kenwood", "alpine", "sony xav",
        "jvc ", "blaupunkt", "infotainment", "head unit", "carkit", "car kit",
        "bt-car", "multimedia"
    )

    private val NON_CAR_AUDIO_EXCLUSIONS = listOf(
        "airpods", "buds", "wh-1000", "wf-1000", "earpods", "headphone",
        "earbud", "iem", "neckband", "rockerz", "airdopes", "nirvana", "soundbar"
    )

    fun isCarBluetoothDeviceName(deviceName: String?): Boolean {
        val normalized = deviceName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        if (NON_CAR_AUDIO_EXCLUSIONS.any { normalized.contains(it) }) {
            return false
        }
        return CAR_BLUETOOTH_KEYWORDS.any { kw ->
            if (kw.endsWith(" ")) {
                normalized.startsWith(kw) || normalized.contains(" $kw")
            } else {
                normalized.contains(kw)
            }
        }
    }

    fun isCarBluetoothOutput(output: ConnectedAudioOutput): Boolean {
        if (output.profile != OutputDeviceProfile.BLUETOOTH) return false
        return isCarBluetoothDeviceName(output.rawProductName) ||
            isCarBluetoothDeviceName(output.deviceName)
    }

    /**
     * Computes composite 10-band ISO EQ offsets and ultra-fast limiter overrides
     * for Gaming FPS Mode and/or Car / Road-Noise Mode.
     *
     * ISO indices: 0=31Hz, 1=62Hz, 2=125Hz, 3=250Hz, 4=500Hz,
     * 5=1kHz, 6=2kHz, 7=4kHz, 8=8kHz, 9=16kHz.
     */
    fun computeModifier(
        gaming: GamingFpsModeState,
        car: CarModeState,
        earHealthMaxBoostLockEnabled: Boolean = false,
        bike: BikeModeState = BikeModeState()
    ): PowerModeDspModifier {
        val offsets = FloatArray(10)
        var highPass = 0f
        var limThresh: Float? = null
        var limAttack: Float? = null
        var limRelease: Float? = null
        var limRatio: Float? = null
        var label: String? = null

        if (gaming.enabled) {
            val boost = gaming.footstepBoostDb.coerceIn(0f, 6.5f)
            val lowTrim = gaming.profile.lowEndTrimDb.coerceIn(-6f, 0f)
            // Trim muddy sub-bass explosions so footsteps cut cleanly through the mix
            offsets[0] += lowTrim * 1.15f        // 31 Hz
            offsets[1] += lowTrim                // 62 Hz
            offsets[2] += lowTrim * 0.65f        // 125 Hz
            offsets[3] += -1.0f                  // 250 Hz explosion bloom cut
            offsets[4] += 0.2f                   // 500 Hz neutral body
            offsets[5] += boost * 0.45f          // 1 kHz footstep edge
            offsets[6] += boost * 1.00f          // 2 kHz primary footstep transient (1.5-3 kHz)
            offsets[7] += boost * 0.92f          // 4 kHz reload / grass / gravel cues (3-4.5 kHz)
            offsets[8] += boost * 0.25f          // 8 kHz directional air
            offsets[9] += -0.8f                  // 16 kHz tame harshness during long sessions

            highPass = maxOf(highPass, 50f)

            if (gaming.gunshotLimiterEnabled) {
                limThresh = gaming.gunshotThresholdDbfs.coerceIn(-16f, -3f)
                limAttack = gaming.gunshotAttackMs.coerceIn(0.2f, 2.0f)
                limRelease = gaming.gunshotReleaseMs.coerceIn(25f, 120f)
                limRatio = 24.0f
            }
            label = "FPS ${gaming.profile.displayName}"
        } else if (car.enabled) {
            val vocal = car.roadNoiseLevel.vocalBoostDb
            val punch = if (car.cabinPunchEnabled) car.roadNoiseLevel.punchBoostDb else 0f
            // Cut sub-55Hz cabin/engine rumble, boost mid-bass punch and 1-4kHz vocal intelligibility
            offsets[0] += -3.5f                  // 31 Hz road rumble cut
            offsets[1] += punch * 0.75f          // 62 Hz tight kick
            offsets[2] += punch * 1.00f          // 125 Hz road-masked punch
            offsets[3] += -1.2f                  // 250 Hz cabin resonance dip
            offsets[4] += 0.5f                   // 500 Hz warmth
            offsets[5] += vocal * 0.70f          // 1 kHz vocal core
            offsets[6] += vocal * 1.00f          // 2 kHz speech articulation
            offsets[7] += vocal * 0.85f          // 4 kHz road-noise vocal clarity
            offsets[8] += vocal * 0.45f          // 8 kHz crispness
            offsets[9] += 1.0f                   // 16 kHz cabin air

            highPass = maxOf(highPass, car.roadNoiseLevel.highPassHz)
            limThresh = -1.0f
            limAttack = 2.0f
            limRelease = 85.0f
            limRatio = 16.0f
            label = if (car.roadNoiseLevel == CarRoadNoiseLevel.METRO_TRANSIT) {
                "Transit Mode • ${car.roadNoiseLevel.displayName}"
            } else {
                "Car Mode • ${car.roadNoiseLevel.displayName}"
            }
        } else if (bike.enabled) {
            val vocal = bike.helmetVocalBoostDb.coerceIn(0f, 6.0f)
            val safeHpf = bike.windNoiseHpfHz.coerceIn(75f, 180f)
            // Aggressive wind-buffet HPF + helmet speech clarity + ambient traffic ceiling
            offsets[0] += -5.5f                  // 31 Hz helmet wind-buffet cut
            offsets[1] += -4.5f                  // 62 Hz low wind-noise cut
            offsets[2] += -2.5f                  // 125 Hz wind-boom attenuation
            offsets[3] += -0.8f                  // 250 Hz helmet resonance trim
            offsets[4] += 0.6f                   // 500 Hz speech body
            offsets[5] += vocal * 0.75f          // 1 kHz navigation/vocal core
            offsets[6] += vocal * 1.00f          // 2 kHz helmet clarity
            offsets[7] += vocal * 0.80f          // 4 kHz consonant edge
            offsets[8] += if (bike.ambientAwarenessPassThrough) -0.8f else 0.4f
            offsets[9] += -1.2f                  // 16 kHz reduce wind hiss

            highPass = maxOf(highPass, safeHpf)
            limThresh = if (bike.ambientAwarenessPassThrough) -2.5f else -1.0f
            limAttack = 1.5f
            limRelease = 75.0f
            limRatio = 18.0f
            label = "Bike / Wind Mode (${safeHpf.toInt()} Hz HPF)"
        }

        var peakBoost = 0f
        for (i in offsets.indices) {
            offsets[i] = offsets[i].coerceIn(-9f, 9f)
            if (offsets[i] > peakBoost) peakBoost = offsets[i]
        }

        // Preserve unity headroom so neither Gaming, Car, Transit, nor Bike mode clips the output bus
        val baseTrim = if (peakBoost > 0.5f) -(peakBoost * 0.55f).coerceAtMost(4.5f) else 0f
        val headroomTrim = if (bike.enabled && bike.ambientAwarenessPassThrough && !gaming.enabled && !car.enabled) {
            minOf(baseTrim, -2.0f)
        } else {
            baseTrim
        }
        if (earHealthMaxBoostLockEnabled) {
            val safeCeiling = -1.5f
            limThresh = if (limThresh != null) minOf(limThresh, safeCeiling) else safeCeiling
        }

        return PowerModeDspModifier(
            bandOffsetsDb = offsets,
            overrideHighPassHz = highPass,
            overrideLimiterThresholdDbfs = limThresh,
            overrideLimiterAttackMs = limAttack,
            overrideLimiterReleaseMs = limRelease,
            overrideLimiterRatio = limRatio,
            preampTrimDb = headroomTrim,
            activeModeLabel = label
        )
    }

    /**
     * Simulates instantaneous gunshot peak attenuation in dB for telemetry & unit tests.
     */
    fun computeGunshotSuppressionDb(
        transientPeakDbfs: Float,
        gaming: GamingFpsModeState
    ): Float {
        if (!gaming.enabled || !gaming.gunshotLimiterEnabled) return 0f
        val threshold = gaming.gunshotThresholdDbfs.coerceIn(-16f, -3f)
        val overshoot = transientPeakDbfs - threshold
        if (overshoot <= 0f) return 0f
        val ratio = 24.0f
        return -(overshoot * (1f - 1f / ratio)).coerceAtMost(24f)
    }

    fun isBandModifierNonZero(modifier: PowerModeDspModifier): Boolean {
        return modifier.bandOffsetsDb.any { abs(it) > 0.01f } ||
            modifier.overrideHighPassHz > 0f ||
            modifier.overrideLimiterThresholdDbfs != null
    }
}
