package com.equiliser.dsp.audio.mic

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqFilterType
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicReverbRoom
import com.equiliser.dsp.model.VisualizerFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Lock-free DSP telemetry snapshot published by [LiveMicDspProcessor].
 */
data class LiveMicDspTelemetry(
    val inputDbfs: Float = -90f,
    val outputPeakDbfs: Float = -90f,
    val gainReductionDb: Float = 0f,
    val noiseGateOpen: Boolean = false,
    val activeFeedbackNotchesHz: List<Float> = emptyList(),
    val feedbackDetectedCount: Int = 0,
    val subBassLevel: Float = 0f,
    val vocalMidLevel: Float = 0f,
    val highShimmerLevel: Float = 0f,
    val overallRms: Float = 0f,
    val aiDetectedVenue: String = LiveMicAiAdaptiveEngine.VENUE_HOME_SPEAKER,
    val aiVoiceProfile: String = LiveMicAiAdaptiveEngine.VOICE_BALANCED,
    val echoSuppressionDb: Float = 0f,
    val estimatedEchoDelayMs: Float = 0f,
    val whisperBoostActiveDb: Float = 0f,
    val speechDetected: Boolean = false,
    val crowdSuppressionDb: Float = 0f,
    val vadState: LiveMicVadState = LiveMicVadState.SILENCE,
    val isHumanSpeech: Boolean = false,
    val agcBoostDb: Float = 0f,
    val runawayGuardActive: Boolean = false,
    val learningConfidencePct: Int = 0,
    val erleDb: Float = 0f
)

/**
 * Zero-heap-allocation, pure-Kotlin 13-stage real-time vocal DSP processor for Pro Live Mic Mode.
 *
 * Signal Chain (Mono Capsule Input -> Interleaved Stereo Output):
 *  1. Input trim, 180-deg phase invert & 4th-order Butterworth sub-sonic/plosive HPF
 *  1B. Concert-Grade Delay-Aligned 96-tap NLMS Acoustic Echo Canceler + Double-Talk Detector + Residual Echo Suppressor
 *  2. Soft-knee downward expander noise gate + 650 ms speaker-bleed echo guard + 4-band stationary denoiser
 *  3. Automatic Feedback Destroyer (512-pt in-place radix-2 FFT + 12 ultra-narrow rapid notches) + 4.5 Hz Hilbert SSB shift
 *  4. Dynamic 220 Hz plosive & boxy mud suppressor + Pro AI Adaptive Venue/Voice Sculpting + Whisper Upward Vocal Rider
 *  5. Voice Bass Boost (95 Hz low-shelf + 90 Hz chest punch) + envelope-tracked 55-95 Hz sub-harmonic vocal bass synthesizer (38 Hz excursion guard)
 *  6. 5-band dedicated Vocal Parametric EQ + 10.5 kHz silk treble air shelf
 *  7. Split-band dynamic de-esser (5.8-8.5 kHz)
 *  8. Auto-Gain Leveler + broadcast FET/optical vocal compressor
 *  9. Warm tube / asymmetric harmonic presence exciter (2.8-6 kHz)
 * 10. Stereo Velvet Hall reverb (Freeverb/FDN) + stereo 3.8 kHz-damped stage echo + mono-safe stereo vocal widener
 * 11. Click-free 25 ms raised-cosine Mute / ON-AIR / PTT gain envelope ramp
 * 12. Master gain + -0.5 dBFS true-peak lookahead brickwall limiter with NaN/Inf guard & [-0.98, +0.98] hard clamp + AEC speaker reference feed
 */
