package com.equiliser.dsp.audio.mic

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Smart Audio Routing Manager for Live Mic / Megaphone.
 * Discovers built-in Bottom/Top mics, wired headset mics, Bluetooth earphone mics,
 * Bluetooth A2DP/LE speakers, and wired AUX/headphone outputs, and detects unsafe
 * internal-speaker feedback conditions.
 */
class LiveMicAudioRouter(
    context: Context,
    private val onRoutesChanged: (LiveMicRouteInfo) -> Unit
) {
    private val appCtx = context.applicationContext
    private val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    private var selectedInputSource = LiveMicInputSource.AUTO
    private var selectedOutputTarget = LiveMicOutputTarget.AUTO_EXTERNAL

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            onRoutesChanged(resolveCurrentRoute())
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            onRoutesChanged(resolveCurrentRoute())
        }
    }

    fun startMonitoring() {
        if (registered) return
        registered = true
        runCatching { audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler) }
        onRoutesChanged(resolveCurrentRoute())
    }

    fun stopMonitoring() {
        if (!registered) return
        registered = false
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
        releaseBluetoothMicRouting()
    }

    fun setPreferences(input: LiveMicInputSource, output: LiveMicOutputTarget): LiveMicRouteInfo {
        selectedInputSource = input
        selectedOutputTarget = output
        return resolveCurrentRoute()
    }

    fun findInputDeviceInfo(source: LiveMicInputSource = selectedInputSource): AudioDeviceInfo? {
        val inputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS) }
            .getOrDefault(emptyArray())
        val btMics = inputs.filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        val wiredMics = inputs.filter {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        val builtInMics = inputs.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val bottomMic = builtInMics.firstOrNull { isBottomMic(it) } ?: builtInMics.firstOrNull()
        val topMic = builtInMics.firstOrNull { isTopMic(it) } ?: builtInMics.lastOrNull() ?: builtInMics.firstOrNull()

        return when (source) {
            LiveMicInputSource.AUTO -> wiredMics.firstOrNull() ?: btMics.firstOrNull() ?: bottomMic
            LiveMicInputSource.PHONE_BOTTOM -> bottomMic
            LiveMicInputSource.PHONE_TOP -> topMic
            LiveMicInputSource.WIRED_HEADSET -> wiredMics.firstOrNull() ?: bottomMic
            LiveMicInputSource.BLUETOOTH_MIC -> btMics.firstOrNull() ?: bottomMic
        }
    }

    fun findOutputDeviceInfo(target: LiveMicOutputTarget = selectedOutputTarget): AudioDeviceInfo? {
        val outputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrDefault(emptyArray())
        val wiredOutputs = outputs.filter {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_AUX_LINE ||
                it.type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
                it.type == AudioDeviceInfo.TYPE_LINE_DIGITAL ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        val btOutputs = outputs.filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET))
        }
        val builtInSpeaker = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

        return when (target) {
            LiveMicOutputTarget.AUTO_EXTERNAL -> wiredOutputs.firstOrNull() ?: btOutputs.firstOrNull() ?: builtInSpeaker
            LiveMicOutputTarget.BLUETOOTH_SPEAKER -> btOutputs.firstOrNull() ?: wiredOutputs.firstOrNull() ?: builtInSpeaker
            LiveMicOutputTarget.WIRED_AUX -> wiredOutputs.firstOrNull() ?: btOutputs.firstOrNull() ?: builtInSpeaker
        }
    }

    fun resolveCurrentRoute(): LiveMicRouteInfo {
        val inputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS) }
            .getOrDefault(emptyArray())
        val hasWiredMic = inputs.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        val hasBtMic = inputs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

        val chosenIn = findInputDeviceInfo(selectedInputSource)
        val chosenOut = findOutputDeviceInfo(selectedOutputTarget)
        val isWiredOut = chosenOut != null && (
            chosenOut.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                chosenOut.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                chosenOut.type == AudioDeviceInfo.TYPE_AUX_LINE ||
                chosenOut.type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
                chosenOut.type == AudioDeviceInfo.TYPE_LINE_DIGITAL ||
                chosenOut.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                chosenOut.type == AudioDeviceInfo.TYPE_USB_DEVICE
            )
        val isBtOut = chosenOut != null && (
            chosenOut.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (chosenOut.type == AudioDeviceInfo.TYPE_BLE_SPEAKER || chosenOut.type == AudioDeviceInfo.TYPE_BLE_HEADSET))
            )

        val availableInputs = buildList {
            add(LiveMicInputSource.AUTO)
            add(LiveMicInputSource.PHONE_BOTTOM)
            add(LiveMicInputSource.PHONE_TOP)
            if (hasWiredMic) add(LiveMicInputSource.WIRED_HEADSET)
            if (hasBtMic) add(LiveMicInputSource.BLUETOOTH_MIC)
        }

        return LiveMicRouteInfo(
            inputDeviceId = chosenIn?.id ?: 0,
            inputDeviceName = formatInputName(chosenIn),
            outputDeviceId = chosenOut?.id ?: 0,
            outputDeviceName = formatOutputName(chosenOut),
            hasExternalSpeaker = isWiredOut || isBtOut,
            isBluetoothOutput = isBtOut,
            isWiredOutput = isWiredOut,
            hasWiredMic = hasWiredMic,
            hasBluetoothMic = hasBtMic,
            availableInputsSummary = availableInputs
        )
    }

    /**
     * Enables Bluetooth HFP/SCO or BLE communication device routing when the user explicitly
     * chooses Bluetooth Earphone Mic input. Keep untouched for pure A2DP speaker output so music
     * bandwidth remains high fidelity.
     */
    fun applyBluetoothMicRoutingIfNeeded(inputSource: LiveMicInputSource) {
        if (inputSource != LiveMicInputSource.BLUETOOTH_MIC) {
            releaseBluetoothMicRouting()
            return
        }
        val btMic = findInputDeviceInfo(LiveMicInputSource.BLUETOOTH_MIC) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val commTarget = audioManager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (commTarget != null) {
                    audioManager.setCommunicationDevice(commTarget)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                if (btMic.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO && !audioManager.isBluetoothScoOn) {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                }
            }
        }
    }

    fun releaseBluetoothMicRouting() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                if (audioManager.isBluetoothScoOn) {
                    audioManager.isBluetoothScoOn = false
                    audioManager.stopBluetoothSco()
                }
            }
        }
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

    private fun isBottomMic(info: AudioDeviceInfo): Boolean {
        val addr = info.address.lowercase()
        if (addr.contains("bottom") || (!addr.contains("back") && addr.contains("main"))) return true
        val y = resolveMicPositionY(info)
        return y != null && y < 0f
    }

    private fun isTopMic(info: AudioDeviceInfo): Boolean {
        val addr = info.address.lowercase()
        if (addr.contains("top") || addr.contains("secondary") || addr.contains("back")) return true
        val y = resolveMicPositionY(info)
        return y != null && y > 0.05f
    }

    private fun formatInputName(info: AudioDeviceInfo?): String {
        if (info == null) return "Built-in Mic"
        return when (info.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headset Mic"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Microphone"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> info.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth Mic"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> info.productName?.toString()?.takeIf { it.isNotBlank() } ?: "LE Audio Mic"
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> if (isTopMic(info)) "Phone Top Mic" else "Phone Bottom Mic"
            else -> info.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Microphone"
        }
    }

    private fun formatOutputName(info: AudioDeviceInfo?): String {
        if (info == null) return "Phone Speaker"
        val custom = info.productName?.toString()?.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, true) }
        return when (info.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> custom ?: "Bluetooth Speaker"
            AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_HEADSET -> custom ?: "LE Audio Speaker"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headphones / AUX"
            AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Wired AUX Speaker"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> custom ?: "USB Speaker / DAC"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone Speaker (Loop Risk)"
            else -> custom ?: "Audio Output"
        }
    }
}
