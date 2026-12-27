package com.equiliser.dsp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import com.equiliser.dsp.ui.theme.AppIcons
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.equiliser.dsp.audio.dsp.eq.ConsoleSlot
import com.equiliser.dsp.audio.dsp.eq.StudioEqConsoleState
import com.equiliser.dsp.audio.dsp.telemetry.BroadcastMeterSnapshot
import com.equiliser.dsp.audio.dsp.telemetry.SignalChainTelemetry
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale
import kotlin.math.abs

/**
 * Roon-Style Live Signal-Chain Telemetry HUD displaying the full lossless bit-path:
 * Source App -> Bit/Sample Rate (FLAC/DSD/MQA) -> 64-bit Core DSP (Latency ms) -> Limiter Headroom -> Output Codec.
 */
@Composable
fun RoonSignalChainHudCard(
    telemetry: SignalChainTelemetry,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val statusColor = if (telemetry.isBitPerfectLossless) AccentEmerald else tokens.accentPrimary

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("roon_signal_chain_hud"),
        shape = RoundedCornerShape(18.dp),
        color = tokens.cardSurface,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.34f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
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
                            .size(9.dp)
                            .background(statusColor, CircleShape)
                    )
                    Text(
                        text = "SIGNAL PATH HUD",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.8.sp
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.42f))
                ) {
                    Text(
                        text = if (telemetry.isBitPerfectLossless) "LOSSLESS • ${telemetry.losslessTag}" else telemetry.losslessTag,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SignalNodePill(
                    stage = "SOURCE",
                    value = telemetry.sourceAppName,
                    accent = tokens.accentPrimary
                )
                SignalPathArrow(tint = tokens.textMuted)
                SignalNodePill(
                    stage = "STREAM",
                    value = telemetry.formatBadge,
                    accent = statusColor
                )
                SignalPathArrow(tint = tokens.textMuted)
                SignalNodePill(
                    stage = "ENGINE",
                    value = String.format(Locale.US, "%s (%.1f ms)", telemetry.dspStageLabel, telemetry.latencyMs),
                    accent = tokens.accentSecondary
                )
                SignalPathArrow(tint = tokens.textMuted)
                SignalNodePill(
                    stage = "LIMITER",
                    value = String.format(Locale.US, "%.1f dBTP", telemetry.limiterHeadroomDbtp),
                    accent = if (telemetry.limiterHeadroomDbtp > -0.2f) AccentCoralRed else AccentAmber
                )
                SignalPathArrow(tint = tokens.textMuted)
                SignalNodePill(
                    stage = "OUTPUT",
                    value = telemetry.outputCodecLabel,
                    accent = AccentEmerald
                )
            }
        }
    }
}

