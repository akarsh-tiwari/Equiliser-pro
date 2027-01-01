package com.equiliser.dsp.ui.tabs

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.R
import com.equiliser.dsp.audio.dsp.telemetry.BroadcastMeterSnapshot
import com.equiliser.dsp.audio.dsp.telemetry.SignalChainTelemetry
import com.equiliser.dsp.audio.mic.EchoTestState
import com.equiliser.dsp.audio.mic.LiveMicAudioDeviceOption
import com.equiliser.dsp.audio.mic.LiveMicDeviceRoleBadge
import com.equiliser.dsp.audio.mic.LiveMicEngine
import com.equiliser.dsp.audio.mic.LiveMicRuntimeSnapshot
import com.equiliser.dsp.audio.mic.LiveMicSafetyStatus
import com.equiliser.dsp.model.LiveMicBufferProfile
import com.equiliser.dsp.model.LiveMicCapsulePreference
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicInputSource
import com.equiliser.dsp.model.LiveMicMusicDuckMode
import com.equiliser.dsp.model.LiveMicPresetId
import com.equiliser.dsp.model.LiveMicReverbRoom
import com.equiliser.dsp.model.LiveMicVolumeButtonMode
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.ui.components.BroadcastMeteringSuiteCard
import com.equiliser.dsp.ui.components.LiveVisualizerCard
import com.equiliser.dsp.ui.components.RoonSignalChainHudCard
import com.equiliser.dsp.ui.components.StudioCard
import com.equiliser.dsp.ui.components.StudioPrecisionSlider
import com.equiliser.dsp.ui.components.StudioSegmentedControl
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.ui.theme.rememberReducedMotionEnabled
import com.equiliser.dsp.viewmodel.EquiliserUiState
import com.equiliser.dsp.viewmodel.EquiliserViewModel
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Hardware-grade Pro Live Mic Stage & Broadcast Console (Studio Obsidian).
 *
 * Completely isolated from Music / EQ Mode while reusing Studio primitives, Roon Signal Chain HUD,
 * Broadcast Metering Suite, and the 60 FPS Live Spectrum Visualizer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProLiveMicConsole(
    state: EquiliserUiState,
    runtime: LiveMicRuntimeSnapshot,
    meters: BroadcastMeterSnapshot,
    signalChain: SignalChainTelemetry,
    visualizerFrameFlow: StateFlow<VisualizerFrame>,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View,
    isSimpleMode: Boolean,
    onRequestRecordAudioRationale: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val config = state.config.liveMicConfig
    val hasMicPerm = state.permissions.hasRecordAudio
    val aiTelemetry by viewModel.liveMicAiTelemetryFlow.collectAsStateWithLifecycle()
    val divineBedState by viewModel.liveMicDivineBedState.collectAsStateWithLifecycle()
    val recorderState by viewModel.liveMicRecorderState.collectAsStateWithLifecycle()
    val recordings by viewModel.liveMicRecordings.collectAsStateWithLifecycle()
    val vaultPlaybackState by viewModel.liveMicVaultPlaybackState.collectAsStateWithLifecycle()
    val calibrationState by viewModel.liveMicCalibrationState.collectAsStateWithLifecycle()
    val echoTestState by viewModel.liveMicEchoTestState.collectAsStateWithLifecycle()
    var manualProRackExpanded by remember { mutableStateOf(false) }
    val showProRack = !isSimpleMode || manualProRackExpanded

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("pro_live_mic_console"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. Permission Readiness Strip (shown ONLY when Overlay or Full-Screen Intent is missing)
        LiveMicPermissionReadinessStrip(
            permissions = state.permissions,
            context = context,
            viewModel = viewModel,
            view = view
        )

        // A. Live Route & Safety Banner Card
        LiveMicRouteAndSafetyCard(
            state = state,
            config = config,
            runtime = runtime,
            hasMicPerm = hasMicPerm,
            context = context,
            viewModel = viewModel,
            view = view,
            onRequestRecordAudioRationale = onRequestRecordAudioRationale
        )

        // B. Hero Stage Deck (ON AIR, PTT, Cough/Mute, Anti-Howl Reset, Real-Time LED Meters)
        HeroStageDeckCard(
            config = config,
            runtime = runtime,
            hasMicPerm = hasMicPerm,
            viewModel = viewModel,
            view = view,
            onRequestRecordAudioRationale = onRequestRecordAudioRationale
        )

        // B2. Compact Live AI & Acoustic Telemetry Pill (VAD, Notches, AEC ms, AGC dB, REC, Divine Bed, Mic AI % + Reset)
        LiveMicAiTelemetryPillCard(
            runtime = runtime,
            aiTelemetry = aiTelemetry,
            recorderState = recorderState,
            divineBedState = divineBedState,
            viewModel = viewModel,
            view = view
        )

        // B3. 4 One-Tap Smart Mic Modes + 3-Second "Auto-Calibrate Speaker & Room" Wizard
        LiveMicSmartModesAndCalibrateCard(
            config = config,
            calibration = calibrationState,
            viewModel = viewModel,
            view = view
        )

        // B4. Stage Divine Bed (Zero-Copyright Offline Divine & Stage Synth + Custom SAF Loop + Auto-Ducking)
        StageDivineBedCard(
            config = config,
            bedState = divineBedState,
            context = context,
            viewModel = viewModel,
            view = view
        )

        // B5. Studio Background Voice Recorder & Enhanced Voice Vault
        StudioVoiceRecorderCard(
            config = config,
            runtime = runtime,
            recorderState = recorderState,
            recordings = recordings,
            playbackState = vaultPlaybackState,
            context = context,
            viewModel = viewModel,
            view = view
        )

        // C. 8 One-Tap Industry Vocal Preset Chips
        LiveMicPresetsCard(
            activePresetId = config.activePresetId,
            onSelectPreset = { preset ->
                viewModel.playUiTap(view)
                viewModel.selectLiveMicPreset(preset)
            }
        )

        // C2. Pro Auto AI Adaptive, Permanent Zero-Echo Shield, Crowd Rejector & Far-Field Whisper Pickup
        ProAiAndZeroEchoCard(
            config = config,
            runtime = runtime,
            echoTestState = echoTestState,
            viewModel = viewModel,
            view = view
        )

        // C3. Pocket Mode (Earphone Mic -> BT Speaker), Side Volume Buttons, Lock-Screen HUD, Smart Music & 5-Hr Battery
        StageOpsPocketAndBatteryCard(
            state = state,
            config = config,
            runtime = runtime,
            context = context,
            viewModel = viewModel,
            view = view
        )

        // D. Core Voice Power & Bass Controls (Visible in BOTH Simple & Pro Modes)
        CoreVoicePowerCard(
            config = config,
            viewModel = viewModel,
            view = view
        )

        // Simple Mode disclosure button to expand/collapse the full Pro Vocal Rack
        if (isSimpleMode) {
            OutlinedButton(
                onClick = {
                    viewModel.playUiTap(view)
                    manualProRackExpanded = !manualProRackExpanded
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("live_mic_toggle_pro_rack_btn"),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (manualProRackExpanded) tokens.accentPrimary else tokens.borderSubtle
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (manualProRackExpanded) {
                        tokens.accentPrimary.copy(alpha = 0.12f)
                    } else {
                        tokens.cardSurface
                    },
                    contentColor = if (manualProRackExpanded) tokens.accentPrimary else tokens.textPrimary
                )
            ) {
                Icon(
                    imageVector = AppIcons.Tune,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        if (manualProRackExpanded) R.string.live_mic_hide_pro_rack
                        else R.string.live_mic_open_pro_rack
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // E. Pro Mastering Rack (Auto-expanded in Pro Mode, optional drawer in Simple Mode)
        AnimatedVisibility(visible = showProRack) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("live_mic_pro_rack"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // E1. Roon-Style Signal Path HUD
                RoonSignalChainHudCard(telemetry = signalChain)

                // E2. 5-Band Dedicated Vocal Parametric EQ
                VocalParametricEqCard(
                    config = config,
                    viewModel = viewModel,
                    view = view
                )

                // E3. Automatic Feedback Destroyer (AFD) & Acoustic Protection
                FeedbackDestroyerCard(
                    config = config,
                    runtime = runtime,
                    viewModel = viewModel,
                    view = view
                )

                // E4. Noise Gate, Neural Denoiser & Vocal Dynamics
                VocalDynamicsCard(
                    config = config,
                    runtime = runtime,
                    viewModel = viewModel,
                    view = view
                )

                // E5. Stereo Reverb, Stage Delay/Echo & Widener Designer
                SpatialReverbEchoCard(
                    config = config,
                    viewModel = viewModel,
                    view = view
                )

                // E6. Hardware Mic Capsule & Low-Latency Buffer Selector
                HardwareCapsuleAndBufferCard(
                    config = config,
                    viewModel = viewModel,
                    view = view
                )

                // E7. Live Voice Spectrum Visualizer & Broadcast Metering Suite
                LiveVisualizerCard(
                    frameFlow = visualizerFrameFlow,
                    enabled = state.config.visualizerEnabled,
                    style = state.config.visualizerStyle,
                    palette = state.config.visualizerPalette,
                    sensitivity = state.config.visualizerSensitivity,
                    smoothing = state.config.visualizerSmoothing,
                    hasRecordAudioPermission = hasMicPerm,
                    syntheticFallback = state.config.visualizerSyntheticFallback,
                    onSyntheticFallbackChange = { viewModel.setVisualizerSyntheticFallback(it) },
                    onToggleEnabled = { viewModel.setVisualizerEnabled(it) },
                    onSelectStyle = { viewModel.setVisualizerStyle(it) },
                    onSelectPalette = { viewModel.setVisualizerPalette(it) },
                    onSensitivityChange = { viewModel.setVisualizerSensitivity(it) },
                    onSmoothingChange = { viewModel.setVisualizerSmoothing(it) },
                    onRequestAudioPermission = onRequestRecordAudioRationale,
                    onUiTap = { viewModel.playUiTap(it) }
                )

                BroadcastMeteringSuiteCard(meters = meters)
            }
        }
    }
}

@Composable
private fun LiveMicRouteAndSafetyCard(
    state: EquiliserUiState,
    config: LiveMicConfig,
    runtime: LiveMicRuntimeSnapshot,
    hasMicPerm: Boolean,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View,
    onRequestRecordAudioRationale: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val inputDevices by viewModel.liveMicInputDevices.collectAsStateWithLifecycle()
    val outputDevices by viewModel.liveMicOutputDevices.collectAsStateWithLifecycle()
    var showInputPicker by remember { mutableStateOf(false) }
    var showOutputPicker by remember { mutableStateOf(false) }

    val isBtCallOnly = runtime.safetyStatus == LiveMicSafetyStatus.BLOCKED_BT_CALL_ONLY_NO_MEDIA
    val isBuiltInSpeaker = LiveMicEngine.isBuiltInPhoneSpeaker(state.connectedOutput) ||
        runtime.safetyStatus == LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD ||
        runtime.safetyStatus == LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE
    val showSafetyGuardCard = isBuiltInSpeaker || isBtCallOnly
    val sampleRateKhz = (runtime.sampleRateHz / 1000f)
    val effectiveLatencyMs = if (runtime.captureToRenderLatencyMs > 0.1f) {
        runtime.captureToRenderLatencyMs
    } else {
        runtime.estimatedLatencyMs
    }
    val latencyLabel = if (runtime.isOnAir && effectiveLatencyMs > 0.1f) {
        String.format(Locale.US, "Latency: %.0f ms", effectiveLatencyMs)
    } else {
        "Latency: -- ms"
    }
    val statusAccent = when {
        !hasMicPerm -> AccentAmber
        runtime.isOnAir && runtime.isMuted -> AccentAmber
        runtime.isOnAir && runtime.isTransmittingAudio -> AccentCoralRed
        runtime.safetyStatus == LiveMicSafetyStatus.READY_EXTERNAL_SPEAKER -> AccentEmerald
        runtime.safetyStatus == LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE -> AccentAmber
        else -> AccentCoralRed
    }

    StudioCard(modifier = Modifier.testTag("live_mic_route_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.SpeakerPhone,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.live_mic_route_header),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.7.sp
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = statusAccent.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = when {
                            runtime.isOnAir && runtime.isMuted -> stringResource(R.string.live_mic_badge_muted)
                            runtime.isOnAir -> stringResource(R.string.live_mic_badge_on_air)
                            else -> stringResource(R.string.live_mic_badge_off_air)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = statusAccent,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            // 3-tile Live Route Telemetry strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RouteTelemetryTile(
                    label = stringResource(R.string.live_mic_input_capsule),
                    primary = runtime.activeInputCapsuleName,
                    secondary = String.format(Locale.US, "%.0f kHz • Mono", sampleRateKhz),
                    accent = tokens.accentPrimary,
                    modifier = Modifier.weight(1.1f)
                )
                RouteTelemetryTile(
                    label = stringResource(R.string.live_mic_dsp_latency),
                    primary = latencyLabel,
                    secondary = when {
                        runtime.isOnAir && runtime.droppedStaleBlocks > 0L ->
                            "Dropped: ${runtime.droppedStaleBlocks}"
                        config.lowLatencyMode -> "Low Latency"
                        runtime.audioBufferUnderrunCount > 0 -> "XRun: ${runtime.audioBufferUnderrunCount}"
                        else -> "A2DP Normal"
                    },
                    accent = when {
                        !runtime.isOnAir -> tokens.accentSecondary
                        effectiveLatencyMs <= 100f -> AccentEmerald
                        effectiveLatencyMs <= 350f -> AccentAmber
                        else -> AccentCoralRed
                    },
                    modifier = Modifier.weight(0.95f)
                )
                RouteTelemetryTile(
                    label = stringResource(R.string.live_mic_speaker_output),
                    primary = runtime.activeOutputRouteName,
                    secondary = when {
                        isBtCallOnly -> "Calls Only"
                        isBuiltInSpeaker -> "Internal"
                        else -> "External PA"
                    },
                    accent = if (showSafetyGuardCard) AccentAmber else AccentEmerald,
                    modifier = Modifier.weight(1.05f)
                )
            }

            // Low Latency mode toggle (bypasses heavy non-essential stages & tightens buffers)
            StudioToggleRow(
                title = stringResource(R.string.live_mic_low_latency_title),
                subtitle = stringResource(R.string.live_mic_low_latency_desc),
                checked = config.lowLatencyMode,
                onCheckedChange = { enabled ->
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicLowLatencyMode(enabled)
                },
                switchTestTag = "live_mic_low_latency_switch",
                accentColor = AccentEmerald
            )

            // Manual Earphone/Mic (Input) + Speaker (Output) selector buttons
            val selectedInputLabel = remember(config.preferredInputDeviceKey, inputDevices, runtime.activeInputCapsuleName) {
                if (config.preferredInputDeviceKey.isBlank()) {
                    runtime.activeInputCapsuleName
                } else {
                    inputDevices.firstOrNull { it.deviceKey == config.preferredInputDeviceKey }?.displayName
                        ?: runtime.activeInputCapsuleName
                }
            }
            val selectedOutputLabel = remember(config.preferredOutputDeviceKey, outputDevices, runtime.activeOutputRouteName) {
                if (config.preferredOutputDeviceKey.isBlank()) {
                    runtime.activeOutputRouteName
                } else {
                    outputDevices.firstOrNull { it.deviceKey == config.preferredOutputDeviceKey }?.displayName
                        ?: runtime.activeOutputRouteName
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        viewModel.refreshLiveMicAudioDevices()
                        showInputPicker = true
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 54.dp)
                        .testTag("live_mic_select_input_btn"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    border = BorderStroke(
                        width = if (config.preferredInputDeviceKey.isNotBlank()) 1.5.dp else 1.dp,
                        color = tokens.accentPrimary.copy(
                            alpha = if (config.preferredInputDeviceKey.isNotBlank()) 0.85f else 0.50f
                        )
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (config.preferredInputDeviceKey.isNotBlank()) {
                            tokens.accentPrimary.copy(alpha = 0.12f)
                        } else {
                            Color.Transparent
                        },
                        contentColor = tokens.accentPrimary
                    )
                ) {
                    Icon(
                        imageVector = AppIcons.Headphones,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(
                        horizontalAlignment = Alignment.Start,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.live_mic_select_earphone_mic),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = selectedInputLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        viewModel.refreshLiveMicAudioDevices()
                        showOutputPicker = true
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 54.dp)
                        .testTag("live_mic_select_output_btn"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    border = BorderStroke(
                        width = if (config.preferredOutputDeviceKey.isNotBlank()) 1.5.dp else 1.dp,
                        color = AccentEmerald.copy(
                            alpha = if (config.preferredOutputDeviceKey.isNotBlank()) 0.85f else 0.55f
                        )
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (config.preferredOutputDeviceKey.isNotBlank()) {
                            AccentEmerald.copy(alpha = 0.12f)
                        } else {
                            Color.Transparent
                        },
                        contentColor = AccentEmerald
                    )
                ) {
                    Icon(
                        imageVector = AppIcons.Speaker,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(
                        horizontalAlignment = Alignment.Start,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.live_mic_select_speaker_output),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = selectedOutputLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (showInputPicker) {
                LiveMicDevicePickerDialog(
                    isInputPicker = true,
                    devices = inputDevices,
                    selectedKey = config.preferredInputDeviceKey,
                    onRefresh = {
                        viewModel.playUiTap(view)
                        viewModel.refreshLiveMicAudioDevices()
                    },
                    onSelect = { key, label ->
                        viewModel.playUiTap(view)
                        viewModel.setLiveMicPreferredInputDeviceKey(key, label)
                        showInputPicker = false
                    },
                    onOpenSystemAudioSettings = {
                        viewModel.playUiTap(view)
                        openBluetoothSettings(context)
                    },
                    onDismiss = { showInputPicker = false }
                )
            }

            if (showOutputPicker) {
                LiveMicDevicePickerDialog(
                    isInputPicker = false,
                    devices = outputDevices,
                    selectedKey = config.preferredOutputDeviceKey,
                    onRefresh = {
                        viewModel.playUiTap(view)
                        viewModel.refreshLiveMicAudioDevices()
                    },
                    onSelect = { key, label ->
                        viewModel.playUiTap(view)
                        viewModel.setLiveMicPreferredOutputDeviceKey(key, label)
                        showOutputPicker = false
                    },
                    onOpenSystemAudioSettings = {
                        viewModel.playUiTap(view)
                        openBluetoothSettings(context)
                    },
                    onDismiss = { showOutputPicker = false }
                )
            }

            // Missing RECORD_AUDIO permission banner
            if (!hasMicPerm) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_mic_permission_banner"),
                    shape = RoundedCornerShape(12.dp),
                    color = AccentAmber.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.MicOff,
                                contentDescription = null,
                                tint = AccentAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.live_mic_permission_needed_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                        }
                        Text(
                            text = stringResource(R.string.live_mic_permission_needed_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                        Button(
                            onClick = {
                                viewModel.playUiTap(view)
                                onRequestRecordAudioRationale()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("live_mic_grant_permission_btn"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentAmber,
                                contentColor = Color.Black
                            )
                        ) {
                            Icon(
                                imageVector = AppIcons.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.live_mic_grant_permission),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Acoustic Feedback / Bluetooth Media Audio Guard banner
            if (showSafetyGuardCard) {
                val guardColor = if (config.allowPhoneSpeakerOverride) AccentAmber else AccentCoralRed
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_mic_feedback_guard_card"),
                    shape = RoundedCornerShape(12.dp),
                    color = guardColor.copy(alpha = 0.11f),
                    border = BorderStroke(1.dp, guardColor.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.WarningAmber,
                                contentDescription = null,
                                tint = guardColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (isBtCallOnly) {
                                    runtime.safetyStatus.title
                                } else {
                                    stringResource(R.string.live_mic_feedback_guard_title)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = guardColor
                            )
                        }

                        Text(
                            text = runtime.safetyMessage.ifBlank {
                                stringResource(R.string.live_mic_feedback_guard_desc)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )

                        Button(
                            onClick = {
                                viewModel.playUiTap(view)
                                openBluetoothSettings(context)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("live_mic_connect_bluetooth_btn"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = tokens.accentPrimary,
                                contentColor = if (tokens.isLight) Color.White else Color.Black
                            )
                        ) {
                            Icon(
                                imageVector = AppIcons.BluetoothAudio,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.live_mic_connect_bluetooth),
                                fontWeight = FontWeight.Bold
                            )
                        }

                        StudioToggleRow(
                            title = stringResource(R.string.live_mic_phone_override_title),
                            subtitle = stringResource(R.string.live_mic_phone_override_desc),
                            checked = config.allowPhoneSpeakerOverride,
                            onCheckedChange = { enabled ->
                                viewModel.playUiTap(view)
                                viewModel.setLiveMicAllowPhoneSpeakerOverride(enabled)
                            },
                            switchTestTag = "live_mic_phone_override_switch",
                            accentColor = AccentAmber
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteTelemetryTile(
    label: String,
    primary: String,
    secondary: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = tokens.elevatedSurface,
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    letterSpacing = 0.4.sp
                ),
                color = tokens.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = primary,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                ),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = secondary,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.5.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HeroStageDeckCard(
    config: LiveMicConfig,
    runtime: LiveMicRuntimeSnapshot,
    hasMicPerm: Boolean,
    viewModel: EquiliserViewModel,
    view: View,
    onRequestRecordAudioRationale: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val reducedMotion = rememberReducedMotionEnabled()
    val isLiveTransmitting = runtime.isOnAir && runtime.isTransmittingAudio && !runtime.isMuted

    val pulseScale = if (isLiveTransmitting && !reducedMotion) {
        val infiniteTransition = rememberInfiniteTransition(label = "on_air_pulse")
        val animated by infiniteTransition.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "on_air_pulse_scale"
        )
        animated
    } else {
        1.0f
    }

    val heroRingColor = when {
        runtime.isOnAir && runtime.isMuted -> AccentAmber
        isLiveTransmitting -> AccentCoralRed
        runtime.isOnAir -> AccentEmerald
        else -> tokens.accentPrimary
    }

    val onAirDescription = stringResource(
        if (runtime.isOnAir) R.string.live_mic_on_air_stop else R.string.live_mic_tap_to_speak
    )

    StudioCard(modifier = Modifier.testTag("live_mic_hero_stage_deck")) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Hands-Free Latch vs Push-To-Talk Segmented Mode Toggle
            StudioSegmentedControl(
                options = listOf(
                    false to stringResource(R.string.live_mic_mode_latch),
                    true to stringResource(R.string.live_mic_mode_ptt)
                ),
                selected = config.pushToTalkMode,
                onSelect = { ptt ->
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicPushToTalkMode(ptt)
                },
                modifier = Modifier.testTag("live_mic_ptt_mode_segmented")
            )

            // Center Hero ON AIR Button + Tactical Controls Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                // Giant Tactile ON AIR / TAP TO SPEAK Ring Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(134.dp)
                ) {
                    if (runtime.isOnAir) {
                        Box(
                            modifier = Modifier
                                .size(124.dp)
                                .scale(pulseScale)
                                .clip(CircleShape)
                                .background(heroRingColor.copy(alpha = 0.18f))
                                .border(
                                    width = 1.5.dp,
                                    color = heroRingColor.copy(alpha = 0.55f),
                                    shape = CircleShape
                                )
                        )
                    }

                    Surface(
                        modifier = Modifier
                            .size(110.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = onAirDescription }
                            .testTag("live_mic_on_air_button")
                            .clickable(role = Role.Button) {
                                viewModel.playUiTap(view)
                                if (!hasMicPerm) {
                                    onRequestRecordAudioRationale()
                                } else {
                                    viewModel.toggleLiveMicOnAir()
                                }
                            },
                        shape = CircleShape,
                        color = if (runtime.isOnAir) {
                            heroRingColor.copy(alpha = 0.22f)
                        } else {
                            tokens.elevatedSurface
                        },
                        border = BorderStroke(
                            width = if (runtime.isOnAir) 2.5.dp else 1.5.dp,
                            color = heroRingColor
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (runtime.isMuted) AppIcons.MicOff else AppIcons.Mic,
                                contentDescription = null,
                                tint = heroRingColor,
                                modifier = Modifier.size(34.dp)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = when {
                                    runtime.isOnAir && runtime.isMuted -> stringResource(R.string.live_mic_badge_muted)
                                    runtime.isOnAir -> stringResource(R.string.live_mic_badge_on_air)
                                    else -> stringResource(R.string.live_mic_tap_to_speak)
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 10.sp,
                                    letterSpacing = 0.6.sp
                                ),
                                color = if (runtime.isOnAir) heroRingColor else tokens.textPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 2
                            )
                        }
                    }
                }

                // Right Column: Instant Cough/Mute & Anti-Howl Panic Reset Keys
                Column(
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val muteBg = if (runtime.isMuted) AccentAmber.copy(alpha = 0.20f) else tokens.elevatedSurface
                    val muteBorder = if (runtime.isMuted) AccentAmber else tokens.borderSubtle
                    val muteTint = if (runtime.isMuted) AccentAmber else tokens.textPrimary

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .testTag("live_mic_cough_mute_btn")
                            .clickable(role = Role.Button) {
                                viewModel.playUiTap(view)
                                viewModel.toggleLiveMicMute()
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = muteBg,
                        border = BorderStroke(1.dp, muteBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (runtime.isMuted) AppIcons.Mic else AppIcons.MicOff,
                                contentDescription = null,
                                tint = muteTint,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    if (runtime.isMuted) R.string.live_mic_unmute
                                    else R.string.live_mic_cough_mute
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = muteTint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    val hasNotches = runtime.activeFeedbackNotchesHz.isNotEmpty()
                    val resetAccent = if (hasNotches) AccentEmerald else tokens.accentSecondary
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .testTag("live_mic_panic_reset_btn")
                            .clickable(role = Role.Button) {
                                viewModel.playUiTap(view)
                                viewModel.resetLiveMicFeedbackNotches()
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = resetAccent.copy(alpha = if (hasNotches) 0.16f else 0.08f),
                        border = BorderStroke(1.dp, resetAccent.copy(alpha = if (hasNotches) 0.65f else 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Shield,
                                contentDescription = null,
                                tint = resetAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (hasNotches) {
                                    "${stringResource(R.string.live_mic_panic_reset)} (${runtime.activeFeedbackNotchesHz.size})"
                                } else {
                                    stringResource(R.string.live_mic_panic_reset)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = resetAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Dedicated Push-To-Talk Hold Pad when PTT mode is active
            AnimatedVisibility(visible = config.pushToTalkMode) {
                val isHeld = runtime.isPushToTalkHeld
                val pttColor = if (isHeld) AccentCoralRed else tokens.accentPrimary
                val pttDesc = stringResource(
                    if (isHeld) R.string.live_mic_ptt_transmitting else R.string.live_mic_ptt_hold_to_speak
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 66.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .semantics { contentDescription = pttDesc }
                        .testTag("live_mic_ptt_hold_pad")
                        .pointerInput(hasMicPerm) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                if (!hasMicPerm) {
                                    onRequestRecordAudioRationale()
                                    waitForUpOrCancellation()
                                } else {
                                    viewModel.playUiTap(view)
                                    viewModel.setLiveMicPushToTalkPressed(true)
                                    try {
                                        waitForUpOrCancellation()
                                    } finally {
                                        viewModel.setLiveMicPushToTalkPressed(false)
                                    }
                                }
                            }
                        },
                    shape = RoundedCornerShape(14.dp),
                    color = pttColor.copy(alpha = if (isHeld) 0.24f else 0.12f),
                    border = BorderStroke(if (isHeld) 2.dp else 1.dp, pttColor)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = AppIcons.RecordVoiceOver,
                            contentDescription = null,
                            tint = pttColor,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = pttDesc,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.8.sp
                            ),
                            color = pttColor
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = tokens.borderSubtle)

            // Real-Time 60 FPS Broadcast LED Meter Bars
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("live_mic_led_meters"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Input Mic Level + Noise Gate Badge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.live_mic_meter_input),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            ),
                            color = tokens.textSecondary
                        )
                        val gateColor = if (runtime.noiseGateOpen) AccentEmerald else tokens.textMuted
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = gateColor.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, gateColor.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = stringResource(
                                    if (runtime.noiseGateOpen) R.string.live_mic_gate_open
                                    else R.string.live_mic_gate_silenced
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = gateColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = formatDbfs(runtime.inputDbfs, "dBFS"),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = tokens.textPrimary
                    )
                }
                SegmentedLedMeterBar(
                    fraction = ((runtime.inputDbfs + 60f) / 60f).coerceIn(0f, 1f),
                    isGainReduction = false
                )

                // Speaker Output Peak Meter
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.live_mic_meter_output),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        ),
                        color = tokens.textSecondary
                    )
                    Text(
                        text = formatDbfs(runtime.outputPeakDbfs, "dBTP"),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (runtime.outputPeakDbfs > -1.0f) AccentCoralRed else AccentEmerald
                    )
                }
                SegmentedLedMeterBar(
                    fraction = ((runtime.outputPeakDbfs + 60f) / 60f).coerceIn(0f, 1f),
                    isGainReduction = false
                )

                // Compressor / Limiter Gain Reduction Meter
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.live_mic_meter_gr),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        ),
                        color = tokens.textSecondary
                    )
                    val grVal = kotlin.math.abs(runtime.gainReductionDb).coerceIn(0f, 24f)
                    Text(
                        text = String.format(Locale.US, "-%.1f dB GR", grVal),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (grVal > 0.2f) AccentAmber else tokens.textMuted
                    )
                }
                SegmentedLedMeterBar(
                    fraction = (kotlin.math.abs(runtime.gainReductionDb) / 18f).coerceIn(0f, 1f),
                    isGainReduction = true
                )
            }
        }
    }
}

@Composable
private fun SegmentedLedMeterBar(
    fraction: Float,
    isGainReduction: Boolean,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val segments = 24
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(9.dp)
    ) {
        val gap = 2.5.dp.toPx()
        val segWidth = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(2f)
        val activeCount = (fraction * segments).roundToInt().coerceIn(0, segments)
        for (i in 0 until segments) {
            val left = i * (segWidth + gap)
            val isLit = if (isGainReduction) {
                i >= (segments - activeCount)
            } else {
                i < activeCount
            }
            val litColor = if (isGainReduction) {
                if (i < segments / 3) AccentCoralRed else AccentAmber
            } else {
                val ratio = i.toFloat() / segments.toFloat()
                when {
                    ratio >= 0.85f -> AccentCoralRed
                    ratio >= 0.65f -> AccentAmber
                    else -> AccentEmerald
                }
            }
            drawRoundRect(
                color = if (isLit) litColor else tokens.elevatedSurface,
                topLeft = Offset(left, 0f),
                size = Size(segWidth, size.height),
                cornerRadius = CornerRadius(3f, 3f)
            )
        }
    }
}

