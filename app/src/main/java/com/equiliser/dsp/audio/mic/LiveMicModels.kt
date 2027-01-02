package com.equiliser.dsp.audio.mic

import androidx.compose.runtime.Immutable

enum class LiveMicPreset(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val description: String,
    val params: LiveMicParams
) {
    STAGE_ANNOUNCER(
        id = "stage_announcer",
        displayName = "Stage Announcer",
        shortLabel = "Stage",
        description = "Deep sub-bass punch, warm radio proximity, crisp projection",
        params = LiveMicParams(
            preampGainDb = 11.5f,
            bassBoostDb = 9.5f,
            bassFreqHz = 82f,
            vocalPresenceDb = 4.5f,
            vocalPresenceFreqHz = 3600f,
            rumbleHpfHz = 55f,
            noiseGateEnabled = true,
            noiseGateThresholdDb = -43f,
            dePlosiveEnabled = true,
            dePlosiveStrength = 0.80f,
            agcEnabled = true,
            agcTargetDb = -9.5f,
            agcMaxBoostDb = 16f,
            compThresholdDb = -18f,
            compRatio = 3.8f,
            limiterCeilingDb = -0.7f,
            freqShiftEnabled = true,
            freqShiftHz = 6.5f,
            phaseInvertEnabled = false,
            autoNotchEnabled = true,
            panicDuckingEnabled = true
        )
    ),
    CRISP_MEGAPHONE(
        id = "crisp_megaphone",
        displayName = "Crisp Megaphone",
        shortLabel = "Megaphone",
        description = "Max vocal loudness, sharp 3.8 kHz cut-through, aggressive feedback shield",
        params = LiveMicParams(
            preampGainDb = 16.0f,
            bassBoostDb = 3.5f,
            bassFreqHz = 105f,
            vocalPresenceDb = 8.5f,
            vocalPresenceFreqHz = 4100f,
            rumbleHpfHz = 95f,
            noiseGateEnabled = true,
            noiseGateThresholdDb = -39f,
            dePlosiveEnabled = true,
            dePlosiveStrength = 0.85f,
            agcEnabled = true,
            agcTargetDb = -7.0f,
            agcMaxBoostDb = 21f,
            compThresholdDb = -20f,
            compRatio = 5.0f,
            limiterCeilingDb = -0.4f,
            freqShiftEnabled = true,
            freqShiftHz = 8.5f,
            phaseInvertEnabled = false,
            autoNotchEnabled = true,
            panicDuckingEnabled = true
        )
    ),
    PODCAST_STUDIO(
        id = "podcast_studio",
        displayName = "Podcast / Studio",
        shortLabel = "Studio",
        description = "Natural broadcast clarity, balanced low-end, transparent leveling",
        params = LiveMicParams(
            preampGainDb = 9.0f,
            bassBoostDb = 4.0f,
            bassFreqHz = 90f,
            vocalPresenceDb = 3.0f,
            vocalPresenceFreqHz = 3400f,
            rumbleHpfHz = 65f,
            noiseGateEnabled = true,
            noiseGateThresholdDb = -46f,
            dePlosiveEnabled = true,
            dePlosiveStrength = 0.72f,
            agcEnabled = true,
            agcTargetDb = -12.0f,
            agcMaxBoostDb = 13f,
            compThresholdDb = -17f,
            compRatio = 2.8f,
            limiterCeilingDb = -1.0f,
            freqShiftEnabled = true,
            freqShiftHz = 4.5f,
            phaseInvertEnabled = false,
            autoNotchEnabled = true,
            panicDuckingEnabled = true
        )
    ),
    WHISPER_BOOST(
        id = "whisper_boost",
        displayName = "Whisper Boost",
        shortLabel = "Whisper",
        description = "Extreme +22 dB AGC lift so soft whispers sound clear and upfront",
        params = LiveMicParams(
            preampGainDb = 20.0f,
            bassBoostDb = 5.0f,
            bassFreqHz = 95f,
            vocalPresenceDb = 6.5f,
            vocalPresenceFreqHz = 4300f,
            rumbleHpfHz = 75f,
            noiseGateEnabled = true,
            noiseGateThresholdDb = -52f,
            dePlosiveEnabled = true,
            dePlosiveStrength = 0.90f,
            agcEnabled = true,
            agcTargetDb = -8.0f,
            agcMaxBoostDb = 24f,
            compThresholdDb = -24f,
            compRatio = 5.5f,
            limiterCeilingDb = -0.6f,
            freqShiftEnabled = true,
            freqShiftHz = 7.0f,
            phaseInvertEnabled = false,
            autoNotchEnabled = true,
            panicDuckingEnabled = true
        )
    )
}

