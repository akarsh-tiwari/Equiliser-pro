package com.equiliser.dsp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.equiliser.dsp.model.EngineRuntimeState
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens

/**
 * Elevated Studio Obsidian card container with subtle 1dp hairline border and 16dp corners.
 */
@Composable
fun StudioCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = tokens.cardSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Box(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}

/**
 * Live verified DSP runtime status pill (● DSP ACTIVE / RECOVERING / STANDBY).
 */
@Composable
fun StudioStatusPill(
    state: EngineRuntimeState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val (dotColor, bgColor, textColor) = when (state) {
        EngineRuntimeState.ACTIVE -> Triple(
            tokens.accentSecondary,
            tokens.accentSecondary.copy(alpha = 0.14f),
            tokens.accentSecondary
        )
        EngineRuntimeState.RECOVERING -> Triple(
            tokens.accentPrimary,
            tokens.accentPrimary.copy(alpha = 0.16f),
            tokens.accentPrimary
        )
        EngineRuntimeState.STANDBY,
        EngineRuntimeState.BYPASSED -> Triple(
            tokens.textMuted,
            tokens.elevatedSurface,
            tokens.textSecondary
        )
    }

    Surface(
        modifier = modifier.testTag("dsp_status_pill"),
        color = bgColor,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, dotColor.copy(alpha = if (state == EngineRuntimeState.ACTIVE) 0.45f else 0.25f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = state.badgeLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = textColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * Precision mastering slider: 4dp rounded track, amber→teal gradient active fill,
 * 16dp circular bordered thumb, right-aligned tabular-numeral value badge, and 48dp touch height.
 */
@Composable
fun StudioPrecisionSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    accentStart: Color? = null,
    accentEnd: Color? = null,
    sliderTestTag: String? = null
) {
    val tokens = LocalEquiliserTokens.current
    val startColor = accentStart ?: tokens.accentPrimary
    val endColor = accentEnd ?: tokens.accentSecondary
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp
                ),
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(tokens.elevatedSurface)
                    .border(1.dp, tokens.borderSubtle, RoundedCornerShape(6.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = tokens.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        val trackModifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .let { if (sliderTestTag != null) it.testTag(sliderTestTag) else it }
            .pointerInput(valueRange) {
                detectTapGestures { offset ->
                    val padPx = 10.dp.toPx()
                    val usableW = (size.width - padPx * 2f).coerceAtLeast(1f)
                    val t = ((offset.x - padPx) / usableW).coerceIn(0f, 1f)
                    onValueChange(valueRange.start + t * span)
                }
            }
            .pointerInput(valueRange) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val padPx = 10.dp.toPx()
                    val usableW = (size.width - padPx * 2f).coerceAtLeast(1f)
                    val t = ((change.position.x - padPx) / usableW).coerceIn(0f, 1f)
                    onValueChange(valueRange.start + t * span)
                }
            }

        Canvas(modifier = trackModifier) {
            val padPx = 10.dp.toPx()
            val trackH = 4.dp.toPx()
            val centerY = size.height / 2f
            val trackTop = centerY - trackH / 2f
            val usableW = (size.width - padPx * 2f).coerceAtLeast(1f)
            val thumbX = padPx + usableW * fraction

            drawRoundRect(
                color = tokens.elevatedSurface,
                topLeft = Offset(padPx, trackTop),
                size = Size(usableW, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
            )
            if (fraction > 0.005f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(startColor, endColor),
                        startX = padPx,
                        endX = padPx + usableW
                    ),
                    topLeft = Offset(padPx, trackTop),
                    size = Size(usableW * fraction, trackH),
                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
                )
            }
            val thumbOuterR = 8.dp.toPx()
            val thumbInnerR = 5.5.dp.toPx()
            drawCircle(
                color = tokens.textPrimary,
                radius = thumbOuterR,
                center = Offset(thumbX, centerY)
            )
            drawCircle(
                color = startColor,
                radius = thumbInnerR,
                center = Offset(thumbX, centerY)
            )
            drawCircle(
                color = tokens.cardSurface,
                radius = 2.dp.toPx(),
                center = Offset(thumbX, centerY)
            )
        }
    }
}

/**
 * Clean pill segmented control with guaranteed 48dp touch height.
 */
@Composable
fun <T> StudioSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = tokens.canvasSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEach { (item, label) ->
                val isSelected = item == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (isSelected) tokens.accentPrimary.copy(alpha = 0.16f)
                            else Color.Transparent
                        )
                        .border(
                            width = if (isSelected) 1.dp else 0.dp,
                            color = if (isSelected) tokens.accentPrimary.copy(alpha = 0.55f) else Color.Transparent,
                            shape = RoundedCornerShape(9.dp)
                        )
                        .clickable { onSelect(item) }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 11.sp
                        ),
                        color = if (isSelected) tokens.accentPrimary else tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
