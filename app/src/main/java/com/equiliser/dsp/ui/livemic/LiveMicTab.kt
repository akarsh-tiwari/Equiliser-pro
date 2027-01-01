package com.equiliser.dsp.ui.livemic

import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.audio.mic.LiveMicInputSource
import com.equiliser.dsp.audio.mic.LiveMicOutputTarget
import com.equiliser.dsp.audio.mic.LiveMicPreset
import com.equiliser.dsp.service.LiveMicForegroundService
import com.equiliser.dsp.ui.components.StudioCard
import com.equiliser.dsp.ui.components.StudioPrecisionSlider
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale

@Composable
fun LiveMicTab(
    hasRecordAudioPermission: Boolean,
    onRequestRecordAudioPermission: () -> Unit,
    onShowBanner: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as EquiliserApp }
    val liveMic = remember(app) { app.liveMicController }
    val state by liveMic.state.collectAsStateWithLifecycle()
    val telemetry by liveMic.telemetry.collectAsStateWithLifecycle()
    val tokens = LocalEquiliserTokens.current

    // Strict section lifecycle isolation: only arm mic/routing/volume triggers while inside
    // Live Mic tab (or when the user explicitly enables "Keep Broadcast Active").
    DisposableEffect(liveMic) {
        liveMic.enterLiveMicSection()
        onDispose {
            liveMic.exitLiveMicSection()
        }
    }

    val isOnAir = state.isLive && !state.isMuted
    val isSpeaking = isOnAir && telemetry.isHumanSpeaking
    val statusAccent by animateColorAsState(
        targetValue = when {
            telemetry.howlingDetected -> AccentCoralRed
            isOnAir -> AccentEmerald
            else -> tokens.accentPrimary
        },
        animationSpec = tween(250),
        label = "liveMicAccent"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("tab_live_mic_root"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Hero Broadcast Deck & 60fps Pulse Visualizer
        StudioCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "LIVE MIC / MEGAPHONE",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.0.sp
                            ),
                            color = tokens.accentPrimary
                        )
                        Text(
                            text = state.engineBackendLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = tokens.textSecondary
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = statusAccent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.6f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(statusAccent)
                            )
                            Text(
                                text = when {
                                    telemetry.howlingDetected -> "HOWL DUCK"
                                    isSpeaking -> "VOICE DETECTED"
                                    isOnAir -> "SILENT FLOOR (0.0)"
                                    state.isLive -> "MUTED"
                                    else -> "STANDBY"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.6.sp
                                ),
                                color = statusAccent
                            )
                        }
                    }
                }

                // Live DJ Talkover / VAD state pill strip
                if (isOnAir || state.isMusicDucked) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isSpeaking) AccentEmerald.copy(alpha = 0.14f) else tokens.elevatedSurface,
                            border = BorderStroke(1.dp, if (isSpeaking) AccentEmerald.copy(alpha = 0.55f) else tokens.borderSubtle),
                            modifier = Modifier.testTag("live_mic_vad_status_chip")
                        ) {
                            Text(
                                text = if (isSpeaking) "VAD • HUMAN VOICE" else "VAD • GATE 0.0f",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                color = if (isSpeaking) AccentEmerald else tokens.textMuted,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        if (state.talkoverDuckingEnabled) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (state.isMusicDucked) AccentAmber.copy(alpha = 0.16f) else tokens.elevatedSurface,
                                border = BorderStroke(1.dp, if (state.isMusicDucked) AccentAmber.copy(alpha = 0.6f) else tokens.borderSubtle),
                                modifier = Modifier.testTag("live_mic_duck_status_chip")
                            ) {
                                Text(
                                    text = if (state.isMusicDucked) "MUSIC DUCKED (${state.talkoverDuckLevelPercent.toInt()}%)" else "TALKOVER ARMED",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                    color = if (state.isMusicDucked) AccentAmber else tokens.textSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                // Safety Warning if no external speaker connected
                if (state.safetyWarningActive) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("live_mic_safety_warning"),
                        shape = RoundedCornerShape(12.dp),
                        color = AccentAmber.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.WarningAmber,
                                contentDescription = "Feedback warning",
                                tint = AccentAmber,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "No External Speaker Connected",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = AccentAmber
                                )
                                Text(
                                    text = if (state.safetyAttenuationApplied) {
                                        "Auto-attenuated -20 dB to prevent instant phone-speaker feedback loop. Connect BT/AUX speaker for full power."
                                    } else {
                                        "Full gain override active on phone speaker — watch for acoustic feedback!"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }
                }

                state.errorMessage?.let { err ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = AccentCoralRed.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, AccentCoralRed.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFFB4AB),
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { liveMic.clearError() }) {
                                Icon(
                                    imageVector = AppIcons.Close,
                                    contentDescription = "Dismiss error",
                                    tint = Color(0xFFFFB4AB),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                // 60fps Circular Neon Pulse Visualizer (exact flat zero when silent)
                LiveMicCircularPulseVisualizer(
                    isOnAir = isOnAir,
                    isSpeaking = isSpeaking,
                    rmsLevel = telemetry.outputRms,
                    peakLevel = telemetry.outputPeak,
                    spectrum16 = telemetry.spectrum16,
                    howlingDetected = telemetry.howlingDetected,
                    activeColor = statusAccent,
                    sizeDp = 212.dp,
                    onClick = {
                        if (!hasRecordAudioPermission) {
                            onRequestRecordAudioPermission()
                        } else if (!state.isLive || state.isMuted) {
                            LiveMicForegroundService.startLiveService(context)
                        } else {
                            liveMic.setMuted(true, triggerHaptic = true)
                        }
                    }
                )

                LiveMicWaveformBar(
                    isOnAir = isOnAir,
                    isSpeaking = isSpeaking,
                    spectrum16 = telemetry.spectrum16,
                    activeColor = statusAccent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                )

                // Telemetry Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LiveMicMetricTile(
                        label = "LATENCY",
                        value = if (state.isLive) String.format(Locale.US, "%.1f ms", telemetry.latencyMs) else "--",
                        modifier = Modifier.weight(1f)
                    )
                    LiveMicMetricTile(
                        label = "AGC LIFT",
                        value = String.format(Locale.US, "+%.1f dB", telemetry.agcBoostDb.coerceAtLeast(0f)),
                        modifier = Modifier.weight(1f)
                    )
                    LiveMicMetricTile(
                        label = "COMP GR",
                        value = String.format(Locale.US, "-%.1f dB", telemetry.gainReductionDb.coerceAtLeast(0f)),
                        modifier = Modifier.weight(1f)
                    )
                    LiveMicMetricTile(
                        label = "NOTCHES",
                        value = "${telemetry.activeNotches}",
                        modifier = Modifier.weight(1f)
                    )
                }

                // Primary Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (!hasRecordAudioPermission) {
                                onRequestRecordAudioPermission()
                            } else if (isOnAir) {
                                liveMic.setMuted(true, triggerHaptic = true)
                            } else {
                                LiveMicForegroundService.startLiveService(context)
                            }
                        },
                        modifier = Modifier
                            .weight(1.2f)
                            .heightIn(min = 48.dp)
                            .testTag("live_mic_primary_toggle_btn"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isOnAir) AccentCoralRed else AccentEmerald,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = if (isOnAir) AppIcons.MicOff else AppIcons.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isOnAir) "Mute Mic" else "Go Live",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            if (state.isLive) {
                                LiveMicForegroundService.stopService(context)
                            }
                        },
                        enabled = state.isLive,
                        modifier = Modifier
                            .weight(0.8f)
                            .heightIn(min = 48.dp)
                            .testTag("live_mic_stop_btn"),
                        border = BorderStroke(1.dp, tokens.borderSubtle),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Stop,
                            contentDescription = null,
                            tint = tokens.textPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Stop", color = tokens.textPrimary)
                    }
                }

                // Secondary Actions: Panic Mute, WAV Record, Lock-Screen HUD preview
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { liveMic.triggerPanicMute() },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("live_mic_panic_mute_btn"),
                        border = BorderStroke(1.dp, AccentCoralRed.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "Panic",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = AccentCoralRed
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            if (!state.isLive) {
                                onShowBanner("Start Live Mic first to record WAV.")
                            } else {
                                val started = liveMic.toggleRecording()
                                onShowBanner(if (started) "Recording local WAV broadcast…" else "Saved Live Mic WAV recording")
                            }
                        },
                        modifier = Modifier
                            .weight(1.2f)
                            .heightIn(min = 48.dp)
                            .testTag("live_mic_record_wav_btn"),
                        border = BorderStroke(
                            1.dp,
                            if (state.isRecording) AccentCoralRed else tokens.borderSubtle
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.FiberManualRecord,
                            contentDescription = null,
                            tint = if (state.isRecording) AccentCoralRed else tokens.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (state.isRecording) formatElapsed(state.recordingElapsedSec) else "REC WAV",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = if (state.isRecording) AccentCoralRed else tokens.textPrimary
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            context.startActivity(
                                Intent(context, LiveMicLockScreenActivity::class.java)
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("live_mic_open_hud_btn"),
                        border = BorderStroke(1.dp, tokens.borderSubtle),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "HUD",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = tokens.accentSecondary
                        )
                    }
                }
            }
        }

        // 2. One-Tap Studio Voice Presets
        StudioCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "VOICE PROFILES",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    ),
                    color = tokens.accentPrimary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LiveMicPreset.entries.forEach { preset ->
                        val selected = preset == state.activePreset
                        FilterChip(
                            selected = selected,
                            onClick = { liveMic.selectPreset(preset) },
                            label = {
                                Text(
                                    text = preset.displayName,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.18f),
                                selectedLabelColor = tokens.accentPrimary,
                                containerColor = tokens.elevatedSurface,
                                labelColor = tokens.textSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = tokens.borderSubtle,
                                selectedBorderColor = tokens.accentPrimary
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("live_mic_preset_${preset.id}")
                        )
                    }
                }
                Text(
                    text = state.activePreset.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.textSecondary
                )
            }
        }

        // 3. Smart Audio Routing (Mic Input -> Speaker Output)
        StudioCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SMART AUDIO ROUTING",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = tokens.accentPrimary
                    )
                    IconButton(
                        onClick = { liveMic.refreshRoutes() },
                        modifier = Modifier.testTag("live_mic_refresh_routes_btn")
                    ) {
                        Icon(
                            imageVector = AppIcons.Refresh,
                            contentDescription = "Refresh audio devices",
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Text(
                    text = "Input Mic: ${state.routeInfo.inputDeviceName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textPrimary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LiveMicInputSource.entries.forEach { src ->
                        val selected = src == state.inputSource
                        FilterChip(
                            selected = selected,
                            onClick = { liveMic.setInputSource(src) },
                            label = { Text(src.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.16f),
                                selectedLabelColor = tokens.accentSecondary
                            ),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        )
                    }
                }

                Text(
                    text = "Output Speaker: ${state.routeInfo.outputDeviceName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textPrimary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LiveMicOutputTarget.entries.forEach { target ->
                        val selected = target == state.outputTarget
                        FilterChip(
                            selected = selected,
                            onClick = { liveMic.setOutputTarget(target) },
                            label = { Text(target.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.16f),
                                selectedLabelColor = tokens.accentPrimary
                            ),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        )
                    }
                }
            }
        }

        // 4. Vocal Clarity, Whisper-Boost & Bass DSP Sliders
        StudioCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "VOCAL DSP & BASS EQ",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    ),
                    color = tokens.accentPrimary
                )
                val p = state.params
                StudioPrecisionSlider(
                    label = "Pre-Amp / Whisper Boost Gain",
                    value = p.preampGainDb,
                    valueRange = -6f..24f,
                    valueLabel = String.format(Locale.US, "%+.1f dB", p.preampGainDb),
                    onValueChange = { v -> liveMic.updateParams { it.copy(preampGainDb = v) } },
                    sliderTestTag = "live_mic_preamp_slider"
                )
                StudioPrecisionSlider(
                    label = "Sub-Bass & Punch Boost (${p.bassFreqHz.toInt()} Hz)",
                    value = p.bassBoostDb,
                    valueRange = 0f..15f,
                    valueLabel = String.format(Locale.US, "+%.1f dB", p.bassBoostDb),
                    onValueChange = { v -> liveMic.updateParams { it.copy(bassBoostDb = v) } },
                    sliderTestTag = "live_mic_bass_slider"
                )
                StudioPrecisionSlider(
                    label = "Bass Frequency",
                    value = p.bassFreqHz,
                    valueRange = 60f..120f,
                    valueLabel = "${p.bassFreqHz.toInt()} Hz",
                    onValueChange = { v -> liveMic.updateParams { it.copy(bassFreqHz = v) } }
                )
                StudioPrecisionSlider(
                    label = "Vocal Presence Boost (${(p.vocalPresenceFreqHz / 1000f).let { String.format(Locale.US, "%.1f kHz", it) }})",
                    value = p.vocalPresenceDb,
                    valueRange = 0f..12f,
                    valueLabel = String.format(Locale.US, "+%.1f dB", p.vocalPresenceDb),
                    onValueChange = { v -> liveMic.updateParams { it.copy(vocalPresenceDb = v) } },
                    sliderTestTag = "live_mic_presence_slider"
                )
                StudioPrecisionSlider(
                    label = "High-Pass Rumble Filter",
                    value = p.rumbleHpfHz,
                    valueRange = 40f..130f,
                    valueLabel = "${p.rumbleHpfHz.toInt()} Hz",
                    onValueChange = { v -> liveMic.updateParams { it.copy(rumbleHpfHz = v) } }
                )
                StudioPrecisionSlider(
                    label = "Adaptive Noise Gate Threshold",
                    value = p.noiseGateThresholdDb,
                    valueRange = -65f..-20f,
                    valueLabel = String.format(Locale.US, "%.0f dB", p.noiseGateThresholdDb),
                    onValueChange = { v -> liveMic.updateParams { it.copy(noiseGateThresholdDb = v) } }
                )
            }
        }

        // 5. Anti-Feedback, De-Plosive & Hardware Volume Trigger Controls
        StudioCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "ANTI-FEEDBACK & HARDWARE TRIGGER",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    ),
                    color = tokens.accentPrimary
                )

                val p = state.params
                LiveMicToggleRow(
                    title = "Strict Human-Voice VAD (Anti-Scratch)",
                    subtitle = "Formant-based detector (85 Hz–3.4 kHz, flatness & ZCR). Rejects scratches, taps & hiss with exact 0.0 silent floor.",
                    checked = p.strictVoiceVadEnabled,
                    testTag = "live_mic_strict_vad_switch",
                    onCheckedChange = { on -> liveMic.updateParams { it.copy(strictVoiceVadEnabled = on) } }
                )

                HorizontalDivider(color = tokens.borderSubtle)

                LiveMicToggleRow(
                    title = "DJ Talkover Auto-Ducking",
                    subtitle = "Lowers background music instantly (22 ms attack) when you speak, holds 300 ms, then fades smoothly back to 100%.",
                    checked = state.talkoverDuckingEnabled,
                    testTag = "live_mic_talkover_switch",
                    onCheckedChange = { liveMic.setTalkoverDuckingEnabled(it) }
                )
                if (state.talkoverDuckingEnabled) {
                    StudioPrecisionSlider(
                        label = "Target Music Duck Level",
                        value = state.talkoverDuckLevelPercent,
                        valueRange = 15f..40f,
                        valueLabel = "${state.talkoverDuckLevelPercent.toInt()}%",
                        onValueChange = { liveMic.setTalkoverDuckLevelPercent(it) },
                        sliderTestTag = "live_mic_talkover_level_slider"
                    )
                    LiveMicToggleRow(
                        title = "Stream Volume Fallback (No-Popup)",
                        subtitle = "Only when Equalizer DSP is bypassed: silently lowers STREAM_MUSIC (flags=0) and restores the exact volume index.",
                        checked = state.talkoverStreamFallbackEnabled,
                        testTag = "live_mic_talkover_fallback_switch",
                        onCheckedChange = { liveMic.setTalkoverStreamFallbackEnabled(it) }
                    )
                }

                HorizontalDivider(color = tokens.borderSubtle)

                LiveMicToggleRow(
                    title = "Enable Volume Button Mic Trigger",
                    subtitle = "Vol UP = Live Mic ON • Vol DOWN = Mute. Strictly active ONLY inside Live Mic (or when Keep Broadcast Active is ON).",
                    checked = state.volumeTriggerEnabled,
                    testTag = "live_mic_volume_trigger_switch",
                    onCheckedChange = { enabled ->
                        liveMic.setVolumeTriggerEnabled(enabled)
                        if (enabled && hasRecordAudioPermission) {
                            LiveMicForegroundService.startArmedService(context)
                            onShowBanner("Volume trigger armed — Vol Up = ON, Vol Down = Mute")
                        } else if (!enabled && !state.isLive) {
                            LiveMicForegroundService.stopService(context)
                        }
                    }
                )
                LiveMicToggleRow(
                    title = "Keep Live Broadcast Active When Leaving Tab",
                    subtitle = "OFF by default for strict isolation: leaving Live Mic stops the mic service, WakeLock & volume interceptor completely.",
                    checked = state.keepBroadcastInBackground,
                    testTag = "live_mic_keep_bg_switch",
                    onCheckedChange = { liveMic.setKeepBroadcastInBackground(it) }
                )
                LiveMicToggleRow(
                    title = "Auto-Show Lock-Screen Mic HUD",
                    subtitle = "Wake sleek ON AIR visualizer over the lock screen on Volume Up",
                    checked = state.lockScreenHudEnabled,
                    onCheckedChange = { liveMic.setLockScreenHudEnabled(it) }
                )

                HorizontalDivider(color = tokens.borderSubtle)

                LiveMicToggleRow(
                    title = "Frequency-Shift Feedback Suppressor",
                    subtitle = "Hilbert SSB +${String.format(Locale.US, "%.1f", p.freqShiftHz)} Hz shift stops howling loops",
                    checked = p.freqShiftEnabled,
                    onCheckedChange = { on -> liveMic.updateParams { it.copy(freqShiftEnabled = on) } }
                )
                LiveMicToggleRow(
                    title = "Auto-Notch & Panic Auto-Ducking",
                    subtitle = "Detects ringing spikes and notches them before screeches occur",
                    checked = p.autoNotchEnabled,
                    onCheckedChange = { on ->
                        liveMic.updateParams { it.copy(autoNotchEnabled = on, panicDuckingEnabled = on) }
                    }
                )
                LiveMicToggleRow(
                    title = "Phase Inversion (180°)",
                    subtitle = "Inverts signal polarity to cancel room resonance peaks",
                    checked = p.phaseInvertEnabled,
                    onCheckedChange = { on -> liveMic.updateParams { it.copy(phaseInvertEnabled = on) } }
                )
                LiveMicToggleRow(
                    title = "De-Plosive & Wind Pop Filter",
                    subtitle = "Smooths harsh 'P' / 'B' breath pops close to the mic",
                    checked = p.dePlosiveEnabled,
                    onCheckedChange = { on -> liveMic.updateParams { it.copy(dePlosiveEnabled = on) } }
                )
                LiveMicToggleRow(
                    title = "Whisper-Boost AGC + Compressor",
                    subtitle = "Lifts quiet whispers up to +${p.agcMaxBoostDb.toInt()} dB without clipping",
                    checked = p.agcEnabled,
                    onCheckedChange = { on -> liveMic.updateParams { it.copy(agcEnabled = on) } }
                )
            }
        }

        // 6. Local Saved WAV Recordings
        if (state.savedRecordings.isNotEmpty()) {
            StudioCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "SAVED BROADCAST RECORDINGS (WAV)",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = tokens.accentPrimary
                    )
                    state.savedRecordings.take(5).forEach { rec ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = rec.fileName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = tokens.textPrimary,
                                    maxLines = 1
                                )
                                Text(
                                    text = String.format(Locale.US, "%.2f MB", rec.sizeBytes / (1024f * 1024f)),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = tokens.textMuted
                                )
                            }
                            IconButton(onClick = { liveMic.deleteRecording(rec.absolutePath) }) {
                                Icon(
                                    imageVector = AppIcons.DeleteOutline,
                                    contentDescription = "Delete recording",
                                    tint = tokens.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
    }
}

@Composable
private fun LiveMicMetricTile(
    label: String,
    value: String,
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
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp, letterSpacing = 0.5.sp),
                color = tokens.textMuted,
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = tokens.textPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun LiveMicToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String? = null
) {
    val tokens = LocalEquiliserTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = tokens.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = tokens.accentPrimary
            )
        )
    }
}

private fun formatElapsed(sec: Long): String {
    val m = sec / 60L
    val s = sec % 60L
    return String.format(Locale.US, "%02d:%02d", m, s)
}
