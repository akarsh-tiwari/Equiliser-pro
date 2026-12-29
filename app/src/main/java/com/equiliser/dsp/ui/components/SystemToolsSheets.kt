package com.equiliser.dsp.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.BuildConfig
import com.equiliser.dsp.R
import com.equiliser.dsp.model.AppBackgroundTheme
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SystemToolsMenuSheet(
    uiSoundsEnabled: Boolean,
    onToggleUiSounds: (Boolean) -> Unit,
    onOpenUpdateChecker: () -> Unit,
    onOpenTaskerShortcuts: () -> Unit,
    onOpenPrivacyCenter: () -> Unit,
    onOpenCrashLogs: () -> Unit,
    onOpenBackgroundThemes: () -> Unit,
    onOpenSpotlightGuide: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.system_tools_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = "Equiliser Pro v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )

            Spacer(modifier = Modifier.height(4.dp))

            SystemToolRow(
                icon = AppIcons.Refresh,
                title = stringResource(R.string.tool_update_checker, BuildConfig.VERSION_NAME),
                subtitle = stringResource(R.string.tool_update_checker_sub),
                testTag = "tool_update_checker_btn",
                onClick = {
                    onDismiss()
                    onOpenUpdateChecker()
                }
            )
            SystemToolRow(
                icon = AppIcons.Bolt,
                title = stringResource(R.string.tool_tasker_shortcuts),
                subtitle = stringResource(R.string.tool_tasker_shortcuts_sub),
                testTag = "tool_tasker_shortcuts_btn",
                onClick = {
                    onDismiss()
                    onOpenTaskerShortcuts()
                }
            )
            SystemToolRow(
                icon = AppIcons.Shield,
                title = stringResource(R.string.tool_permissions_privacy),
                subtitle = stringResource(R.string.tool_permissions_privacy_sub),
                testTag = "tool_privacy_center_btn",
                onClick = {
                    onDismiss()
                    onOpenPrivacyCenter()
                }
            )
            SystemToolRow(
                icon = AppIcons.WarningAmber,
                title = stringResource(R.string.tool_crash_logs),
                subtitle = stringResource(R.string.tool_crash_logs_sub),
                testTag = "tool_crash_logs_btn",
                onClick = {
                    onDismiss()
                    onOpenCrashLogs()
                }
            )
            SystemToolRow(
                icon = AppIcons.Palette,
                title = stringResource(R.string.tool_background_themes),
                subtitle = stringResource(R.string.tool_background_themes_sub),
                testTag = "tool_background_themes_btn",
                onClick = {
                    onDismiss()
                    onOpenBackgroundThemes()
                }
            )

            HorizontalDivider(color = tokens.borderSubtle)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                ) {
                    Icon(
                        imageVector = if (uiSoundsEnabled) AppIcons.VolumeUp else AppIcons.VolumeOff,
                        contentDescription = stringResource(R.string.tool_ui_sounds),
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.tool_ui_sounds),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = stringResource(R.string.tool_ui_sounds_sub),
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                }
                Switch(
                    checked = uiSoundsEnabled,
                    onCheckedChange = onToggleUiSounds,
                    modifier = Modifier.testTag("tool_ui_sounds_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                        checkedTrackColor = tokens.accentPrimary,
                        uncheckedThumbColor = tokens.textSecondary,
                        uncheckedTrackColor = tokens.elevatedSurface
                    )
                )
            }

            SystemToolRow(
                icon = AppIcons.AutoAwesome,
                title = stringResource(R.string.tool_spotlight_guide),
                subtitle = stringResource(R.string.tool_spotlight_guide_sub),
                testTag = "tool_spotlight_guide_btn",
                onClick = {
                    onDismiss()
                    onOpenSpotlightGuide()
                }
            )
        }
    }
}

@Composable
private fun SystemToolRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clickable(onClick = onClick)
            .testTag(testTag),
        color = tokens.elevatedSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = tokens.accentPrimary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.textPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
            }
        }
    }
}

@Composable
fun TaskerAndShortcutsDialog(
    context: Context,
    externalAutomationEnabled: Boolean,
    onToggleExternalAutomation: (Boolean) -> Unit,
    onCopiedNotice: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val sampleToggleUri = "eqpro://action?cmd=toggle_dsp"
    val samplePresetUri = "eqpro://action?cmd=apply_preset&preset_id=harman_over_ear_2018"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        title = { Text(stringResource(R.string.tool_tasker_shortcuts)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "External Broadcast Triggers",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Allow Tasker, MacroDroid, and Samsung Routines",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    Switch(
                        checked = externalAutomationEnabled,
                        onCheckedChange = onToggleExternalAutomation,
                        modifier = Modifier.testTag("tasker_automation_switch")
                    )
                }

                Text(
                    text = "Deep-link examples:",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accentPrimary
                )
                Surface(
                    color = tokens.elevatedSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Text(
                        text = "$sampleToggleUri\n$samplePresetUri",
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = tokens.textPrimary
                    )
                }
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Equiliser Pro Deep Link", sampleToggleUri))
                        onCopiedNotice("Copied Tasker deep-link URI")
                    },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Copy Toggle URI")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_close))
            }
        }
    )
}

@Composable
fun CrashLogsDialog(
    context: Context,
    logText: String,
    onClearLogs: () -> Unit,
    onCopiedNotice: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        title = { Text(stringResource(R.string.tool_crash_logs)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    color = tokens.elevatedSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 300.dp)
                ) {
                    Text(
                        text = logText,
                        modifier = Modifier
                            .padding(10.dp)
                            .verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = tokens.textPrimary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Equiliser Pro Crash Log", logText))
                            onCopiedNotice("Crash log copied")
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text("Copy")
                    }
                    OutlinedButton(
                        onClick = {
                            onClearLogs()
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text("Clear")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_close))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackgroundThemesSheet(
    activeTheme: AppBackgroundTheme,
    customBgPrimaryArgb: Long,
    customBgSecondaryArgb: Long,
    customBgSolidOnly: Boolean,
    customAccentArgb: Long,
    onSelectTheme: (AppBackgroundTheme) -> Unit,
    onCustomBgPrimaryChange: (Long) -> Unit,
    onCustomBgSecondaryChange: (Long) -> Unit,
    onCustomBgSolidOnlyChange: (Boolean) -> Unit,
    onCustomAccentChange: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.tool_background_themes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            BackgroundThemeCard(
                activeTheme = activeTheme,
                customBgPrimaryArgb = customBgPrimaryArgb,
                customBgSecondaryArgb = customBgSecondaryArgb,
                customBgSolidOnly = customBgSolidOnly,
                customAccentArgb = customAccentArgb,
                onSelectTheme = onSelectTheme,
                onCustomBgPrimaryChange = onCustomBgPrimaryChange,
                onCustomBgSecondaryChange = onCustomBgSecondaryChange,
                onCustomBgSolidOnlyChange = onCustomBgSolidOnlyChange,
                onCustomAccentChange = onCustomAccentChange
            )
        }
    }
}