@Composable
private fun LiveMicPresetsCard(
    activePresetId: String,
    onSelectPreset: (LiveMicPresetId) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val activePreset = remember(activePresetId) { LiveMicPresetId.fromId(activePresetId) }

    StudioCard(modifier = Modifier.testTag("live_mic_presets_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.AutoAwesome,
                    contentDescription = null,
                    tint = tokens.accentPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.live_mic_presets_header),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    letterSpacing = 0.7.sp
                )
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(LiveMicPresetId.entries, key = { it.id }) { preset ->
                    val selected = preset == activePreset
                    Surface(
                        modifier = Modifier
                            .width(156.dp)
                            .heightIn(min = 66.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .testTag("live_mic_preset_${preset.id}")
                            .clickable(role = Role.Button) { onSelectPreset(preset) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) {
                            tokens.accentPrimary.copy(alpha = 0.16f)
                        } else {
                            tokens.elevatedSurface
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) tokens.accentPrimary else tokens.borderSubtle
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (selected) {
                                    tokens.accentPrimary.copy(alpha = 0.24f)
                                } else {
                                    tokens.canvasSurface
                                }
                            ) {
                                Text(
                                    text = preset.badge,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.5.sp
                                    ),
                                    color = if (selected) tokens.accentPrimary else tokens.accentSecondary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    maxLines = 1
                                )
                            }
                            Text(
                                text = preset.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (selected) tokens.textPrimary else tokens.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Active preset acoustic tuning note
            Text(
                text = activePreset.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
        }
    }
}

@Composable
private fun CoreVoicePowerCard(
    config: LiveMicConfig,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current
    val effectiveReverbQuick = if (config.reverbRoom == LiveMicReverbRoom.OFF) 0f else config.reverbMixPercent

    StudioCard(modifier = Modifier.testTag("live_mic_core_voice_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Waves,
                    contentDescription = null,
                    tint = tokens.accentPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.live_mic_core_voice_header),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    letterSpacing = 0.7.sp
                )
            }

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_master_gain),
                value = config.masterGainDb,
                valueRange = -12f..18f,
                valueLabel = formatSignedDb(config.masterGainDb),
                onValueChange = { viewModel.setLiveMicMasterGainDb(it) },
                accentStart = tokens.accentPrimary,
                accentEnd = AccentAmber,
                sliderTestTag = "live_mic_master_gain_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_voice_bass_boost),
                value = config.voiceBassBoostPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.voiceBassBoostPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicVoiceBassBoost(it) },
                accentStart = AccentAmber,
                accentEnd = AccentCoralRed,
                sliderTestTag = "live_mic_voice_bass_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_sub_harmonic_bass),
                value = config.subHarmonicVoiceBassPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.subHarmonicVoiceBassPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicSubHarmonicVoiceBass(it) },
                accentStart = AccentCoralRed,
                accentEnd = AccentAmber,
                sliderTestTag = "live_mic_sub_harmonic_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_vocal_presence),
                value = config.vocalClarityPresencePercent,
                valueRange = 0f..100f,
                valueLabel = "${config.vocalClarityPresencePercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicVocalClarityPresence(it) },
                sliderTestTag = "live_mic_presence_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_treble_air),
                value = config.trebleAirPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.trebleAirPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicTrebleAir(it) },
                accentStart = tokens.accentSecondary,
                accentEnd = AccentEmerald,
                sliderTestTag = "live_mic_treble_air_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_quick_reverb),
                value = effectiveReverbQuick,
                valueRange = 0f..100f,
                valueLabel = "${effectiveReverbQuick.roundToInt()}%",
                onValueChange = { pct ->
                    if (pct > 0.5f && config.reverbRoom == LiveMicReverbRoom.OFF) {
                        viewModel.setLiveMicReverbRoom(LiveMicReverbRoom.CONCERT_HALL)
                    }
                    viewModel.setLiveMicReverbMix(pct)
                },
                sliderTestTag = "live_mic_quick_reverb_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_echo_control_label),
                value = if (config.concertAntiEchoEnabled) config.echoSuppressionPercent else 0f,
                valueRange = 0f..100f,
                valueLabel = "${(if (config.concertAntiEchoEnabled) config.echoSuppressionPercent else 0f).roundToInt()}%",
                onValueChange = { pct ->
                    viewModel.setLiveMicEchoSuppression(pct)
                },
                accentStart = AccentEmerald,
                accentEnd = tokens.accentPrimary,
                sliderTestTag = "live_mic_quick_echo_slider"
            )

            HorizontalDivider(thickness = 1.dp, color = tokens.borderSubtle)

            StudioToggleRow(
                title = stringResource(R.string.live_mic_karaoke_mix_title),
                subtitle = stringResource(R.string.live_mic_karaoke_mix_desc),
                checked = config.mixWithBackgroundMusic,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicMixWithBackgroundMusic(it)
                },
                switchTestTag = "live_mic_karaoke_mix_switch"
            )

            AnimatedVisibility(visible = config.mixWithBackgroundMusic) {
                StudioToggleRow(
                    title = stringResource(R.string.live_mic_auto_duck_title),
                    subtitle = stringResource(R.string.live_mic_auto_duck_desc),
                    checked = config.autoDuckBackingMusic,
                    onCheckedChange = {
                        viewModel.playUiTap(view)
                        viewModel.setLiveMicAutoDuckBackingMusic(it)
                    },
                    switchTestTag = "live_mic_auto_duck_switch"
                )
            }
        }
    }
}

