package com.equiliser.dsp.ui.livemic

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.equiliser.dsp.audio.mic.SystemVolumeState
import com.equiliser.dsp.ui.theme.AppIcons
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val HudSurfaceObsidian = Color(0xFF0B0D11)
private val HudSurfaceCard = Color(0xFF141820)
private val HudBorderSubtle = Color(0xFF252D3B)
private val HudAccentOrange = Color(0xFFFF7A2F)
private val HudAccentTeal = Color(0xFF14B8A6)
private val HudTextPrimary = Color(0xFFF3F6FB)
private val HudTextSecondary = Color(0xFF9AA7BA)

/**
 * Interactive Studio-Obsidian output volume bar synced with Android `STREAM_MUSIC`.
 * Animates smoothly via spring physics whenever hardware Volume Up/Down is pressed or dragged.
 */
@Composable
fun LiveOutputVolumeBar(
    volumeState: SystemVolumeState,
    onVolumePercentChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "LIVE OUTPUT VOLUME"
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragPercent by remember { mutableFloatStateOf(volumeState.percentage) }

    val targetPercent = if (isDragging) dragPercent else volumeState.percentage
    val animatedPercent by animateFloatAsState(
        targetValue = targetPercent.coerceIn(0f, 1f),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "liveOutputVolumeFill"
    )

    var pulseTrigger by remember { mutableStateOf(false) }
    LaunchedEffect(volumeState.lastChangeSeq) {
        if (volumeState.lastChangeSeq > 0L) {
            pulseTrigger = true
            delay(220L)
            pulseTrigger = false
        }
    }
    val pillScale by animateFloatAsState(
        targetValue = if (pulseTrigger) 1.02f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "volumeBarPulseScale"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            volumeState.isMuted -> Color(0xFFEF4444).copy(alpha = 0.55f)
            pulseTrigger -> HudAccentOrange.copy(alpha = 0.85f)
            else -> HudBorderSubtle
        },
        animationSpec = tween(220),
        label = "volumeBarBorder"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .scale(pillScale)
            .testTag("live_output_volume_bar"),
        shape = RoundedCornerShape(14.dp),
        color = HudSurfaceCard,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onToggleMute,
                        modifier = Modifier.testTag("live_output_volume_mute_btn")
                    ) {
                        Icon(
                            imageVector = if (volumeState.isMuted) AppIcons.VolumeOff else AppIcons.VolumeUp,
                            contentDescription = if (volumeState.isMuted) "Unmute media volume" else "Mute media volume",
                            tint = if (volumeState.isMuted) Color(0xFFFF6B6B) else HudAccentTeal,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                fontSize = 10.sp
                            ),
                            color = HudTextSecondary
                        )
                        Text(
                            text = if (volumeState.isMuted) "Muted (0/${volumeState.maxVolume})"
                            else "Hardware Sync • ${volumeState.currentVolume}/${volumeState.maxVolume}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = if (volumeState.isMuted) Color(0xFFFF8A80) else HudAccentTeal
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = HudSurfaceObsidian,
                    border = BorderStroke(
                        1.dp,
                        if (volumeState.isMuted) Color(0xFFEF4444).copy(alpha = 0.45f)
                        else HudAccentOrange.copy(alpha = 0.45f)
                    )
                ) {
                    Text(
                        text = "${(animatedPercent * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (volumeState.isMuted) Color(0xFFFF8A80) else HudTextPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Animated gradient meter track beneath interactive slider
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(HudSurfaceObsidian)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedPercent.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (volumeState.isMuted) {
                                Brush.horizontalGradient(listOf(Color(0xFF64748B), Color(0xFFEF4444)))
                            } else {
                                Brush.horizontalGradient(listOf(HudAccentTeal, HudAccentOrange))
                            }
                        )
                )
            }

            Slider(
                value = targetPercent.coerceIn(0f, 1f),
                onValueChange = { next ->
                    isDragging = true
                    dragPercent = next
                    onVolumePercentChange(next)
                },
                onValueChangeFinished = {
                    isDragging = false
                },
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = HudAccentOrange,
                    activeTrackColor = HudAccentTeal.copy(alpha = 0.85f),
                    inactiveTrackColor = HudSurfaceObsidian
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("live_output_volume_slider")
            )
        }
    }
}

/**
 * Floating Studio-Obsidian pulse pill overlay that springs into view whenever hardware Volume Up/Down
 * changes `STREAM_MUSIC`, then automatically fades out after ~1.8s.
 */
@Composable
fun AnimatedVolumePulseOverlayPill(
    volumeState: SystemVolumeState,
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null
) {
    var visible by remember { mutableStateOf(false) }
    var lastSeenSeq by remember { mutableStateOf(volumeState.lastChangeSeq) }

    LaunchedEffect(volumeState.lastChangeSeq) {
        if (volumeState.lastChangeSeq > 0L && volumeState.lastChangeSeq != lastSeenSeq) {
            lastSeenSeq = volumeState.lastChangeSeq
            visible = true
            delay(1800L)
            visible = false
        }
    }

    val animatedFill by animateFloatAsState(
        targetValue = volumeState.percentage.coerceIn(0f, 1f),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "volumeOverlayFill"
    )
    val accentColor = when {
        volumeState.isMuted -> Color(0xFFFF6B6B)
        volumeState.lastDirection > 0 -> HudAccentOrange
        volumeState.lastDirection < 0 -> HudAccentTeal
        else -> HudAccentTeal
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)) + slideInVertically(initialOffsetY = { -it / 2 }) + scaleIn(
            initialScale = 0.92f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            )
        ),
        exit = fadeOut(tween(240)) + slideOutVertically(targetOffsetY = { -it / 3 }) + scaleOut(
            targetScale = 0.94f,
            animationSpec = tween(200)
        ),
        modifier = modifier
    ) {
        val clickModifier = if (onTap != null) {
            Modifier.clickable(onClick = onTap)
        } else {
            Modifier
        }
        Surface(
            shape = RoundedCornerShape(50),
            color = HudSurfaceObsidian.copy(alpha = 0.96f),
            border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.72f)),
            shadowElevation = 10.dp,
            modifier = Modifier
                .widthIn(min = 210.dp, max = 300.dp)
                .then(clickModifier)
                .testTag("animated_volume_pulse_pill")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (volumeState.isMuted) AppIcons.VolumeOff else AppIcons.VolumeUp,
                        contentDescription = if (volumeState.isMuted) "Volume muted" else "Volume level",
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (volumeState.isMuted) "MUTED" else "MEDIA VOL",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                fontSize = 9.5.sp
                            ),
                            color = HudTextSecondary
                        )
                        Text(
                            text = "${(animatedFill * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = HudTextPrimary
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(HudSurfaceCard)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedFill.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(50))
                                .background(
                                    Brush.horizontalGradient(listOf(HudAccentTeal, HudAccentOrange))
                                )
                        )
                    }
                }
            }
        }
    }
}
