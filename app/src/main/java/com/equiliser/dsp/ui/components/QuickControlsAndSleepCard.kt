package com.equiliser.dsp.ui.components

import android.view.View
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.R
import com.equiliser.dsp.audio.SleepTimerState
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.QuickTileTapMode
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.ui.theme.rememberReducedMotionEnabled
import com.equiliser.dsp.ui.theme.springPressScale
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Prominent Home Dashboard Quick Controls Card:
 * Provides real-time Bass Boost (0..100%) and Preamp Gain (-15..+15 dB) sliders
 * directly on the Home dashboard alongside instant Sleep Timer access.
 */
@Composable
fun HomeQuickSlidersCard(
    dspEnabled: Boolean,
    bassBoostPercent: Float,
    preampDb: Float,
    effectivePreampDb: Float,
    autoPreamp: Boolean,
    sleepTimerState: SleepTimerState,
    onBassBoostChange: (Float) -> Unit,
    onPreampChange: (Float) -> Unit,
    onToggleAutoPreamp: (Boolean) -> Unit,
    onOpenSleepTimer: () -> Unit,
    onUiTap: (View?) -> Unit = {}
) {
    val tokens = LocalEquiliserTokens.current
    val view = LocalView.current
    val reducedMotion = rememberReducedMotionEnabled()
    val sleepPillInteraction = remember { MutableInteractionSource() }

    var isDraggingBass by remember { mutableStateOf(false) }
    var localBass by remember { mutableFloatStateOf(bassBoostPercent) }
    LaunchedEffect(bassBoostPercent, isDraggingBass) {
        if (!isDraggingBass) {
            localBass = bassBoostPercent
        }
    }

    var isDraggingPreamp by remember { mutableStateOf(false) }
    var localPreamp by remember { mutableFloatStateOf(preampDb) }
    LaunchedEffect(preampDb, isDraggingPreamp) {
        if (!isDraggingPreamp) {
            localPreamp = preampDb
        }
    }

    val bassAccent = if (dspEnabled) tokens.accentPrimary else tokens.textMuted
    val preampAccent = if (dspEnabled) tokens.accentSecondary else tokens.textMuted

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = tokens.cardSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (sleepTimerState.isFadingOut) AccentAmber.copy(alpha = 0.7f) else tokens.borderSubtle
        )
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Card Header + Sleep Timer Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = AppIcons.Equalizer,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.header_quick_controls),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                val timerColor = when {
                    sleepTimerState.isFadingOut -> AccentAmber
                    sleepTimerState.isActive -> AccentEmerald
                    else -> tokens.accentPrimary
                }
                Surface(
                    modifier = Modifier
                        .springPressScale(sleepPillInteraction, reducedMotion = reducedMotion)
                        .clip(RoundedCornerShape(50))
                        .clickable(
                            interactionSource = sleepPillInteraction,
                            indication = null
                        ) {
                            onUiTap(view)
                            onOpenSleepTimer()
                        },
                    color = if (sleepTimerState.isActive) timerColor.copy(alpha = 0.16f) else tokens.elevatedSurface,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (sleepTimerState.isActive) timerColor.copy(alpha = 0.75f) else tokens.borderSubtle
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = AppIcons.Bedtime,
                            contentDescription = stringResource(R.string.label_sleep_timer),
                            tint = timerColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = when {
                                sleepTimerState.isFadingOut -> String.format(
                                    Locale.US,
                                    "Fading %.0fdB • %s",
                                    sleepTimerState.currentFadeDb,
                                    sleepTimerState.formattedRemaining()
                                )
                                sleepTimerState.isActive -> stringResource(R.string.label_sleep_active, sleepTimerState.formattedRemaining())
                                else -> stringResource(R.string.label_sleep_timer)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sleepTimerState.isActive) timerColor else tokens.textSecondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 1. Bass Boost Quick Slider
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.title_bass_boost),
                                style = MaterialTheme.typography.titleSmall,
                                color = tokens.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.subtitle_bass_boost),
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (localBass > 0.5f) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(tokens.cardSurface)
                                        .clickable {
                                            onUiTap(view)
                                            localBass = 0f
                                            onBassBoostChange(0f)
                                        }
                                        .padding(horizontal = 7.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "0%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                            }
                            Surface(
                                color = bassAccent.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "${localBass.roundToInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = bassAccent,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Slider(
                        value = localBass,
                        onValueChange = { raw ->
                            isDraggingBass = true
                            val snapped = raw.roundToInt().toFloat().coerceIn(0f, 100f)
                            localBass = snapped
                            onBassBoostChange(snapped)
                        },
                        onValueChangeFinished = {
                            isDraggingBass = false
                        },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = bassAccent,
                            activeTrackColor = bassAccent,
                            inactiveTrackColor = tokens.borderSubtle
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0f, 25f, 50f, 75f, 100f).forEach { step ->
                            val selected = abs(localBass - step) < 2.5f
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(
                                        if (selected) bassAccent.copy(alpha = 0.20f) else tokens.cardSurface
                                    )
                                    .clickable {
                                        onUiTap(view)
                                        localBass = step
                                        onBassBoostChange(step)
                                    }
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${step.toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) bassAccent else tokens.textSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            // 2. Preamp Gain Quick Slider
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.title_preamp_gain),
                                style = MaterialTheme.typography.titleSmall,
                                color = tokens.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Net DSP Input: %+.1f dB %s",
                                    effectivePreampDb,
                                    if (autoPreamp) "(Auto Headroom)" else "(Manual Direct)"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (autoPreamp) preampAccent.copy(alpha = 0.18f) else tokens.cardSurface
                                    )
                                    .clickable {
                                        onUiTap(view)
                                        onToggleAutoPreamp(!autoPreamp)
                                    }
                                    .padding(horizontal = 7.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = if (autoPreamp) "Auto ON" else "Auto OFF",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (autoPreamp) preampAccent else tokens.textSecondary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (abs(localPreamp) >= 0.1f) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(tokens.cardSurface)
                                        .clickable {
                                            onUiTap(view)
                                            localPreamp = 0f
                                            onPreampChange(0f)
                                        }
                                        .padding(horizontal = 7.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "0 dB",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                            }
                            Surface(
                                color = preampAccent.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%+.1f dB", localPreamp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = preampAccent,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Slider(
                        value = localPreamp,
                        onValueChange = { raw ->
                            isDraggingPreamp = true
                            val snapped = ((raw * 10f).roundToInt() / 10f)
                                .coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB)
                            localPreamp = snapped
                            onPreampChange(snapped)
                        },
                        onValueChangeFinished = {
                            isDraggingPreamp = false
                        },
                        valueRange = DspConstants.MIN_PREAMP_DB..DspConstants.MAX_PREAMP_DB,
                        colors = SliderDefaults.colors(
                            thumbColor = preampAccent,
                            activeTrackColor = preampAccent,
                            inactiveTrackColor = tokens.borderSubtle
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(-6f, -3f, 0f, 3f, 6f).forEach { stepDb ->
                            val selected = abs(localPreamp - stepDb) < 0.2f
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(
                                        if (selected) preampAccent.copy(alpha = 0.20f) else tokens.cardSurface
                                    )
                                    .clickable {
                                        onUiTap(view)
                                        localPreamp = stepDb
                                        onPreampChange(stepDb)
                                    }
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (stepDb == 0f) "0 dB" else String.format(Locale.US, "%+.0f dB", stepDb),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) preampAccent else tokens.textSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SleepTimerSheet(
    sleepTimerState: SleepTimerState,
    quickTileTapMode: QuickTileTapMode,
    onStartTimerMinutes: (Int) -> Unit,
    onExtendTimerMinutes: (Int) -> Unit,
    onCancelTimer: () -> Unit,
    onQuickTileModeChange: (QuickTileTapMode) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tokens = LocalEquiliserTokens.current
    val reducedMotion = rememberReducedMotionEnabled()
    var customMinutesInput by remember { mutableStateOf("45") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardSurface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = AppIcons.Bedtime,
                    contentDescription = null,
                    tint = if (sleepTimerState.isFadingOut) AccentAmber else tokens.accentPrimary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = stringResource(R.string.title_sleep_sheet),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = stringResource(R.string.subtitle_sleep_sheet, DspConstants.SLEEP_TIMER_FADE_SECONDS),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                }
            }

            if (sleepTimerState.isActive) {
                val rawProgress = if (sleepTimerState.totalDurationMs > 0L) {
                    (sleepTimerState.remainingMs.toFloat() / sleepTimerState.totalDurationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val animatedProgress by animateFloatAsState(
                    targetValue = rawProgress,
                    animationSpec = if (reducedMotion) snap() else tween(450, easing = FastOutSlowInEasing),
                    label = "sleepCountdownRing"
                )
                val activeAccent = if (sleepTimerState.isFadingOut) AccentAmber else AccentEmerald
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = activeAccent.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, activeAccent.copy(alpha = 0.65f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // Animated Circular Countdown Progress Ring
                        Box(
                            modifier = Modifier.size(134.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(modifier = Modifier.size(134.dp)) {
                                val strokePx = 9.dp.toPx()
                                drawArc(
                                    color = tokens.borderSubtle,
                                    startAngle = -90f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                )
                                drawArc(
                                    color = activeAccent,
                                    startAngle = -90f,
                                    sweepAngle = 360f * animatedProgress,
                                    useCenter = false,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = sleepTimerState.formattedRemaining(),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = tokens.textPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                if (sleepTimerState.isFadingOut) {
                                    Text(
                                        text = String.format(Locale.US, "%.1f dB", sleepTimerState.currentFadeDb),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AccentAmber,
                                        fontWeight = FontWeight.Bold
                                    )
                                } else {
                                    Text(
                                        text = "${(animatedProgress * 100f).roundToInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = activeAccent,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        Text(
                            text = if (sleepTimerState.isFadingOut) {
                                stringResource(R.string.label_sleep_fading)
                            } else {
                                stringResource(R.string.label_sleep_running)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = activeAccent,
                            fontWeight = FontWeight.Bold
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onExtendTimerMinutes(5) },
                                modifier = Modifier.weight(1f),
                                border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.65f))
                            ) {
                                Text(stringResource(R.string.btn_extend_5m), color = tokens.accentPrimary, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = onCancelTimer,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentCoralRed,
                                    contentColor = Color.White
                                )
                            ) {
                                Text(stringResource(R.string.btn_cancel_timer), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.label_quick_durations),
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DspConstants.SLEEP_TIMER_PRESET_MINUTES.forEach { mins ->
                    Button(
                        onClick = {
                            onStartTimerMinutes(mins)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.elevatedSurface,
                            contentColor = tokens.accentPrimary
                        ),
                        border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "$mins min",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.label_custom_minutes),
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = customMinutesInput,
                    onValueChange = { txt ->
                        customMinutesInput = txt.filter { it.isDigit() }.take(3)
                    },
                    label = { Text(stringResource(R.string.hint_minutes)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val parsed = customMinutesInput.toIntOrNull()?.coerceIn(1, 720)
                        if (parsed != null) {
                            onStartTimerMinutes(parsed)
                            onDismiss()
                        }
                    },
                    enabled = (customMinutesInput.toIntOrNull() ?: 0) >= 1,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accentPrimary,
                        contentColor = if (tokens.isLight) Color.White else Color.Black
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(52.dp)
                ) {
                    Text(stringResource(R.string.btn_start_custom), fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Quick Settings Tile Tap Behavior configuration
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.label_qs_tile_action),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentSecondary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = quickTileTapMode.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        QuickTileTapMode.entries.forEach { mode ->
                            val selected = mode == quickTileTapMode
                            FilterChip(
                                selected = selected,
                                onClick = { onQuickTileModeChange(mode) },
                                label = {
                                    Text(mode.title, style = MaterialTheme.typography.labelSmall)
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.20f),
                                    selectedLabelColor = tokens.accentSecondary,
                                    containerColor = tokens.cardSurface,
                                    labelColor = tokens.textSecondary
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}
