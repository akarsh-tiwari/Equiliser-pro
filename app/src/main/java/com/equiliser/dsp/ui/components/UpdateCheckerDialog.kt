package com.equiliser.dsp.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.BuildConfig
import com.equiliser.dsp.R
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.update.ApkVerificationResult
import com.equiliser.dsp.update.InAppUpdateDownloadState
import com.equiliser.dsp.update.ReleaseUpdateInfo
import com.equiliser.dsp.update.UpdateCheckUiState
import java.util.Locale

@Composable
fun UpdateCheckerDialog(
    updateState: UpdateCheckUiState,
    downloadState: InAppUpdateDownloadState = InAppUpdateDownloadState.Idle,
    verificationResult: ApkVerificationResult?,
    onCheckAgain: () -> Unit,
    onStartDownload: (ReleaseUpdateInfo) -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onInstallReadyUpdate: () -> Unit = {},
    onOpenUnknownSourcesSettings: () -> Unit = {},
    onOpenReleasePage: (String) -> Unit,
    onPickApkToVerify: () -> Unit,
    onCopiedSha256: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val context = LocalContext.current
    val isDownloading = downloadState is InAppUpdateDownloadState.Downloading ||
        downloadState is InAppUpdateDownloadState.Verifying

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("update_checker_dialog"),
        containerColor = tokens.cardSurface,
        titleContentColor = tokens.textPrimary,
        textContentColor = tokens.textSecondary,
        icon = {
            Icon(
                imageVector = AppIcons.Shield,
                contentDescription = null,
                tint = tokens.accentPrimary
            )
        },
        title = {
            Text(
                text = stringResource(R.string.title_update_checker),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Installed: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.textSecondary
                )

                when (updateState) {
                    is UpdateCheckUiState.Idle, is UpdateCheckUiState.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = tokens.accentPrimary
                            )
                            Text(
                                text = stringResource(R.string.status_checking_updates),
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.textPrimary
                            )
                        }
                    }

                    is UpdateCheckUiState.Error -> {
                        Surface(
                            color = tokens.elevatedSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, AccentCoralRed.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Update Check Unavailable",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AccentCoralRed,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = updateState.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }

                    is UpdateCheckUiState.UpToDate -> {
                        ReleaseDetailsCard(
                            info = updateState.info,
                            isNewer = false,
                            onCopySha = { sha ->
                                copyShaToClipboard(context, sha)
                                onCopiedSha256()
                            }
                        )
                    }

                    is UpdateCheckUiState.UpdateAvailable -> {
                        ReleaseDetailsCard(
                            info = updateState.info,
                            isNewer = true,
                            onCopySha = { sha ->
                                copyShaToClipboard(context, sha)
                                onCopiedSha256()
                            }
                        )
                    }
                }

                when (downloadState) {
                    is InAppUpdateDownloadState.Idle -> Unit

                    is InAppUpdateDownloadState.Downloading -> {
                        val mbDone = downloadState.bytesDownloaded / (1024f * 1024f)
                        val progressLabel = if (downloadState.totalBytes > 0L) {
                            val mbTotal = downloadState.totalBytes / (1024f * 1024f)
                            String.format(
                                Locale.US,
                                "%.1f / %.1f MB (%d%%)",
                                mbDone,
                                mbTotal,
                                downloadState.percent.coerceIn(0, 100)
                            )
                        } else {
                            String.format(Locale.US, "%.1f MB downloaded…", mbDone)
                        }
                        Surface(
                            color = tokens.elevatedSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.status_downloading_update, downloadState.version),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.accentPrimary
                                )
                                if (downloadState.totalBytes > 0L) {
                                    LinearProgressIndicator(
                                        progress = { (downloadState.percent.coerceIn(0, 100)) / 100f },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = tokens.accentPrimary
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth(),
                                        color = tokens.accentPrimary
                                    )
                                }
                                Text(
                                    text = progressLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }

                    is InAppUpdateDownloadState.Verifying -> {
                        Surface(
                            color = tokens.elevatedSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = AccentAmber
                                )
                                Text(
                                    text = stringResource(R.string.status_verifying_update),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textPrimary
                                )
                            }
                        }
                    }

                    is InAppUpdateDownloadState.ReadyToInstall -> {
                        Surface(
                            color = tokens.elevatedSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.65f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.status_update_ready, downloadState.info.latestVersion),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = AccentEmerald
                                )
                                Text(
                                    text = "SHA-256 & signing certificate verified.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                                Text(
                                    text = downloadState.sha256,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = tokens.textMuted
                                )
                            }
                        }
                    }

                    is InAppUpdateDownloadState.PermissionRequired -> {
                        Surface(
                            color = tokens.elevatedSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.65f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.title_allow_unknown_sources),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = AccentAmber
                                )
                                Text(
                                    text = stringResource(R.string.desc_allow_unknown_sources),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }

                    is InAppUpdateDownloadState.Error -> {
                        Surface(
                            color = tokens.elevatedSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, AccentCoralRed.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Download / Verification Failed",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = AccentCoralRed
                                )
                                Text(
                                    text = downloadState.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }
                }

                verificationResult?.let { result ->
                    val statusColor = when {
                        result.matched -> AccentEmerald
                        result.expectedSha256 == null -> AccentAmber
                        else -> AccentCoralRed
                    }
                    Surface(
                        color = tokens.elevatedSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("update_sha256_result_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (result.matched) "APK SHA-256 VERIFIED" else "APK VERIFICATION RESULT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusColor
                            )
                            Text(
                                text = result.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "File SHA-256: ${result.computedSha256}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = tokens.textMuted
                            )
                        }
                    }
                }

                val currentReleaseInfo = when (updateState) {
                    is UpdateCheckUiState.UpToDate -> updateState.info
                    is UpdateCheckUiState.UpdateAvailable -> updateState.info
                    else -> null
                }
                if (currentReleaseInfo != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onOpenReleasePage(currentReleaseInfo.releasePageUrl) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("btn_open_verified_release"),
                            border = BorderStroke(1.dp, tokens.textMuted.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.btn_view_release_notes),
                                color = tokens.textSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        if (!isDownloading) {
                            OutlinedButton(
                                onClick = onPickApkToVerify,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("btn_verify_apk_sha256"),
                                border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.btn_verify_apk_sha256),
                                    color = tokens.accentPrimary,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }

                Text(
                    text = "Direct verified update: downloads over HTTPS from akarsh-tiwari/Equiliser-pro, verifies SHA-256 & signing certificate, then opens Android's installer.",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )
            }
        },
        confirmButton = {
            when {
                downloadState is InAppUpdateDownloadState.Downloading -> {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        modifier = Modifier.testTag("btn_cancel_update_download"),
                        border = BorderStroke(1.dp, AccentCoralRed.copy(alpha = 0.6f))
                    ) {
                        Text(stringResource(R.string.btn_cancel), color = AccentCoralRed, fontWeight = FontWeight.Bold)
                    }
                }
                downloadState is InAppUpdateDownloadState.ReadyToInstall -> {
                    Button(
                        onClick = onInstallReadyUpdate,
                        modifier = Modifier.testTag("btn_install_ready_update"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentEmerald,
                            contentColor = Color.Black
                        )
                    ) {
                        Text(stringResource(R.string.btn_install_now), fontWeight = FontWeight.Bold)
                    }
                }
                downloadState is InAppUpdateDownloadState.PermissionRequired -> {
                    Button(
                        onClick = onOpenUnknownSourcesSettings,
                        modifier = Modifier.testTag("btn_allow_unknown_sources"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentAmber,
                            contentColor = Color.Black
                        )
                    ) {
                        Text(stringResource(R.string.btn_allow_unknown_sources), fontWeight = FontWeight.Bold)
                    }
                }
                updateState is UpdateCheckUiState.UpdateAvailable &&
                    updateState.info.apkAsset != null -> {
                    Button(
                        onClick = { onStartDownload(updateState.info) },
                        modifier = Modifier.testTag("btn_download_and_install_update"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accentPrimary,
                            contentColor = if (tokens.isLight) Color.White else Color.Black
                        )
                    ) {
                        Text(stringResource(R.string.btn_download_and_install), fontWeight = FontWeight.Bold)
                    }
                }
                updateState is UpdateCheckUiState.UpdateAvailable -> {
                    Button(
                        onClick = { onOpenReleasePage(updateState.info.releasePageUrl) },
                        modifier = Modifier.testTag("btn_open_release_fallback"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accentPrimary,
                            contentColor = if (tokens.isLight) Color.White else Color.Black
                        )
                    ) {
                        Text(stringResource(R.string.btn_download_verified_release), fontWeight = FontWeight.Bold)
                    }
                }
                else -> {
                    Button(
                        onClick = onCheckAgain,
                        modifier = Modifier.testTag("btn_retry_update_check"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accentPrimary,
                            contentColor = if (tokens.isLight) Color.White else Color.Black
                        )
                    ) {
                        Text(stringResource(R.string.btn_check_again), fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!isDownloading && (updateState is UpdateCheckUiState.UpToDate || updateState is UpdateCheckUiState.UpdateAvailable)) {
                    TextButton(
                        onClick = onCheckAgain,
                        modifier = Modifier.testTag("btn_recheck_updates")
                    ) {
                        Text(stringResource(R.string.btn_refresh), color = tokens.accentPrimary)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("btn_close_update_dialog")
                ) {
                    Text(stringResource(R.string.btn_close), color = tokens.textSecondary)
                }
            }
        }
    )
}

