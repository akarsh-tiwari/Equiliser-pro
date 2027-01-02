package com.equiliser.dsp.audio.mic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.equiliser.dsp.audio.AudioRouteEndpoint
import com.equiliser.dsp.audio.AudioRouteFilter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin routing policy decision for Live Mic HAL configuration.
 * Enforces Case A (non-BT mic -> ANY output) and Case B (BT mic -> ANY output).
 */
data class LiveMicHalRoutePolicy(
    val isBluetoothMicInput: Boolean,
    val isBluetoothMediaOutput: Boolean,
    val isBuiltinSpeakerOutput: Boolean,
    val isPhoneToPhoneFeedbackRisk: Boolean,
    val isDualBtRadioConflict: Boolean,
    val avoidLowLatencyOutput: Boolean,
    val useCommunicationMode: Boolean,
    val requestedSpeakerphoneOn: Boolean,
    val hintMessage: String?
)

object LiveMicRoutePolicyResolver {
    fun resolve(
        inputType: Int,
        inputAddress: String,
        inputName: String,
        outputType: Int,
        outputAddress: String,
        outputName: String
    ): LiveMicHalRoutePolicy {
        val isBtMic = AudioRouteFilter.isBluetoothInputType(inputType)
        val isBtOut = AudioRouteFilter.isBluetoothOutputType(outputType)
        val isBtHqOut = AudioRouteFilter.isBluetoothHighQualityOutputType(outputType)
        val isBuiltinMic = inputType == AudioRouteFilter.TYPE_BUILTIN_MIC
        val isBuiltinSpeaker = outputType == AudioRouteFilter.TYPE_BUILTIN_SPEAKER
        val phoneToPhone = isBuiltinMic && isBuiltinSpeaker

        val sameBtDevice = isBtMic && isBtOut && run {
            val a = inputAddress.trim().uppercase()
            val b = outputAddress.trim().uppercase()
            if (a.isNotEmpty() && a != "02:00:00:00:00:00" && b.isNotEmpty() && b != "02:00:00:00:00:00") {
                a == b
            } else {
                val nA = inputName.trim().lowercase()
                val nB = outputName.trim().lowercase()
                nA.isNotEmpty() && nA == nB
            }
        }
        val dualBtConflict = isBtMic && isBtHqOut && !sameBtDevice
        val btMicToExternalWiredOrSpeaker = isBtMic && !isBtOut

        val hint = when {
            dualBtConflict ->
                "Single Bluetooth radio limitation: BT Mic ($inputName) cannot stream stereo A2DP to a different BT device ($outputName). Routing to closest valid sink."
            btMicToExternalWiredOrSpeaker ->
                "BT Mic active — some Android devices override Speaker/AUX output back to the headset earpiece. Verified live route shown below."
            phoneToPhone ->
                "Phone-to-Phone Feedback Guard Active: output gain capped & anti-howl notches armed."
            else -> null
        }

        return LiveMicHalRoutePolicy(
            isBluetoothMicInput = isBtMic,
            isBluetoothMediaOutput = isBtHqOut,
            isBuiltinSpeakerOutput = isBuiltinSpeaker,
            isPhoneToPhoneFeedbackRisk = phoneToPhone,
            isDualBtRadioConflict = dualBtConflict,
            // CRITICAL: Android HAL rejects PERFORMANCE_MODE_LOW_LATENCY on Bluetooth A2DP/BLE
            // and silently dumps audio back to the phone built-in speaker!
            avoidLowLatencyOutput = isBtHqOut || isBtOut,
            // Only enter communication mode when capturing from a Bluetooth SCO/BLE mic.
            useCommunicationMode = isBtMic,
            requestedSpeakerphoneOn = isBuiltinSpeaker && !isBtOut,
            hintMessage = hint
        )
    }