@Composable
private fun VocalParametricEqCard(
    config: LiveMicConfig,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current
    val labels = LiveMicConfig.VOCAL_BAND_LABELS

    StudioCard(modifier = Modifier.testTag("live_mic_vocal_peq_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.GraphicEq,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.live_mic_vocal_peq_header),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.6.sp
                    )
                }

                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        viewModel.resetLiveMicVocalBands()
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("live_mic_reset_vocal_eq_btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Text(
                        text = stringResource(R.string.live_mic_reset_vocal_eq),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textSecondary
                    )
                }
            }

            config.vocalBands.forEachIndexed { idx, band ->
                val bandLabel = labels.getOrElse(idx) { "${band.frequencyHz.roundToInt()} Hz" }
                StudioPrecisionSlider(
                    label = bandLabel,
                    value = band.gainDb,
                    valueRange = -12f..12f,
                    valueLabel = formatSignedDb(band.gainDb),
                    onValueChange = { gain ->
                        viewModel.updateLiveMicVocalBand(index = idx, gainDb = gain)
                    },
                    sliderTestTag = "live_mic_vocal_band_${idx}_slider"
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedbackDestroyerCard(
    config: LiveMicConfig,
    runtime: LiveMicRuntimeSnapshot,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current

    StudioCard(modifier = Modifier.testTag("live_mic_afd_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Shield,
                    contentDescription = null,
                    tint = AccentEmerald,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.live_mic_afd_header),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    letterSpacing = 0.6.sp
                )
            }

            StudioToggleRow(
                title = stringResource(R.string.live_mic_afd_enable),
                subtitle = null,
                checked = config.feedbackDestroyerEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicFeedbackDestroyerEnabled(it)
                },
                switchTestTag = "live_mic_afd_switch",
                accentColor = AccentEmerald
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_afd_sensitivity),
                value = config.feedbackSensitivityPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.feedbackSensitivityPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicFeedbackSensitivity(it) },
                accentStart = AccentEmerald,
                accentEnd = AccentAmber,
                sliderTestTag = "live_mic_afd_sensitivity_slider"
            )

            // Live locked notch frequency pills + Reset Notches button
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (runtime.activeFeedbackNotchesHz.isEmpty()) {
                        Text(
                            text = stringResource(R.string.live_mic_afd_no_notches),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textMuted
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            runtime.activeFeedbackNotchesHz.forEachIndexed { idx, freqHz ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = AccentAmber.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.55f))
                                ) {
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "Notch #%d: %.0f Hz",
                                            idx + 1,
                                            freqHz
                                        ),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = AccentAmber,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            viewModel.resetLiveMicFeedbackNotches()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("live_mic_afd_reset_btn"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.45f))
                    ) {
                        Icon(
                            imageVector = AppIcons.Refresh,
                            contentDescription = null,
                            tint = tokens.accentSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.live_mic_afd_reset_notches),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accentSecondary
                        )
                    }
                }
            }

            StudioToggleRow(
                title = stringResource(R.string.live_mic_freq_shift_title),
                subtitle = stringResource(R.string.live_mic_freq_shift_desc),
                checked = config.antiHowlFreqShiftEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicAntiHowlFreqShiftEnabled(it)
                },
                switchTestTag = "live_mic_freq_shift_switch"
            )

            StudioToggleRow(
                title = stringResource(R.string.live_mic_phase_invert_title),
                subtitle = stringResource(R.string.live_mic_phase_invert_desc),
                checked = config.phaseInvert180,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicPhaseInvert180(it)
                },
                switchTestTag = "live_mic_phase_invert_switch"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_hpf_label),
                value = config.lowCutHpfHz,
                valueRange = 40f..160f,
                valueLabel = "${config.lowCutHpfHz.roundToInt()} Hz",
                onValueChange = { viewModel.setLiveMicLowCutHpfHz(it) },
                sliderTestTag = "live_mic_hpf_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_demud_label),
                value = config.deMudCutPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.deMudCutPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicDeMudCut(it) },
                sliderTestTag = "live_mic_demud_slider"
            )
        }
    }
}

