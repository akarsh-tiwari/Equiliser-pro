package com.equiliser.dsp.ui.tabs

import android.content.Context
import android.view.View
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.R
import com.equiliser.dsp.audio.mic.DivineBedRuntimeState
import com.equiliser.dsp.audio.mic.LiveMicAiTelemetrySnapshot
import com.equiliser.dsp.audio.mic.LiveMicRuntimeSnapshot
import com.equiliser.dsp.audio.mic.LiveMicVadState
import com.equiliser.dsp.audio.mic.RoomCalibrationState
import com.equiliser.dsp.audio.mic.StudioRecorderState
import com.equiliser.dsp.audio.mic.StudioRecordingItem
import com.equiliser.dsp.audio.mic.VaultPlaybackState
import com.equiliser.dsp.model.DivineBedPreset
import com.equiliser.dsp.model.DivineBedScale
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicSmartMode
import com.equiliser.dsp.model.StudioRecorderFormat
import com.equiliser.dsp.model.StudioRecorderRetention
import com.equiliser.dsp.model.StudioRecorderSource
import com.equiliser.dsp.ui.components.StudioCard
import com.equiliser.dsp.ui.components.StudioPrecisionSlider
import com.equiliser.dsp.ui.components.StudioSegmentedControl
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.viewmodel.EnvironmentPermissions
import com.equiliser.dsp.viewmodel.EquiliserViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Shown ONLY if Overlay (`SYSTEM_ALERT_WINDOW`) or Android 14+ Full-Screen Intent permission is
 * missing, providing clean 1-tap jumps to system settings for reliable lock-screen/background HUD.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveMicPermissionReadinessStrip(
    permissions: EnvironmentPermissions,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View
) {
    val missingOverlay = !permissions.canDrawOverlays
    val missingFullScreen = !permissions.canUseFullScreenIntent
    if (!missingOverlay && !missingFullScreen) return

    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("live_mic_permission_readiness_strip"),
        shape = RoundedCornerShape(14.dp),
        color = AccentAmber.copy(alpha = 0.11f),
        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.45f))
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
                    tint = AccentAmber,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.live_mic_perm_strip_title),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = AccentAmber,
                    letterSpacing = 0.6.sp
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (missingOverlay) {
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            viewModel.openOverlayPermissionSettings(context)
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("live_mic_perm_overlay_btn"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.65f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = tokens.cardSurface,
                            contentColor = AccentAmber
                        )
                    ) {
                        Icon(
                            imageVector = AppIcons.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.live_mic_perm_overlay_btn),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (missingFullScreen) {
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            viewModel.openFullScreenIntentSettings(context)
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("live_mic_perm_fullscreen_btn"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.65f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = tokens.cardSurface,
                            contentColor = AccentAmber
                        )
                    ) {
                        Icon(
                            imageVector = AppIcons.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.live_mic_perm_fullscreen_btn),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact Live AI & Acoustic Telemetry Pill Card:
 * Displays VAD State (`SPEECH LOCKED` / `NOISE REJECTED` / `BLEED IGNORED`), Active Notches +
 * AEC Delay (ms), Live AGC Boost (dB), REC & Divine Bed badges, Mic AI Learning %, and 1-tap Reset.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveMicAiTelemetryPillCard(
    runtime: LiveMicRuntimeSnapshot,
    aiTelemetry: LiveMicAiTelemetrySnapshot,
    recorderState: StudioRecorderState,
    divineBedState: DivineBedRuntimeState,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current
    val (vadLabel, vadColor) = when {
        !runtime.isOnAir || runtime.isMuted -> "STANDBY" to tokens.textMuted
        aiTelemetry.vadState == LiveMicVadState.CONFIRMED_SPEECH ||
            aiTelemetry.vadState == LiveMicVadState.HANGOVER -> "SPEECH LOCKED" to AccentEmerald
        aiTelemetry.vadState == LiveMicVadState.SPEAKER_BLEED -> "BLEED IGNORED" to AccentAmber
        aiTelemetry.vadState == LiveMicVadState.AMBIENT_NOISE -> "NOISE REJECTED" to AccentCoralRed
        else -> "LISTENING" to tokens.accentSecondary
    }

    StudioCard(modifier = Modifier.testTag("live_mic_ai_telemetry_pill_card")) {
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
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(vadColor)
                    )
                    Text(
                        text = stringResource(R.string.live_mic_telemetry_header),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.6.sp
                    )
                }

                // Live REC / Divine Bed compact pills
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (recorderState.isRecording) {
                        TelemetryMiniBadge(
                            text = if (recorderState.isPausedByVad) "REC PAUSED" else "● REC",
                            color = AccentCoralRed
                        )
                    }
                    if (divineBedState.enabled) {
                        TelemetryMiniBadge(
                            text = if (divineBedState.isDucking) "BED DUCKED" else "DIVINE BED",
                            color = AccentAmber
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TelemetryMiniBadge(text = vadLabel, color = vadColor)
                TelemetryMiniBadge(
                    text = "NOTCHES ${aiTelemetry.activeNotchCount}/8",
                    color = if (aiTelemetry.activeNotchCount > 0) AccentAmber else tokens.textSecondary
                )
                TelemetryMiniBadge(
                    text = "AEC ${aiTelemetry.aecDelayMs.roundToInt()} ms",
                    color = tokens.accentSecondary
                )
                TelemetryMiniBadge(
                    text = String.format(Locale.US, "AGC %+.1f dB", aiTelemetry.agcBoostDb),
                    color = if (aiTelemetry.agcBoostDb > 0.5f) AccentEmerald else tokens.textSecondary
                )
                TelemetryMiniBadge(
                    text = "MIC AI ${aiTelemetry.learningConfidencePct}%",
                    color = tokens.accentPrimary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = aiTelemetry.learnedDeviceLabel.ifBlank { runtime.activeOutputRouteName },
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        viewModel.resetMicAiMemory()
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("live_mic_reset_ai_memory_btn"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Icon(
                        imageVector = AppIcons.Refresh,
                        contentDescription = null,
                        tint = tokens.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.live_mic_reset_ai_memory_btn),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryMiniBadge(
    text: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.42f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

/**
 * 4 One-Tap Smart Mic Modes + 3-Second "Auto-Calibrate Speaker & Room" Wizard Card.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveMicSmartModesAndCalibrateCard(
    config: LiveMicConfig,
    calibration: RoomCalibrationState,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current
    val activeSmartMode = remember(
        config.inFrontOfSpeakerMaxAntiFeedback,
        config.echoEnabled,
        config.whisperSensitivePickupEnabled
    ) {
        when {
            config.inFrontOfSpeakerMaxAntiFeedback -> LiveMicSmartMode.IN_FRONT_OF_SPEAKER
            config.whisperSensitivePickupEnabled -> LiveMicSmartMode.SOFT_VOICE_WHISPER
            config.echoEnabled && config.reverbMixPercent >= 25f -> LiveMicSmartMode.KARAOKE_SING_ALONG
            else -> LiveMicSmartMode.STUDIO_VOICE_PA
        }
    }

    StudioCard(modifier = Modifier.testTag("live_mic_smart_modes_calibrate_card")) {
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
                    text = stringResource(R.string.live_mic_smart_modes_header),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    letterSpacing = 0.6.sp
                )
            }

            // 4 One-Tap Smart Mic Mode Chips (2x2 clean wrap with >= 48dp touch targets)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LiveMicSmartMode.entries.forEach { mode ->
                    val selected = mode == activeSmartMode
                    Surface(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) {
                                viewModel.playUiTap(view)
                                viewModel.applyLiveMicSmartMode(mode)
                            }
                            .testTag("live_mic_smart_mode_${mode.name.lowercase(Locale.US)}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.elevatedSurface,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) tokens.accentPrimary else tokens.borderSubtle
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = mode.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) tokens.accentPrimary else tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = mode.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = tokens.borderSubtle.copy(alpha = 0.45f))

            // 3-Second "Auto-Calibrate Speaker & Room" Wizard Button + Live Progress
            Button(
                onClick = {
                    viewModel.playUiTap(view)
                    viewModel.startLiveMicRoomAutoCalibration()
                },
                enabled = !calibration.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("live_mic_auto_calibrate_btn"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentSecondary,
                    contentColor = Color.Black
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
                        if (calibration.isRunning) R.string.live_mic_calibrating_btn
                        else R.string.live_mic_auto_calibrate_btn
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            AnimatedVisibility(visible = calibration.isRunning) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { calibration.progressFraction.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = AccentEmerald,
                        trackColor = tokens.elevatedSurface
                    )
                    Text(
                        text = calibration.phaseLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentEmerald
                    )
                }
            }

            val summary = calibration.completedSummary
            if (!calibration.isRunning && !summary.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = AccentEmerald.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "Calibrated • $summary",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        color = AccentEmerald,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }

            val calError = calibration.errorMessage
            if (!calibration.isRunning && !calError.isNullOrBlank()) {
                Text(
                    text = calError,
                    style = MaterialTheme.typography.bodySmall,
                    color = AccentAmber
                )
            }
        }
    }
}

/**
 * Compact "Stage Divine Bed" Card:
 * Zero-copyright offline procedural Divine & Stage synth presets (Sacred Tanpura default first),
 * Bed Volume (default 22%), Auto-Ducking Depth (-4..-18 dB), Tonic Scale selector (C/C#/D/G),
 * Custom Local Audio SAF picker, and Include-in-Recording toggle.
 */
@Composable
internal fun StageDivineBedCard(
    config: LiveMicConfig,
    bedState: DivineBedRuntimeState,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current
    val customAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLiveMicCustomDivineTrack(context, uri)
        }
    }

    StudioCard(modifier = Modifier.testTag("live_mic_divine_bed_card")) {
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
                        imageVector = AppIcons.MusicNote,
                        contentDescription = null,
                        tint = AccentAmber,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = stringResource(R.string.live_mic_divine_bed_header),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.6.sp
                    )
                }

                if (bedState.enabled) {
                    val statusText = when {
                        bedState.isDucking -> String.format(Locale.US, "DUCK %+.0f dB", bedState.currentDuckGainDb)
                        bedState.isBlooming -> "BLOOMING"
                        else -> "ACTIVE • ${config.divineBedVolumePercent.roundToInt()}%"
                    }
                    TelemetryMiniBadge(
                        text = statusText,
                        color = if (bedState.isDucking) AccentEmerald else AccentAmber
                    )
                }
            }

            // Master Toggle
            Part2ToggleRow(
                title = stringResource(R.string.live_mic_divine_bed_enable),
                subtitle = stringResource(R.string.live_mic_divine_bed_desc),
                checked = config.divineBedEnabled,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicDivineBedEnabled(it)
                },
                switchTestTag = "live_mic_divine_bed_switch",
                accentColor = AccentAmber
            )

            // Horizontal Divine & Stage Preset Chips (Divine Priority First)
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(DivineBedPreset.entries) { preset ->
                    val selected = config.divineBedPreset == preset
                    Surface(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) {
                                viewModel.playUiTap(view)
                                if (preset == DivineBedPreset.CUSTOM_LOCAL_TRACK &&
                                    !bedState.customTrackLoaded &&
                                    config.divineBedCustomTrackUri.isBlank()
                                ) {
                                    customAudioLauncher.launch(arrayOf("audio/*"))
                                } else {
                                    viewModel.setLiveMicDivineBedPreset(preset)
                                }
                            }
                            .testTag("live_mic_divine_preset_${preset.name.lowercase(Locale.US)}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) AccentAmber.copy(alpha = 0.18f) else tokens.elevatedSurface,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) AccentAmber else tokens.borderSubtle
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = preset.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) AccentAmber else tokens.textPrimary,
                                maxLines = 1
                            )
                            Text(
                                text = if (preset == DivineBedPreset.CUSTOM_LOCAL_TRACK && bedState.customTrackName.isNotBlank()) {
                                    bedState.customTrackName
                                } else {
                                    preset.subtitle
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Tonic Scale Selector (C / C# / D / G) for Indian/Divine presets
            if (config.divineBedPreset.supportsScale) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.live_mic_divine_bed_scale_label),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textSecondary,
                        letterSpacing = 0.5.sp
                    )
                    StudioSegmentedControl(
                        options = DivineBedScale.entries.map { it to it.label },
                        selected = config.divineBedScale,
                        onSelect = {
                            viewModel.playUiTap(view)
                            viewModel.setLiveMicDivineBedScale(it)
                        },
                        modifier = Modifier.testTag("live_mic_divine_bed_scale_segmented")
                    )
                }
            }

            // Custom Local Track SAF Picker button
            if (config.divineBedPreset == DivineBedPreset.CUSTOM_LOCAL_TRACK) {
                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        customAudioLauncher.launch(arrayOf("audio/*"))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("live_mic_divine_bed_pick_track_btn"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.55f))
                ) {
                    Icon(
                        imageVector = AppIcons.FolderOpen,
                        contentDescription = null,
                        tint = AccentAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            bedState.customTrackLoading -> "Decoding Audio Loop…"
                            bedState.customTrackName.isNotBlank() -> "Track: ${bedState.customTrackName} (Change)"
                            else -> stringResource(R.string.live_mic_divine_bed_pick_track)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = AccentAmber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!bedState.customTrackError.isNullOrBlank()) {
                    Text(
                        text = bedState.customTrackError,
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentCoralRed
                    )
                }
            }

            // Bed Volume Slider (0-100%, default 22%)
            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_divine_bed_volume),
                value = config.divineBedVolumePercent,
                valueRange = 0f..100f,
                valueLabel = "${config.divineBedVolumePercent.roundToInt()}%",
                onValueChange = { viewModel.setLiveMicDivineBedVolume(it) },
                accentStart = AccentAmber,
                accentEnd = tokens.accentPrimary,
                sliderTestTag = "live_mic_divine_bed_volume_slider"
            )

            // 3-Second Solo "Test bed" Preview Button
            OutlinedButton(
                onClick = {
                    viewModel.playUiTap(view)
                    viewModel.runLiveMicDivineBedTest3s()
                },
                enabled = !bedState.isBedTestRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("live_mic_divine_bed_test_btn"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.65f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (bedState.isBedTestRunning) AccentAmber.copy(alpha = 0.16f) else Color.Transparent,
                    contentColor = AccentAmber
                )
            ) {
                Icon(
                    imageVector = AppIcons.MusicNote,
                    contentDescription = null,
                    tint = AccentAmber,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        if (bedState.isBedTestRunning) R.string.live_mic_testing_bed_btn
                        else R.string.live_mic_test_bed_btn
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            // Auto-Ducking Depth Slider (-4 dB to -18 dB, default -10 dB)
            StudioPrecisionSlider(
                label = stringResource(R.string.live_mic_divine_bed_duck_depth),
                value = config.divineBedAutoDuckDepthDb,
                valueRange = 4f..18f,
                valueLabel = "-${config.divineBedAutoDuckDepthDb.roundToInt()} dB",
                onValueChange = { viewModel.setLiveMicDivineBedAutoDuckDepth(it) },
                accentStart = AccentEmerald,
                accentEnd = AccentAmber,
                sliderTestTag = "live_mic_divine_bed_duck_slider"
            )

            // Include Bed in Studio Recording toggle
            Part2ToggleRow(
                title = stringResource(R.string.live_mic_divine_bed_include_rec),
                subtitle = stringResource(R.string.live_mic_divine_bed_include_rec_desc),
                checked = config.divineBedIncludeInRecording ||
                    config.studioRecorderSource == StudioRecorderSource.VOICE_PLUS_DIVINE_BED,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicDivineBedIncludeInRecording(it)
                },
                switchTestTag = "live_mic_divine_bed_include_rec_switch",
                accentColor = AccentAmber
            )
        }
    }
}

