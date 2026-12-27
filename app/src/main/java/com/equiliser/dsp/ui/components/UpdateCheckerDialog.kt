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
import com.equiliser.dsp.update.ReleaseUpdateInfo
import com.equiliser.dsp.update.UpdateCheckUiState

@Composable
fun UpdateCheckerDialog(
    updateState: UpdateCheckUiState,
    verificationResult: ApkVerificationResult?,
    onCheckAgain: () -> Unit,
    onOpenReleasePage: (String) -> Unit,
    onPickApkToVerify: () -> Unit,
    onCopiedSha256: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val context = LocalContext.current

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

                if (updateState is UpdateCheckUiState.UpToDate || updateState is UpdateCheckUiState.UpdateAvailable) {
                    OutlinedButton(
                        onClick = onPickApkToVerify,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("btn_verify_apk_sha256"),
                        border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Shield,
                            contentDescription = null,
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.btn_verify_apk_sha256),
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Text(
                    text = "Play-compliant flow: downloads open in your browser on github.com with no background self-install permissions.",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )
            }
        },
        confirmButton = {
            val releaseUrl = when (updateState) {
                is UpdateCheckUiState.UpdateAvailable -> {
                    updateState.info.apkAsset?.downloadUrl ?: updateState.info.releasePageUrl
                }
                is UpdateCheckUiState.UpToDate -> updateState.info.releasePageUrl
                else -> null
            }
            if (releaseUrl != null) {
                Button(
                    onClick = { onOpenReleasePage(releaseUrl) },
                    modifier = Modifier.testTag("btn_open_verified_release"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accentPrimary,
                        contentColor = if (tokens.isLight) Color.White else Color.Black
                    )
                ) {
                    Text(
                        text = if (updateState is UpdateCheckUiState.UpdateAvailable) {
                            stringResource(R.string.btn_download_verified_release)
                        } else {
                            stringResource(R.string.btn_view_release_notes)
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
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
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (updateState is UpdateCheckUiState.UpToDate || updateState is UpdateCheckUiState.UpdateAvailable) {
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
                    text = info.releaseNotes.take(320),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
            }
            val sha = info.apkAsset?.sha256
            if (!sha.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Official APK SHA-256 (${info.apkAsset.name}):",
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