@Composable
private fun VocalDynamicsCard(
    config: LiveMicConfig,
    runtime: LiveMicRuntimeSnapshot,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current

    StudioCard(modifier = Modifier.testTag("live_mic_dynamics_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Bolt,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.live_mic_dynamics_header),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.6.sp
                    )
                }

                Text(
                    text = if (runtime.noiseGateOpen) {
                        stringResource(R.string.live_mic_gate_open)
                    } else {
                        stringResource(R.string.live_mic_gate_silenced)
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.5.sp
                    ),
                    color = if (runtime.noiseGateOpen) AccentEmerald else tokens.textMuted
                )
            }

            StudioToggleRow(
                title = stringResource(R.string.live_mic_noise_gate_title),
                subtitle = null,
                checked = config.noiseGateEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicNoiseGateEnabled(it)
                },
                switchTestTag = "live_mic_noise_gate_switch"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_noise_gate_threshold),
                value = config.noiseGateThresholdDbfs,
                valueRange = -68f..-20f,
                valueLabel = "${config.noiseGateThresholdDbfs.roundToInt()} dBFS",
                onValueChange = { viewModel.setLiveMicNoiseGateThresholdDbfs(it) },
                sliderTestTag = "live_mic_noise_gate_threshold_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_denoiser_label),
                value = config.neuralDenoiseStrengthPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.neuralDenoiseStrengthPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicNeuralDenoiseStrength(it) },
                sliderTestTag = "live_mic_denoiser_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_compressor_label),
                value = config.compressorPunchPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.compressorPunchPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicCompressorPunch(it) },
                accentStart = tokens.accentPrimary,
                accentEnd = AccentAmber,
                sliderTestTag = "live_mic_compressor_slider"
            )

            StudioToggleRow(
                title = stringResource(R.string.live_mic_agc_title),
                subtitle = stringResource(R.string.live_mic_agc_desc),
                checked = config.autoGainLevelerEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicAutoGainLevelerEnabled(it)
                },
                switchTestTag = "live_mic_agc_switch"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_deesser_label),
                value = config.deEsserPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.deEsserPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicDeEsser(it) },
                sliderTestTag = "live_mic_deesser_slider"
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpatialReverbEchoCard(
    config: LiveMicConfig,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current

    StudioCard(modifier = Modifier.testTag("live_mic_spatial_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.SurroundSound,
                    contentDescription = null,
                    tint = tokens.accentSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.live_mic_spatial_header),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    letterSpacing = 0.6.sp
                )
            }

            // Room selector chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LiveMicReverbRoom.entries.forEach { room ->
                    val selected = config.reverbRoom == room
                    Surface(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .testTag("live_mic_reverb_room_${room.name.lowercase(Locale.US)}")
                            .clickable(role = Role.Button) {
                                viewModel.playUiTap(view)
                                viewModel.setLiveMicReverbRoom(room)
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) {
                            tokens.accentPrimary.copy(alpha = 0.16f)
                        } else {
                            tokens.elevatedSurface
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) tokens.accentPrimary else tokens.borderSubtle
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = room.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) tokens.accentPrimary else tokens.textSecondary
                            )
                        }
                    }
                }
            }

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_reverb_mix),
                value = config.reverbMixPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.reverbMixPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicReverbMix(it) },
                sliderTestTag = "live_mic_reverb_mix_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_reverb_decay),
                value = config.reverbDecayPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.reverbDecayPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicReverbDecay(it) },
                sliderTestTag = "live_mic_reverb_decay_slider"
            )

            HorizontalDivider(thickness = 1.dp, color = tokens.borderSubtle)

            StudioToggleRow(
                title = stringResource(R.string.live_mic_echo_enable),
                subtitle = null,
                checked = config.echoEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicEchoEnabled(it)
                },
                switchTestTag = "live_mic_echo_enable_switch"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_echo_delay),
                value = config.echoDelayMs,
                valueRange = 50f..480f,
                valueLabel = "${config.echoDelayMs.roundToInt()} ms",
                onValueChange = { viewModel.setLiveMicEchoDelayMs(it) },
                sliderTestTag = "live_mic_echo_delay_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_echo_feedback),
                value = config.echoFeedbackPercent,
                valueRange = 0f..75f,
                valueLabel = "${config.echoFeedbackPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicEchoFeedback(it) },
                sliderTestTag = "live_mic_echo_feedback_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_echo_mix),
                value = config.echoMixPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.echoMixPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicEchoMix(it) },
                sliderTestTag = "live_mic_echo_mix_slider"
            )

            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_widener_label),
                value = config.stereoWidenerPercent,
                valueRange = 0f..100f,
                valueLabel = "${config.stereoWidenerPercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicStereoWidener(it) },
                sliderTestTag = "live_mic_widener_slider"
            )
        }
    }
}

