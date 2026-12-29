package com.equiliser.dsp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.ecosystem.CloudSyncBackendType
import com.equiliser.dsp.ecosystem.CloudSyncUiState
import com.equiliser.dsp.ecosystem.EncryptedCloudCrypto
import com.equiliser.dsp.ecosystem.LanStudioProtocol
import com.equiliser.dsp.ecosystem.LanStudioUiState
import com.equiliser.dsp.ecosystem.QrMatrixGenerator
import com.equiliser.dsp.ecosystem.SilentWatchPartyState
import com.equiliser.dsp.ecosystem.WatchPartyRole
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens

/**
 * Pure-Compose ISO/IEC 18004 QR Code Matrix Renderer with 4-module white quiet zone.
 */
@Composable
fun QrCodeMatrixCanvas(
    payload: String,
    modifier: Modifier = Modifier
) {
    val matrix = remember(payload) {
        runCatching { QrMatrixGenerator.encode(payload) }.getOrNull()
    }
    Box(
        modifier = modifier
            .background(Color.White, RoundedCornerShape(12.dp))
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        if (matrix == null) {
            Text(
                text = "QR payload too large",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Black
            )
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .testTag("qr_code_matrix_canvas")
            ) {
                val quiet = 2
                val totalModules = matrix.size + quiet * 2
                val modulePx = size.minDimension / totalModules.toFloat()
                drawRect(color = Color.White, size = size)
                for (y in 0 until matrix.size) {
                    for (x in 0 until matrix.size) {
                        if (matrix.get(x, y)) {
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset((x + quiet) * modulePx, (y + quiet) * modulePx),
                                size = Size(modulePx + 0.5f, modulePx + 0.5f)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * PART 6 — Cross-Platform Ecosystem & Sync Sheet:
 * 1. Zero-Cloud LAN Studio Remote (mDNS + RFC 6455 WebSocket + HMAC PIN + Wi-Fi Backup/Restore)
 * 2. Dual-Device "Silent Watch Party" Local Wi-Fi UDP Audio Share (independent local AutoEq/Audiogram)
 * 3. Encrypted Cross-Platform Cloud Sync (AES-256-GCM + GitHub Gist / Google Drive / Custom HTTPS)
 * 4. Live Community Hub Backend Sync & Offline Action Queue Flush
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EcosystemSyncSheet(
    lanState: LanStudioUiState,
    watchPartyState: SilentWatchPartyState,
    cloudSyncState: CloudSyncUiState,
    communityBackendUrl: String,
    communityPendingCount: Int,
    onStartLanServer: () -> Unit,
    onStopLanServer: () -> Unit,
    onStartLanDiscovery: () -> Unit,
    onStopLanDiscovery: () -> Unit,
    onConnectLanPeer: (host: String, port: Int, pin: String) -> Unit,
    onDisconnectLanPeer: () -> Unit,
    onPushWifiBackup: () -> Unit,
    onPullWifiBackup: () -> Unit,
    onStartWatchPartyHost: (peerIp: String) -> Unit,
    onStartWatchPartySystemCapture: (peerIp: String) -> Unit = onStartWatchPartyHost,
    onJoinWatchPartyGuest: () -> Unit,
    onStopWatchParty: () -> Unit,
    onSelectCloudBackend: (CloudSyncBackendType) -> Unit,
    onSaveCloudCredentials: (token: String?, customUrl: String?) -> Unit,
    onClearCloudCredentials: () -> Unit,
    onPushCloudBackup: (passphrase: String) -> Unit,
    onPullCloudBackup: (passphrase: String) -> Unit,
    onConfigureCommunityBackend: (url: String, token: String?) -> Unit,
    onFlushCommunityQueue: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var peerHostInput by remember { mutableStateOf("192.168.1.100") }
    var peerPortInput by remember { mutableStateOf(LanStudioProtocol.DEFAULT_PORT.toString()) }
    var peerPinInput by remember { mutableStateOf("") }
    var watchPartyPeerIp by remember { mutableStateOf("192.168.1.101") }

    var cloudTokenInput by remember { mutableStateOf("") }
    var cloudCustomUrlInput by remember(cloudSyncState.customEndpointUrl) {
        mutableStateOf(cloudSyncState.customEndpointUrl)
    }
    var cloudPassphraseInput by remember { mutableStateOf("") }

    var communityUrlInput by remember(communityBackendUrl) { mutableStateOf(communityBackendUrl) }
    var communityTokenInput by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardSurface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp)
                .testTag("part6_ecosystem_sync_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                Text(
                    text = "CROSS-PLATFORM ECOSYSTEM & SYNC",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accentPrimary
                )
                Text(
                    text = "LAN Studio Remote • Watch Party • Encrypted Cloud",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
            }

            // 1. Zero-Cloud LAN Studio Remote & Local Wi-Fi Backup/Restore
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(
                    1.dp,
                    if (lanState.serverRunning || lanState.remoteConnected) AccentEmerald else tokens.borderSubtle
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Zero-Cloud LAN Studio Remote (mDNS / WebSocket)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = lanState.lastStatusMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (lanState.serverRunning || lanState.remoteConnected) AccentEmerald else tokens.textMuted
                    )
                    if (lanState.serverRunning) {
                        Text(
                            text = "Host: ws://${lanState.serverHost}:${lanState.serverPort} • PIN: ${lanState.pairingPin} • Clients: ${lanState.connectedClientsCount}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.accentPrimary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { if (lanState.serverRunning) onStopLanServer() else onStartLanServer() },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lan_server_toggle_btn")
                        ) {
                            Text(if (lanState.serverRunning) "Stop LAN Server" else "Start LAN Server")
                        }
                        OutlinedButton(
                            onClick = { if (lanState.isDiscoveringPeers) onStopLanDiscovery() else onStartLanDiscovery() },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lan_discover_peers_btn")
                        ) {
                            Text(if (lanState.isDiscoveringPeers) "Stop Scan" else "Scan Wi-Fi Peers")
                        }
                    }

                    if (lanState.discoveredPeers.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            lanState.discoveredPeers.forEach { peer ->
                                FilterChip(
                                    selected = peerHostInput == peer.host,
                                    onClick = {
                                        peerHostInput = peer.host
                                        peerPortInput = peer.port.toString()
                                    },
                                    label = { Text("${peer.serviceName} (${peer.host})") },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = peerHostInput,
                            onValueChange = { peerHostInput = it },
                            label = { Text("Mac / Win LAN IP") },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                        OutlinedTextField(
                            value = peerPortInput,
                            onValueChange = { peerPortInput = it },
                            label = { Text("Port") },
                            singleLine = true,
                            modifier = Modifier.weight(0.8f)
                        )
                        OutlinedTextField(
                            value = peerPinInput,
                            onValueChange = { peerPinInput = it },
                            label = { Text("PIN") },
                            singleLine = true,
                            modifier = Modifier.weight(0.9f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (lanState.remoteConnected) {
                                    onDisconnectLanPeer()
                                } else {
                                    onConnectLanPeer(
                                        peerHostInput,
                                        peerPortInput.toIntOrNull() ?: LanStudioProtocol.DEFAULT_PORT,
                                        peerPinInput
                                    )
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lan_connect_peer_btn")
                        ) {
                            Text(if (lanState.remoteConnected) "Disconnect Peer" else "Connect LAN Remote")
                        }
                    }

                    if (lanState.remoteConnected) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPushWifiBackup,
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Push Wi-Fi Backup")
                            }
                            OutlinedButton(
                                onClick = onPullWifiBackup,
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Restore via Wi-Fi")
                            }
                        }
                    }
                }
            }

            // 2. Dual-Device "Silent Watch Party" Audio Share
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(
                    1.dp,
                    if (watchPartyState.role != WatchPartyRole.IDLE) tokens.accentSecondary else tokens.borderSubtle
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Dual-Device Silent Watch Party (Wi-Fi UDP)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = watchPartyState.statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = String.format(
                            java.util.Locale.US,
                            "This device IP: %s • Source: %s • RTT %.1f ms • Offset %+.1f ms",
                            watchPartyState.hostAddress,
                            watchPartyState.sourceMode.displayLabel,
                            watchPartyState.estimatedRttMs,
                            watchPartyState.clockOffsetMs
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentSecondary
                    )

                    OutlinedTextField(
                        value = watchPartyPeerIp,
                        onValueChange = { watchPartyPeerIp = it },
                        label = { Text("Guest Device LAN IP (Host mode)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onStartWatchPartySystemCapture(watchPartyPeerIp) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("watch_party_host_system_btn")
                        ) {
                            Text("Host System Audio")
                        }
                        OutlinedButton(
                            onClick = { onStartWatchPartyHost(watchPartyPeerIp) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("watch_party_host_btn")
                        ) {
                            Text("Test Tone (220 Hz)")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onJoinWatchPartyGuest,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("watch_party_guest_btn")
                        ) {
                            Text("Join Guest")
                        }
                        if (watchPartyState.role != WatchPartyRole.IDLE) {
                            TextButton(
                                onClick = onStopWatchParty,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Stop")
                            }
                        }
                    }
                }
            }

            // 3. Encrypted Cross-Platform Cloud Sync (AES-256-GCM)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Encrypted Cross-Platform Cloud Sync (AES-256-GCM)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = cloudSyncState.statusMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CloudSyncBackendType.entries.forEach { backend ->
                            FilterChip(
                                selected = cloudSyncState.backendType == backend,
                                onClick = { onSelectCloudBackend(backend) },
                                label = { Text(backend.label) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }

                    if (cloudSyncState.backendType == CloudSyncBackendType.CUSTOM_HTTPS) {
                        OutlinedTextField(
                            value = cloudCustomUrlInput,
                            onValueChange = { cloudCustomUrlInput = it },
                            label = { Text("HTTPS Sync Endpoint URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    OutlinedTextField(
                        value = cloudTokenInput,
                        onValueChange = { cloudTokenInput = it },
                        label = {
                            Text(
                                if (cloudSyncState.hasTokenConfigured) {
                                    "Provider Token (Stored in AndroidKeyStore — enter to replace)"
                                } else {
                                    "GitHub Gist PAT / Drive OAuth / Bearer Token"
                                }
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onSaveCloudCredentials(
                                    cloudTokenInput.takeIf { it.isNotBlank() },
                                    cloudCustomUrlInput
                                )
                                cloudTokenInput = ""
                            },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Save Token")
                        }
                        if (cloudSyncState.hasTokenConfigured) {
                            TextButton(
                                onClick = onClearCloudCredentials,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Clear")
                            }
                        }
                    }

                    OutlinedTextField(
                        value = cloudPassphraseInput,
                        onValueChange = { cloudPassphraseInput = it },
                        label = { Text("Zero-Knowledge E2E Encryption Passphrase (>= ${EncryptedCloudCrypto.MIN_PASSPHRASE_LEN} chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onPushCloudBackup(cloudPassphraseInput) },
                            enabled = !cloudSyncState.isSyncing && cloudPassphraseInput.length >= EncryptedCloudCrypto.MIN_PASSPHRASE_LEN,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("cloud_push_backup_btn")
                        ) {
                            Text("Encrypt & Push")
                        }
                        OutlinedButton(
                            onClick = { onPullCloudBackup(cloudPassphraseInput) },
                            enabled = !cloudSyncState.isSyncing && cloudPassphraseInput.length >= EncryptedCloudCrypto.MIN_PASSPHRASE_LEN,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("cloud_pull_backup_btn")
                        ) {
                            Text("Pull & Decrypt")
                        }
                    }

                    HorizontalDivider(color = tokens.borderSubtle, modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = "Live Community Hub Backend Sync (Pending Queue: $communityPendingCount)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accentPrimary
                    )
                    OutlinedTextField(
                        value = communityUrlInput,
                        onValueChange = { communityUrlInput = it },
                        label = { Text("Live Community Hub HTTPS API URL (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = communityTokenInput,
                        onValueChange = { communityTokenInput = it },
                        label = { Text("Community API Bearer Token (optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onConfigureCommunityBackend(
                                    communityUrlInput.trim(),
                                    communityTokenInput.takeIf { it.isNotBlank() }
                                )
                                communityTokenInput = ""
                            },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Save Hub API")
                        }
                        Button(
                            onClick = onFlushCommunityQueue,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Sync Queue ($communityPendingCount)")
                        }
                    }
                }
            }
        }
    }
}