@Composable
private fun ReleaseDetailsCard(
    info: ReleaseUpdateInfo,
    isNewer: Boolean,
    onCopySha: (String) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val badgeColor = if (isNewer) AccentAmber else AccentEmerald

    Surface(
        color = tokens.elevatedSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = if (isNewer) {
                    "NEW RELEASE AVAILABLE • v${info.latestVersion}"
                } else {
                    "UP TO DATE • v${info.latestVersion}"
                },
                style = MaterialTheme.typography.labelMedium,
                color = badgeColor,
                fontWeight = FontWeight.Bold
            )
            if (info.releaseNotes.isNotBlank()) {
                Text(
                    text = info.releaseNotes.take(360),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
            }
            val sha = info.apkAsset?.sha256
            if (!sha.isNullOrBlank()) {
                val sizeMb = if (info.apkAsset.sizeBytes > 0L) {
                    String.format(Locale.US, " • %.1f MB", info.apkAsset.sizeBytes / (1024f * 1024f))
                } else ""
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Official APK SHA-256 (${info.apkAsset.name}$sizeMb):",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = sha,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = tokens.textMuted
                )
                TextButton(
                    onClick = { onCopySha(sha) },
                    modifier = Modifier.testTag("btn_copy_release_sha256")
                ) {
                    Text("Copy SHA-256 Checksum", color = tokens.accentPrimary)
                }
            }
        }
    }
}

private fun copyShaToClipboard(context: Context, sha256: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Equiliser Pro APK SHA-256", sha256))
}
