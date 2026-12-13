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
                text = "Live Audio FFT Visualization",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "Equiliser Pro requests Android's audio visualizer session access purely to read real-time frequency energy (FFT magnitudes) for music visualizers and reactive 4-sided screen-edge glow.\n\n" +
                    "• Zero microphone voice recording\n" +
                    "• Zero audio files saved to storage\n" +
                    "• Zero network transmission (no INTERNET permission)\n\n" +
                    "If you skip this, Equiliser Pro still runs full DSP EQ and uses an estimated beat-reactive pulse."
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmAllow,
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Allow FFT Analysis", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Use Reactive Fallback", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
fun OverlayPermissionRationaleDialog(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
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
                text = "Outside-App Edge Lighting Overlay",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "Granting 'Display over other apps' allows Equiliser Pro to render non-touch-blocking 4-sided glow borders while using Spotify, YouTube, or other music apps.\n\n" +
                    "• Automatically detaches the instant audio pauses (0.0% idle battery)\n" +
                    "• Touch-transparent (never intercepts taps or sensitive fields)\n" +
                    "• Keep OFF if you only want In-App Edge Glow with zero Android overlay notice."
            )
        },
        confirmButton = {
            Button(
                onClick = onOpenSettings,
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Open Overlay Settings", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Keep In-App Only", color = tokens.textSecondary)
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
                        text = "• Zero Data Collection: 100% offline DSP engine with zero ad SDKs and zero telemetry. Network access is used strictly to refresh optional public Community Presets JSON.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = "• Audio Effect Engine: EQ & MBC run exclusively in real-time hardware audio sessions (`DynamicsProcessing` / `AudioEffect`).",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = "• Visualizer Access: `RECORD_AUDIO` reads transient FFT bins only and never records, encodes, or stores audio.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = "• Encryption at Rest: All custom EQ curves and settings are encrypted with AndroidKeyStore AES-256-GCM.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
