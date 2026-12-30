package com.equiliser.dsp.audio.mic

import com.equiliser.dsp.model.LiveMicConfig
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Zero-heap-allocation Pro Auto AI Adaptive Vocal & Venue DSP Controller.
 *
 * Runs once per FFT hop (~5.3 ms at 48 kHz) inside [LiveMicDspProcessor] to continuously analyze:
 *  - Acoustic venue signature (Quiet Studio / Home Speaker / Live Hall / Concert PA)
 *  - Vocal timbre & proximity (Soft / Whisper, Deep Baritone, Balanced Vocal, Bright / Crisp, Stage Hype)
 *  - Room mud accumulation (170-320 Hz vs vocal core)
 *  - Acoustic echo risk (from [LiveMicAcousticEchoCanceler])
 *
 * Outputs smooth, analog-ramped adaptive targets for:
 *  - Tight woofer bass contour (`aiBassBoostDb`)
 *  - Dynamic room-mud suppression (`aiMudCutDb`)
 *  - Vocal clarity & intelligibility (`aiPresenceDb`)
 *  - Dynamic sub-sonic HPF tightening (`aiHpfBoostHz`)
 *  - Adaptive AFD sensitivity boost (`aiAfdSensitivityBoost`)
 *  - Ultra-sensitive Soft / Whisper voice pickup (`whisperGainLinear`), strictly voice-gated &
 *    echo-protected so gentle speech sounds loud & clear without ever boosting room hiss or echo.
 */
