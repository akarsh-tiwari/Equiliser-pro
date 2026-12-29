package com.equiliser.dsp.ui.tabs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.audio.calibration.ReferenceMatchCapturePhase
import com.equiliser.dsp.audio.calibration.TargetCurveAnchor
import com.equiliser.dsp.audio.calibration.TargetCurveMorphEngine
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.preset.AutoEqDatabase
import com.equiliser.dsp.ui.components.OutputPresetCards
import com.equiliser.dsp.ui.components.SpotlightTarget
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.viewmodel.EquiliserUiState
import com.equiliser.dsp.viewmodel.EquiliserViewModel
import java.util.Locale

@Composable
fun PresetsAutoEqTab(
    state: EquiliserUiState,
    targetCurveMorphValue: Float,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View,
    onOpenPresetManager: () -> Unit,
    onOpenCommunityHub: () -> Unit,
    onOpenAutoEqCatalog: () -> Unit,
    onOpenBluetoothSheet: () -> Unit,
    onOpenSavePresetDialog: () -> Unit,
    onShareActivePreset: (EqPreset) -> Unit,
    onImportEqProDialog: () -> Unit,
    onPickAutoEqTxt: () -> Unit,
    onOpenAudiogramSheet: () -> Unit = {},
    onOpenMicCalibrationSheet: () -> Unit = {},
    onRegisterSpotlightTarget: (SpotlightTarget, Rect) -> Unit = { _, _ -> },
    isSimpleMode: Boolean = false,
    onSwitchToProMode: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val morphState by viewModel.targetCurveMorphState.collectAsStateWithLifecycle()
    val referenceMatchState by viewModel.referenceMatchEqState.collectAsStateWithLifecycle()
    val btSuggestion by viewModel.btAutoEqSuggestion.collectAsStateWithLifecycle()
    val activeHearingProfile by viewModel.activeHearingProfile.collectAsStateWithLifecycle()

    var soundPrompt by remember { mutableStateOf("") }
    var selectedEditableFile by remember { mutableStateOf("hearing_profile.json") }
    var filePreviewJson by remember(selectedEditableFile, state.config, activeHearingProfile) {
        mutableStateOf(viewModel.exportEditableStudioFileJson(selectedEditableFile))
    }
    var jsonValidationError by remember(selectedEditableFile) { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("tab_presets_autoeq_root"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. Bluetooth Auto-Suggest AutoEq Match Banner (825+ Models)
        btSuggestion?.let { suggested ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bt_autoeq_suggestion_banner"),
                shape = RoundedCornerShape(18.dp),
                color = AccentEmerald.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "BLUETOOTH HEADPHONE DETECTED — AUTOEQ MATCH",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = AccentEmerald
                    )
                    Text(
                        text = "${suggested.brand} ${suggested.model} (${suggested.category})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                viewModel.playUiTap(view)
                                viewModel.applySuggestedBtAutoEq()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("apply_bt_autoeq_suggestion_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                        ) {
                            Text("Apply AutoEq", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.playUiTap(view)
                                viewModel.dismissBtAutoEqSuggestion()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("dismiss_bt_autoeq_suggestion_btn")
                        ) {
                            Text("Dismiss")
                        }
                    }
                }
            }
        }

        // 1. AutoEq Browser + Quick Output Profile Cards
        OutputPresetCards(
            activePresetId = state.config.activePresetId,
            onSelectPreset = {
                viewModel.playUiTap(view)
                viewModel.selectPreset(it)
            },
            onOpenAutoEq = {
                viewModel.playUiTap(view)
                onOpenAutoEqCatalog()
            },
            onOpenBluetooth = {
                viewModel.playUiTap(view)
                onOpenBluetoothSheet()
            },
            connectedOutputProfile = state.connectedOutput.profile,
            activeAutoEqProfileId = state.config.autoEqProfileId,
            modifier = Modifier.onGloballyPositioned { coords ->
                onRegisterSpotlightTarget(SpotlightTarget.OUTPUT_PRESETS_STRIP, coords.boundsInRoot())
            }
        )

        // 2. Quick Actions Bar (Preset Manager, AutoEq 800+ DB, Community Hub, QR Share, Save)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ACTIVE PRESET & AUTOEQ (${AutoEqDatabase.profiles.size} MODELS)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textMuted
                        )
                        Text(
                            text = state.activePreset?.name ?: "Custom Studio Curve",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        if (state.activeAutoEqProfile != null) {
                            Text(
                                text = "AutoEq: ${state.activeAutoEqProfile.brand} ${state.activeAutoEqProfile.model}",
                                style = MaterialTheme.typography.labelSmall,
                                color = AccentEmerald
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenPresetManager()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("open_preset_manager_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = tokens.accentPrimary)
                    ) {
                        Text("Presets", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenAutoEqCatalog()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("open_autoeq_browser_btn")
                    ) {
                        Text("AutoEq ${AutoEqDatabase.profiles.size}")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenCommunityHub()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("open_community_hub_btn")
                    ) {
                        Text("Hub")
                    }
                }

                if (isSimpleMode) {
                    Button(
                        onClick = {
                            viewModel.playUiTap(view)
                            if (state.isPreviewPlaying) {
                                viewModel.stopPresetPreview()
                            } else {
                                viewModel.triggerPresetPreview()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("simple_audio_preview_btn"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isPreviewPlaying) AccentAmber else tokens.accentSecondary
                        )
                    ) {
                        Text(
                            if (state.isPreviewPlaying) "Stop Audio Preview" else "Preview Sound (2.5s)",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onSwitchToProMode()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("presets_switch_to_pro_btn")
                    ) {
                        Text(
                            "Switch to Pro Mode (Target Morph, Audiogram, Mic Sweep)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                viewModel.playUiTap(view)
                                onOpenSavePresetDialog()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("save_custom_preset_btn")
                        ) {
                            Text("Save")
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.playUiTap(view)
                                state.activePreset?.let(onShareActivePreset)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("qr_share_preset_btn")
                        ) {
                            Text("QR Share")
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.playUiTap(view)
                                onImportEqProDialog()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("import_eqpro_btn")
                        ) {
                            Text("Import")
                        }
                    }
                }
            }
        }

        if (isSimpleMode) {
            return@Column
        }

        // 3. Flagship Target Curve Morphing Panel (Harman 2019 <-> IEF Neutral <-> Diffuse Field <-> B&K 5128 + Tilt + Bass Shelf)
        val morphResult = remember(morphState) { TargetCurveMorphEngine.computeOffsets(morphState) }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("target_curve_morph_card"),
            shape = RoundedCornerShape(18.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.34f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "TARGET CURVE MORPHING (PRO)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accentSecondary
                        )
                        Text(
                            text = "${morphResult.label} • Unity Trim ${String.format(Locale.US, "%+.1f", morphResult.unityPreampTrimDb)} dB",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textPrimary
                        )
                    }
                    Switch(
                        checked = morphState.enabled,
                        onCheckedChange = {
                            viewModel.playUiTap(view)
                            viewModel.setTargetCurveMorphEnabled(it)
                        },
                        modifier = Modifier.testTag("target_curve_morph_switch")
                    )
                }

                // 4 Target Curve Anchor Chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TargetCurveAnchor.entries.forEach { anchor ->
                        val isNear = kotlin.math.abs(morphState.morphPosition - anchor.morphPosition) < 0.14f && morphState.enabled
                        Surface(
                            onClick = {
                                viewModel.playUiTap(view)
                                viewModel.selectTargetCurveAnchor(anchor)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("target_anchor_${anchor.id}"),
                            shape = RoundedCornerShape(10.dp),
                            color = if (isNear) tokens.accentSecondary.copy(alpha = 0.22f) else tokens.elevatedSurface,
                            border = BorderStroke(1.dp, if (isNear) tokens.accentSecondary else tokens.borderSubtle)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = anchor.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isNear) tokens.accentSecondary else tokens.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Slider(
                    value = morphState.morphPosition,
                    onValueChange = { viewModel.setTargetCurveMorphPosition(it) },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = tokens.accentSecondary,
                        activeTrackColor = tokens.accentSecondary,
                        inactiveTrackColor = tokens.elevatedSurface
                    ),
                    modifier = Modifier.testTag("target_curve_morph_slider")
                )

                // Real-Time Tilt (-2..+2 dB/oct) & Bass Shelf (-6..+9 dB)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = String.format(Locale.US, "Tilt: %+.1f dB/oct", morphState.tiltDbPerOctave),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textSecondary
                        )
                        Slider(
                            value = morphState.tiltDbPerOctave,
                            onValueChange = { viewModel.setTargetCurveTilt(it) },
                            valueRange = -2f..2f,
                            modifier = Modifier.testTag("target_curve_tilt_slider")
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = String.format(Locale.US, "Bass Shelf: %+.1f dB", morphState.bassShelfDb),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textSecondary
                        )
                        Slider(
                            value = morphState.bassShelfDb,
                            onValueChange = { viewModel.setTargetCurveBassShelf(it) },
                            valueRange = -6f..9f,
                            modifier = Modifier.testTag("target_curve_bass_shelf_slider")
                        )
                    }
                }

                // 10-Second Reference Track "Auto-Master" Match EQ Workflow
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tokens.elevatedSurface,
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reference_match_eq_panel")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "REFERENCE TRACK \"AUTO-MASTER\" MATCH EQ (10s)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = AccentEmerald
                        )
                        Text(
                            text = referenceMatchState.summaryText,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        if (referenceMatchState.phase == ReferenceMatchCapturePhase.CAPTURING_REFERENCE) {
                            LinearProgressIndicator(
                                progress = { referenceMatchState.progressFraction.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = AccentEmerald
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            when (referenceMatchState.phase) {
                                ReferenceMatchCapturePhase.CAPTURING_REFERENCE -> {
                                    OutlinedButton(
                                        onClick = { viewModel.cancelReferenceMatchCapture() },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("cancel_ref_match_btn")
                                    ) {
                                        Text("Cancel Capture (${referenceMatchState.elapsedSeconds}s/10s)")
                                    }
                                }
                                ReferenceMatchCapturePhase.READY_TO_APPLY -> {
                                    Button(
                                        onClick = {
                                            viewModel.playUiTap(view)
                                            viewModel.applyReferenceMatchEq()
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("apply_ref_match_eq_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                                    ) {
                                        Text("Apply Match EQ", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.startReferenceMatchCapture() },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("recapture_ref_match_btn")
                                    ) {
                                        Text("Recapture")
                                    }
                                }
                                else -> {
                                    Button(
                                        onClick = {
                                            viewModel.playUiTap(view)
                                            viewModel.startReferenceMatchCapture()
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("start_ref_match_capture_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = tokens.accentSecondary)
                                    ) {
                                        Text("Capture 10s Reference", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.playUiTap(view)
                                            viewModel.resetTargetCurveMorph()
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("reset_target_morph_btn")
                                    ) {
                                        Text("Reset")
                                    }
                                }
                            }
                        }
                    }
                }

                // 60s Audiogram & Opt-in 5s Mic Calibration Launchers
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenAudiogramSheet()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("open_audiogram_wizard_btn")
                    ) {
                        Text("60s L/R Audiogram", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenMicCalibrationSheet()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("open_mic_calibration_btn")
                    ) {
                        Text("5s Mic Calibrate", fontWeight = FontWeight.SemiBold)
                    }
                }

                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        onPickAutoEqTxt()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("reference_match_eq_btn")
                ) {
                    Text("Import Equalizer APO / AutoEq (.txt)")
                }
            }
        }

        // 4. AI Sound Prompt ("Describe Your Sound")
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ai_sound_prompt_card"),
            shape = RoundedCornerShape(16.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "AI SOUND PROMPT — DESCRIBE YOUR SOUND",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accentPrimary
                )
                OutlinedTextField(
                    value = soundPrompt,
                    onValueChange = { soundPrompt = it },
                    placeholder = {
                        Text("e.g. Warm Bollywood vocals with deep 808 bass & crisp acoustic guitar")
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_sound_prompt_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.playUiTap(view)
                            viewModel.applyAiSoundPrompt(soundPrompt)
                        },
                        enabled = soundPrompt.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("apply_ai_sound_prompt_btn")
                    ) {
                        Text("Synthesize EQ Curve")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            soundPrompt = "Warm vocals, deep sub-bass punch, smooth de-essed treble"
                            viewModel.applyAiSoundPrompt(soundPrompt)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sample_ai_prompt_btn")
                    ) {
                        Text("Try Warm Vocal")
                    }
                }
            }
        }

        // 5. Editable Studio Profile Files (hearing_profile.json, .eqpro, ai_rules.json)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("editable_studio_files_card"),
            shape = RoundedCornerShape(16.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "EDITABLE STUDIO PROFILE FILES",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("hearing_profile.json", ".eqpro", "ai_rules.json").forEach { fileName ->
                        val selected = selectedEditableFile == fileName
                        Surface(
                            onClick = {
                                viewModel.playUiTap(view)
                                selectedEditableFile = fileName
                                filePreviewJson = viewModel.exportEditableStudioFileJson(fileName)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("editable_file_${fileName.replace('.', '_')}"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.elevatedSurface,
                            border = BorderStroke(1.dp, if (selected) tokens.accentPrimary.copy(alpha = 0.55f) else tokens.borderSubtle)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = fileName,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) tokens.accentPrimary else tokens.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                val editorLabel = when (selectedEditableFile) {
                    "hearing_profile.json" -> "Edit hearing_profile.json (10 ISO dB HL thresholds per ear)"
                    "ai_rules.json" -> "Edit ai_rules.json (vocalPriority, tightBass, maxBassBoostDb, naturalRules)"
                    else -> "Edit .eqpro preset JSON (name, preampDb, 10 ISO bands)"
                }
                OutlinedTextField(
                    value = filePreviewJson,
                    onValueChange = {
                        filePreviewJson = it
                        jsonValidationError = null
                    },
                    label = { Text(editorLabel) },
                    textStyle = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        color = tokens.textPrimary
                    ),
                    minLines = 6,
                    maxLines = 12,
                    isError = jsonValidationError != null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hearing_profile_json_editor")
                )

                jsonValidationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("hearing_profile_json_error")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.playUiTap(view)
                            val result: Result<Any> = when (selectedEditableFile) {
                                "hearing_profile.json" -> viewModel.importEditableHearingProfileJson(filePreviewJson)
                                "ai_rules.json" -> viewModel.importEditableAiRulesJson(filePreviewJson)
                                else -> viewModel.importEditableEqProJson(filePreviewJson)
                            }
                            result.onSuccess {
                                jsonValidationError = null
                                filePreviewJson = viewModel.exportEditableStudioFileJson(selectedEditableFile)
                            }.onFailure { ex ->
                                jsonValidationError = ex.message ?: "Invalid $selectedEditableFile format"
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("save_hearing_profile_json_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                    ) {
                        Text("Validate & Apply", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            jsonValidationError = null
                            filePreviewJson = viewModel.exportEditableStudioFileJson(selectedEditableFile)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("reset_hearing_profile_json_btn")
                    ) {
                        Text("Reload")
                    }
                }

                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText(selectedEditableFile, filePreviewJson))
                        viewModel.showBanner("Copied $selectedEditableFile to clipboard")
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("copy_editable_file_btn")
                ) {
                    Text("Copy $selectedEditableFile JSON")
                }
            }
        }
    }
}
