package com.equiliser.dsp.audio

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

fun ConnectedAudioOutput.memoryKey(): String =
    "${profile.key}:${deviceName.trim().lowercase()}"

/**
 * Real-time output routing monitor for Bluetooth (A2DP / LE Audio),
 * wired 3.5mm / USB-C DAC headphones, and built-in stereo speakers.
 */
class AudioDeviceMonitor(
    context: Context,
    private val onOutputChanged: ((previous: ConnectedAudioOutput?, current: ConnectedAudioOutput) -> Unit)? = null
) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _currentOutput = MutableStateFlow(resolveActiveOutput())
    val currentOutput: StateFlow<ConnectedAudioOutput> = _currentOutput.asStateFlow()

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
        val previous = lastDispatchedOutput
        if (previous?.memoryKey() != resolved.memoryKey()) {
            lastDispatchedOutput = resolved
            if (previous != null) {
                onOutputChanged?.invoke(previous, resolved)
            }
        }
    }

    private fun resolveActiveOutput(): ConnectedAudioOutput {
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: emptyArray()

        val btDevice = outputs.firstOrNull { isBluetoothOutput(it.type) }
        if (btDevice != null) {
            val productName = runCatching { btDevice.productName?.toString()?.trim() }.getOrNull().orEmpty()
            val btAddress = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    btDevice.address?.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }
                } else {
                    null
                }
            }.getOrNull()
            val label = if (productName.isNotBlank() && !productName.equals(Build.MODEL, ignoreCase = true)) {
                "Bluetooth • $productName"
            } else {
                "Bluetooth Earbuds / Audio"
            }
            return ConnectedAudioOutput(
                profile = OutputDeviceProfile.BLUETOOTH,
                deviceName = label,
                rawDeviceType = btDevice.type,
                rawProductName = productName,
                bluetoothAddress = btAddress
            )
        }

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
                bluetoothAddress = null
            )
        }

        return ConnectedAudioOutput(
            profile = OutputDeviceProfile.SPEAKER,
            deviceName = "Built-in Stereo Speaker",
            rawDeviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            rawProductName = "Built-in Stereo Speaker",
            bluetoothAddress = null
        )
    }

    private fun isBluetoothOutput(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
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
