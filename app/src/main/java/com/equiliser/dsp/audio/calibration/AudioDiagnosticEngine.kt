package com.equiliser.dsp.audio.calibration

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Diagnostic playback modes for headphone & speaker hardware verification.
 */
enum class DiagnosticTestMode(val label: String) {
    IDLE("Idle"),
    FREQUENCY_SWEEP("20 Hz–20 kHz Sweep"),
    LR_PHASE_CHECK("L/R & Phase Check"),
    BASS_RATTLE_TEST("Bass Rattle Test"),
    NOISE_GENERATOR("Noise Generator"),
}

enum class PhaseCheckVariant(val label: String) {
    LEFT_ONLY("Left Channel"),
    RIGHT_ONLY("Right Channel"),
    IN_PHASE("In-Phase (0°)"),
    OUT_OF_PHASE_180("Out-of-Phase (180°)"),
}

enum class NoiseColorVariant(val label: String) {
    PINK("Pink (-3 dB/oct)"),
    WHITE("White (Flat)"),
    BROWN("Brown (-6 dB/oct)"),
}

data class DiagnosticUiState(
    val mode: DiagnosticTestMode = DiagnosticTestMode.IDLE,
    val isPlaying: Boolean = false,
    val currentFrequencyHz: Float = 0f,
    val progress: Float = 0f,
    val phaseVariant: PhaseCheckVariant = PhaseCheckVariant.IN_PHASE,
    val bassRattleFrequencyHz: Float = 40f,
    val noiseColor: NoiseColorVariant = NoiseColorVariant.PINK,
    val outputLevelDbfs: Float = -14f,
    val statusMessage: String = "Select a diagnostic signal to test drivers, polarity, or bass resonance.",
)

/**
 * Headphone & Speaker Diagnostic Tester Suite.
 *
 * Synthesizes glitch-free, headroom-safe (-12 dBFS ceiling, anti-click raised-cosine ramps)
 * stereo 16-bit PCM signals via Android [AudioTrack]:
 *  1. 20 Hz -> 20 kHz Logarithmic Frequency Sweep with live Hz telemetry
 *  2. L/R Isolation & 0° / 180° Phase Polarity Check
 *  3. Stepped Sub-Bass Rattle / Distortion Test (20, 30, 40, 50, 60, 80, 100 Hz)
 *  4. Unity-RMS Pink (Voss-McCartney / Paul Kellet), White, and Brown Noise Generator
 */