enum class LiveMicInputSource(val label: String, val labelHi: String) {
    AUTO("Auto (Smart)", "ऑटो (स्मार्ट)"),
    PHONE_BOTTOM("Phone Built-in Mic", "फोन इनबिल्ट माइक"),
    PHONE_TOP("Phone Top Mic", "फोन टॉप माइक"),
    WIRED_HEADSET("Wired Headset Mic", "वायर्ड हेडसेट माइक"),
    BLUETOOTH_MIC("Bluetooth Earphone/Headset Mic", "ब्लूटूथ माइक")
}

enum class LiveMicOutputTarget(val label: String, val labelHi: String) {
    AUTO_EXTERNAL("Auto (External First)", "ऑटो (बाहरी पहले)"),
    BLUETOOTH_SPEAKER("Bluetooth Earphone / Speaker (HQ Media)", "ब्लूटूथ स्पीकर / ईयरफोन (HQ)"),
    WIRED_AUX("Wired Earphones / AUX", "वायर्ड ईयरफोन / AUX"),
    PHONE_SPEAKER("Phone Speaker", "फोन स्पीकर")
}

@Immutable
data class LiveMicParams(
    val preampGainDb: Float = 11.5f,
    val bassBoostDb: Float = 9.5f,
    val bassFreqHz: Float = 82f,
    val vocalPresenceDb: Float = 4.5f,
    val vocalPresenceFreqHz: Float = 3600f,
    val rumbleHpfHz: Float = 55f,
    val noiseGateEnabled: Boolean = true,
    val noiseGateThresholdDb: Float = -43f,
    val strictVoiceVadEnabled: Boolean = true,
    val dePlosiveEnabled: Boolean = true,
    val dePlosiveStrength: Float = 0.80f,
    val agcEnabled: Boolean = true,
    val agcTargetDb: Float = -9.5f,
    val agcMaxBoostDb: Float = 16f,
    val compThresholdDb: Float = -18f,
    val compRatio: Float = 3.8f,
    val limiterCeilingDb: Float = -0.7f,
    val freqShiftEnabled: Boolean = true,
    val freqShiftHz: Float = 6.5f,
    val phaseInvertEnabled: Boolean = false,
    val autoNotchEnabled: Boolean = true,
    val panicDuckingEnabled: Boolean = true
)

@Immutable
data class LiveMicTelemetry(
    val inputRms: Float = 0f,
    val outputRms: Float = 0f,
    val outputPeak: Float = 0f,
    val gainReductionDb: Float = 0f,
    val agcBoostDb: Float = 0f,
    val feedbackFreqHz: Float = 0f,
    val activeNotches: Int = 0,
    val howlingDetected: Boolean = false,
    val gateOpen: Boolean = false,
    val isHumanSpeaking: Boolean = false,
    val latencyMs: Float = 0f,
    val spectrum16: List<Float> = List(16) { 0f }
)