@Composable
private fun SignalNodePill(
    stage: String,
    value: String,
    accent: Color
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = tokens.elevatedSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(
                text = stage,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                fontWeight = FontWeight.Bold,
                fontSize = 9.sp
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textPrimary,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SignalPathArrow(tint: Color) {
    Icon(
        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
        contentDescription = null,
        tint = tint.copy(alpha = 0.7f),
        modifier = Modifier.size(14.dp)
    )
}

/**
 * Broadcast Metering Suite displaying ITU-R BS.1770 LUFS, True Peak (dBTP),
 * Volume Guard / Compressor Gain Reduction (dB), Peak / Clipping Meter, Dynamic Range,
 * and L/R Phase Correlation Meter (-1 to +1).
 */
@Composable
fun BroadcastMeteringSuiteCard(
    meters: BroadcastMeterSnapshot,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val clipColor = if (meters.isClipping) AccentCoralRed else AccentEmerald

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("broadcast_metering_suite"),
        shape = RoundedCornerShape(18.dp),
        color = tokens.cardSurface,
        border = BorderStroke(1.dp, if (meters.isClipping) AccentCoralRed.copy(alpha = 0.65f) else tokens.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "BROADCAST METERING SUITE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        letterSpacing = 0.7.sp
                    )
                    Text(
                        text = "ITU-R BS.1770 LUFS • True Peak • Volume Guard GR • Phase",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted,
                        fontSize = 10.sp
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = clipColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, clipColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = if (meters.isClipping) "CLIP!" else "SAFE HEADROOM",
                        style = MaterialTheme.typography.labelSmall,
                        color = clipColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Top numeric readout row: LUFS-M, LUFS-S, True Peak, Dynamic Range
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MeterReadoutTile(
                    label = "LUFS (M)",
                    value = String.format(Locale.US, "%.1f", meters.momentaryLufs),
                    unit = "LUFS",
                    accent = tokens.accentPrimary,
                    modifier = Modifier.weight(1f)
                )
                MeterReadoutTile(
                    label = "LUFS (S)",
                    value = String.format(Locale.US, "%.1f", meters.shortTermLufs),
                    unit = "LUFS",
                    accent = tokens.accentSecondary,
                    modifier = Modifier.weight(1f)
                )
                MeterReadoutTile(
                    label = "TRUE PEAK",
                    value = String.format(Locale.US, "%.1f", meters.truePeakDbtp),
                    unit = "dBTP",
                    accent = if (meters.truePeakDbtp > -0.5f) AccentCoralRed else AccentEmerald,
                    modifier = Modifier.weight(1f)
                )
                MeterReadoutTile(
                    label = "DYN RANGE",
                    value = String.format(Locale.US, "%.1f", meters.dynamicRangeDb),
                    unit = "dB",
                    accent = AccentAmber,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Peak / Clipping Bar
            val peakNorm = ((meters.peakDbfs + 60f) / 60f).coerceIn(0f, 1f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Peak / Clipping Meter",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
                Text(
                    text = String.format(Locale.US, "%.1f dBFS", meters.peakDbfs),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (meters.isClipping) AccentCoralRed else tokens.textPrimary
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
            ) {
                drawRoundRect(
                    color = tokens.elevatedSurface,
                    cornerRadius = CornerRadius(6f, 6f)
                )
                val fillW = size.width * peakNorm
                if (fillW > 1f) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(AccentEmerald, AccentAmber, AccentCoralRed)
                        ),
                        size = Size(fillW, size.height),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Volume Guard / Compressor Gain Reduction Bar (draws right-to-left in amber/red)
            val grAbs = abs(meters.gainReductionDb).coerceIn(0f, 18f)
            val grNorm = (grAbs / 18f).coerceIn(0f, 1f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Volume Guard / MBC Gain Reduction",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
                Text(
                    text = String.format(Locale.US, "%.1f dB GR", meters.gainReductionDb),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (grAbs > 4f) AccentCoralRed else AccentAmber
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
            ) {
                drawRoundRect(
                    color = tokens.elevatedSurface,
                    cornerRadius = CornerRadius(6f, 6f)
                )
                val grW = size.width * grNorm
                if (grW > 1f) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(AccentCoralRed, AccentAmber)
                        ),
                        topLeft = Offset(size.width - grW, 0f),
                        size = Size(grW, size.height),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // L/R Phase Correlation Meter (-1.0 to +1.0)
            val corr = meters.phaseCorrelation.coerceIn(-1f, 1f)
            val corrColor = when {
                corr < -0.15f -> AccentCoralRed
                corr < 0.25f -> AccentAmber
                else -> AccentEmerald
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "L / R Phase Correlation (-1 … +1)",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
                Text(
                    text = String.format(Locale.US, "%+.2f", corr),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = corrColor
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
            ) {
                drawRoundRect(
                    color = tokens.elevatedSurface,
                    cornerRadius = CornerRadius(6f, 6f)
                )
                val midX = size.width * 0.5f
                // Center tick
                drawLine(
                    color = tokens.borderSubtle,
                    start = Offset(midX, 0f),
                    end = Offset(midX, size.height),
                    strokeWidth = 2f
                )
                val indicatorX = ((corr + 1f) * 0.5f * size.width).coerceIn(4f, size.width - 4f)
                val barLeft = minOf(midX, indicatorX)
                val barW = abs(indicatorX - midX).coerceAtLeast(3f)
                drawRoundRect(
                    color = corrColor.copy(alpha = 0.65f),
                    topLeft = Offset(barLeft, 1.5f),
                    size = Size(barW, size.height - 3f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                drawCircle(
                    color = corrColor,
                    radius = size.height * 0.45f,
                    center = Offset(indicatorX, size.height * 0.5f)
                )
            }
        }
    }
}

@Composable
private fun MeterReadoutTile(
    label: String,
    value: String,
    unit: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = tokens.elevatedSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.24f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted,
                fontSize = 9.sp,
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1
            )
            Text(
                text = unit,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted,
                fontSize = 9.sp,
                maxLines = 1
            )
        }
    }
}

/**
 * Pro Studio Controls Bar:
 * - Undo / Redo stack
 * - Per-Band Lock toggle
 * - PEQ / Graphic EQ mode switch
 * - Console A/B/C/D 4 instant DSP snapshots with 200ms - 2s crossfade
 * - Hold-to-Bypass dry/wet instant comparison
 */
@Composable
fun ProStudioConsoleBar(
    consoleState: StudioEqConsoleState,
    selectedBandIndex: Int,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleBandLock: (Int) -> Unit,
    onToggleParametricMode: (Boolean) -> Unit,
    onSelectConsoleSlot: (ConsoleSlot) -> Unit,
    onSaveConsoleSlot: (ConsoleSlot) -> Unit,
    onCrossfadeDurationChange: (Long) -> Unit,
    onHoldBypassChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val isBandLocked = selectedBandIndex in consoleState.lockedBandIndices

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("pro_studio_console_bar"),
        shape = RoundedCornerShape(18.dp),
        color = tokens.cardSurface,
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Row 1: Undo / Redo / Band Lock / PEQ-Graphic Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onUndo,
                        enabled = consoleState.canUndo,
                        modifier = Modifier.testTag("studio_undo_button")
                    ) {
                        Icon(
                            imageVector = AppIcons.Undo,
                            contentDescription = "Undo EQ change",
                            tint = if (consoleState.canUndo) tokens.accentPrimary else tokens.textMuted
                        )
                    }
                    IconButton(
                        onClick = onRedo,
                        enabled = consoleState.canRedo,
                        modifier = Modifier.testTag("studio_redo_button")
                    ) {
                        Icon(
                            imageVector = AppIcons.Redo,
                            contentDescription = "Redo EQ change",
                            tint = if (consoleState.canRedo) tokens.accentPrimary else tokens.textMuted
                        )
                    }
                    IconButton(
                        onClick = { onToggleBandLock(selectedBandIndex) },
                        modifier = Modifier.testTag("studio_band_lock_button")
                    ) {
                        Icon(
                            imageVector = if (isBandLocked) AppIcons.Lock else AppIcons.LockOpen,
                            contentDescription = if (isBandLocked) "Unlock selected EQ band" else "Lock selected EQ band",
                            tint = if (isBandLocked) AccentAmber else tokens.textSecondary
                        )
                    }
                }

                // PEQ / Graphic EQ Toggle Pill (min 48dp touch height)
                Surface(
                    onClick = { onToggleParametricMode(!consoleState.isParametricMode) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("peq_graphic_mode_toggle"),
                    shape = RoundedCornerShape(12.dp),
                    color = tokens.accentPrimary.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.40f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (consoleState.isParametricMode) AppIcons.Tune else AppIcons.GraphicEq,
                            contentDescription = "Switch Parametric or Graphic EQ mode",
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (consoleState.isParametricMode) "PEQ Mode" else "Graphic ISO",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accentPrimary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Row 2: Console A/B/C/D Snapshot Bank + Save + Hold-to-Bypass
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConsoleSlot.entries.forEach { slot ->
                    val snap = consoleState.slots[slot]
                    val isSelected = consoleState.activeSlot == slot
                    val isStored = snap?.isPopulated == true
                    Surface(
                        onClick = { onSelectConsoleSlot(slot) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("console_slot_${slot.label.lowercase()}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) tokens.accentPrimary.copy(alpha = 0.22f) else tokens.elevatedSurface,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = when {
                                isSelected -> tokens.accentPrimary
                                isStored -> tokens.accentSecondary.copy(alpha = 0.45f)
                                else -> tokens.borderSubtle
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = slot.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) tokens.accentPrimary else tokens.textPrimary
                            )
                            Text(
                                text = if (isStored) "Saved" else "Empty",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 9.sp,
                                color = if (isStored) tokens.accentSecondary else tokens.textMuted
                            )
                        }
                    }
                }

                // Store current EQ into active slot
                IconButton(
                    onClick = { onSaveConsoleSlot(consoleState.activeSlot) },
                    modifier = Modifier.testTag("console_slot_save_button")
                ) {
                    Icon(
                        imageVector = AppIcons.Save,
                        contentDescription = "Save current EQ to active Console slot",
                        tint = tokens.accentSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Row 3: Crossfade Morph Slider (200 ms – 2.0 s) + Hold-to-Bypass Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "A/B/C/D Crossfade",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        Text(
                            text = "${consoleState.crossfadeDurationMs} ms",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Slider(
                        value = consoleState.crossfadeDurationMs.toFloat(),
                        onValueChange = { onCrossfadeDurationChange(it.toLong()) },
                        valueRange = 200f..2000f,
                        steps = 8,
                        colors = SliderDefaults.colors(
                            thumbColor = tokens.accentPrimary,
                            activeTrackColor = tokens.accentPrimary,
                            inactiveTrackColor = tokens.elevatedSurface
                        ),
                        modifier = Modifier.testTag("console_crossfade_slider")
                    )
                }

                // Hold-to-Bypass interactive pad (guaranteed >= 48dp touch target)
                val bypassActive = consoleState.isHoldBypassActive
                Surface(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 112.dp, minHeight = 48.dp)
                        .testTag("hold_to_bypass_button")
                        .semantics {
                            contentDescription = "Hold to bypass DSP for instant dry comparison"
                        }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                onHoldBypassChanged(true)
                                waitForUpOrCancellation()
                                onHoldBypassChanged(false)
                            }
                        },
                    shape = RoundedCornerShape(14.dp),
                    color = if (bypassActive) AccentCoralRed.copy(alpha = 0.24f) else tokens.elevatedSurface,
                    border = BorderStroke(
                        width = if (bypassActive) 1.5.dp else 1.dp,
                        color = if (bypassActive) AccentCoralRed else tokens.borderSubtle
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.PowerSettingsNew,
                            contentDescription = null,
                            tint = if (bypassActive) AccentCoralRed else tokens.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (bypassActive) "DRY BYPASS" else "HOLD BYPASS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (bypassActive) AccentCoralRed else tokens.textPrimary
                        )
                    }
                }
            }
        }
    }
}
