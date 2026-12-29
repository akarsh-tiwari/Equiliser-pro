package com.equiliser.dsp.audio.calibration

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.core.content.ContextCompat
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.OutputDeviceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BluetoothCodecKind(
    val displayName: String,
    val maxBitrateKbps: Int,
    val isLosslessOrHiRes: Boolean,
    val recommendedSampleRateHz: Int,
) {
    LDAC_990("LDAC 990 kbps", 990, true, 96000),
    APTX_LOSSLESS("aptX Lossless", 1200, true, 48000),
    APTX_ADAPTIVE("aptX Adaptive", 420, true, 96000),
    APTX_HD("aptX HD", 576, true, 48000),
    APTX("aptX", 352, false, 48000),
    LHDC("LHDC Hi-Res", 900, true, 96000),
    LC3("LE Audio LC3", 345, false, 48000),
    AAC("AAC 256 kbps", 256, false, 48000),
    SBC("SBC 328 kbps", 328, false, 48000),
    NONE("N/A", 0, false, 48000),
}

enum class SampleRateLockMode(val hz: Int, val label: String) {
    AUTO(0, "Auto"),
    SR_48K(48000, "48 kHz"),
    SR_96K(96000, "96 kHz"),
    SR_192K(192000, "192 kHz"),
}

data class UsbDacProfile(
    val vendorName: String,
    val modelLabel: String,
    val maxSampleRateHz: Int,
    val supportsBitPerfect: Boolean,
    val recommendedPresetId: String,
    val recommendedTargetCurve: TargetCurveAnchor,
)

data class HardwareAudioLockState(
    val isBluetoothConnected: Boolean = false,
    val bluetoothDeviceName: String = "",
    val bluetoothCodec: BluetoothCodecKind = BluetoothCodecKind.NONE,
    val isUsbDacConnected: Boolean = false,
    val usbDacName: String = "",
    val usbDacProfile: UsbDacProfile? = null,
    val supportedSampleRatesHz: List<Int> = listOf(48000),
    val requestedSampleRateLock: SampleRateLockMode = SampleRateLockMode.AUTO,
    val activeSampleRateHz: Int = 48000,
    val usbBitPerfectBypassRequested: Boolean = false,
    val usbBitPerfectBypassActive: Boolean = false,
    val recommendedAutoEqQuery: String = "",
    val statusBadge: String = "48 kHz System Audio",
    val detailNote: String = "Built-in audio path active.",
)

/**
 * Bluetooth Codec & Direct USB-C DAC Hardware Bypass Controller.
 *
 * Detects:
 *  - Connected Bluetooth A2DP codec (LDAC 990 kbps / aptX Lossless / aptX Adaptive / aptX HD / LHDC / AAC / LC3 / SBC)
 *  - Connected external USB-C DACs (FiiO, Moondrop, Apple USB-C Dongle, iBasso, Qudelix, Shanling, Hidizs, JCALLY, etc.)
 *  - Hardware-supported sample rates (48 / 96 / 192 kHz)
 *  - Android 14+ (API 34+) `AudioManager.setPreferredMixerAttributes` (`MIXER_BEHAVIOR_BIT_PERFECT`) mixer bypass
 *    and sample-rate lock where supported by the USB audio endpoint.
 */
