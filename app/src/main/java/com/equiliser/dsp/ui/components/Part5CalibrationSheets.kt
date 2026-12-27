package com.equiliser.dsp.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.equiliser.dsp.audio.HearingProfile
import com.equiliser.dsp.audio.calibration.AudioDiagnosticEngine
import com.equiliser.dsp.audio.calibration.AudiogramEar
import com.equiliser.dsp.audio.calibration.AudiogramTestUiState
import com.equiliser.dsp.audio.calibration.DiagnosticTestMode
import com.equiliser.dsp.audio.calibration.DiagnosticUiState
import com.equiliser.dsp.audio.calibration.EarSealQuality
import com.equiliser.dsp.audio.calibration.MicCalibrationMode
import com.equiliser.dsp.audio.calibration.MicCalibrationUiState
import com.equiliser.dsp.audio.calibration.NoiseColorVariant
import com.equiliser.dsp.audio.calibration.PhaseCheckVariant
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 60-Second Personalized L/R Ear Audiogram Test Sheet.
 * Drives pure-tone L/R isolated tones and writes directly to `hearing_profile.json`
 * feeding independent `postEqLeft` & `postEqRight` DSP channels.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudiogramWizardSheet(
    state: AudiogramTestUiState,
    hearingProfile: HearingProfile,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onAdjustLevel: (Float) -> Unit,
    onSetLevel: (Float) -> Unit,
    onReplayTone: () -> Unit,
    onConfirmStep: () -> Unit,
    onToggleProfileEnabled: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = LocalEquiliserTokens.current
    DisposableEffect(Unit) {
        onDispose { onStop() }
    }

    ModalBottomSheet(
        onDismissRequest = {
            onStop()
            onDismiss()
        },
        containerColor = tokens.cardSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .navigationBarsPadding()
                .testTag("audiogram_wizard_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "60s PERSONALIZED L/R AUDIOGRAM",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                    )
                    Text(
                        text = "Independent postEqLeft / postEqRight • hearing_profile.json",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary,
                    )
                }
                Switch(
                    checked = hearingProfile.enabled,
                    onCheckedChange = onToggleProfileEnabled,
                    modifier = Modifier.testTag("audiogram_profile_enabled_switch"),
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (state.isRunning) {
                                "${state.currentEar.label} • ${state.currentFrequencyHz} Hz"
                            } else if (state.isCompleted) {
                                "Audiogram Saved"
                            } else {
                                "Ready (12 Pure-Tone Steps)"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (state.currentEar == AudiogramEar.LEFT) tokens.accentPrimary else tokens.accentSecondary,
                        )
                        Text(
                            text = "Step ${state.stepNumber}/${state.totalSteps} • ${state.elapsedSeconds}s",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textMuted,
                        )
                    }

                    LinearProgressIndicator(
                        progress = {
                            if (state.isCompleted) 1f
                            else if (!state.isRunning) 0f
                            else (state.stepNumber.toFloat() / state.totalSteps.toFloat()).coerceIn(0f, 1f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = tokens.accentPrimary,
                        trackColor = tokens.cardSurface,
                    )

                    Text(
                        text = state.statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary,
                    )

                    if (state.isRunning) {
                        Text(
                            text = String.format(Locale.US, "Threshold Level: %.0f dB HL", state.currentLevelDbHl),
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary,
                        )
                        Slider(
                            value = state.currentLevelDbHl,
                            onValueChange = onSetLevel,
                            valueRange = 0f..75f,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentPrimary,
                                activeTrackColor = tokens.accentPrimary,
                            ),
                            modifier = Modifier.testTag("audiogram_level_slider"),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { onAdjustLevel(-5f) },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("audiogram_quieter_btn"),
                            ) {
                                Text("-5 dB")
                            }
                            OutlinedButton(
                                onClick = onReplayTone,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("audiogram_replay_btn"),
                            ) {
                                Text("Replay")
                            }
                            OutlinedButton(
                                onClick = { onAdjustLevel(5f) },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("audiogram_louder_btn"),
                            ) {
                                Text("+5 dB")
                            }
                        }
                        Button(
                            onClick = onConfirmStep,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("audiogram_confirm_step_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                        ) {
                            Text("I Barely Hear It — Next", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = if (state.isRunning) onStop else onStart,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("audiogram_start_stop_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isRunning) AccentAmber else tokens.accentPrimary,
                    ),
                ) {
                    Text(if (state.isRunning) "Stop Test" else "Start 60s Audiogram", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        onStop()
                        onDismiss()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("audiogram_close_btn"),
                ) {
                    Text("Close")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

/**
 * Opt-In 5-Second Mic-Assisted Speaker, Room & Ear-Seal Calibration Sheet.
 * Requests RECORD_AUDIO strictly on user opt-in before running the 5s Farina log sweep.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MicCalibrationSheet(
    state: MicCalibrationUiState,
    onSelectMode: (MicCalibrationMode) -> Unit,
    onStartSweep: () -> Unit,
    onCancelSweep: () -> Unit,
    onApplyCorrectivePeq: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = LocalEquiliserTokens.current
    val context = LocalContext.current
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            onStartSweep()
        }
    }

    DisposableEffect(Unit) {
        onDispose { onCancelSweep() }
    }

    ModalBottomSheet(
        onDismissRequest = {
            onCancelSweep()
            onDismiss()
        },
        containerColor = tokens.cardSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .navigationBarsPadding()
                .testTag("mic_calibration_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "OPT-IN MIC ACOUSTIC CALIBRATION (5s SWEEP)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary,
            )
            Text(
                text = "Plays a 5-second 20 Hz–20 kHz sweep and measures reflections locally on-device. Audio is never recorded or uploaded.",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MicCalibrationMode.entries.forEach { mode ->
                    val selected = state.selectedMode == mode
                    Surface(
                        onClick = { onSelectMode(mode) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mic_mode_${mode.name.lowercase()}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) tokens.accentPrimary.copy(alpha = 0.2f) else tokens.elevatedSurface,
                        border = BorderStroke(1.dp, if (selected) tokens.accentPrimary else tokens.borderSubtle),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = when (mode) {
                                    MicCalibrationMode.SPEAKER_RESONANCE -> "Speaker"
                                    MicCalibrationMode.ROOM_MODES -> "Room Modes"
                                    MicCalibrationMode.EAR_SEAL_CHECK -> "Ear-Seal"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) tokens.accentPrimary else tokens.textPrimary,
                            )
                        }
                    }
                }
            }

            Text(
                text = state.selectedMode.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary,
            )

            if (state.isRunning) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tokens.elevatedSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Sweeping: ${state.currentSweepHz} Hz (${(state.progressFraction * 100).roundToInt()}%)",
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accentPrimary,
                        )
                        LinearProgressIndicator(
                            progress = { state.progressFraction.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = tokens.accentPrimary,
                        )
                    }
                }
            }

            state.errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = AccentAmber,
                )
            }

            state.result?.let { res ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tokens.elevatedSurface,
                    border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = res.summary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = AccentEmerald,
                        )
                        if (res.earSealQuality != EarSealQuality.NOT_TESTED) {
                            Text(
                                text = "Ear-Seal Status: ${res.earSealQuality.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textPrimary,
                            )
                        }
                        res.detectedIssues.take(4).forEach { issue ->
                            Text(
                                text = "• ${issue.description} -> ${String.format(Locale.US, "%+.1f", issue.suggestedCorrectionDb)} dB",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary,
                            )
                        }
                        Button(
                            onClick = {
                                onApplyCorrectivePeq()
                                onDismiss()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mic_apply_peq_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                        ) {
                            Text("Apply Corrective PEQ Filters", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        if (state.isRunning) {
                            onCancelSweep()
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                onStartSweep()
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mic_start_sweep_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isRunning) AccentAmber else tokens.accentPrimary,
                    ),
                ) {
                    Text(
                        if (state.isRunning) "Cancel Sweep" else "Start 5-Second Sweep",
                        fontWeight = FontWeight.Bold,
                    )
                }
                OutlinedButton(
                    onClick = {
                        onCancelSweep()
                        onDismiss()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mic_close_btn"),
                ) {
                    Text("Close")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

/**
 * Headphone & Speaker Diagnostic Suite Sheet:
 *  - 20 Hz–20 kHz Frequency Sweep
 *  - L/R Isolation & 0° / 180° Phase Polarity Check
 *  - Stepped Bass Rattle / Voice-Coil Distortion Test (20–100 Hz)
 *  - Pink / White / Brown Reference Noise Generator
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticTesterSheet(
    state: DiagnosticUiState,
    onStartSweep: () -> Unit,
    onStartPhaseCheck: (PhaseCheckVariant) -> Unit,
    onStartBassRattle: (Float) -> Unit,
    onStartNoise: (NoiseColorVariant) -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = LocalEquiliserTokens.current
    DisposableEffect(Unit) {
        onDispose { onStop() }
    }

    ModalBottomSheet(
        onDismissRequest = {
            onStop()
            onDismiss()
        },
        containerColor = tokens.cardSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .navigationBarsPadding()
                .testTag("diagnostic_tester_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "HEADPHONE & SPEAKER DIAGNOSTICS",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                    )
                    Text(
                        text = state.statusMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary,
                    )
                }
                if (state.isPlaying) {
                    Button(
                        onClick = onStop,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("diag_stop_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentAmber),
                    ) {
                        Text("Stop", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (state.isPlaying) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tokens.elevatedSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val readout = if (state.currentFrequencyHz > 0f) {
                            "${state.mode.label} • ${state.currentFrequencyHz.roundToInt()} Hz"
                        } else {
                            "${state.mode.label} • ${state.noiseColor.label}"
                        }
                        Text(
                            text = readout,
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = AccentEmerald,
                        )
                        LinearProgressIndicator(
                            progress = { state.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = AccentEmerald,
                        )
                    }
                }
            }

            // 1. 20 Hz - 20 kHz Sweep
            Button(
                onClick = onStartSweep,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("diag_start_sweep_btn"),
                colors = ButtonDefaults.buttonColors(containerColor = tokens.accentPrimary),
            ) {
                Text("Play 20 Hz – 20 kHz Logarithmic Sweep", fontWeight = FontWeight.Bold)
            }

            // 2. L/R & Phase Polarity Check
            Text(
                text = "L/R ISOLATION & PHASE POLARITY",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(PhaseCheckVariant.LEFT_ONLY, PhaseCheckVariant.RIGHT_ONLY).forEach { variant ->
                    OutlinedButton(
                        onClick = { onStartPhaseCheck(variant) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("diag_phase_${variant.name.lowercase()}"),
                    ) {
                        Text(variant.label)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(PhaseCheckVariant.IN_PHASE, PhaseCheckVariant.OUT_OF_PHASE_180).forEach { variant ->
                    OutlinedButton(
                        onClick = { onStartPhaseCheck(variant) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("diag_phase_${variant.name.lowercase()}"),
                    ) {
                        Text(variant.label)
                    }
                }
            }

            // 3. Bass Rattle / Distortion Stepped Pure Tones
            Text(
                text = "BASS RATTLE & VOICE-COIL DISTORTION TEST",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AudioDiagnosticEngine.BASS_RATTLE_FREQUENCIES_HZ.take(4).forEach { hz ->
                    val active = state.isPlaying && state.mode == DiagnosticTestMode.BASS_RATTLE_TEST &&
                        state.bassRattleFrequencyHz == hz
                    OutlinedButton(
                        onClick = { onStartBassRattle(hz) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("diag_rattle_${hz.toInt()}"),
                    ) {
                        Text("${hz.toInt()}Hz", fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AudioDiagnosticEngine.BASS_RATTLE_FREQUENCIES_HZ.drop(4).forEach { hz ->
                    OutlinedButton(
                        onClick = { onStartBassRattle(hz) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("diag_rattle_${hz.toInt()}"),
                    ) {
                        Text("${hz.toInt()}Hz")
                    }
                }
            }

            // 4. Pink / White / Brown Noise Generator
            Text(
                text = "REFERENCE NOISE GENERATOR (-14 dBFS)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NoiseColorVariant.entries.forEach { color ->
                    OutlinedButton(
                        onClick = { onStartNoise(color) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("diag_noise_${color.name.lowercase()}"),
                    ) {
                        Text(color.name.lowercase().replaceFirstChar { it.uppercaseChar() })
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    onStop()
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("diag_close_btn"),
            ) {
                Text("Close Diagnostic Suite")
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