@Immutable
data class LiveMicRouteInfo(
    val inputDeviceId: Int = 0,
    val inputDeviceType: Int = 0,
    val inputDeviceName: String = "Phone Built-in Mic",
    val inputDeviceNameHi: String = "फोन इनबिल्ट माइक",
    val inputDeviceKey: String = "AUTO",
    val outputDeviceId: Int = 0,
    val outputDeviceType: Int = 0,
    val outputDeviceName: String = "Phone Speaker",
    val outputDeviceNameHi: String = "फोन स्पीकर",
    val outputDeviceKey: String = "AUTO",
    val actualInputDeviceId: Int = 0,
    val actualInputDeviceType: Int = 0,
    val actualInputDeviceName: String = "Phone Built-in Mic",
    val actualOutputDeviceId: Int = 0,
    val actualOutputDeviceType: Int = 0,
    val actualOutputDeviceName: String = "Phone Speaker",
    val isRouteVerified: Boolean = false,
    val isRouteHijacked: Boolean = false,
    val isDualBtRadioConflict: Boolean = false,
    val isPhoneToPhoneFeedbackGuard: Boolean = false,
    val routeHintMessage: String? = null,
    val hasExternalSpeaker: Boolean = false,
    val isBluetoothInput: Boolean = false,
    val isBluetoothOutput: Boolean = false,
    val isWiredOutput: Boolean = false,
    val hasWiredMic: Boolean = false,
    val hasBluetoothMic: Boolean = false,
    val avoidLowLatencyOutput: Boolean = false,
    val availableInputsSummary: List<LiveMicInputSource> = listOf(
        LiveMicInputSource.AUTO,
        LiveMicInputSource.PHONE_BOTTOM,
        LiveMicInputSource.PHONE_TOP
    ),
    val availableInputEndpoints: List<com.equiliser.dsp.audio.AudioRouteEndpoint> = emptyList(),
    val availableOutputEndpoints: List<com.equiliser.dsp.audio.AudioRouteEndpoint> = emptyList()
)

@Immutable
data class LiveMicRecordingInfo(
    val fileName: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

@Immutable
data class LiveMicUiState(
    val isLive: Boolean = false,
    val isMuted: Boolean = false,
    val isStarting: Boolean = false,
    val isInLiveMicSection: Boolean = false,
    val keepBroadcastInBackground: Boolean = false,
    val usingOboeNative: Boolean = false,
    val preferOboeNative: Boolean = true,
    val hardwareAecActive: Boolean = false,
    val hardwareNsActive: Boolean = false,
    val safetyWarningActive: Boolean = false,
    val safetyAttenuationApplied: Boolean = false,
    val volumeTriggerEnabled: Boolean = false,
    val lockScreenHudEnabled: Boolean = true,
    val talkoverDuckingEnabled: Boolean = true,
    val talkoverDuckLevelPercent: Float = 22f,
    val talkoverStreamFallbackEnabled: Boolean = false,
    val isHumanSpeaking: Boolean = false,
    val isMusicDucked: Boolean = false,
    val isRecording: Boolean = false,
    val recordingElapsedSec: Long = 0L,
    val lastSavedRecordingPath: String? = null,
    val savedRecordings: List<LiveMicRecordingInfo> = emptyList(),
    val activePreset: LiveMicPreset = LiveMicPreset.STAGE_ANNOUNCER,
    val params: LiveMicParams = LiveMicPreset.STAGE_ANNOUNCER.params,
    val inputSource: LiveMicInputSource = LiveMicInputSource.AUTO,
    val outputTarget: LiveMicOutputTarget = LiveMicOutputTarget.AUTO_EXTERNAL,
    val selectedInputDeviceKey: String = "AUTO",
    val selectedOutputDeviceKey: String = "AUTO",
    val routeInfo: LiveMicRouteInfo = LiveMicRouteInfo(),
    val routeFallbackAlert: String? = null,
    val scoConnecting: Boolean = false,
    val engineBackendLabel: String = "Standby",
    val errorMessage: String? = null,
    val statusNote: String? = null
)
