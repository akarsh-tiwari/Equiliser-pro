package com.equiliser.dsp.audio.mic

import com.equiliser.dsp.model.LiveMicConfig
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Zero-heap-allocation Pro Auto AI Adaptive Vocal, Venue, Crowd & Whisper DSP Controller.
 *
 * Runs once per FFT hop (~5.3 ms at 48 kHz) inside [LiveMicDspProcessor] to continuously analyze:
 *  - Acoustic venue signature (Quiet Studio / Home Speaker / Noisy Crowd / Live Hall / Concert PA)
 *  - Vocal timbre & distance (Soft / Whisper, Far-Field / Soft, Deep Baritone, Balanced Vocal, Bright / Crisp, Stage Hype)
 *  - Primary speaker harmonic crest vs diffuse multi-talker crowd babble (`vocalHarmonicityNorm`, `crowdNoiseNorm`, `targetSpeakerConfidence`)
 *  - Room mud accumulation (165-325 Hz vs vocal core)
 *  - Acoustic echo risk (from [LiveMicAcousticEchoCanceler])
 *
 * Outputs smooth, analog-ramped adaptive targets for:
 *  - Rich tight woofer bass contour (`aiBassBoostDb`)
 *  - Dynamic room-mud suppression (`aiMudCutDb`)
 *  - Vocal clarity & intelligibility (`aiPresenceDb`)
 *  - Dynamic sub-sonic HPF tightening (`aiHpfBoostHz`)
 *  - Adaptive AFD sensitivity boost (`aiAfdSensitivityBoost`)
 *  - Crowd & other-voices spectral isolation strength (`aiCrowdRejectBoost`, `targetSpeakerConfidence`)
 *  - Ultra-sensitive Soft / Far-Field / Whisper voice pickup (`whisperGainLinear` up to +20 dB &
 *    `whisperGateSofteningDb` up to 14.5 dB), strictly harmonic-voice-verified & echo-locked so gentle
 *    whispering or far-field speaking projects loudly while room hiss, crowd chatter & speaker echo stay silent.
 */
