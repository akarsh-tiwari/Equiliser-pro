package com.equiliser.dsp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.model.AppEqProfile
import com.equiliser.dsp.model.BluetoothDeviceBinding
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.InstalledAppItem
import com.equiliser.dsp.model.PairedBluetoothDeviceItem
import com.equiliser.dsp.preset.AutoEqDatabase
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale

@Composable
fun VolumeBoostSafetyWarningDialog(
    targetDb: Float,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        icon = {
            Icon(
                imageVector = AppIcons.WarningAmber,
                contentDescription = null,
                tint = AccentAmber
            )
        },
        title = {
            Text(
                text = String.format(Locale.US, "High Volume Boost Warning (+%.1f dB)", targetDb),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "Boosting output above the +${DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB.toInt()} dB safe threshold increases acoustic sound pressure:\n\n" +
                    "• Prolonged listening on earphones/IEMs at high gain risks permanent hearing fatigue or damage.\n" +
                    "• Phone speakers can overheat or distort if driven hard at maximum system volume.\n" +
                    "• Equiliser Pro enforces a hard +${DspConstants.MAX_VOLUME_BOOST_DB.toInt()} dB hardware safety cap and a -0.2 dBFS brickwall lookahead limiter."
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentAmber,
                    contentColor = Color.Black
                )
            ) {
                Text(
                    text = String.format(Locale.US, "Boost to +%.1f dB", targetDb),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("Keep Safe (<= +6 dB)", color = tokens.accentPrimary)
            }
        }
    )
}

