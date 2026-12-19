package com.equiliser.dsp.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.equiliser.dsp.BuildConfig
import com.equiliser.dsp.R
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.ui.theme.rememberReducedMotionEnabled
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Sleek 3-Screen Animated Onboarding Flow:
 * 1) Welcome & 64-band hardware DSP engine highlight
 * 2) Live on-the-spot preset sound test (Flat vs 808 Bass Boost vs Bollywood Vocals)
 * 3) Smooth optional permission grants (FFT Audio, Android 13+ Notifications, Bluetooth)
 */
@Composable
fun AnimatedOnboardingDialog(
    activePresetId: String,
    isPreviewPlaying: Boolean,
    hasRecordAudioPermission: Boolean,
    hasPostNotificationsPermission: Boolean,
    hasBluetoothPermission: Boolean,
    onSelectLiveTestPreset: (presetId: String) -> Unit,
    onTogglePreviewSound: () -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onRequestPostNotificationsPermission: () -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onComplete: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val reducedMotion = rememberReducedMotionEnabled()
    val pagerState = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()

    Dialog(
        onDismissRequest = onComplete,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 650.dp),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.5f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(
                            when (pagerState.currentPage) {
                                0 -> R.string.onboarding_step1_badge
                                1 -> R.string.onboarding_step2_badge
                                else -> R.string.onboarding_step3_badge
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onComplete) {
                        Text(
                            text = stringResource(R.string.onboarding_skip),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textSecondary
                        )
                    }
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                ) { page ->
                    when (page) {
                        0 -> OnboardingHeroPage(reducedMotion = reducedMotion)
                        1 -> OnboardingLiveSoundTestPage(
                            activePresetId = activePresetId,
                            isPreviewPlaying = isPreviewPlaying,
                            onSelectLiveTestPreset = onSelectLiveTestPreset,
                            onTogglePreviewSound = onTogglePreviewSound
                        )
                        else -> OnboardingPermissionsPage(
                            hasRecordAudioPermission = hasRecordAudioPermission,
                            hasPostNotificationsPermission = hasPostNotificationsPermission,
                            hasBluetoothPermission = hasBluetoothPermission,
                            onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                            onRequestPostNotificationsPermission = onRequestPostNotificationsPermission,
                            onRequestBluetoothPermission = onRequestBluetoothPermission
                        )
                    }
                }

                // Animated Page Indicators
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(3) { idx ->
                        val active = pagerState.currentPage == idx
                        val width by animateDpAsState(
                            targetValue = if (active) 24.dp else 8.dp,
                            animationSpec = spring(),
                            label = "dotWidth"
                        )
                        val color by animateColorAsState(
                            targetValue = if (active) tokens.accentPrimary else tokens.borderSubtle,
                            label = "dotColor"
                        )
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .height(8.dp)
                                .width(width)
                                .clip(CircleShape)
                                .background(color)
                        )
                    }
                }

                // Bottom Navigation Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (pagerState.currentPage > 0) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, tokens.borderSubtle),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.onboarding_back),
                                color = tokens.textSecondary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (pagerState.currentPage < 2) {
                                scope.launch {
                                    pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                }
                            } else {
                                onComplete()
                            }
                        },
                        modifier = Modifier.weight(1.4f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accentPrimary,
                            contentColor = if (tokens.isLight) Color.White else Color.Black
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = if (pagerState.currentPage < 2) {
                                stringResource(R.string.onboarding_next)
                            } else {
                                stringResource(R.string.onboarding_finish)
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingHeroPage(reducedMotion: Boolean) {
    val tokens = LocalEquiliserTokens.current
    val phase = if (reducedMotion) {
        0.5f
    } else {
        val infinite = rememberInfiniteTransition(label = "heroBars")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(2600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "barPhase"
        ).value
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp),
            color = tokens.canvasSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                val count = 18
                val gap = 6.dp.toPx()
                val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(4f)
                val brush = Brush.verticalGradient(listOf(tokens.accentPrimary, tokens.accentSecondary))
                for (i in 0 until count) {
                    val norm = 0.25f + 0.65f * ((sin(phase + i * 0.48f) + 1f) * 0.5f)
                    val h = (size.height * norm).coerceAtLeast(10f)
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(i * (barW + gap), size.height - h),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            }
        }

        Text(
            text = stringResource(R.string.onboarding_step1_title),
            style = MaterialTheme.typography.titleLarge,
            color = tokens.textPrimary,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = stringResource(R.string.onboarding_step1_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.textSecondary
        )
        Surface(
            color = AccentEmerald.copy(alpha = 0.12f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(AppIcons.Shield, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(R.string.label_compat_badge),
                    style = MaterialTheme.typography.labelMedium,
                    color = AccentEmerald,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun OnboardingLiveSoundTestPage(
    activePresetId: String,
    isPreviewPlaying: Boolean,
    onSelectLiveTestPreset: (String) -> Unit,
    onTogglePreviewSound: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val options = listOf(
        Triple("studio_flat", stringResource(R.string.onboarding_test_flat), "0 dB neutral reference baseline"),
        Triple("hip_hop_808_boom", stringResource(R.string.onboarding_test_bass), "+6.5 dB 31–62 Hz sub-bass + hardware punch"),
        Triple("bollywood_hindi_vocals", stringResource(R.string.onboarding_test_bollywood), "Warm dhol lows & silky 1–4 kHz vocals")
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(R.string.onboarding_step2_title),
            style = MaterialTheme.typography.titleLarge,
            color = tokens.textPrimary,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = stringResource(R.string.onboarding_step2_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.textSecondary
        )

        options.forEach { (presetId, title, desc) ->
            val selected = activePresetId == presetId
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onSelectLiveTestPreset(presetId) },
                color = if (selected) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) tokens.accentPrimary else tokens.borderSubtle
                )
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) tokens.accentPrimary else tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    if (selected) {
                        Icon(AppIcons.Check, contentDescription = null, tint = tokens.accentPrimary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onTogglePreviewSound,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.7f)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(
                imageVector = if (isPreviewPlaying) AppIcons.Stop else AppIcons.PlayArrow,
                contentDescription = null,
                tint = tokens.accentSecondary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(if (isPreviewPlaying) R.string.btn_stop_preview else R.string.btn_preview_sound),
                color = tokens.accentSecondary,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun OnboardingPermissionsPage(
    hasRecordAudioPermission: Boolean,
    hasPostNotificationsPermission: Boolean,
    hasBluetoothPermission: Boolean,
    onRequestRecordAudioPermission: () -> Unit,
    onRequestPostNotificationsPermission: () -> Unit,
    onRequestBluetoothPermission: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(R.string.onboarding_step3_title),
            style = MaterialTheme.typography.titleLarge,
            color = tokens.textPrimary,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = stringResource(R.string.onboarding_step3_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.textSecondary
        )

        PermissionRowCard(
            title = stringResource(R.string.perm_fft_title),
            desc = stringResource(R.string.perm_fft_desc),
            granted = hasRecordAudioPermission,
            onRequest = onRequestRecordAudioPermission
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionRowCard(
                title = stringResource(R.string.perm_notif_title),
                desc = stringResource(R.string.perm_notif_desc),
                granted = hasPostNotificationsPermission,
                onRequest = onRequestPostNotificationsPermission
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PermissionRowCard(
                title = stringResource(R.string.perm_bt_title),
                desc = stringResource(R.string.perm_bt_desc),
                granted = hasBluetoothPermission,
                onRequest = onRequestBluetoothPermission
            )
        }
    }
}

@Composable
private fun PermissionRowCard(
    title: String,
    desc: String,
    granted: Boolean,
    onRequest: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = tokens.elevatedSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            if (granted) AccentEmerald.copy(alpha = 0.55f) else tokens.borderSubtle
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = desc,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )
            }
            if (granted) {
                Text(
                    text = stringResource(R.string.btn_granted),
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentEmerald,
                    fontWeight = FontWeight.Bold
                )
            } else {
                OutlinedButton(
                    onClick = onRequest,
                    border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.btn_grant),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/**
 * Animated "What's New in Equiliser Pro v1.0.2" ModalBottomSheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewUpdate3Sheet(
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val highlights = listOf(
        Triple("v1.0.2", stringResource(R.string.wn_v102_item1_title), stringResource(R.string.wn_v102_item1_desc)),
        Triple("v1.0.2", stringResource(R.string.wn_v102_item2_title), stringResource(R.string.wn_v102_item2_desc)),
        Triple("v1.0.2", stringResource(R.string.wn_v102_item3_title), stringResource(R.string.wn_v102_item3_desc)),
        Triple("v1.0.2", stringResource(R.string.wn_v102_item4_title), stringResource(R.string.wn_v102_item4_desc)),
        Triple("01", stringResource(R.string.wn_item1_title), stringResource(R.string.wn_item1_desc)),
        Triple("02", stringResource(R.string.wn_item2_title), stringResource(R.string.wn_item2_desc)),
        Triple("03", stringResource(R.string.wn_item3_title), stringResource(R.string.wn_item3_desc)),
        Triple("04", stringResource(R.string.wn_item4_title), stringResource(R.string.wn_item4_desc)),
        Triple("05", stringResource(R.string.wn_item5_title), stringResource(R.string.wn_item5_desc)),
        Triple("06", stringResource(R.string.wn_item6_title), stringResource(R.string.wn_item6_desc)),
        Triple("07", stringResource(R.string.wn_item7_title), stringResource(R.string.wn_item7_desc))
    )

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = tokens.accentPrimary.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = stringResource(R.string.whats_new_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.label_version_format, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentEmerald,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = stringResource(R.string.whats_new_title),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.textPrimary,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.whats_new_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.textSecondary
            )

            highlights.forEach { (num, title, desc) ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = tokens.elevatedSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Row(
                        modifier = Modifier.padding(11.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Surface(
                            color = tokens.accentSecondary.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = num,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.accentSecondary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = tokens.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(AppIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.whats_new_cta), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun DelayedRatingPromptDialog(
    onRateNow: () -> Unit,
    onRemindLater: () -> Unit,
    onNoThanks: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onRemindLater,
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        icon = {
            Icon(
                imageVector = AppIcons.Star,
                contentDescription = null,
                tint = AccentAmber,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = stringResource(R.string.rating_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(text = stringResource(R.string.rating_message))
        },
        confirmButton = {
            Button(
                onClick = onRateNow,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentAmber,
                    contentColor = Color.Black
                )
            ) {
                Text(stringResource(R.string.rating_btn_rate), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onNoThanks) {
                    Text(stringResource(R.string.rating_btn_no), color = tokens.textMuted)
                }
                TextButton(onClick = onRemindLater) {
                    Text(stringResource(R.string.rating_btn_later), color = tokens.textSecondary)
                }
            }
        }
    )
}

@Composable
fun SubmitCommunityPresetDialog(
    defaultName: String,
    onDismiss: () -> Unit,
    onSubmit: (name: String, author: String) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    var name by remember { mutableStateOf(defaultName) }
    var author by remember { mutableStateOf("@Audiophile") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        title = {
            Text(stringResource(R.string.btn_submit_preset), fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Export your active 10-band EQ curve, Bass Boost & Preamp as a Community Hub JSON submission.",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Preset Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    label = { Text("Creator Handle") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(name, author)
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Icon(AppIcons.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Share Submission", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel), color = tokens.textSecondary)
            }
        }
    )
}
