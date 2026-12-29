package com.equiliser.dsp.audio.calibration

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.equiliser.dsp.audio.HearingProfile
import com.equiliser.dsp.model.DspConstants
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class AudiogramEar(val label: String) {
    LEFT("Left Ear"),
    RIGHT("Right Ear")
}

data class AudiogramTestUiState(
    val isRunning: Boolean = false,
    val isCompleted: Boolean = false,
    val currentEar: AudiogramEar = AudiogramEar.LEFT,
    val currentFreqIndex: Int = 0, // 0..5 across 6 test frequencies (12 total steps ~ 60s)
    val currentLevelDbHl: Float = 10f, // 0..75 dB HL
    val leftThresholds6: List<Float> = List(6) { 10f },
    val rightThresholds6: List<Float> = List(6) { 10f },
    val isTonePlaying: Boolean = false,
    val elapsedSeconds: Int = 0,
    val estimatedTotalSeconds: Int = 60,
    val statusText: String = "Tap Start to calibrate independent Left & Right ear thresholds (60s)."
) {
    val currentFrequencyHz: Int
        get() = AudiogramCalibrationEngine.TEST_FREQUENCIES_HZ.getOrElse(currentFreqIndex) { 1000 }

    val stepNumber: Int
        get() = (if (currentEar == AudiogramEar.LEFT) 0 else 6) + currentFreqIndex + 1

    val totalSteps: Int
        get() = 12
}

/**
 * 60-Second Personalized L/R Ear Audiogram Test Engine.
 * Synthesizes pure-tone stereo PCM routed strictly to Left OR Right channel with raised-cosine
 * anti-click envelopes, maps 6-band clinical audiometric thresholds onto all 10 ISO EQ bands,
 * and outputs independent Left/Right HearingProfile compensation for `postEqLeft` and `postEqRight`.
 */
class AudiogramCalibrationEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var toneJob: Job? = null
    private var timerJob: Job? = null
    @Volatile
    private var activeTrack: AudioTrack? = null

    private val _state = MutableStateFlow(AudiogramTestUiState())
    val state: StateFlow<AudiogramTestUiState> = _state.asStateFlow()

    @Synchronized
    fun startTest() {
        stopTone()
        timerJob?.cancel()
        _state.value = AudiogramTestUiState(
            isRunning = true,
            isCompleted = false,
            currentEar = AudiogramEar.LEFT,
            currentFreqIndex = 0,
            currentLevelDbHl = 10f,
            leftThresholds6 = List(6) { 10f },
            rightThresholds6 = List(6) { 10f },
            isTonePlaying = true,
            elapsedSeconds = 0,
            statusText = "Left Ear • 250 Hz — Adjust until barely audible, then tap 'I Hear It'."
        )
        startElapsedTimer()
        playCurrentTone()
    }

    @Synchronized
    fun adjustLevelDb(deltaDb: Float) {
        if (!deltaDb.isFinite()) return
        val cur = _state.value
        if (!cur.isRunning) return
        val next = (cur.currentLevelDbHl + deltaDb).coerceIn(0f, 75f)
        _state.value = cur.copy(currentLevelDbHl = next)
        playCurrentTone()
    }

    @Synchronized
    fun setLevelDb(levelDbHl: Float) {
        if (!levelDbHl.isFinite()) return
        val cur = _state.value
        if (!cur.isRunning) return
        _state.value = cur.copy(currentLevelDbHl = levelDbHl.coerceIn(0f, 75f))
        playCurrentTone()
    }

    @Synchronized
    fun replayTone() {
        if (_state.value.isRunning) {
            playCurrentTone()
        }
    }

    /**
     * Records the current ear's hearing threshold at the active frequency and advances to the next
     * frequency/ear. Returns the finalized [HearingProfile] when all 12 steps complete.
     */
    @Synchronized
    fun confirmThresholdAndAdvance(): HearingProfile? {
        val cur = _state.value
        if (!cur.isRunning) return null
        val updatedLeft = cur.leftThresholds6.toMutableList()
        val updatedRight = cur.rightThresholds6.toMutableList()
        if (cur.currentEar == AudiogramEar.LEFT) {
            updatedLeft[cur.currentFreqIndex] = cur.currentLevelDbHl
        } else {
            updatedRight[cur.currentFreqIndex] = cur.currentLevelDbHl
        }

        val isLastStep = cur.currentEar == AudiogramEar.RIGHT && cur.currentFreqIndex == TEST_FREQUENCIES_HZ.lastIndex
        if (isLastStep) {
            stopTest(keepCompleted = true)
            val profile = buildHearingProfileFrom6BandThresholds(updatedLeft, updatedRight)
            _state.value = cur.copy(
                isRunning = false,
                isCompleted = true,
                isTonePlaying = false,
                leftThresholds6 = updatedLeft,
                rightThresholds6 = updatedRight,
                statusText = "60s Audiogram Complete • Independent L/R postEq calibration ready to save."
            )
            return profile
        }

        val nextEar: AudiogramEar
        val nextFreqIdx: Int
        if (cur.currentFreqIndex < TEST_FREQUENCIES_HZ.lastIndex) {
            nextEar = cur.currentEar
            nextFreqIdx = cur.currentFreqIndex + 1
        } else {
            nextEar = AudiogramEar.RIGHT
            nextFreqIdx = 0
        }
        val nextHz = TEST_FREQUENCIES_HZ[nextFreqIdx]
        _state.value = cur.copy(
            currentEar = nextEar,
            currentFreqIndex = nextFreqIdx,
            currentLevelDbHl = 10f,
            leftThresholds6 = updatedLeft,
            rightThresholds6 = updatedRight,
            statusText = "${nextEar.label} • ${formatHz(nextHz)} — Set barely audible level, then confirm."
        )
        playCurrentTone()
        return null
    }

    @Synchronized
    fun stopTest(keepCompleted: Boolean = false) {
        stopTone()
        timerJob?.cancel()
        timerJob = null
        if (!keepCompleted) {
            _state.value = _state.value.copy(
                isRunning = false,
                isTonePlaying = false,
                statusText = "Audiogram paused. Tap Start to begin a 60-second L/R test."
            )
        }
    }

    private fun startElapsedTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive && _state.value.isRunning) {
                delay(1000L)
                val cur = _state.value
                if (!cur.isRunning) break
                _state.value = cur.copy(elapsedSeconds = (cur.elapsedSeconds + 1).coerceAtMost(90))
            }
        }
    }

    private fun stopTone() {
        toneJob?.cancel()
        toneJob = null
        val t = activeTrack
        activeTrack = null
        if (t != null) {
            runCatching { t.pause() }
            runCatching { t.flush() }
            runCatching { t.stop() }
        }
    }

    private fun playCurrentTone() {
        stopTone()
        val snap = _state.value
        val freqHz = snap.currentFrequencyHz.toDouble()
        val isLeft = snap.currentEar == AudiogramEar.LEFT
        val levelDbHl = snap.currentLevelDbHl

        toneJob = scope.launch {
            _state.value = _state.value.copy(isTonePlaying = true)
            val pcm = synthesizePureToneStereoPcm(
                freqHz = freqHz,
                levelDbHl = levelDbHl,
                isLeftChannel = isLeft,
                durationMs = 1200,
                sampleRate = SAMPLE_RATE
            )
            playPcmSafe(pcm, SAMPLE_RATE)
            if (isActive) {
                _state.value = _state.value.copy(isTonePlaying = false)
            }
        }
    }

    private suspend fun playPcmSafe(stereoPcm16: ShortArray, sampleRate: Int) {
        var track: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val created = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(max(minBuf, stereoPcm16.size * 2))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track = created
            if (created.state != AudioTrack.STATE_INITIALIZED) return
            activeTrack = created
            created.write(stereoPcm16, 0, stereoPcm16.size)
            created.play()
            val durationMs = ((stereoPcm16.size / 2) * 1000L) / sampleRate.coerceAtLeast(1)
            delay(durationMs + 40L)
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Expected on tone replacement or stopTest()
        } catch (_: Throwable) {
            // Fail cleanly if audio output is unavailable
        } finally {
            if (activeTrack === track) activeTrack = null
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
    }

    companion object {
        const val SAMPLE_RATE = 48000
        val TEST_FREQUENCIES_HZ = intArrayOf(250, 500, 1000, 2000, 4000, 8000)

        /**
         * Pure-tone stereo PCM synthesizer with 25 ms raised-cosine envelope and strict L/R isolation.
         * Maps 0..75 dB HL into safe consumer digital output (-62 dBFS to -10 dBFS).
         */
        fun synthesizePureToneStereoPcm(
            freqHz: Double,
            levelDbHl: Float,
            isLeftChannel: Boolean,
            durationMs: Int = 1000,
            sampleRate: Int = SAMPLE_RATE
        ): ShortArray {
            val safeSr = sampleRate.coerceAtLeast(8000)
            val safeFreq = if (freqHz.isFinite()) freqHz.coerceIn(20.0, safeSr * 0.45) else 1000.0
            val frames = ((safeSr * durationMs.coerceAtLeast(10)) / 1000).coerceAtLeast(256)
            val out = ShortArray(frames * 2)
            val safeHl = if (levelDbHl.isFinite()) levelDbHl else 10f
            val clampedHl = safeHl.coerceIn(0f, 75f)
            // Safe digital scaling: 0 dB HL -> -62 dBFS, 75 dB HL -> -10 dBFS
            val dbfs = -62.0 + (clampedHl / 75.0) * 52.0
            val amp = 10.0.pow(dbfs / 20.0).coerceIn(0.0005, 0.35)
            val fadeSamples = (safeSr * 0.025).roundToInt().coerceAtLeast(32)
            val omega = 2.0 * PI * safeFreq / safeSr.toDouble()

            for (i in 0 until frames) {
                val env = when {
                    i < fadeSamples -> 0.5 * (1.0 - cos(PI * i / fadeSamples))
                    i > frames - fadeSamples -> 0.5 * (1.0 - cos(PI * (frames - i) / fadeSamples))
                    else -> 1.0
                }
                val sample = (sin(omega * i) * amp * env * 32767.0)
                    .roundToInt()
                    .coerceIn(-32767, 32767)
                    .toShort()
                if (isLeftChannel) {
                    out[i * 2] = sample
                    out[i * 2 + 1] = 0
                } else {
                    out[i * 2] = 0
                    out[i * 2 + 1] = sample
                }
            }
            return out
        }

        /**
         * Interpolates 6 clinical audiometric thresholds (250 Hz .. 8 kHz) onto all 10 ISO EQ bands
         * (31 Hz .. 16 kHz) in log-frequency space and returns a ready-to-save [HearingProfile].
         */
        fun buildHearingProfileFrom6BandThresholds(
            leftThresholds6: List<Float>,
            rightThresholds6: List<Float>,
            enabled: Boolean = true
        ): HearingProfile {
            val left10 = interpolate6To10Iso(leftThresholds6)
            val right10 = interpolate6To10Iso(rightThresholds6)
            return HearingProfile(
                leftEarThresholdDbHl = left10,
                rightEarThresholdDbHl = right10,
                compensationStrength = 0.50f,
                enabled = enabled,
                updatedEpochMs = System.currentTimeMillis()
            )
        }

        fun interpolate6To10Iso(thresholds6: List<Float>): List<Float> {
            val safe6 = List(6) { idx -> thresholds6.getOrElse(idx) { 10f }.coerceIn(0f, 90f) }
            val testFreqs = TEST_FREQUENCIES_HZ
            return DspConstants.ISO_FREQUENCIES.map { targetHz ->
                val v = when {
                    targetHz <= testFreqs.first() -> safe6.first() * 0.75f
                    targetHz >= testFreqs.last() -> safe6.last() * 0.90f
                    else -> {
                        var interp = safe6[2]
                        val lnT = ln(targetHz.toDouble())
                        for (i in 0 until testFreqs.size - 1) {
                            if (targetHz >= testFreqs[i] && targetHz <= testFreqs[i + 1]) {
                                val lnA = ln(testFreqs[i].toDouble())
                                val lnB = ln(testFreqs[i + 1].toDouble())
                                val frac = ((lnT - lnA) / max(1e-6, lnB - lnA)).toFloat().coerceIn(0f, 1f)
                                interp = safe6[i] + (safe6[i + 1] - safe6[i]) * frac
                                break
                            }
                        }
                        interp
                    }
                }
                ((v * 10f).roundToInt() / 10f).coerceIn(0f, 90f)
            }
        }

        /**
         * Evaluates independent Left & Right compensation gain (dB) at an arbitrary frequency
         * for direct injection into `postEqLeft` and `postEqRight` 64-band channels.
         */
        fun evaluatePerEarCompensationAtHz(
            freqHz: Float,
            profile: HearingProfile
        ): Pair<Float, Float> {
            if (!profile.enabled) return 0f to 0f
            val (left10, right10) = profile.computePerEarCompensationDb()
            return interpolateIso10(freqHz, left10) to interpolateIso10(freqHz, right10)
        }

        private fun interpolateIso10(freqHz: Float, gains10: FloatArray): Float {
            val freqs = DspConstants.ISO_FREQUENCIES
            val f = freqHz.coerceIn(20f, 20000f)
            if (f <= freqs.first()) return gains10.firstOrNull() ?: 0f
            if (f >= freqs.last()) return gains10.lastOrNull() ?: 0f
            val lnF = ln(f.toDouble())
            for (i in 0 until min(freqs.size - 1, gains10.size - 1)) {
                if (f >= freqs[i] && f <= freqs[i + 1]) {
                    val lnA = ln(freqs[i].toDouble())
                    val lnB = ln(freqs[i + 1].toDouble())
                    val t = ((lnF - lnA) / max(1e-6, lnB - lnA)).toFloat().coerceIn(0f, 1f)
                    return gains10[i] + (gains10[i + 1] - gains10[i]) * t
                }
            }
            return 0f
        }

        private fun formatHz(hz: Int): String = if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz"
    }
}
