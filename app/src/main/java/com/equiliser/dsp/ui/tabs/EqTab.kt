package com.equiliser.dsp.ui.tabs

import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.R
import com.equiliser.dsp.audio.MusicAiLearningStatus
import com.equiliser.dsp.audio.dsp.eq.ConsoleSlot
import com.equiliser.dsp.audio.dsp.eq.StudioEqConsoleState
import com.equiliser.dsp.audio.dsp.telemetry.BroadcastMeterSnapshot
import com.equiliser.dsp.audio.dsp.telemetry.SignalChainTelemetry
import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqPhaseMode
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.ui.components.BroadcastMeteringSuiteCard
import com.equiliser.dsp.ui.components.EqualizerBandsSection
import com.equiliser.dsp.ui.components.FrequencyResponseGraph
import com.equiliser.dsp.ui.components.ProStudioConsoleBar
import com.equiliser.dsp.ui.components.RoonSignalChainHudCard
import com.equiliser.dsp.ui.components.SpotlightTarget
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.viewmodel.EquiliserUiState
import com.equiliser.dsp.viewmodel.EquiliserViewModel
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

@Composable
fun EqTab(
    state: EquiliserUiState,
    consoleState: StudioEqConsoleState,
    meters: BroadcastMeterSnapshot,
    signalChain: SignalChainTelemetry,
    visualizerFrameFlow: StateFlow<VisualizerFrame>,
    viewModel: EquiliserViewModel,
    view: View,
    onRequestRecordAudioRationale: () -> Unit,
    onRegisterSpotlightTarget: (SpotlightTarget, Rect) -> Unit = { _, _ -> },
    isSimpleMode: Boolean = false,
    onSwitchToProMode: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val activeEqBands = state.config.effectiveEqBands()
    val musicAiLearningStatus by viewModel.musicAiLearningStatusFlow.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("tab_eq_root"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isSimpleMode) {
            // Simple Mode 1: Clean Frequency Curve Preview
            FrequencyResponseGraph(
                bands = activeEqBands,
                bassBoostPercent = state.config.bassBoostPercent,
                effectivePreampDb = state.effectivePreampDb,
                netOutputPeakDb = state.netOutputPeakDb,
                limiterEnabled = state.config.limiterEnabled,
                dspEnabled = state.config.dspEnabled && !consoleState.isHoldBypassActive,
                stageMode = state.config.stageMode,
                selectedBandIndex = state.selectedBandIndex,
                onSelectBand = { viewModel.selectBand(it) },
                autoEqProfileId = state.config.autoEqProfileId,
                subBassPunchPercent = state.config.subBassPunchPercent,
                fidelityEnhancerPercent = state.config.fidelityEnhancerPercent,
                nightModeEnabled = state.config.nightModeEnabled,
                karaokeVocalRemoverEnabled = state.config.karaokeVocalRemoverEnabled,
                karaokeStrengthPercent = state.config.karaokeStrengthPercent,
                visualizerFrameFlow = visualizerFrameFlow,
                isParametricMode = false,
                lockedBandIndices = consoleState.lockedBandIndices,
                onDragStartRecordUndo = { viewModel.recordUndoCheckpoint() },
                onBandDragged = { idx, freq, gain -> viewModel.applyBandDrag(idx, freq, gain) },
                onBandQChanged = { idx, q -> viewModel.setBandQFactor(idx, q) },
                modifier = Modifier.onGloballyPositioned { coords ->
                    onRegisterSpotlightTarget(SpotlightTarget.EQ_GRAPH_AND_TABS, coords.boundsInRoot())
                }
            )

            // Simple Mode 2: Master Tone 3-Band Bass / Mid / Treble
            val bassDb = listOf(0, 1, 2).mapNotNull { state.config.bands.getOrNull(it)?.gainDb }.average().toFloat()
                .takeIf { it.isFinite() } ?: 0f
            val midDb = listOf(3, 4, 5, 6).mapNotNull { state.config.bands.getOrNull(it)?.gainDb }.average().toFloat()
                .takeIf { it.isFinite() } ?: 0f
            val trebleDb = listOf(7, 8, 9).mapNotNull { state.config.bands.getOrNull(it)?.gainDb }.average().toFloat()
                .takeIf { it.isFinite() } ?: 0f

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("simple_master_tone_card"),
                shape = RoundedCornerShape(18.dp),
                color = tokens.cardSurface,
                border = BorderStroke(1.dp, tokens.borderSubtle)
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
                            text = stringResource(R.string.simple_master_tone_title),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accentPrimary
                        )
                        OutlinedButton(
                            onClick = {
                                viewModel.playUiTap(view)
                                viewModel.recordUndoCheckpoint()
                                viewModel.resetAllBandsFlat()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 40.dp)
                                .testTag("simple_reset_flat_btn")
                        ) {
                            Text(stringResource(R.string.btn_reset_flat), style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    SimpleToneSliderRow(
                        label = stringResource(R.string.simple_tone_bass),
                        valueDb = bassDb,
                        testTag = "simple_tone_bass_slider",
                        onChange = { viewModel.setMasterToneBandGroup("bass", it) }
                    )
                    SimpleToneSliderRow(
                        label = stringResource(R.string.simple_tone_mid),
                        valueDb = midDb,
                        testTag = "simple_tone_mid_slider",
                        onChange = { viewModel.setMasterToneBandGroup("mid", it) }
                    )
                    SimpleToneSliderRow(
                        label = stringResource(R.string.simple_tone_treble),
                        valueDb = trebleDb,
                        testTag = "simple_tone_treble_slider",
                        onChange = { viewModel.setMasterToneBandGroup("treble", it) }
                    )
                }
            }

            // Simple Mode 3: Quick Presets Strip
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("simple_quick_presets_card"),
                shape = RoundedCornerShape(18.dp),
                color = tokens.cardSurface,
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.simple_quick_presets_title),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textMuted
                    )
                    val favSet = state.config.favoritePresetIds.toSet()
                    val quickList = (state.allPresets.filter { it.id in favSet } + state.allPresets)
                        .distinctBy { it.id }
                        .take(8)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        quickList.forEach { preset ->
                            val selected = preset.id == state.config.activePresetId
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    viewModel.playUiTap(view)
                                    viewModel.selectPreset(preset.id)
                                },
                                label = {
                                    Text(
                                        text = preset.name.substringBefore(" ("),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.2f),
                                    selectedLabelColor = tokens.accentPrimary,
                                    containerColor = tokens.elevatedSurface,
                                    labelColor = tokens.textPrimary
                                )
                            )
                        }
                    }
                }
            }

            // Simple Mode 4: One-tap AI Adaptive Toggle + Learning Status & Reset
            val aiOn = state.config.aiAdaptivePresetMode || state.config.aiControlMode != AiControlMode.MANUAL_CUSTOM
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("simple_ai_autopilot_card"),
                shape = RoundedCornerShape(18.dp),
                color = tokens.cardSurface,
                border = BorderStroke(
                    1.dp,
                    if (aiOn) tokens.accentSecondary.copy(alpha = 0.5f) else tokens.borderSubtle
                )
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.simple_ai_autopilot_title),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (aiOn) tokens.accentSecondary else tokens.textPrimary
                            )
                            Text(
                                text = when {
                                    !aiOn -> stringResource(R.string.simple_ai_autopilot_desc)
                                    !state.isAudioActuallyPlaying -> stringResource(R.string.ai_standby_waiting)
                                    else -> state.adaptiveModeLabel
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (aiOn && state.isAudioActuallyPlaying) tokens.accentSecondary else tokens.textSecondary
                            )
                        }
                        Switch(
                            checked = aiOn,
                            onCheckedChange = { enable ->
                                viewModel.playUiTap(view)
                                if (enable && !state.permissions.hasRecordAudio) {
                                    onRequestRecordAudioRationale()
                                }
                                viewModel.setAiAdaptivePresetMode(enable)
                                viewModel.setAiControlMode(
                                    if (enable) AiControlMode.AUTONOMOUS_AI_AUTOPILOT else AiControlMode.MANUAL_CUSTOM
                                )
                            },
                            modifier = Modifier.testTag("simple_ai_autopilot_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                                checkedTrackColor = tokens.accentSecondary,
                                uncheckedThumbColor = tokens.textSecondary,
                                uncheckedTrackColor = tokens.elevatedSurface
                            )
                        )
                    }
                    if (aiOn || musicAiLearningStatus.isDeviceProfileActive) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (musicAiLearningStatus.confidencePct > 0) {
                                    stringResource(
                                        R.string.ai_adaptive_learning_status_active,
                                        musicAiLearningStatus.confidencePct,
                                        musicAiLearningStatus.deviceLabel
                                    )
                                } else {
                                    stringResource(
                                        R.string.ai_adaptive_learning_status_warming,
                                        musicAiLearningStatus.deviceLabel
                                    )
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted,
                                maxLines = 1,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            TextButton(
                                onClick = {
                                    viewModel.playUiTap(view)
                                    viewModel.resetLearnedMusicAi()
                                },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("simple_reset_learned_music_ai_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.ai_adaptive_reset_button),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.accentSecondary
                                )
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    viewModel.playUiTap(view)
                    onSwitchToProMode()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eq_switch_to_pro_btn")
            ) {
                Text(stringResource(R.string.cta_open_pro_eq), style = MaterialTheme.typography.labelSmall)
            }
            return@Column
        }

        // Pro Mode 1: Roon-Style Live Signal-Chain Telemetry HUD
        RoonSignalChainHudCard(telemetry = signalChain)

        // Pro Mode 2: Interactive Frequency Response Graph (Direct Drag Freq/Gain, Pinch Q, Per-Band Lock)
        FrequencyResponseGraph(
            bands = activeEqBands,
            bassBoostPercent = state.config.bassBoostPercent,
            effectivePreampDb = state.effectivePreampDb,
            netOutputPeakDb = state.netOutputPeakDb,
            limiterEnabled = state.config.limiterEnabled,
            dspEnabled = state.config.dspEnabled && !consoleState.isHoldBypassActive,
            stageMode = state.config.stageMode,
            selectedBandIndex = state.selectedBandIndex,
            onSelectBand = { viewModel.selectBand(it) },
            autoEqProfileId = state.config.autoEqProfileId,
            subBassPunchPercent = state.config.subBassPunchPercent,
            fidelityEnhancerPercent = state.config.fidelityEnhancerPercent,
            nightModeEnabled = state.config.nightModeEnabled,
            karaokeVocalRemoverEnabled = state.config.karaokeVocalRemoverEnabled,
            karaokeStrengthPercent = state.config.karaokeStrengthPercent,
            visualizerFrameFlow = visualizerFrameFlow,
            isParametricMode = consoleState.isParametricMode,
            lockedBandIndices = consoleState.lockedBandIndices,
            onDragStartRecordUndo = { viewModel.recordUndoCheckpoint() },
            onBandDragged = { idx, freq, gain -> viewModel.applyBandDrag(idx, freq, gain) },
            onBandQChanged = { idx, q -> viewModel.setBandQFactor(idx, q) },
            modifier = Modifier.onGloballyPositioned { coords ->
                onRegisterSpotlightTarget(SpotlightTarget.EQ_GRAPH_AND_TABS, coords.boundsInRoot())
            }
        )

        // 3. Pro Studio Console Bar (Undo/Redo, Per-Band Lock, PEQ/Graphic, Console A/B/C/D, Hold-to-Bypass)
        ProStudioConsoleBar(
            consoleState = consoleState,
            selectedBandIndex = state.selectedBandIndex,
            onUndo = {
                viewModel.playUiTap(view)
                viewModel.undoEqChange()
            },
            onRedo = {
                viewModel.playUiTap(view)
                viewModel.redoEqChange()
            },
            onToggleBandLock = { idx ->
                viewModel.playUiTap(view)
                viewModel.toggleBandLock(idx)
            },
            onToggleParametricMode = { parametric ->
                viewModel.playUiTap(view)
                viewModel.setParametricMode(parametric)
            },
            onSelectConsoleSlot = { slot: ConsoleSlot ->
                viewModel.playUiTap(view)
                viewModel.selectConsoleSlot(slot)
            },
            onSaveConsoleSlot = { slot: ConsoleSlot ->
                viewModel.playUiTap(view)
                viewModel.saveConsoleSlot(slot)
            },
            onCrossfadeDurationChange = { ms -> viewModel.setCrossfadeDurationMs(ms) },
            onHoldBypassChanged = { active -> viewModel.setHoldBypassActive(active) }
        )

        // 4. AI 3-Mode Switch (AI Adaptive / Manual Custom / Hybrid Guided AI)
        AiThreeModeSwitchCard(
            activeMode = state.config.aiControlMode,
            adaptiveModeLabel = state.adaptiveModeLabel,
            learningStatus = musicAiLearningStatus,
            onSelectMode = { mode ->
                viewModel.playUiTap(view)
                if (mode != AiControlMode.MANUAL_CUSTOM && !state.permissions.hasRecordAudio) {
                    onRequestRecordAudioRationale()
                }
                viewModel.setAiControlMode(mode)
            },
            onResetLearnedMusicAi = {
                viewModel.playUiTap(view)
                viewModel.resetLearnedMusicAi()
            }
        )

        // 5. Studio Preamp & Auto-Headroom Card
        StudioPreampCard(
            preampDb = state.config.preampDb,
            effectivePreampDb = state.effectivePreampDb,
            autoPreamp = state.config.autoPreamp,
            onPreampChange = { viewModel.setPreampDb(it) },
            onToggleAutoPreamp = {
                viewModel.playUiTap(view)
                viewModel.setAutoPreamp(it)
            }
        )

        // 5b. Pro 16-Band Parametric EQ & Phase Mode Selector
        ProPeqAndPhaseCard(
            proPeqEnabled = state.config.proPeqEnabled,
            phaseMode = state.config.phaseMode,
            onToggleProPeq = {
                viewModel.playUiTap(view)
                viewModel.setProPeqEnabled(it)
            },
            onSelectPhaseMode = {
                viewModel.playUiTap(view)
                viewModel.setPhaseMode(it)
            }
        )

        // 6. 10-Band ISO / 16-Band Pro Parametric Equalizer Sliders & Q-Factor Controls
        EqualizerBandsSection(
            bands = activeEqBands,
            selectedBandIndex = state.selectedBandIndex,
            stageMode = state.config.stageMode,
            dspEnabled = state.config.dspEnabled && !consoleState.isHoldBypassActive,
            onSelectBand = { viewModel.selectBand(it) },
            onBandGainChange = { idx, db -> viewModel.setBandGain(idx, db) },
            onBandQChange = { idx, q -> viewModel.setBandQFactor(idx, q) },
            onStageModeChange = { mode -> viewModel.setStageMode(mode) },
            onResetFlat = {
                viewModel.recordUndoCheckpoint()
                viewModel.resetAllBandsFlat()
            },
            onBandFilterTypeChange = { idx, ft ->
                viewModel.playUiTap(view)
                viewModel.setBandFilterType(idx, ft)
            }
        )

        // 7. Broadcast Metering Suite (LUFS, True Peak dBTP, GR dB, Clipping, DR, L/R Phase)
        BroadcastMeteringSuiteCard(meters = meters)
    }
}