@Composable
private fun HardwareCapsuleAndBufferCard(
    config: LiveMicConfig,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current

    StudioCard(modifier = Modifier.testTag("live_mic_hardware_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Tune,
                    contentDescription = null,
                    tint = tokens.accentPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.live_mic_hardware_header),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    letterSpacing = 0.6.sp
                )
            }

            // Input Capsule Preference
            OptionSelectorGroup(
                label = stringResource(R.string.live_mic_capsule_label),
                items = LiveMicCapsulePreference.entries,
                selected = config.capsulePreference,
                titleOf = { it.title },
                subtitleOf = { it.subtitle },
                testTagPrefix = "live_mic_capsule",
                onSelect = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicCapsulePreference(it)
                }
            )

            HorizontalDivider(thickness = 1.dp, color = tokens.borderSubtle)

            // Android Audio Source
            OptionSelectorGroup(
                label = stringResource(R.string.live_mic_source_label),
                items = LiveMicInputSource.entries,
                selected = config.inputSource,
                titleOf = { it.title },
                subtitleOf = { it.subtitle },
                testTagPrefix = "live_mic_source",
                onSelect = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicInputSource(it)
                }
            )

            HorizontalDivider(thickness = 1.dp, color = tokens.borderSubtle)

            // Latency & Bluetooth Buffer Profile
            OptionSelectorGroup(
                label = stringResource(R.string.live_mic_buffer_label),
                items = LiveMicBufferProfile.entries,
                selected = config.bufferProfile,
                titleOf = { it.title },
                subtitleOf = { it.subtitle },
                testTagPrefix = "live_mic_buffer",
                onSelect = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicBufferProfile(it)
                }
            )
        }
    }
}