class AudioDiagnosticEngine(
    private val sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var playbackJob: Job? = null
    @Volatile
    private var activeTrack: AudioTrack? = null
    @Volatile
    private var playbackGeneration: Long = 0L

    private val _state = MutableStateFlow(DiagnosticUiState())
    val state: StateFlow<DiagnosticUiState> = _state.asStateFlow()

    @Synchronized
    fun startFrequencySweep(durationSec: Float = 10f) {
        stop()
        val gen = ++playbackGeneration
        val safeDuration = if (durationSec.isFinite()) durationSec else 10f
        val clampedDuration = safeDuration.coerceIn(4f, 20f)
        _state.value = _state.value.copy(
            mode = DiagnosticTestMode.FREQUENCY_SWEEP,
            isPlaying = true,
            currentFrequencyHz = 20f,
            progress = 0f,
            statusMessage = "Sweeping 20 Hz to 20 kHz — listen for dips, buzz, or L/R image shift.",
        )
        playbackJob = scope.launch {
            playStreamingTrack(gen) { track, chunkFrames ->
                val totalFrames = (sampleRateHz * clampedDuration).roundToInt().coerceAtLeast(chunkFrames)
                val logRatio = ln(20000.0 / 20.0)
                val gain = dbToLinear(SAFE_CEILING_DBFS)
                val buffer = ShortArray(chunkFrames * 2)
                var phase = 0.0
                var rendered = 0
                val fadeFrames = (sampleRateHz * 0.025f).roundToInt().coerceAtLeast(64)

                while (isActive && rendered < totalFrames) {
                    val framesThisChunk = minOf(chunkFrames, totalFrames - rendered)
                    var lastFreq = 20.0
                    for (i in 0 until framesThisChunk) {
                        val idx = rendered + i
                        val tNorm = idx.toDouble() / totalFrames.toDouble()
                        val freq = 20.0 * kotlin.math.exp(logRatio * tNorm)
                        lastFreq = freq
                        phase += 2.0 * PI * freq / sampleRateHz.toDouble()
                        if (phase > 2.0 * PI) phase -= 2.0 * PI
                        val env = raisedCosineEnvelope(idx, totalFrames, fadeFrames)
                        val sample = (sin(phase) * gain * env * 32767.0).roundToInt()
                            .coerceIn(-32767, 32767).toShort()
                        buffer[i * 2] = sample
                        buffer[i * 2 + 1] = sample
                    }
                    track.write(buffer, 0, framesThisChunk * 2)
                    rendered += framesThisChunk
                    _state.value = _state.value.copy(
                        currentFrequencyHz = lastFreq.toFloat(),
                        progress = (rendered.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f),
                    )
                }
                if (isActive && gen == playbackGeneration) {
                    _state.value = _state.value.copy(
                        mode = DiagnosticTestMode.IDLE,
                        isPlaying = false,
                        progress = 1f,
                        statusMessage = "20 Hz–20 kHz sweep complete.",
                    )
                }
            }
        }
    }

    @Synchronized
    fun startPhaseCheck(variant: PhaseCheckVariant) {
        stop()
        val gen = ++playbackGeneration
        val description = when (variant) {
            PhaseCheckVariant.LEFT_ONLY -> "Playing 440 Hz tone in LEFT channel only."
            PhaseCheckVariant.RIGHT_ONLY -> "Playing 440 Hz tone in RIGHT channel only."
            PhaseCheckVariant.IN_PHASE -> "Playing IN-PHASE (0°) dual-tone — sound should lock tightly in the center."
            PhaseCheckVariant.OUT_OF_PHASE_180 -> "Playing OUT-OF-PHASE (180°) — sound should feel wide, hollow, and diffused."
        }
        _state.value = _state.value.copy(
            mode = DiagnosticTestMode.LR_PHASE_CHECK,
            isPlaying = true,
            phaseVariant = variant,
            currentFrequencyHz = 440f,
            progress = 0f,
            statusMessage = description,
        )
        playbackJob = scope.launch {
            playStreamingTrack(gen) { track, chunkFrames ->
                val pcm = synthesizePhaseCheckPcm(
                    variant = variant,
                    durationSec = 6f,
                    sampleRateHz = sampleRateHz,
                    levelDbfs = SAFE_CEILING_DBFS,
                )
                writePcmWithProgress(track, pcm, chunkFrames)
                if (isActive && gen == playbackGeneration) {
                    _state.value = _state.value.copy(
                        mode = DiagnosticTestMode.IDLE,
                        isPlaying = false,
                        progress = 1f,
                        statusMessage = "${variant.label} check complete.",
                    )
                }
            }
        }
    }

    @Synchronized
    fun startBassRattleTest(frequencyHz: Float) {
        stop()
        val gen = ++playbackGeneration
        val freq = if (frequencyHz.isFinite()) frequencyHz.coerceIn(20f, 120f) else 40f
        _state.value = _state.value.copy(
            mode = DiagnosticTestMode.BASS_RATTLE_TEST,
            isPlaying = true,
            bassRattleFrequencyHz = freq,
            currentFrequencyHz = freq,
            progress = 0f,
            statusMessage = "Testing ${freq.roundToInt()} Hz pure sub-bass — listen for voice-coil rattle or housing buzz.",
        )
        playbackJob = scope.launch {
            playStreamingTrack(gen) { track, chunkFrames ->
                val pcm = synthesizeBassRattleTonePcm(
                    frequencyHz = freq,
                    durationSec = 6f,
                    sampleRateHz = sampleRateHz,
                    levelDbfs = SAFE_CEILING_DBFS,
                )
                writePcmWithProgress(track, pcm, chunkFrames)
                if (isActive && gen == playbackGeneration) {
                    _state.value = _state.value.copy(
                        mode = DiagnosticTestMode.IDLE,
                        isPlaying = false,
                        progress = 1f,
                        statusMessage = "${freq.roundToInt()} Hz bass rattle check complete.",
                    )
                }
            }
        }
    }

    @Synchronized
    fun startNoiseGenerator(color: NoiseColorVariant) {
        stop()
        val gen = ++playbackGeneration
        _state.value = _state.value.copy(
            mode = DiagnosticTestMode.NOISE_GENERATOR,
            isPlaying = true,
            noiseColor = color,
            currentFrequencyHz = 0f,
            progress = 0f,
            statusMessage = "Playing ${color.label} reference noise at -14 dBFS.",
        )
        playbackJob = scope.launch {
            playStreamingTrack(gen) { track, chunkFrames ->
                val pcm = synthesizeNoisePcm(
                    color = color,
                    durationSec = 10f,
                    sampleRateHz = sampleRateHz,
                    levelDbfs = -14f,
                )
                writePcmWithProgress(track, pcm, chunkFrames)
                if (isActive && gen == playbackGeneration) {
                    _state.value = _state.value.copy(
                        mode = DiagnosticTestMode.IDLE,
                        isPlaying = false,
                        progress = 1f,
                        statusMessage = "${color.label} noise playback complete.",
                    )
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        playbackGeneration++
        playbackJob?.cancel()
        playbackJob = null
        val t = activeTrack
        activeTrack = null
        runCatching { t?.pause(); t?.flush(); t?.stop() }
        val cur = _state.value
        if (cur.isPlaying || cur.mode != DiagnosticTestMode.IDLE) {
            _state.value = cur.copy(
                mode = DiagnosticTestMode.IDLE,
                isPlaying = false,
                progress = 0f,
                statusMessage = "Diagnostic signal stopped.",
            )
        }
    }

    private suspend fun writePcmWithProgress(
        track: AudioTrack,
        pcm: ShortArray,
        chunkFrames: Int,
    ) {
        val totalShorts = pcm.size
        val chunkShorts = chunkFrames * 2
        var offset = 0
        while (offset < totalShorts && playbackJob?.isActive == true) {
            val count = minOf(chunkShorts, totalShorts - offset)
            track.write(pcm, offset, count)
            offset += count
            _state.value = _state.value.copy(
                progress = (offset.toFloat() / totalShorts.toFloat()).coerceIn(0f, 1f),
            )
        }
    }

    private suspend fun playStreamingTrack(
        gen: Long,
        block: suspend (track: AudioTrack, chunkFrames: Int) -> Unit,
    ) {
        val safeSr = sampleRateHz.coerceAtLeast(8000)
        val minBufBytes = AudioTrack.getMinBufferSize(
            safeSr,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)
        val bufferBytes = maxOf(minBufBytes * 2, 16384)
        val chunkFrames = (safeSr / 20).coerceAtLeast(1024)
        var track: AudioTrack? = null
        try {
            val created = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(safeSr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = created
            check(created.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack failed to initialize" }
            if (gen != playbackGeneration) return
            activeTrack = created
            created.play()
            block(created, chunkFrames)
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Expected on stop()
        } catch (t: Throwable) {
            if (gen == playbackGeneration) {
                _state.value = _state.value.copy(
                    mode = DiagnosticTestMode.IDLE,
                    isPlaying = false,
                    statusMessage = "Audio playback unavailable: ${t.message ?: "device error"}",
                )
            }
        } finally {
            if (activeTrack === track) activeTrack = null
            try {
                track?.pause()
                track?.flush()
                track?.stop()
                track?.release()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 48000
        const val SAFE_CEILING_DBFS = -12f
        val BASS_RATTLE_FREQUENCIES_HZ = listOf(20f, 30f, 40f, 50f, 60f, 80f, 100f)

        fun dbToLinear(dbfs: Float): Double = 10.0.pow(dbfs.toDouble() / 20.0)

        fun raisedCosineEnvelope(frameIndex: Int, totalFrames: Int, fadeFrames: Int): Double {
            if (fadeFrames <= 0) return 1.0
            return when {
                frameIndex < fadeFrames -> 0.5 * (1.0 - cos(PI * frameIndex.toDouble() / fadeFrames.toDouble()))
                frameIndex > totalFrames - fadeFrames -> {
                    val rem = (totalFrames - frameIndex).coerceAtLeast(0)
                    0.5 * (1.0 - cos(PI * rem.toDouble() / fadeFrames.toDouble()))
                }
                else -> 1.0
            }
        }

        /**
         * Pure-DSP stereo interleaved PCM generator for L/R isolation & 0°/180° phase polarity check.
         * Uses a dual-harmonic warm reference tone (220 Hz + 440 Hz) so phase cancellation is immediately audible.
         */
        fun synthesizePhaseCheckPcm(
            variant: PhaseCheckVariant,
            durationSec: Float = 2f,
            sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
            levelDbfs: Float = SAFE_CEILING_DBFS,
        ): ShortArray {
            val frames = (sampleRateHz * durationSec.coerceIn(0.1f, 10f)).roundToInt()
            val out = ShortArray(frames * 2)
            val gain = dbToLinear(levelDbfs.coerceAtMost(-6f))
            val fadeFrames = (sampleRateHz * 0.02f).roundToInt().coerceAtLeast(32)
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRateHz.toDouble()
                val raw = (0.62 * sin(2.0 * PI * 220.0 * t) + 0.38 * sin(2.0 * PI * 440.0 * t)) *
                    gain * raisedCosineEnvelope(i, frames, fadeFrames)
                val left = when (variant) {
                    PhaseCheckVariant.RIGHT_ONLY -> 0.0
                    else -> raw
                }
                val right = when (variant) {
                    PhaseCheckVariant.LEFT_ONLY -> 0.0
                    PhaseCheckVariant.OUT_OF_PHASE_180 -> -raw
                    else -> raw
                }
                out[i * 2] = (left * 32767.0).roundToInt().coerceIn(-32767, 32767).toShort()
                out[i * 2 + 1] = (right * 32767.0).roundToInt().coerceIn(-32767, 32767).toShort()
            }
            return out
        }

        /**
         * Pure-DSP stereo interleaved pure sine tone for sub-bass rattle / voice-coil rub tests.
         */
        fun synthesizeBassRattleTonePcm(
            frequencyHz: Float,
            durationSec: Float = 2f,
            sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
            levelDbfs: Float = SAFE_CEILING_DBFS,
        ): ShortArray {
            val freq = frequencyHz.coerceIn(20f, 120f).toDouble()
            val frames = (sampleRateHz * durationSec.coerceIn(0.1f, 10f)).roundToInt()
            val out = ShortArray(frames * 2)
            val gain = dbToLinear(levelDbfs.coerceAtMost(-6f))
            val fadeFrames = (sampleRateHz * 0.03f).roundToInt().coerceAtLeast(32)
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRateHz.toDouble()
                val s = sin(2.0 * PI * freq * t) * gain * raisedCosineEnvelope(i, frames, fadeFrames)
                val q = (s * 32767.0).roundToInt().coerceIn(-32767, 32767).toShort()
                out[i * 2] = q
                out[i * 2 + 1] = q
            }
            return out
        }

        /**
         * Pure-DSP stereo interleaved Pink / White / Brown noise generator normalized to target RMS.
         */
        fun synthesizeNoisePcm(
            color: NoiseColorVariant,
            durationSec: Float = 2f,
            sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
            levelDbfs: Float = -14f,
            seed: Long = 0x5EED105L,
        ): ShortArray {
            val frames = (sampleRateHz * durationSec.coerceIn(0.1f, 15f)).roundToInt()
            val mono = DoubleArray(frames)
            val rng = Random(seed)

            // Paul Kellet 7-pole pinking filter state
            var b0 = 0.0
            var b1 = 0.0
            var b2 = 0.0
            var b3 = 0.0
            var b4 = 0.0
            var b5 = 0.0
            var b6 = 0.0
            // Brown noise leaky integrator
            var brown = 0.0

            var sumSq = 0.0
            for (i in 0 until frames) {
                val white = rng.nextDouble(-1.0, 1.0)
                val sample = when (color) {
                    NoiseColorVariant.WHITE -> white
                    NoiseColorVariant.PINK -> {
                        b0 = 0.99886 * b0 + white * 0.0555179
                        b1 = 0.99332 * b1 + white * 0.0750759
                        b2 = 0.96900 * b2 + white * 0.1538520
                        b3 = 0.86650 * b3 + white * 0.3104856
                        b4 = 0.55000 * b4 + white * 0.5329522
                        b5 = -0.7616 * b5 - white * 0.0168980
                        val pink = b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362
                        b6 = white * 0.115926
                        pink * 0.11
                    }
                    NoiseColorVariant.BROWN -> {
                        brown = (brown + 0.02 * white).coerceIn(-1.0, 1.0)
                        brown * 3.2
                    }
                }
                mono[i] = sample
                sumSq += sample * sample
            }

            val rms = kotlin.math.sqrt((sumSq / frames.coerceAtLeast(1)).coerceAtLeast(1e-12))
            val targetRms = dbToLinear(levelDbfs.coerceAtMost(-8f))
            val scale = (targetRms / rms).coerceAtMost(4.0)
            val fadeFrames = (sampleRateHz * 0.02f).roundToInt().coerceAtLeast(32)
            val out = ShortArray(frames * 2)
            for (i in 0 until frames) {
                val env = raisedCosineEnvelope(i, frames, fadeFrames)
                val v = (mono[i] * scale * env).coerceIn(-0.95, 0.95)
                val q = (v * 32767.0).roundToInt().coerceIn(-32767, 32767).toShort()
                out[i * 2] = q
                out[i * 2 + 1] = q
            }
            return out
        }
    }
}