class LiveMicAiAdaptiveEngine(
    sampleRateHz: Int = 48_000
) {
    companion object {
        const val VENUE_QUIET_STUDIO = "Quiet Studio"
        const val VENUE_HOME_SPEAKER = "Home Speaker"
        const val VENUE_NOISY_CROWD = "Noisy Crowd"
        const val VENUE_LIVE_HALL = "Live Hall"
        const val VENUE_CONCERT_PA = "Concert PA"

        const val VOICE_BALANCED = "Balanced Vocal"
        const val VOICE_WHISPER = "Soft / Whisper"
        const val VOICE_FAR_FIELD = "Far-Field / Soft"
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
    private var ambientFloorRms: Float = 0.0018f
    private var speechRmsSmooth: Float = 0.04f
    private var mudRatioSmooth: Float = 0.72f
    private var bassRatioSmooth: Float = 0.85f
    private var presenceRatioSmooth: Float = 0.65f
    private var echoActivitySmooth: Float = 0f
    private var speechActiveHoldHops: Int = 0
    private var prevHopRms: Float = 0f
    private var rmsModulationSmooth: Float = 0.15f
    private var speechOnsetConfirmHops: Int = 0
    private var isScratchImpulseNow: Boolean = false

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
    var vocalHarmonicityNorm: Float = 0f
        private set
    var crowdNoiseNorm: Float = 0f
        private set
    var targetSpeakerConfidence: Float = 0.55f
        private set
    var aiCrowdRejectBoost: Float = 0f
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

    @Volatile
    var isNonVoiceTransient: Boolean = false
        private set

    fun reset() {
        ambientFloorRms = 0.0018f
        speechRmsSmooth = 0.04f
        mudRatioSmooth = 0.72f
        bassRatioSmooth = 0.85f
        presenceRatioSmooth = 0.65f
        echoActivitySmooth = 0f
        speechActiveHoldHops = 0
        speechOnsetConfirmHops = 0
        isScratchImpulseNow = false
        isNonVoiceTransient = false
        prevHopRms = 0f
        rmsModulationSmooth = 0.15f
        aiBassBoostDb = 0f
        aiMudCutDb = 0f
        aiPresenceDb = 0f
        aiHpfBoostHz = 0f
        aiAfdSensitivityBoost = 0f
        whisperGainLinear = 1f
        whisperGateSofteningDb = 0f
        vocalHarmonicityNorm = 0f
        crowdNoiseNorm = 0f
        targetSpeakerConfidence = 0.55f
        aiCrowdRejectBoost = 0f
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

        // 1. Track ambient noise floor ONLY on quiet floor, non-harmonic room hiss while gate is closed,
        // or steady unharmonic diffuse crowd babble — NEVER absorb harmonic far-field/whisper speech!
        val steadyDiffuseNoise = vocalHarmonicityNorm < 0.18f && rmsModulationSmooth < 0.14f && inputRms < 0.09f
        val closedGateNonHarmonic = !gateOpen && vocalHarmonicityNorm < 0.24f && inputRms < 0.025f
        if (closedGateNonHarmonic || inputRms < ambientFloorRms * 1.25f || steadyDiffuseNoise) {
            val alpha = when {
                inputRms < ambientFloorRms -> 0.045f
                closedGateNonHarmonic -> 0.025f
                steadyDiffuseNoise -> 0.022f
                else -> 0.006f
            }
            ambientFloorRms = (ambientFloorRms + (inputRms - ambientFloorRms) * alpha)
                .coerceIn(0.00035f, 0.065f)
        }

        // Track short-term envelope modulation depth (single speaker has strong syllable modulation;
        // multi-talker crowd babble / fan noise has flat, unmodulated steady RMS).
        val instMod = abs(inputRms - prevHopRms) / max(inputRms + prevHopRms, 0.0015f)
        prevHopRms = inputRms
        rmsModulationSmooth += (instMod - rmsModulationSmooth) * 0.14f

        // Track long-term echo environment risk
        val instantEchoActivity = max(echoRiskNorm, (echoSuppressionDb / 26f).coerceIn(0f, 1f))
        echoActivitySmooth += (instantEchoActivity - echoActivitySmooth) *
            (if (instantEchoActivity > echoActivitySmooth) 0.09f else 0.012f)

        // 2. Measure 5 vocal/room spectral bands + top-3 harmonic peak crest inside 120..3600 Hz (zero alloc)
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

        var harmBandSum = 0f
        var harmBandCnt = 0
        var peak1 = 0f
        var peak2 = 0f
        var peak3 = 0f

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

            if (hz in 120f..3600f) {
                harmBandSum += m
                harmBandCnt++
                // Local spectral peak test captures vocal fundamental + harmonics (F0, 2F0, 3F0, formants)
                val isLocalPeak = k > 1 && k + 1 < fftHalfSize &&
                    m >= fftMag[k - 1] && m >= fftMag[k + 1]
                if (isLocalPeak) {
                    if (m >= peak1) {
                        peak3 = peak2
                        peak2 = peak1
                        peak1 = m
                    } else if (m >= peak2) {
                        peak3 = peak2
                        peak2 = m
                    } else if (m > peak3) {
                        peak3 = m
                    }
                }
            }
        }

        val subLowAvg = subLowSum / max(1, subLowCnt).toFloat()
        val mudAvg = mudSum / max(1, mudCnt).toFloat()
        val bodyAvg = bodySum / max(1, bodyCnt).toFloat()
        val presAvg = presSum / max(1, presCnt).toFloat()
        val highAvg = highSum / max(1, highCnt).toFloat()
        val totalAvg = subLowAvg + mudAvg + bodyAvg + presAvg + highAvg + 1e-6f

        // Spectral crest / harmonicity of top 3 peaks over band mean:
        // Diffuse crowd babble / white noise -> ~1.6..2.4; harmonic primary human voice -> ~3.2..9.0+
        val harmBandMean = harmBandSum / max(1, harmBandCnt).toFloat()
        val top3Mean = (peak1 + peak2 + peak3) / 3f
        val spectralCrest = top3Mean / max(harmBandMean, 1e-5f)
        val instHarmonicity = ((spectralCrest - 2.15f) / 3.4f).coerceIn(0f, 1f)
        vocalHarmonicityNorm += (instHarmonicity - vocalHarmonicityNorm) *
            (if (instHarmonicity > vocalHarmonicityNorm) 0.24f else 0.12f)

        // Voice formant concentration: human speech has strong energy in 165 Hz .. 5.4 kHz
        val vocalBandShare = (mudAvg + bodyAvg + presAvg) / totalAvg
        val snrOverFloor = inputRms / max(ambientFloorRms, 0.0014f)
        val rawInDbfs = linearToDbfs(inputRms)

        // Crowd babble / multi-talker background index:
        // Elevated ambient floor + smeared mid-band spectrum (low crest) + steady unmodulated floor
        val floorCrowdTerm = ((ambientFloorRms - 0.0042f) / 0.018f).coerceIn(0f, 1f)
        val smearTerm = (1f - vocalHarmonicityNorm).coerceIn(0f, 1f)
        val steadyTerm = (1f - (rmsModulationSmooth / 0.35f).coerceIn(0f, 1f))
        val instCrowd = (floorCrowdTerm * 0.55f + smearTerm * steadyTerm * 0.45f).coerceIn(0f, 1f)
        crowdNoiseNorm += (instCrowd - crowdNoiseNorm) *
            (if (instCrowd > crowdNoiseNorm) 0.05f else 0.015f)

        // Primary near-end speaker confidence (0 = background crowd/other people/hiss, 1 = clear target speaker).
        // Multiply by harmonic/modulation voice gate so loud diffuse crowd noise never impersonates a close speaker.
        val snrNorm = ((snrOverFloor - 1.35f) / 2.6f).coerceIn(0f, 1f)
        val formantNorm = ((vocalBandShare - 0.30f) / 0.35f).coerceIn(0f, 1f)
        val echoClearNorm = (1f - echoRiskNorm * 1.45f).coerceIn(0f, 1f)
        val harmonicVoiceGate = (vocalHarmonicityNorm * 1.15f + rmsModulationSmooth * 1.25f).coerceIn(0.12f, 1f)
        val rawSpeakerConf = (
            snrNorm * 0.38f +
                vocalHarmonicityNorm * 0.44f +
                formantNorm * 0.18f
            ) * harmonicVoiceGate * echoClearNorm
        val speakerConfAlpha = if (rawSpeakerConf > targetSpeakerConfidence) 0.30f else 0.16f
        targetSpeakerConfidence += (rawSpeakerConf - targetSpeakerConfidence) * speakerConfAlpha

        // Scratch / click / cloth-rub detector: sharp high-frequency (6..11 kHz) energy without vocal harmonics
        val scratchRatio = highAvg / max(bodyAvg + mudAvg, 1e-5f)
        val abruptClickJump = prevHopRms > 0.002f &&
            inputRms > prevHopRms * 5.0f &&
            vocalHarmonicityNorm < 0.20f
        isScratchImpulseNow = (scratchRatio > 1.25f && vocalHarmonicityNorm < 0.30f) || abruptClickJump
        isNonVoiceTransient = isScratchImpulseNow

        // Speech activity detection (drives Whisper Pickup + Background Music Auto-Pause/Resume!)
        // Strict human-voice-only gating: small clicks, taps, and scratches are ignored.
        val voiceFloorGate = if (whisperEnabled) -56f else -44f
        val minSnr = if (whisperEnabled) 1.42f else 1.85f
        val harmonicPass = vocalHarmonicityNorm >= 0.24f ||
            (vocalHarmonicityNorm >= 0.18f && rmsModulationSmooth >= 0.12f && scratchRatio < 0.90f)
        val speechCandidate = !isScratchImpulseNow &&
            (gateOpen || (whisperEnabled && snrOverFloor >= 1.50f && vocalHarmonicityNorm >= 0.24f && vocalBandShare >= 0.42f)) &&
            rawInDbfs >= voiceFloorGate &&
            snrOverFloor >= minSnr &&
            vocalBandShare >= 0.38f &&
            harmonicPass &&
            echoRiskNorm < 0.56f

        if (speechCandidate) {
            speechOnsetConfirmHops = min(speechOnsetConfirmHops + 1, 10)
            // Require ~2 hops (~10.7 ms) of real voiced signal to reject 1-frame clicks/pops
            if (speechOnsetConfirmHops >= 2 || speechActiveHoldHops > 0) {
                speechActiveHoldHops = 26 // ~138 ms vocal syllable bridge
            }
        } else {
            speechOnsetConfirmHops = 0
            if (speechActiveHoldHops > 0) {
                speechActiveHoldHops--
            }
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
            safetyCap || echoActivitySmooth >= 0.40f || (mudRatioSmooth >= 1.28f && ambientFloorRms >= 0.0085f) ->
                VENUE_CONCERT_PA
            crowdNoiseNorm >= 0.44f && echoActivitySmooth < 0.35f ->
                VENUE_NOISY_CROWD
            echoActivitySmooth >= 0.20f || mudRatioSmooth >= 1.04f ->
                VENUE_LIVE_HALL
            ambientFloorRms <= 0.0030f && echoActivitySmooth < 0.10f ->
                VENUE_QUIET_STUDIO
            else ->
                VENUE_HOME_SPEAKER
        }

        // 4. Classify live vocal timbre / distance
        val speechDbfs = linearToDbfs(speechRmsSmooth)
        detectedVoiceProfile = when {
            !speechActive -> detectedVoiceProfile
            speechDbfs <= -31f -> VOICE_FAR_FIELD
            speechDbfs <= -22f -> VOICE_WHISPER
            speechDbfs >= -11f -> VOICE_STAGE_HYPE
            bassRatioSmooth >= 1.15f && presenceRatioSmooth < 0.60f -> VOICE_DEEP_BARITONE
            presenceRatioSmooth >= 0.92f -> VOICE_BRIGHT_CRISP
            else -> VOICE_BALANCED
        }

        // 5. Compute Pro AI Adaptive Concert-Bassy EQ, Crowd Rejection & Feedback targets
        if (aiEnabled) {
            val targetBassDb = when (detectedVenue) {
                VENUE_CONCERT_PA -> if (bassRatioSmooth < 0.88f) 2.2f else 0.9f
                VENUE_NOISY_CROWD -> if (bassRatioSmooth < 0.92f) 2.5f else 1.2f
                VENUE_LIVE_HALL -> if (bassRatioSmooth < 0.92f) 2.6f else 1.3f
                else -> when (detectedVoiceProfile) {
                    VOICE_BRIGHT_CRISP -> 3.8f
                    VOICE_WHISPER, VOICE_FAR_FIELD -> 3.2f
                    VOICE_DEEP_BARITONE -> 1.8f
                    else -> 2.9f
                }
            }

            val mudExcess = max(0f, mudRatioSmooth - 0.76f)
            val venueMudBase = when {
                detectedVoiceProfile == VOICE_FAR_FIELD -> -3.2f
                detectedVoiceProfile == VOICE_WHISPER -> -2.4f
                detectedVenue == VENUE_CONCERT_PA -> -2.8f
                detectedVenue == VENUE_NOISY_CROWD -> -2.2f
                detectedVenue == VENUE_LIVE_HALL -> -1.8f
                else -> -1.0f
            }
            val targetMudCutDb = (venueMudBase - min(mudExcess * 3.4f, 3.2f)).coerceIn(-6.4f, 0f)

            val targetPresenceDb = when {
                detectedVoiceProfile == VOICE_BRIGHT_CRISP -> 0.8f
                detectedVoiceProfile == VOICE_FAR_FIELD -> 5.0f
                detectedVoiceProfile == VOICE_WHISPER -> 4.2f
                detectedVoiceProfile == VOICE_DEEP_BARITONE -> 3.1f
                detectedVenue == VENUE_NOISY_CROWD -> 3.2f
                detectedVenue == VENUE_CONCERT_PA -> 2.8f
                else -> 2.2f
            }

            val targetHpfBoost = when {
                detectedVoiceProfile == VOICE_FAR_FIELD -> 24f
                detectedVenue == VENUE_CONCERT_PA -> 24f
                detectedVenue == VENUE_NOISY_CROWD -> 18f
                detectedVenue == VENUE_LIVE_HALL -> 14f
                else -> 6f
            }

            val targetAfdBoost = when (detectedVenue) {
                VENUE_CONCERT_PA -> 18f
                VENUE_LIVE_HALL -> 10f
                else -> 0f
            }

            val targetCrowdBoost = when (detectedVenue) {
                VENUE_NOISY_CROWD -> 0.24f
                VENUE_CONCERT_PA -> 0.16f
                VENUE_LIVE_HALL -> 0.10f
                else -> 0f
            }

            aiBassBoostDb += (targetBassDb - aiBassBoostDb) * 0.08f
            aiMudCutDb += (targetMudCutDb - aiMudCutDb) * 0.10f
            aiPresenceDb += (targetPresenceDb - aiPresenceDb) * 0.08f
            aiHpfBoostHz += (targetHpfBoost - aiHpfBoostHz) * 0.06f
            aiAfdSensitivityBoost += (targetAfdBoost - aiAfdSensitivityBoost) * 0.08f
            aiCrowdRejectBoost += (targetCrowdBoost - aiCrowdRejectBoost) * 0.06f
        } else {
            aiBassBoostDb += (0f - aiBassBoostDb) * 0.25f
            aiMudCutDb += (0f - aiMudCutDb) * 0.25f
            aiPresenceDb += (0f - aiPresenceDb) * 0.25f
            aiHpfBoostHz += (0f - aiHpfBoostHz) * 0.25f
            aiAfdSensitivityBoost = 0f
            aiCrowdRejectBoost = 0f
        }

        // 6. Ultra-Sensitive Far-Field / Whisper Voice Pickup
        // Strictly harmonic-voice-verified & echo-locked so soft whispering or far-field speaking
        // sounds loud, full & crisp on speakers while ambient hiss, clicks, scratches & echo stay muted.
        if (whisperEnabled) {
            val safeEchoHeadroom = (1f - echoRiskNorm * 1.85f).coerceIn(0f, 1f)
            val voiceVerified = !isScratchImpulseNow &&
                vocalHarmonicityNorm >= 0.24f &&
                vocalBandShare >= 0.38f
            val targetSofteningDb = if (rawInDbfs >= -54f && snrOverFloor > 1.42f && safeEchoHeadroom > 0.35f && voiceVerified) {
                val maxSoft = min(15.5f, config.whisperBoostDb * 0.85f)
                val harmonicWeight = (0.55f + vocalHarmonicityNorm * 0.45f).coerceIn(0.55f, 1f)
                maxSoft * safeEchoHeadroom * harmonicWeight
            } else {
                0f
            }
            val softAlpha = if (targetSofteningDb > whisperGateSofteningDb) 0.42f else 0.14f
            whisperGateSofteningDb += (targetSofteningDb - whisperGateSofteningDb) * softAlpha

            val targetBoostDb = if (speechActive && safeEchoHeadroom > 0.30f) {
                // Target strong broadcast stage loudness around -13 dBFS for whispers/far-field (-54 .. -13 dBFS)
                val deficitDb = (-13.0f - rawInDbfs).coerceIn(0f, config.whisperBoostDb)
                val snrConfidence = ((snrOverFloor - 1.35f) / 1.8f).coerceIn(0f, 1f)
                val harmonicConfidence = (0.48f + vocalHarmonicityNorm * 0.52f).coerceIn(0.48f, 1f)
                (deficitDb * snrConfidence * harmonicConfidence * safeEchoHeadroom)
                    .coerceIn(0f, config.whisperBoostDb)
            } else {
                0f
            }

            // Fast attack to catch whisper & far-field first syllables, gentle release so speech never pumps
            val boostAlpha = if (targetBoostDb > whisperBoostActiveDb) 0.36f else 0.05f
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