@Composable
private fun <T : Enum<T>> OptionSelectorGroup(
    label: String,
    items: List<T>,
    selected: T,
    titleOf: (T) -> String,
    subtitleOf: (T) -> String,
    testTagPrefix: String,
    onSelect: (T) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            ),
            color = tokens.textMuted
        )
        items.forEach { item ->
            val isSelected = item == selected
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .testTag("${testTagPrefix}_${item.name.lowercase(Locale.US)}")
                    .clickable(role = Role.RadioButton) { onSelect(item) },
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) {
                    tokens.accentPrimary.copy(alpha = 0.14f)
                } else {
                    tokens.elevatedSurface
                },
                border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) tokens.accentPrimary else tokens.borderSubtle
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = titleOf(item),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                            color = if (isSelected) tokens.accentPrimary else tokens.textPrimary
                        )
                        Text(
                            text = subtitleOf(item),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                    if (isSelected) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = AppIcons.Check,
                            contentDescription = null,
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTestTag: String,
    accentColor: Color? = null
) {
    val tokens = LocalEquiliserTokens.current
    val activeTrack = accentColor ?: tokens.accentPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = tokens.textPrimary
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTestTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                checkedTrackColor = activeTrack,
                uncheckedThumbColor = tokens.textSecondary,
                uncheckedTrackColor = tokens.elevatedSurface,
                uncheckedBorderColor = tokens.borderSubtle
            )
        )
    }
}

private fun formatSignedDb(db: Float): String {
    return if (db >= 0f) {
        String.format(Locale.US, "+%.1f dB", db)
    } else {
        String.format(Locale.US, "%.1f dB", db)
    }
}

private fun formatDbfs(value: Float, unit: String): String {
    if (!value.isFinite() || value <= -89.5f) return "-∞ $unit"
    return String.format(Locale.US, "%.1f %s", value, unit)
}

