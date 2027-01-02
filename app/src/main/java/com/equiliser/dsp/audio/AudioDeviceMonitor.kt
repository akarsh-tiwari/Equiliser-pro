package com.equiliser.dsp.audio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.OutputDeviceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val ANONYMIZED_BT_MAC_ADDRESS = "02:00:00:00:00:00"

fun ConnectedAudioOutput.memoryKey(): String =
    "${profile.key}:${deviceName.trim().lowercase()}"

fun ConnectedAudioOutput.macMemoryKey(): String? {
    val cleanMac = bluetoothAddress
        ?.trim()
        ?.uppercase()
        ?.takeIf { it.isNotBlank() && it != ANONYMIZED_BT_MAC_ADDRESS && !it.startsWith("NAME:") }
        ?: return null
    return "${profile.key}:MAC:$cleanMac"
}

fun ConnectedAudioOutput.nameMemoryKey(): String {
    val cleanName = rawProductName
        .ifBlank { deviceName }
        .removePrefix("Bluetooth • ")
        .removePrefix("USB-C • ")
        .trim()
        .lowercase()
    return "${profile.key}:NAME:$cleanName"
}

/**
 * Pure-Kotlin route-to-preset resolver using AudioDeviceInfo.getType(),
 * BluetoothClass.Device constants, and word-boundary device name keywords.
 */
object OutputRoutePresetResolver {
    // AudioDeviceInfo.TYPE_* constants
    const val TYPE_BUILTIN_EARPIECE = 1
    const val TYPE_BUILTIN_SPEAKER = 2
    const val TYPE_WIRED_HEADSET = 3
    const val TYPE_WIRED_HEADPHONES = 4
    const val TYPE_LINE_ANALOG = 5
    const val TYPE_LINE_DIGITAL = 6
    const val TYPE_BLUETOOTH_SCO = 7
    const val TYPE_BLUETOOTH_A2DP = 8
    const val TYPE_HDMI = 9
    const val TYPE_HDMI_ARC = 10
    const val TYPE_USB_DEVICE = 11
    const val TYPE_USB_ACCESSORY = 12
    const val TYPE_USB_HEADSET = 22
    const val TYPE_BUILTIN_SPEAKER_SAFE = 24
    const val TYPE_BLE_HEADSET = 26
    const val TYPE_BLE_SPEAKER = 27
    const val TYPE_HDMI_EARC = 29
    const val TYPE_BLE_BROADCAST = 30

    fun isBluetoothMediaOutputType(rawDeviceType: Int): Boolean {
        return rawDeviceType == TYPE_BLUETOOTH_A2DP ||
            rawDeviceType == TYPE_BLE_SPEAKER ||
            rawDeviceType == TYPE_BLE_HEADSET ||
            rawDeviceType == TYPE_BLE_BROADCAST
    }

    fun isExternalMediaOutputType(rawDeviceType: Int): Boolean {
        return isBluetoothMediaOutputType(rawDeviceType) ||
            rawDeviceType == TYPE_WIRED_HEADSET ||
            rawDeviceType == TYPE_WIRED_HEADPHONES ||
            rawDeviceType == TYPE_LINE_ANALOG ||
            rawDeviceType == TYPE_LINE_DIGITAL ||
            rawDeviceType == TYPE_USB_DEVICE ||
            rawDeviceType == TYPE_USB_ACCESSORY ||
            rawDeviceType == TYPE_USB_HEADSET ||
            rawDeviceType == TYPE_HDMI ||
            rawDeviceType == TYPE_HDMI_ARC ||
            rawDeviceType == TYPE_HDMI_EARC
    }

    // BluetoothClass.Device constants
    const val BT_CLASS_WEARABLE_HEADSET = 0x0404
    const val BT_CLASS_LOUDSPEAKER = 0x0414
    const val BT_CLASS_HEADPHONES = 0x0418
    const val BT_CLASS_PORTABLE_AUDIO = 0x041C
    const val BT_CLASS_CAR_AUDIO = 0x0420
    const val BT_CLASS_HIFI_AUDIO = 0x0428

    // Built-in output preset IDs
    const val PRESET_SPEAKER = "speaker_unified"
    const val PRESET_HOME_THEATER = "speaker_home_theater"
    const val PRESET_PARTY_SPEAKER = "speaker_party"
    const val PRESET_SMALL_SPEAKER = "speaker_small_clarity"
    const val PRESET_OVER_EAR_HEADPHONES = "harman_over_ear_2018"
    const val PRESET_BT_EARBUDS = "harman_ie_tws"

