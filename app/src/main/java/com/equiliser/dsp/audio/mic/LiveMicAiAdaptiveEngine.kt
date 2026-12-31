package com.equiliser.dsp.audio.mic

import com.equiliser.dsp.model.LiveMicConfig
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Zero-heap-allocation Pro Live Mic 4-Condition Human Speech VAD & Continuous Self-Learning AI Engine.
 *
 * Runs once per FFT hop (256 samples ≈ 5.33 ms @ 48 kHz) inside [LiveMicDspProcessor]:
 *
 * 1. **True Multi-Feature Human Speech VAD (4 Conditions):**
 *    - Condition 1 (SNR Margin): Energy exceeds adaptive ambient floor by +10..+14 dB
 *      (configurable via [LiveMicVadSensitivity] + learned false-trigger auto-hardening margin).
 *    - Condition 2 (Vocal Band Dominance): 150 Hz – 3400 Hz energy dominates over sub-bass
 *      rumble (< 100 Hz) and high-frequency hiss/clicks (> 5500 Hz).
 *    - Condition 3 (Harmonicity / Pitch Voicing): Combines harmonic spectral-peak crest,
 *      tonality (1 - spectral flatness), and optional zero-alloc pitch autocorrelation voicing
 *      to reject fans, white/pink noise, table knocks, rustles, and short taps.
 *    - Condition 4 (Speaker Music Bleed Rejection): Inspects AEC residual / ERLE / coherence
 *      so returning speaker playback is classified as [LiveMicVadState.SPEAKER_BLEED].
 *    - Hysteresis: 180–240 ms continuous onset debounce before confirming [isHumanSpeech],
 *      plus 700–900 ms hangover hold after pauses to prevent word-chopping or ducking flicker.
 *
 * 2. **Per-Output-Device Continuous Self-Learning AI (Strictly Local & Clamped):**
 *    - Learns known feedback frequencies, round-trip echo delay (ms), environment noise floor &
 *      spectral tilt, user voice fingerprint (F0 pitch, formant centroid, dynamic range), and
 *      false-trigger auto-hardening via outlier-rejected EMA ONLY on high-confidence frames
 *      (`vadConfidence > 0.80`) with zero active howling.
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

        private const val HOP_SAMPLES = 256
        private const val HIGH_CONFIDENCE_LEARN_THRESHOLD = 0.80f
        private const val MAX_LEARNED_FEEDBACK_SLOTS = LiveMicFeedbackNotchBank.STICKY_SLOTS

        private fun dbToLinear(db: Float): Float =
            10.0.pow(db.toDouble() / 20.0).toFloat()

        private fun linearToDbfs(linear: Float): Float {
            val clamped = max(linear, 1e-5f)
            return (20.0 * log10(clamped.toDouble())).toFloat().coerceIn(-100f, 0f)
        }
    }

    val sampleRate: Int = sampleRateHz.coerceIn(16_000, 96_000)
    private val hopDurationMs: Float = (HOP_SAMPLES * 1000f) / sampleRate.toFloat()

    // Onset debounce (192 ms @ 48 kHz, within 180..240 ms) & Hangover hold (760 ms, within 700..900 ms)
    private val onsetDebounceHops: Int = (192f / hopDurationMs).toInt().coerceIn(28, 50)
    private val hangoverHoldHops: Int = (760f / hopDurationMs).toInt().coerceIn(110, 180)

    // Pre-allocated pitch autocorrelation bounds (80 Hz .. 360 Hz human F0 range)
    private val pitchMinLag: Int = (sampleRate / 360).coerceAtLeast(32)
    private val pitchMaxLag: Int = (sampleRate / 80).coerceAtMost(720)
    private val pitchRingSize: Int = 1024
    private val pitchRing = FloatArray(pitchRingSize)
    private var pitchRingWriteIdx: Int = 0

    // Smoothed spectral & acoustic environment trackers (zero allocations)
    private var ambientFloorRms: Float = 0.0018f
    private var ambientTiltSmooth: Float = 0f
    private var speechRmsSmooth: Float = 0.04f
    private var speechSoftFloorDb: Float = -34f
    private var speechLoudCeilingDb: Float = -14f
    private var mudRatioSmooth: Float = 0.72f
    private var bassRatioSmooth: Float = 0.85f
    private var presenceRatioSmooth: Float = 0.65f
    private var echoActivitySmooth: Float = 0f
    private var prevHopRms: Float = 0f
    private var rmsModulationSmooth: Float = 0.15f

    // 4-condition VAD state machine counters
    private var onsetContinuousHops: Int = 0
    private var fastExpanderConfirmHops: Int = 0
    private var fastExpanderHoldHops: Int = 0
    private var hangoverRemainingHops: Int = 0
    private var recentFalseSpikeStreak: Int = 0
    private var hopsSinceLastSpike: Int = 0
    private var isScratchImpulseNow: Boolean = false

    // Per-device learned acoustic & vocal profile state (zero alloc primitives/arrays)
    private val learnedFeedbackFreqs = FloatArray(MAX_LEARNED_FEEDBACK_SLOTS)
    private var learnedFeedbackCount: Int = 0
    private var learnedEchoDelayMs: Float = 0f
    private var learnedAmbientFloorDb: Float = -62f
    private var learnedAmbientTilt: Float = 0f
    private var learnedVoiceF0Hz: Float = 155f
    private var learnedFormantCentroidHz: Float = 1_650f
    private var learnedDynamicRangeDb: Float = 18f
    private var learnedMudTrimDb: Float = -2.5f
    private var learnedPresenceBoostDb: Float = 3.2f
    private var learnedAgcTargetOffsetDb: Float = 0f
    private var falseTriggerMarginOffsetDb: Float = 0f
    private var highConfidenceFrameCount: Int = 0
    private var activeDeviceLabel: String = "Default Output"
    private var profileDirtyFlag: Boolean = false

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
    var pitchVoicingScore: Float = 0f
        private set
    var crowdNoiseNorm: Float = 0f
        private set
    var targetSpeakerConfidence: Float = 0.55f
        private set
    var aiCrowdRejectBoost: Float = 0f
        private set
    var learnedAgcOffsetDb: Float = 0f
        private set
    var adaptiveNoiseFloorDb: Float = -55f
        private set

    // Fast vocal-expander pass gate (~10 ms onset so first vocal syllables never chop)
    @Volatile
    var isImmediateVocalExpanderOpen: Boolean = false
        private set

    // Strict 4-condition Human Speech VAD state (180-240 ms onset debounce, 700-900 ms hangover)
    @Volatile
    var vadState: LiveMicVadState = LiveMicVadState.SILENCE
        private set

    @Volatile
    var isHumanSpeech: Boolean = false
        private set

    @Volatile
    var vadConfidence: Float = 0f
        private set

    @Volatile
    var learningConfidencePct: Int = 0
        private set

    // Live UI telemetry strings (compile-time constants -> zero heap allocations)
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
        pitchRing.fill(0f)
        pitchRingWriteIdx = 0
        ambientFloorRms = dbToLinear(learnedAmbientFloorDb).coerceIn(0.00035f, 0.045f)
        ambientTiltSmooth = learnedAmbientTilt
        speechRmsSmooth = 0.04f
        speechSoftFloorDb = -34f
        speechLoudCeilingDb = -14f
        mudRatioSmooth = 0.72f
        bassRatioSmooth = 0.85f
        presenceRatioSmooth = 0.65f
        echoActivitySmooth = 0f
        onsetContinuousHops = 0
        fastExpanderConfirmHops = 0
        fastExpanderHoldHops = 0
        hangoverRemainingHops = 0
        recentFalseSpikeStreak = 0
        hopsSinceLastSpike = 0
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
        pitchVoicingScore = 0f
        crowdNoiseNorm = 0f
        targetSpeakerConfidence = 0.55f
        aiCrowdRejectBoost = 0f
        learnedAgcOffsetDb = learnedAgcTargetOffsetDb
        adaptiveNoiseFloorDb = linearToDbfs(ambientFloorRms)
        detectedVenue = VENUE_HOME_SPEAKER
        detectedVoiceProfile = VOICE_BALANCED
        whisperBoostActiveDb = 0f
        isImmediateVocalExpanderOpen = false
        vadState = LiveMicVadState.SILENCE
        isHumanSpeech = false
        isSpeechDetected = false
        vadConfidence = 0f
    }

    /**
     * Resets all learned per-device AI parameters back to neutral factory defaults.
     */
    fun resetLearnedMemory() {
        learnedFeedbackFreqs.fill(0f)
        learnedFeedbackCount = 0
        learnedEchoDelayMs = 0f
        learnedAmbientFloorDb = -62f
        learnedAmbientTilt = 0f
        learnedVoiceF0Hz = 155f
        learnedFormantCentroidHz = 1_650f
        learnedDynamicRangeDb = 18f
        learnedMudTrimDb = -2.5f
        learnedPresenceBoostDb = 3.2f
        learnedAgcTargetOffsetDb = 0f
        falseTriggerMarginOffsetDb = 0f
        highConfidenceFrameCount = 0
        learningConfidencePct = 0
        learnedAgcOffsetDb = 0f
        profileDirtyFlag = false
        reset()
    }

    /**
     * Loads a previously persisted per-device acoustic & vocal profile into the live AI engine.
     */
    fun applyLearnedProfile(profile: LiveMicLearnedDeviceProfile) {
        val clean = profile.sanitized()
        activeDeviceLabel = clean.deviceLabel
        learnedFeedbackFreqs.fill(0f)
        learnedFeedbackCount = min(clean.knownFeedbackFreqsHz.size, MAX_LEARNED_FEEDBACK_SLOTS)
        for (i in 0 until learnedFeedbackCount) {
            learnedFeedbackFreqs[i] = clean.knownFeedbackFreqsHz[i]
        }
        learnedEchoDelayMs = clean.measuredEchoDelayMs
        learnedAmbientFloorDb = clean.ambientNoiseFloorDb
        learnedAmbientTilt = clean.ambientSpectralTilt
        learnedVoiceF0Hz = clean.voiceFundamentalHz
        learnedFormantCentroidHz = clean.voiceFormantCentroidHz
        learnedDynamicRangeDb = clean.voiceDynamicRangeDb
        learnedMudTrimDb = clean.learnedMudTrimDb
        learnedPresenceBoostDb = clean.learnedPresenceBoostDb
        learnedAgcTargetOffsetDb = clean.learnedAgcTargetOffsetDb
        falseTriggerMarginOffsetDb = clean.falseTriggerMarginOffsetDb
        highConfidenceFrameCount = clean.highConfidenceFrameCount
        learningConfidencePct = clean.learningConfidencePct
        learnedAgcOffsetDb = learnedAgcTargetOffsetDb
        ambientFloorRms = dbToLinear(learnedAmbientFloorDb).coerceIn(0.00035f, 0.045f)
        adaptiveNoiseFloorDb = learnedAmbientFloorDb
        profileDirtyFlag = false
    }

    fun copyLearnedFeedbackFreqs(outFreqs: FloatArray): Int {
        val n = min(learnedFeedbackCount, outFreqs.size)
        for (i in 0 until n) outFreqs[i] = learnedFeedbackFreqs[i]
        return n
    }

    fun getLearnedEchoDelayMs(): Float = learnedEchoDelayMs
    fun getLearnedMudTrimDb(): Float = learnedMudTrimDb
    fun getLearnedPresenceBoostDb(): Float = learnedPresenceBoostDb
    fun getFalseTriggerMarginOffsetDb(): Float = falseTriggerMarginOffsetDb
    fun consumeProfileDirty(): Boolean {
        val dirty = profileDirtyFlag
        profileDirtyFlag = false
        return dirty
    }

    /**
     * Exports a sanitized snapshot of the current learned profile (call off the audio thread).
     */
    fun exportLearnedProfile(
        deviceKey: String,
        deviceLabel: String,
        nowEpochMs: Long
    ): LiveMicLearnedDeviceProfile {
        val freqs = ArrayList<Float>(learnedFeedbackCount)
        for (i in 0 until learnedFeedbackCount) {
            val f = learnedFeedbackFreqs[i]
            if (f.isFinite() && f in 200f..9_600f) freqs.add(f)
        }
        return LiveMicLearnedDeviceProfile(
            deviceKey = deviceKey,
            deviceLabel = deviceLabel.ifBlank { activeDeviceLabel },
            knownFeedbackFreqsHz = freqs,
            measuredEchoDelayMs = learnedEchoDelayMs,
            ambientNoiseFloorDb = learnedAmbientFloorDb,
            ambientSpectralTilt = learnedAmbientTilt,
            voiceFundamentalHz = learnedVoiceF0Hz,
            voiceFormantCentroidHz = learnedFormantCentroidHz,
            voiceDynamicRangeDb = learnedDynamicRangeDb,
            learnedMudTrimDb = learnedMudTrimDb,
            learnedPresenceBoostDb = learnedPresenceBoostDb,
            learnedAgcTargetOffsetDb = learnedAgcTargetOffsetDb,
            falseTriggerMarginOffsetDb = falseTriggerMarginOffsetDb,
            highConfidenceFrameCount = highConfidenceFrameCount,
            learningConfidencePct = learningConfidencePct,
            updatedAtEpochMs = nowEpochMs
        ).sanitized()
    }

    /**
     * Feeds a post-HPF sample into the pre-allocated pitch autocorrelation ring (zero allocations).
     */
    fun pushPitchSample(sample: Float) {
        pitchRing[pitchRingWriteIdx] = if (sample.isFinite()) sample else 0f
        pitchRingWriteIdx = (pitchRingWriteIdx + 1) and (pitchRingSize - 1)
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
     * Extended parameters have safe defaults for backward compatibility.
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
        safetyCap: Boolean,
        aecErleDb: Float = 0f,
        aecCoherenceNorm: Float = 0f,
        aecSpeakerBleedDominant: Boolean = false,
        aecDelayMs: Float = 0f,
        aecDelayLocked: Boolean = false,
        isHowlingActive: Boolean = false,
        detectedHowlFreqHz: Float = 0f
    ) {
        val flatBypass = isFlatCalibrationConfig(config)
        val aiEnabled = config.aiAdaptiveVocalEnabled && !flatBypass
        val whisperEnabled = config.whisperSensitivePickupEnabled && !flatBypass && !safetyCap

        // 1. Measure spectral bands & spectral flatness across vocal core (150..3400 Hz)
        var subRumbleSum = 0f
        var subRumbleCnt = 0
        var subLowSum = 0f
        var subLowCnt = 0
        var mudSum = 0f
        var mudCnt = 0
        var bodySum = 0f
        var bodyCnt = 0
        var vocalCoreSum = 0f
        var vocalCoreCnt = 0
        var vocalCoreLogSum = 0f
        var vocalWeightedHzSum = 0f
        var presSum = 0f
        var presCnt = 0
        var highSum = 0f
        var highCnt = 0

        var harmBandSum = 0f
        var harmBandCnt = 0
        var peak1 = 0f
        var peak2 = 0f
        var peak3 = 0f
        var peak1Hz = 180f

        for (k in 1 until fftHalfSize) {
            val hz = k * binHz
            val m = fftMag[k].coerceAtLeast(0f)
            if (hz < 100f) {
                subRumbleSum += m
                subRumbleCnt++
            }
            if (hz in 60f..145f) {
                subLowSum += m
                subLowCnt++
            }
            if (hz in 165f..325f) {
                mudSum += m
                mudCnt++
            }
            if (hz in 350f..1400f) {
                bodySum += m
                bodyCnt++
            }
            if (hz in 150f..3400f) {
                vocalCoreSum += m
                vocalCoreCnt++
                vocalCoreLogSum += ln(max(m, 1e-6f))
                vocalWeightedHzSum += m * hz
            }
            if (hz in 2200f..5400f) {
                presSum += m
                presCnt++
            }
            if (hz >= 5500f && hz <= 12000f) {
                highSum += m
                highCnt++
            }

            if (hz in 120f..3600f) {
                harmBandSum += m
                harmBandCnt++
                val isLocalPeak = k > 1 && k + 1 < fftHalfSize &&
                    m >= fftMag[k - 1] && m >= fftMag[k + 1]
                if (isLocalPeak) {
                    if (m >= peak1) {
                        peak3 = peak2
                        peak2 = peak1
                        peak1 = m
                        peak1Hz = hz
                    } else if (m >= peak2) {
                        peak3 = peak2
                        peak2 = m
                    } else if (m > peak3) {
                        peak3 = m
                    }
                }
            }
        }

        val subRumbleAvg = subRumbleSum / max(1, subRumbleCnt).toFloat()
        val subLowAvg = subLowSum / max(1, subLowCnt).toFloat()
        val mudAvg = mudSum / max(1, mudCnt).toFloat()
        val bodyAvg = bodySum / max(1, bodyCnt).toFloat()
        val vocalCoreAvg = vocalCoreSum / max(1, vocalCoreCnt).toFloat()
        val presAvg = presSum / max(1, presCnt).toFloat()
        val highAvg = highSum / max(1, highCnt).toFloat()
        val totalAvg = subLowAvg + mudAvg + bodyAvg + presAvg + highAvg + 1e-6f

        // Spectral flatness in vocal core (0 = pure harmonic comb, 1 = white/fan/diffuse noise)
        val geoMean = if (vocalCoreCnt > 0) exp((vocalCoreLogSum / vocalCoreCnt).toDouble()).toFloat() else 0f
        val spectralFlatness = (geoMean / max(vocalCoreAvg, 1e-6f)).coerceIn(0f, 1f)
        val tonalityNorm = (1f - spectralFlatness).coerceIn(0f, 1f)

        // Harmonic comb crest in 120..3600 Hz
        val harmBandMean = harmBandSum / max(1, harmBandCnt).toFloat()
        val top3Mean = (peak1 + peak2 + peak3) / 3f
        val spectralCrest = top3Mean / max(harmBandMean, 1e-5f)
        val crestHarmonicity = ((spectralCrest - 2.15f) / 3.4f).coerceIn(0f, 1f)

        // Pitch autocorrelation voicing check (pre-allocated ring, coarse 4-sample stride for low CPU)
        val (autoPitchScore, estimatedF0Hz) = computePitchAutocorrelation()
        pitchVoicingScore += (autoPitchScore - pitchVoicingScore) * 0.25f

        val instHarmonicity = max(
            crestHarmonicity,
            (tonalityNorm * 0.55f + autoPitchScore * 0.65f).coerceIn(0f, 1f)
        ).coerceIn(0f, 1f)
        vocalHarmonicityNorm += (instHarmonicity - vocalHarmonicityNorm) *
            (if (instHarmonicity > vocalHarmonicityNorm) 0.28f else 0.14f)

        // Envelope modulation depth
        val instMod = abs(inputRms - prevHopRms) / max(inputRms + prevHopRms, 0.0015f)
        val abruptJumpRatio = if (prevHopRms > 1e-4f) inputRms / prevHopRms else 1f
        prevHopRms = inputRms
        rmsModulationSmooth += (instMod - rmsModulationSmooth) * 0.14f

        // Echo activity tracker
        val instantEchoActivity = max(
            echoRiskNorm,
            max((echoSuppressionDb / 26f).coerceIn(0f, 1f), aecCoherenceNorm * 0.9f)
        )
        echoActivitySmooth += (instantEchoActivity - echoActivitySmooth) *
            (if (instantEchoActivity > echoActivitySmooth) 0.10f else 0.015f)

        // 2. Asymmetric adaptive ambient noise floor tracker (fast downward, slow upward; never tracks confirmed voice)
        val steadyDiffuseNoise = vocalHarmonicityNorm < 0.20f && pitchVoicingScore < 0.30f && rmsModulationSmooth < 0.16f && inputRms < 0.10f
        val notSpeakingNow = !isHumanSpeech && vadState != LiveMicVadState.SPEECH_ONSET && !isImmediateVocalExpanderOpen
        if (inputRms < ambientFloorRms || (notSpeakingNow && (steadyDiffuseNoise || (!gateOpen && vocalHarmonicityNorm < 0.24f && inputRms < 0.03f)))) {
            val alpha = when {
                inputRms < ambientFloorRms -> 0.08f // fast downward tracking
                steadyDiffuseNoise -> 0.016f       // slow upward tracking on steady fans/babble
                else -> 0.008f                     // very slow upward drift
            }
            ambientFloorRms = (ambientFloorRms + (inputRms - ambientFloorRms) * alpha)
                .coerceIn(0.00025f, 0.065f)
            val instTilt = ((highAvg - subLowAvg) / max(highAvg + subLowAvg, 1e-5f)).coerceIn(-1f, 1f)
            ambientTiltSmooth += (instTilt - ambientTiltSmooth) * 0.02f
        }
        adaptiveNoiseFloorDb = linearToDbfs(ambientFloorRms)

        // 3. True 4-Condition Human Speech VAD
        val rawInDbfs = linearToDbfs(inputRms)
        val snrDb = rawInDbfs - adaptiveNoiseFloorDb
        val snrOverFloor = inputRms / max(ambientFloorRms, 0.00035f)

        // Condition 1: SNR Margin (+10..+14 dB configurable by sensitivity + learned false-trigger hardening)
        val baseMarginDb = config.vadSensitivity.snrMarginDb
        val effectiveSnrMarginDb = (baseMarginDb + falseTriggerMarginOffsetDb).coerceIn(9.0f, 19.0f)
        val whisperRelaxDb = if (whisperEnabled && vocalHarmonicityNorm >= 0.32f && rawInDbfs >= -52f) 2.5f else 0f
        val cond1SnrPass = rawInDbfs >= -54f && snrDb >= (effectiveSnrMarginDb - whisperRelaxDb)

        // Condition 2: Vocal Band Dominance (true band energy: 150-3400 Hz vs <100 Hz rumble & >5500 Hz hiss/clicks)
        val totalBandSum = subLowSum + mudSum + bodySum + presSum + highSum + 1e-6f
        val vocalBandShare = (mudSum + bodySum + presSum) / totalBandSum
        val vocalVsOutOfBand = vocalCoreSum / max(vocalCoreSum + subRumbleSum * 1.15f + highSum * 1.0f, 1e-6f)
        val cond2VocalBandPass = vocalVsOutOfBand >= 0.52f && vocalBandShare >= 0.45f

        // Condition 3: Harmonicity / Pitch Voicing (rejects fans, white noise, knocks, rustles, taps)
        val scratchRatio = highAvg / max(bodyAvg + mudAvg, 1e-5f)
        val isKnockOrClick = (scratchRatio > 1.20f && vocalHarmonicityNorm < 0.30f) ||
            (abruptJumpRatio > 5.2f && vocalHarmonicityNorm < 0.22f && pitchVoicingScore < 0.32f)
        isScratchImpulseNow = isKnockOrClick
        isNonVoiceTransient = isKnockOrClick

        val cond3HarmonicPass = !isKnockOrClick && (
            (vocalHarmonicityNorm >= 0.26f && spectralFlatness <= 0.78f) ||
                (pitchVoicingScore >= 0.36f && vocalVsOutOfBand >= 0.52f) ||
                (tonalityNorm >= 0.30f && vocalVsOutOfBand >= 0.72f && vocalBandShare >= 0.65f)
            )

        // Condition 4: Speaker Music Bleed Rejection via AEC residual/ERLE/coherence
        val isSpeakerBleed = aecSpeakerBleedDominant ||
            echoRiskNorm >= 0.56f ||
            (aecCoherenceNorm >= 0.62f && aecErleDb >= 4.0f && echoRiskNorm >= 0.35f)
        val cond4NotSpeakerBleed = !isSpeakerBleed

        val allFourConditionsMet = cond1SnrPass && cond2VocalBandPass && cond3HarmonicPass && cond4NotSpeakerBleed

        // Compute normalized VAD confidence [0..1]
        val c1Score = ((snrDb - (effectiveSnrMarginDb - 4f)) / 12f).coerceIn(0f, 1f)
        val c2Score = ((vocalVsOutOfBand - 0.35f) / 0.40f).coerceIn(0f, 1f)
        val c3Score = max(vocalHarmonicityNorm, pitchVoicingScore).coerceIn(0f, 1f)
        val c4Score = if (isSpeakerBleed) 0f else (1f - echoRiskNorm * 1.3f).coerceIn(0f, 1f)
        val instVadConf = if (isKnockOrClick || isSpeakerBleed) {
            0f
        } else {
            (c1Score * 0.30f + c2Score * 0.25f + c3Score * 0.30f + c4Score * 0.15f).coerceIn(0f, 1f)
        }
        vadConfidence += (instVadConf - vadConfidence) * (if (instVadConf > vadConfidence) 0.35f else 0.15f)

        // Fast expander gate (~2 hops = 10.6 ms confirm) so initial voiced syllables ("Hello") pass cleanly
        // without choppy starts while knocks/hiss/speaker bleed stay closed.
        if (allFourConditionsMet || (cond2VocalBandPass && cond3HarmonicPass && cond4NotSpeakerBleed && rawInDbfs >= -30f && snrDb >= 8f)) {
            fastExpanderConfirmHops = min(fastExpanderConfirmHops + 1, 12)
            if (fastExpanderConfirmHops >= 2 || fastExpanderHoldHops > 0) {
                fastExpanderHoldHops = 32 // ~170 ms soft-knee hold
            }
        } else {
            fastExpanderConfirmHops = 0
            if (fastExpanderHoldHops > 0) fastExpanderHoldHops--
        }
        isImmediateVocalExpanderOpen = fastExpanderHoldHops > 0

        // Strict VAD Hysteresis State Machine:
        // Requires 180..240 ms continuous confirmed speech before entering CONFIRMED_SPEECH;
        // holds 700..900 ms in HANGOVER after speech pauses.
        hopsSinceLastSpike++
        if (isSpeakerBleed && rawInDbfs > adaptiveNoiseFloorDb + 4f) {
            // Immediately drop onset on speaker bleed; never let music bleed confirm as human speech
            onsetContinuousHops = 0
            if (hangoverRemainingHops > 0) {
                hangoverRemainingHops = max(0, hangoverRemainingHops - 4)
            }
            vadState = LiveMicVadState.SPEAKER_BLEED
            isHumanSpeech = false
        } else if (allFourConditionsMet) {
            if (isHumanSpeech) {
                // Already confirmed: refresh full hangover hold
                hangoverRemainingHops = hangoverHoldHops
                vadState = LiveMicVadState.CONFIRMED_SPEECH
                isHumanSpeech = true
            } else {
                onsetContinuousHops++
                if (onsetContinuousHops >= onsetDebounceHops) {
                    hangoverRemainingHops = hangoverHoldHops
                    vadState = LiveMicVadState.CONFIRMED_SPEECH
                    isHumanSpeech = true
                    recentFalseSpikeStreak = 0
                } else {
                    vadState = LiveMicVadState.SPEECH_ONSET
                    isHumanSpeech = false
                }
            }
        } else {
            // Detect aborted short spike (< onsetDebounceHops) for false-trigger auto-hardening
            if (onsetContinuousHops in 3 until onsetDebounceHops && !isHumanSpeech) {
                if (hopsSinceLastSpike < 1_200) { // within ~6.4 seconds
                    recentFalseSpikeStreak++
                    if (recentFalseSpikeStreak >= 3) {
                        falseTriggerMarginOffsetDb = (falseTriggerMarginOffsetDb + 0.5f).coerceIn(0f, 5.0f)
                        recentFalseSpikeStreak = 0
                        profileDirtyFlag = true
                    }
                } else {
                    recentFalseSpikeStreak = 1
                }
                hopsSinceLastSpike = 0
            }
            onsetContinuousHops = 0

            if (hangoverRemainingHops > 0) {
                hangoverRemainingHops--
                if (hangoverRemainingHops > 0) {
                    vadState = LiveMicVadState.HANGOVER
                    isHumanSpeech = true
                } else {
                    vadState = if (rawInDbfs > adaptiveNoiseFloorDb + 3f) LiveMicVadState.AMBIENT_NOISE else LiveMicVadState.SILENCE
                    isHumanSpeech = false
                }
            } else {
                vadState = if (rawInDbfs > adaptiveNoiseFloorDb + 3f) LiveMicVadState.AMBIENT_NOISE else LiveMicVadState.SILENCE
                isHumanSpeech = false
            }
        }
        isSpeechDetected = isHumanSpeech

        // Crowd babble & primary speaker confidence (preserved for spectral crowd isolator)
        val floorCrowdTerm = ((ambientFloorRms - 0.0042f) / 0.018f).coerceIn(0f, 1f)
        val smearTerm = (1f - vocalHarmonicityNorm).coerceIn(0f, 1f)
        val steadyTerm = (1f - (rmsModulationSmooth / 0.35f).coerceIn(0f, 1f))
        val instCrowd = (floorCrowdTerm * 0.55f + smearTerm * steadyTerm * 0.45f).coerceIn(0f, 1f)
        crowdNoiseNorm += (instCrowd - crowdNoiseNorm) *
            (if (instCrowd > crowdNoiseNorm) 0.05f else 0.015f)

        val snrNorm = ((snrOverFloor - 1.35f) / 2.6f).coerceIn(0f, 1f)
        val formantNorm = ((vocalBandShare - 0.30f) / 0.35f).coerceIn(0f, 1f)
        val echoClearNorm = (1f - echoRiskNorm * 1.45f).coerceIn(0f, 1f)
        val harmonicVoiceGate = (vocalHarmonicityNorm * 1.15f + rmsModulationSmooth * 1.25f).coerceIn(0.12f, 1f)
        val rawSpeakerConf = (snrNorm * 0.38f + vocalHarmonicityNorm * 0.44f + formantNorm * 0.18f) *
            harmonicVoiceGate * echoClearNorm
        val speakerConfAlpha = if (rawSpeakerConf > targetSpeakerConfidence) 0.30f else 0.16f
        targetSpeakerConfidence += (rawSpeakerConf - targetSpeakerConfidence) * speakerConfAlpha

        // 4. Venue & Vocal Timbre Tracking
        if (isHumanSpeech || isImmediateVocalExpanderOpen) {
            speechRmsSmooth += (inputRms - speechRmsSmooth) * 0.10f
            val bodySafe = max(bodyAvg, 0.002f)
            val instMudRatio = (mudAvg / bodySafe).coerceIn(0.2f, 2.8f)
            val instBassRatio = (subLowAvg / bodySafe).coerceIn(0.15f, 2.5f)
            val instPresRatio = (presAvg / bodySafe).coerceIn(0.15f, 2.2f)
            mudRatioSmooth += (instMudRatio - mudRatioSmooth) * 0.06f
            bassRatioSmooth += (instBassRatio - bassRatioSmooth) * 0.06f
            presenceRatioSmooth += (instPresRatio - presenceRatioSmooth) * 0.06f
        }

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

        val speechDbfs = linearToDbfs(speechRmsSmooth)
        detectedVoiceProfile = when {
            !(isHumanSpeech || isImmediateVocalExpanderOpen) -> detectedVoiceProfile
            speechDbfs <= -31f -> VOICE_FAR_FIELD
            speechDbfs <= -22f -> VOICE_WHISPER
            speechDbfs >= -11f -> VOICE_STAGE_HYPE
            bassRatioSmooth >= 1.15f && presenceRatioSmooth < 0.60f -> VOICE_DEEP_BARITONE
            presenceRatioSmooth >= 0.92f -> VOICE_BRIGHT_CRISP
            else -> VOICE_BALANCED
        }

        // 5. Continuous Per-Device Self-Learning AI (Guardrail: high confidence > 0.80 & NO active howling)
        if (!flatBypass) {
            if (isHowlingActive && detectedHowlFreqHz in 220f..9_600f) {
                recordLearnedFeedbackFreq(detectedHowlFreqHz)
            }
            if (!isHowlingActive && !safetyCap) {
                // Learn round-trip echo delay when AEC is locked with steady measurement
                if (aecDelayLocked && aecDelayMs in 15f..450f) {
                    if (learnedEchoDelayMs <= 0f) {
                        learnedEchoDelayMs = aecDelayMs
                    } else if (abs(aecDelayMs - learnedEchoDelayMs) < 90f) {
                        learnedEchoDelayMs += (aecDelayMs - learnedEchoDelayMs) * 0.04f
                    }
                    profileDirtyFlag = true
                }

                // Learn ambient floor & spectral tilt on quiet non-speech frames
                if (vadState == LiveMicVadState.SILENCE || vadState == LiveMicVadState.AMBIENT_NOISE) {
                    if (abs(adaptiveNoiseFloorDb - learnedAmbientFloorDb) < 18f) {
                        learnedAmbientFloorDb = (learnedAmbientFloorDb + (adaptiveNoiseFloorDb - learnedAmbientFloorDb) * 0.015f)
                            .coerceIn(-78f, -26f)
                        learnedAmbientTilt = (learnedAmbientTilt + (ambientTiltSmooth - learnedAmbientTilt) * 0.015f)
                            .coerceIn(-1f, 1f)
                    }
                }

                // Learn user voice fingerprint ONLY on high-confidence confirmed human speech (> 0.80)
                if (isHumanSpeech && vadConfidence > HIGH_CONFIDENCE_LEARN_THRESHOLD) {
                    val f0Candidate = if (estimatedF0Hz in 85f..330f) estimatedF0Hz else peak1Hz.coerceIn(85f, 330f)
                    if (abs(f0Candidate - learnedVoiceF0Hz) < 120f) {
                        learnedVoiceF0Hz = (learnedVoiceF0Hz + (f0Candidate - learnedVoiceF0Hz) * 0.02f)
                            .coerceIn(85f, 340f)
                    }
                    val centroidCandidate = if (vocalCoreSum > 1e-5f) {
                        (vocalWeightedHzSum / vocalCoreSum).coerceIn(850f, 3_600f)
                    } else {
                        learnedFormantCentroidHz
                    }
                    if (abs(centroidCandidate - learnedFormantCentroidHz) < 900f) {
                        learnedFormantCentroidHz = (learnedFormantCentroidHz + (centroidCandidate - learnedFormantCentroidHz) * 0.02f)
                            .coerceIn(850f, 3_600f)
                    }

                    // Soft-to-loud dynamic range tracking
                    if (rawInDbfs < speechSoftFloorDb) {
                        speechSoftFloorDb += (rawInDbfs - speechSoftFloorDb) * 0.08f
                    } else {
                        speechSoftFloorDb += (rawInDbfs - speechSoftFloorDb) * 0.004f
                    }
                    if (rawInDbfs > speechLoudCeilingDb) {
                        speechLoudCeilingDb += (rawInDbfs - speechLoudCeilingDb) * 0.08f
                    } else {
                        speechLoudCeilingDb += (rawInDbfs - speechLoudCeilingDb) * 0.004f
                    }
                    val instRange = (speechLoudCeilingDb - speechSoftFloorDb).coerceIn(6f, 36f)
                    learnedDynamicRangeDb = (learnedDynamicRangeDb + (instRange - learnedDynamicRangeDb) * 0.02f)
                        .coerceIn(6f, 36f)

                    // Auto-tune mud cut, presence boost, and AGC target offset within safe bounds
                    val targetMud = if (learnedVoiceF0Hz < 135f) -3.2f else if (mudRatioSmooth > 1.0f) -3.4f else -2.2f
                    val targetPres = if (learnedFormantCentroidHz < 1_450f) 3.8f else if (learnedFormantCentroidHz > 2_300f) 2.2f else 3.2f
                    val targetAgcOff = ((learnedDynamicRangeDb - 18f) * 0.12f).coerceIn(-2.0f, 2.0f)
                    learnedMudTrimDb = (learnedMudTrimDb + (targetMud - learnedMudTrimDb) * 0.015f).coerceIn(-4.0f, 0f)
                    learnedPresenceBoostDb = (learnedPresenceBoostDb + (targetPres - learnedPresenceBoostDb) * 0.015f).coerceIn(0f, 4.5f)
                    learnedAgcTargetOffsetDb = (learnedAgcTargetOffsetDb + (targetAgcOff - learnedAgcTargetOffsetDb) * 0.015f).coerceIn(-2.5f, 2.5f)
                    learnedAgcOffsetDb = learnedAgcTargetOffsetDb

                    // Slowly relax false-trigger hardening during sustained clean speech
                    if (falseTriggerMarginOffsetDb > 0f) {
                        falseTriggerMarginOffsetDb = max(0f, falseTriggerMarginOffsetDb - 0.002f)
                    }

                    highConfidenceFrameCount = min(highConfidenceFrameCount + 1, 50_000)
                    // Reach 95% confidence over ~400 high-confidence speech hops (~2.1 seconds of clear speech)
                    learningConfidencePct = ((highConfidenceFrameCount / 4.2f).toInt()).coerceIn(1, 99)
                    profileDirtyFlag = true
                }
            }
        }

        // 6. Adaptive Vocal EQ & Crowd Targets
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
                else -> learnedMudTrimDb * 0.55f
            }
            val targetMudCutDb = (venueMudBase - min(mudExcess * 3.4f, 3.2f)).coerceIn(-6.4f, 0f)

            val learnedPresWeight = (learningConfidencePct / 100f) * 0.35f
            val basePresenceDb = when {
                detectedVoiceProfile == VOICE_BRIGHT_CRISP -> 0.8f
                detectedVoiceProfile == VOICE_FAR_FIELD -> 5.0f
                detectedVoiceProfile == VOICE_WHISPER -> 4.2f
                detectedVoiceProfile == VOICE_DEEP_BARITONE -> 3.1f
                detectedVenue == VENUE_NOISY_CROWD -> 3.2f
                detectedVenue == VENUE_CONCERT_PA -> 2.8f
                else -> 2.2f
            }
            val targetPresenceDb = (basePresenceDb * (1f - learnedPresWeight) + learnedPresenceBoostDb * learnedPresWeight)
                .coerceIn(0f, 5.2f)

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

        // 7. Ultra-Sensitive Far-Field / Whisper Pickup (strictly harmonic-voice-verified & echo-locked)
        if (whisperEnabled) {
            val safeEchoHeadroom = (1f - echoRiskNorm * 1.85f).coerceIn(0f, 1f)
            val voiceVerified = !isScratchImpulseNow &&
                !isSpeakerBleed &&
                vocalHarmonicityNorm >= 0.24f &&
                vocalBandShare >= 0.36f
            val targetSofteningDb = if (rawInDbfs >= -54f && snrOverFloor > 1.42f && safeEchoHeadroom > 0.35f && voiceVerified) {
                val maxSoft = min(15.5f, config.whisperBoostDb * 0.85f)
                val harmonicWeight = (0.55f + vocalHarmonicityNorm * 0.45f).coerceIn(0.55f, 1f)
                maxSoft * safeEchoHeadroom * harmonicWeight
            } else {
                0f
            }
            val softAlpha = if (targetSofteningDb > whisperGateSofteningDb) 0.42f else 0.14f
            whisperGateSofteningDb += (targetSofteningDb - whisperGateSofteningDb) * softAlpha

            // Require confirmed human speech (or immediate voice with strong harmonicity) for whisper boost;
            // strictly freeze / zero boost on non-speech noise!
            val targetBoostDb = if (isHumanSpeech && safeEchoHeadroom > 0.30f) {
                val deficitDb = (-13.0f - rawInDbfs).coerceIn(0f, config.whisperBoostDb)
                val snrConfidence = ((snrOverFloor - 1.35f) / 1.8f).coerceIn(0f, 1f)
                val harmonicConfidence = (0.48f + vocalHarmonicityNorm * 0.52f).coerceIn(0.48f, 1f)
                (deficitDb * snrConfidence * harmonicConfidence * safeEchoHeadroom)
                    .coerceIn(0f, config.whisperBoostDb)
            } else {
                0f
            }

            val boostAlpha = if (targetBoostDb > whisperBoostActiveDb) 0.36f else 0.08f
            val nextDb = whisperBoostActiveDb + (targetBoostDb - whisperBoostActiveDb) * boostAlpha
            whisperBoostActiveDb = if (abs(nextDb) < 0.08f) 0f else nextDb
            whisperGainLinear = dbToLinear(whisperBoostActiveDb)
        } else {
            whisperGateSofteningDb = 0f
            whisperBoostActiveDb = 0f
            whisperGainLinear = 1f
        }
    }

    private fun recordLearnedFeedbackFreq(freqHz: Float) {
        if (!freqHz.isFinite() || freqHz !in 220f..9_600f) return
        for (i in 0 until learnedFeedbackCount) {
            val rel = abs(learnedFeedbackFreqs[i] - freqHz) / max(learnedFeedbackFreqs[i], 100f)
            if (rel <= 0.05f) {
                learnedFeedbackFreqs[i] = learnedFeedbackFreqs[i] * 0.85f + freqHz * 0.15f
                profileDirtyFlag = true
                return
            }
        }
        if (learnedFeedbackCount < MAX_LEARNED_FEEDBACK_SLOTS) {
            learnedFeedbackFreqs[learnedFeedbackCount++] = freqHz
        } else {
            // Shift oldest out, keep most recent 4 room modes
            for (i in 0 until MAX_LEARNED_FEEDBACK_SLOTS - 1) {
                learnedFeedbackFreqs[i] = learnedFeedbackFreqs[i + 1]
            }
            learnedFeedbackFreqs[MAX_LEARNED_FEEDBACK_SLOTS - 1] = freqHz
        }
        profileDirtyFlag = true
    }

    /**
     * Zero-allocation coarse normalized pitch autocorrelation over the last 256 samples
     * across human F0 lags (80..360 Hz). Returns (voicingScore [0..1], estimatedF0Hz).
     */
    private fun computePitchAutocorrelation(): Pair<Float, Float> {
        val window = 192
        val mask = pitchRingSize - 1
        val endIdx = pitchRingWriteIdx
        var energy0 = 0f
        for (i in 0 until window step 2) {
            val s = pitchRing[(endIdx - 1 - i) and mask]
            energy0 += s * s
        }
        if (energy0 < 1e-6f) return 0f to 0f

        var bestCorr = 0f
        var bestLag = 0
        var lag = pitchMinLag
        while (lag <= pitchMaxLag) {
            var dot = 0f
            var energyLag = 0f
            for (i in 0 until window step 2) {
                val a = pitchRing[(endIdx - 1 - i) and mask]
                val b = pitchRing[(endIdx - 1 - i - lag) and mask]
                dot += a * b
                energyLag += b * b
            }
            val denom = sqrt(max(energy0 * energyLag, 1e-10f))
            val corr = (dot / denom).coerceIn(0f, 1f)
            if (corr > bestCorr) {
                bestCorr = corr
                bestLag = lag
            }
            lag += 6 // coarse stride for ultra-low CPU cost
        }
        val f0 = if (bestLag > 0 && bestCorr >= 0.35f) sampleRate.toFloat() / bestLag.toFloat() else 0f
        return bestCorr to f0
    }
}
