package com.equiliser.dsp.ui.components

import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.equiliser.dsp.audio.SleepTimerState
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun MatteCarbonMasterControls(
    dspEnabled: Boolean,
    bands: List<EqBandConfig>,
    selectedBandIndex: Int,
    bassBoostPercent: Float,
    preampDb: Float,
    effectivePreampDb: Float,
    virtualizerPercent: Float,
    autoPreamp: Boolean,
    sleepTimerState: SleepTimerState,
    onSelectBand: (Int) -> Unit,
    onBandGainChange: (Int, Float) -> Unit,
    onBassBoostChange: (Float) -> Unit,
    onPreampChange: (Float) -> Unit,
    onVirtualizerChange: (Float) -> Unit,
    onToggleAutoPreamp: (Boolean) -> Unit,
    onOpenSleepTimer: () -> Unit,
    onUiTap: (View?) -> Unit = {}
) {
    val tokens = LocalEquiliserTokens.current
    val view = LocalView.current
    val accent = tokens.accentPrimary

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = tokens.cardSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "MASTER CONTROLS",
                    color = tokens.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = if (dspEnabled) "• DSP ACTIVE" else "DSP BYPASSED",
                    color = if (dspEnabled) accent else tokens.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(0.38f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    RotaryKnob(
                        label = "BASS BOOST",
                        value = bassBoostPercent,
                        valueLabel = "${bassBoostPercent.roundToInt()}%",
                        valueRange = 0f..100f,
                        enabled = dspEnabled,
                        onValueChange = onBassBoostChange
                    )
                    RotaryKnob(
                        label = "PREAMP",
                        value = preampDb,
                        valueLabel = String.format(Locale.US, "%+.1f dB", preampDb),
                        valueRange = DspConstants.MIN_PREAMP_DB..DspConstants.MAX_PREAMP_DB,
                        enabled = dspEnabled,
                        onValueChange = onPreampChange
                    )
                    RotaryKnob(
                        label = "SPATIAL DEPTH",
                        value = virtualizerPercent,
                        valueLabel = "${virtualizerPercent.roundToInt()}%",
                        valueRange = 0f..100f,
                        enabled = dspEnabled,
                        onValueChange = onVirtualizerChange
                    )
                }

                Row(
                    modifier = Modifier.weight(0.62f),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    bands.forEachIndexed { index, band ->
                        CompactBandFader(
                            modifier = Modifier.weight(1f),
                            band = band,
                            index = index,
                            selected = index == selectedBandIndex,
                            enabled = dspEnabled,
                            onSelect = { onSelectBand(index) },
                            onGainChange = { onBandGainChange(index, it) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(tokens.elevatedSurface)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("AUTO PREAMP", color = tokens.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(
                        String.format(Locale.US, "Trim active • %+.1f dB", effectivePreampDb),
                        color = tokens.textSecondary,
                        fontSize = 9.sp
                    )
                }
                Switch(
                    checked = autoPreamp,
                    onCheckedChange = onToggleAutoPreamp,
                    modifier = Modifier.size(width = 42.dp, height = 28.dp),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = accent,
                        checkedTrackColor = accent.copy(alpha = 0.35f),
                        uncheckedTrackColor = tokens.borderSubtle
                    )
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        sleepTimerState.isFadingOut -> "FADING ${sleepTimerState.currentFadeDb.roundToInt()} dB"
                        sleepTimerState.isActive -> "SLEEP ${sleepTimerState.formattedRemaining()}"
                        else -> "SLEEP TIMER"
                    },
                    color = if (sleepTimerState.isActive) accent else tokens.textSecondary,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(tokens.cardSurface)
                        .clickableWithNoIndication {
                            onUiTap(view)
                            onOpenSleepTimer()
                        }
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun RotaryKnob(
    label: String,
    value: Float,
    valueLabel: String,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val accent = if (enabled) tokens.accentPrimary else tokens.textMuted
    val latestOnValueChange = rememberUpdatedState(onValueChange)
    val latestValue = rememberUpdatedState(value)
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.001f)
    val normalized = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Canvas(
            modifier = Modifier
                .size(46.dp)
                .pointerInput(enabled, valueRange) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        if (enabled) {
                            latestOnValueChange.value(
                                (latestValue.value + (-dragAmount.y + dragAmount.x * 0.35f) * span / 135f)
                                    .coerceIn(valueRange.start, valueRange.endInclusive)
                            )
                        }
                    }
                }
        ) {
            val strokeWidth = size.minDimension * 0.09f
            drawArc(
                color = tokens.borderSubtle,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                style = Stroke(strokeWidth, cap = StrokeCap.Round)
            )
            drawArc(
                color = accent.copy(alpha = 0.28f),
                startAngle = 135f,
                sweepAngle = 270f * normalized,
                useCenter = false,
                style = Stroke(strokeWidth * 1.8f, cap = StrokeCap.Round)
            )
            drawArc(
                color = accent,
                startAngle = 135f,
                sweepAngle = 270f * normalized,
                useCenter = false,
                style = Stroke(strokeWidth, cap = StrokeCap.Round)
            )
            for (tick in 0..12) {
                val angle = Math.toRadians((135f + tick * (270f / 12f)).toDouble())
                val inner = size.minDimension * 0.37f
                val outer = size.minDimension * 0.45f
                val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                drawLine(
                    color = tokens.textMuted.copy(alpha = 0.8f),
                    start = androidx.compose.ui.geometry.Offset(
                        center.x + cos(angle).toFloat() * inner,
                        center.y + sin(angle).toFloat() * inner
                    ),
                    end = androidx.compose.ui.geometry.Offset(
                        center.x + cos(angle).toFloat() * outer,
                        center.y + sin(angle).toFloat() * outer
                    ),
                    strokeWidth = 1.dp.toPx()
                )
            }
            drawCircle(tokens.elevatedSurface, radius = size.minDimension * 0.31f)
            drawCircle(accent, radius = size.minDimension * 0.045f)
            val pointerAngle = Math.toRadians((135f + 270f * normalized).toDouble())
            drawLine(
                color = accent,
                start = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f),
                end = androidx.compose.ui.geometry.Offset(
                    size.width / 2f + cos(pointerAngle).toFloat() * size.minDimension * 0.26f,
                    size.height / 2f + sin(pointerAngle).toFloat() * size.minDimension * 0.26f
                ),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = tokens.textMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(valueLabel, color = tokens.textPrimary, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun CompactBandFader(
    modifier: Modifier,
    band: EqBandConfig,
    index: Int,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onGainChange: (Float) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val accent = if (enabled) tokens.accentPrimary else tokens.textMuted
    val latestOnGainChange = rememberUpdatedState(onGainChange)
    val latestOnSelect = rememberUpdatedState(onSelect)
    val latestGain = rememberUpdatedState(band.gainDb)
    val gainRange = DspConstants.MAX_BAND_GAIN_DB - DspConstants.MIN_BAND_GAIN_DB

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            String.format(Locale.US, "%+.0f", band.gainDb),
            color = if (selected) accent else tokens.textMuted,
            fontSize = 8.sp,
            maxLines = 1
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(116.dp)
                .pointerInput(index, enabled) {
                    detectTapGestures { offset ->
                        latestOnSelect.value()
                        if (enabled) {
                            latestOnGainChange.value(
                                (DspConstants.MAX_BAND_GAIN_DB -
                                    offset.y / size.height * gainRange)
                                    .coerceIn(DspConstants.MIN_BAND_GAIN_DB, DspConstants.MAX_BAND_GAIN_DB)
                            )
                        }
                    }
                }
                .pointerInput(index, enabled) {
                    detectDragGestures(
                        onDragStart = { latestOnSelect.value() }
                    ) { change, dragAmount ->
                        change.consume()
                        if (enabled) {
                            latestOnGainChange.value(
                                (latestGain.value - dragAmount.y / size.height * gainRange)
                                    .coerceIn(DspConstants.MIN_BAND_GAIN_DB, DspConstants.MAX_BAND_GAIN_DB)
                            )
                        }
                    }
                }
        ) {
            val centerX = size.width / 2f
            val railTop = size.height * 0.08f
            val railBottom = size.height * 0.92f
            val zeroY = railTop + (DspConstants.MAX_BAND_GAIN_DB / gainRange) * (railBottom - railTop)
            val gainY = railTop + ((DspConstants.MAX_BAND_GAIN_DB - band.gainDb) / gainRange) * (railBottom - railTop)
            drawLine(
                color = tokens.borderSubtle,
                start = androidx.compose.ui.geometry.Offset(centerX, railTop),
                end = androidx.compose.ui.geometry.Offset(centerX, railBottom),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = accent.copy(alpha = 0.28f),
                start = androidx.compose.ui.geometry.Offset(centerX, zeroY),
                end = androidx.compose.ui.geometry.Offset(centerX, gainY),
                strokeWidth = 6.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = accent,
                start = androidx.compose.ui.geometry.Offset(centerX, zeroY),
                end = androidx.compose.ui.geometry.Offset(centerX, gainY),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = if (selected) accent else tokens.textSecondary,
                radius = if (selected) 5.dp.toPx() else 4.dp.toPx(),
                center = androidx.compose.ui.geometry.Offset(centerX, gainY)
            )
        }
        Text(
            DspConstants.ISO_SHORT_LABELS.getOrElse(index) { "${band.frequencyHz.toInt()}" },
            color = if (selected) tokens.textPrimary else tokens.textMuted,
            fontSize = 7.sp,
            maxLines = 1
        )
    }
}

private fun Modifier.clickableWithNoIndication(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)