@Composable
private fun ProPeqAndPhaseCard(
    proPeqEnabled: Boolean,
    phaseMode: EqPhaseMode,
    onToggleProPeq: (Boolean) -> Unit,
    onSelectPhaseMode: (EqPhaseMode) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pro_peq_phase_card"),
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
                        text = "16-BAND PRO PEQ & PHASE ENGINE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = if (proPeqEnabled) "16 log-spaced bands • Peak / Shelf / Notch / HPF / LPF" else "10 ISO bands • Classic Studio Graphic/PEQ",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
                Switch(
                    checked = proPeqEnabled,
                    onCheckedChange = onToggleProPeq,
                    modifier = Modifier.testTag("pro_peq_16_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                        checkedTrackColor = tokens.accentPrimary,
                        uncheckedThumbColor = tokens.textSecondary,
                        uncheckedTrackColor = tokens.elevatedSurface
                    )
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EqPhaseMode.entries.forEach { mode ->
                    val selected = phaseMode == mode
                    Surface(
                        onClick = { onSelectPhaseMode(mode) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("phase_mode_${mode.name.lowercase()}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) tokens.accentPrimary.copy(alpha = 0.20f) else tokens.elevatedSurface,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) tokens.accentPrimary else tokens.borderSubtle
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = mode.title,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) tokens.accentPrimary else tokens.textPrimary
                            )
                        }
                    }
                }
            }

            if (phaseMode == EqPhaseMode.LINEAR_PHASE_FFT) {
                Text(
                    text = "Linear-phase FFT runs in native core-dsp; Android AudioFX system sessions fall back to minimum-phase IIR.",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )
            }
        }
    }
}