    fun isRouteHijacked(
        requestedOutputType: Int,
        actualOutputType: Int
    ): Boolean {
        if (requestedOutputType <= 0 || actualOutputType <= 0) return false
        if (requestedOutputType == actualOutputType) return false
        val reqExternal = AudioRouteFilter.isBluetoothOutputType(requestedOutputType) ||
            AudioRouteFilter.isWiredOrUsbOutputType(requestedOutputType)
        val actExternal = AudioRouteFilter.isBluetoothOutputType(actualOutputType) ||
            AudioRouteFilter.isWiredOrUsbOutputType(actualOutputType)
        // E.g. user requested BT earphone or Wired AUX, but HAL routed to Phone Speaker
        if (reqExternal && actualOutputType == AudioRouteFilter.TYPE_BUILTIN_SPEAKER) return true
        // E.g. user requested Phone Speaker or Wired AUX, but HAL hijacked to BT earpiece/SCO
        if (requestedOutputType == AudioRouteFilter.TYPE_BUILTIN_SPEAKER && actExternal) return true
        if (AudioRouteFilter.isWiredOrUsbOutputType(requestedOutputType) &&
            AudioRouteFilter.isBluetoothOutputType(actualOutputType)
        ) return true
        if (AudioRouteFilter.isBluetoothOutputType(requestedOutputType) &&
            AudioRouteFilter.isWiredOrUsbOutputType(actualOutputType)
        ) return true
        return false
    }
}

/**
 * Smart Independent Audio Routing Manager for Live Mic / Megaphone.
 * Discovers deduplicated Inputs (Mics) and Outputs (Speakers/Earphones), handles
 * deterministic Android HAL mode switching (Case A non-BT mic vs Case B BT SCO/BLE mic),
 * and detects unexpected disconnections or OEM HAL hijacking.
 */
