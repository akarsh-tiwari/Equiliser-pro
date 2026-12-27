package com.equiliser.dsp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.BuildConfig
import com.equiliser.dsp.R
import com.equiliser.dsp.security.IntegrityReport
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens

@Composable
fun RecordAudioRationaleDialog(
    onDismiss: () -> Unit,
    onConfirmAllow: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("record_audio_rationale_dialog"),
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        icon = {
            Icon(
                imageVector = AppIcons.Mic,
                contentDescription = null,
                tint = tokens.accentPrimary
            )
        },
        title = {
            Text(
                text = "Live Audio FFT & Opt-In Calibration",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "Equiliser Pro requests optional audio access strictly for live FFT visualizers, opt-in acoustic room/headphone calibration, and RAM-only ambient noise compensation.\n\n" +
                    "• Processed strictly in volatile RAM — zero voice or audio recordings saved to disk\n" +
                    "• Zero audio samples ever transmitted over any network\n" +
                    "• Strictly optional: if skipped, full 64-bit EQ & DSP continue normally with synthetic beat-reactive fallback visuals."
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmAllow,
                modifier = Modifier.testTag("btn_allow_record_audio"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Allow Audio Analysis", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("btn_skip_record_audio")
            ) {
                Text("Use Reactive Fallback", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
fun OverlayPermissionRationaleDialog(
    featureTitle: String = "Outside-App Edge Lighting & Mini Pill",
    featureDescription: String = "Granting optional 'Display over other apps' allows Equiliser Pro to render non-touch-blocking 4-sided glow borders or a quick-toggle Floating Mini EQ Pill above Spotify, YouTube, or games.",
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("overlay_permission_rationale_dialog"),
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        icon = {
            Icon(
                imageVector = AppIcons.AutoAwesome,
                contentDescription = null,
                tint = tokens.accentPrimary
            )
        },
        title = {
            Text(
                text = featureTitle,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "$featureDescription\n\n" +
                    "• Strictly optional — automatically detaches when audio pauses (0.0% idle battery)\n" +
                    "• Non-intrusive and never reads or intercepts sensitive fields\n" +
                    "• Graceful degradation: if declined, In-App Edge Glow and all core EQ/DSP features continue working normally."
            )
        },
        confirmButton = {
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("btn_open_overlay_settings"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Open Overlay Settings", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("btn_decline_overlay_permission")
            ) {
                Text("Keep In-App Only", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
fun UsageStatsRationaleDialog(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("usage_stats_rationale_dialog"),
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        icon = {
            Icon(
                imageVector = AppIcons.Equalizer,
                contentDescription = null,
                tint = tokens.accentPrimary
            )
        },
        title = {
            Text(
                text = "Optional Usage Access for Per-App EQ",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "Granting optional Android Usage Access (`PACKAGE_USAGE_STATS`) lets Equiliser Pro detect which media or gaming app is in the foreground so your chosen EQ preset switches automatically.\n\n" +
                    "• Checked strictly locally on-device — zero usage history is stored or sent off-device\n" +
                    "• Strictly optional: if declined, Equiliser Pro gracefully degrades to manual preset selection and standard media-session EQ."
            )
        },
        confirmButton = {
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("btn_open_usage_access_settings"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Open Usage Access", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("btn_decline_usage_access")
            ) {
                Text("Keep Manual Switching", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
fun BatteryOptimizationRationaleDialog(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("battery_optimization_rationale_dialog"),
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        icon = {
            Icon(
                imageVector = AppIcons.Shield,
                contentDescription = null,
                tint = AccentEmerald
            )
        },
        title = {
            Text(
                text = "Optional Unrestricted Background DSP",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "Some Android OEMs aggressively stop background audio services during Doze sleep. Granting optional battery optimization exemption helps keep your system-wide EQ uninterrupted during long background playback.\n\n" +
                    "• Ultra-Low Battery Idle Suspend still drops DSP overhead to 0.0% when audio pauses\n" +
                    "• Strictly optional: if declined, Equiliser Pro gracefully degrades to Android's standard mediaPlayback foreground service."
            )
        },
        confirmButton = {
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("btn_open_battery_settings"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Allow Unrestricted", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("btn_decline_battery_exemption")
            ) {
                Text("Use Standard Service", color = tokens.textSecondary)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyAndSecuritySheet(
    integrityReport: IntegrityReport,
    callClarityEnabled: Boolean,
    isCallActive: Boolean,
    onToggleCallClarity: (Boolean) -> Unit,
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
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = AppIcons.Shield,
                        contentDescription = null,
                        tint = AccentEmerald,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Privacy, Call DSP & Security Shield",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Equiliser Pro " + stringResource(
                                R.string.label_version_format,
                                BuildConfig.VERSION_NAME,
                                BuildConfig.VERSION_CODE
                            ) + " • AES-256-GCM",
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentEmerald
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(AppIcons.Close, contentDescription = "Close Privacy Sheet", tint = tokens.textSecondary)
                }
            }

            // Runtime Integrity Status Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (!integrityReport.isCompromised) AccentEmerald.copy(alpha = 0.5f) else Color(0xFFFF5252)
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (!integrityReport.isCompromised) {
                            "RUNTIME INTEGRITY VERIFIED"
                        } else {
                            "ENVIRONMENT TAMPER ALERT"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (!integrityReport.isCompromised) AccentEmerald else Color(0xFFFF5252),
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Signature: ${if (integrityReport.validSignature) "Valid Release Cert" else "Check Failed"} • " +
                            "Package: ${if (integrityReport.packageIntact) "Verified" else "Mismatch"} • " +
                            "Hooks: ${if (integrityReport.hookDetected) "Detected" else "Clean"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = "Config Vault: Hardware-backed AES-256-GCM (AndroidKeyStore) • Source: ${integrityReport.installerSource ?: "Direct / Local"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                }
            }

            // Call Clarity Quick Control + Disclosure
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = tokens.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = if (isCallActive) {
                                "Call Clarity & Voice Boost (ACTIVE IN CALL)"
                            } else {
                                "Call Clarity & Voice Boost Mode"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Switches live during cellular/VoIP calls (<150 Hz cut + 1–4 kHz vocal clarity) with zero call recording",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted
                        )
                    }
                    Switch(
                        checked = callClarityEnabled,
                        onCheckedChange = onToggleCallClarity,
                        colors = SwitchDefaults.colors(checkedTrackColor = tokens.accentSecondary)
                    )
                }
            }

            // Built-in Privacy Policy Disclosure Summary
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
                        text = "GOOGLE PLAY DATA SAFETY & PRIVACY SUMMARY",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "• Zero Telemetry or Ad SDKs: 100% offline-first DSP engine. Optional HTTPS network features (Community Presets, encrypted AES-256-GCM Cloud Sync, LAN Studio, GitHub Releases Update Checker) run strictly on explicit user action.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = "• Opt-In Mic Calibration & RAM-Only Ambient Noise: `RECORD_AUDIO` reads transient FFT/RMS energy strictly in volatile RAM — zero voice recordings saved to disk or uploaded.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = "• Strictly Optional Special Permissions: Overlay (`SYSTEM_ALERT_WINDOW`), Usage Access (`PACKAGE_USAGE_STATS`), and Battery Exemption are optional with pre-request explanations and graceful degradation when declined.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = "• Encryption at Rest: All custom EQ curves, profiles, and optional sync tokens are encrypted with AndroidKeyStore AES-256-GCM.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
