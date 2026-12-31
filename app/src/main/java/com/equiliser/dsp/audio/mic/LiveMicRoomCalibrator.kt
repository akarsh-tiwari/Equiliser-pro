package com.equiliser.dsp.audio.mic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * UI-observable progress and result snapshot for the 3-Second "Auto-Calibrate Speaker & Room" Wizard.
 */
data class RoomCalibrationState(
    val isRunning: Boolean = false,
    val phaseLabel: String = "",
    val progressFraction: Float = 0f,
    val measuredNoiseFloorDbfs: Float? = null,
    val measuredEchoDelayMs: Float? = null,
    val lockedResonancesHz: List<Float> = emptyList(),
    val completedSummary: String? = null,
    val errorMessage: String? = null
)

/**
 * Final acoustic measurement returned by [LiveMicRoomCalibrator].
 */
data class RoomCalibrationResult(
    val noiseFloorDbfs: Float,
    val recommendedGateThresholdDbfs: Float,
    val measuredEchoDelayMs: Float,
    val resonantFrequenciesHz: List<Float>
)

/**
 * Zero-allocation, pure-Kotlin 3-second acoustic room & speaker calibrator.
 *
 * Phase 1 (0.0s – 1.5s): Measures ambient room noise floor while output is silent.
 * Phase 2 (1.5s – 3.0s): Emits a gentle -22 dBFS log-swept diagnostic pulse/chirp through the
 * external speaker and analyzes mic return via decimated cross-correlation (echo round-trip delay)
 * and pre-allocated Goertzel resonance scanning (dominant speaker-room feedback frequencies).
 */