@Composable
private fun AiThreeModeSwitchCard(
    activeMode: AiControlMode,
    adaptiveModeLabel: String,
    learningStatus: MusicAiLearningStatus,
    onSelectMode: (AiControlMode) -> Unit,
    onResetLearnedMusicAi: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ai_three_mode_switch_card"),
        shape = RoundedCornerShape(18.dp),
        color = tokens.cardSurface,
        border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.32f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "AI ADAPTIVE 3-MODE ENGINE",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accentSecondary,
                    letterSpacing = 0.7.sp
                )
                Text(
                    text = adaptiveModeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val modes = listOf(
                    AiControlMode.AUTONOMOUS_AI_AUTOPILOT to "AI Adaptive",
                    AiControlMode.MANUAL_CUSTOM to "Manual",
                    AiControlMode.HYBRID_GUIDED_AI to "Hybrid AI"
                )
                modes.forEach { (mode, shortLabel) ->
                    val selected = activeMode == mode
                    Surface(
                        onClick = { onSelectMode(mode) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("ai_mode_${mode.name.lowercase()}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) tokens.accentSecondary.copy(alpha = 0.22f) else tokens.elevatedSurface,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) tokens.accentSecondary else tokens.borderSubtle
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = shortLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) tokens.accentSecondary else tokens.textPrimary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = activeMode.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )

            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (learningStatus.confidencePct > 0) {
                        stringResource(
                            R.string.ai_adaptive_learning_status_active,
                            learningStatus.confidencePct,
                            learningStatus.deviceLabel
                        )
                    } else {
                        stringResource(
                            R.string.ai_adaptive_learning_status_warming,
                            learningStatus.deviceLabel
                        )
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                TextButton(
                    onClick = onResetLearnedMusicAi,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("reset_learned_music_ai_button")
                ) {
                    Text(
                        text = stringResource(R.string.ai_adaptive_reset_button),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun StudioPreampCard(
    preampDb: Float,
    effectivePreampDb: Float,
    autoPreamp: Boolean,
    onPreampChange: (Float) -> Unit,
    onToggleAutoPreamp: (Boolean) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("studio_preamp_card"),
        shape = RoundedCornerShape(18.dp),
        color = tokens.cardSurface,
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PREAMP & HEADROOM",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Manual %+.1f dB • Effective %+.1f dB",
                            preampDb,
                            effectivePreampDb
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = tokens.accentPrimary
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Auto-Trim",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Switch(
                        checked = autoPreamp,
                        onCheckedChange = onToggleAutoPreamp,
                        modifier = Modifier.testTag("auto_preamp_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                            checkedTrackColor = tokens.accentPrimary,
                            uncheckedThumbColor = tokens.textSecondary,
                            uncheckedTrackColor = tokens.elevatedSurface
                        )
                    )
                }
            }
            Slider(
                value = preampDb,
                onValueChange = onPreampChange,
                valueRange = DspConstants.MIN_PREAMP_DB..DspConstants.MAX_PREAMP_DB,
                colors = SliderDefaults.colors(
                    thumbColor = tokens.accentPrimary,
                    activeTrackColor = tokens.accentPrimary,
                    inactiveTrackColor = tokens.elevatedSurface
                ),
                modifier = Modifier.testTag("studio_preamp_slider")
            )
        }
    }
}

@Composable
private fun SimpleToneSliderRow(
    label: String,
    valueDb: Float,
    testTag: String,
    onChange: (Float) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = tokens.textPrimary
            )
            Text(
                text = String.format(Locale.US, "%+.1f dB", valueDb),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = tokens.accentPrimary
            )
        }
        Slider(
            value = valueDb.coerceIn(-12f, 12f),
            onValueChange = onChange,
            valueRange = -12f..12f,
            modifier = Modifier.testTag(testTag),
            colors = SliderDefaults.colors(
                thumbColor = tokens.accentPrimary,
                activeTrackColor = tokens.accentPrimary,
                inactiveTrackColor = tokens.elevatedSurface
            )
        )
    }
}
