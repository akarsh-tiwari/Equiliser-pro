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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.equiliser.dsp.audio.dsp.ai.AiRuntimeCoordinator
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.ui.components.OutputPresetCards
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.viewmodel.EquiliserUiState
import com.equiliser.dsp.viewmodel.EquiliserViewModel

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
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    var soundPrompt by remember { mutableStateOf("") }
    var selectedEditableFile by remember { mutableStateOf("hearing_profile.json") }
    var filePreviewJson by remember(selectedEditableFile, state.config) {
        mutableStateOf(viewModel.exportEditableStudioFileJson(selectedEditableFile))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("tab_presets_autoeq_root"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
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
            }
        )

        // 2. Quick Actions Bar (Preset Manager, AutoEq 50+ DB, Community Hub, QR Share, Save)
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
                            text = "ACTIVE PRESET & AUTOEQ",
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
                        Text("AutoEq DB")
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

        // 3. Target Curve Morphing & Reference Match EQ
        val (_, morphLabel) = AiRuntimeCoordinator.targetCurveMorphGains(targetCurveMorphValue)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("target_curve_morph_card"),
            shape = RoundedCornerShape(18.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.28f))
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
                    Text(
                        text = "TARGET CURVE MORPHING",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accentSecondary
                    )
                    Text(
                        text = morphLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Slider(
                    value = targetCurveMorphValue,
                    onValueChange = { viewModel.applyTargetCurveMorph(it) },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = tokens.accentSecondary,
                        activeTrackColor = tokens.accentSecondary,
                        inactiveTrackColor = tokens.elevatedSurface
                    ),
                    modifier = Modifier.testTag("target_curve_morph_slider")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Studio Flat", style = MaterialTheme.typography.labelSmall, color = tokens.textMuted, fontSize = 10.sp)
                    Text("Harman 2018", style = MaterialTheme.typography.labelSmall, color = tokens.textMuted, fontSize = 10.sp)
                    Text("Diffuse Field", style = MaterialTheme.typography.labelSmall, color = tokens.textMuted, fontSize = 10.sp)
                    Text("Bass Club", style = MaterialTheme.typography.labelSmall, color = tokens.textMuted, fontSize = 10.sp)
                }

                Spacer(modifier = Modifier.height(4.dp))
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
                    Text("Reference Match EQ / Import Equalizer APO (.txt)")
                }
            }
        }

        // 4. AI Sound Prompt ("Describe Your Sound")
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ai_sound_prompt_card"),
            shape = RoundedCornerShape(18.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.28f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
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
            shape = RoundedCornerShape(18.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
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
                            color = if (selected) tokens.accentPrimary.copy(alpha = 0.2f) else tokens.elevatedSurface,
                            border = BorderStroke(1.dp, if (selected) tokens.accentPrimary else tokens.borderSubtle)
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

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = tokens.elevatedSurface,
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = filePreviewJson.take(420),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = tokens.textSecondary,
                        modifier = Modifier.padding(10.dp)
                    )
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