/**
 * Studio Background Voice Recorder Card + trigger for the in-app "Enhanced Voice Vault" modal sheet.
 */
@Composable
internal fun StudioVoiceRecorderCard(
    config: LiveMicConfig,
    runtime: LiveMicRuntimeSnapshot,
    recorderState: StudioRecorderState,
    recordings: List<StudioRecordingItem>,
    playbackState: VaultPlaybackState,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View
) {
    val tokens = LocalEquiliserTokens.current
    var showVaultSheet by remember { mutableStateOf(false) }

    StudioCard(modifier = Modifier.testTag("live_mic_studio_recorder_card")) {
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
                        imageVector = AppIcons.FiberManualRecord,
                        contentDescription = null,
                        tint = if (recorderState.isRecording) AccentCoralRed else tokens.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.live_mic_recorder_header),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.6.sp
                    )
                }

                if (recorderState.isRecording) {
                    TelemetryMiniBadge(
                        text = if (recorderState.isPausedByVad) {
                            "VAD PAUSED • ${formatDurationMs(recorderState.elapsedMs)}"
                        } else {
                            "REC • ${formatDurationMs(recorderState.elapsedMs)}"
                        },
                        color = AccentCoralRed
                    )
                } else {
                    Text(
                        text = formatStorageBytes(recorderState.totalStorageBytes),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        color = tokens.textMuted
                    )
                }
            }

            // Primary REC + Open Voice Vault Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        viewModel.playUiTap(view)
                        viewModel.toggleLiveMicRecording()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("live_mic_recorder_toggle_btn"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (recorderState.isRecording) AccentCoralRed else tokens.accentPrimary,
                        contentColor = Color.White
                    )
                ) {
                    Icon(
                        imageVector = if (recorderState.isRecording) AppIcons.Stop else AppIcons.FiberManualRecord,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (recorderState.isRecording) R.string.live_mic_recorder_stop
                            else R.string.live_mic_recorder_start
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                OutlinedButton(
                    onClick = {
                        viewModel.playUiTap(view)
                        viewModel.refreshLiveMicVoiceVault()
                        showVaultSheet = true
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("live_mic_open_vault_btn"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.55f))
                ) {
                    Icon(
                        imageVector = AppIcons.LibraryMusic,
                        contentDescription = null,
                        tint = tokens.accentSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.live_mic_recorder_open_vault, recordings.size),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accentSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!runtime.isOnAir && !recorderState.isRecording) {
                Text(
                    text = "Go ON AIR (or enable Auto-Record below) to capture studio-processed audio.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textMuted
                )
            }

            // Capture Source (Voice Only vs Voice + Bed)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.live_mic_recorder_source_label),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textSecondary
                )
                StudioSegmentedControl(
                    options = listOf(
                        StudioRecorderSource.VOICE_ONLY to "Voice Only",
                        StudioRecorderSource.VOICE_PLUS_DIVINE_BED to "Voice + Divine Bed"
                    ),
                    selected = config.studioRecorderSource,
                    onSelect = {
                        viewModel.playUiTap(view)
                        viewModel.setLiveMicRecorderSource(it)
                    },
                    modifier = Modifier.testTag("live_mic_recorder_source_segmented")
                )
            }

            // Recording Format (AAC .m4a vs Lossless .wav)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.live_mic_recorder_format_label),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textSecondary
                )
                StudioSegmentedControl(
                    options = listOf(
                        StudioRecorderFormat.AAC_M4A to "Studio AAC (.m4a)",
                        StudioRecorderFormat.LOSSLESS_WAV to "Lossless WAV"
                    ),
                    selected = config.studioRecorderFormat,
                    onSelect = {
                        viewModel.playUiTap(view)
                        viewModel.setLiveMicRecorderFormat(it)
                    },
                    modifier = Modifier.testTag("live_mic_recorder_format_segmented")
                )
            }

            Part2ToggleRow(
                title = stringResource(R.string.live_mic_recorder_vad_skip_title),
                subtitle = stringResource(R.string.live_mic_recorder_vad_skip_desc),
                checked = config.studioRecorderVadSilenceSkip,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicRecorderVadSilenceSkip(it)
                },
                switchTestTag = "live_mic_recorder_vad_skip_switch",
                accentColor = AccentEmerald
            )

            Part2ToggleRow(
                title = stringResource(R.string.live_mic_recorder_auto_rec_title),
                subtitle = stringResource(R.string.live_mic_recorder_auto_rec_desc),
                checked = config.studioRecorderAutoRecordOnLive,
                onCheckedChange = {
                    viewModel.playUiTap(view)
                    viewModel.setLiveMicRecorderAutoRecordOnLive(it)
                },
                switchTestTag = "live_mic_recorder_auto_rec_switch",
                accentColor = AccentCoralRed
            )

            // Vault Retention Policy
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.live_mic_recorder_retention_label),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textSecondary
                )
                StudioSegmentedControl(
                    options = StudioRecorderRetention.entries.map { it to it.title },
                    selected = config.studioRecorderRetention,
                    onSelect = {
                        viewModel.playUiTap(view)
                        viewModel.setLiveMicRecorderRetention(it)
                    },
                    modifier = Modifier.testTag("live_mic_recorder_retention_segmented")
                )
            }
        }
    }

    if (showVaultSheet) {
        EnhancedVoiceVaultModalSheet(
            recordings = recordings,
            recorderState = recorderState,
            playbackState = playbackState,
            context = context,
            viewModel = viewModel,
            view = view,
            onDismiss = {
                viewModel.stopVaultPlayback()
                showVaultSheet = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EnhancedVoiceVaultModalSheet(
    recordings: List<StudioRecordingItem>,
    recorderState: StudioRecorderState,
    playbackState: VaultPlaybackState,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var renameTarget by remember { mutableStateOf<StudioRecordingItem?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<StudioRecordingItem?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardSurface,
        modifier = Modifier.testTag("live_mic_voice_vault_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.live_mic_vault_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "${recordings.size} sessions • ${formatStorageBytes(recorderState.totalStorageBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textMuted
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("live_mic_vault_close_btn")
                ) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = stringResource(R.string.btn_close),
                        tint = tokens.textSecondary
                    )
                }
            }

            // Studio Playback Polish Toggle
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Part2ToggleRow(
                        title = stringResource(R.string.live_mic_vault_polish_title),
                        subtitle = stringResource(R.string.live_mic_vault_polish_desc),
                        checked = playbackState.studioPolishEnabled,
                        onCheckedChange = {
                            viewModel.playUiTap(view)
                            viewModel.setVaultStudioPolishEnabled(it)
                        },
                        switchTestTag = "live_mic_vault_polish_switch",
                        accentColor = AccentEmerald
                    )
                }
            }

            if (recordings.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = tokens.elevatedSurface,
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Text(
                        text = stringResource(R.string.live_mic_vault_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textMuted,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(recordings, key = { it.id }) { item ->
                        val isCurrent = playbackState.playingItemId == item.id
                        val isPlayingThis = isCurrent && playbackState.isPlaying
                        val dateStr = remember(item.timestampMs) {
                            SimpleDateFormat("MMM d • HH:mm", Locale.getDefault()).format(Date(item.timestampMs))
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("live_mic_vault_item_${item.id}"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) tokens.accentPrimary.copy(alpha = 0.10f) else tokens.elevatedSurface,
                            border = BorderStroke(
                                width = if (isCurrent) 1.5.dp else 1.dp,
                                color = if (isCurrent) tokens.accentPrimary else tokens.borderSubtle
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = {
                                            viewModel.playUiTap(view)
                                            viewModel.togglePlayVaultRecording(item)
                                        },
                                        modifier = Modifier.testTag("live_mic_vault_play_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = if (isPlayingThis) AppIcons.Pause else AppIcons.PlayArrow,
                                            contentDescription = if (isPlayingThis) "Pause recording" else "Play recording",
                                            tint = tokens.accentPrimary,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = tokens.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "$dateStr • ${formatDurationMs(item.durationMs)} • ${formatStorageBytes(item.sizeBytes)}",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = tokens.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                append(item.speakerTag)
                                                append(" • ")
                                                append(item.modeTag)
                                                if (item.includesDivineBed) append(" • +Bed")
                                                append(" • ")
                                                append(item.format.extension.uppercase(Locale.US))
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.accentSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            viewModel.playUiTap(view)
                                            viewModel.shareVaultRecording(context, item)
                                        },
                                        modifier = Modifier.testTag("live_mic_vault_share_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Share,
                                            contentDescription = "Share recording",
                                            tint = tokens.textSecondary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            viewModel.playUiTap(view)
                                            renameTarget = item
                                            renameDraft = item.title
                                        },
                                        modifier = Modifier.testTag("live_mic_vault_rename_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Edit,
                                            contentDescription = "Rename recording",
                                            tint = tokens.textSecondary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            viewModel.playUiTap(view)
                                            deleteTarget = item
                                        },
                                        modifier = Modifier.testTag("live_mic_vault_delete_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.DeleteOutline,
                                            contentDescription = "Delete recording",
                                            tint = AccentCoralRed,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                // Interactive Seek Bar for the currently loaded/playing item
                                if (isCurrent && playbackState.durationMs > 0L) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Slider(
                                            value = playbackState.positionMs.toFloat()
                                                .coerceIn(0f, playbackState.durationMs.toFloat()),
                                            onValueChange = { viewModel.seekVaultPlayback(it.toLong()) },
                                            valueRange = 0f..playbackState.durationMs.toFloat(),
                                            colors = SliderDefaults.colors(
                                                thumbColor = tokens.accentPrimary,
                                                activeTrackColor = tokens.accentPrimary
                                            )
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = formatDurationMs(playbackState.positionMs),
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = tokens.textMuted
                                            )
                                            Text(
                                                text = formatDurationMs(playbackState.durationMs),
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = tokens.textMuted
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Rename Dialog
    val renaming = renameTarget
    if (renaming != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.live_mic_vault_rename_title)) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it.take(64) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_mic_vault_rename_input")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameVaultRecording(renaming.id, renameDraft)
                        renameTarget = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.live_mic_vault_rename_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    // Delete Confirmation Dialog
    val deleting = deleteTarget
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.live_mic_vault_delete_title)) },
            text = { Text("Delete \"${deleting.title}\" permanently from the Voice Vault?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteVaultRecording(deleting.id)
                        deleteTarget = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(R.string.live_mic_vault_delete_confirm),
                        color = AccentCoralRed
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}

@Composable
private fun Part2ToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTestTag: String,
    accentColor: Color
) {
    val tokens = LocalEquiliserTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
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
                    color = tokens.textMuted
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTestTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accentColor
            )
        )
    }
}

private fun formatDurationMs(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

private fun formatStorageBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        safe >= 1024L -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
        else -> "$safe B"
    }
}