@Composable
fun OemBatteryExemptionDialog(
    isBatteryUnrestricted: Boolean,
    onRequestDirectExemption: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        icon = {
            Icon(
                imageVector = AppIcons.Bolt,
                contentDescription = null,
                tint = if (isBatteryUnrestricted) AccentEmerald else AccentAmber
            )
        },
        title = {
            Text(
                text = "Keep Background DSP Unkillable",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (isBatteryUnrestricted) {
                        "Status: Unrestricted Battery Exemption GRANTED."
                    } else {
                        "Status: Battery Optimization Active — OEM task killers may suspend EQ after screen off."
                    },
                    color = if (isBatteryUnrestricted) AccentEmerald else AccentAmber,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "OEM Background Protection Guide:\n" +
                        "• Motorola / Stock Android: App Info -> App Battery Usage -> Unrestricted.\n" +
                        "• Xiaomi / HyperOS / MIUI: App Info -> Battery Saver -> No restrictions + enable Autostart.\n" +
                        "• Samsung OneUI: Battery -> Unrestricted + remove from Sleeping Apps.\n" +
                        "• OnePlus / Realme / OPPO: Battery Usage -> Allow Background Activity.",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onRequestDirectExemption()
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Request Exemption", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = {
                    onOpenAppSettings()
                    onDismiss()
                }) {
                    Text("App Info", color = tokens.accentSecondary)
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = tokens.textSecondary)
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BluetoothAutoPresetSheet(
    enabled: Boolean,
    hasBluetoothPermission: Boolean,
    pairedDevices: List<PairedBluetoothDeviceItem>,
    bindings: List<BluetoothDeviceBinding>,
    allPresets: List<EqPreset>,
    activeBoundKey: String?,
    onToggleEnabled: (Boolean) -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onRefreshDevices: () -> Unit,
    onSaveBinding: (address: String, deviceName: String, presetId: String?, autoEqId: String?) -> Unit,
    onDeleteBinding: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tokens = LocalEquiliserTokens.current
    var selectedDevice by remember(pairedDevices) {
        mutableStateOf(pairedDevices.firstOrNull())
    }
    var customDeviceName by remember { mutableStateOf("") }
    var selectedPresetId by remember { mutableStateOf(allPresets.firstOrNull()?.id ?: "harman_ie_tws") }
    var selectedAutoEqId by remember(selectedDevice) {
        mutableStateOf(AutoEqDatabase.suggestForDeviceName(selectedDevice?.name)?.id)
    }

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bluetooth Device Auto-Preset",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "Bind any Bluetooth MAC/name to an EQ preset + AutoEQ profile; reverts automatically on disconnect.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(checkedTrackColor = tokens.accentPrimary)
                )
            }

            if (!hasBluetoothPermission) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF141005),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Grant Nearby Devices permission to list paired Bluetooth headsets automatically.",
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentAmber,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Button(
                            onClick = onRequestBluetoothPermission,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentAmber, contentColor = Color.Black)
                        ) {
                            Text("Allow", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "1. Pick Paired / Connected Device",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.accentPrimary,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onRefreshDevices) {
                    Icon(AppIcons.Refresh, contentDescription = null, modifier = Modifier.size(14.dp), tint = tokens.accentSecondary)
                    Spacer(Modifier.width(4.dp))
                    Text("Scan", style = MaterialTheme.typography.labelSmall, color = tokens.accentSecondary)
                }
            }

            if (pairedDevices.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    pairedDevices.forEach { dev ->
                        val isSel = selectedDevice?.address == dev.address
                        FilterChip(
                            selected = isSel,
                            onClick = {
                                selectedDevice = dev
                                customDeviceName = ""
                                selectedAutoEqId = AutoEqDatabase.suggestForDeviceName(dev.name)?.id
                            },
                            label = {
                                Text(
                                    text = if (dev.isConnected) "${dev.name} (Connected)" else dev.name,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.18f),
                                selectedLabelColor = tokens.accentPrimary,
                                containerColor = tokens.elevatedSurface,
                                labelColor = tokens.textSecondary
                            )
                        )
                    }
                }
            }

            OutlinedTextField(
                value = customDeviceName,
                onValueChange = {
                    customDeviceName = it
                    if (it.isNotBlank()) {
                        selectedAutoEqId = AutoEqDatabase.suggestForDeviceName(it)?.id
                    }
                },
                label = { Text("Or enter Bluetooth device name (e.g. Sony WH-1000XM5)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "2. Target EQ Preset",
                style = MaterialTheme.typography.labelMedium,
                color = tokens.accentSecondary,
                fontWeight = FontWeight.Bold
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                allPresets.take(14).forEach { preset ->
                    val isSel = selectedPresetId == preset.id
                    FilterChip(
                        selected = isSel,
                        onClick = { selectedPresetId = preset.id },
                        label = {
                            Text(
                                text = preset.name.substringBefore(" ("),
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.18f),
                            selectedLabelColor = tokens.accentSecondary,
                            containerColor = tokens.elevatedSurface,
                            labelColor = tokens.textSecondary
                        )
                    )
                }
            }

            val suggestedAutoEq = selectedAutoEqId?.let { AutoEqDatabase.profileForId(it) }
            Text(
                text = "3. Optional AutoEQ Calibration: ${suggestedAutoEq?.let { "${it.brand} ${it.model}" } ?: "None (Preset only)"}",
                style = MaterialTheme.typography.labelSmall,
                color = if (suggestedAutoEq != null) AccentAmber else tokens.textMuted
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedAutoEqId == null,
                    onClick = { selectedAutoEqId = null },
                    label = { Text("None", style = MaterialTheme.typography.labelSmall) }
                )
                AutoEqDatabase.profiles.take(10).forEach { profile ->
                    FilterChip(
                        selected = selectedAutoEqId == profile.id,
                        onClick = { selectedAutoEqId = profile.id },
                        label = { Text("${profile.brand} ${profile.model}", style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            val targetName = customDeviceName.trim().ifBlank { selectedDevice?.name.orEmpty() }
            val targetAddr = if (customDeviceName.isNotBlank()) "" else selectedDevice?.address.orEmpty()

            Button(
                onClick = {
                    if (targetName.isNotBlank()) {
                        onSaveBinding(targetAddr, targetName, selectedPresetId, selectedAutoEqId)
                        customDeviceName = ""
                    }
                },
                enabled = targetName.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Icon(AppIcons.BluetoothAudio, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Bind Bluetooth Device", fontWeight = FontWeight.Bold)
            }

            if (bindings.isNotEmpty()) {
                Text(
                    text = "ACTIVE BLUETOOTH RULES (${bindings.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted,
                    fontWeight = FontWeight.Bold
                )
                bindings.forEach { binding ->
                    val presetTitle = allPresets.firstOrNull { it.id == binding.presetId }?.name ?: binding.presetId ?: "Keep Current"
                    val aeTitle = binding.autoEqProfileId?.let { AutoEqDatabase.profileForId(it) }?.let { " + ${it.brand} ${it.model}" }.orEmpty()
                    val isLive = activeBoundKey != null && (
                        activeBoundKey.equals(binding.address, ignoreCase = true) ||
                            activeBoundKey.equals("NAME:${binding.deviceName.lowercase()}", ignoreCase = true)
                        )
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = tokens.elevatedSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (isLive) AccentEmerald else tokens.borderSubtle)
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isLive) "${binding.deviceName} • ACTIVE" else binding.deviceName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (isLive) AccentEmerald else tokens.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "$presetTitle$aeTitle",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                            IconButton(
                                onClick = {
                                    onDeleteBinding(binding.address.ifBlank { binding.deviceName })
                                }
                            ) {
                                Icon(AppIcons.DeleteOutline, contentDescription = "Delete binding", tint = AccentCoralRed)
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
fun PerAppEqSheet(
    enabled: Boolean,
    hasUsageStatsPermission: Boolean,
    installedApps: List<InstalledAppItem>,
    bindings: List<AppEqProfile>,
    activeOverride: AppEqProfile?,
    allPresets: List<EqPreset>,
    onToggleEnabled: (Boolean) -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onSaveAppProfile: (packageName: String, appName: String, presetId: String) -> Unit,
    onDeleteAppProfile: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tokens = LocalEquiliserTokens.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedApp by remember { mutableStateOf<InstalledAppItem?>(null) }
    var selectedPresetId by remember { mutableStateOf(allPresets.firstOrNull()?.id ?: "sub_bass_cannon_808") }

    val filteredApps = remember(installedApps, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) installedApps.take(40)
        else installedApps.filter {
            it.appName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }.take(40)
    }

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
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Per-App EQ Profiles",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "Automatically switches EQ profile when Spotify, YouTube, BGMI, or bound apps play or open.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(checkedTrackColor = tokens.accentSecondary)
                )
            }

            if (!hasUsageStatsPermission) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF141005),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Grant Usage Access for instant foreground app switching (e.g. YouTube & BGMI).",
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentAmber,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Button(
                            onClick = onOpenUsageAccessSettings,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentAmber, contentColor = Color.Black)
                        ) {
                            Text("Grant", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (bindings.isNotEmpty()) {
                Text(
                    text = "BOUND APPS (${bindings.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted,
                    fontWeight = FontWeight.Bold
                )
                bindings.forEach { rule ->
                    val presetTitle = allPresets.firstOrNull { it.id == rule.presetId }?.name ?: rule.presetId
                    val isLive = activeOverride?.packageName == rule.packageName
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = tokens.elevatedSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (isLive) AccentEmerald else tokens.borderSubtle)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isLive) "${rule.appName} • ACTIVE NOW" else rule.appName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (isLive) AccentEmerald else tokens.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "$presetTitle (${rule.packageName})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                            IconButton(onClick = { onDeleteAppProfile(rule.packageName) }) {
                                Icon(AppIcons.DeleteOutline, contentDescription = "Remove app rule", tint = AccentCoralRed)
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Search installed apps (Spotify, YouTube, BGMI...)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filteredApps, key = { it.packageName }) { appItem ->
                    val isSel = selectedApp?.packageName == appItem.packageName
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedApp = appItem },
                        color = if (isSel) tokens.elevatedSurface else tokens.cardSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (isSel) tokens.accentSecondary else tokens.borderSubtle)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = appItem.appName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (isSel) tokens.accentSecondary else tokens.textPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = appItem.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textMuted
                                )
                            }
                            if (appItem.isPopularMediaOrGame) {
                                Text(
                                    text = "MEDIA/GAME",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.accentPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            selectedApp?.let { chosen ->
                Text(
                    text = "Assign Preset for ${chosen.appName}:",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.accentPrimary,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    allPresets.take(12).forEach { preset ->
                        FilterChip(
                            selected = selectedPresetId == preset.id,
                            onClick = { selectedPresetId = preset.id },
                            label = {
                                Text(
                                    text = preset.name.substringBefore(" ("),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        onSaveAppProfile(chosen.packageName, chosen.appName, selectedPresetId)
                        selectedApp = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, tokens.accentSecondary)
                ) {
                    Icon(AppIcons.Apps, contentDescription = null, tint = tokens.accentSecondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Per-App EQ Rule", color = tokens.accentSecondary, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
