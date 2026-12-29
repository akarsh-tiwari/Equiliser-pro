package com.equiliser.dsp.audio.calibration

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.equiliser.dsp.model.DspConstants
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class MicCalibrationMode(val title: String, val subtitle: String) {
    SPEAKER_RESONANCE(
        title = "Speaker Resonance",
        subtitle = "Detects phone/Bluetooth speaker cabinet peaks & harsh midrange resonances."
    ),
    ROOM_MODES(
        title = "Room Acoustics",
        subtitle = "Detects 40–300 Hz room standing waves & boomy desk reflections."
    ),
    EAR_SEAL_CHECK(
        title = "Ear-Seal Leak Test",
        subtitle = "Measures sub-bass seal retention (<100 Hz) to detect ear-tip leaks."
    )
}

enum class EarSealQuality(val label: String) {
    NOT_TESTED("Not Tested"),
    OPTIMAL("Optimal Acoustic Seal"),
    MODERATE_LEAK("Moderate Sub-Bass Leak"),
    SEVERE_LEAK("Poor Ear-Tip Seal (Try Larger Tips)")
}

data class MicCalibrationIssue(
    val frequencyHz: Int,
    val measuredDeltaDb: Float,
    val suggestedCorrectionDb: Float,
    val description: String
)

data class MicCalibrationResult(
    val mode: MicCalibrationMode,
    val measuredIsoDb: List<Float>,
    val correctiveIsoGainsDb: List<Float>,
    val detectedIssues: List<MicCalibrationIssue>,
    val earSealQuality: EarSealQuality,
    val recommendedHighPassHz: Float,
    val summary: String
)

data class MicCalibrationUiState(
    val isRunning: Boolean = false,
    val selectedMode: MicCalibrationMode = MicCalibrationMode.SPEAKER_RESONANCE,
    val progressFraction: Float = 0f,
    val currentSweepHz: Int = 20,
    val result: MicCalibrationResult? = null,
    val errorMessage: String? = null
)

/**
 * Opt-in 5-Second Mic-Assisted Speaker, Room & Ear-Seal Calibration Engine.
 * Generates a logarithmic 20 Hz – 20 kHz sine sweep, records microphone response ONLY when
 * explicitly triggered by the user with RECORD_AUDIO permission, and solves corrective PEQ filters.
 */
