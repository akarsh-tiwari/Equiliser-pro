package com.equiliser.dsp.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens

enum class SpotlightTarget {
    POWER_TOGGLE,
    AI_SMART_AUTO,
    OUTPUT_PRESETS_STRIP,
    EQ_GRAPH_AND_TABS,
    VISUALS_EDGE_GLOW
}

data class SpotlightGuideStep(
    val target: SpotlightTarget,
    val title: String,
    val tip: String
)

val DEFAULT_SPOTLIGHT_STEPS = listOf(
    SpotlightGuideStep(
        target = SpotlightTarget.POWER_TOGGLE,
        title = "Master Power / DSP Toggle",
        tip = "Tap to bypass or activate the 64-bit audio engine instantly."
    ),
    SpotlightGuideStep(
        target = SpotlightTarget.AI_SMART_AUTO,
        title = "AI Adaptive / Smart Auto",
        tip = "Enable offline AI to match EQ curves to your song automatically."
    ),
    SpotlightGuideStep(
        target = SpotlightTarget.OUTPUT_PRESETS_STRIP,
        title = "Output Presets Strip",
        tip = "Quick-switch tuning for Speakers, Headphones, Bluetooth, or AutoEq."
    ),
    SpotlightGuideStep(
        target = SpotlightTarget.EQ_GRAPH_AND_TABS,
        title = "EQ Graph & Tabs",
        tip = "Drag points on the curve and switch studio tabs below."
    ),
    SpotlightGuideStep(
        target = SpotlightTarget.VISUALS_EDGE_GLOW,
        title = "Visuals & Edge Glow",
        tip = "Customize the live FFT visualizer and reactive screen edge glow."
    )
)

/**
 * Lightweight VLC-style interactive spotlight overlay.
 * Dims the screen with a rounded cutout over the live UI control and displays
 * a compact floating bar with Step X/5, 1-line tip, Skip, and Next/Done.
 */
@Composable
fun SpotlightGuideOverlay(
    targetBounds: Map<SpotlightTarget, Rect>,
    onStepChanged: (stepIndex: Int, target: SpotlightTarget) -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    steps: List<SpotlightGuideStep> = DEFAULT_SPOTLIGHT_STEPS
) {
    val tokens = LocalEquiliserTokens.current
    var stepIndex by remember { mutableIntStateOf(0) }
    val currentStep = steps[stepIndex.coerceIn(0, steps.lastIndex)]
    val isLastStep = stepIndex >= steps.lastIndex
    val rawRect = targetBounds[currentStep.target]

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("spotlight_guide_overlay")
            .pointerInput(stepIndex) {
                detectTapGestures {
                    if (isLastStep) {
                        onFinish()
                    } else {
                        val next = stepIndex + 1
                        stepIndex = next
                        onStepChanged(next, steps[next].target)
                    }
                }
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            drawRect(color = Color.Black.copy(alpha = 0.72f))

            if (rawRect != null && rawRect.width > 0f && rawRect.height > 0f) {
                val pad = 8.dp.toPx()
                val left = (rawRect.left - pad).coerceAtLeast(4f)
                val top = (rawRect.top - pad).coerceAtLeast(4f)
                val right = (rawRect.right + pad).coerceAtMost(size.width - 4f)
                val bottom = (rawRect.bottom + pad).coerceAtMost(size.height - 4f)
                val cutoutSize = Size((right - left).coerceAtLeast(16f), (bottom - top).coerceAtLeast(16f))
                val corner = 16.dp.toPx()

                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(left, top),
                    size = cutoutSize,
                    cornerRadius = CornerRadius(corner, corner),
                    blendMode = BlendMode.Clear
                )
                drawRoundRect(
                    color = tokens.accentPrimary,
                    topLeft = Offset(left, top),
                    size = cutoutSize,
                    cornerRadius = CornerRadius(corner, corner),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }

        val placeTop = rawRect != null && rawRect.center.y > 0f && rawRect.top > 520f
        val barAlignment = if (placeTop) Alignment.TopCenter else Alignment.BottomCenter

        Surface(
            modifier = Modifier
                .align(barAlignment)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 18.dp)
                .then(if (!placeTop) Modifier.navigationBarsPadding() else Modifier.padding(top = 48.dp))
                .testTag("spotlight_guide_bar"),
            shape = RoundedCornerShape(18.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.65f)),
            shadowElevation = 10.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Step ${stepIndex + 1}/${steps.size} • ${currentStep.title}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accentPrimary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onFinish,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("spotlight_skip_btn")
                    ) {
                        Text(
                            text = "Skip",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textSecondary
                        )
                    }
                }

                AnimatedContent(
                    targetState = currentStep.tip,
                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                    label = "spotlightTip"
                ) { tip ->
                    Text(
                        text = tip,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textPrimary,
                        maxLines = 2
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            if (isLastStep) {
                                onFinish()
                            } else {
                                val next = stepIndex + 1
                                stepIndex = next
                                onStepChanged(next, steps[next].target)
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 88.dp, minHeight = 48.dp)
                            .testTag(if (isLastStep) "spotlight_done_btn" else "spotlight_next_btn"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accentPrimary,
                            contentColor = if (tokens.isLight) Color.White else Color.Black
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = if (isLastStep) "Done" else "Next",
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                }
            }
        }
    }
}
