package com.equiliser.dsp.ui.livemic

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.equiliser.dsp.audio.AudioRouteEndpoint
import com.equiliser.dsp.audio.AudioRouteFilter
import com.equiliser.dsp.audio.AudioRouteKind
import com.equiliser.dsp.audio.mic.LiveMicRouteInfo
import com.equiliser.dsp.ui.components.StudioCard
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens

private val MatrixTeal = Color(0xFF14B8A6)
private val MatrixOrange = Color(0xFFFF7A2F)

/**
 * Modern independent Input (Mic) & Output (Speaker/Earphone) Routing Matrix card.
 * Displays real-time verified `AudioRecord`/`AudioTrack` route badges, Phone-to-Phone feedback
 * guard controls, live mic signal mini-meter, and bilingual EN/HI bottom-sheet device pickers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveMicRoutingMatrixCard(
    routeInfo: LiveMicRouteInfo,
    selectedInputKey: String,
    selectedOutputKey: String,
    inputRmsLevel: Float,
    isLive: Boolean,
    scoConnecting: Boolean,
    safetyAttenuationApplied: Boolean,
    onSelectInputKey: (String) -> Unit,
    onSelectOutputKey: (String) -> Unit,
    onRefreshRoutes: () -> Unit,
    onTogglePhoneSpeakerFullGain: (Boolean) -> Unit,
    onShowBanner: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = LocalEquiliserTokens.current

    var showInputSheet by remember { mutableStateOf(false) }
    var showOutputSheet by remember { mutableStateOf(false) }

    val inputList = remember(routeInfo.availableInputEndpoints) {
        routeInfo.availableInputEndpoints.ifEmpty {
            listOf(
                AudioRouteEndpoint(
                    key = AudioRouteFilter.KEY_AUTO,
                    deviceId = 0,
                    deviceType = 0,
                    address = "",
                    labelEn = "Auto (Smart)",
                    labelHi = "ऑटो (स्मार्ट)",
                    subtitle = "Prefer headset/external mic automatically",
                    kind = AudioRouteKind.AUTO,
                    isInput = true,
                    isBluetooth = false,
                    isWiredOrUsb = false,
                    isBuiltIn = false,
                    isAuto = true
                )
            )
        }
    }
    val outputList = remember(routeInfo.availableOutputEndpoints) {
        routeInfo.availableOutputEndpoints.ifEmpty {
            listOf(
                AudioRouteEndpoint(
                    key = AudioRouteFilter.KEY_AUTO,
                    deviceId = 0,
                    deviceType = 0,
                    address = "",
                    labelEn = "Auto (External First)",
                    labelHi = "ऑटो (बाहरी पहले)",
                    subtitle = "Prefer BT / Wired / USB over phone speaker",
                    kind = AudioRouteKind.AUTO,
                    isInput = false,
                    isBluetooth = false,
                    isWiredOrUsb = false,
                    isBuiltIn = false,
                    isAuto = true
                )
            )
        }
    }

    val selectedInputEndpoint = inputList.firstOrNull { it.key == selectedInputKey } ?: inputList.first()
    val selectedOutputEndpoint = outputList.firstOrNull { it.key == selectedOutputKey } ?: outputList.first()

    val animatedInputMeter by animateFloatAsState(
        targetValue = if (isLive) (inputRmsLevel * 3.8f).coerceIn(0f, 1f) else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "micInputMiniMeter"
    )

    StudioCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AUDIO ROUTING MATRIX",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = tokens.accentPrimary
                    )
                    Text(
                        text = "माइक और स्पीकर अलग-अलग चुनें (Zero Speaker Leak)",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = tokens.textMuted
                    )
                }
                IconButton(
                    onClick = onRefreshRoutes,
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

            // Verified Active Hardware Route Badge
            val actualInName = routeInfo.actualInputDeviceName.ifBlank { routeInfo.inputDeviceName }
            val actualOutName = routeInfo.actualOutputDeviceName.ifBlank { routeInfo.outputDeviceName }
            val badgeAccent = when {
                routeInfo.isDualBtRadioConflict -> AccentCoralRed
                routeInfo.isRouteHijacked -> AccentAmber
                routeInfo.isRouteVerified -> AccentEmerald
                else -> tokens.accentSecondary
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = badgeAccent.copy(alpha = 0.11f),
                border = BorderStroke(1.dp, badgeAccent.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("live_mic_verified_route_badge")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(badgeAccent)
                        )
                        Text(
                            text = when {
                                scoConnecting -> "CONNECTING BLUETOOTH MIC…"
                                routeInfo.isDualBtRadioConflict -> "DUAL BT LIMIT DETECTED"
                                routeInfo.isRouteHijacked -> "OEM HAL OVERRIDE DETECTED"
                                routeInfo.isRouteVerified -> "VERIFIED HARDWARE ROUTE"
                                else -> "ACTIVE ROUTE PLAN"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp,
                                fontSize = 9.5.sp
                            ),
                            color = badgeAccent
                        )
                    }
                    Text(
                        text = "Mic: $actualInName  ➜  Out: $actualOutName",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    routeInfo.routeHintMessage?.takeIf { it.isNotBlank() }?.let { hint ->
                        Text(
                            text = hint,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = tokens.textSecondary
                        )
                    }
                }
            }

            // Two stacked/crisp interactive selectors: Input Mic & Output Speaker
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RouteSelectorCard(
                    heading = "Microphone Input (माइक इनपुट)",
                    endpointLabel = selectedInputEndpoint.labelEn,
                    endpointSub = "${selectedInputEndpoint.labelHi} • Active: $actualInName",
                    icon = iconForEndpoint(selectedInputEndpoint),
                    accentColor = MatrixTeal,
                    onClick = { showInputSheet = true },
                    testTag = "live_mic_input_selector_card",
                    trailingContent = {
                        // Live signal mini-meter
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.width(56.dp)
                        ) {
                            Text(
                                text = if (isLive) "SIGNAL" else "IDLE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.5.sp
                                ),
                                color = if (isLive) MatrixTeal else tokens.textMuted
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0xFF0B0D11))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(animatedInputMeter)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(50))
                                        .background(
                                            Brush.horizontalGradient(listOf(MatrixTeal, MatrixOrange))
                                        )
                                )
                            }
                        }
                    }
                )

                RouteSelectorCard(
                    heading = "Audio Output (ऑडियो आउटपुट)",
                    endpointLabel = selectedOutputEndpoint.labelEn,
                    endpointSub = "${selectedOutputEndpoint.labelHi} • Active: $actualOutName",
                    icon = iconForEndpoint(selectedOutputEndpoint),
                    accentColor = MatrixOrange,
                    onClick = { showOutputSheet = true },
                    testTag = "live_mic_output_selector_card"
                )
            }

            // Quick System Media Output Switcher Button
            OutlinedButton(
                onClick = { openSystemMediaOutputSwitcher(context, onShowBanner) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("live_mic_system_output_switcher_btn"),
                border = BorderStroke(1.dp, tokens.borderSubtle),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(
                    imageVector = AppIcons.OpenInNew,
                    contentDescription = null,
                    tint = MatrixOrange,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "System Media Output Switcher",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.textPrimary
                )
            }

            // Phone-to-Phone Acoustic Feedback Safety Guard indicator + optional explicit test override
            if (routeInfo.isPhoneToPhoneFeedbackGuard) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = AccentAmber.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_mic_phone_feedback_guard_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Shield,
                                contentDescription = "Feedback guard active",
                                tint = AccentAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "Phone-to-Phone Feedback Guard Active",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = AccentAmber
                                )
                                Text(
                                    text = if (safetyAttenuationApplied) {
                                        "-24 dB cap + gate + notch guard active. Connect earphone/BT for full gain."
                                    } else {
                                        "Test override enabled — lower volume if howling starts."
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = tokens.textSecondary
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (safetyAttenuationApplied) tokens.elevatedSurface else AccentCoralRed.copy(alpha = 0.2f),
                            border = BorderStroke(
                                1.dp,
                                if (safetyAttenuationApplied) tokens.borderSubtle else AccentCoralRed.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp, minWidth = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onTogglePhoneSpeakerFullGain(safetyAttenuationApplied) }
                                .testTag("live_mic_feedback_guard_override_btn")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            ) {
                                Text(
                                    text = if (safetyAttenuationApplied) "Test" else "Guard",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (safetyAttenuationApplied) tokens.textPrimary else AccentCoralRed
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInputSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showInputSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xFF10141C)
        ) {
            EndpointPickerSheetContent(
                title = "Select Microphone Input (माइक चुनें)",
                subtitle = "Mix any mic freely with any output speaker or earphone.",
                endpoints = inputList,
                selectedKey = selectedInputKey,
                accentColor = MatrixTeal,
                testTagPrefix = "live_mic_input_option",
                onSelect = { endpoint ->
                    onSelectInputKey(endpoint.key)
                    showInputSheet = false
                }
            )
        }
    }

    if (showOutputSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showOutputSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xFF10141C)
        ) {
            EndpointPickerSheetContent(
                title = "Select Audio Output (आउटपुट चुनें)",
                subtitle = "Routes via HQ Media mode to prevent phone-speaker leak on Bluetooth.",
                endpoints = outputList,
                selectedKey = selectedOutputKey,
                accentColor = MatrixOrange,
                testTagPrefix = "live_mic_output_option",
                onSelect = { endpoint ->
                    onSelectOutputKey(endpoint.key)
                    showOutputSheet = false
                }
            )
        }
    }
}

@Composable
private fun RouteSelectorCard(
    heading: String,
    endpointLabel: String,
    endpointSub: String,
    icon: ImageVector,
    accentColor: Color,
    onClick: () -> Unit,
    testTag: String,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF141820),
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = heading,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = heading,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp
                    ),
                    color = accentColor
                )
                Text(
                    text = endpointLabel,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color(0xFFF3F6FB),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = endpointSub,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = Color(0xFF9AA7BA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (trailingContent != null) {
                trailingContent()
            } else {
                Icon(
                    imageVector = AppIcons.Tune,
                    contentDescription = "Change route",
                    tint = Color(0xFF9AA7BA),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun EndpointPickerSheetContent(
    title: String,
    subtitle: String,
    endpoints: List<AudioRouteEndpoint>,
    selectedKey: String,
    accentColor: Color,
    testTagPrefix: String,
    onSelect: (AudioRouteEndpoint) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = Color(0xFFF3F6FB)
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF9AA7BA)
        )
        HorizontalDivider(color = Color(0xFF252D3B))
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(endpoints, key = { it.key }) { endpoint ->
                val isSelected = endpoint.key == selectedKey
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) accentColor.copy(alpha = 0.14f) else Color(0xFF141820),
                    border = BorderStroke(
                        1.dp,
                        if (isSelected) accentColor else Color(0xFF252D3B)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(endpoint) }
                        .testTag("${testTagPrefix}_${endpoint.key.lowercase().replace(':', '_')}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = iconForEndpoint(endpoint),
                            contentDescription = endpoint.labelEn,
                            tint = if (isSelected) accentColor else Color(0xFF9AA7BA),
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = endpoint.labelEn,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = Color(0xFFF3F6FB),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${endpoint.labelHi} • ${endpoint.subtitle}",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = Color(0xFF9AA7BA),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = "Selected",
                                tint = accentColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun iconForEndpoint(endpoint: AudioRouteEndpoint): ImageVector {
    return when (endpoint.kind) {
        AudioRouteKind.BLUETOOTH_MEDIA,
        AudioRouteKind.BLUETOOTH_SCO -> AppIcons.BluetoothAudio
        AudioRouteKind.WIRED_HEADSET,
        AudioRouteKind.USB_AUDIO -> AppIcons.Headphones
        AudioRouteKind.PHONE_SPEAKER -> AppIcons.SpeakerPhone
        AudioRouteKind.PHONE_MIC_BOTTOM,
        AudioRouteKind.PHONE_MIC_TOP -> AppIcons.Mic
        AudioRouteKind.AUTO -> if (endpoint.isInput) AppIcons.Mic else AppIcons.Speaker
    }
}

private fun openSystemMediaOutputSwitcher(
    context: Context,
    onShowBanner: (String) -> Unit
) {
    val candidates = listOf(
        Intent("android.settings.panel.action.MEDIA_OUTPUT"),
        Intent("com.android.settings.panel.action.VOLUME"),
        Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
    )
    for (intent in candidates) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (launched) return
    }
    onShowBanner("System output switcher unavailable on this device.")
}