private fun openMediaOutputSwitcher(context: Context) {
    val panelIntent = Intent("com.android.settings.panel.action.MEDIA_OUTPUT").apply {
        putExtra("com.android.settings.panel.extra.PACKAGE_NAME", context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val launched = runCatching {
        context.startActivity(panelIntent)
        true
    }.getOrDefault(false)
    if (!launched) {
        openBluetoothSettings(context)
    }
}

private fun openBluetoothSettings(context: Context) {
    val btIntent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val launched = runCatching {
        context.startActivity(btIntent)
        true
    }.getOrDefault(false)
    if (!launched) {
        runCatching {
            val fallback = Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProAiAndZeroEchoCard(
    config: LiveMicConfig,
    runtime: LiveMicRuntimeSnapshot,
    echoTestState: EchoTestState,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current

    StudioCard(modifier = Modifier.testTag("live_mic_pro_ai_zero_echo_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.AutoAwesome,
                        contentDescription = null,
                        tint = AccentEmerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.live_mic_pro_ai_header),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.7.sp
                    )
                }
            }

            // Live real-time AI, Zero-Echo, ERLE, Crowd Rejector & Whisper status telemetry chips
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ProTelemetryPill(
                    label = if (config.aiAdaptiveVocalEnabled) {
                        "AI • ${runtime.aiDetectedVenue}"
                    } else {
                        "AI Manual"
                    },
                    accent = if (config.aiAdaptiveVocalEnabled) AccentEmerald else tokens.textSecondary
                )
                if (config.aiAdaptiveVocalEnabled) {
                    ProTelemetryPill(
                        label = runtime.aiVoiceProfile,
                        accent = tokens.accentPrimary
                    )
                }
                ProTelemetryPill(
                    label = if (config.concertAntiEchoEnabled) {
                        if (runtime.echoSuppressionDb >= 0.5f) {
                            String.format(Locale.US, "Zero-Echo -%.0f dB", runtime.echoSuppressionDb)
                        } else {
                            "Zero-Echo Locked"
                        }
                    } else {
                        "Echo Shield OFF"
                    },
                    accent = if (config.concertAntiEchoEnabled) AccentEmerald else AccentCoralRed
                )
                if (config.concertAntiEchoEnabled) {
                    ProTelemetryPill(
                        label = String.format(Locale.US, "ERLE %.1f dB", runtime.erleDb),
                        accent = if (runtime.erleDb >= 6f) AccentEmerald else tokens.accentSecondary
                    )
                }
                if (config.crowdVoiceIsolationEnabled) {
                    ProTelemetryPill(
                        label = if (runtime.crowdSuppressionDb >= 1.0f) {
                            String.format(Locale.US, "Crowd -%.0f dB", runtime.crowdSuppressionDb)
                        } else {
                            "Voice Isolated"
                        },
                        accent = tokens.accentPrimary
                    )
                }
                if (config.whisperSensitivePickupEnabled) {
                    ProTelemetryPill(
                        label = if (runtime.whisperBoostActiveDb >= 0.4f) {
                            String.format(Locale.US, "Whisper +%.1f dB", runtime.whisperBoostActiveDb)
                        } else {
                            "Far-Field Ready"
                        },
                        accent = AccentAmber
                    )
                }
            }

            HorizontalDivider(color = tokens.borderSubtle.copy(alpha = 0.45f))

            StudioToggleRow(
                title = stringResource(R.string.live_mic_pro_ai_title),
                subtitle = stringResource(R.string.live_mic_pro_ai_desc),
                checked = config.aiAdaptiveVocalEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicAiAdaptiveVocalEnabled(it)
                },
                switchTestTag = "live_mic_ai_adaptive_switch",
                accentColor = AccentEmerald
            )

            StudioToggleRow(
                title = stringResource(R.string.live_mic_concert_aec_title),
                subtitle = stringResource(R.string.live_mic_concert_aec_desc),
                checked = config.concertAntiEchoEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicConcertAntiEchoEnabled(it)
                },
                switchTestTag = "live_mic_concert_aec_switch",
                accentColor = AccentEmerald
            )

            // Echo Control slider: scales AEC suppression depth + mic trim + speaker output cap
            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_echo_control_label),
                value = if (config.concertAntiEchoEnabled) config.echoSuppressionPercent else 0f,
                valueRange = 0f..100f,
                valueLabel = "${(if (config.concertAntiEchoEnabled) config.echoSuppressionPercent else 0f).roundToInt()}%",
                onValueChange = { pct -> viewModel.setLiveMicEchoSuppression(pct) },
                accentStart = AccentEmerald,
                accentEnd = tokens.accentPrimary,
                sliderTestTag = "live_mic_echo_control_slider"
            )

            // Quick "Test echo" chirp button + measured echo in dB readout
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        viewModel.runLiveMicEchoTest()
                    },
                    enabled = !echoTestState.isRunning,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("live_mic_test_echo_btn"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.60f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = AccentEmerald
                    )
                ) {
                    Icon(
                        imageVector = AppIcons.GraphicEq,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (echoTestState.isRunning) R.string.live_mic_testing_echo_btn
                            else R.string.live_mic_test_echo_btn
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                val echoStatus = echoTestState.errorMessage ?: echoTestState.summary.orEmpty()
                if (echoStatus.isNotBlank()) {
                    Text(
                        text = echoStatus,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (echoTestState.errorMessage != null) AccentCoralRed else tokens.textSecondary,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("live_mic_echo_test_result"),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            StudioToggleRow(
                title = stringResource(R.string.live_mic_crowd_iso_title),
                subtitle = stringResource(R.string.live_mic_crowd_iso_desc),
                checked = config.crowdVoiceIsolationEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicCrowdVoiceIsolationEnabled(it)
                },
                switchTestTag = "live_mic_crowd_iso_switch",
                accentColor = tokens.accentPrimary
            )

            if (config.crowdVoiceIsolationEnabled) {
                StudioPrecisionSlider(
                    label = stringResource(R.string.live_mic_crowd_iso_strength_label),
                    value = config.crowdIsolationStrengthPercent,
                    valueRange = 0f..100f,
                    valueLabel = "${config.crowdIsolationStrengthPercent.roundToInt()}%",
                    onValueChange = { viewModel.setLiveMicCrowdIsolationStrength(it) },
                    accentStart = tokens.accentPrimary,
                    accentEnd = AccentEmerald,
                    sliderTestTag = "live_mic_crowd_iso_strength_slider"
                )
            }

            StudioToggleRow(
                title = stringResource(R.string.live_mic_whisper_pickup_title),
                subtitle = stringResource(R.string.live_mic_whisper_pickup_desc),
                checked = config.whisperSensitivePickupEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicWhisperSensitivePickupEnabled(it)
                },
                switchTestTag = "live_mic_whisper_pickup_switch",
                accentColor = AccentAmber
            )

            if (config.whisperSensitivePickupEnabled) {
                StudioPrecisionSlider(
                    label = stringResource(R.string.live_mic_whisper_boost_label),
                    value = config.whisperBoostDb,
                    valueRange = 0f..20f,
                    valueLabel = String.format(Locale.US, "+%.1f dB", config.whisperBoostDb),
                    onValueChange = { viewModel.setLiveMicWhisperBoostDb(it) },
                    accentStart = AccentAmber,
                    accentEnd = AccentEmerald,
                    sliderTestTag = "live_mic_whisper_boost_slider"
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StageOpsPocketAndBatteryCard(
    state: EquiliserUiState,
    config: LiveMicConfig,
    runtime: LiveMicRuntimeSnapshot,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current
    val pocketStatus = remember(
        state.connectedOutput,
        runtime.activeInputCapsuleName,
        runtime.activeOutputRouteName,
        config.pocketEarphoneToBtSpeakerEnabled,
        config.preferredInputDeviceKey,
        config.preferredOutputDeviceKey
    ) {
        viewModel.inspectLiveMicPocketRoutingStatus()
    }

    StudioCard(modifier = Modifier.testTag("live_mic_stage_ops_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.BluetoothAudio,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.live_mic_stage_ops_header),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.7.sp
                    )
                }

                if (runtime.isOnAir && runtime.sessionUptimeSec > 0L) {
                    val mins = runtime.sessionUptimeSec / 60L
                    val secs = runtime.sessionUptimeSec % 60L
                    ProTelemetryPill(
                        label = String.format(Locale.US, "%02d:%02d LIVE", mins, secs),
                        accent = AccentEmerald
                    )
                }
            }

            // Pocket Mode: Earphone Mic -> Bluetooth Speaker
            StudioToggleRow(
                title = stringResource(R.string.live_mic_pocket_mode_title),
                subtitle = stringResource(R.string.live_mic_pocket_mode_desc),
                checked = config.pocketEarphoneToBtSpeakerEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicPocketEarphoneToBtSpeakerEnabled(it)
                },
                switchTestTag = "live_mic_pocket_mode_switch",
                accentColor = tokens.accentPrimary
            )

            // Live Pocket Mode hardware pairing indicator
            if (config.pocketEarphoneToBtSpeakerEnabled) {
                val resolvedSpeakerLabel = pocketStatus.outputSpeakerLabel ?: pocketStatus.btSpeakerLabel
                val statusAccent = when {
                    runtime.isPocketModeActive || pocketStatus.isReady -> AccentEmerald
                    else -> AccentAmber
                }
                val statusText = when {
                    runtime.isPocketModeActive ->
                        "Pocket Active: ${pocketStatus.inputDeviceLabel} → ${resolvedSpeakerLabel ?: runtime.activeOutputRouteName}"
                    pocketStatus.isReady ->
                        "Pocket Ready: ${pocketStatus.inputDeviceLabel} → ${resolvedSpeakerLabel ?: runtime.activeOutputRouteName}"
                    pocketStatus.hasBluetoothTwsEarphone && resolvedSpeakerLabel == null ->
                        "${pocketStatus.detectedEarphoneLabel ?: "Bluetooth TWS"} detected as Earphone • Connect your Speaker or tap Select Speaker / Select Earphone above"
                    !pocketStatus.hasExternalMic && resolvedSpeakerLabel == null ->
                        "Connect your Earphone/Mic AND your Speaker, or pick them using Select Earphone / Select Speaker above"
                    !pocketStatus.hasExternalMic ->
                        "Speaker ($resolvedSpeakerLabel) ready • Plug in earphones or tap Select Earphone / Mic above"
                    else ->
                        "Earphone Mic (${pocketStatus.inputDeviceLabel}) ready • Connect your Speaker or tap Select Speaker above"
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_mic_pocket_status_banner"),
                    shape = RoundedCornerShape(12.dp),
                    color = statusAccent.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.40f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Headphones,
                            contentDescription = null,
                            tint = statusAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = tokens.textPrimary
                        )
                    }
                }
            }

            HorizontalDivider(color = tokens.borderSubtle.copy(alpha = 0.45f))

            // Side Hardware Volume Buttons (Lock-Screen + Minimized)
            StudioToggleRow(
                title = stringResource(R.string.live_mic_hw_button_title),
                subtitle = stringResource(R.string.live_mic_hw_button_desc),
                checked = config.hardwareButtonControlEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicHardwareButtonControlEnabled(it)
                },
                switchTestTag = "live_mic_hw_buttons_switch",
                accentColor = AccentEmerald
            )

            if (config.hardwareButtonControlEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.live_mic_vol_btn_mode_label),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textSecondary
                    )
                    StudioSegmentedControl(
                        options = listOf(
                            LiveMicVolumeButtonMode.UP_ON_DOWN_OFF to "Vol+ ON / Vol− OFF",
                            LiveMicVolumeButtonMode.EITHER_KEY_TOGGLES to "Either Key Toggles"
                        ),
                        selected = config.volumeButtonMode,
                        onSelect = { mode ->
                            viewModel.playUiTap(view)
                            viewModel.setLiveMicVolumeButtonMode(mode)
                        },
                        modifier = Modifier.testTag("live_mic_vol_btn_mode_segmented")
                    )
                }
            }

            // Lock-Screen & Background Speak Animation
            StudioToggleRow(
                title = stringResource(R.string.live_mic_lock_anim_title),
                subtitle = stringResource(R.string.live_mic_lock_anim_desc),
                checked = config.lockScreenAnimationEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicLockScreenAnimationEnabled(it)
                },
                switchTestTag = "live_mic_lock_anim_switch",
                accentColor = tokens.accentPrimary
            )

            if (config.lockScreenAnimationEnabled && !state.permissions.canDrawOverlays) {
                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        viewModel.openOverlayPermissionSettings(context)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("live_mic_grant_overlay_btn"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.65f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = AccentAmber.copy(alpha = 0.12f),
                        contentColor = AccentAmber
                    )
                ) {
                    Icon(
                        imageVector = AppIcons.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.live_mic_grant_overlay_btn),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            HorizontalDivider(color = tokens.borderSubtle.copy(alpha = 0.45f))

            // Smart Background Music Auto-Pause / Auto-Duck & Auto-Resume
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.live_mic_music_duck_mode_label),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textSecondary,
                    letterSpacing = 0.6.sp
                )
                if (runtime.isMusicDuckedOrPaused) {
                    ProTelemetryPill(
                        label = if (config.musicDuckMode == LiveMicMusicDuckMode.VOICE_PAUSE_RESUME) {
                            "Music Paused"
                        } else {
                            "Music Lowered"
                        },
                        accent = AccentAmber
                    )
                }
            }

            StudioSegmentedControl(
                options = listOf(
                    LiveMicMusicDuckMode.OFF to stringResource(R.string.live_mic_music_mode_mix),
                    LiveMicMusicDuckMode.VOICE_DUCK_SMOOTH to stringResource(R.string.live_mic_music_mode_duck),
                    LiveMicMusicDuckMode.VOICE_PAUSE_RESUME to stringResource(R.string.live_mic_music_mode_pause)
                ),
                selected = config.musicDuckMode,
                onSelect = { mode ->
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicMusicDuckMode(mode)
                },
                modifier = Modifier.testTag("live_mic_music_duck_segmented")
            )

            if (config.musicDuckMode != LiveMicMusicDuckMode.OFF) {
                StudioPrecisionSlider(
                    label = stringResource(R.string.live_mic_music_resume_delay_label),
                    value = config.musicResumeDelayMs,
                    valueRange = 800f..3500f,
                    valueLabel = String.format(Locale.US, "%.1f s", config.musicResumeDelayMs / 1000f),
                    onValueChange = { viewModel.setLiveMicMusicResumeDelayMs(it) },
                    accentStart = tokens.accentPrimary,
                    accentEnd = AccentAmber,
                    sliderTestTag = "live_mic_music_resume_delay_slider"
                )
            }

            HorizontalDivider(color = tokens.borderSubtle.copy(alpha = 0.45f))

            // 5-Hour Marathon Ultra-Low Battery Mode
            StudioToggleRow(
                title = stringResource(R.string.live_mic_battery_saver_title),
                subtitle = stringResource(R.string.live_mic_battery_saver_desc),
                checked = config.ultraBatterySaverEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicUltraBatterySaverEnabled(it)
                },
                switchTestTag = "live_mic_ultra_battery_switch",
                accentColor = AccentEmerald
            )

            if (!state.permissions.isBatteryUnrestricted) {
                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        viewModel.requestBatteryOptimizationWhitelist(context)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("live_mic_grant_battery_btn"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.65f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = AccentEmerald.copy(alpha = 0.12f),
                        contentColor = AccentEmerald
                    )
                ) {
                    Icon(
                        imageVector = AppIcons.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.live_mic_grant_battery_btn),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ProTelemetryPill(
    label: String,
    accent: Color
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.42f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun LiveMicDevicePickerDialog(
    isInputPicker: Boolean,
    devices: List<LiveMicAudioDeviceOption>,
    selectedKey: String,
    onRefresh: () -> Unit,
    onSelect: (deviceKey: String, label: String) -> Unit,
    onOpenSystemAudioSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val accent = if (isInputPicker) tokens.accentPrimary else AccentEmerald
    val autoLabel = stringResource(R.string.live_mic_picker_auto_smart)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        shape = RoundedCornerShape(18.dp),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (isInputPicker) AppIcons.Headphones else AppIcons.Speaker,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(
                            if (isInputPicker) R.string.live_mic_picker_input_title
                            else R.string.live_mic_picker_output_title
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("live_mic_picker_refresh_btn")
                ) {
                    Icon(
                        imageVector = AppIcons.Refresh,
                        contentDescription = stringResource(R.string.live_mic_picker_refresh),
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(
                        if (isInputPicker) R.string.live_mic_picker_input_subtitle
                        else R.string.live_mic_picker_output_subtitle
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )

                // Auto Smart Detection row
                val isAutoSelected = selectedKey.isBlank()
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect("", autoLabel) }
                        .testTag("live_mic_device_option_auto"),
                    shape = RoundedCornerShape(12.dp),
                    color = if (isAutoSelected) accent.copy(alpha = 0.14f) else tokens.elevatedSurface,
                    border = BorderStroke(
                        width = if (isAutoSelected) 1.5.dp else 1.dp,
                        color = if (isAutoSelected) accent.copy(alpha = 0.75f) else tokens.borderSubtle
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.AutoAwesome,
                            contentDescription = null,
                            tint = if (isAutoSelected) accent else tokens.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = autoLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = stringResource(
                                    if (isInputPicker) R.string.live_mic_picker_auto_input_desc
                                    else R.string.live_mic_picker_auto_output_desc
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                        }
                        if (isAutoSelected) {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = stringResource(R.string.live_mic_badge_selected),
                                tint = accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                if (devices.isEmpty() && !isInputPicker) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = AccentAmber.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.WarningAmber,
                                contentDescription = null,
                                tint = AccentAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.live_mic_picker_no_speakers),
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textPrimary
                            )
                        }
                    }
                }

                devices.forEach { option ->
                    val isRowSelected = selectedKey.isNotBlank() && selectedKey == option.deviceKey
                    val badgeColor = when (option.badge) {
                        LiveMicDeviceRoleBadge.SPEAKER -> AccentEmerald
                        LiveMicDeviceRoleBadge.EARPHONE_TWS -> tokens.accentPrimary
                        LiveMicDeviceRoleBadge.HEADPHONES -> tokens.accentPrimary
                        LiveMicDeviceRoleBadge.AUX_WIRED -> AccentAmber
                        LiveMicDeviceRoleBadge.USB_AUDIO -> AccentEmerald
                        LiveMicDeviceRoleBadge.HDMI_AUDIO -> AccentEmerald
                        LiveMicDeviceRoleBadge.PHONE_MIC -> tokens.textSecondary
                        LiveMicDeviceRoleBadge.PHONE_SPEAKER -> AccentCoralRed
                    }
                    val badgeText = stringResource(
                        when (option.badge) {
                            LiveMicDeviceRoleBadge.SPEAKER -> R.string.live_mic_badge_speaker
                            LiveMicDeviceRoleBadge.EARPHONE_TWS -> R.string.live_mic_badge_earphone_tws
                            LiveMicDeviceRoleBadge.HEADPHONES -> R.string.live_mic_badge_headphones
                            LiveMicDeviceRoleBadge.AUX_WIRED -> R.string.live_mic_badge_aux
                            LiveMicDeviceRoleBadge.USB_AUDIO -> R.string.live_mic_badge_usb
                            LiveMicDeviceRoleBadge.HDMI_AUDIO -> R.string.live_mic_badge_hdmi
                            LiveMicDeviceRoleBadge.PHONE_MIC -> R.string.live_mic_badge_phone_mic
                            LiveMicDeviceRoleBadge.PHONE_SPEAKER -> R.string.live_mic_badge_phone_speaker
                        }
                    )
                    val rowIcon = when (option.badge) {
                        LiveMicDeviceRoleBadge.SPEAKER -> if (option.isBluetooth) AppIcons.BluetoothAudio else AppIcons.Speaker
                        LiveMicDeviceRoleBadge.EARPHONE_TWS -> AppIcons.Headphones
                        LiveMicDeviceRoleBadge.HEADPHONES -> AppIcons.Headphones
                        LiveMicDeviceRoleBadge.PHONE_MIC -> AppIcons.Mic
                        LiveMicDeviceRoleBadge.PHONE_SPEAKER -> AppIcons.SpeakerPhone
                        LiveMicDeviceRoleBadge.AUX_WIRED -> if (isInputPicker) AppIcons.Headphones else AppIcons.Speaker
                        LiveMicDeviceRoleBadge.USB_AUDIO -> if (isInputPicker) AppIcons.Headphones else AppIcons.Speaker
                        LiveMicDeviceRoleBadge.HDMI_AUDIO -> AppIcons.Speaker
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelect(option.deviceKey, option.displayName) }
                            .testTag("live_mic_device_option_${option.deviceKey}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isRowSelected) accent.copy(alpha = 0.14f) else tokens.elevatedSurface,
                        border = BorderStroke(
                            width = if (isRowSelected) 1.5.dp else 1.dp,
                            color = if (isRowSelected) accent.copy(alpha = 0.78f) else tokens.borderSubtle
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = rowIcon,
                                contentDescription = null,
                                tint = if (isRowSelected) accent else badgeColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = option.displayName,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = badgeColor.copy(alpha = 0.16f),
                                        border = BorderStroke(0.75.dp, badgeColor.copy(alpha = 0.45f))
                                    ) {
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = badgeColor,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text(
                                        text = option.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        color = tokens.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (isRowSelected || option.isActiveRouted) {
                                Icon(
                                    imageVector = AppIcons.Check,
                                    contentDescription = stringResource(
                                        if (isRowSelected) R.string.live_mic_badge_selected
                                        else R.string.live_mic_badge_active
                                    ),
                                    tint = if (isRowSelected) accent else AccentEmerald,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("live_mic_picker_done_btn")
            ) {
                Text(
                    text = stringResource(R.string.live_mic_picker_close),
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onOpenSystemAudioSettings,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("live_mic_picker_bt_settings_btn")
            ) {
                Icon(
                    imageVector = AppIcons.OpenInNew,
                    contentDescription = null,
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.live_mic_picker_open_bt_settings),
                    color = tokens.textSecondary
                )
            }
        }
    )
}