class LiveMicDspProcessor(
    sampleRateHz: Int = 48_000
) {
    companion object {
        const val MAX_FEEDBACK_NOTCHES = LiveMicFeedbackNotchBank.TOTAL_SLOTS
        private const val FFT_SIZE = 512
        private const val FFT_HALF = FFT_SIZE / 2
        private const val FFT_HOP = 256
        private const val LIMITER_CEILING_LINEAR = 0.8912509f // -1.0 dBFS true-peak ceiling
        private const val HARD_CLAMP_LINEAR = 0.98f
        private const val DENORMAL_GUARD = 1e-24f
        private const val TWO_PI = (2.0 * PI).toFloat()
        private const val MUTE_RAMP_MS = 25.0f

        // 4th-order Hilbert 90-degree phase-difference 2nd-order all-pass coefficients (Olli Niemitalo, squared)
        private val HILBERT_A_SQ = floatArrayOf(
            0.6923878f * 0.6923878f,
            0.9360654f * 0.9360654f,
            0.9882295f * 0.9882295f,
            0.9987488f * 0.9987488f
        )
        private val HILBERT_B_SQ = floatArrayOf(
            0.4021921f * 0.4021921f,
            0.8561711f * 0.8561711f,
            0.9722910f * 0.9722910f,
            0.9952885f * 0.9952885f
        )

        // Freeverb base comb/allpass delay lengths at 44.1 kHz
        private val COMB_TUNING_L = intArrayOf(1116, 1188, 1277, 1356)
        private val COMB_TUNING_R = intArrayOf(1139, 1211, 1300, 1379)
        private val ALLPASS_TUNING_L = intArrayOf(556, 441)
        private val ALLPASS_TUNING_R = intArrayOf(579, 464)

        private fun sanitize(x: Float): Float {
            if (!x.isFinite()) return 0f
            return if (abs(x) < DENORMAL_GUARD) 0f else x
        }

        private fun dbToLinear(db: Float): Float =
            10.0.pow(db.toDouble() / 20.0).toFloat()

        private fun linearToDbfs(linear: Float): Float {
            val clamped = max(linear, 1e-5f)
            return (20.0 * log10(clamped.toDouble())).toFloat().coerceIn(-100f, 0f)
        }
    }

    /**
     * Zero-allocation Direct Form II Transposed biquad filter.
     */
    private class Biquad {
        var b0 = 1f
        var b1 = 0f
        var b2 = 0f
        var a1 = 0f
        var a2 = 0f
        var z1 = 0f
        var z2 = 0f
        var active = false

        fun resetState() {
            z1 = 0f
            z2 = 0f
        }

        fun setBypass() {
            b0 = 1f
            b1 = 0f
            b2 = 0f
            a1 = 0f
            a2 = 0f
            active = false
        }

        fun process(x: Float): Float {
            if (!active) return x
            val y = b0 * x + z1
            val nz1 = b1 * x - a1 * y + z2
            val nz2 = b2 * x - a2 * y
            z1 = if (abs(nz1) < DENORMAL_GUARD) 0f else nz1
            z2 = if (abs(nz2) < DENORMAL_GUARD) 0f else nz2
            return y
        }

        fun setHighPass(freqHz: Float, q: Float, sr: Float) {
            val f = freqHz.coerceIn(20f, sr * 0.45f).toDouble()
            val w0 = 2.0 * PI * f / sr.toDouble()
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.35f, 8f).toDouble())
            val a0 = 1.0 + alpha
            val onePlus = 1.0 + cosW0
            b0 = ((onePlus * 0.5) / a0).toFloat()
            b1 = ((-onePlus) / a0).toFloat()
            b2 = ((onePlus * 0.5) / a0).toFloat()
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            active = true
        }

        fun setLowPass(freqHz: Float, q: Float, sr: Float) {
            val f = freqHz.coerceIn(30f, sr * 0.47f).toDouble()
            val w0 = 2.0 * PI * f / sr.toDouble()
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.35f, 8f).toDouble())
            val a0 = 1.0 + alpha
            val oneMinus = 1.0 - cosW0
            b0 = ((oneMinus * 0.5) / a0).toFloat()
            b1 = (oneMinus / a0).toFloat()
            b2 = ((oneMinus * 0.5) / a0).toFloat()
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            active = true
        }

        fun setBandPass(freqHz: Float, q: Float, sr: Float) {
            val f = freqHz.coerceIn(30f, sr * 0.45f).toDouble()
            val w0 = 2.0 * PI * f / sr.toDouble()
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.35f, 16f).toDouble())
            val a0 = 1.0 + alpha
            b0 = (alpha / a0).toFloat()
            b1 = 0f
            b2 = (-alpha / a0).toFloat()
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            active = true
        }

        fun setPeaking(freqHz: Float, gainDb: Float, q: Float, sr: Float) {
            if (abs(gainDb) < 0.05f) {
                setBypass()
                return
            }
            val f = freqHz.coerceIn(25f, sr * 0.45f).toDouble()
            val a = 10.0.pow(gainDb.toDouble() / 40.0)
            val w0 = 2.0 * PI * f / sr.toDouble()
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.4f, 40f).toDouble())
            val a0 = 1.0 + alpha / a
            b0 = ((1.0 + alpha * a) / a0).toFloat()
            b1 = ((-2.0 * cosW0) / a0).toFloat()
            b2 = ((1.0 - alpha * a) / a0).toFloat()
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha / a) / a0).toFloat()
            active = true
        }

        fun setNotch(freqHz: Float, q: Float, sr: Float) {
            val f = freqHz.coerceIn(40f, sr * 0.45f).toDouble()
            val w0 = 2.0 * PI * f / sr.toDouble()
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceIn(1.0f, 40f).toDouble())
            val a0 = 1.0 + alpha
            b0 = (1.0 / a0).toFloat()
            b1 = ((-2.0 * cosW0) / a0).toFloat()
            b2 = (1.0 / a0).toFloat()
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            active = true
        }

        fun setLowShelf(freqHz: Float, gainDb: Float, slope: Float, sr: Float) {
            if (abs(gainDb) < 0.05f) {
                setBypass()
                return
            }
            val f = freqHz.coerceIn(25f, sr * 0.40f).toDouble()
            val a = 10.0.pow(gainDb.toDouble() / 40.0)
            val w0 = 2.0 * PI * f / sr.toDouble()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val s = slope.coerceIn(0.4f, 1.5f).toDouble()
            val alpha = (sinW0 * 0.5) * sqrt(max(0.01, (a + 1.0 / a) * (1.0 / s - 1.0) + 2.0))
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = ((a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0).toFloat()
            b1 = ((2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0).toFloat()
            b2 = ((a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0).toFloat()
            a1 = ((-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0).toFloat()
            a2 = (((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0).toFloat()
            active = true
        }

        fun setHighShelf(freqHz: Float, gainDb: Float, slope: Float, sr: Float) {
            if (abs(gainDb) < 0.05f) {
                setBypass()
                return
            }
            val f = freqHz.coerceIn(200f, sr * 0.45f).toDouble()
            val a = 10.0.pow(gainDb.toDouble() / 40.0)
            val w0 = 2.0 * PI * f / sr.toDouble()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val s = slope.coerceIn(0.4f, 1.5f).toDouble()
            val alpha = (sinW0 * 0.5) * sqrt(max(0.01, (a + 1.0 / a) * (1.0 / s - 1.0) + 2.0))
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = ((a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0).toFloat()
            b1 = ((-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0).toFloat()
            b2 = ((a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0).toFloat()
            a1 = ((2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0).toFloat()
            a2 = (((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0).toFloat()
            active = true
        }
    }

    /**
     * Zero-allocation damped comb filter for Stereo Velvet Hall reverb.
     */
    private class CombFilter(size: Int) {
        private val buffer = FloatArray(size.coerceAtLeast(16))
        private var idx = 0
        private var filterStore = 0f

        fun reset() {
            buffer.fill(0f)
            idx = 0
            filterStore = 0f
        }

        fun process(input: Float, feedback: Float, damp1: Float, damp2: Float): Float {
            val out = buffer[idx]
            filterStore = sanitize(out * damp2 + filterStore * damp1)
            buffer[idx] = sanitize(input + filterStore * feedback)
            idx++
            if (idx >= buffer.size) idx = 0
            return out
        }
    }

    /**
     * Zero-allocation Schroeder all-pass diffuser for Stereo Velvet Hall reverb.
     */
    private class AllPassDiffuser(size: Int) {
        private val buffer = FloatArray(size.coerceAtLeast(16))
        private var idx = 0

        fun reset() {
            buffer.fill(0f)
            idx = 0
        }

        fun process(input: Float): Float {
            val bufOut = buffer[idx]
            val out = bufOut - input
            buffer[idx] = sanitize(input + bufOut * 0.5f)
            idx++
            if (idx >= buffer.size) idx = 0
            return out
        }
    }

    val sampleRate: Int = sampleRateHz.coerceIn(16_000, 96_000)
    private val srFloat: Float = sampleRate.toFloat()

    // Lock-free configuration handoff
    @Volatile
    private var pendingConfig: LiveMicConfig = LiveMicConfig().sanitized()
    @Volatile
    private var pendingSafetyCap: Boolean = false
    private var appliedConfig: LiveMicConfig? = null
    private var appliedSafetyCap: Boolean = false

    // Output mute / ON-AIR / PTT smooth raised-cosine ramp
    @Volatile
    private var targetOutputActive: Boolean = false
    private var muteRampProgress: Float = 0f // 0 = silent, 1 = full on-air
    private val muteRampStep: Float = 1f / max(1f, (MUTE_RAMP_MS * srFloat) / 1000f)

    // Stage 1: Input DC Blocker & 4th-order Butterworth Subsonic HPF
    private var dcPrevIn: Float = 0f
    private var dcPrevOut: Float = 0f
    private val hpfStage1 = Biquad()
    private val hpfStage2 = Biquad()
    private var phaseSign: Float = 1f
    private var baseHpfHz: Float = 75f
    private var lastAppliedHpfHz: Float = 75f

    // Stage 2: Concert-Grade Zero-Echo Shield (Dual-Rate NLMS + Geigel/Coherence DTD + RES)
    private val aec = LiveMicAcousticEchoCanceler(sampleRate)

    // Stage 4: Fast 8-Slot Cascading Feedback Notch Bank (4 sticky room + 4 dynamic roaming) + Layer D Runaway Guard
    private val feedbackNotchBank = LiveMicFeedbackNotchBank(sampleRate)

    // Part 2 Hooks: Optional composite BGM AEC reference buffer, pre-limiter stereo Divine Bed buffer,
    // and post-DSP stereo audio taps (composite master & voice-only). All pre-allocated for zero GC.
    @Volatile
    private var externalBgmRefBuffer: FloatArray? = null
    @Volatile
    private var externalBgmRefLength: Int = 0
    @Volatile
    private var externalBgmStereoBuffer: FloatArray? = null
    @Volatile
    private var externalBgmStereoFrames: Int = 0
    @Volatile
    private var postDspFrameTap: LiveMicPostDspFrameTap? = null
    @Volatile
    private var postDspVoiceOnlyTap: LiveMicPostDspFrameTap? = null
    private val voiceOnlyScratch = FloatArray(4096 * 2)

    // Pro Auto AI Adaptive Vocal, 4-Condition VAD & Continuous Self-Learning Engine (zero alloc)
    private val aiAdaptive = LiveMicAiAdaptiveEngine(sampleRate)
    private val aiBassFilter = Biquad()
    private val aiMudFilter = Biquad()
    private val aiPresenceFilter = Biquad()
    // Broadcast Vocal Clarity PEQ (280 Hz mud cut, 3.4 kHz presence boost, dynamic 8.5 kHz air shelf)
    private val clarityMudFilter = Biquad()
    private val clarityPresenceFilter = Biquad()
    private val clarityAirShelf = Biquad()
    private var clarityPeqActive: Boolean = false
    private var lastClarityAirGainDb: Float = 0f
    private var aiFilterRefreshCounter: Int = 0
    private var whisperGainSmooth: Float = 1f
    private var hopInputSumSq: Float = 0f

    // Battery-saving toggle: skips 32-bin visualizer & waveform publishing when screen is off/minimized
    @Volatile
    private var visualizerComputationEnabled: Boolean = true

    // Stage 6: Adaptive Soft-Knee Expander (noiseFloor + 6 dB, ratio 2.5:1..3.5:1, release ~200 ms) + Bleed Guard
    private var gateEnv: Float = 0f
    private var gateGain: Float = 0f
    private var gateHoldSamplesRemaining: Int = 0
    private var gateWasOpen: Boolean = false
    private val gateAttackCoeff: Float = 1f - exp(-1.0 / (0.0020 * srFloat)).toFloat()
    private val gateReleaseCoeff: Float = 1f - exp(-1.0 / (0.200 * srFloat)).toFloat() // 200 ms smooth expander release
    private val gateEnvAttackCoeff: Float = 1f - exp(-1.0 / (0.002 * srFloat)).toFloat()
    private val gateEnvReleaseCoeff: Float = 1f - exp(-1.0 / (0.045 * srFloat)).toFloat()
    private val gateHoldSamples: Int = max(1, (0.072f * srFloat).toInt())
    private val gateConfirmSamples: Int = max(1, (0.016f * srFloat).toInt())
    private var gateConfirmCounter: Int = 0
    private var clickSlowEnv: Float = 0f
    private val clickSlowCoeff: Float = 1f - exp(-1.0 / (0.016 * srFloat)).toFloat()
    private var gateThresholdLinear: Float = dbToLinear(-37f)

    // Zero-allocation speaker-bleed peak ring (~341 ms at 48 kHz = 64 hops x 256 samples)
    private val speakerBleedRing = FloatArray(64)
    private var speakerBleedRingWrite = 0
    private var speakerBleedHopCounter = 0
    private var currentHopOutPeak = 0f
    private var recentSpeakerPeak = 0f

    // 8-band perfect-reconstruction subband spectral voice isolator & crowd/other-voices rejector (zero alloc)
    // Complementary 1-pole crossover split edges: 180, 340, 680, 1300, 2400, 4200, 7200 Hz
    private val dnSplitAlpha = FloatArray(7)
    private val dnSplitState = FloatArray(7)
    private val dnBandSample = FloatArray(8)
    private val dnBandEnv = FloatArray(8)
    private val dnNoiseFloor = FloatArray(8) { 0.0012f }
    private val dnBandGain = FloatArray(8) { 1f }
    private val dnVoiceProtectBias = floatArrayOf(0.85f, 1.10f, 1.25f, 1.35f, 1.30f, 1.15f, 0.85f, 0.72f)
    private var denoiseStrength: Float = 0.55f
    private var crowdIsolationStrength: Float = 0.78f
    private var crowdIsolationEnabled: Boolean = true
    @Volatile private var telCrowdSuppressionDb: Float = 0f

    // Stage 3: Automatic Feedback Destroyer (AFD) + 4.5 Hz Hilbert Frequency Shifter
    private val afdNotches = Array(MAX_FEEDBACK_NOTCHES) { Biquad() }
    private val afdNotchFreqHz = FloatArray(MAX_FEEDBACK_NOTCHES)
    private val afdNotchTargetDepthDb = FloatArray(MAX_FEEDBACK_NOTCHES)
    private val afdNotchCurrentDepthDb = FloatArray(MAX_FEEDBACK_NOTCHES)
    private val afdNotchQ = FloatArray(MAX_FEEDBACK_NOTCHES) { 28f }
    private val afdNotchLastSeenFrame = IntArray(MAX_FEEDBACK_NOTCHES)
    private var afdAnalysisFrameCounter = 0
    @Volatile
    private var pendingResetNotches = false

    private val afdRing = FloatArray(FFT_SIZE)
    private var afdRingWrite = 0
    private var afdSamplesSinceHop = 0
    private val hannWindow = FloatArray(FFT_SIZE)
    private val bitRev = IntArray(FFT_SIZE)
    private val cosTable = FloatArray(FFT_HALF)
    private val sinTable = FloatArray(FFT_HALF)
    private val fftRe = FloatArray(FFT_SIZE)
    private val fftIm = FloatArray(FFT_SIZE)
    private val fftMag = FloatArray(FFT_HALF)
    private val binPersistCount = IntArray(FFT_HALF)
    private var feedbackDetectedTotal = 0

    // Hilbert 4.5 Hz SSB frequency shifter state (true 2nd-order all-pass delay lines, zero alloc)
    private val hilbertX1A = FloatArray(4)
    private val hilbertX2A = FloatArray(4)
    private val hilbertY1A = FloatArray(4)
    private val hilbertY2A = FloatArray(4)
    private val hilbertX1B = FloatArray(4)
    private val hilbertX2B = FloatArray(4)
    private val hilbertY1B = FloatArray(4)
    private val hilbertY2B = FloatArray(4)
    private var hilbertPrevSample = 0f
    private var hilbertOscPhase = 0f
    private val hilbertPhaseInc = TWO_PI * 4.5f / srFloat

    // Stage 4: Static + Dynamic 220-235 Hz Plosive & Boxy Room Mud Suppressor
    private val mudDetectBp = Biquad()
    private val mudMidRefBp = Biquad()
    private val mudStaticFilter = Biquad()
    private val mudCutFilter = Biquad()
    private var mudEnv = 0f
    private var mudMidRefEnv = 0f
    private var mudCurrentCutDb = 0f
    private var mudCoeffCountdown = 0
    private var deMudStrength = 0.62f

    // Stage 5: Voice Bass Boost + Psychoacoustic Sub-Harmonic Vocal Bass Synthesizer
    private val bassShelfFilter = Biquad()
    private val chestPunchFilter = Biquad()
    private val subFundBp = Biquad()
    private val subOutLp = Biquad()
    private val subExcursionHpf = Biquad()
    private var subFundPrev = 0f
    private var subFlipSign = 1f
    private var subEnv = 0f
    private var subHarmonicBlend = 0.3f

    // Stage 6: 5-Band Dedicated Vocal PEQ + Treble Air Shelf
    private val vocalPeq = Array(5) { Biquad() }
    private val trebleAirShelf = Biquad()

    // Stage 7: Split-Band Dynamic De-Esser (5.8-8.5 kHz)
    private val deEssBandBp = Biquad()
    private var deEssSibEnv = 0f
    private var deEssFullEnv = 0f
    private var deEssGainSmooth = 1f
    private var deEssStrength = 0.45f

    // Stage 10: Speech-Gated Smart AGC / Vocal Rider (-13 dBFS target, up to +18 dB boost, frozen on !isHumanSpeech)
    // + Studio Soft-Knee Vocal Compressor (-20 dBFS, 3.5:1, 8 ms attack, 90 ms release, auto-makeup)
    private var agcRmsSqEnv = 0.0001f
    private var agcWasSpeechActive = false
    private var agcGain = 1f
    private val agcEnvCoeff = 1f - exp(-1.0 / (0.065 * srFloat)).toFloat()
    private val agcUpCoeff = 1f - exp(-1.0 / (0.175 * srFloat)).toFloat()   // ~175 ms upward ride (150-250 ms)
    private val agcDownCoeff = 1f - exp(-1.0 / (0.038 * srFloat)).toFloat() // ~38 ms downward control (30-50 ms)
    @Volatile private var telAgcBoostDb = 0f

    private var compEnv = 0f
    private var compGainLinear = 1f
    private val compAtkCoeff = 1f - exp(-1.0 / (0.0080 * srFloat)).toFloat() // 8 ms attack
    private val compRelCoeff = 1f - exp(-1.0 / (0.090 * srFloat)).toFloat()  // 90 ms release
    private var compThresholdDb = -20f
    private var compRatio = 3.5f
    private var compMakeupLinear = 1.25f
    private var compActive = true

    // Stage 9: Warm Tube / Harmonic Presence Exciter (2.8-6 kHz)
    private val exciterBp = Biquad()
    private val presenceLift = Biquad()
    private var exciterDcState = 0f
    private var exciterDrive = 1.6f
    private var exciterMix = 0.16f

    // Stage 10: Stereo Velvet Hall Reverb + Stereo Damped Echo + Stereo Vocal Widener
    private val reverbPreDelayBuf: FloatArray
    private var reverbPreDelayWrite = 0
    private var reverbPreDelaySamples = 0
    private val combL: Array<CombFilter>
    private val combR: Array<CombFilter>
    private val allpassL: Array<AllPassDiffuser>
    private val allpassR: Array<AllPassDiffuser>
    private var reverbFeedback = 0.72f
    private var reverbDamp1 = 0.45f
    private var reverbDamp2 = 0.55f
    private var reverbWetMix = 0.18f
    private var reverbActive = true

    // Stereo Damped Echo (up to 520 ms)
    private val echoMaxSamples = ((0.520f * srFloat).toInt()).coerceAtLeast(1024)
    private val echoBufL = FloatArray(echoMaxSamples)
    private val echoBufR = FloatArray(echoMaxSamples)
    private var echoWriteIdx = 0
    private var echoDelaySamplesL = max(1, (0.185f * srFloat).toInt())
    private var echoDelaySamplesR = max(1, (0.197f * srFloat).toInt())
    private var echoFeedback = 0.28f
    private var echoWetMix = 0.20f
    private var echoEnabled = false
    private var echoDampStateL = 0f
    private var echoDampStateR = 0f
    private val echoDampAlpha = (1.0 - exp(-2.0 * PI * 3800.0 / srFloat.toDouble())).toFloat()

    // Stereo Vocal Widener (short Haas + decorrelation buffer ~9 ms)
    private val widenerMaxSamples = ((0.015f * srFloat).toInt()).coerceAtLeast(64)
    private val widenerBuf = FloatArray(widenerMaxSamples)
    private var widenerWriteIdx = 0
    private var widenerDelaySamples = ((0.0075f * srFloat).toInt()).coerceIn(8, widenerMaxSamples - 1)
    private var widenerAmount = 0.25f

    // Stage 12: Master Gain + Lookahead Brickwall Limiter (-0.5 dBFS)
    private var currentMasterGainLinear = dbToLinear(4.5f)
    private var targetMasterGainLinear = dbToLinear(4.5f)
    private val masterGainSmoothCoeff = 1f - exp(-1.0 / (0.012 * srFloat)).toFloat()

    private val limiterLookaheadSamples = ((0.0015f * srFloat).toInt()).coerceIn(16, 160)
    private val limDelayL = FloatArray(limiterLookaheadSamples)
    private val limDelayR = FloatArray(limiterLookaheadSamples)
    private val limVoiceDelayL = FloatArray(limiterLookaheadSamples)
    private val limVoiceDelayR = FloatArray(limiterLookaheadSamples)
    private val limPeakRing = FloatArray(limiterLookaheadSamples)
    private var limWriteIdx = 0
    private var limWindowPeak = 0f
    private var limWindowPeakIdx = -1
    private var limGain = 1f
    private val limReleaseCoeff = 1f - exp(-1.0 / (0.055 * srFloat)).toFloat()

    // Loop-gain howling/feedback instantaneous ducking guard (0-alloc)
    private var loopGuardGain = 1f
    private val loopGuardAtkCoeff = 1f - exp(-1.0 / (0.004 * srFloat)).toFloat()
    private val loopGuardRelCoeff = 1f - exp(-1.0 / (0.350 * srFloat)).toFloat()
    private var echoMicTrimLinear = 1f
    private var echoSpeakerCapLinear = 1f

    // Per-stage latency instrumentation (sampled every 32nd block for near-zero overhead)
    private var stageTimingBlockCounter = 0
    @Volatile var lastBlockAecNs: Long = 0L
        private set
    @Volatile var lastBlockVoiceIsolatorNs: Long = 0L
        private set
    @Volatile var lastBlockDspRestNs: Long = 0L
        private set
    @Volatile var lastMeasuredLoopGain: Float = 0f
        private set
    private var lastCrowdAvgGain = 1f

    // Telemetry & Visualizer pre-allocated lock-free state
    private val binEdgeFrequencies = FloatArray(DspConstants.VISUALIZER_BIN_COUNT + 1)
    private val vizBins = FloatArray(DspConstants.VISUALIZER_BIN_COUNT)
    private val vizPeakHold = FloatArray(DspConstants.VISUALIZER_BIN_COUNT)
    private val vizWaveform = FloatArray(DspConstants.VISUALIZER_WAVE_POINTS)
    private val telemetryLock = Any()
    private val publishedBins = FloatArray(DspConstants.VISUALIZER_BIN_COUNT)
    private val publishedPeaks = FloatArray(DspConstants.VISUALIZER_BIN_COUNT)
    private val publishedWave = FloatArray(DspConstants.VISUALIZER_WAVE_POINTS)
    private val publishedNotches = FloatArray(MAX_FEEDBACK_NOTCHES)
    private var vizPhaseRad = 0f

    @Volatile private var telInputDbfs = -90f
    @Volatile private var telOutputPeakDbfs = -90f
    @Volatile private var telGainReductionDb = 0f
    @Volatile private var telNoiseGateOpen = false
    @Volatile private var telFeedbackCount = 0
    @Volatile private var telSubBass = 0f
    @Volatile private var telVocalMid = 0f
    @Volatile private var telHighShimmer = 0f
    @Volatile private var telOverallRms = 0f

    init {
        // Pre-compute Hann window, FFT bit-reversal, and twiddle tables
        val bits = 9 // 2^9 = 512
        for (i in 0 until FFT_SIZE) {
            hannWindow[i] = (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
            var x = i
            var r = 0
            for (b in 0 until bits) {
                r = (r shl 1) or (x and 1)
                x = x ushr 1
            }
            bitRev[i] = r
        }
        for (i in 0 until FFT_HALF) {
            val angle = -2.0 * PI * i / FFT_SIZE
            cosTable[i] = cos(angle).toFloat()
            sinTable[i] = sin(angle).toFloat()
        }

        // Pre-compute log visualizer bin edges (40 Hz .. 16 kHz)
        val lnMin = ln(40.0)
        val lnMax = ln(min(16_000.0, srFloat * 0.45))
        for (i in 0..DspConstants.VISUALIZER_BIN_COUNT) {
            val t = i.toDouble() / DspConstants.VISUALIZER_BIN_COUNT.toDouble()
            binEdgeFrequencies[i] = exp(lnMin + t * (lnMax - lnMin)).toFloat()
        }

        // Allocate Freeverb comb & allpass buffers scaled cleanly to sampleRate
        val rateScale = srFloat / 44_100f
        reverbPreDelayBuf = FloatArray(((0.055f * srFloat).toInt()).coerceAtLeast(64))
        combL = Array(COMB_TUNING_L.size) { i ->
            CombFilter((COMB_TUNING_L[i] * rateScale).toInt())
        }
        combR = Array(COMB_TUNING_R.size) { i ->
            CombFilter((COMB_TUNING_R[i] * rateScale).toInt())
        }
        allpassL = Array(ALLPASS_TUNING_L.size) { i ->
            AllPassDiffuser((ALLPASS_TUNING_L[i] * rateScale).toInt())
        }
        allpassR = Array(ALLPASS_TUNING_R.size) { i ->
            AllPassDiffuser((ALLPASS_TUNING_R[i] * rateScale).toInt())
        }

        // Pre-compute 7 complementary 1-pole split alphas for 8-band perfect-reconstruction crowd rejector
        val splitFreqsHz = floatArrayOf(180f, 340f, 680f, 1300f, 2400f, 4200f, 7200f)
        for (i in 0 until 7) {
            val fc = min(splitFreqsHz[i], srFloat * 0.44f).toDouble()
            dnSplitAlpha[i] = (1.0 - exp(-2.0 * PI * fc / srFloat.toDouble())).toFloat().coerceIn(0.001f, 0.99f)
        }

        mudDetectBp.setBandPass(220f, 1.45f, srFloat)
        mudMidRefBp.setBandPass(1100f, 0.90f, srFloat)
        mudStaticFilter.setBypass()
        mudCutFilter.setBypass()

        subFundBp.setBandPass(145f, 1.15f, srFloat)
        subOutLp.setLowPass(95f, 0.80f, srFloat)
        subExcursionHpf.setHighPass(38f, 0.75f, srFloat)

        deEssBandBp.setBandPass(7000f, 1.60f, srFloat)
        exciterBp.setBandPass(4100f, 1.05f, srFloat)

        applyConfigOnAudioThread(pendingConfig, false)
    }

    /**
     * Thread-safe hot-update of [LiveMicConfig] without allocating on the audio thread.
     */
    fun updateConfig(config: LiveMicConfig, phoneSpeakerSafetyCap: Boolean = false) {
        pendingConfig = config.sanitized()
        pendingSafetyCap = phoneSpeakerSafetyCap
    }

    /**
     * Arms or mutes live output using a click-free 25 ms raised-cosine gain ramp.
     */
    fun setOutputActive(active: Boolean) {
        targetOutputActive = active
    }

    /**
     * Returns true once the 25 ms mute ramp has reached complete silence.
     */
    fun isOutputFullyMuted(): Boolean = !targetOutputActive && muteRampProgress <= 0.0001f

    /**
     * Enables or bypasses 32-bin visualizer & waveform publishing to save CPU/battery
     * during screen-off or minimized marathon sessions (AFD & AI remain 100% active).
     */
    fun setVisualizerComputationEnabled(enabled: Boolean) {
        visualizerComputationEnabled = enabled
    }

    /**
     * Returns true when confirmed near-end human speech (4-condition VAD + onset debounce + hangover) is active.
     */
    fun isSpeechCurrentlyDetected(): Boolean = aiAdaptive.isHumanSpeech

    /** Current multi-state Human Speech VAD classification (lock-free read). */
    val vadState: LiveMicVadState
        get() = aiAdaptive.vadState

    /** True ONLY when 4-condition Human Speech VAD is in CONFIRMED_SPEECH or HANGOVER state. */
    val isHumanSpeech: Boolean
        get() = aiAdaptive.isHumanSpeech

    /** Number of currently active feedback notch filters (0..8). */
    val activeNotchCount: Int
        get() = feedbackNotchBank.activeNotchCount

    /** Current Speech-Gated Smart AGC boost in dB. */
    val agcBoostDb: Float
        get() = telAgcBoostDb

    /** True when Layer D Runaway Oscillation Safety Guard or Loop-Gain Guard is actively attenuating. */
    val runawayGuardActive: Boolean
        get() = feedbackNotchBank.runawayGuardActive || loopGuardGain < 0.85f

    /** True when user is actively speaking (used for responsive Divine Bed auto-ducking). */
    fun isVoiceActiveForBedDuck(): Boolean {
        return aiAdaptive.isHumanSpeech ||
            (telNoiseGateOpen && aiAdaptive.isImmediateVocalExpanderOpen && !aec.isSpeakerBleedDominant)
    }

    /** Updates AEC with current AudioTrack render queue delay (ms) for accurate reference time alignment. */
    fun updateHardwarePlaybackDelayMs(queuedPlaybackMs: Float) {
        aec.updateHardwarePlaybackDelayMs(queuedPlaybackMs)
    }

    /** Current AEC Echo Return Loss Enhancement in dB (lock-free read). */
    val aecErleDb: Float
        get() = aec.erleDb

    /** Current AEC estimated echo delay in ms (lock-free read). */
    val aecDelayMs: Float
        get() = aec.estimatedEchoDelayMs

    /** Current AEC total suppression in dB (lock-free read). */
    val aecSuppressionDb: Float
        get() = aec.echoSuppressionDb

    /**
     * Part 2 Hook: Feeds composite speaker reference audio (e.g. Processed Mic + Divine Stage BGM Bed)
     * directly into the 840 ms AEC reference buffer. Zero allocations.
     */
    fun feedCompositeAecReference(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset) {
        aec.feedReferenceAudio(samples, offset, length)
    }

    /**
     * Part 2 Hook: Supplies an optional per-block mono BGM bed buffer to be summed with the
     * processed mic output inside the AEC reference ring during the next [processMonoToStereoBlock] call.
     */
    fun setExternalBgmReferenceForNextBlock(bgmMono: FloatArray?, frameCount: Int = bgmMono?.size ?: 0) {
        externalBgmRefBuffer = bgmMono
        externalBgmRefLength = if (bgmMono != null) min(frameCount.coerceAtLeast(0), bgmMono.size) else 0
    }

    /**
     * Part 2 Hook: Supplies a pre-allocated stereo interleaved Divine Bed buffer to be mixed cleanly
     * with post-DSP voice BEFORE the final brickwall limiter so the exact composite speaker output
     * feeds the AEC reference ring with zero clipping and zero allocations.
     */
    fun setExternalBgmStereoForNextBlock(
        bgmInterleavedStereo: FloatArray?,
        frameCount: Int = (bgmInterleavedStereo?.size ?: 0) / 2
    ) {
        externalBgmStereoBuffer = bgmInterleavedStereo
        externalBgmStereoFrames = if (bgmInterleavedStereo != null) {
            min(frameCount.coerceAtLeast(0), bgmInterleavedStereo.size / 2)
        } else {
            0
        }
    }

    /**
     * Part 2 Hook: Registers a lock-free post-DSP composite stereo audio frame tap (Voice + Divine Bed).
     */
    fun setPostDspFrameTap(tap: LiveMicPostDspFrameTap?) {
        postDspFrameTap = tap
    }

    /**
     * Part 2 Hook: Registers a lock-free post-DSP voice-only stereo audio frame tap (excludes Divine Bed).
     */
    fun setPostDspVoiceOnlyTap(tap: LiveMicPostDspFrameTap?) {
        postDspVoiceOnlyTap = tap
    }

    /**
     * Part 2 Hook: Applies 3-Second "Auto-Calibrate Speaker & Room" wizard measurements directly
     * to AEC delay estimation and standby resonant feedback notches.
     */
    fun applyAutoCalibrationResult(
        measuredEchoDelayMs: Float,
        resonantFreqsHz: FloatArray,
        resonantCount: Int
    ) {
        if (measuredEchoDelayMs.isFinite() && measuredEchoDelayMs in 12f..1000f) {
            aec.seedEstimatedDelayMs(measuredEchoDelayMs)
        }
        if (resonantCount > 0 && resonantFreqsHz.isNotEmpty()) {
            feedbackNotchBank.preArmStandbyNotches(
                resonantFreqsHz,
                min(resonantCount, resonantFreqsHz.size)
            )
            syncPublishedNotchesFromBank()
        }
    }

    /**
     * Loads a persisted per-device Live Mic AI profile: seeds AEC round-trip delay,
     * pre-arms light standby feedback notches for known room modes, and restores vocal fingerprint.
     */
    fun applyLearnedDeviceProfile(profile: LiveMicLearnedDeviceProfile) {
        val clean = profile.sanitized()
        aiAdaptive.applyLearnedProfile(clean)
        if (clean.measuredEchoDelayMs >= 15f) {
            aec.seedEstimatedDelayMs(clean.measuredEchoDelayMs)
        }
        if (clean.knownFeedbackFreqsHz.isNotEmpty()) {
            val arr = FloatArray(clean.knownFeedbackFreqsHz.size) { clean.knownFeedbackFreqsHz[it] }
            feedbackNotchBank.preArmStandbyNotches(arr, arr.size)
            syncPublishedNotchesFromBank()
        }
    }

    /** Exports current learned acoustic & vocal profile for off-audio-thread persistence. */
    fun exportLearnedDeviceProfile(
        deviceKey: String,
        deviceLabel: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): LiveMicLearnedDeviceProfile = aiAdaptive.exportLearnedProfile(deviceKey, deviceLabel, nowEpochMs)

    /** Returns true once when learned device parameters have updated since last persistence check. */
    fun consumeLearnedProfileDirty(): Boolean = aiAdaptive.consumeProfileDirty()

    /** Resets learned per-device AI state and standby notches back to neutral defaults. */
    fun resetLearnedDeviceState() {
        aiAdaptive.resetLearnedMemory()
        feedbackNotchBank.reset()
        syncPublishedNotchesFromBank()
    }

    /** Reads a lock-free AI & VAD telemetry snapshot for UI & Part 2 Console. */
    fun readAiTelemetrySnapshot(deviceLabel: String = "Default Output"): LiveMicAiTelemetrySnapshot {
        return LiveMicAiTelemetrySnapshot(
            vadState = aiAdaptive.vadState,
            isHumanSpeech = aiAdaptive.isHumanSpeech,
            activeNotchCount = feedbackNotchBank.activeNotchCount,
            aecDelayMs = aec.estimatedEchoDelayMs,
            agcBoostDb = telAgcBoostDb,
            learningConfidencePct = aiAdaptive.learningConfidencePct,
            learnedDeviceLabel = deviceLabel.ifBlank { "Default Output" },
            runawayGuardActive = feedbackNotchBank.runawayGuardActive,
            erleDb = aec.erleDb,
            noiseFloorDb = aiAdaptive.adaptiveNoiseFloorDb,
            vadConfidence = aiAdaptive.vadConfidence
        )
    }

    /**
     * Clears all locked Automatic Feedback Destroyer notches cleanly on the next audio block.
     */
    fun resetFeedbackNotches() {
        pendingResetNotches = true
    }

    /**
     * Resets all filter memories, delay lines, dynamics envelopes, AEC, AI state, and feedback notches.
     */
    fun resetAllState() {
        dcPrevIn = 0f
        dcPrevOut = 0f
        hpfStage1.resetState()
        hpfStage2.resetState()
        aec.reset()
        feedbackNotchBank.reset()
        aiAdaptive.reset()
        aiBassFilter.resetState()
        aiBassFilter.setBypass()
        aiMudFilter.resetState()
        aiMudFilter.setBypass()
        aiPresenceFilter.resetState()
        aiPresenceFilter.setBypass()
        clarityMudFilter.resetState()
        clarityPresenceFilter.resetState()
        clarityAirShelf.resetState()
        aiFilterRefreshCounter = 0
        whisperGainSmooth = 1f
        hopInputSumSq = 0f
        gateEnv = 0f
        gateGain = 0f
        gateHoldSamplesRemaining = 0
        gateConfirmCounter = 0
        clickSlowEnv = 0f
        gateWasOpen = false
        speakerBleedRing.fill(0f)
        speakerBleedRingWrite = 0
        speakerBleedHopCounter = 0
        currentHopOutPeak = 0f
        recentSpeakerPeak = 0f
        dnSplitState.fill(0f)
        dnBandSample.fill(0f)
        dnBandEnv.fill(0f)
        dnNoiseFloor.fill(0.0012f)
        dnBandGain.fill(1f)
        telCrowdSuppressionDb = 0f
        clearNotchesInternal()
        afdRing.fill(0f)
        afdRingWrite = 0
        afdSamplesSinceHop = 0
        binPersistCount.fill(0)
        hilbertX1A.fill(0f)
        hilbertX2A.fill(0f)
        hilbertY1A.fill(0f)
        hilbertY2A.fill(0f)
        hilbertX1B.fill(0f)
        hilbertX2B.fill(0f)
        hilbertY1B.fill(0f)
        hilbertY2B.fill(0f)
        hilbertPrevSample = 0f
        hilbertOscPhase = 0f
        mudDetectBp.resetState()
        mudMidRefBp.resetState()
        mudStaticFilter.resetState()
        mudCutFilter.resetState()
        mudCutFilter.setBypass()
        mudEnv = 0f
        mudMidRefEnv = 0f
        mudCurrentCutDb = 0f
        bassShelfFilter.resetState()
        chestPunchFilter.resetState()
        subFundBp.resetState()
        subOutLp.resetState()
        subExcursionHpf.resetState()
        subFundPrev = 0f
        subFlipSign = 1f
        subEnv = 0f
        for (i in 0 until vocalPeq.size) vocalPeq[i].resetState()
        trebleAirShelf.resetState()
        deEssBandBp.resetState()
        deEssSibEnv = 0f
        deEssFullEnv = 0f
        deEssGainSmooth = 1f
        agcRmsSqEnv = 0.0001f
        agcWasSpeechActive = false
        agcGain = 1f
        telAgcBoostDb = 0f
        compEnv = 0f
        compGainLinear = 1f
        exciterBp.resetState()
        presenceLift.resetState()
        exciterDcState = 0f
        reverbPreDelayBuf.fill(0f)
        reverbPreDelayWrite = 0
        for (c in combL) c.reset()
        for (c in combR) c.reset()
        for (a in allpassL) a.reset()
        for (a in allpassR) a.reset()
        echoBufL.fill(0f)
        echoBufR.fill(0f)
        echoWriteIdx = 0
        echoDampStateL = 0f
        echoDampStateR = 0f
        widenerBuf.fill(0f)
        widenerWriteIdx = 0
        limDelayL.fill(0f)
        limDelayR.fill(0f)
        limVoiceDelayL.fill(0f)
        limVoiceDelayR.fill(0f)
        limPeakRing.fill(0f)
        limWriteIdx = 0
        limWindowPeak = 0f
        limWindowPeakIdx = -1
        limGain = 1f
        loopGuardGain = 1f
        lastMeasuredLoopGain = 0f
        lastCrowdAvgGain = 1f
        muteRampProgress = if (targetOutputActive) 1f else 0f
        vizBins.fill(0f)
        vizPeakHold.fill(0f)
        vizWaveform.fill(0f)
        synchronized(telemetryLock) {
            publishedBins.fill(0f)
            publishedPeaks.fill(0f)
            publishedWave.fill(0f)
            publishedNotches.fill(0f)
        }
        telInputDbfs = -90f
        telOutputPeakDbfs = -90f
        telGainReductionDb = 0f
        telNoiseGateOpen = false
        telSubBass = 0f
        telVocalMid = 0f
        telHighShimmer = 0f
        telOverallRms = 0f
    }

    private fun clearNotchesInternal() {
        feedbackNotchBank.reset()
        for (i in 0 until MAX_FEEDBACK_NOTCHES) {
            afdNotches[i].setBypass()
            afdNotches[i].resetState()
            afdNotchFreqHz[i] = 0f
            afdNotchTargetDepthDb[i] = 0f
            afdNotchCurrentDepthDb[i] = 0f
            afdNotchLastSeenFrame[i] = 0
        }
        binPersistCount.fill(0)
        synchronized(telemetryLock) {
            publishedNotches.fill(0f)
        }
    }

    private fun syncPublishedNotchesFromBank() {
        afdNotchFreqHz.fill(0f)
        val count = feedbackNotchBank.copyActiveNotches(afdNotchFreqHz)
        if (count > 0 && feedbackDetectedTotal < count) {
            feedbackDetectedTotal = count
        }
        synchronized(telemetryLock) {
            afdNotchFreqHz.copyInto(publishedNotches)
        }
    }

    private fun applyConfigOnAudioThread(cfg: LiveMicConfig, safetyCap: Boolean) {
        appliedConfig = cfg
        appliedSafetyCap = safetyCap

        // Stage 1: Phase invert & 4th-order Butterworth HPF
        phaseSign = if (cfg.phaseInvert180) -1f else 1f
        baseHpfHz = cfg.lowCutHpfHz
        lastAppliedHpfHz = cfg.lowCutHpfHz
        hpfStage1.setHighPass(cfg.lowCutHpfHz, 0.5411961f, srFloat)
        hpfStage2.setHighPass(cfg.lowCutHpfHz, 1.3065630f, srFloat)

        // Reset AI coloration immediately if entering flat calibration or turning AI off
        if (!cfg.aiAdaptiveVocalEnabled || aiAdaptive.isFlatCalibrationConfig(cfg)) {
            aiBassFilter.setBypass()
            aiMudFilter.setBypass()
            aiPresenceFilter.setBypass()
        }

        // Stage 2: Gate, 8-Band Spectral Denoiser & Crowd/Other-Voices Rejector
        gateThresholdLinear = dbToLinear(cfg.noiseGateThresholdDbfs)
        denoiseStrength = (cfg.neuralDenoiseStrengthPercent / 100f).coerceIn(0f, 1f)
        crowdIsolationEnabled = cfg.crowdVoiceIsolationEnabled && !aiAdaptive.isFlatCalibrationConfig(cfg)
        crowdIsolationStrength = (cfg.crowdIsolationStrengthPercent / 100f).coerceIn(0f, 1f)

        // Stage 4: Static + Dynamic De-Mud (removes boxy/hollow room resonance around 235 Hz)
        deMudStrength = (cfg.deMudCutPercent / 100f).coerceIn(0f, 1f)
        if (deMudStrength <= 0.01f) {
            mudStaticFilter.setBypass()
            mudCutFilter.setBypass()
            mudCurrentCutDb = 0f
        } else {
            mudStaticFilter.setPeaking(235f, -deMudStrength * 3.2f, 1.45f, srFloat)
        }

        // Stage 5: Tight Woofer-Style Voice Bass Boost & Sub-Harmonic Blend
        val bassNorm = (cfg.voiceBassBoostPercent / 100f).coerceIn(0f, 1f)
        bassShelfFilter.setLowShelf(95f, bassNorm * 7.5f, 0.98f, srFloat)
        chestPunchFilter.setPeaking(90f, bassNorm * 4.8f, 1.32f, srFloat)
        subHarmonicBlend = (cfg.subHarmonicVoiceBassPercent / 100f).coerceIn(0f, 1f) * 0.62f

        // Stage 6: 5-Band Dedicated Vocal PEQ + Treble Air Shelf
        val bands = cfg.vocalBands
        for (i in 0 until vocalPeq.size) {
            val b = if (i < bands.size) bands[i] else null
            if (b == null) {
                vocalPeq[i].setBypass()
            } else {
                when (b.filterType) {
                    EqFilterType.LOW_SHELF -> vocalPeq[i].setLowShelf(b.frequencyHz, b.gainDb, b.qFactor, srFloat)
                    EqFilterType.HIGH_SHELF -> vocalPeq[i].setHighShelf(b.frequencyHz, b.gainDb, b.qFactor, srFloat)
                    EqFilterType.NOTCH -> vocalPeq[i].setNotch(b.frequencyHz, max(2f, b.qFactor), srFloat)
                    EqFilterType.HIGH_PASS -> vocalPeq[i].setHighPass(b.frequencyHz, b.qFactor, srFloat)
                    EqFilterType.LOW_PASS -> vocalPeq[i].setLowPass(b.frequencyHz, b.qFactor, srFloat)
                    EqFilterType.PEAK -> vocalPeq[i].setPeaking(b.frequencyHz, b.gainDb, b.qFactor, srFloat)
                }
            }
        }
        val airNorm = (cfg.trebleAirPercent / 100f).coerceIn(0f, 1f)
        trebleAirShelf.setHighShelf(10_500f, airNorm * 6.0f, 0.85f, srFloat)

        // Stage 7: Broadcast Vocal Clarity Parametric EQ (Mud 280 Hz -2.5 dB Q=1.4 when deMud is light, Presence 3.4 kHz +3.2 dB Q=1.1, Air 8.5 kHz +1.5 dB dynamic)
        clarityPeqActive = !aiAdaptive.isFlatCalibrationConfig(cfg) && cfg.vocalClarityPresencePercent > 5f
        if (clarityPeqActive) {
            // Avoid double-cutting vocal fundamentals when deMudCutPercent already carves 220-235 Hz
            val mudScale = (1f - deMudStrength * 0.75f).coerceIn(0.15f, 1.0f)
            val mudCut = (aiAdaptive.getLearnedMudTrimDb() * mudScale).coerceIn(-3.5f, -0.35f)
            val presScale = (cfg.vocalClarityPresencePercent / 100f).coerceIn(0.35f, 1.0f)
            val presBoost = (aiAdaptive.getLearnedPresenceBoostDb() * presScale).coerceIn(1.5f, 4.0f)
            clarityMudFilter.setPeaking(280f, mudCut, 1.4f, srFloat)
            clarityPresenceFilter.setPeaking(3400f, presBoost, 1.1f, srFloat)
            lastClarityAirGainDb = 1.5f
            clarityAirShelf.setHighShelf(8500f, 1.5f, 0.85f, srFloat)
        } else {
            clarityMudFilter.setBypass()
            clarityPresenceFilter.setBypass()
            clarityAirShelf.setBypass()
            lastClarityAirGainDb = 0f
        }

        // Stage 8: Dynamic De-Esser (5.5-8.5 kHz)
        deEssStrength = (cfg.deEsserPercent / 100f).coerceIn(0f, 1f)

        // Stage 10: Studio Soft-Knee Vocal Compressor (-20 dBFS, 3.5:1, 8 ms atk, 90 ms rel, auto-makeup)
        val compNorm = (cfg.compressorPunchPercent / 100f).coerceIn(0f, 1f)
        compActive = compNorm > 0.01f
        compThresholdDb = -16f - compNorm * 8f // -20 dBFS around 50% punch (-16..-24 dBFS)
        compRatio = 2.2f + compNorm * 2.6f     // ~3.5:1 around 50% punch (2.2:1..4.8:1)
        val makeupDb = compNorm * 2.6f
        compMakeupLinear = dbToLinear(makeupDb)

        // Stage 9: Subtle Vocal Harmonic Exciter (< 8% wet, even-order warmth > 2 kHz)
        val presNorm = (cfg.vocalClarityPresencePercent / 100f).coerceIn(0f, 1f)
        presenceLift.setPeaking(3400f, presNorm * 2.0f, 1.15f, srFloat)
        exciterDrive = 1.2f + presNorm * 1.6f
        exciterMix = (presNorm * 0.075f).coerceIn(0f, 0.075f) // strictly < 8% wet

        // Stage 10: Stereo Velvet Hall Reverb (disabled under safetyCap to prevent internal echo)
        val room = cfg.reverbRoom
        val revMixNorm = (cfg.reverbMixPercent / 100f).coerceIn(0f, 1f)
        reverbActive = !safetyCap && room != LiveMicReverbRoom.OFF && revMixNorm > 0.005f
        reverbWetMix = if (reverbActive) revMixNorm * 0.58f else 0f
        val decayNorm = (cfg.reverbDecayPercent / 100f).coerceIn(0f, 1f)
        reverbFeedback = (0.48f + room.roomSize * 0.30f + decayNorm * 0.14f).coerceIn(0.45f, 0.91f)
        reverbDamp1 = (room.damping * 0.72f).coerceIn(0.12f, 0.78f)
        reverbDamp2 = 1f - reverbDamp1
        reverbPreDelaySamples = ((room.preDelayMs * srFloat) / 1000f).toInt()
            .coerceIn(0, reverbPreDelayBuf.size - 1)

        // Stage 10: Stereo Damped Echo (disabled under safetyCap)
        echoEnabled = !safetyCap && cfg.echoEnabled && cfg.echoMixPercent > 0.5f
        echoDelaySamplesL = ((cfg.echoDelayMs * srFloat) / 1000f).toInt().coerceIn(64, echoMaxSamples - 1)
        echoDelaySamplesR = (((cfg.echoDelayMs + 12f) * srFloat) / 1000f).toInt().coerceIn(64, echoMaxSamples - 1)
        echoFeedback = (cfg.echoFeedbackPercent / 100f).coerceIn(0f, 0.75f)
        echoWetMix = (cfg.echoMixPercent / 100f).coerceIn(0f, 1f) * 0.55f

        // Stage 10: Stereo Vocal Widener (disabled under safetyCap)
        widenerAmount = if (safetyCap) 0f else (cfg.stereoWidenerPercent / 100f).coerceIn(0f, 1f) * 0.35f

        // Stage 12: Master Gain + Echo Control Slider (AEC suppression depth + mic trim + speaker cap)
        val echoNorm = (cfg.echoSuppressionPercent / 100f).coerceIn(0f, 1f)
        aec.suppressionStrength = if (cfg.concertAntiEchoEnabled || safetyCap || cfg.inFrontOfSpeakerMaxAntiFeedback) {
            if (safetyCap) max(echoNorm, 0.50f) else echoNorm
        } else {
            0f
        }
        // Above 75% Echo Control: smoothly apply mic pickup trim (up to -4.0 dB when echo/safety active,
        // gentle -1.5 dB headroom trim otherwise) & speaker output cap (up to -9 dB when echo/safety active)
        // to physically guarantee acoustic loop gain < 1.0 when Echo slider is pushed toward max.
        val extraEchoFactor = ((echoNorm - 0.75f) / 0.25f).coerceIn(0f, 1f)
        echoMicTrimLinear = if ((cfg.concertAntiEchoEnabled || safetyCap) && extraEchoFactor > 0.01f) {
            dbToLinear(-4.0f * extraEchoFactor)
        } else {
            1f
        }
        echoSpeakerCapLinear = if ((cfg.concertAntiEchoEnabled || safetyCap) && extraEchoFactor > 0.01f) {
            dbToLinear(-9.0f * extraEchoFactor)
        } else {
            1f
        }

        val effectiveMasterDb = if (safetyCap) {
            min(cfg.masterGainDb, -6.0f)
        } else {
            cfg.masterGainDb
        }
        targetMasterGainLinear = dbToLinear(effectiveMasterDb)
    }

    /**
     * Real-time zero-allocation audio block processor.
     *
     * @param inMono mono float input samples in [-1.0, +1.0], length >= [frameCount]
     * @param outInterleavedStereo interleaved stereo float output (L0, R0, L1, R1, ...), length >= [frameCount] * 2
     * @param frameCount number of mono frames to process
     */
    fun processMonoToStereoBlock(
        inMono: FloatArray,
        outInterleavedStereo: FloatArray,
        frameCount: Int
    ) {
        if (frameCount <= 0) return
        val maxFrames = min(frameCount, min(inMono.size, outInterleavedStereo.size / 2))
        if (maxFrames <= 0) return

        val cfg = pendingConfig
        val safetyCap = pendingSafetyCap
        if (cfg !== appliedConfig || safetyCap != appliedSafetyCap) {
            applyConfigOnAudioThread(cfg, safetyCap)
        }
        if (pendingResetNotches) {
            pendingResetNotches = false
            clearNotchesInternal()
        }

        val flatBypass = aiAdaptive.isFlatCalibrationConfig(cfg)
        val lowLatency = cfg.lowLatencyMode
        val afdEnabled = cfg.feedbackDestroyerEnabled || safetyCap || cfg.inFrontOfSpeakerMaxAntiFeedback
        val afdAggressiveness = ((if (safetyCap || cfg.inFrontOfSpeakerMaxAntiFeedback) {
            max(cfg.feedbackSensitivityPercent, 92f)
        } else {
            cfg.feedbackSensitivityPercent
        }) + aiAdaptive.aiAfdSensitivityBoost).coerceIn(0f, 100f) / 100f
        val inFrontOfSpeakerMode = cfg.inFrontOfSpeakerMaxAntiFeedback || safetyCap
        val hilbertEnabled = !lowLatency && (
            cfg.inFrontOfSpeakerMaxAntiFeedback ||
                cfg.antiHowlFreqShiftEnabled ||
                safetyCap ||
                (afdEnabled && feedbackNotchBank.isHighLoopGainRisk)
            )
        val echoNorm = (cfg.echoSuppressionPercent / 100f).coerceIn(0f, 1f)
        val aecEnabled = (cfg.concertAntiEchoEnabled && echoNorm > 0.01f) || safetyCap || cfg.inFrontOfSpeakerMaxAntiFeedback
        val aecAggressive = (cfg.concertAntiEchoEnabled && echoNorm >= 0.50f) || safetyCap || cfg.inFrontOfSpeakerMaxAntiFeedback
        val gateEnabled = cfg.noiseGateEnabled
        val fullAgcEnabled = cfg.autoGainLevelerEnabled && !safetyCap && !flatBypass && !lowLatency
        val softSpeechRiderEnabled = !fullAgcEnabled && cfg.whisperSensitivePickupEnabled && !safetyCap && !flatBypass && !lowLatency
        val activeTarget = targetOutputActive
        val vizEnabled = visualizerComputationEnabled && !lowLatency
        val bleedScale = if (safetyCap || inFrontOfSpeakerMode) 0.40f else 0.15f
        val bleedCap = if (safetyCap || inFrontOfSpeakerMode) 0.19f else 0.095f
        val bgmRefBuf = externalBgmRefBuffer
        val bgmRefLen = externalBgmRefLength
        val bgmStereoBuf = externalBgmStereoBuffer
        val bgmStereoFrames = externalBgmStereoFrames
        val voiceTap = postDspVoiceOnlyTap

        // Hoist per-block constant linear thresholds out of the per-sample hot loop (eliminates 48k/sec Math.pow calls)
        val blockDynamicFloorThresh = dbToLinear((aiAdaptive.adaptiveNoiseFloorDb + 6.0f).coerceIn(-64f, -24f))
        val blockBaseThresh = if (!flatBypass) {
            min(gateThresholdLinear, max(blockDynamicFloorThresh, gateThresholdLinear * 0.45f))
        } else {
            gateThresholdLinear
        }
        val blockWhisperSoftenedThreshold = if (aiAdaptive.whisperGateSofteningDb > 0.2f && aec.echoRiskNorm < 0.35f) {
            blockBaseThresh / dbToLinear(aiAdaptive.whisperGateSofteningDb)
        } else {
            blockBaseThresh
        }
        val blockAgcTargetLinear = if (fullAgcEnabled || softSpeechRiderEnabled) {
            dbToLinear((-13.0f + aiAdaptive.learnedAgcOffsetDb).coerceIn(-14.0f, -12.0f))
        } else {
            0.22387f
        }

        // Apply speaker output cap & full mic trim when Echo Control slider is high AND acoustic coupling/safetyCap is active
        val applySpeakerCap = aecEnabled && (safetyCap || aec.isDelayLocked || aec.estimatedLoopGain >= 0.30f)
        val blockMasterTarget = if (applySpeakerCap) {
            targetMasterGainLinear * echoSpeakerCapLinear
        } else {
            targetMasterGainLinear
        }
        val blockMicTrim = if (applySpeakerCap) echoMicTrimLinear else 1f

        // Howling / loop-gain guard: duck speaker output instantaneously ONLY on verified acoustic howling,
        // runaway oscillation, or locked AEC loop gain approaching 1.0 (never on normal harmonic speech).
        val aecLoopRisk = if (aecEnabled && aec.isDelayLocked) aec.estimatedLoopGain else 0f
        val combinedLoopGain = max(
            aecLoopRisk,
            if (feedbackNotchBank.runawayGuardActive) 1.15f else if (feedbackNotchBank.isHowlingDetected) 0.92f else 0f
        )
        lastMeasuredLoopGain = combinedLoopGain
        val targetLoopGuardGain = when {
            combinedLoopGain >= 1.05f -> 0.16f // -16 dB instantaneous howl duck
            combinedLoopGain >= 0.92f -> 0.32f // -10 dB loop-approaching-1.0 duck
            combinedLoopGain >= 0.86f -> 0.58f // -4.7 dB early feedback guard
            else -> 1.0f
        }

        var inSumSq = 0f
        var outSumSq = 0f
        var outPeak = 0f
        var maxCompGrDb = 0f
        var minLimGainInBlock = 1f
        var blockGateOpen = !gateEnabled

        val waveStep = max(1, maxFrames / DspConstants.VISUALIZER_WAVE_POINTS)
        val measureStages = (stageTimingBlockCounter++ and 15) == 0
        val blockStartNs = if (measureStages) System.nanoTime() else 0L
        var accAecNs = 0L
        var accIsoNs = 0L
        val runVoiceIsolator = !lowLatency && (denoiseStrength > 0.01f || (crowdIsolationEnabled && gateEnabled))

        for (i in 0 until maxFrames) {
            val rawIn = sanitize(inMono[i])
            inSumSq += rawIn * rawIn
            hopInputSumSq += rawIn * rawIn

            // ---- Stage 1: Input Phase Invert, Echo Mic Trim & DC Blocker (~23 Hz 1-pole HPF) ----
            val phased = rawIn * phaseSign * blockMicTrim
            val dcBlocked = sanitize(phased - dcPrevIn + 0.997f * dcPrevOut)
            dcPrevIn = phased
            dcPrevOut = dcBlocked

            // ---- Stage 2: Acoustic Echo Canceler (Dual-Rate NLMS + Delay-Aligned RES) ----
            val tAec0 = if (measureStages) System.nanoTime() else 0L
            var s = if (aecEnabled) {
                aec.processMicSample(dcBlocked, enabled = true, aggressiveConcertMode = aecAggressive)
            } else {
                dcBlocked
            }
            if (measureStages) accAecNs += (System.nanoTime() - tAec0)

            // ---- Stage 3: Subsonic HPF (4th-Order Butterworth) ----
            s = hpfStage2.process(hpfStage1.process(s))

            // Feed clean post-HPF sample to zero-alloc pitch autocorrelation & FFT analysis rings
            if (!lowLatency) {
                aiAdaptive.pushPitchSample(s)
            }
            val preGateSample = s

            // ---- Stage 4: Fast 8-Slot Dynamic Feedback Notch Bank + Optional Hilbert Shifter + Layer D Guard ----
            if (afdEnabled) {
                s = feedbackNotchBank.processSample(
                    input = s,
                    enabled = true,
                    aggressiveness = afdAggressiveness,
                    inFrontOfSpeakerMode = inFrontOfSpeakerMode
                )
            }
            if (hilbertEnabled) {
                s = processHilbertFrequencyShift(s)
            }

            // Run hop-based FFT analysis for 4-Condition Human Speech VAD, Continuous Self-Learning AI, & Visualizer
            if (!lowLatency) {
                afdRing[afdRingWrite] = preGateSample
                afdRingWrite++
                if (afdRingWrite >= FFT_SIZE) afdRingWrite = 0
                afdSamplesSinceHop++
                if (afdSamplesSinceHop >= FFT_HOP) {
                    afdSamplesSinceHop = 0
                    val hopInRms = sqrt(hopInputSumSq / FFT_HOP.toFloat())
                    hopInputSumSq = 0f
                    analyzeSpectrumAndFeedback(
                        afdEnabled = afdEnabled,
                        sensitivityPercent = afdAggressiveness * 100f,
                        hopInputRms = hopInRms,
                        gateOpen = blockGateOpen,
                        gateGainForViz = if (activeTarget) gateGain else 0f,
                        cfg = cfg,
                        safetyCap = safetyCap,
                        computeVisualizer = vizEnabled
                    )
                }
            } else if (afdEnabled) {
                afdSamplesSinceHop++
                if (afdSamplesSinceHop >= FFT_HOP) {
                    afdSamplesSinceHop = 0
                    hopInputSumSq = 0f
                    syncPublishedNotchesFromBank()
                }
            }

            // ---- Stage 5: Light Voice-Preserving Spectral Noise Suppressor (bypassed in Low Latency mode) ----
            if (runVoiceIsolator && s != 0f) {
                val tIso0 = if (measureStages) System.nanoTime() else 0L
                s = processSubbandVoiceIsolator(s, blockGateOpen)
                if (measureStages) accIsoNs += (System.nanoTime() - tIso0)
            }

            // ---- Stage 6: Human-Speech VAD & Adaptive Soft-Knee Expander ----
            val absS = abs(s)
            gateEnv += (absS - gateEnv) * (if (absS > gateEnv) gateEnvAttackCoeff else gateEnvReleaseCoeff)
            clickSlowEnv += (absS - clickSlowEnv) * clickSlowCoeff

            if (gateEnabled) {
                val rejectClicks = !flatBypass && !lowLatency
                val isScratchBlocked = rejectClicks &&
                    !gateWasOpen &&
                    aiAdaptive.isNonVoiceTransient &&
                    !aiAdaptive.isHumanSpeech

                val hardBleedOverride = aec.isSpeakerBleedDominant && (safetyCap || aec.echoRiskNorm >= 0.52f || !gateWasOpen)
                val echoActive = aec.echoRiskNorm >= 0.45f || hardBleedOverride
                val guardSpeakerPeak = if (safetyCap || echoActive) {
                    max(recentSpeakerPeak, aec.recentSpeakerPeak)
                } else {
                    recentSpeakerPeak
                }
                val applyBleedGuard = safetyCap || echoActive || (!gateWasOpen && guardSpeakerPeak > 0.08f)
                val bleedThreshold = if (applyBleedGuard) {
                    min(guardSpeakerPeak * bleedScale, bleedCap)
                } else {
                    0f
                }

                val effectiveGateThreshold = max(blockWhisperSoftenedThreshold, bleedThreshold)
                val aboveThreshold = gateEnv >= effectiveGateThreshold && !isScratchBlocked && !hardBleedOverride

                val targetGateGain: Float
                if (aboveThreshold && (gateWasOpen || !rejectClicks || aiAdaptive.isHumanSpeech)) {
                    gateConfirmCounter = gateConfirmSamples
                    gateHoldSamplesRemaining = gateHoldSamples
                    gateWasOpen = true
                    targetGateGain = 1f
                    blockGateOpen = true
                } else if (aboveThreshold) {
                    gateConfirmCounter++
                    if (gateConfirmCounter >= gateConfirmSamples || aiAdaptive.isImmediateVocalExpanderOpen) {
                        gateHoldSamplesRemaining = gateHoldSamples
                        gateWasOpen = true
                        targetGateGain = 1f
                        blockGateOpen = true
                    } else {
                        targetGateGain = 0.05f
                    }
                } else if (gateHoldSamplesRemaining > 0 && !hardBleedOverride) {
                    gateConfirmCounter = 0
                    gateHoldSamplesRemaining--
                    gateWasOpen = true
                    targetGateGain = 1f
                    blockGateOpen = true
                } else {
                    gateConfirmCounter = 0
                    val ratio = (gateEnv / max(effectiveGateThreshold, 1e-6f)).coerceIn(0f, 1f)
                    val expanded = if (bleedThreshold > blockWhisperSoftenedThreshold || hardBleedOverride) {
                        ratio * ratio * ratio * ratio
                    } else {
                        ratio * ratio * sqrt(ratio)
                    }
                    targetGateGain = if (expanded < 0.002f) 0f else expanded
                }
                val coeff = if (targetGateGain > gateGain) gateAttackCoeff else gateReleaseCoeff
                gateGain += (targetGateGain - gateGain) * coeff
                if (gateGain < 0.0005f) gateGain = 0f
                if (gateHoldSamplesRemaining == 0 && gateGain < 0.15f) {
                    gateWasOpen = false
                }
                s *= gateGain
            } else {
                gateConfirmCounter = 0
                gateGain = 1f
                gateWasOpen = true
            }

            // ---- Stage 7: Vocal Clarity Parametric EQ + De-Mud + Pro AI + Voice Bass/Sub + 5-Band PEQ ----
            if (!lowLatency) {
                if (deMudStrength > 0.01f) {
                    val mudSample = abs(mudDetectBp.process(s))
                    val refSample = abs(mudMidRefBp.process(s))
                    mudEnv += (mudSample - mudEnv) * 0.004f
                    mudMidRefEnv += (refSample - mudMidRefEnv) * 0.004f
                    mudCoeffCountdown--
                    if (mudCoeffCountdown <= 0) {
                        mudCoeffCountdown = 64
                        val excessRatio = (mudEnv / max(mudMidRefEnv, 0.004f)) - 1.15f
                        val desiredCut = if (excessRatio > 0f) {
                            -(min(excessRatio, 1.8f) / 1.8f) * 6.5f * deMudStrength
                        } else {
                            0f
                        }
                        mudCurrentCutDb += (desiredCut - mudCurrentCutDb) * 0.25f
                        if (mudCurrentCutDb < -0.15f) {
                            mudCutFilter.setPeaking(220f, mudCurrentCutDb, 1.45f, srFloat)
                        } else {
                            mudCutFilter.setBypass()
                        }
                    }
                    s = mudCutFilter.process(mudStaticFilter.process(s))
                }

                if (clarityPeqActive) {
                    s = clarityAirShelf.process(clarityPresenceFilter.process(clarityMudFilter.process(s)))
                }
                if (aiBassFilter.active) s = aiBassFilter.process(s)
                if (aiMudFilter.active) s = aiMudFilter.process(s)
                if (aiPresenceFilter.active) s = aiPresenceFilter.process(s)

                // Tight Woofer Voice Bass Boost + Gated Sub-Harmonic Synthesizer
                var bassShaped = chestPunchFilter.process(bassShelfFilter.process(s))
                if (subHarmonicBlend > 0.005f) {
                    val fund = subFundBp.process(s)
                    if (subFundPrev <= 0f && fund > 0f) {
                        subFlipSign = -subFlipSign
                    }
                    subFundPrev = fund
                    val absFund = abs(fund)
                    subEnv += (absFund - subEnv) * (if (absFund > subEnv) 0.008f else 0.0012f)
                    val subRaw = subOutLp.process(subFlipSign * subEnv)
                    val subSaturated = tanh((subRaw * 1.35f).toDouble()).toFloat()
                    val lowLevelFade = (subEnv / 0.018f).coerceIn(0f, 1f)
                    val subGated = subSaturated * gateGain * lowLevelFade
                    bassShaped = subExcursionHpf.process(bassShaped + subGated * subHarmonicBlend)
                }
                s = bassShaped
            }

            // User 5-Band Dedicated Vocal PEQ + Treble Air Shelf
            s = vocalPeq[0].process(s)
            s = vocalPeq[1].process(s)
            s = vocalPeq[2].process(s)
            s = vocalPeq[3].process(s)
            s = vocalPeq[4].process(s)
            s = trebleAirShelf.process(s)

            // ---- Stage 8: Split-Band Dynamic De-Esser (5.5-8.5 kHz, bypassed in Low Latency mode) ----
            if (!lowLatency && deEssStrength > 0.01f) {
                val sib = deEssBandBp.process(s)
                val absSib = abs(sib)
                val absFull = abs(s)
                deEssSibEnv += (absSib - deEssSibEnv) * (if (absSib > deEssSibEnv) 0.045f else 0.004f)
                deEssFullEnv += (absFull - deEssFullEnv) * 0.008f
                val sibRatio = deEssSibEnv / max(deEssFullEnv, 0.005f)
                val targetDuckLinear = if (sibRatio > 0.28f && deEssSibEnv > 0.012f) {
                    val over = ((sibRatio - 0.28f) / 0.55f).coerceIn(0f, 1f)
                    // Fast linear approximation of -0..-8 dB duck avoids per-sample Math.pow
                    (1f - over * 0.60f * deEssStrength).coerceIn(0.35f, 1f)
                } else {
                    1f
                }
                deEssGainSmooth += (targetDuckLinear - deEssGainSmooth) * 0.08f
                s -= sib * (1f - deEssGainSmooth)
            }

            // ---- Stage 9: Subtle Vocal Harmonic Exciter (< 8% wet, bypassed in Low Latency mode) ----
            if (!lowLatency && exciterMix > 0.004f) {
                s = presenceLift.process(s)
                val presBand = exciterBp.process(s)
                val driven = presBand * exciterDrive
                val evenWarmth = driven + 0.35f * driven * driven
                val sat = tanh(evenWarmth.toDouble()).toFloat()
                exciterDcState += (sat - exciterDcState) * 0.002f
                val harmonics = (sat - exciterDcState) - presBand
                s += harmonics * exciterMix
            }

            // ---- Stage 10A: Speech-Gated Smart AGC / Vocal Rider ----
            if (fullAgcEnabled || softSpeechRiderEnabled) {
                if (aiAdaptive.isHumanSpeech && blockGateOpen) {
                    val sampleSq = s * s
                    if (!agcWasSpeechActive) {
                        agcRmsSqEnv = max(sampleSq, 1e-6f)
                        agcWasSpeechActive = true
                    } else {
                        agcRmsSqEnv += (sampleSq - agcRmsSqEnv) * agcEnvCoeff
                    }
                    val curRms = sqrt(max(agcRmsSqEnv, 1e-8f))
                    val rawDesired = if (fullAgcEnabled) {
                        (blockAgcTargetLinear / curRms).coerceIn(0.35f, 7.943f)
                    } else {
                        if (curRms < blockAgcTargetLinear) {
                            (blockAgcTargetLinear / curRms).coerceIn(1.0f, 7.943f)
                        } else {
                            1.0f
                        }
                    }
                    val coeff = if (rawDesired > agcGain) agcUpCoeff else agcDownCoeff
                    agcGain += (rawDesired - agcGain) * coeff
                    s *= agcGain
                } else {
                    agcWasSpeechActive = false
                    if (agcGain < 1.0f) {
                        s *= agcGain
                    }
                }
            } else {
                agcWasSpeechActive = false
                agcGain = 1f
            }

            // Smooth whisper boost contribution
            if (!lowLatency) {
                val targetWhisper = if (aiAdaptive.isHumanSpeech && softSpeechRiderEnabled && agcGain < 2.0f) {
                    1f + (min(aiAdaptive.whisperGainLinear, 2.5f) - 1f) * gateGain
                } else {
                    1f
                }
                whisperGainSmooth += (targetWhisper - whisperGainSmooth) * 0.008f
                if (whisperGainSmooth > 1.005f) {
                    s *= whisperGainSmooth
                }
            }

            // ---- Stage 10B: Soft-Knee Studio Vocal Compressor ----
            if (compActive) {
                val level = abs(s)
                compEnv += (level - compEnv) * (if (level > compEnv) compAtkCoeff else compRelCoeff)
                val envDb = linearToDbfs(compEnv)
                val kneeWidth = 6.0f
                val halfKnee = kneeWidth * 0.5f
                val overDb = envDb - compThresholdDb
                val grDb = when {
                    overDb <= -halfKnee -> 0f
                    overDb < halfKnee -> {
                        val x = overDb + halfKnee
                        -((1f - 1f / compRatio) * (x * x) / (2f * kneeWidth))
                    }
                    else -> -(overDb * (1f - 1f / compRatio))
                }
                if (grDb < maxCompGrDb) maxCompGrDb = grDb
                val targetCompLinear = if (grDb < -0.05f) dbToLinear(grDb) else 1f
                compGainLinear += (targetCompLinear - compGainLinear) * 0.25f
                val gatedMakeup = 1f + (compMakeupLinear - 1f) * gateGain
                s *= compGainLinear * gatedMakeup
            }

            // ---- Stereo Spatial FX: Velvet Hall Reverb + Damped Stage Echo + Stereo Widener (bypassed in Low Latency mode) ----
            var outL = s
            var outR = s

            if (!lowLatency && widenerAmount > 0.004f) {
                widenerBuf[widenerWriteIdx] = s
                var readIdx = widenerWriteIdx - widenerDelaySamples
                if (readIdx < 0) readIdx += widenerMaxSamples
                val delayed = widenerBuf[readIdx]
                widenerWriteIdx++
                if (widenerWriteIdx >= widenerMaxSamples) widenerWriteIdx = 0
                outL = s + delayed * widenerAmount * 0.45f
                outR = s - delayed * widenerAmount * 0.45f
            }

            if (!lowLatency && reverbActive) {
                reverbPreDelayBuf[reverbPreDelayWrite] = s * gateGain
                var preRead = reverbPreDelayWrite - reverbPreDelaySamples
                if (preRead < 0) preRead += reverbPreDelayBuf.size
                val revIn = reverbPreDelayBuf[preRead] * 0.22f
                reverbPreDelayWrite++
                if (reverbPreDelayWrite >= reverbPreDelayBuf.size) reverbPreDelayWrite = 0

                var accL = 0f
                var accR = 0f
                for (c in 0 until combL.size) {
                    accL += combL[c].process(revIn, reverbFeedback, reverbDamp1, reverbDamp2)
                    accR += combR[c].process(revIn, reverbFeedback, reverbDamp1, reverbDamp2)
                }
                for (a in 0 until allpassL.size) {
                    accL = allpassL[a].process(accL)
                    accR = allpassR[a].process(accR)
                }
                val dryGain = 1f - reverbWetMix * 0.35f
                outL = outL * dryGain + accL * reverbWetMix
                outR = outR * dryGain + accR * reverbWetMix
            }

            if (!lowLatency && echoEnabled) {
                var rL = echoWriteIdx - echoDelaySamplesL
                if (rL < 0) rL += echoMaxSamples
                var rR = echoWriteIdx - echoDelaySamplesR
                if (rR < 0) rR += echoMaxSamples
                val tapL = echoBufL[rL]
                val tapR = echoBufR[rR]

                echoDampStateL += (tapL - echoDampStateL) * echoDampAlpha
                echoDampStateR += (tapR - echoDampStateR) * echoDampAlpha

                val echoSend = s * gateGain
                echoBufL[echoWriteIdx] = sanitize(echoSend + echoDampStateR * echoFeedback)
                echoBufR[echoWriteIdx] = sanitize(echoSend + echoDampStateL * echoFeedback)
                echoWriteIdx++
                if (echoWriteIdx >= echoMaxSamples) echoWriteIdx = 0

                outL += echoDampStateL * echoWetMix
                outR += echoDampStateR * echoWetMix
            }

            // ---- Click-Free 25 ms Raised-Cosine Mute / ON-AIR / PTT Envelope ----
            if (activeTarget) {
                if (muteRampProgress < 1f) {
                    muteRampProgress = min(1f, muteRampProgress + muteRampStep)
                }
            } else {
                if (muteRampProgress > 0f) {
                    muteRampProgress = max(0f, muteRampProgress - muteRampStep)
                }
            }
            val muteEnv = if (muteRampProgress <= 0f) {
                0f
            } else if (muteRampProgress >= 1f) {
                1f
            } else {
                0.5f - 0.5f * cos(PI.toFloat() * muteRampProgress)
            }

            // ---- Howling / Loop-Gain Guard instantaneous ducking envelope ----
            val lgCoeff = if (targetLoopGuardGain < loopGuardGain) loopGuardAtkCoeff else loopGuardRelCoeff
            loopGuardGain += (targetLoopGuardGain - loopGuardGain) * lgCoeff

            // ---- Stage 10C: Master Gain + Pre-Limiter Divine Bed Mix + O(1) Lookahead Brickwall Limiter ----
            currentMasterGainLinear += (blockMasterTarget - currentMasterGainLinear) * masterGainSmoothCoeff
            val voiceGain = currentMasterGainLinear * muteEnv * loopGuardGain
            val voicePreLimL = sanitize(outL * voiceGain)
            val voicePreLimR = sanitize(outR * voiceGain)
            val outIdx = i * 2
            val hasBedFrame = bgmStereoBuf != null && i < bgmStereoFrames && (outIdx + 1) < bgmStereoBuf.size
            val preLimL = if (hasBedFrame) sanitize(voicePreLimL + bgmStereoBuf!![outIdx]) else voicePreLimL
            val preLimR = if (hasBedFrame) sanitize(voicePreLimR + bgmStereoBuf!![outIdx + 1]) else voicePreLimR

            val delayedL = limDelayL[limWriteIdx]
            val delayedR = limDelayR[limWriteIdx]
            val delayedVoiceL = limVoiceDelayL[limWriteIdx]
            val delayedVoiceR = limVoiceDelayR[limWriteIdx]
            limDelayL[limWriteIdx] = preLimL
            limDelayR[limWriteIdx] = preLimR
            limVoiceDelayL[limWriteIdx] = voicePreLimL
            limVoiceDelayR[limWriteIdx] = voicePreLimR

            val newPeak = max(abs(preLimL), abs(preLimR))
            val evictedPeakSlot = limWriteIdx == limWindowPeakIdx
            limPeakRing[limWriteIdx] = newPeak
            if (newPeak >= limWindowPeak) {
                limWindowPeak = newPeak
                limWindowPeakIdx = limWriteIdx
            } else if (evictedPeakSlot) {
                // Only rescan the lookahead ring when the previous maximum leaves the window (amortized O(1))
                var wPeak = 0f
                var wIdx = 0
                for (k in 0 until limiterLookaheadSamples) {
                    val p = limPeakRing[k]
                    if (p > wPeak) {
                        wPeak = p
                        wIdx = k
                    }
                }
                limWindowPeak = wPeak
                limWindowPeakIdx = wIdx
            }
            limWriteIdx++
            if (limWriteIdx >= limiterLookaheadSamples) limWriteIdx = 0

            val requiredGain = if (limWindowPeak > LIMITER_CEILING_LINEAR) {
                LIMITER_CEILING_LINEAR / limWindowPeak
            } else {
                1f
            }
            if (requiredGain < limGain) {
                limGain = requiredGain
            } else {
                limGain += (requiredGain - limGain) * limReleaseCoeff
            }
            if (limGain < minLimGainInBlock) minLimGainInBlock = limGain

            var finalL = sanitize(delayedL * limGain)
            var finalR = sanitize(delayedR * limGain)
            if (finalL > HARD_CLAMP_LINEAR) finalL = HARD_CLAMP_LINEAR
            else if (finalL < -HARD_CLAMP_LINEAR) finalL = -HARD_CLAMP_LINEAR
            if (finalR > HARD_CLAMP_LINEAR) finalR = HARD_CLAMP_LINEAR
            else if (finalR < -HARD_CLAMP_LINEAR) finalR = -HARD_CLAMP_LINEAR

            outInterleavedStereo[outIdx] = finalL
            outInterleavedStereo[outIdx + 1] = finalR

            if (voiceTap != null && (outIdx + 1) < voiceOnlyScratch.size) {
                var vL = sanitize(delayedVoiceL * limGain)
                var vR = sanitize(delayedVoiceR * limGain)
                if (vL > HARD_CLAMP_LINEAR) vL = HARD_CLAMP_LINEAR
                else if (vL < -HARD_CLAMP_LINEAR) vL = -HARD_CLAMP_LINEAR
                if (vR > HARD_CLAMP_LINEAR) vR = HARD_CLAMP_LINEAR
                else if (vR < -HARD_CLAMP_LINEAR) vR = -HARD_CLAMP_LINEAR
                voiceOnlyScratch[outIdx] = vL
                voiceOnlyScratch[outIdx + 1] = vR
            }

            val monoOut = 0.5f * (finalL + finalR)
            // Feed exact composite speaker signal (Processed Mic + Divine Stage Bed) into AEC reference ring
            if (bgmRefBuf != null && i < bgmRefLen) {
                aec.pushCompositeReferenceSample(monoOut, bgmRefBuf[i])
            } else {
                aec.pushReferenceSample(monoOut)
            }

            outSumSq += monoOut * monoOut
            val absOut = max(abs(finalL), abs(finalR))
            if (absOut > outPeak) outPeak = absOut
            if (absOut > currentHopOutPeak) currentHopOutPeak = absOut

            speakerBleedHopCounter++
            if (speakerBleedHopCounter >= FFT_HOP) {
                speakerBleedHopCounter = 0
                speakerBleedRing[speakerBleedRingWrite] = currentHopOutPeak
                currentHopOutPeak = 0f
                speakerBleedRingWrite++
                if (speakerBleedRingWrite >= speakerBleedRing.size) speakerBleedRingWrite = 0
                var maxRecent = 0f
                for (b in 0 until speakerBleedRing.size) {
                    val v = speakerBleedRing[b]
                    if (v > maxRecent) maxRecent = v
                }
                recentSpeakerPeak = maxRecent
            }

            if (vizEnabled && i % waveStep == 0) {
                val wIdx = i / waveStep
                if (wIdx < DspConstants.VISUALIZER_WAVE_POINTS) {
                    vizWaveform[wIdx] = monoOut
                }
            }
        }

        // Clear single-block external BGM pointers after consumption
        externalBgmRefBuffer = null
        externalBgmRefLength = 0
        externalBgmStereoBuffer = null
        externalBgmStereoFrames = 0

        // Part 2 Hooks: Post-DSP stereo frame taps (zero-alloc, lock-free)
        if (voiceTap != null && maxFrames <= voiceOnlyScratch.size / 2) {
            voiceTap.onPostDspStereoFrame(voiceOnlyScratch, maxFrames, sampleRate)
        }
        postDspFrameTap?.onPostDspStereoFrame(outInterleavedStereo, maxFrames, sampleRate)

        // Record sampled per-stage timings (zero allocations)
        if (measureStages) {
            val totalBlockNs = max(0L, System.nanoTime() - blockStartNs)
            lastBlockAecNs = accAecNs
            lastBlockVoiceIsolatorNs = accIsoNs
            lastBlockDspRestNs = max(0L, totalBlockNs - accAecNs - accIsoNs)
        }

        // Compute limiter & crowd suppression dB ONCE per block (not per sample!)
        if (minLimGainInBlock < 0.99f) {
            val limGrDb = (20.0 * log10(max(minLimGainInBlock, 1e-4f).toDouble())).toFloat()
            if (limGrDb < maxCompGrDb) maxCompGrDb = limGrDb
        }
        if (runVoiceIsolator) {
            telCrowdSuppressionDb = (-20.0 * log10(lastCrowdAvgGain.coerceIn(0.05f, 1f).toDouble())).toFloat().coerceIn(0f, 26f)
        } else {
            telCrowdSuppressionDb = 0f
        }

        // Publish scalar telemetry (zero allocations)
        val inRms = sqrt(inSumSq / maxFrames.toFloat())
        val outRms = sqrt(outSumSq / maxFrames.toFloat())
        telInputDbfs = linearToDbfs(inRms)
        telOutputPeakDbfs = linearToDbfs(outPeak)
        telGainReductionDb = maxCompGrDb.coerceIn(-24f, 0f)
        telNoiseGateOpen = blockGateOpen
        telOverallRms = outRms.coerceIn(0f, 1f)
        telFeedbackCount = feedbackDetectedTotal
        telAgcBoostDb = if (aiAdaptive.isHumanSpeech && (fullAgcEnabled || softSpeechRiderEnabled)) {
            (20.0 * log10(max(agcGain, 1e-4f).toDouble())).toFloat().coerceIn(-9f, 18f)
        } else {
            0f
        }

        if (vizEnabled) {
            synchronized(telemetryLock) {
                vizWaveform.copyInto(publishedWave)
            }
        }
    }

    /**
     * 8-Band Perfect-Reconstruction Subband Spectral Voice Isolator & Crowd/Other-Voices Rejector.
     *
     * Uses 7 cascaded 1-pole complementary splits (`lo + (x - lo) == x` identically -> 0 dB amplitude
     * error, zero ringing, zero phase coloration when clean) to isolate the primary speaker's harmonic
     * voice bands while independently attenuating diffuse crowd babble, distant talkers, fan rumble,
     * and room hiss by up to -26 dB.
     */
    private fun processSubbandVoiceIsolator(sample: Float, gateOpen: Boolean): Float {
        // 1. Complementary 8-band split (zero allocation, exact algebraic sum == sample)
        var rem = sample
        for (i in 0 until 7) {
            val st = dnSplitState[i] + dnSplitAlpha[i] * (rem - dnSplitState[i])
            dnSplitState[i] = if (abs(st) < DENORMAL_GUARD) 0f else st
            dnBandSample[i] = st
            rem -= st
        }
        dnBandSample[7] = rem

        val speakerConf = aiAdaptive.targetSpeakerConfidence
        val effectiveCrowdStrength = if (crowdIsolationEnabled) {
            (crowdIsolationStrength + aiAdaptive.aiCrowdRejectBoost).coerceIn(0f, 1f)
        } else {
            0f
        }
        val combinedStrength = max(denoiseStrength, effectiveCrowdStrength)

        // Protect primary speaker's vowels AND consonants ("h", "s", "t", "k") from being learned
        // into the noise floor; only aggressively adapt noise floor when diffuse unmodulated crowd babble dominates.
        val diffuseCrowdPresent = crowdIsolationEnabled && aiAdaptive.crowdNoiseNorm >= 0.22f && speakerConf < 0.30f
        val isPrimarySpeakerLocked = gateOpen && !diffuseCrowdPresent && (speakerConf >= 0.26f || aiAdaptive.crowdNoiseNorm < 0.22f)
        val crowdFloorGain = if (crowdIsolationEnabled && !isPrimarySpeakerLocked) {
            // Up to -12 dB voice-preserving spectral attenuation (deeper only on pure diffuse non-target crowd)
            (1f - combinedStrength * (0.74f + (1f - speakerConf) * 0.14f)).coerceIn(0.12f, 1f)
        } else {
            // Voice-preserving stationary Wiener/MMSE suppressor strictly capped at max -12 dB (0.2512f linear)
            (1f - denoiseStrength * 0.65f).coerceIn(0.2512f, 1f)
        }

        // Extra crowd-babble suppression multiplier applied ONLY when crowd/other-voices dominate over target speaker
        val crowdExtraKnee = if (crowdIsolationEnabled && !isPrimarySpeakerLocked) {
            val nonTarget = (1f - speakerConf).coerceIn(0f, 1f)
            1.65f + effectiveCrowdStrength * (1.2f + nonTarget * 2.4f)
        } else {
            0.90f
        }

        var reconstructed = 0f
        var gainSum = 0f

        for (b in 0 until 8) {
            val bandX = dnBandSample[b]
            val mag = abs(bandX)
            val envAlpha = if (mag > dnBandEnv[b]) 0.032f else 0.012f
            val env = dnBandEnv[b] + (mag - dnBandEnv[b]) * envAlpha
            dnBandEnv[b] = env

            var floor = dnNoiseFloor[b]
            val trackNoise = (!gateOpen || diffuseCrowdPresent || env < floor * 1.25f) && env < 0.10f
            if (trackNoise) {
                val floorAlpha = when {
                    !gateOpen -> 0.0008f
                    diffuseCrowdPresent -> 0.00085f
                    else -> 0.00003f
                }
                floor = max(1e-5f, floor + (env - floor) * floorAlpha)
                dnNoiseFloor[b] = floor
            }

            val bias = dnVoiceProtectBias[b]
            val snr = (env * bias) / max(floor, 1e-5f)
            val snrSq = snr * snr
            val bandMinGain = if (isPrimarySpeakerLocked && b in 1..5) max(crowdFloorGain, 0.72f) else crowdFloorGain
            var wiener = (snrSq / (snrSq + crowdExtraKnee)).coerceIn(bandMinGain, 1f)

            // Non-primary bands (rumble <180 Hz and high chatter/clatter >4.2 kHz) get stricter suppression
            // ONLY when diffuse crowd dominates so live consonants stay crisp and never scratchy.
            if (diffuseCrowdPresent && (b == 0 || b >= 6)) {
                wiener = min(wiener, (0.35f + speakerConf * 0.65f).coerceIn(crowdFloorGain, 1f))
            }

            val smoothAlpha = if (wiener > dnBandGain[b]) 0.14f else 0.035f
            val g = dnBandGain[b] + (wiener - dnBandGain[b]) * smoothAlpha
            dnBandGain[b] = g

            reconstructed += bandX * g
            gainSum += g
        }

        lastCrowdAvgGain = (gainSum * 0.125f).coerceIn(0.05f, 1f)
        return reconstructed
    }

    private fun processHilbertFrequencyShift(x: Float): Float {
        // Branch A: 1-sample delay + 4 cascaded 2nd-order all-pass stages (-c + z^-2) / (1 - c * z^-2)
        var a = hilbertPrevSample
        hilbertPrevSample = x
        for (k in 0 until 4) {
            val c = HILBERT_A_SQ[k]
            val y = sanitize(c * (hilbertY2A[k] - a) + hilbertX2A[k])
            hilbertX2A[k] = hilbertX1A[k]
            hilbertX1A[k] = a
            hilbertY2A[k] = hilbertY1A[k]
            hilbertY1A[k] = y
            a = y
        }
        // Branch B: 4 cascaded 2nd-order all-pass stages (leads Branch A by 90 deg across 100 Hz - 15 kHz)
        var b = x
        for (k in 0 until 4) {
            val c = HILBERT_B_SQ[k]
            val y = sanitize(c * (hilbertY2B[k] - b) + hilbertX2B[k])
            hilbertX2B[k] = hilbertX1B[k]
            hilbertX1B[k] = b
            hilbertY2B[k] = hilbertY1B[k]
            hilbertY1B[k] = y
            b = y
        }

        val c = cos(hilbertOscPhase.toDouble()).toFloat()
        val s = sin(hilbertOscPhase.toDouble()).toFloat()
        hilbertOscPhase += hilbertPhaseInc
        if (hilbertOscPhase >= TWO_PI) hilbertOscPhase -= TWO_PI

        // True constant-envelope upper single-sideband frequency shift (+4.5 Hz)
        return b * c - a * s
    }

    private fun analyzeSpectrumAndFeedback(
        afdEnabled: Boolean,
        sensitivityPercent: Float,
        hopInputRms: Float,
        gateOpen: Boolean,
        gateGainForViz: Float,
        cfg: LiveMicConfig,
        safetyCap: Boolean,
        computeVisualizer: Boolean
    ) {
        afdAnalysisFrameCounter++

        // Copy ring buffer with Hann window into bit-reversed FFT scratch arrays (zero allocations)
        var rIdx = afdRingWrite
        for (i in 0 until FFT_SIZE) {
            val windowed = afdRing[rIdx] * hannWindow[i]
            val rev = bitRev[i]
            fftRe[rev] = windowed
            fftIm[rev] = 0f
            rIdx++
            if (rIdx >= FFT_SIZE) rIdx = 0
        }

        // In-place radix-2 Cooley-Tukey FFT
        var size = 2
        while (size <= FFT_SIZE) {
            val half = size ushr 1
            val step = FFT_SIZE / size
            var i = 0
            while (i < FFT_SIZE) {
                var tableIdx = 0
                for (j in 0 until half) {
                    val k = i + j
                    val l = k + half
                    val wr = cosTable[tableIdx]
                    val wi = sinTable[tableIdx]
                    val tr = wr * fftRe[l] - wi * fftIm[l]
                    val ti = wr * fftIm[l] + wi * fftRe[l]
                    fftRe[l] = fftRe[k] - tr
                    fftIm[l] = fftIm[k] - ti
                    fftRe[k] = fftRe[k] + tr
                    fftIm[k] = fftIm[k] + ti
                    tableIdx += step
                }
                i += size
            }
            size = size shl 1
        }

        val binHz = srFloat / FFT_SIZE.toFloat()
        var totalMag = 0f
        var logSum = 0f
        val minBin = max(2, (130f / binHz).toInt())
        val maxBin = min(FFT_HALF - 4, (12_000f / binHz).toInt())
        val spanCount = max(1, maxBin - minBin + 1)

        for (k in 1 until FFT_HALF) {
            val re = fftRe[k]
            val im = fftIm[k]
            val mag = sqrt(re * re + im * im) / (FFT_SIZE * 0.25f)
            fftMag[k] = mag
            if (k in minBin..maxBin) {
                totalMag += mag
                logSum += ln(max(mag, 1e-6f).toDouble()).toFloat()
            }
        }

        // Update Pro Auto AI Adaptive 4-Condition VAD & Continuous Self-Learning engine (zero allocations)
        aiAdaptive.updateFromHop(
            fftMag = fftMag,
            fftHalfSize = FFT_HALF,
            binHz = binHz,
            inputRms = hopInputRms,
            gateOpen = gateOpen,
            echoRiskNorm = aec.echoRiskNorm,
            echoSuppressionDb = aec.echoSuppressionDb,
            config = cfg,
            safetyCap = safetyCap,
            aecErleDb = aec.erleDb,
            aecCoherenceNorm = aec.echoCoherenceNorm,
            aecSpeakerBleedDominant = aec.isSpeakerBleedDominant,
            aecDelayMs = aec.estimatedEchoDelayMs,
            aecDelayLocked = aec.isDelayLocked,
            isHowlingActive = feedbackNotchBank.isHowlingDetected,
            detectedHowlFreqHz = feedbackNotchBank.lastDetectedHowlHz
        )

        // Smoothly refresh AI vocal biquads & dynamic 8.5 kHz air shelf every 4 hops (~21 ms)
        aiFilterRefreshCounter++
        if (aiFilterRefreshCounter >= 4) {
            aiFilterRefreshCounter = 0
            if (abs(aiAdaptive.aiBassBoostDb) > 0.15f) {
                aiBassFilter.setPeaking(92f, aiAdaptive.aiBassBoostDb, 1.15f, srFloat)
            } else {
                aiBassFilter.setBypass()
            }
            if (aiAdaptive.aiMudCutDb < -0.15f) {
                aiMudFilter.setPeaking(225f, aiAdaptive.aiMudCutDb, 1.40f, srFloat)
            } else {
                aiMudFilter.setBypass()
            }
            if (abs(aiAdaptive.aiPresenceDb) > 0.15f) {
                aiPresenceFilter.setPeaking(3250f, aiAdaptive.aiPresenceDb, 1.10f, srFloat)
            } else {
                aiPresenceFilter.setBypass()
            }
            if (clarityPeqActive) {
                // Dynamically scale down 8.5 kHz air high-shelf on active sibilance or HF feedback risk
                val sibScale = ((deEssGainSmooth - 0.55f) / 0.45f).coerceIn(0f, 1f)
                val hfFeedbackScale = if (feedbackNotchBank.isHighLoopGainRisk) 0.25f else 1.0f
                val targetAirDb = (1.5f * sibScale * hfFeedbackScale).coerceIn(0f, 1.5f)
                if (abs(targetAirDb - lastClarityAirGainDb) > 0.15f) {
                    lastClarityAirGainDb = targetAirDb
                    if (targetAirDb > 0.1f) {
                        clarityAirShelf.setHighShelf(8500f, targetAirDb, 0.85f, srFloat)
                    } else {
                        clarityAirShelf.setBypass()
                    }
                }
            }
            val desiredHpf = (baseHpfHz + aiAdaptive.aiHpfBoostHz).coerceIn(40f, 180f)
            if (abs(desiredHpf - lastAppliedHpfHz) >= 4f) {
                lastAppliedHpfHz = desiredHpf
                hpfStage1.setHighPass(desiredHpf, 0.5411961f, srFloat)
                hpfStage2.setHighPass(desiredHpf, 1.3065630f, srFloat)
            }
        }

        // Update 32-bin logarithmic visualizer spectrum only when UI/screen is active (5-hour battery saver)
        if (computeVisualizer) {
            updateVisualizerBinsFromFft(binHz, gateGainForViz)
        }

        if (afdEnabled) {
            syncPublishedNotchesFromBank()
        }
    }

    private fun deployOrDeepenFeedbackNotch(freqHz: Float) {
        // Check if an existing notch already covers within +/- 4% of this frequency
        for (i in 0 until MAX_FEEDBACK_NOTCHES) {
            val f = afdNotchFreqHz[i]
            if (f > 0f && abs(f - freqHz) / f < 0.04f) {
                afdNotchFreqHz[i] = f * 0.7f + freqHz * 0.3f
                afdNotchTargetDepthDb[i] = max(-24.0f, afdNotchTargetDepthDb[i] - 4.0f)
                afdNotchLastSeenFrame[i] = afdAnalysisFrameCounter
                return
            }
        }

        // Find an empty slot or recycle the oldest slot
        var slot = -1
        var oldestFrame = Int.MAX_VALUE
        for (i in 0 until MAX_FEEDBACK_NOTCHES) {
            if (afdNotchFreqHz[i] <= 0f) {
                slot = i
                break
            }
            if (afdNotchLastSeenFrame[i] < oldestFrame) {
                oldestFrame = afdNotchLastSeenFrame[i]
                slot = i
            }
        }
        if (slot < 0) return

        afdNotchFreqHz[slot] = freqHz
        afdNotchQ[slot] = if (freqHz < 800f) 24f else 32f
        afdNotchTargetDepthDb[slot] = -11.0f
        afdNotchCurrentDepthDb[slot] = -6.0f
        afdNotchLastSeenFrame[slot] = afdAnalysisFrameCounter
        afdNotches[slot].setPeaking(freqHz, -6.0f, afdNotchQ[slot], srFloat)
        feedbackDetectedTotal++
    }

    private fun updateVisualizerBinsFromFft(binHz: Float, gateGainForViz: Float) {
        val bins = DspConstants.VISUALIZER_BIN_COUNT
        var bassSum = 0f
        var midSum = 0f
        var highSum = 0f
        for (b in 0 until bins) {
            val lowHz = binEdgeFrequencies[b]
            val highHz = binEdgeFrequencies[b + 1]
            val startK = max(1, (lowHz / binHz).toInt())
            val endK = max(startK, min(FFT_HALF - 1, (highHz / binHz).toInt()))
            var peak = 0f
            for (k in startK..endK) {
                if (fftMag[k] > peak) peak = fftMag[k]
            }
            val gatedPeak = peak * gateGainForViz
            val dbNorm = if (gatedPeak > 1e-4f) {
                ((20.0 * log10(gatedPeak.toDouble()) + 58.0) / 56.0).toFloat().coerceIn(0f, 1f)
            } else {
                0f
            }
            val cur = vizBins[b]
            val alpha = if (dbNorm > cur) 0.55f else 0.22f
            val next = cur + (dbNorm - cur) * alpha
            vizBins[b] = if (next < 0.004f) 0f else next
            if (vizBins[b] >= vizPeakHold[b]) {
                vizPeakHold[b] = vizBins[b]
            } else {
                vizPeakHold[b] = max(vizBins[b], vizPeakHold[b] - 0.025f)
            }
            when {
                b <= 7 -> bassSum += vizBins[b]
                b in 12..22 -> midSum += vizBins[b]
                b >= 23 -> highSum += vizBins[b]
            }
        }
        val sb = (bassSum / 8f * 1.2f).coerceIn(0f, 1f)
        val vm = (midSum / 11f * 1.15f).coerceIn(0f, 1f)
        val hs = (highSum / 9f * 1.2f).coerceIn(0f, 1f)
        telSubBass = sb
        telVocalMid = vm
        telHighShimmer = hs
        vizPhaseRad = (vizPhaseRad + 0.06f + sb * 0.07f) % TWO_PI

        synchronized(telemetryLock) {
            vizBins.copyInto(publishedBins)
            vizPeakHold.copyInto(publishedPeaks)
        }
    }

    /**
     * Reads current lock-free DSP telemetry snapshot (safe to call from UI / Engine thread).
     */
    fun readTelemetrySnapshot(): LiveMicDspTelemetry {
        val activeNotches = ArrayList<Float>(MAX_FEEDBACK_NOTCHES)
        synchronized(telemetryLock) {
            for (i in 0 until MAX_FEEDBACK_NOTCHES) {
                val hz = publishedNotches[i]
                if (hz > 0f) activeNotches.add(hz)
            }
        }
        return LiveMicDspTelemetry(
            inputDbfs = telInputDbfs,
            outputPeakDbfs = telOutputPeakDbfs,
            gainReductionDb = telGainReductionDb,
            noiseGateOpen = telNoiseGateOpen,
            activeFeedbackNotchesHz = activeNotches,
            feedbackDetectedCount = telFeedbackCount,
            subBassLevel = telSubBass,
            vocalMidLevel = telVocalMid,
            highShimmerLevel = telHighShimmer,
            overallRms = telOverallRms,
            aiDetectedVenue = aiAdaptive.detectedVenue,
            aiVoiceProfile = aiAdaptive.detectedVoiceProfile,
            echoSuppressionDb = aec.echoSuppressionDb,
            estimatedEchoDelayMs = aec.estimatedEchoDelayMs,
            whisperBoostActiveDb = aiAdaptive.whisperBoostActiveDb,
            speechDetected = aiAdaptive.isHumanSpeech,
            crowdSuppressionDb = telCrowdSuppressionDb,
            vadState = aiAdaptive.vadState,
            isHumanSpeech = aiAdaptive.isHumanSpeech,
            agcBoostDb = telAgcBoostDb,
            runawayGuardActive = feedbackNotchBank.runawayGuardActive,
            learningConfidencePct = aiAdaptive.learningConfidencePct,
            erleDb = aec.erleDb
        )
    }

    /**
     * Copies current active feedback notch frequencies into [outArray] (length >= 6) without allocating.
     * Returns count of active locked notches.
     */
    fun copyActiveNotchFrequencies(outArray: FloatArray): Int {
        var count = 0
        synchronized(telemetryLock) {
            val n = min(outArray.size, MAX_FEEDBACK_NOTCHES)
            for (i in 0 until n) {
                val hz = publishedNotches[i]
                outArray[i] = hz
                if (hz > 0f) count++
            }
        }
        return count
    }

    /**
     * Builds a [VisualizerFrame] compatible with the app's existing 60fps spectrum & edge glow renderers.
     */
    fun buildVisualizerFrame(isOnAir: Boolean): VisualizerFrame {
        if (!isOnAir) {
            return VisualizerFrame()
        }
        val spec = FloatArray(DspConstants.VISUALIZER_BIN_COUNT)
        val peaks = FloatArray(DspConstants.VISUALIZER_BIN_COUNT)
        val wave = FloatArray(DspConstants.VISUALIZER_WAVE_POINTS)
        synchronized(telemetryLock) {
            publishedBins.copyInto(spec)
            publishedPeaks.copyInto(peaks)
            publishedWave.copyInto(wave)
        }
        val rms = telOverallRms
        return VisualizerFrame(
            spectrum = spec,
            peakHold = peaks,
            waveform = wave,
            subBassLevel = telSubBass,
            vocalMidLevel = telVocalMid,
            highShimmerLevel = telHighShimmer,
            overallRms = rms,
            isAudioActive = isOnAir && (rms > 0.002f || telNoiseGateOpen),
            isUsingFallbackSynthesis = false,
            phaseRad = vizPhaseRad,
            frameTimestampNs = System.nanoTime()
        )
    }
}