    private val HOME_THEATER_NAME_REGEX = Regex(
        """\b(sound\s?bar|home\s?theat(er|re)|theat(er|re)|cinema|tv|arc|earc|avr|receiver|surround|dolby|atmos|beam|ht-[a-z0-9]+)\b""",
        RegexOption.IGNORE_CASE
    )
    private val PARTY_SPEAKER_NAME_REGEX = Regex(
        """\b(party\s?box|party|boom\s?box|boom|dj|xtreme|megaboom|karaoke|pa\s?system|subwoofer|sub|w-king|bass\s?box|gig)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SMALL_SPEAKER_NAME_REGEX = Regex(
        """\b(mini|clip|pocket|micro|nano|tiny|small|compact|pill|wonderboom|go\s?\d?|flip\s?\d?|travel)\b""",
        RegexOption.IGNORE_CASE
    )
    private val BUILTIN_SPEAKER_NAME_REGEX = Regex(
        """\b(built-in|builtin|phone\s?speaker|internal\s?speaker)\b""",
        RegexOption.IGNORE_CASE
    )
    private val OVER_EAR_NAME_REGEX = Regex(
        """\b(headphone(s)?|over-?ear|wh-\d+|hd\s?\d{3}|m\d0x|qc\s?\d+|studio\s?pro|monitor)\b""",
        RegexOption.IGNORE_CASE
    )
    private val EARPHONE_TWS_NAME_REGEX = Regex(
        """\b(tws|earbud(s)?|buds?\d*|airpods?|pods?|airdopes?|earphone(s)?|in-?ear|neckband|rockerz|bullets?|nord\s?buds|enco|freebuds?|galaxy\s?buds|pixel\s?buds|headset|headphone(s)?|wf-\d+|wh-\d+|hands-?free)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SPEAKER_EXPLICIT_NAME_REGEX = Regex(
        """\b(speaker|sound\s?bar|party\s?box|boom\s?box|woofer|subwoofer|home\s?theat(er|re)|cinema|tv|pa\s?system|jbl\s?(flip|charge|xtreme|boombox|partybox|go|clip|pulse)|marshall|sonos|bose\s?soundlink|stone\s?\d+|zeb-?county|tribit|anker\s?soundcore|megaphone|car\s?audio|my\s?car|car\s?bt)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Accurately distinguishes TWS earbuds / earphones / headsets from external loudspeakers so
     * TWS earbuds are never misclassified as a Bluetooth speaker.
     */
    fun isLikelyEarphoneOrHeadset(
        rawDeviceType: Int,
        deviceName: String?,
        bluetoothDeviceClass: Int? = null
    ): Boolean {
        val cleanName = deviceName
            ?.removePrefix("Bluetooth • ")
            ?.removePrefix("USB-C • ")
            ?.removePrefix("Wired • ")
            ?.trim()
            .orEmpty()

        if (cleanName.isNotEmpty()) {
            if (SPEAKER_EXPLICIT_NAME_REGEX.containsMatchIn(cleanName) ||
                HOME_THEATER_NAME_REGEX.containsMatchIn(cleanName) ||
                PARTY_SPEAKER_NAME_REGEX.containsMatchIn(cleanName)
            ) {
                return false
            }
            if (EARPHONE_TWS_NAME_REGEX.containsMatchIn(cleanName) ||
                OVER_EAR_NAME_REGEX.containsMatchIn(cleanName)
            ) {
                return true
            }
        }

        if (bluetoothDeviceClass != null) {
            when (bluetoothDeviceClass) {
                BT_CLASS_WEARABLE_HEADSET, BT_CLASS_HEADPHONES -> return true
                BT_CLASS_LOUDSPEAKER, BT_CLASS_HIFI_AUDIO, BT_CLASS_PORTABLE_AUDIO, BT_CLASS_CAR_AUDIO -> return false
            }
        }

        return when (rawDeviceType) {
            TYPE_BLE_HEADSET, TYPE_WIRED_HEADSET -> true
            TYPE_BLE_SPEAKER, TYPE_HDMI, TYPE_HDMI_ARC, TYPE_HDMI_EARC, TYPE_LINE_ANALOG, TYPE_LINE_DIGITAL -> false
            else -> false
        }
    }

    /**
     * Returns true if the output device is likely an external speaker/PA/soundbar/AUX speaker
     * rather than an earphone/TWS or internal phone speaker.
     */
    fun isLikelyExternalSpeaker(
        rawDeviceType: Int,
        deviceName: String?,
        bluetoothDeviceClass: Int? = null
    ): Boolean {
        if (!isExternalMediaOutputType(rawDeviceType)) return false
        return !isLikelyEarphoneOrHeadset(rawDeviceType, deviceName, bluetoothDeviceClass)
    }

    fun resolvePresetId(output: ConnectedAudioOutput): String {
        val candidateName = output.rawProductName.ifBlank { output.deviceName }
        return resolvePresetId(
            profile = output.profile,
            rawDeviceType = output.rawDeviceType,
            deviceName = candidateName,
            bluetoothDeviceClass = output.bluetoothDeviceClass
        )
    }

    fun resolvePresetId(
        profile: OutputDeviceProfile,
        rawDeviceType: Int,
        deviceName: String?,
        bluetoothDeviceClass: Int? = null
    ): String {
        val normalizedName = deviceName
            ?.removePrefix("Bluetooth • ")
            ?.removePrefix("USB-C • ")
            ?.trim()
            .orEmpty()

        // 1. Explicit device-name keywords take highest precedence for automatic classification
        if (normalizedName.isNotEmpty()) {
            when {
                HOME_THEATER_NAME_REGEX.containsMatchIn(normalizedName) -> return PRESET_HOME_THEATER
                PARTY_SPEAKER_NAME_REGEX.containsMatchIn(normalizedName) -> return PRESET_PARTY_SPEAKER
                SMALL_SPEAKER_NAME_REGEX.containsMatchIn(normalizedName) -> return PRESET_SMALL_SPEAKER
                BUILTIN_SPEAKER_NAME_REGEX.containsMatchIn(normalizedName) -> return PRESET_SPEAKER
                profile != OutputDeviceProfile.SPEAKER &&
                    OVER_EAR_NAME_REGEX.containsMatchIn(normalizedName) -> return PRESET_OVER_EAR_HEADPHONES
            }
        }

        // 2. HDMI ARC / eARC / HDMI always routes to HOME THEATER
        if (rawDeviceType == TYPE_HDMI_ARC || rawDeviceType == TYPE_HDMI_EARC || rawDeviceType == TYPE_HDMI) {
            return PRESET_HOME_THEATER
        }

        // 3. BluetoothClass.Device hint for Bluetooth audio routes
        if (bluetoothDeviceClass != null) {
            when (bluetoothDeviceClass) {
                BT_CLASS_HIFI_AUDIO -> return PRESET_HOME_THEATER
                BT_CLASS_PORTABLE_AUDIO -> return PRESET_SMALL_SPEAKER
                BT_CLASS_LOUDSPEAKER -> return PRESET_SPEAKER
                BT_CLASS_CAR_AUDIO -> return PRESET_SPEAKER
                BT_CLASS_HEADPHONES -> return PRESET_OVER_EAR_HEADPHONES
                BT_CLASS_WEARABLE_HEADSET -> return PRESET_BT_EARBUDS
            }
        }

        // 4. AudioDeviceInfo.getType() fallback
        return when (rawDeviceType) {
            TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_SPEAKER_SAFE -> PRESET_SPEAKER
            TYPE_BLE_SPEAKER -> PRESET_SPEAKER
            TYPE_WIRED_HEADSET, TYPE_WIRED_HEADPHONES,
            TYPE_USB_HEADSET, TYPE_USB_DEVICE, TYPE_USB_ACCESSORY,
            TYPE_LINE_ANALOG, TYPE_LINE_DIGITAL -> PRESET_OVER_EAR_HEADPHONES
            TYPE_BLUETOOTH_A2DP, TYPE_BLUETOOTH_SCO,
            TYPE_BLE_HEADSET, TYPE_BLE_BROADCAST -> PRESET_BT_EARBUDS
            else -> profile.defaultPresetId
        }
    }
}

enum class AudioRouteKind {
    AUTO,
    PHONE_MIC_BOTTOM,
    PHONE_MIC_TOP,
    PHONE_SPEAKER,
    WIRED_HEADSET,
    USB_AUDIO,
    BLUETOOTH_MEDIA,
    BLUETOOTH_SCO
}

data class AudioRouteEndpoint(
    val key: String,
    val deviceId: Int,
    val deviceType: Int,
    val address: String,
    val labelEn: String,
    val labelHi: String,
    val subtitle: String,
    val kind: AudioRouteKind,
    val isInput: Boolean,
    val isBluetooth: Boolean,
    val isWiredOrUsb: Boolean,
    val isBuiltIn: Boolean,
    val isAuto: Boolean = false
) {
    fun displayLabel(isHindi: Boolean): String = if (isHindi) labelHi else labelEn
}

/**
 * Pure-Kotlin filter & bilingual label mapper for Android audio input/output devices.
 * Strips internal telephony/remote-submix/raw call-only duplicates so pickers stay clean.
 */
object AudioRouteFilter {
    const val KEY_AUTO = "AUTO"
    const val KEY_PHONE_SPEAKER = "BUILTIN_SPEAKER"
    const val KEY_PHONE_MIC_BOTTOM = "BUILTIN_MIC_BOTTOM"
    const val KEY_PHONE_MIC_TOP = "BUILTIN_MIC_TOP"

    // AudioDeviceInfo.TYPE_* values (kept numeric for pure-JVM unit tests)
    const val TYPE_BUILTIN_EARPIECE = 1
    const val TYPE_BUILTIN_SPEAKER = 2
    const val TYPE_WIRED_HEADSET = 3
    const val TYPE_WIRED_HEADPHONES = 4
    const val TYPE_LINE_ANALOG = 5
    const val TYPE_LINE_DIGITAL = 6
    const val TYPE_BLUETOOTH_SCO = 7
    const val TYPE_BLUETOOTH_A2DP = 8
    const val TYPE_HDMI = 9
    const val TYPE_HDMI_ARC = 10
    const val TYPE_USB_DEVICE = 11
    const val TYPE_USB_ACCESSORY = 12
    const val TYPE_FM = 14
    const val TYPE_BUILTIN_MIC = 15
    const val TYPE_FM_TUNER = 16
    const val TYPE_TV_TUNER = 17
    const val TYPE_TELEPHONY = 18
    const val TYPE_AUX_LINE = 19
    const val TYPE_IP = 20
    const val TYPE_BUS = 21
    const val TYPE_USB_HEADSET = 22
    const val TYPE_HEARING_AID = 23
    const val TYPE_BUILTIN_SPEAKER_SAFE = 24
    const val TYPE_REMOTE_SUBMIX = 25
    const val TYPE_BLE_HEADSET = 26
    const val TYPE_BLE_SPEAKER = 27
    const val TYPE_HDMI_EARC = 29
    const val TYPE_BLE_BROADCAST = 30

    private val EXCLUDED_INTERNAL_TYPES = setOf(
        TYPE_TELEPHONY,
        TYPE_REMOTE_SUBMIX,
        TYPE_FM_TUNER,
        TYPE_TV_TUNER,
        TYPE_FM,
        TYPE_IP,
        TYPE_BUS,
        TYPE_BUILTIN_EARPIECE,
        TYPE_BUILTIN_SPEAKER_SAFE
    )

    fun isInternalNonRoutableType(deviceType: Int): Boolean =
        deviceType in EXCLUDED_INTERNAL_TYPES

    fun isBluetoothInputType(deviceType: Int): Boolean =
        deviceType == TYPE_BLUETOOTH_SCO || deviceType == TYPE_BLE_HEADSET

    fun isBluetoothOutputType(deviceType: Int): Boolean =
        deviceType == TYPE_BLUETOOTH_A2DP ||
            deviceType == TYPE_BLE_HEADSET ||
            deviceType == TYPE_BLE_SPEAKER ||
            deviceType == TYPE_BLE_BROADCAST ||
            deviceType == TYPE_BLUETOOTH_SCO

    fun isBluetoothHighQualityOutputType(deviceType: Int): Boolean =
        deviceType == TYPE_BLUETOOTH_A2DP ||
            deviceType == TYPE_BLE_HEADSET ||
            deviceType == TYPE_BLE_SPEAKER ||
            deviceType == TYPE_BLE_BROADCAST

    fun isWiredOrUsbInputType(deviceType: Int): Boolean =
        deviceType == TYPE_WIRED_HEADSET ||
            deviceType == TYPE_USB_HEADSET ||
            deviceType == TYPE_USB_DEVICE

    fun isWiredOrUsbOutputType(deviceType: Int): Boolean =
        deviceType == TYPE_WIRED_HEADPHONES ||
            deviceType == TYPE_WIRED_HEADSET ||
            deviceType == TYPE_LINE_ANALOG ||
            deviceType == TYPE_LINE_DIGITAL ||
            deviceType == TYPE_AUX_LINE ||
            deviceType == TYPE_USB_HEADSET ||
            deviceType == TYPE_USB_DEVICE ||
            deviceType == TYPE_USB_ACCESSORY

    fun buildStableKey(deviceType: Int, address: String, productName: String, fallbackRole: String? = null): String {
        if (!fallbackRole.isNullOrBlank()) return fallbackRole
        val cleanAddr = address.trim().uppercase()
        if (cleanAddr.isNotEmpty() && cleanAddr != ANONYMIZED_BT_MAC_ADDRESS) {
            return "$deviceType:$cleanAddr"
        }
        val cleanName = productName.trim().lowercase().replace(Regex("\\s+"), "_")
        return if (cleanName.isNotEmpty()) "$deviceType:NAME:$cleanName" else "$deviceType:DEFAULT"
    }

    fun filterAndMapInputs(rawDevices: List<RawDeviceDescriptor>): List<AudioRouteEndpoint> {
        val clean = rawDevices.filter { !isInternalNonRoutableType(it.type) }
        val result = mutableListOf<AudioRouteEndpoint>()
        result += AudioRouteEndpoint(
            key = KEY_AUTO,
            deviceId = 0,
            deviceType = 0,
            address = "",
            labelEn = "Auto (Smart)",
            labelHi = "ऑटो (स्मार्ट)",
            subtitle = "External mic first, bottom phone mic fallback",
            kind = AudioRouteKind.AUTO,
            isInput = true,
            isBluetooth = false,
            isWiredOrUsb = false,
            isBuiltIn = false,
            isAuto = true
        )

        val builtInMics = clean.filter { it.type == TYPE_BUILTIN_MIC }
        val bottomMic = builtInMics.firstOrNull { it.isBottomMic } ?: builtInMics.firstOrNull()
        val topMic = builtInMics.firstOrNull { it.isTopMic && it.id != bottomMic?.id }

        if (bottomMic != null) {
            result += AudioRouteEndpoint(
                key = KEY_PHONE_MIC_BOTTOM,
                deviceId = bottomMic.id,
                deviceType = bottomMic.type,
                address = bottomMic.address,
                labelEn = "Phone Built-in Mic",
                labelHi = "फोन इनबिल्ट माइक",
                subtitle = "Primary bottom microphone",
                kind = AudioRouteKind.PHONE_MIC_BOTTOM,
                isInput = true,
                isBluetooth = false,
                isWiredOrUsb = false,
                isBuiltIn = true
            )
        }
        if (topMic != null) {
            result += AudioRouteEndpoint(
                key = KEY_PHONE_MIC_TOP,
                deviceId = topMic.id,
                deviceType = topMic.type,
                address = topMic.address,
                labelEn = "Phone Top Mic",
                labelHi = "फोन टॉप माइक",
                subtitle = "Secondary rear/top microphone",
                kind = AudioRouteKind.PHONE_MIC_TOP,
                isInput = true,
                isBluetooth = false,
                isWiredOrUsb = false,
                isBuiltIn = true
            )
        }

        val seenKeys = mutableSetOf<String>()
        for (d in clean) {
            if (d.type == TYPE_BUILTIN_MIC) continue
            val isWired = d.type == TYPE_WIRED_HEADSET
            val isUsb = d.type == TYPE_USB_HEADSET || d.type == TYPE_USB_DEVICE
            val isBt = isBluetoothInputType(d.type)
            if (!isWired && !isUsb && !isBt) continue

            // Prefer BLE_HEADSET over duplicate SCO entry for the same device name/address
            if (d.type == TYPE_BLUETOOTH_SCO) {
                val hasBleDup = clean.any {
                    it.type == TYPE_BLE_HEADSET && sameDeviceIdentity(it, d)
                }
                if (hasBleDup) continue
            }

            val key = buildStableKey(d.type, d.address, d.productName)
            if (!seenKeys.add(key)) continue
            val cleanName = d.cleanName()
            when {
                isWired -> result += AudioRouteEndpoint(
                    key = key,
                    deviceId = d.id,
                    deviceType = d.type,
                    address = d.address,
                    labelEn = cleanName?.let { "Wired Mic • $it" } ?: "Wired Headset Mic",
                    labelHi = cleanName?.let { "वायर्ड माइक • $it" } ?: "वायर्ड हेडसेट माइक",
                    subtitle = "3.5mm TRRS headset microphone",
                    kind = AudioRouteKind.WIRED_HEADSET,
                    isInput = true,
                    isBluetooth = false,
                    isWiredOrUsb = true,
                    isBuiltIn = false
                )
                isUsb -> result += AudioRouteEndpoint(
                    key = key,
                    deviceId = d.id,
                    deviceType = d.type,
                    address = d.address,
                    labelEn = cleanName?.let { "USB Mic • $it" } ?: "USB Mic",
                    labelHi = cleanName?.let { "USB माइक • $it" } ?: "USB माइक",
                    subtitle = "USB audio class microphone",
                    kind = AudioRouteKind.USB_AUDIO,
                    isInput = true,
                    isBluetooth = false,
                    isWiredOrUsb = true,
                    isBuiltIn = false
                )
                isBt -> result += AudioRouteEndpoint(
                    key = key,
                    deviceId = d.id,
                    deviceType = d.type,
                    address = d.address,
                    labelEn = cleanName ?: "Bluetooth Earphone/Headset Mic",
                    labelHi = cleanName?.let { "ब्लूटूथ माइक • $it" } ?: "ब्लूटूथ माइक",
                    subtitle = if (d.type == TYPE_BLE_HEADSET) "LE Audio Mic (HFP/BLE)" else "Bluetooth SCO Headset Mic",
                    kind = AudioRouteKind.BLUETOOTH_SCO,
                    isInput = true,
                    isBluetooth = true,
                    isWiredOrUsb = false,
                    isBuiltIn = false
                )
            }
        }
        return result
    }

    fun filterAndMapOutputs(rawDevices: List<RawDeviceDescriptor>): List<AudioRouteEndpoint> {
        val clean = rawDevices.filter { !isInternalNonRoutableType(it.type) }
        val result = mutableListOf<AudioRouteEndpoint>()
        result += AudioRouteEndpoint(
            key = KEY_AUTO,
            deviceId = 0,
            deviceType = 0,
            address = "",
            labelEn = "Auto (External First)",
            labelHi = "ऑटो (बाहरी पहले)",
            subtitle = "Wired / USB / Bluetooth HQ before phone speaker",
            kind = AudioRouteKind.AUTO,
            isInput = false,
            isBluetooth = false,
            isWiredOrUsb = false,
            isBuiltIn = false,
            isAuto = true
        )

        val seenKeys = mutableSetOf<String>()
        // Prioritize HQ Bluetooth (A2DP/BLE), then Wired/USB, then HDMI, then Phone Speaker
        val hqBtDevices = clean.filter { isBluetoothHighQualityOutputType(it.type) }
        for (d in clean) {
            val isBtHq = isBluetoothHighQualityOutputType(d.type)
            val isBtSco = d.type == TYPE_BLUETOOTH_SCO
            val isWired = d.type == TYPE_WIRED_HEADPHONES || d.type == TYPE_WIRED_HEADSET ||
                d.type == TYPE_LINE_ANALOG || d.type == TYPE_LINE_DIGITAL || d.type == TYPE_AUX_LINE
            val isUsb = d.type == TYPE_USB_HEADSET || d.type == TYPE_USB_DEVICE || d.type == TYPE_USB_ACCESSORY
            val isBuiltInSpeaker = d.type == TYPE_BUILTIN_SPEAKER
            val isHdmi = d.type == TYPE_HDMI || d.type == TYPE_HDMI_ARC || d.type == TYPE_HDMI_EARC

            if (!isBtHq && !isBtSco && !isWired && !isUsb && !isBuiltInSpeaker && !isHdmi) continue

            // Deduplicate call-only BT SCO sink when an A2DP / BLE entry exists for the same device
            if (isBtSco && hqBtDevices.any { sameDeviceIdentity(it, d) }) {
                continue
            }

            val roleKey = if (isBuiltInSpeaker) KEY_PHONE_SPEAKER else null
            val key = buildStableKey(d.type, d.address, d.productName, fallbackRole = roleKey)
            if (!seenKeys.add(key)) continue
            val cleanName = d.cleanName()
            when {
                isBtHq -> result += AudioRouteEndpoint(
                    key = key,
                    deviceId = d.id,
                    deviceType = d.type,
                    address = d.address,
                    labelEn = cleanName ?: "Bluetooth Earphone / Speaker (HQ Media)",
                    labelHi = cleanName?.let { "$it (ब्लूटूथ HQ)" } ?: "ब्लूटूथ स्पीकर / ईयरफोन (HQ)",
                    subtitle = if (d.type == TYPE_BLUETOOTH_A2DP) "HQ A2DP Media Stereo" else "LE Audio Media Output",
                    kind = AudioRouteKind.BLUETOOTH_MEDIA,
                    isInput = false,
                    isBluetooth = true,
                    isWiredOrUsb = false,
                    isBuiltIn = false
                )
                isWired -> result += AudioRouteEndpoint(
                    key = key,
                    deviceId = d.id,
                    deviceType = d.type,
                    address = d.address,
                    labelEn = cleanName?.let { "Wired / AUX • $it" } ?: "Wired Earphones / AUX",
                    labelHi = cleanName?.let { "वायर्ड / AUX • $it" } ?: "वायर्ड ईयरफोन / AUX",
                    subtitle = "Low-latency analog 3.5mm / AUX output",
                    kind = AudioRouteKind.WIRED_HEADSET,
                    isInput = false,
                    isBluetooth = false,
                    isWiredOrUsb = true,
                    isBuiltIn = false
                )
                isUsb -> result += AudioRouteEndpoint(
                    key = key,
                    deviceId = d.id,
                    deviceType = d.type,
                    address = d.address,
                    labelEn = cleanName?.let { "USB DAC • $it" } ?: "USB DAC / Headphones",
                    labelHi = cleanName?.let { "USB DAC • $it" } ?: "USB DAC / हेडफोन",
                    subtitle = "Digital USB audio output",
                    kind = AudioRouteKind.USB_AUDIO,
                    isInput = false,
                    isBluetooth = false,
                    isWiredOrUsb = true,
                    isBuiltIn = false
                )
                isHdmi -> result += AudioRouteEndpoint(
                    key = key,
                    deviceId = d.id,
                    deviceType = d.type,
                    address = d.address,
                    labelEn = cleanName?.let { "HDMI • $it" } ?: "HDMI / TV Speaker",
                    labelHi = cleanName?.let { "HDMI • $it" } ?: "HDMI / TV स्पीकर",
                    subtitle = "Digital HDMI audio sink",
                    kind = AudioRouteKind.WIRED_HEADSET,
                    isInput = false,
                    isBluetooth = false,
                    isWiredOrUsb = true,
                    isBuiltIn = false
                )
                isBtSco -> result += AudioRouteEndpoint(
                    key = key,
                    deviceId = d.id,
                    deviceType = d.type,
                    address = d.address,
                    labelEn = cleanName?.let { "$it (Call Audio)" } ?: "Bluetooth Headset (Call)",
                    labelHi = cleanName?.let { "$it (कॉल ऑडियो)" } ?: "ब्लूटूथ हेडसेट (कॉल)",
                    subtitle = "SCO hands-free voice link",
                    kind = AudioRouteKind.BLUETOOTH_SCO,
                    isInput = false,
                    isBluetooth = true,
                    isWiredOrUsb = false,
                    isBuiltIn = false
                )
                isBuiltInSpeaker -> result += AudioRouteEndpoint(
                    key = KEY_PHONE_SPEAKER,
                    deviceId = d.id,
                    deviceType = d.type,
                    address = d.address,
                    labelEn = "Phone Speaker",
                    labelHi = "फोन स्पीकर",
                    subtitle = "Built-in speaker (feedback guard with phone mic)",
                    kind = AudioRouteKind.PHONE_SPEAKER,
                    isInput = false,
                    isBluetooth = false,
                    isWiredOrUsb = false,
                    isBuiltIn = true
                )
            }
        }
        return result
    }

    private fun sameDeviceIdentity(a: RawDeviceDescriptor, b: RawDeviceDescriptor): Boolean {
        val addrA = a.address.trim().uppercase()
        val addrB = b.address.trim().uppercase()
        if (addrA.isNotEmpty() && addrA != ANONYMIZED_BT_MAC_ADDRESS && addrA == addrB) return true
        val nameA = a.productName.trim().lowercase()
        val nameB = b.productName.trim().lowercase()
        return nameA.isNotEmpty() && nameA == nameB
    }

    data class RawDeviceDescriptor(
        val id: Int,
        val type: Int,
        val address: String,
        val productName: String,
        val deviceModel: String = "",
        val isBottomMic: Boolean = false,
        val isTopMic: Boolean = false
    ) {
        fun cleanName(): String? {
            val trimmed = productName.trim()
            if (trimmed.isEmpty()) return null
            if (deviceModel.isNotEmpty() && trimmed.equals(deviceModel, ignoreCase = true)) return null
            return trimmed
        }
    }
}

/**
 * Real-time output routing monitor for Bluetooth (A2DP / LE Audio),
 * HDMI ARC/eARC, wired 3.5mm / USB-C DAC headphones, and built-in stereo speakers.
 */
class AudioDeviceMonitor(
    context: Context,
    private val onOutputChanged: ((previous: ConnectedAudioOutput?, current: ConnectedAudioOutput) -> Unit)? = null
) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _currentOutput = MutableStateFlow(resolveActiveOutput())
    val currentOutput: StateFlow<ConnectedAudioOutput> = _currentOutput.asStateFlow()

    private val _inputEndpoints = MutableStateFlow(enumerateInputEndpoints())
    val inputEndpoints: StateFlow<List<AudioRouteEndpoint>> = _inputEndpoints.asStateFlow()

    private val _outputEndpoints = MutableStateFlow(enumerateOutputEndpoints())
    val outputEndpoints: StateFlow<List<AudioRouteEndpoint>> = _outputEndpoints.asStateFlow()

    private var lastDispatchedOutput: ConnectedAudioOutput? = null
    private var registered = false

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refresh()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refresh()
        }
    }

    fun start() {
        if (registered) return
        registered = true
        refresh()
        audioManager.registerAudioDeviceCallback(callback, mainHandler)
    }

    fun stop() {
        if (!registered) return
        registered = false
        runCatching { audioManager.unregisterAudioDeviceCallback(callback) }
    }

    fun refresh() {
        val resolved = resolveActiveOutput()
        _currentOutput.value = resolved
        _inputEndpoints.value = enumerateInputEndpoints()
        _outputEndpoints.value = enumerateOutputEndpoints()
        val previous = lastDispatchedOutput
        val changed = previous == null ||
            previous.macMemoryKey() != resolved.macMemoryKey() ||
            previous.memoryKey() != resolved.memoryKey() ||
            previous.rawDeviceType != resolved.rawDeviceType ||
            previous.bluetoothDeviceClass != resolved.bluetoothDeviceClass
        if (changed) {
            lastDispatchedOutput = resolved
            if (previous != null) {
                onOutputChanged?.invoke(previous, resolved)
            }
        }
    }

    fun enumerateInputEndpoints(): List<AudioRouteEndpoint> {
        val inputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        }.getOrNull() ?: emptyArray()
        val descriptors = inputs.map { info ->
            val addr = runCatching { info.address.orEmpty() }.getOrDefault("")
            val name = runCatching { info.productName?.toString().orEmpty() }.getOrDefault("")
            val isBottom = info.type == AudioDeviceInfo.TYPE_BUILTIN_MIC && isBottomBuiltinMic(info, addr)
            val isTop = info.type == AudioDeviceInfo.TYPE_BUILTIN_MIC && isTopBuiltinMic(info, addr)
            AudioRouteFilter.RawDeviceDescriptor(
                id = info.id,
                type = info.type,
                address = addr,
                productName = name,
                deviceModel = Build.MODEL.orEmpty(),
                isBottomMic = isBottom,
                isTopMic = isTop
            )
        }
        return AudioRouteFilter.filterAndMapInputs(descriptors)
    }

    fun enumerateOutputEndpoints(): List<AudioRouteEndpoint> {
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: emptyArray()
        val descriptors = outputs.map { info ->
            val addr = runCatching { info.address.orEmpty() }.getOrDefault("")
            val name = runCatching { info.productName?.toString().orEmpty() }.getOrDefault("")
            AudioRouteFilter.RawDeviceDescriptor(
                id = info.id,
                type = info.type,
                address = addr,
                productName = name,
                deviceModel = Build.MODEL.orEmpty()
            )
        }
        return AudioRouteFilter.filterAndMapOutputs(descriptors)
    }

    private fun resolveMicPositionY(info: AudioDeviceInfo): Float? {
        return runCatching {
            val mic = audioManager.microphones.firstOrNull {
                it.id == info.id || (info.address.isNotBlank() && it.address == info.address)
            } ?: return@runCatching null
            val y = mic.position.y
            if (y.isFinite() && y > -10f && y < 10f) y else null
        }.getOrNull()
    }

    private fun isBottomBuiltinMic(info: AudioDeviceInfo, rawAddress: String): Boolean {
        val addr = rawAddress.lowercase()
        if (addr.contains("bottom") || (!addr.contains("back") && addr.contains("main"))) return true
        val y = resolveMicPositionY(info)
        return y != null && y < 0f
    }

    private fun isTopBuiltinMic(info: AudioDeviceInfo, rawAddress: String): Boolean {
        val addr = rawAddress.lowercase()
        if (addr.contains("top") || addr.contains("secondary") || addr.contains("back")) return true
        val y = resolveMicPositionY(info)
        return y != null && y > 0.05f
    }

    private fun resolveActiveOutput(): ConnectedAudioOutput {
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: emptyArray()

        // 1. Media-capable Bluetooth (A2DP / LE Audio) takes top priority over call-only SCO
        val btMediaDevice = outputs.firstOrNull { isBluetoothMediaOutput(it.type) }
        if (btMediaDevice != null) {
            val productName = runCatching { btMediaDevice.productName?.toString()?.trim() }.getOrNull().orEmpty()
            val btAddress = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    btMediaDevice.address?.takeIf { it.isNotBlank() && it != ANONYMIZED_BT_MAC_ADDRESS }
                } else {
                    null
                }
            }.getOrNull()
            val btDeviceClass = lookupBluetoothDeviceClass(btAddress, productName)
            val label = if (productName.isNotBlank() && !productName.equals(Build.MODEL, ignoreCase = true)) {
                "Bluetooth • $productName"
            } else {
                "Bluetooth Earbuds / Audio"
            }
            return ConnectedAudioOutput(
                profile = OutputDeviceProfile.BLUETOOTH,
                deviceName = label,
                rawDeviceType = btMediaDevice.type,
                rawProductName = productName,
                bluetoothAddress = btAddress,
                bluetoothDeviceClass = btDeviceClass
            )
        }

        // 2. HDMI / ARC / eARC
        val hdmiDevice = outputs.firstOrNull { isHdmiOutput(it.type) }
        if (hdmiDevice != null) {
            val productName = runCatching { hdmiDevice.productName?.toString()?.trim() }.getOrNull().orEmpty()
            val baseLabel = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    hdmiDevice.type == AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI eARC / Home Theater"
                hdmiDevice.type == AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC / Soundbar"
                else -> "HDMI Audio / TV"
            }
            val label = if (productName.isNotBlank() && !productName.equals(Build.MODEL, ignoreCase = true)) {
                "HDMI • $productName"
            } else {
                baseLabel
            }
            return ConnectedAudioOutput(
                profile = OutputDeviceProfile.SPEAKER,
                deviceName = label,
                rawDeviceType = hdmiDevice.type,
                rawProductName = productName,
                bluetoothAddress = null,
                bluetoothDeviceClass = null
            )
        }

        // 3. Wired / AUX / USB-C DAC
        val wiredDevice = outputs.firstOrNull { isWiredOutput(it.type) }
        if (wiredDevice != null) {
            val isUsb = wiredDevice.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                wiredDevice.type == AudioDeviceInfo.TYPE_USB_DEVICE
            val productName = runCatching { wiredDevice.productName?.toString()?.trim() }.getOrNull().orEmpty()
            val baseLabel = if (isUsb) "USB-C DAC / Headphones" else "Wired 3.5mm Headphones"
            val label = if (isUsb && productName.isNotBlank() && !productName.equals(Build.MODEL, ignoreCase = true)) {
                "USB-C • $productName"
            } else {
                baseLabel
            }
            return ConnectedAudioOutput(
                profile = OutputDeviceProfile.WIRED_HEADPHONES,
                deviceName = label,
                rawDeviceType = wiredDevice.type,
                rawProductName = productName,
                bluetoothAddress = null,
                bluetoothDeviceClass = null
            )
        }

        // 4. Call-only Bluetooth SCO (HFP) ONLY if no media-capable external sink exists
        val btScoDevice = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        if (btScoDevice != null) {
            val productName = runCatching { btScoDevice.productName?.toString()?.trim() }.getOrNull().orEmpty()
            val btAddress = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    btScoDevice.address?.takeIf { it.isNotBlank() && it != ANONYMIZED_BT_MAC_ADDRESS }
                } else {
                    null
                }
            }.getOrNull()
            val btDeviceClass = lookupBluetoothDeviceClass(btAddress, productName)
            val label = if (productName.isNotBlank() && !productName.equals(Build.MODEL, ignoreCase = true)) {
                "Bluetooth • $productName (Call Audio Only)"
            } else {
                "Bluetooth (Call Audio Only)"
            }
            return ConnectedAudioOutput(
                profile = OutputDeviceProfile.BLUETOOTH,
                deviceName = label,
                rawDeviceType = btScoDevice.type,
                rawProductName = productName,
                bluetoothAddress = btAddress,
                bluetoothDeviceClass = btDeviceClass
            )
        }

        // 5. Built-in phone speaker fallback
        return ConnectedAudioOutput(
            profile = OutputDeviceProfile.SPEAKER,
            deviceName = "Built-in Stereo Speaker",
            rawDeviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            rawProductName = "Built-in Stereo Speaker",
            bluetoothAddress = null,
            bluetoothDeviceClass = null
        )
    }

    @SuppressLint("MissingPermission")
    private fun lookupBluetoothDeviceClass(address: String?, productName: String): Int? {
        if (!BluetoothPresetController.hasBluetoothConnectPermission(appContext)) return null
        return runCatching {
            val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val bonded = bm?.adapter?.bondedDevices ?: return@runCatching null
            val cleanAddr = address?.trim()?.takeIf {
                it.isNotBlank() && !it.equals(ANONYMIZED_BT_MAC_ADDRESS, ignoreCase = true)
            }
            val cleanName = productName.trim()
            val matched = bonded.firstOrNull { dev ->
                (cleanAddr != null && dev.address.equals(cleanAddr, ignoreCase = true)) ||
                    (cleanName.isNotBlank() && dev.name?.trim().equals(cleanName, ignoreCase = true))
            }
            matched?.bluetoothClass?.deviceClass
        }.getOrNull()
    }

    private fun isBluetoothMediaOutput(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER) {
                return true
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (type == AudioDeviceInfo.TYPE_BLE_BROADCAST) {
                return true
            }
        }
        return false
    }

    private fun isHdmiOutput(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_HDMI || type == AudioDeviceInfo.TYPE_HDMI_ARC) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_HDMI_EARC) {
            return true
        }
        return false
    }

    private fun isWiredOutput(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
            type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
            type == AudioDeviceInfo.TYPE_LINE_DIGITAL
    }
}