class LiveMicAudioRouter(
    context: Context,
    private val onRoutesChanged: (LiveMicRouteInfo, disconnectedFallbackNote: String?) -> Unit
) {
    private val appCtx = context.applicationContext
    private val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    private var selectedInputSource = LiveMicInputSource.AUTO
    private var selectedOutputTarget = LiveMicOutputTarget.AUTO_EXTERNAL
    private var selectedInputKey = AudioRouteFilter.KEY_AUTO
    private var selectedOutputKey = AudioRouteFilter.KEY_AUTO

    private var lastKnownExplicitInputKey: String? = null
    private var lastKnownExplicitOutputKey: String? = null
    private var previousAudioMode: Int? = null
    private var scoActive = AtomicBoolean(false)

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            onRoutesChanged(resolveCurrentRoute(), null)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val fallbackNote = checkExplicitDisconnectFallback()
            onRoutesChanged(resolveCurrentRoute(), fallbackNote)
        }
    }

    fun startMonitoring() {
        if (registered) return
        registered = true
        runCatching { audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler) }
        onRoutesChanged(resolveCurrentRoute(), null)
    }

    fun stopMonitoring() {
        if (!registered) return
        registered = false
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
        releaseBluetoothMicRouting()
    }

    fun setPreferences(
        inputSource: LiveMicInputSource,
        outputTarget: LiveMicOutputTarget,
        inputKey: String = selectedInputKey,
        outputKey: String = selectedOutputKey
    ): LiveMicRouteInfo {
        selectedInputSource = inputSource
        selectedOutputTarget = outputTarget
        selectedInputKey = inputKey
        selectedOutputKey = outputKey
        lastKnownExplicitInputKey = inputKey.takeIf { it != AudioRouteFilter.KEY_AUTO }
        lastKnownExplicitOutputKey = outputKey.takeIf { it != AudioRouteFilter.KEY_AUTO }
        return resolveCurrentRoute()
    }

    fun setExplicitDeviceKeys(inputKey: String, outputKey: String): LiveMicRouteInfo {
        selectedInputKey = inputKey
        selectedOutputKey = outputKey
        lastKnownExplicitInputKey = inputKey.takeIf { it != AudioRouteFilter.KEY_AUTO }
        lastKnownExplicitOutputKey = outputKey.takeIf { it != AudioRouteFilter.KEY_AUTO }
        selectedInputSource = when (inputKey) {
            AudioRouteFilter.KEY_AUTO -> LiveMicInputSource.AUTO
            AudioRouteFilter.KEY_PHONE_MIC_BOTTOM -> LiveMicInputSource.PHONE_BOTTOM
            AudioRouteFilter.KEY_PHONE_MIC_TOP -> LiveMicInputSource.PHONE_TOP
            else -> {
                val ep = enumerateInputs().firstOrNull { it.key == inputKey }
                when {
                    ep?.isBluetooth == true -> LiveMicInputSource.BLUETOOTH_MIC
                    ep?.isWiredOrUsb == true -> LiveMicInputSource.WIRED_HEADSET
                    else -> LiveMicInputSource.AUTO
                }
            }
        }
        selectedOutputTarget = when (outputKey) {
            AudioRouteFilter.KEY_AUTO -> LiveMicOutputTarget.AUTO_EXTERNAL
            AudioRouteFilter.KEY_PHONE_SPEAKER -> LiveMicOutputTarget.PHONE_SPEAKER
            else -> {
                val ep = enumerateOutputs().firstOrNull { it.key == outputKey }
                when {
                    ep?.isBluetooth == true -> LiveMicOutputTarget.BLUETOOTH_SPEAKER
                    ep?.isWiredOrUsb == true -> LiveMicOutputTarget.WIRED_AUX
                    ep?.isBuiltIn == true -> LiveMicOutputTarget.PHONE_SPEAKER
                    else -> LiveMicOutputTarget.AUTO_EXTERNAL
                }
            }
        }
        return resolveCurrentRoute()
    }

    fun enumerateInputs(): List<AudioRouteEndpoint> {
        val inputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS) }
            .getOrDefault(emptyArray())
        val descriptors = inputs.map { info ->
            val addr = runCatching { info.address.orEmpty() }.getOrDefault("")
            val name = runCatching { info.productName?.toString().orEmpty() }.getOrDefault("")
            val isBottom = info.type == AudioDeviceInfo.TYPE_BUILTIN_MIC && isBottomMic(info)
            val isTop = info.type == AudioDeviceInfo.TYPE_BUILTIN_MIC && isTopMic(info)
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

    fun enumerateOutputs(): List<AudioRouteEndpoint> {
        val outputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrDefault(emptyArray())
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

    fun findDeviceById(deviceId: Int, isInput: Boolean): AudioDeviceInfo? {
        if (deviceId <= 0) return null
        val flag = if (isInput) AudioManager.GET_DEVICES_INPUTS else AudioManager.GET_DEVICES_OUTPUTS
        return runCatching { audioManager.getDevices(flag) }
            .getOrDefault(emptyArray())
            .firstOrNull { it.id == deviceId }
    }

    fun findInputDeviceInfo(
        source: LiveMicInputSource = selectedInputSource,
        deviceKey: String = selectedInputKey
    ): AudioDeviceInfo? {
        val inputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS) }
            .getOrDefault(emptyArray())
            .filter { !AudioRouteFilter.isInternalNonRoutableType(it.type) }

        val builtInMics = inputs.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val bottomMic = builtInMics.firstOrNull { isBottomMic(it) } ?: builtInMics.firstOrNull()
        val topMic = builtInMics.firstOrNull { isTopMic(it) && it.id != bottomMic?.id }
            ?: builtInMics.lastOrNull() ?: bottomMic
        val btMics = inputs.filter { AudioRouteFilter.isBluetoothInputType(it.type) }
        val wiredMics = inputs.filter { AudioRouteFilter.isWiredOrUsbInputType(it.type) }

        if (deviceKey != AudioRouteFilter.KEY_AUTO) {
            when (deviceKey) {
                AudioRouteFilter.KEY_PHONE_MIC_BOTTOM -> return bottomMic
                AudioRouteFilter.KEY_PHONE_MIC_TOP -> return topMic
                else -> {
                    val exact = inputs.firstOrNull { info ->
                        val addr = runCatching { info.address.orEmpty() }.getOrDefault("")
                        val name = runCatching { info.productName?.toString().orEmpty() }.getOrDefault("")
                        AudioRouteFilter.buildStableKey(info.type, addr, name) == deviceKey
                    }
                    if (exact != null) return exact
                }
            }
        }

        return when (source) {
            LiveMicInputSource.AUTO -> wiredMics.firstOrNull() ?: btMics.firstOrNull() ?: bottomMic
            LiveMicInputSource.PHONE_BOTTOM -> bottomMic
            LiveMicInputSource.PHONE_TOP -> topMic
            LiveMicInputSource.WIRED_HEADSET -> wiredMics.firstOrNull() ?: bottomMic
            LiveMicInputSource.BLUETOOTH_MIC -> btMics.firstOrNull() ?: bottomMic
        }
    }

    fun findOutputDeviceInfo(
        target: LiveMicOutputTarget = selectedOutputTarget,
        deviceKey: String = selectedOutputKey
    ): AudioDeviceInfo? {
        val outputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrDefault(emptyArray())
            .filter { !AudioRouteFilter.isInternalNonRoutableType(it.type) }

        val wiredOutputs = outputs.filter { AudioRouteFilter.isWiredOrUsbOutputType(it.type) }
        val btHqOutputs = outputs.filter { AudioRouteFilter.isBluetoothHighQualityOutputType(it.type) }
        val btScoOutputs = outputs.filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        val builtInSpeaker = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

        if (deviceKey != AudioRouteFilter.KEY_AUTO) {
            if (deviceKey == AudioRouteFilter.KEY_PHONE_SPEAKER) return builtInSpeaker
            val exact = outputs.firstOrNull { info ->
                val addr = runCatching { info.address.orEmpty() }.getOrDefault("")
                val name = runCatching { info.productName?.toString().orEmpty() }.getOrDefault("")
                AudioRouteFilter.buildStableKey(info.type, addr, name) == deviceKey
            }
            if (exact != null) return exact
        }

        return when (target) {
            LiveMicOutputTarget.AUTO_EXTERNAL ->
                wiredOutputs.firstOrNull() ?: btHqOutputs.firstOrNull() ?: builtInSpeaker
            LiveMicOutputTarget.BLUETOOTH_SPEAKER ->
                btHqOutputs.firstOrNull() ?: btScoOutputs.firstOrNull() ?: wiredOutputs.firstOrNull() ?: builtInSpeaker
            LiveMicOutputTarget.WIRED_AUX ->
                wiredOutputs.firstOrNull() ?: btHqOutputs.firstOrNull() ?: builtInSpeaker
            LiveMicOutputTarget.PHONE_SPEAKER ->
                builtInSpeaker
        }
    }

    private fun checkExplicitDisconnectFallback(): String? {
        val inputs = enumerateInputs()
        val outputs = enumerateOutputs()
        val savedIn = lastKnownExplicitInputKey
        val savedOut = lastKnownExplicitOutputKey

        if (savedOut != null && savedOut != AudioRouteFilter.KEY_PHONE_SPEAKER &&
            outputs.none { it.key == savedOut }
        ) {
            lastKnownExplicitOutputKey = null
            selectedOutputKey = AudioRouteFilter.KEY_AUTO
            selectedOutputTarget = LiveMicOutputTarget.AUTO_EXTERNAL
            val resolvedNow = findOutputDeviceInfo(LiveMicOutputTarget.AUTO_EXTERNAL, AudioRouteFilter.KEY_AUTO)
            val fallbackName = formatOutputName(resolvedNow)
            return "Selected output disconnected — switched safely to $fallbackName"
        }
        if (savedIn != null && savedIn != AudioRouteFilter.KEY_PHONE_MIC_BOTTOM &&
            savedIn != AudioRouteFilter.KEY_PHONE_MIC_TOP &&
            inputs.none { it.key == savedIn }
        ) {
            lastKnownExplicitInputKey = null
            selectedInputKey = AudioRouteFilter.KEY_AUTO
            selectedInputSource = LiveMicInputSource.AUTO
            val resolvedNow = findInputDeviceInfo(LiveMicInputSource.AUTO, AudioRouteFilter.KEY_AUTO)
            return "Selected mic disconnected — switched to ${formatInputName(resolvedNow)}"
        }
        return null
    }

    fun resolveCurrentRoute(): LiveMicRouteInfo {
        val inputEndpoints = enumerateInputs()
        val outputEndpoints = enumerateOutputs()
        val hasWiredMic = inputEndpoints.any { it.isWiredOrUsb }
        val hasBtMic = inputEndpoints.any { it.isBluetooth }

        val chosenIn = findInputDeviceInfo(selectedInputSource, selectedInputKey)
        val chosenOut = findOutputDeviceInfo(selectedOutputTarget, selectedOutputKey)

        val inType = chosenIn?.type ?: AudioDeviceInfo.TYPE_BUILTIN_MIC
        val inAddr = runCatching { chosenIn?.address.orEmpty() }.getOrDefault("")
        val inName = formatInputName(chosenIn)
        val inNameHi = formatInputNameHi(chosenIn)

        val outType = chosenOut?.type ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val outAddr = runCatching { chosenOut?.address.orEmpty() }.getOrDefault("")
        val outName = formatOutputName(chosenOut)
        val outNameHi = formatOutputNameHi(chosenOut)

        val policy = LiveMicRoutePolicyResolver.resolve(
            inputType = inType,
            inputAddress = inAddr,
            inputName = inName,
            outputType = outType,
            outputAddress = outAddr,
            outputName = outName
        )

        val isWiredOut = AudioRouteFilter.isWiredOrUsbOutputType(outType)
        val isBtOut = AudioRouteFilter.isBluetoothOutputType(outType)
        val isBtIn = AudioRouteFilter.isBluetoothInputType(inType)

        val availableInputs = buildList {
            add(LiveMicInputSource.AUTO)
            add(LiveMicInputSource.PHONE_BOTTOM)
            add(LiveMicInputSource.PHONE_TOP)
            if (hasWiredMic) add(LiveMicInputSource.WIRED_HEADSET)
            if (hasBtMic) add(LiveMicInputSource.BLUETOOTH_MIC)
        }

        val resolvedInKey = if (selectedInputKey != AudioRouteFilter.KEY_AUTO &&
            inputEndpoints.any { it.key == selectedInputKey }
        ) {
            selectedInputKey
        } else {
            AudioRouteFilter.KEY_AUTO
        }
        val resolvedOutKey = if (selectedOutputKey != AudioRouteFilter.KEY_AUTO &&
            outputEndpoints.any { it.key == selectedOutputKey }
        ) {
            selectedOutputKey
        } else {
            AudioRouteFilter.KEY_AUTO
        }

        return LiveMicRouteInfo(
            inputDeviceId = chosenIn?.id ?: 0,
            inputDeviceType = inType,
            inputDeviceName = inName,
            inputDeviceNameHi = inNameHi,
            inputDeviceKey = resolvedInKey,
            outputDeviceId = chosenOut?.id ?: 0,
            outputDeviceType = outType,
            outputDeviceName = outName,
            outputDeviceNameHi = outNameHi,
            outputDeviceKey = resolvedOutKey,
            actualInputDeviceId = chosenIn?.id ?: 0,
            actualInputDeviceType = inType,
            actualInputDeviceName = inName,
            actualOutputDeviceId = chosenOut?.id ?: 0,
            actualOutputDeviceType = outType,
            actualOutputDeviceName = outName,
            isRouteVerified = false,
            isRouteHijacked = false,
            isDualBtRadioConflict = policy.isDualBtRadioConflict,
            isPhoneToPhoneFeedbackGuard = policy.isPhoneToPhoneFeedbackRisk,
            routeHintMessage = policy.hintMessage,
            hasExternalSpeaker = isWiredOut || isBtOut,
            isBluetoothInput = isBtIn,
            isBluetoothOutput = isBtOut,
            isWiredOutput = isWiredOut,
            hasWiredMic = hasWiredMic,
            hasBluetoothMic = hasBtMic,
            avoidLowLatencyOutput = policy.avoidLowLatencyOutput,
            availableInputsSummary = availableInputs,
            availableInputEndpoints = inputEndpoints,
            availableOutputEndpoints = outputEndpoints
        )
    }

    /**
     * Deterministic HAL mode configuration before creating AudioRecord/AudioTrack:
     * - Case A (Non-BT mic -> ANY output): Force MODE_NORMAL, tear down SCO/communicationDevice,
     *   set isSpeakerphoneOn = true ONLY when target output is TYPE_BUILTIN_SPEAKER.
     * - Case B (BT SCO/BLE mic -> ANY output): Enable communication routing (API 31+
     *   setCommunicationDevice or legacy startBluetoothSco with bounded wait for SCO_AUDIO_STATE_CONNECTED).
     */
    fun applyHalRoutingForStart(
        targetInput: AudioDeviceInfo?,
        targetOutput: AudioDeviceInfo?,
        onScoStateWaiting: ((Boolean) -> Unit)? = null
    ): Boolean {
        val inType = targetInput?.type ?: AudioDeviceInfo.TYPE_BUILTIN_MIC
        val outType = targetOutput?.type ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val isBtMic = AudioRouteFilter.isBluetoothInputType(inType)
        val isBuiltinSpeakerOut = outType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER

        if (previousAudioMode == null) {
            previousAudioMode = runCatching { audioManager.mode }.getOrNull()
        }

        if (!isBtMic) {
            // Case A: Non-Bluetooth-SCO Mic -> ANY Output (BT A2DP HQ, Wired, USB, or Phone Speaker)
            // Explicitly turn off SCO, clear API 31+ communication device, and force MODE_NORMAL.
            releaseBluetoothMicRouting(restorePreviousMode = false)
            runCatching { audioManager.mode = AudioManager.MODE_NORMAL }
            @Suppress("DEPRECATION")
            runCatching {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
                audioManager.isSpeakerphoneOn = isBuiltinSpeakerOut
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { audioManager.clearCommunicationDevice() }
            }
            onScoStateWaiting?.invoke(false)
            return true
        }

        // Case B: Bluetooth SCO / BLE Headset Mic -> Output (Phone Speaker, Wired AUX, or BT Headset)
        onScoStateWaiting?.invoke(true)
        var connected = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                val commDevices = audioManager.availableCommunicationDevices
                val targetAddr = runCatching { targetInput?.address.orEmpty() }.getOrDefault("")
                val targetName = runCatching { targetInput?.productName?.toString().orEmpty() }.getOrDefault("")
                val commTarget = commDevices.firstOrNull { dev ->
                    val addr = runCatching { dev.address.orEmpty() }.getOrDefault("")
                    val name = runCatching { dev.productName?.toString().orEmpty() }.getOrDefault("")
                    (AudioRouteFilter.isBluetoothInputType(dev.type)) &&
                        ((targetAddr.isNotEmpty() && addr.equals(targetAddr, ignoreCase = true)) ||
                            (targetName.isNotEmpty() && name.equals(targetName, ignoreCase = true)))
                } ?: commDevices.firstOrNull { AudioRouteFilter.isBluetoothInputType(it.type) }

                if (commTarget != null) {
                    connected = audioManager.setCommunicationDevice(commTarget)
                }
            }
            if (isBuiltinSpeakerOut) {
                @Suppress("DEPRECATION")
                runCatching { audioManager.isSpeakerphoneOn = true }
            } else {
                @Suppress("DEPRECATION")
                runCatching { audioManager.isSpeakerphoneOn = false }
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                if (inType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    connected = startLegacyScoWithTimeout(timeoutMs = 1800L)
                } else {
                    connected = true
                }
                audioManager.isSpeakerphoneOn = isBuiltinSpeakerOut
            }
        }
        scoActive.set(connected)
        onScoStateWaiting?.invoke(false)
        return connected
    }

    @Suppress("DEPRECATION")
    private fun startLegacyScoWithTimeout(timeoutMs: Long): Boolean {
        if (audioManager.isBluetoothScoOn) return true
        val latch = CountDownLatch(1)
        val connectedFlag = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val state = intent?.getIntExtra(
                    AudioManager.EXTRA_SCO_AUDIO_STATE,
                    AudioManager.SCO_AUDIO_STATE_DISCONNECTED
                ) ?: AudioManager.SCO_AUDIO_STATE_DISCONNECTED
                if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                    connectedFlag.set(true)
                    latch.countDown()
                } else if (state == AudioManager.SCO_AUDIO_STATE_ERROR) {
                    latch.countDown()
                }
            }
        }
        return try {
            val filter = IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appCtx.registerReceiver(receiver, filter)
            }
            audioManager.startBluetoothSco()
            audioManager.isBluetoothScoOn = true
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            connectedFlag.get() || audioManager.isBluetoothScoOn
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { appCtx.unregisterReceiver(receiver) }
        }
    }

    /**
     * Enables/disables speakerphone override ONLY when HAL hijacks a BT-mic -> Phone-Speaker route.
     */
    fun applySpeakerphoneOverride(speakerphoneOn: Boolean) {
        @Suppress("DEPRECATION")
        runCatching {
            audioManager.isSpeakerphoneOn = speakerphoneOn
        }
    }

    fun releaseBluetoothMicRouting(restorePreviousMode: Boolean = true) {
        scoActive.set(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        }
        @Suppress("DEPRECATION")
        runCatching {
            if (audioManager.isBluetoothScoOn) {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
            } else {
                audioManager.stopBluetoothSco()
            }
        }
        @Suppress("DEPRECATION")
        runCatching { audioManager.isSpeakerphoneOn = false }
        if (restorePreviousMode) {
            previousAudioMode = null
            runCatching {
                audioManager.mode = AudioManager.MODE_NORMAL
            }
        }
    }

    fun formatInputName(info: AudioDeviceInfo?): String {
        if (info == null) return "Phone Built-in Mic"
        val custom = info.productName?.toString()?.trim()?.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, true) }
        return when (info.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> custom?.let { "Wired Mic • $it" } ?: "Wired Headset Mic"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> custom?.let { "USB Mic • $it" } ?: "USB Mic"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> custom ?: "Bluetooth Earphone/Headset Mic"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> custom ?: "LE Audio Mic"
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> if (isTopMic(info)) "Phone Top Mic" else "Phone Built-in Mic"
            else -> custom ?: "Microphone"
        }
    }

    fun formatInputNameHi(info: AudioDeviceInfo?): String {
        if (info == null) return "फोन इनबिल्ट माइक"
        val custom = info.productName?.toString()?.trim()?.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, true) }
        return when (info.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> custom?.let { "वायर्ड माइक • $it" } ?: "वायर्ड हेडसेट माइक"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> custom?.let { "USB माइक • $it" } ?: "USB माइक"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> custom?.let { "ब्लूटूथ माइक • $it" } ?: "ब्लूटूथ माइक"
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> if (isTopMic(info)) "फोन टॉप माइक" else "फोन इनबिल्ट माइक"
            else -> custom ?: "माइक"
        }
    }

    fun formatOutputName(info: AudioDeviceInfo?): String {
        if (info == null) return "Phone Speaker"
        val custom = info.productName?.toString()?.trim()?.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, true) }
        return when (info.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> custom ?: "Bluetooth Speaker (HQ)"
            AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_HEADSET -> custom ?: "LE Audio Speaker (HQ)"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> custom?.let { "$it (Call)" } ?: "Bluetooth Headset (Call)"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Earphones / AUX"
            AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Wired AUX Speaker"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> custom ?: "USB DAC / Headphones"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone Speaker"
            else -> custom ?: "Audio Output"
        }
    }

    fun formatOutputNameHi(info: AudioDeviceInfo?): String {
        if (info == null) return "फोन स्पीकर"
        val custom = info.productName?.toString()?.trim()?.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, true) }
        return when (info.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_HEADSET ->
                custom?.let { "$it (ब्लूटूथ HQ)" } ?: "ब्लूटूथ स्पीकर / ईयरफोन"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> custom?.let { "$it (कॉल)" } ?: "ब्लूटूथ हेडसेट"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL ->
                "वायर्ड ईयरफोन / AUX"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> custom?.let { "USB DAC • $it" } ?: "USB DAC / हेडफोन"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "फोन स्पीकर"
            else -> custom ?: "ऑडियो आउटपुट"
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
}