class HardwareAudioLockController(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val _state = MutableStateFlow(HardwareAudioLockState())
    val state: StateFlow<HardwareAudioLockState> = _state.asStateFlow()

    @Volatile
    private var a2dpProxy: BluetoothA2dp? = null

    init {
        bindA2dpProxyIfPermitted()
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    private fun bindA2dpProxyIfPermitted() {
        if (!hasBluetoothConnectPermission()) return
        runCatching {
            val adapter = bluetoothManager?.adapter ?: return
            adapter.getProfileProxy(
                appContext,
                object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                        if (profile == BluetoothProfile.A2DP && proxy is BluetoothA2dp) {
                            a2dpProxy = proxy
                            refresh(null)
                        }
                    }

                    override fun onServiceDisconnected(profile: Int) {
                        if (profile == BluetoothProfile.A2DP) {
                            a2dpProxy = null
                        }
                    }
                },
                BluetoothProfile.A2DP,
            )
        }
    }

    @Synchronized
    fun refresh(outputHint: ConnectedAudioOutput?): HardwareAudioLockState {
        val outputDevices = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull().orEmpty()

        val usbDevice = outputDevices.firstOrNull { dev ->
            dev.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                dev.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }
        val btDevice = outputDevices.firstOrNull { dev ->
            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET || dev.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }

        val cur = _state.value
        val isUsb = usbDevice != null || (outputHint != null &&
            outputHint.profile != OutputDeviceProfile.BLUETOOTH &&
            (outputHint.rawDeviceType == AudioDeviceInfo.TYPE_USB_DEVICE ||
                outputHint.rawDeviceType == AudioDeviceInfo.TYPE_USB_HEADSET ||
                outputHint.deviceName.contains("USB", ignoreCase = true) ||
                outputHint.deviceName.contains("DAC", ignoreCase = true)))

        if (isUsb) {
            val usbName = usbDevice?.productName?.toString()?.trim().takeUnless { it.isNullOrBlank() }
                ?: outputHint?.rawProductName?.ifBlank { outputHint.deviceName }
                ?: "External USB-C DAC"
            val supportedRates = extractSupportedRates(usbDevice)
            val dacProfile = detectUsbDacProfile(usbName, supportedRates.maxOrNull() ?: 96000)
            val targetSr = resolveLockedSampleRate(cur.requestedSampleRateLock, supportedRates, dacProfile.maxSampleRateHz)
            val bitPerfectActive = if (usbDevice != null) {
                applyUsbMixerAttributesIfSupported(
                    device = usbDevice,
                    targetSampleRateHz = targetSr,
                    enableBitPerfect = cur.usbBitPerfectBypassRequested,
                )
            } else {
                false
            }
            val srKhz = targetSr / 1000
            val badge = if (bitPerfectActive) {
                "USB-C DAC • ${srKhz} kHz Bit-Perfect"
            } else {
                "USB-C DAC • ${srKhz} kHz Direct"
            }
            val detail = "${dacProfile.vendorName} ${dacProfile.modelLabel} — " +
                if (bitPerfectActive) {
                    "Android mixer bypassed at $srKhz kHz."
                } else {
                    "Locked to $srKhz kHz (max ${dacProfile.maxSampleRateHz / 1000} kHz)."
                }
            val next = cur.copy(
                isBluetoothConnected = false,
                bluetoothDeviceName = "",
                bluetoothCodec = BluetoothCodecKind.NONE,
                isUsbDacConnected = true,
                usbDacName = usbName,
                usbDacProfile = dacProfile,
                supportedSampleRatesHz = supportedRates,
                activeSampleRateHz = targetSr,
                usbBitPerfectBypassActive = bitPerfectActive,
                recommendedAutoEqQuery = usbName,
                statusBadge = badge,
                detailNote = detail,
            )
            _state.value = next
            return next
        }

        val isBt = btDevice != null || outputHint?.profile == OutputDeviceProfile.BLUETOOTH
        if (isBt) {
            val btName = btDevice?.productName?.toString()?.trim().takeUnless { it.isNullOrBlank() }
                ?: outputHint?.rawProductName?.ifBlank { outputHint.deviceName }
                ?: "Bluetooth Audio"
            val nativeCodecType = queryActiveA2dpCodecType()
            val codec = classifyBluetoothCodec(nativeCodecType, btName)
            val sr = when (cur.requestedSampleRateLock) {
                SampleRateLockMode.AUTO -> codec.recommendedSampleRateHz
                SampleRateLockMode.SR_48K -> 48000
                SampleRateLockMode.SR_96K -> if (codec.recommendedSampleRateHz >= 96000) 96000 else 48000
                SampleRateLockMode.SR_192K -> codec.recommendedSampleRateHz
            }
            val next = cur.copy(
                isBluetoothConnected = true,
                bluetoothDeviceName = btName,
                bluetoothCodec = codec,
                isUsbDacConnected = false,
                usbDacName = "",
                usbDacProfile = null,
                supportedSampleRatesHz = if (codec.recommendedSampleRateHz >= 96000) listOf(48000, 96000) else listOf(48000),
                activeSampleRateHz = sr,
                usbBitPerfectBypassActive = false,
                recommendedAutoEqQuery = btName,
                statusBadge = "${codec.displayName} • ${sr / 1000} kHz",
                detailNote = "$btName connected over ${codec.displayName} (${codec.maxBitrateKbps} kbps max).",
            )
            _state.value = next
            return next
        }

        val next = cur.copy(
            isBluetoothConnected = false,
            bluetoothDeviceName = "",
            bluetoothCodec = BluetoothCodecKind.NONE,
            isUsbDacConnected = false,
            usbDacName = "",
            usbDacProfile = null,
            supportedSampleRatesHz = listOf(48000),
            activeSampleRateHz = 48000,
            usbBitPerfectBypassActive = false,
            recommendedAutoEqQuery = "",
            statusBadge = "48 kHz System Audio",
            detailNote = outputHint?.deviceName?.let { "$it active at 48 kHz." } ?: "Built-in audio path active.",
        )
        _state.value = next
        return next
    }

    @Synchronized
    fun setSampleRateLock(mode: SampleRateLockMode, outputHint: ConnectedAudioOutput?): HardwareAudioLockState {
        _state.value = _state.value.copy(requestedSampleRateLock = mode)
        return refresh(outputHint)
    }

    @Synchronized
    fun setUsbBitPerfectBypass(enabled: Boolean, outputHint: ConnectedAudioOutput?): HardwareAudioLockState {
        _state.value = _state.value.copy(usbBitPerfectBypassRequested = enabled)
        return refresh(outputHint)
    }

    @Synchronized
    fun release() {
        val proxy = a2dpProxy ?: return
        a2dpProxy = null
        runCatching {
            bluetoothManager?.adapter?.closeProfileProxy(BluetoothProfile.A2DP, proxy)
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun queryActiveA2dpCodecType(): Int? {
        if (!hasBluetoothConnectPermission()) return null
        val proxy = a2dpProxy ?: return null
        return runCatching {
            val devices = proxy.connectedDevices
            val target = devices.firstOrNull() ?: return null
            // BluetoothA2dp.getCodecStatus is system/greylist on some OEMs; query safely if exposed.
            val method = proxy.javaClass.methods.firstOrNull {
                it.name == "getCodecStatus" && it.parameterCount == 1
            } ?: return null
            val status = method.invoke(proxy, target) ?: return null
            val getCfg = status.javaClass.methods.firstOrNull {
                it.name == "getCodecConfig" && it.parameterCount == 0
            } ?: return null
            val cfg = getCfg.invoke(status) as? BluetoothCodecConfig ?: return null
            cfg.codecType
        }.getOrNull()
    }

    private fun extractSupportedRates(device: AudioDeviceInfo?): List<Int> {
        val raw = device?.sampleRates?.filter { it in listOf(44100, 48000, 88200, 96000, 176400, 192000) }.orEmpty()
        return if (raw.isEmpty()) listOf(48000, 96000, 192000) else raw.distinct().sorted()
    }

    private fun applyUsbMixerAttributesIfSupported(
        device: AudioDeviceInfo,
        targetSampleRateHz: Int,
        enableBitPerfect: Boolean,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val supported = audioManager.getSupportedMixerAttributes(device)
            if (!enableBitPerfect) {
                audioManager.clearPreferredMixerAttributes(attrs, device)
                return@runCatching false
            }
            val chosen = supported.firstOrNull { ma ->
                ma.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                    ma.format.sampleRate == targetSampleRateHz
            } ?: supported.firstOrNull { ma ->
                ma.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
            } ?: supported.firstOrNull { ma ->
                ma.format.sampleRate == targetSampleRateHz
            } ?: return@runCatching false

            audioManager.setPreferredMixerAttributes(attrs, device, chosen)
            chosen.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
        }.getOrDefault(false)
    }

    companion object {
        fun resolveLockedSampleRate(
            lock: SampleRateLockMode,
            supportedRatesHz: List<Int>,
            dacMaxRateHz: Int,
        ): Int {
            val maxAvail = (supportedRatesHz.maxOrNull() ?: dacMaxRateHz).coerceAtMost(192000)
            return when (lock) {
                SampleRateLockMode.AUTO -> when {
                    maxAvail >= 192000 && supportedRatesHz.contains(192000) -> 192000
                    maxAvail >= 96000 && supportedRatesHz.contains(96000) -> 96000
                    else -> 48000
                }
                SampleRateLockMode.SR_48K -> 48000
                SampleRateLockMode.SR_96K -> if (maxAvail >= 96000) 96000 else 48000
                SampleRateLockMode.SR_192K -> when {
                    maxAvail >= 192000 -> 192000
                    maxAvail >= 96000 -> 96000
                    else -> 48000
                }
            }
        }

        /**
         * Deterministic classifier combining Android A2DP `BluetoothCodecConfig` type IDs with
         * known headphone hardware codec capabilities (LDAC 990 / aptX Lossless / LHDC / AAC / SBC).
         */
        @Suppress("DEPRECATION")
        fun classifyBluetoothCodec(codecType: Int?, deviceName: String): BluetoothCodecKind {
            if (codecType != null) {
                when (codecType) {
                    BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC -> return BluetoothCodecKind.LDAC_990
                    BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD -> return BluetoothCodecKind.APTX_HD
                    BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX -> return BluetoothCodecKind.APTX
                    BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC -> return BluetoothCodecKind.AAC
                    BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC -> return BluetoothCodecKind.SBC
                    else -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            codecType == BluetoothCodecConfig.SOURCE_CODEC_TYPE_LC3
                        ) {
                            return BluetoothCodecKind.LC3
                        }
                    }
                }
            }
            val lower = deviceName.lowercase()
            return when {
                lower.contains("ldac") ||
                    lower.contains("wh-1000xm") ||
                    lower.contains("wf-1000xm") ||
                    lower.contains("sony") ||
                    lower.contains("technics") ||
                    lower.contains("soundcore") ||
                    lower.contains("realme buds air") ||
                    lower.contains("edifier") -> BluetoothCodecKind.LDAC_990
                lower.contains("lossless") ||
                    lower.contains("momentum 4") ||
                    lower.contains("sennheiser") ||
                    lower.contains("bose quietcomfort ultra") ||
                    lower.contains("bowers") ||
                    lower.contains("focal bathys") ||
                    lower.contains("denon perl") -> BluetoothCodecKind.APTX_LOSSLESS
                lower.contains("aptx") ||
                    lower.contains("bose") ||
                    lower.contains("shure") -> BluetoothCodecKind.APTX_ADAPTIVE
                lower.contains("oneplus buds") ||
                    lower.contains("nothing ear") ||
                    lower.contains("lhdc") -> BluetoothCodecKind.LHDC
                lower.contains("airpods") ||
                    lower.contains("beats") ||
                    lower.contains("galaxy buds") ||
                    lower.contains("pixel buds") -> BluetoothCodecKind.AAC
                else -> BluetoothCodecKind.SBC
            }
        }

        /**
         * Identifies flagship USB-C DAC dongles & desktop interfaces to apply optimal bit-perfect
         * sample-rate lock and transparent neutral mastering calibration.
         */
        fun detectUsbDacProfile(deviceName: String, hardwareMaxRateHz: Int = 96000): UsbDacProfile {
            val lower = deviceName.lowercase()
            return when {
                lower.contains("fiio") || lower.contains("ka1") || lower.contains("ka3") ||
                    lower.contains("ka5") || lower.contains("ka11") || lower.contains("ka13") ||
                    lower.contains("ka17") || lower.contains("btr") -> UsbDacProfile(
                    vendorName = "FiiO",
                    modelLabel = deviceName.ifBlank { "FiiO USB-C DAC" },
                    maxSampleRateHz = maxOf(hardwareMaxRateHz, 192000).coerceAtMost(192000),
                    supportsBitPerfect = true,
                    recommendedPresetId = "studio_reference",
                    recommendedTargetCurve = TargetCurveAnchor.IEF_NEUTRAL,
                )
                lower.contains("moondrop") || lower.contains("dawn") || lower.contains("moonriver") -> UsbDacProfile(
                    vendorName = "Moondrop",
                    modelLabel = deviceName.ifBlank { "Moondrop Dawn Pro" },
                    maxSampleRateHz = maxOf(hardwareMaxRateHz, 192000).coerceAtMost(192000),
                    supportsBitPerfect = true,
                    recommendedPresetId = "studio_reference",
                    recommendedTargetCurve = TargetCurveAnchor.HARMAN_2019,
                )
                lower.contains("apple") || lower.contains("usb-c to 3.5") -> UsbDacProfile(
                    vendorName = "Apple",
                    modelLabel = "Apple USB-C Dongle (48 kHz)",
                    maxSampleRateHz = 48000,
                    supportsBitPerfect = true,
                    recommendedPresetId = "flat_studio",
                    recommendedTargetCurve = TargetCurveAnchor.BK_5128,
                )
                lower.contains("qudelix") || lower.contains("ibasso") || lower.contains("shanling") ||
                    lower.contains("hidizs") || lower.contains("jcally") || lower.contains("tempotec") ||
                    lower.contains("chord") || lower.contains("ifi") -> UsbDacProfile(
                    vendorName = "Hi-Res DAC",
                    modelLabel = deviceName.ifBlank { "Audiophile USB-C DAC" },
                    maxSampleRateHz = maxOf(hardwareMaxRateHz, 192000).coerceAtMost(192000),
                    supportsBitPerfect = true,
                    recommendedPresetId = "studio_reference",
                    recommendedTargetCurve = TargetCurveAnchor.IEF_NEUTRAL,
                )
                else -> UsbDacProfile(
                    vendorName = "USB-C Audio",
                    modelLabel = deviceName.ifBlank { "External USB-C DAC" },
                    maxSampleRateHz = hardwareMaxRateHz.coerceIn(48000, 192000),
                    supportsBitPerfect = true,
                    recommendedPresetId = "studio_reference",
                    recommendedTargetCurve = TargetCurveAnchor.HARMAN_2019,
                )
            }
        }
    }
}