class LiveMicAiAdaptiveEngine(
    sampleRateHz: Int = 48_000
) {
    companion object {
        const val VENUE_QUIET_STUDIO = "Quiet Studio"
        const val VENUE_HOME_SPEAKER = "Home Speaker"
        const val VENUE_LIVE_HALL = "Live Hall"
        const val VENUE_CONCERT_PA = "Concert PA"

        const val VOICE_BALANCED = "Balanced Vocal"
        const val VOICE_WHISPER = "Soft / Whisper"
        const val VOICE_DEEP_BARITONE = "Deep Baritone"
        const val VOICE_BRIGHT_CRISP = "Bright / Crisp"
        const val VOICE_STAGE_HYPE = "Stage Hype"

        private fun dbToLinear(db: Float): Float =
            10.0.pow(db.toDouble() / 20.0).toFloat()

        private fun linearToDbfs(linear: Float): Float {
            val clamped = max(linear, 1e-5f)
            return (20.0 * log10(clamped.toDouble())).toFloat().coerceIn(-100f, 0f)
        }
    }

    val sampleRate: Int = sampleRateHz.coerceIn(16_000, 96_000)

    // Smoothed spectral & acoustic environment trackers (zero allocations)
    private var ambientFloorRms: Float = 0.0020f
    private var speechRmsSmooth: Float = 0.04f
    private var mudRatioSmooth: Float = 0.72f
    private var bassRatioSmooth: Float = 0.85f
    private var presenceRatioSmooth: Float = 0.65f
    private var echoActivitySmooth: Float = 0f
    private var speechActiveHoldHops: Int = 0

    // Smoothed adaptive DSP outputs (read lock-free by LiveMicDspProcessor)
    var aiBassBoostDb: Float = 0f
        private set
    var aiMudCutDb: Float = 0f
        private set
    var aiPresenceDb: Float = 0f
        private set
    var aiHpfBoostHz: Float = 0f
        private set
    var aiAfdSensitivityBoost: Float = 0f
        private set
    var whisperGainLinear: Float = 1f
        private set
    var whisperGateSofteningDb: Float = 0f
        private set

    // Live UI telemetry strings (pointing to compile-time constants -> zero heap allocations)
    @Volatile
    var detectedVenue: String = VENUE_HOME_SPEAKER
        private set

    @Volatile
    var detectedVoiceProfile: String = VOICE_BALANCED
        private set

    @Volatile
    var whisperBoostActiveDb: Float = 0f
        private set

    @Volatile
    var isSpeechDetected: Boolean = false
        private set

    fun reset() {
        ambientFloorRms = 0.0020f
        speechRmsSmooth = 0.04f
        mudRatioSmooth = 0.72f
        bassRatioSmooth = 0.85f
        presenceRatioSmooth = 0.65f
        echoActivitySmooth = 0f
        speechActiveHoldHops = 0
        aiBassBoostDb = 0f
        aiMudCutDb = 0f
        aiPresenceDb = 0f
        aiHpfBoostHz = 0f
        aiAfdSensitivityBoost = 0f
        whisperGainLinear = 1f
        whisperGateSofteningDb = 0f
        detectedVenue = VENUE_HOME_SPEAKER
        detectedVoiceProfile = VOICE_BALANCED
        whisperBoostActiveDb = 0f
        isSpeechDetected = false
    }

    /**
     * Detects pure flat calibration / dry measurement configs so deterministic lab tests
     * requesting 0% coloration remain completely uncolored.
     */
    fun isFlatCalibrationConfig(config: LiveMicConfig): Boolean {
        return config.voiceBassBoostPercent <= 0.01f &&
            config.subHarmonicVoiceBassPercent <= 0.01f &&
            config.vocalClarityPresencePercent <= 0.01f &&
            config.compressorPunchPercent <= 0.01f &&
            !config.feedbackDestroyerEnabled
    }

    /**
     * Called once per FFT hop (256 samples) with the latest magnitude spectrum and signal telemetry.
     */
    fun updateFromHop(
        fftMag: FloatArray,
        fftHalfSize: Int,
        binHz: Float,
        inputRms: Float,
        gateOpen: Boolean,
        echoRiskNorm: Float,
        echoSuppressionDb: Float,
        config: LiveMicConfig,
        safetyCap: Boolean
    ) {
        val flatBypass = isFlatCalibrationConfig(config)
        val aiEnabled = config.aiAdaptiveVocalEnabled && !flatBypass
        val whisperEnabled = config.whisperSensitivePickupEnabled && !flatBypass && !safetyCap

        // 1. Track ambient noise floor when gate is closed or input is near floor
        if (!gateOpen || inputRms < ambientFloorRms * 1.45f) {
            val alpha = if (!gateOpen) 0.025f else 0.005f
            ambientFloorRms = (ambientFloorRms + (inputRms - ambientFloorRms) * alpha)
                .coerceIn(0.0004f, 0.045f)
        }

        // Track long-term echo environment risk
        val instantEchoActivity = max(echoRiskNorm, (echoSuppressionDb / 28f).coerceIn(0f, 1f))
        echoActivitySmooth += (instantEchoActivity - echoActivitySmooth) *
            (if (instantEchoActivity > echoActivitySmooth) 0.08f else 0.012f)

        // 2. Measure 5 vocal & room spectral bands from pre-computed FFT magnitudes (zero alloc)
        var subLowSum = 0f
        var subLowCnt = 0
        var mudSum = 0f
        var mudCnt = 0
        var bodySum = 0f
        var bodyCnt = 0
        var presSum = 0f
        var presCnt = 0
        var highSum = 0f
        var highCnt = 0

        for (k in 1 until fftHalfSize) {
            val hz = k * binHz
            val m = fftMag[k]
            when {
                hz in 60f..145f -> {
                    subLowSum += m
                    subLowCnt++
                }
                hz in 165f..325f -> {
                    mudSum += m
                    mudCnt++
                }
                hz in 350f..1400f -> {
                    bodySum += m
                    bodyCnt++
                }
                hz in 2200f..5400f -> {
                    presSum += m
                    presCnt++
                }
                hz in 6000f..11000f -> {
                    highSum += m
                    highCnt++
                }
            }
        }

        val subLowAvg = subLowSum / max(1, subLowCnt).toFloat()
        val mudAvg = mudSum / max(1, mudCnt).toFloat()
        val bodyAvg = bodySum / max(1, bodyCnt).toFloat()
        val presAvg = presSum / max(1, presCnt).toFloat()
        val highAvg = highSum / max(1, highCnt).toFloat()
        val totalAvg = subLowAvg + mudAvg + bodyAvg + presAvg + highAvg + 1e-6f

        // Voice formant concentration: human speech has strong energy in 160 Hz .. 5.4 kHz
        val vocalBandShare = (mudAvg + bodyAvg + presAvg) / totalAvg
        val snrOverFloor = inputRms / max(ambientFloorRms, 0.0018f)
        val rawInDbfs = linearToDbfs(inputRms)

        // Speech activity detection (used both for whisper pickup AND background music auto-pause!)
        val voiceFloorGate = if (whisperEnabled) -50f else -42f
        val speechCandidate = gateOpen &&
            rawInDbfs >= voiceFloorGate &&
            snrOverFloor >= 1.85f &&
            vocalBandShare >= 0.38f &&
            echoRiskNorm < 0.62f

        if (speechCandidate) {
            speechActiveHoldHops = 18 // ~96 ms vocal syllable bridge
        } else if (speechActiveHoldHops > 0) {
            speechActiveHoldHops--
        }
        val speechActive = speechActiveHoldHops > 0
        isSpeechDetected = speechActive

        if (speechActive) {
            speechRmsSmooth += (inputRms - speechRmsSmooth) * 0.10f
            val bodySafe = max(bodyAvg, 0.002f)
            val instMudRatio = (mudAvg / bodySafe).coerceIn(0.2f, 2.8f)
            val instBassRatio = (subLowAvg / bodySafe).coerceIn(0.15f, 2.5f)
            val instPresRatio = (presAvg / bodySafe).coerceIn(0.15f, 2.2f)
            mudRatioSmooth += (instMudRatio - mudRatioSmooth) * 0.06f
            bassRatioSmooth += (instBassRatio - bassRatioSmooth) * 0.06f
            presenceRatioSmooth += (instPresRatio - presenceRatioSmooth) * 0.06f
        }

        // 3. Classify live acoustic venue (constant strings -> zero heap allocations)
        detectedVenue = when {
            safetyCap || echoActivitySmooth >= 0.42f || (mudRatioSmooth >= 1.28f && ambientFloorRms >= 0.008f) ->
                VENUE_CONCERT_PA
            echoActivitySmooth >= 0.22f || mudRatioSmooth >= 1.04f ->
                VENUE_LIVE_HALL
            ambientFloorRms <= 0.0032f && echoActivitySmooth < 0.10f ->
                VENUE_QUIET_STUDIO
            else ->
                VENUE_HOME_SPEAKER
        }

        // 4. Classify live vocal timbre
        val speechDbfs = linearToDbfs(speechRmsSmooth)
        detectedVoiceProfile = when {
            !speechActive -> detectedVoiceProfile
            speechDbfs <= -23f -> VOICE_WHISPER
            speechDbfs >= -11f -> VOICE_STAGE_HYPE
            bassRatioSmooth >= 1.15f && presenceRatioSmooth < 0.60f -> VOICE_DEEP_BARITONE
            presenceRatioSmooth >= 0.92f -> VOICE_BRIGHT_CRISP
            else -> VOICE_BALANCED
        }

        // 5. Compute Pro AI Adaptive EQ & Feedback targets
        if (aiEnabled) {
            // Concert PA & Live Hall get tighter anti-mud & cleaner low-end control;
            // Home/Quiet venues get richer deep woofer warmth.
            val targetBassDb = when (detectedVenue) {
                VENUE_CONCERT_PA -> if (bassRatioSmooth < 0.85f) 1.6f else 0.4f
                VENUE_LIVE_HALL -> if (bassRatioSmooth < 0.90f) 2.2f else 0.9f
                else -> when (detectedVoiceProfile) {
                    VOICE_BRIGHT_CRISP -> 3.4f
                    VOICE_WHISPER -> 2.8f
                    VOICE_DEEP_BARITONE -> 1.4f
                    else -> 2.5f
                }
            }

            val mudExcess = max(0f, mudRatioSmooth - 0.78f)
            val venueMudBase = when (detectedVenue) {
                VENUE_CONCERT_PA -> -2.4f
                VENUE_LIVE_HALL -> -1.6f
                else -> -0.7f
            }
            val targetMudCutDb = (venueMudBase - min(mudExcess * 3.0f, 3.0f)).coerceIn(-5.5f, 0f)

            val targetPresenceDb = when {
                detectedVoiceProfile == VOICE_BRIGHT_CRISP -> 0.4f
                detectedVoiceProfile == VOICE_WHISPER -> 2.9f
                detectedVoiceProfile == VOICE_DEEP_BARITONE -> 2.6f
                detectedVenue == VENUE_CONCERT_PA -> 2.2f
                else -> 1.6f
            }

            val targetHpfBoost = when (detectedVenue) {
                VENUE_CONCERT_PA -> 22f
                VENUE_LIVE_HALL -> 12f
                else -> 0f
            }

            val targetAfdBoost = when (detectedVenue) {
                VENUE_CONCERT_PA -> 16f
                VENUE_LIVE_HALL -> 9f
                else -> 0f
            }

            aiBassBoostDb += (targetBassDb - aiBassBoostDb) * 0.08f
            aiMudCutDb += (targetMudCutDb - aiMudCutDb) * 0.10f
            aiPresenceDb += (targetPresenceDb - aiPresenceDb) * 0.08f
            aiHpfBoostHz += (targetHpfBoost - aiHpfBoostHz) * 0.06f
            aiAfdSensitivityBoost += (targetAfdBoost - aiAfdSensitivityBoost) * 0.08f
        } else {
            aiBassBoostDb += (0f - aiBassBoostDb) * 0.25f
            aiMudCutDb += (0f - aiMudCutDb) * 0.25f
            aiPresenceDb += (0f - aiPresenceDb) * 0.25f
            aiHpfBoostHz += (0f - aiHpfBoostHz) * 0.25f
            aiAfdSensitivityBoost = 0f
        }

        // 6. Ultra-Sensitive Soft / Whisper Voice Pickup (strictly voice-gated & echo-protected!)
        if (whisperEnabled) {
            // Soften gate opening threshold when room is echo-free so whispers open cleanly
            val safeEchoHeadroom = (1f - echoRiskNorm * 1.8f).coerceIn(0f, 1f)
            val targetSofteningDb = if (snrOverFloor > 1.55f && safeEchoHeadroom > 0.5f) {
                min(6.5f, config.whisperBoostDb * 0.55f) * safeEchoHeadroom
            } else {
                0f
            }
            whisperGateSofteningDb += (targetSofteningDb - whisperGateSofteningDb) * 0.15f

            val targetBoostDb = if (speechActive && safeEchoHeadroom > 0.35f) {
                // Target comfortable stage loudness around -15 dBFS for soft voices (-44 .. -15 dBFS)
                val deficitDb = (-15.0f - rawInDbfs).coerceIn(0f, config.whisperBoostDb)
                // Scale smoothly with SNR so faint room rustle doesn't jump
                val snrConfidence = ((snrOverFloor - 1.7f) / 2.2f).coerceIn(0f, 1f)
                (deficitDb * snrConfidence * safeEchoHeadroom).coerceIn(0f, config.whisperBoostDb)
            } else {
                0f
            }

            // Fast attack to catch soft first syllables, gentle release so syllables never pump
            val boostAlpha = if (targetBoostDb > whisperBoostActiveDb) 0.26f else 0.08f
            val nextDb = whisperBoostActiveDb + (targetBoostDb - whisperBoostActiveDb) * boostAlpha
            whisperBoostActiveDb = if (abs(nextDb) < 0.08f) 0f else nextDb
            whisperGainLinear = dbToLinear(whisperBoostActiveDb)
        } else {
            whisperGateSofteningDb = 0f
            whisperBoostActiveDb = 0f
            whisperGainLinear = 1f
        }
    }
}