class MicAcousticCalibrationEngine(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sweepJob: Job? = null
    @Volatile
    private var activeRecorder: AudioRecord? = null
    @Volatile
    private var activeTrack: AudioTrack? = null

    private val _state = MutableStateFlow(MicCalibrationUiState())
    val state: StateFlow<MicCalibrationUiState> = _state.asStateFlow()

    fun selectMode(mode: MicCalibrationMode) {
        if (!_state.value.isRunning) {
            _state.value = _state.value.copy(selectedMode = mode, errorMessage = null)
        }
    }

    fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    @Synchronized
    fun startFiveSecondSweep(onResultReady: (MicCalibrationResult) -> Unit = {}) {
        if (_state.value.isRunning) return
        if (!hasRecordPermission()) {
            _state.value = _state.value.copy(
                errorMessage = "Microphone permission is required for opt-in acoustic sweep calibration."
            )
            return
        }
        val mode = _state.value.selectedMode
        sweepJob?.cancel()
        sweepJob = scope.launch {
            _state.value = _state.value.copy(
                isRunning = true,
                progressFraction = 0f,
                currentSweepHz = 20,
                errorMessage = null
            )

            val sweepPcm = generateLogSineSweepPcm(
                durationSec = SWEEP_DURATION_SEC,
                startHz = 20.0,
                endHz = 20000.0,
                sampleRate = SAMPLE_RATE
            )
            val captured = FloatArray(sweepPcm.size)
            var capturedFrames = 0

            val captureResult = runCatching {
                val recBufBytes = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)
                val playBufBytes = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                val recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    recBufBytes * 2
                )
                activeRecorder = recorder
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(max(playBufBytes, sweepPcm.size * 2))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                activeTrack = track

                try {
                    check(recorder.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord failed to initialize" }
                    check(track.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack failed to initialize" }
                    track.write(sweepPcm, 0, sweepPcm.size)
                    recorder.startRecording()
                    track.play()

                    val chunk = ShortArray(2048)
                    val totalTarget = sweepPcm.size
                    val lnStart = ln(20.0)
                    val lnEnd = ln(20000.0)
                    while (isActive && capturedFrames < totalTarget) {
                        val toRead = min(chunk.size, totalTarget - capturedFrames)
                        val read = recorder.read(chunk, 0, toRead)
                        if (read <= 0) break
                        for (i in 0 until read) {
                            captured[capturedFrames + i] = chunk[i] / 32768f
                        }
                        capturedFrames += read
                        val frac = (capturedFrames.toFloat() / totalTarget.toFloat()).coerceIn(0f, 1f)
                        val hz = exp(lnStart + frac * (lnEnd - lnStart)).roundToInt().coerceIn(20, 20000)
                        _state.value = _state.value.copy(progressFraction = frac, currentSweepHz = hz)
                    }
                } finally {
                    if (activeTrack === track) activeTrack = null
                    if (activeRecorder === recorder) activeRecorder = null
                    runCatching { track.stop() }
                    runCatching { track.release() }
                    runCatching { recorder.stop() }
                    runCatching { recorder.release() }
                }
            }

            if (captureResult.isFailure || capturedFrames < SAMPLE_RATE) {
                _state.value = _state.value.copy(
                    isRunning = false,
                    progressFraction = 0f,
                    errorMessage = "Acoustic sweep capture could not access audio hardware (${captureResult.exceptionOrNull()?.message ?: "insufficient samples"})."
                )
                return@launch
            }

            val analysis = analyzeCapturedSweep(
                capturedPcm = captured.copyOf(capturedFrames),
                sampleRate = SAMPLE_RATE,
                mode = mode
            )
            _state.value = _state.value.copy(
                isRunning = false,
                progressFraction = 1f,
                currentSweepHz = 20000,
                result = analysis,
                errorMessage = null
            )
            onResultReady(analysis)
        }
    }

    @Synchronized
    fun cancelSweep() {
        sweepJob?.cancel()
        sweepJob = null
        val t = activeTrack
        activeTrack = null
        val r = activeRecorder
        activeRecorder = null
        runCatching { t?.pause(); t?.flush(); t?.stop() }
        runCatching { r?.stop() }
        _state.value = _state.value.copy(isRunning = false, progressFraction = 0f)
    }

    companion object {
        const val SAMPLE_RATE = 48000
        const val SWEEP_DURATION_SEC = 5.0

        /**
         * Generates a 5-second Farina-style logarithmic sine sweep (20 Hz -> 20 kHz)
         * at -14 dBFS with 50 ms Tukey anti-click taper.
         */
        fun generateLogSineSweepPcm(
            durationSec: Double = SWEEP_DURATION_SEC,
            startHz: Double = 20.0,
            endHz: Double = 20000.0,
            sampleRate: Int = SAMPLE_RATE
        ): ShortArray {
            val totalSamples = (durationSec * sampleRate).roundToInt().coerceAtLeast(sampleRate)
            val out = ShortArray(totalSamples)
            val k = durationSec / ln(endHz / startHz)
            val fadeSamples = (sampleRate * 0.05).roundToInt().coerceAtLeast(64)
            val amplitude = 0.20 // -14 dBFS safe speaker/earphone level

            for (n in 0 until totalSamples) {
                val t = n.toDouble() / sampleRate.toDouble()
                val phase = 2.0 * PI * startHz * k * (exp(t / k) - 1.0)
                val env = when {
                    n < fadeSamples -> 0.5 * (1.0 - cos(PI * n / fadeSamples))
                    n > totalSamples - fadeSamples -> 0.5 * (1.0 - cos(PI * (totalSamples - n) / fadeSamples))
                    else -> 1.0
                }
                val s = (sin(phase) * amplitude * env * 32767.0)
                    .roundToInt()
                    .coerceIn(-32767, 32767)
                    .toShort()
                out[n] = s
            }
            return out
        }

        /**
         * Pure-DSP sweep transfer-function analyzer.
         * Slices the 5-second log sweep into the 10 ISO time-frequency windows, computes RMS energy
         * per band (dB relative to midrange 500 Hz - 2 kHz reference), identifies speaker peaks,
         * room standing-wave modes, or ear-seal sub-bass leaks, and solves corrective PEQ filters.
         */
        fun analyzeCapturedSweep(
            capturedPcm: FloatArray,
            sampleRate: Int = SAMPLE_RATE,
            mode: MicCalibrationMode = MicCalibrationMode.SPEAKER_RESONANCE
        ): MicCalibrationResult {
            val total = capturedPcm.size
            if (total < 16) {
                return MicCalibrationResult(
                    mode = mode,
                    measuredIsoDb = List(10) { 0f },
                    correctiveIsoGainsDb = List(10) { 0f },
                    detectedIssues = emptyList(),
                    earSealQuality = EarSealQuality.NOT_TESTED,
                    recommendedHighPassHz = 20f,
                    summary = "Insufficient sweep audio captured."
                )
            }
            val lnMin = ln(20.0)
            val lnMax = ln(20000.0)
            val span = lnMax - lnMin

            val measuredDb = FloatArray(10)
            for (band in 0 until 10) {
                val fc = DspConstants.ISO_FREQUENCIES[band].toDouble()
                val lowHz = max(20.0, fc / 1.414)
                val highHz = min(20000.0, fc * 1.414)
                val startIdx = (((ln(lowHz) - lnMin) / span) * total).roundToInt().coerceIn(0, total - 1)
                val endIdx = (((ln(highHz) - lnMin) / span) * total).roundToInt().coerceIn(startIdx + 1, total)
                var sqSum = 0.0
                for (i in startIdx until endIdx) {
                    val raw = capturedPcm[i].toDouble()
                    val v = if (raw.isFinite()) raw else 0.0
                    sqSum += v * v
                }
                val rms = sqrt(sqSum / max(1, endIdx - startIdx).toDouble()).coerceAtLeast(1e-6)
                val db = (20.0 * log10(rms)).toFloat()
                measuredDb[band] = if (db.isFinite()) db else -120f
            }

            // Normalize relative to 500 Hz, 1 kHz, 2 kHz midrange reference
            val rawMidRef = (measuredDb[4] + measuredDb[5] + measuredDb[6]) / 3f
            val midRef = if (rawMidRef.isFinite()) rawMidRef else 0f
            val relativeDb = FloatArray(10) { idx ->
                val d = measuredDb[idx] - midRef
                if (d.isFinite()) ((d * 10f).roundToInt() / 10f) else 0f
            }

            val corrective = FloatArray(10)
            val issues = ArrayList<MicCalibrationIssue>()
            var sealQuality = EarSealQuality.NOT_TESTED
            var recHpf = 20f

            when (mode) {
                MicCalibrationMode.SPEAKER_RESONANCE -> {
                    for (i in 0 until 10) {
                        val delta = relativeDb[i]
                        val freq = DspConstants.ISO_FREQUENCIES[i].toInt()
                        if (delta > 3.0f && i >= 2) {
                            val cut = (-(delta - 1.5f) * 0.72f).coerceIn(-7.5f, -1.0f)
                            corrective[i] = (cut * 10f).roundToInt() / 10f
                            issues.add(
                                MicCalibrationIssue(
                                    frequencyHz = freq,
                                    measuredDeltaDb = delta,
                                    suggestedCorrectionDb = corrective[i],
                                    description = "Cabinet/driver resonance peak (+${String.format(java.util.Locale.US, "%.1f", delta)} dB @ ${freq} Hz)"
                                )
                            )
                        } else if (delta < -4.5f && i in 3..8) {
                            val lift = (-(delta + 2.5f) * 0.45f).coerceIn(0.5f, 4.0f)
                            corrective[i] = (lift * 10f).roundToInt() / 10f
                        }
                    }
                    // Detect small speaker low-end roll-off -> recommend protective excursion HPF
                    if (relativeDb[0] < -10.0f && relativeDb[1] < -6.0f) {
                        recHpf = 75f
                        corrective[0] = -3.0f
                        issues.add(
                            MicCalibrationIssue(
                                frequencyHz = 62,
                                measuredDeltaDb = relativeDb[1],
                                suggestedCorrectionDb = -3.0f,
                                description = "Small speaker sub-bass roll-off — 75 Hz excursion guard recommended"
                            )
                        )
                    }
                }

                MicCalibrationMode.ROOM_MODES -> {
                    // Focus standing-wave mode cuts on 31..500 Hz (indices 0..4)
                    for (i in 0..4) {
                        val delta = relativeDb[i]
                        val freq = DspConstants.ISO_FREQUENCIES[i].toInt()
                        if (delta > 2.8f) {
                            val cut = (-(delta - 1.0f) * 0.78f).coerceIn(-8.0f, -1.2f)
                            corrective[i] = (cut * 10f).roundToInt() / 10f
                            issues.add(
                                MicCalibrationIssue(
                                    frequencyHz = freq,
                                    measuredDeltaDb = delta,
                                    suggestedCorrectionDb = corrective[i],
                                    description = "Room standing-wave mode (+${String.format(java.util.Locale.US, "%.1f", delta)} dB @ ${freq} Hz)"
                                )
                            )
                        }
                    }
                    // Mild high-frequency reflection absorption compensation
                    if (relativeDb[8] > 3.5f) {
                        corrective[8] = (-min(4.0f, (relativeDb[8] - 2.0f) * 0.6f) * 10f).roundToInt() / 10f
                    }
                }

                MicCalibrationMode.EAR_SEAL_CHECK -> {
                    val subBassAvg = (relativeDb[0] + relativeDb[1]) / 2f
                    sealQuality = when {
                        subBassAvg >= -3.5f -> EarSealQuality.OPTIMAL
                        subBassAvg >= -9.0f -> EarSealQuality.MODERATE_LEAK
                        else -> EarSealQuality.SEVERE_LEAK
                    }
                    if (sealQuality != EarSealQuality.OPTIMAL) {
                        val boost31 = ((-subBassAvg - 2.0f) * 0.35f).coerceIn(1.0f, 4.5f)
                        val boost62 = ((-subBassAvg - 2.0f) * 0.28f).coerceIn(0.8f, 3.5f)
                        corrective[0] = (boost31 * 10f).roundToInt() / 10f
                        corrective[1] = (boost62 * 10f).roundToInt() / 10f
                        issues.add(
                            MicCalibrationIssue(
                                frequencyHz = 31,
                                measuredDeltaDb = subBassAvg,
                                suggestedCorrectionDb = corrective[0],
                                description = "${sealQuality.label} (${String.format(java.util.Locale.US, "%.1f", subBassAvg)} dB sub-bass retention)"
                            )
                        )
                    }
                }
            }

            val summary = when {
                mode == MicCalibrationMode.EAR_SEAL_CHECK -> "${sealQuality.label} • ${issues.size} adjustment(s) generated."
                issues.isEmpty() -> "${mode.title}: Response is well balanced within ±3 dB."
                else -> "${mode.title}: Detected ${issues.size} acoustic anomaly(ies) & generated corrective PEQ."
            }

            return MicCalibrationResult(
                mode = mode,
                measuredIsoDb = relativeDb.toList(),
                correctiveIsoGainsDb = corrective.toList(),
                detectedIssues = issues,
                earSealQuality = sealQuality,
                recommendedHighPassHz = recHpf,
                summary = summary
            )
        }
    }
}
