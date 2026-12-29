package com.equiliser.dsp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import com.equiliser.dsp.ui.theme.AppIcons
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.R
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqFilterType
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EqualizerBandsSection(
    bands: List<EqBandConfig>,
    selectedBandIndex: Int,
    stageMode: EqStageMode,
    dspEnabled: Boolean,
    onSelectBand: (Int) -> Unit,
    onBandGainChange: (Int, Float) -> Unit,
    onBandQChange: (Int, Float) -> Unit,
    onStageModeChange: (EqStageMode) -> Unit,
    onResetFlat: () -> Unit,
    onBandFilterTypeChange: ((Int, EqFilterType) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val safeSelectedIdx = selectedBandIndex.coerceIn(0, (bands.size - 1).coerceAtLeast(0))
    val selectedBand = bands.getOrElse(safeSelectedIdx) {
        EqBandConfig(0, 31f, 0f, DspConstants.DEFAULT_Q_FACTOR)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = tokens.cardSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = AppIcons.Tune,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (bands.size > 10) "16-BAND PRO PARAMETRIC EQ" else stringResource(R.string.header_10_band_eq),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                TextButton(onClick = onResetFlat) {
                    Icon(
                        imageVector = AppIcons.Refresh,
                        contentDescription = null,
                        tint = tokens.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.btn_reset_flat),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.textSecondary
                    )
                }
            }

            // 10-Band ISO or 16-Band Pro Vertical Bipolar Faders
            val shortLabels = if (bands.size == 16) DspConstants.PRO_PEQ_SHORT_LABELS else DspConstants.ISO_SHORT_LABELS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                bands.forEachIndexed { idx, band ->
                    VerticalBandFader(
                        band = band,
                        shortLabel = shortLabels.getOrElse(idx) { "${band.frequencyHz.toInt()}" },
                        isSelected = idx == safeSelectedIdx,
                        dspEnabled = dspEnabled,
                        onSelect = { onSelectBand(idx) },
                        onGainChange = { newGain -> onBandGainChange(idx, newGain) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Selected Band Parametric Fine-Tuner (Gain + Q-Factor)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    val freqStr = if (selectedBand.frequencyHz >= 1000f) {
                        String.format(Locale.US, "%.1f kHz", selectedBand.frequencyHz / 1000f)
                    } else {
                        "${selectedBand.frequencyHz.roundToInt()} Hz"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "BAND ${safeSelectedIdx + 1} • $freqStr",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "Gain %+.1f dB  |  Q %.2f",
                                selectedBand.gainDb,
                                selectedBand.qFactor
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.accentSecondary
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Precision Gain Slider + Step Nudge
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "GAIN",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                            modifier = Modifier.width(38.dp)
                        )
                        SmallStepChip(label = "-0.5") {
                            onBandGainChange(safeSelectedIdx, (selectedBand.gainDb - 0.5f).coerceIn(-12f, 12f))
                        }
                        Slider(
                            value = selectedBand.gainDb,
                            onValueChange = { onBandGainChange(safeSelectedIdx, it) },
                            valueRange = DspConstants.MIN_BAND_GAIN_DB..DspConstants.MAX_BAND_GAIN_DB,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentPrimary,
                                activeTrackColor = tokens.accentPrimary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )
                        SmallStepChip(label = "+0.5") {
                            onBandGainChange(safeSelectedIdx, (selectedBand.gainDb + 0.5f).coerceIn(-12f, 12f))
                        }
                    }

                    // Parametric Q-Factor Slider (0.5 Wide .. 4.0 Narrow)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Q-BW",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                            modifier = Modifier.width(38.dp)
                        )
                        SmallStepChip(label = "1.41") {
                            onBandQChange(safeSelectedIdx, DspConstants.DEFAULT_Q_FACTOR)
                        }
                        Slider(
                            value = selectedBand.qFactor,
                            onValueChange = { onBandQChange(safeSelectedIdx, it) },
                            valueRange = DspConstants.MIN_Q_FACTOR..DspConstants.MAX_Q_FACTOR,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentSecondary,
                                activeTrackColor = tokens.accentSecondary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )
                        Text(
                            text = if (selectedBand.qFactor < 1.0f) "Wide" else if (selectedBand.qFactor > 2.4f) "Sharp" else "Bell",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted,
                            modifier = Modifier.width(36.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    if (onBandFilterTypeChange != null) {
                        Text(
                            text = "BAND FILTER TOPOLOGY",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            EqFilterType.entries.forEach { ft ->
                                val selected = ft == selectedBand.filterType
                                FilterChip(
                                    selected = selected,
                                    onClick = { onBandFilterTypeChange(safeSelectedIdx, ft) },
                                    label = {
                                        Text(
                                            text = ft.shortLabel,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.16f),
                                        selectedLabelColor = tokens.accentSecondary,
                                        containerColor = tokens.cardSurface,
                                        labelColor = tokens.textSecondary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selected,
                                        borderColor = tokens.borderSubtle,
                                        selectedBorderColor = tokens.accentSecondary.copy(alpha = 0.7f)
                                    )
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    // Pre-EQ / Post-EQ Stage Routing Selector
                    Text(
                        text = "DSP FILTER STAGE ROUTING",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        EqStageMode.entries.forEach { mode ->
                            val selected = mode == stageMode
                            FilterChip(
                                selected = selected,
                                onClick = { onStageModeChange(mode) },
                                label = {
                                    Text(
                                        text = mode.title,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.16f),
                                    selectedLabelColor = tokens.accentPrimary,
                                    containerColor = tokens.cardSurface,
                                    labelColor = tokens.textSecondary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = tokens.borderSubtle,
                                    selectedBorderColor = tokens.accentPrimary.copy(alpha = 0.7f)
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallStepChip(label: String, onClick: () -> Unit) {
    val tokens = LocalEquiliserTokens.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tokens.cardSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textSecondary
        )
    }
}

@Composable
private fun VerticalBandFader(
    band: EqBandConfig,
    shortLabel: String,
    isSelected: Boolean,
    dspEnabled: Boolean,
    onSelect: () -> Unit,
    onGainChange: (Float) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val currentOnGainChange by rememberUpdatedState(onGainChange)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val accent = if (!dspEnabled) {
        tokens.textMuted
    } else if (band.index < 4) {
        tokens.accentPrimary
    } else {
        tokens.accentSecondary
    }
    val railBg = if (tokens.isLight) Color(0xFFD6E0EC) else Color(0xFF151E27)
    val zeroTickColor = if (tokens.isLight) Color(0xFF9FB2C7) else Color(0xFF33465A)
    val thumbCoreColor = if (tokens.isLight) Color.White else Color.Black

    Column(
        modifier = Modifier
            .width(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) tokens.elevatedSurface else Color.Transparent)
            .clickable { currentOnSelect() }
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = String.format(Locale.US, "%+.1f", band.gainDb),
            style = MaterialTheme.typography.labelSmall,
            color = if (band.gainDb == 0f) tokens.textMuted else accent,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(4.dp))

        Box(
            modifier = Modifier
                .width(34.dp)
                .height(156.dp)
                .pointerInput(band.index) {
                    fun yToGain(y: Float): Float {
                        val pad = 12.dp.toPx()
                        val usable = (size.height - 2f * pad).coerceAtLeast(1f)
                        val norm = ((y - pad) / usable).coerceIn(0f, 1f)
                        val raw = 12f - norm * 24f
                        return ((raw * 10f).roundToInt()) / 10f
                    }
                    detectTapGestures(
                        onDoubleTap = {
                            currentOnSelect()
                            currentOnGainChange(0f)
                        },
                        onTap = { pos ->
                            currentOnSelect()
                            currentOnGainChange(yToGain(pos.y))
                        }
                    )
                }
                .pointerInput(band.index) {
                    fun yToGain(y: Float): Float {
                        val pad = 12.dp.toPx()
                        val usable = (size.height - 2f * pad).coerceAtLeast(1f)
                        val norm = ((y - pad) / usable).coerceIn(0f, 1f)
                        val raw = 12f - norm * 24f
                        return ((raw * 10f).roundToInt()) / 10f
                    }
                    detectDragGestures(
                        onDragStart = { pos ->
                            currentOnSelect()
                            currentOnGainChange(yToGain(pos.y))
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            currentOnGainChange(yToGain(change.position.y))
                        }
                    )
                }
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
            ) {
                val pad = 12.dp.toPx()
                val usableH = (size.height - 2f * pad).coerceAtLeast(1f)
                val centerX = size.width / 2f
                val centerY = pad + usableH / 2f
                val trackW = 5.dp.toPx()

                // Background rail
                drawRoundRect(
                    color = railBg,
                    topLeft = Offset(centerX - trackW / 2f, pad),
                    size = Size(trackW, usableH),
                    cornerRadius = CornerRadius(trackW / 2f, trackW / 2f)
                )

                // Zero dB tick
                drawLine(
                    color = zeroTickColor,
                    start = Offset(centerX - 8.dp.toPx(), centerY),
                    end = Offset(centerX + 8.dp.toPx(), centerY),
                    strokeWidth = 1.2.dp.toPx()
                )

                val norm = ((12f - band.gainDb.coerceIn(-12f, 12f)) / 24f).coerceIn(0f, 1f)
                val thumbY = pad + norm * usableH

                // Bipolar active segment from 0 dB center to thumb
                val topSeg = min(centerY, thumbY)
                val segH = kotlin.math.abs(thumbY - centerY).coerceAtLeast(1f)
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(centerX - trackW / 2f, topSeg),
                    size = Size(trackW, segH),
                    cornerRadius = CornerRadius(trackW / 2f, trackW / 2f)
                )

                // Thumb outer halo
                if (isSelected) {
                    drawCircle(
                        color = accent.copy(alpha = 0.25f),
                        radius = 11.dp.toPx(),
                        center = Offset(centerX, thumbY)
                    )
                }

                // Thumb cap
                drawCircle(
                    color = thumbCoreColor,
                    radius = 7.5.dp.toPx(),
                    center = Offset(centerX, thumbY)
                )
                drawCircle(
                    color = accent,
                    radius = 5.8.dp.toPx(),
                    center = Offset(centerX, thumbY)
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = shortLabel,
            style = MaterialTheme.typography.labelMedium,
            color = if (isSelected) tokens.textPrimary else tokens.textSecondary,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
        )
        Text(
            text = String.format(Locale.US, "Q%.1f", band.qFactor),
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textMuted
        )
    }
}