class LiveMicRoomCalibrator(
    val sampleRateHz: Int = 48_000
) {
    companion object {
        const val PHASE1_DURATION_SEC = 1.5f
        const val PHASE2_DURATION_SEC = 1.5f
        const val TOTAL_DURATION_SEC = PHASE1_DURATION_SEC + PHASE2_DURATION_SEC
        private const val CHIRP_AMPLITUDE = 0.08f // ~ -22 dBFS gentle diagnostic level
        private const val DECIMATION = 8 // 6 kHz envelope/correlation rate at 48 kHz
        private const val MAX_DELAY_MS = 450f
        private const val MIN_DELAY_MS = 16f

        // 28 logarithmically spaced probe frequencies from 220 Hz to 6400 Hz for room resonance detection
        val PROBE_FREQUENCIES_HZ = floatArrayOf(
            220f, 260f, 310f, 370f, 440f, 520f, 620f,
            740f, 880f, 1040f, 1220f, 1440f, 1700f, 2000f,
            2350f, 2750f, 3200f, 3700f, 4250f, 4850f, 5500f, 6200f
        )
    }

    private val srD = sampleRateHz.coerceIn(16_000, 96_000).toDouble()
    val phase1Samples: Int = (PHASE1_DURATION_SEC * srD).toInt()
    val phase2Samples: Int = (PHASE2_DURATION_SEC * srD).toInt()
    val totalSamples: Int = phase1Samples + phase2Samples

    private val decimatedRate = srD / DECIMATION.toDouble()
    private val maxCorrelSamples = (phase2Samples / DECIMATION) + 8
    private val refEnvDecimated = FloatArray(maxCorrelSamples)
    private val micEnvDecimated = FloatArray(maxCorrelSamples)
    private val goertzelCoeffs = DoubleArray(PROBE_FREQUENCIES_HZ.size)
    private val goertzelQ1 = DoubleArray(PROBE_FREQUENCIES_HZ.size)
    private val goertzelQ2 = DoubleArray(PROBE_FREQUENCIES_HZ.size)
    private val probeScores = FloatArray(PROBE_FREQUENCIES_HZ.size)

    private var elapsedSamples: Int = 0
    private var noiseSumSq: Double = 0.0
    private var noiseCount: Int = 0
    private var decimateIdx: Int = 0
    private var decimateCounter: Int = 0
    private var refBlockAbsSum: Float = 0f
    private var micBlockAbsSum: Float = 0f
    private var chirpPhase: Double = 0.0
    private var active: Boolean = false

    val isRunning: Boolean
        get() = active

    val progressFraction: Float
        get() = (elapsedSamples.toFloat() / totalSamples.toFloat()).coerceIn(0f, 1f)

    val isInPhase1NoiseScan: Boolean
        get() = active && elapsedSamples < phase1Samples

    init {
        for (k in PROBE_FREQUENCIES_HZ.indices) {
            val w = 2.0 * PI * PROBE_FREQUENCIES_HZ[k].toDouble() / srD
            goertzelCoeffs[k] = 2.0 * cos(w)
        }
    }

    fun start() {
        elapsedSamples = 0
        noiseSumSq = 0.0
        noiseCount = 0
        decimateIdx = 0
        decimateCounter = 0
        refBlockAbsSum = 0f
        micBlockAbsSum = 0f
        chirpPhase = 0.0
        refEnvDecimated.fill(0f)
        micEnvDecimated.fill(0f)
        goertzelQ1.fill(0.0)
        goertzelQ2.fill(0.0)
        probeScores.fill(0f)
        active = true
    }

    fun cancel() {
        active = false
    }

    /**
     * Processes one real-time block during calibration. Zero heap allocations.
     *
     * @param micMono incoming microphone samples
     * @param outStereo interleaved stereo output written to external speaker
     * @param frameCount number of frames in this block
     * @return true when the 3-second calibration sequence has completed
     */
    fun processBlock(
        micMono: FloatArray,
        outStereo: FloatArray,
        frameCount: Int
    ): Boolean {
        if (!active || frameCount <= 0) return false
        val frames = min(frameCount, min(micMono.size, outStereo.size / 2))

        for (i in 0 until frames) {
            val mic = if (micMono[i].isFinite()) micMono[i] else 0f
            val sampleOut: Float

            if (elapsedSamples < phase1Samples) {
                // Phase 1: Quiet ambient room noise floor scan
                noiseSumSq += (mic * mic).toDouble()
                noiseCount++
                sampleOut = 0f
            } else if (elapsedSamples < totalSamples) {
                // Phase 2: Gentle diagnostic pulse + logarithmic chirp (220 Hz -> 5200 Hz)
                val p2Idx = elapsedSamples - phase1Samples
                val tSec = p2Idx.toDouble() / srD
                val p2Frac = (p2Idx.toDouble() / phase2Samples.toDouble()).coerceIn(0.0, 1.0)

                // Smooth fade-in/out window + 3 short diagnostic amplitude pulses for sharp delay correlation
                val edgeWin = when {
                    p2Frac < 0.05 -> p2Frac / 0.05
                    p2Frac > 0.94 -> (1.0 - p2Frac) / 0.06
                    else -> 1.0
                }.coerceIn(0.0, 1.0)

                val pulseMod = when {
                    tSec in 0.08..0.16 -> 1.0
                    tSec in 0.42..0.50 -> 1.0
                    tSec in 0.78..1.35 -> 0.75
                    else -> 0.15
                }

                // Log frequency sweep 220 Hz -> 5200 Hz
                val freqHz = 220.0 * Math.pow(5200.0 / 220.0, p2Frac)
                chirpPhase += (2.0 * PI * freqHz) / srD
                if (chirpPhase >= 2.0 * PI) chirpPhase -= 2.0 * PI
                sampleOut = (sin(chirpPhase) * CHIRP_AMPLITUDE * edgeWin * pulseMod).toFloat()

                // Accumulate decimated envelope for echo delay cross-correlation
                refBlockAbsSum += abs(sampleOut)
                micBlockAbsSum += abs(mic)
                decimateCounter++
                if (decimateCounter >= DECIMATION) {
                    if (decimateIdx < maxCorrelSamples) {
                        refEnvDecimated[decimateIdx] = refBlockAbsSum / DECIMATION.toFloat()
                        micEnvDecimated[decimateIdx] = micBlockAbsSum / DECIMATION.toFloat()
                        decimateIdx++
                    }
                    refBlockAbsSum = 0f
                    micBlockAbsSum = 0f
                    decimateCounter = 0
                }

                // Update Goertzel resonators on the mic return during the chirp sweep
                val md = mic.toDouble()
                for (k in PROBE_FREQUENCIES_HZ.indices) {
                    val q0 = goertzelCoeffs[k] * goertzelQ1[k] - goertzelQ2[k] + md
                    goertzelQ2[k] = goertzelQ1[k]
                    goertzelQ1[k] = q0
                }
            } else {
                sampleOut = 0f
            }

            outStereo[i * 2] = sampleOut
            outStereo[i * 2 + 1] = sampleOut
            elapsedSamples++
        }

        if (elapsedSamples >= totalSamples) {
            active = false
            return true
        }
        return false
    }

    /**
     * Computes final acoustic calibration parameters off the real-time hot loop once Phase 2 finishes.
     */
    fun computeResult(): RoomCalibrationResult {
        val noiseRms = if (noiseCount > 0) sqrt(noiseSumSq / noiseCount.toDouble()).toFloat() else 1e-4f
        val noiseFloorDbfs = (20.0 * log10(max(noiseRms, 1e-5f).toDouble())).toFloat().coerceIn(-85f, -18f)
        val recommendedGate = (noiseFloorDbfs + 7.5f).coerceIn(-64f, -26f)

        // 1. Estimate speaker-to-mic round-trip delay via normalized envelope cross-correlation
        val minLag = ((MIN_DELAY_MS / 1000.0) * decimatedRate).toInt().coerceAtLeast(1)
        val maxLag = ((MAX_DELAY_MS / 1000.0) * decimatedRate).toInt().coerceAtMost((decimateIdx - 16).coerceAtLeast(minLag))
        var bestLag = ((42.0 / 1000.0) * decimatedRate).toInt()
        var bestScore = -1.0
        var energyRef = 0.0
        for (i in 0 until decimateIdx) {
            energyRef += (refEnvDecimated[i] * refEnvDecimated[i]).toDouble()
        }
        if (energyRef > 1e-9 && decimateIdx > minLag + 16) {
            for (lag in minLag..maxLag) {
                var dot = 0.0
                var micE = 0.0
                val n = decimateIdx - lag
                for (i in 0 until n) {
                    val r = refEnvDecimated[i].toDouble()
                    val m = micEnvDecimated[i + lag].toDouble()
                    dot += r * m
                    micE += m * m
                }
                val denom = sqrt(energyRef * max(micE, 1e-9))
                val corr = dot / denom
                if (corr > bestScore) {
                    bestScore = corr
                    bestLag = lag
                }
            }
        }
        val measuredDelayMs = if (bestScore > 0.14) {
            ((bestLag.toDouble() / decimatedRate) * 1000.0).toFloat().coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)
        } else {
            // Safe Bluetooth/external speaker median default if room was silent/speaker muted
            45f
        }

        // 2. Identify top resonant room/speaker frequencies (peaks >= +6 dB above median probe level)
        val nSamples = max(1, phase2Samples).toDouble()
        var scoreSum = 0f
        for (k in PROBE_FREQUENCIES_HZ.indices) {
            val q1 = goertzelQ1[k]
            val q2 = goertzelQ2[k]
            val power = max(0.0, q1 * q1 + q2 * q2 - goertzelCoeffs[k] * q1 * q2)
            val mag = (sqrt(power) / nSamples).toFloat()
            probeScores[k] = mag
            scoreSum += mag
        }
        val avgScore = max(1e-6f, scoreSum / PROBE_FREQUENCIES_HZ.size.toFloat())

        val resonantPeaks = ArrayList<Pair<Float, Float>>(4)
        for (k in PROBE_FREQUENCIES_HZ.indices) {
            val score = probeScores[k]
            val ratioDb = (20.0 * ln((score / avgScore).coerceAtLeast(1e-4f).toDouble()) / ln(10.0)).toFloat()
            val leftOk = (k == 0) || score >= probeScores[k - 1]
            val rightOk = (k == PROBE_FREQUENCIES_HZ.lastIndex) || score >= probeScores[k + 1]
            if (leftOk && rightOk && ratioDb >= 5.5f && score > noiseRms * 0.45f) {
                resonantPeaks.add(PROBE_FREQUENCIES_HZ[k] to score)
            }
        }
        val topResonances = resonantPeaks
            .sortedByDescending { it.second }
            .take(4)
            .map { it.first }

        return RoomCalibrationResult(
            noiseFloorDbfs = noiseFloorDbfs,
            recommendedGateThresholdDbfs = recommendedGate,
            measuredEchoDelayMs = measuredDelayMs,
            resonantFrequenciesHz = topResonances
        )
    }
}
