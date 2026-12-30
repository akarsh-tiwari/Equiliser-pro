package com.equiliser.dsp.ecosystem

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.PersistedDspConfig
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Wire protocol & RFC 6455 WebSocket codec for Zero-Cloud LAN Studio Remote
 * and Local Wi-Fi Backup/Restore across Android, macOS, Windows, and Safari.
 * 100% pure JVM (zero Android framework dependency inside codec) for unit tests.
 */
object LanStudioProtocol {

    const val MDNS_SERVICE_TYPE = "_equiliserpro._tcp."
    const val DEFAULT_PORT = 41920
    const val PROTOCOL_VERSION = 2
    private const val WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    private const val MAX_FRAME_PAYLOAD_BYTES = 2 * 1024 * 1024 // 2 MB cap against OOM

    private val gson = Gson()
    private val secureRandom = SecureRandom()

    enum class MessageType {
        @SerializedName("HELLO") HELLO,
        @SerializedName("AUTH") AUTH,
        @SerializedName("AUTH_OK") AUTH_OK,
        @SerializedName("AUTH_ERROR") AUTH_ERROR,
        @SerializedName("STATE_SNAPSHOT") STATE_SNAPSHOT,
        @SerializedName("SET_BAND") SET_BAND,
        @SerializedName("SET_PRESET") SET_PRESET,
        @SerializedName("SET_BASS") SET_BASS,
        @SerializedName("SET_PREAMP") SET_PREAMP,
        @SerializedName("SET_DSP_ENABLED") SET_DSP_ENABLED,
        @SerializedName("SET_VOLUME_BOOST") SET_VOLUME_BOOST,
        @SerializedName("SPECTRUM_FRAME") SPECTRUM_FRAME,
        @SerializedName("BACKUP_REQUEST") BACKUP_REQUEST,
        @SerializedName("BACKUP_PAYLOAD") BACKUP_PAYLOAD,
        @SerializedName("RESTORE_BACKUP") RESTORE_BACKUP,
        @SerializedName("ACK") ACK,
        @SerializedName("PING") PING,
        @SerializedName("PONG") PONG
    }

    data class LanMessage(
        @SerializedName("v") val version: Int = PROTOCOL_VERSION,
        @SerializedName("type") val type: MessageType,
        @SerializedName("seq") val seq: Long = System.currentTimeMillis(),
        @SerializedName("deviceName") val deviceName: String? = null,
        @SerializedName("platform") val platform: String? = null,
        @SerializedName("nonce") val nonce: String? = null,
        @SerializedName("authProof") val authProof: String? = null,
        @SerializedName("bandIndex") val bandIndex: Int? = null,
        @SerializedName("gainDb") val gainDb: Float? = null,
        @SerializedName("presetId") val presetId: String? = null,
        @SerializedName("percent") val percent: Float? = null,
        @SerializedName("preampDb") val preampDb: Float? = null,
        @SerializedName("boostDb") val boostDb: Float? = null,
        @SerializedName("enabled") val enabled: Boolean? = null,
        @SerializedName("bandsDb") val bandsDb: List<Float>? = null,
        @SerializedName("spectrum") val spectrum: List<Float>? = null,
        @SerializedName("backupJson") val backupJson: String? = null,
        @SerializedName("error") val error: String? = null
    )

    fun generatePairingPin(): String {
        val code = secureRandom.nextInt(900_000) + 100_000
        return code.toString()
    }

    fun generateNonce(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun computeAuthProof(pin: String, nonce: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(pin.trim().toByteArray(StandardCharsets.UTF_8), "HmacSHA256")
        mac.init(keySpec)
        val digest = mac.doFinal("equiliser-lan-v2:$nonce".toByteArray(StandardCharsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun verifyAuthProof(pin: String, nonce: String, suppliedProof: String?): Boolean {
        if (suppliedProof.isNullOrBlank() || pin.isBlank() || nonce.isBlank()) return false
        val expected = computeAuthProof(pin, nonce)
        return MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.UTF_8),
            suppliedProof.toByteArray(StandardCharsets.UTF_8)
        )
    }

    fun encodeMessage(message: LanMessage): String = gson.toJson(message)

    fun decodeMessage(rawJson: String): Result<LanMessage> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.startsWith("{") && trimmed.endsWith("}")) { "Invalid LAN JSON envelope" }
        val msg = gson.fromJson(trimmed, LanMessage::class.java)
            ?: throw IllegalArgumentException("Empty LAN message")
        @Suppress("SENSELESS_COMPARISON")
        require(msg.type != null) { "Missing LAN message type" }
        msg.copy(
            bandIndex = msg.bandIndex?.coerceIn(0, 9),
            gainDb = msg.gainDb?.takeIf { it.isFinite() }?.coerceIn(DspConstants.MIN_BAND_GAIN_DB, DspConstants.MAX_BAND_GAIN_DB),
            percent = msg.percent?.takeIf { it.isFinite() }?.coerceIn(0f, 100f),
            preampDb = msg.preampDb?.takeIf { it.isFinite() }?.coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
            boostDb = msg.boostDb?.takeIf { it.isFinite() }?.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB)
        )
    }

    fun computeWebSocketAcceptKey(secWebSocketKey: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val digest = sha1.digest((secWebSocketKey.trim() + WS_MAGIC_GUID).toByteArray(StandardCharsets.US_ASCII))
        return Base64.getEncoder().encodeToString(digest)
    }

    /**
     * Encodes an RFC 6455 WebSocket frame (opcode 0x1 = Text, 0x8 = Close, 0x9 = Ping, 0xA = Pong).
     */
    fun encodeWebSocketFrame(payload: ByteArray, opcode: Int = 0x1, maskClient: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream(payload.size + 14)
        out.write(0x80 or (opcode and 0x0F))
        val maskBit = if (maskClient) 0x80 else 0x00
        val len = payload.size
        when {
            len <= 125 -> out.write(maskBit or len)
            len <= 65535 -> {
                out.write(maskBit or 126)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(maskBit or 127)
                val len64 = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    out.write(((len64 ushr shift) and 0xFF).toInt())
                }
            }
        }
        if (maskClient) {
            val maskKey = ByteArray(4)
            secureRandom.nextBytes(maskKey)
            out.write(maskKey)
            for (i in payload.indices) {
                out.write((payload[i].toInt() xor maskKey[i % 4].toInt()) and 0xFF)
            }
        } else {
            out.write(payload)
        }
        return out.toByteArray()
    }

    data class WebSocketFrame(val opcode: Int, val payload: ByteArray) {
        fun text(): String = String(payload, StandardCharsets.UTF_8)
    }

    /**
     * Decodes a single RFC 6455 WebSocket frame from an InputStream.
     */
    fun readWebSocketFrame(input: InputStream): WebSocketFrame {
        val b0 = input.read()
        if (b0 < 0) throw EOFException("WebSocket stream closed")
        val b1 = input.read()
        if (b1 < 0) throw EOFException("Truncated WebSocket header")

        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var payloadLen = (b1 and 0x7F).toLong()
        if (payloadLen == 126L) {
            val hi = input.read()
            val lo = input.read()
            if (hi < 0 || lo < 0) throw EOFException("Truncated 16-bit WS length")
            payloadLen = ((hi shl 8) or lo).toLong()
        } else if (payloadLen == 127L) {
            var acc = 0L
            for (i in 0 until 8) {
                val b = input.read()
                if (b < 0) throw EOFException("Truncated 64-bit WS length")
                acc = (acc shl 8) or (b.toLong() and 0xFF)
            }
            payloadLen = acc
        }
        if (payloadLen < 0 || payloadLen > MAX_FRAME_PAYLOAD_BYTES) {
            throw IllegalArgumentException("WebSocket payload exceeds safety cap: $payloadLen")
        }
        val maskKey = if (masked) readExact(input, 4) else null
        val data = readExact(input, payloadLen.toInt())
        if (maskKey != null) {
            for (i in data.indices) {
                data[i] = (data[i].toInt() xor maskKey[i % 4].toInt()).toByte()
            }
        }
        return WebSocketFrame(opcode = opcode, payload = data)
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(buf, offset, count - offset)
            if (n < 0) throw EOFException("Unexpected EOF reading WebSocket payload")
            offset += n
        }
        return buf
    }

    /**
     * Validates that an IP address belongs to RFC1918 private LAN or loopback
     * so LAN Remote never accidentally connects to external public hosts.
     */
    fun isLocalLanAddress(host: String): Boolean {
        val cleaned = host.trim()
        if (cleaned.isEmpty()) return false
        return runCatching {
            val addr = InetAddress.getByName(cleaned)
            addr.isSiteLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress
        }.getOrDefault(false)
    }

    fun resolveLocalIpv4Address(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            interfaces
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress ?: "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }
}

data class DiscoveredLanPeer(
    val serviceName: String,
    val host: String,
    val port: Int,
    val platform: String = "Desktop / Mobile"
)

data class LanStudioUiState(
    val serverRunning: Boolean = false,
    val serverHost: String = "127.0.0.1",
    val serverPort: Int = LanStudioProtocol.DEFAULT_PORT,
    val pairingPin: String = "",
    val connectedClientsCount: Int = 0,
    val isDiscoveringPeers: Boolean = false,
    val discoveredPeers: List<DiscoveredLanPeer> = emptyList(),
    val connectedRemoteHost: String? = null,
    val remoteConnected: Boolean = false,
    val lastStatusMessage: String = "Zero-Cloud LAN Remote idle"
)

interface LanStudioCommandDelegate {
    fun currentSnapshot(): PersistedDspConfig
    fun exportFullBackupJson(): String
    suspend fun onRemoteSetBand(index: Int, gainDb: Float)
    suspend fun onRemoteSetPreset(presetId: String)
    suspend fun onRemoteSetBass(percent: Float)
    suspend fun onRemoteSetPreamp(preampDb: Float)
    suspend fun onRemoteSetDspEnabled(enabled: Boolean)
    suspend fun onRemoteSetVolumeBoost(boostDb: Float)
    suspend fun onRemoteRestoreBackup(backupJson: String)
}

/**
 * Android NsdManager (mDNS `_equiliserpro._tcp.`) + RFC 6455 WebSocket LAN Studio
 * Server & Remote Control Client for live macOS/Windows/Android sync & Wi-Fi backup/restore.
 */
class LanStudioRemoteController(
    context: Context,
    private val delegate: LanStudioCommandDelegate
) {
    companion object {
        private const val TAG = "LanStudioRemote"
        const val MAX_AUTH_FAILURES_PER_WINDOW = 5
        const val AUTH_RATE_LIMIT_WINDOW_MS = 60_000L
        private const val CLIENT_SO_TIMEOUT_MS = 15_000
        private const val KEEPALIVE_MAX_MISSED_PONGS = 2
    }

    internal data class AuthFailureWindow(
        var count: Int = 0,
        var windowStartMs: Long = 0L
    )

    private val authFailuresByIp = ConcurrentHashMap<String, AuthFailureWindow>()

    private fun isIpRateLimited(ip: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val entry = authFailuresByIp[ip] ?: return false
        synchronized(entry) {
            if (nowMs - entry.windowStartMs > AUTH_RATE_LIMIT_WINDOW_MS) {
                entry.count = 0
                entry.windowStartMs = nowMs
                return false
            }
            return entry.count >= MAX_AUTH_FAILURES_PER_WINDOW
        }
    }

    private fun recordAuthFailure(ip: String, nowMs: Long = System.currentTimeMillis()) {
        val entry = authFailuresByIp.computeIfAbsent(ip) { AuthFailureWindow(0, nowMs) }
        synchronized(entry) {
            if (nowMs - entry.windowStartMs > AUTH_RATE_LIMIT_WINDOW_MS) {
                entry.count = 1
                entry.windowStartMs = nowMs
            } else {
                entry.count += 1
            }
        }
    }

    private fun clearAuthFailures(ip: String) {
        authFailuresByIp.remove(ip)
    }

    private val appContext = context.applicationContext
    private val nsdManager = runCatching {
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }.getOrNull()

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )

    private val _state = MutableStateFlow(
        LanStudioUiState(
            serverHost = LanStudioProtocol.resolveLocalIpv4Address(),
            pairingPin = LanStudioProtocol.generatePairingPin()
        )
    )
    val state: StateFlow<LanStudioUiState> = _state.asStateFlow()

    private val serverActive = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val activeClientSockets = CopyOnWriteArrayList<Socket>()
    private val activeClientOutputs = CopyOnWriteArrayList<OutputStream>()
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    // Outbound remote-control socket to a macOS/Windows Equiliser Pro host
    @Volatile
    private var remoteSocket: Socket? = null
    @Volatile
    private var remoteOut: OutputStream? = null

    fun startServer(port: Int = LanStudioProtocol.DEFAULT_PORT) {
        if (!serverActive.compareAndSet(false, true)) return
        val pin = _state.value.pairingPin.ifBlank { LanStudioProtocol.generatePairingPin() }
        val localIp = LanStudioProtocol.resolveLocalIpv4Address()

        scope.launch {
            runCatching {
                val ss = ServerSocket(port)
                serverSocket = ss
                val actualPort = ss.localPort
                _state.value = _state.value.copy(
                    serverRunning = true,
                    serverHost = localIp,
                    serverPort = actualPort,
                    pairingPin = pin,
                    lastStatusMessage = "LAN WebSocket listening on ws://$localIp:$actualPort (PIN $pin)"
                )
                registerMdnsService(actualPort)

                while (serverActive.get() && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    scope.launch { handleClientSocket(client, pin) }
                }
            }.onFailure { err ->
                serverActive.set(false)
                _state.value = _state.value.copy(
                    serverRunning = false,
                    lastStatusMessage = "LAN server error: ${err.message}"
                )
            }
        }
    }

    fun stopServer() {
        serverActive.set(false)
        unregisterMdnsService()
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeClientSockets.forEach { sock -> runCatching { sock.close() } }
        activeClientSockets.clear()
        activeClientOutputs.clear()
        _state.value = _state.value.copy(
            serverRunning = false,
            connectedClientsCount = 0,
            lastStatusMessage = "LAN Server stopped"
        )
    }

    fun startPeerDiscovery() {
        val mgr = nsdManager ?: return
        stopPeerDiscovery()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _state.value = _state.value.copy(isDiscoveringPeers = true, lastStatusMessage = "Scanning local Wi-Fi (mDNS)...")
            }
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains("equiliserpro", ignoreCase = true)) {
                    @Suppress("DEPRECATION")
                    runCatching {
                        mgr.resolveService(service, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val host = serviceInfo.host?.hostAddress ?: return
                                if (!LanStudioProtocol.isLocalLanAddress(host)) return
                                val peer = DiscoveredLanPeer(
                                    serviceName = serviceInfo.serviceName,
                                    host = host,
                                    port = serviceInfo.port
                                )
                                val current = _state.value.discoveredPeers.filterNot { it.host == host && it.port == peer.port }
                                _state.value = _state.value.copy(
                                    discoveredPeers = current + peer,
                                    lastStatusMessage = "Found ${peer.serviceName} at $host:${peer.port}"
                                )
                            }
                        })
                    }
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                val filtered = _state.value.discoveredPeers.filterNot { it.serviceName == service.serviceName }
                _state.value = _state.value.copy(discoveredPeers = filtered)
            }
            override fun onDiscoveryStopped(serviceType: String) {
                _state.value = _state.value.copy(isDiscoveringPeers = false)
            }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _state.value = _state.value.copy(isDiscoveringPeers = false)
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                _state.value = _state.value.copy(isDiscoveringPeers = false)
            }
        }
        discoveryListener = listener
        runCatching {
            mgr.discoverServices(LanStudioProtocol.MDNS_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stopPeerDiscovery() {
        val l = discoveryListener ?: return
        discoveryListener = null
        runCatching { nsdManager?.stopServiceDiscovery(l) }
        _state.value = _state.value.copy(isDiscoveringPeers = false)
    }

    fun connectToRemotePeer(host: String, port: Int, pin: String) {
        if (!LanStudioProtocol.isLocalLanAddress(host)) {
            _state.value = _state.value.copy(lastStatusMessage = "Blocked non-LAN host '$host' for local security")
            return
        }
        disconnectRemotePeer()
        scope.launch {
            var socket: Socket? = null
            try {
                val created = Socket(host, port).apply { soTimeout = CLIENT_SO_TIMEOUT_MS }
                socket = created
                val out = created.getOutputStream()
                val input = created.getInputStream()
                val wsKey = Base64.getEncoder().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) })
                val handshake = buildString {
                    append("GET /equiliser-lan HTTP/1.1\r\n")
                    append("Host: $host:$port\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Key: $wsKey\r\n")
                    append("Sec-WebSocket-Version: 13\r\n\r\n")
                }
                out.write(handshake.toByteArray(StandardCharsets.US_ASCII))
                out.flush()

                val headers = readHttpHeaders(input)
                val expectedAccept = LanStudioProtocol.computeWebSocketAcceptKey(wsKey)
                require(headers.contains("101") && headers.contains(expectedAccept)) {
                    "WebSocket upgrade handshake rejected by $host:$port"
                }

                remoteSocket = created
                remoteOut = out

                // Expect HELLO nonce from server then answer with HMAC AUTH
                val helloFrame = LanStudioProtocol.readWebSocketFrame(input)
                val helloMsg = LanStudioProtocol.decodeMessage(helloFrame.text()).getOrThrow()
                val nonce = helloMsg.nonce.orEmpty()
                val authMsg = LanStudioProtocol.LanMessage(
                    type = LanStudioProtocol.MessageType.AUTH,
                    deviceName = android.os.Build.MODEL,
                    platform = "android",
                    nonce = nonce,
                    authProof = LanStudioProtocol.computeAuthProof(pin, nonce)
                )
                sendFrame(out, authMsg, mask = true)

                val authReply = LanStudioProtocol.decodeMessage(
                    LanStudioProtocol.readWebSocketFrame(input).text()
                ).getOrThrow()
                require(authReply.type == LanStudioProtocol.MessageType.AUTH_OK) {
                    authReply.error ?: "Pairing PIN rejected"
                }

                _state.value = _state.value.copy(
                    connectedRemoteHost = "$host:$port",
                    remoteConnected = true,
                    lastStatusMessage = "Connected to LAN Studio $host:$port"
                )

                var missedPongs = 0
                // Receive loop for remote state / backup payloads + ping/pong keepalive timeout
                while (!created.isClosed) {
                    val frame = try {
                        LanStudioProtocol.readWebSocketFrame(input)
                    } catch (_: SocketTimeoutException) {
                        missedPongs += 1
                        if (missedPongs > KEEPALIVE_MAX_MISSED_PONGS) {
                            throw SocketTimeoutException("Keepalive ping/pong timed out")
                        }
                        synchronized(out) {
                            out.write(LanStudioProtocol.encodeWebSocketFrame(ByteArray(0), opcode = 0x9, maskClient = true))
                            out.flush()
                        }
                        continue
                    }
                    missedPongs = 0
                    if (frame.opcode == 0x8) break
                    if (frame.opcode == 0xA) continue
                    if (frame.opcode == 0x9) {
                        synchronized(out) {
                            out.write(LanStudioProtocol.encodeWebSocketFrame(frame.payload, opcode = 0xA, maskClient = true))
                            out.flush()
                        }
                        continue
                    }
                    if (frame.opcode == 0x1) {
                        val msg = LanStudioProtocol.decodeMessage(frame.text()).getOrNull() ?: continue
                        when (msg.type) {
                            LanStudioProtocol.MessageType.BACKUP_PAYLOAD -> {
                                if (!msg.backupJson.isNullOrBlank()) {
                                    delegate.onRemoteRestoreBackup(msg.backupJson)
                                    _state.value = _state.value.copy(lastStatusMessage = "Restored Wi-Fi backup from $host")
                                }
                            }
                            LanStudioProtocol.MessageType.PING -> {
                                sendFrame(out, LanStudioProtocol.LanMessage(type = LanStudioProtocol.MessageType.PONG), mask = true)
                            }
                            else -> Unit
                        }
                    }
                }
                _state.value = _state.value.copy(
                    remoteConnected = false,
                    connectedRemoteHost = null,
                    lastStatusMessage = "LAN Remote disconnected"
                )
            } catch (err: Throwable) {
                _state.value = _state.value.copy(
                    remoteConnected = false,
                    connectedRemoteHost = null,
                    lastStatusMessage = "LAN Remote disconnected: ${err.message}"
                )
            } finally {
                if (remoteSocket === socket) {
                    remoteSocket = null
                    remoteOut = null
                }
                runCatching { socket?.close() }
            }
        }
    }

    fun disconnectRemotePeer() {
        runCatching { remoteSocket?.close() }
        remoteSocket = null
        remoteOut = null
        _state.value = _state.value.copy(remoteConnected = false, connectedRemoteHost = null)
    }

    fun sendRemoteCommand(message: LanStudioProtocol.LanMessage) {
        val out = remoteOut ?: return
        scope.launch {
            runCatching {
                sendFrame(out, message, mask = true)
            }.onFailure {
                disconnectRemotePeer()
            }
        }
    }

    fun pushWifiBackupToRemote() {
        val backup = delegate.exportFullBackupJson()
        sendRemoteCommand(
            LanStudioProtocol.LanMessage(
                type = LanStudioProtocol.MessageType.RESTORE_BACKUP,
                backupJson = backup
            )
        )
        _state.value = _state.value.copy(lastStatusMessage = "Pushed local Wi-Fi backup to connected peer")
    }

    fun requestWifiBackupFromRemote() {
        sendRemoteCommand(LanStudioProtocol.LanMessage(type = LanStudioProtocol.MessageType.BACKUP_REQUEST))
    }

    fun broadcastSpectrumFrame(bins: FloatArray) {
        if (activeClientOutputs.isEmpty()) return
        val msg = LanStudioProtocol.LanMessage(
            type = LanStudioProtocol.MessageType.SPECTRUM_FRAME,
            spectrum = bins.take(16).map { it.coerceIn(0f, 1f) }
        )
        val encoded = LanStudioProtocol.encodeWebSocketFrame(
            LanStudioProtocol.encodeMessage(msg).toByteArray(StandardCharsets.UTF_8),
            opcode = 0x1,
            maskClient = false
        )
        for (out in activeClientOutputs) {
            runCatching {
                synchronized(out) {
                    out.write(encoded)
                    out.flush()
                }
            }.onFailure { activeClientOutputs.remove(out) }
        }
    }

    private suspend fun handleClientSocket(socket: Socket, pin: String) {
        val remoteIp = socket.inetAddress?.hostAddress ?: "unknown"
        if (!LanStudioProtocol.isLocalLanAddress(remoteIp)) {
            runCatching { socket.close() }
            return
        }
        activeClientSockets.add(socket)
        var out: OutputStream? = null
        try {
            socket.soTimeout = CLIENT_SO_TIMEOUT_MS
            val input = socket.getInputStream()
            val clientOut = socket.getOutputStream()
            out = clientOut
            val req = readHttpHeaders(input)
            val wsKey = Regex("""Sec-WebSocket-Key:\s*([^\r\n]+)""", RegexOption.IGNORE_CASE)
                .find(req)?.groupValues?.getOrNull(1)?.trim()
                ?: return
            val accept = LanStudioProtocol.computeWebSocketAcceptKey(wsKey)
            val resp = "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n"
            clientOut.write(resp.toByteArray(StandardCharsets.US_ASCII))
            clientOut.flush()

            if (isIpRateLimited(remoteIp)) {
                sendFrame(
                    clientOut,
                    LanStudioProtocol.LanMessage(
                        type = LanStudioProtocol.MessageType.AUTH_ERROR,
                        error = "Too many invalid PIN attempts. Try again in 60s."
                    ),
                    mask = false
                )
                return
            }

            val nonce = LanStudioProtocol.generateNonce()
            sendFrame(
                clientOut,
                LanStudioProtocol.LanMessage(
                    type = LanStudioProtocol.MessageType.HELLO,
                    deviceName = android.os.Build.MODEL,
                    platform = "android",
                    nonce = nonce
                ),
                mask = false
            )

            val authFrame = LanStudioProtocol.readWebSocketFrame(input)
            val authMsg = LanStudioProtocol.decodeMessage(authFrame.text()).getOrNull()
            if (authMsg == null ||
                authMsg.type != LanStudioProtocol.MessageType.AUTH ||
                !LanStudioProtocol.verifyAuthProof(pin, nonce, authMsg.authProof)
            ) {
                recordAuthFailure(remoteIp)
                sendFrame(
                    clientOut,
                    LanStudioProtocol.LanMessage(type = LanStudioProtocol.MessageType.AUTH_ERROR, error = "Invalid pairing PIN"),
                    mask = false
                )
                runCatching {
                    synchronized(clientOut) {
                        clientOut.write(LanStudioProtocol.encodeWebSocketFrame(ByteArray(0), opcode = 0x8, maskClient = false))
                        clientOut.flush()
                    }
                }
                return
            }
            clearAuthFailures(remoteIp)

            activeClientOutputs.add(clientOut)
            _state.value = _state.value.copy(connectedClientsCount = activeClientOutputs.size)
            val snap = delegate.currentSnapshot()
            sendFrame(
                clientOut,
                LanStudioProtocol.LanMessage(
                    type = LanStudioProtocol.MessageType.AUTH_OK,
                    presetId = snap.activePresetId,
                    enabled = snap.dspEnabled,
                    percent = snap.bassBoostPercent,
                    preampDb = snap.preampDb,
                    boostDb = snap.volumeBoostDb,
                    bandsDb = snap.bands.map { it.gainDb }
                ),
                mask = false
            )

            var missedPongs = 0
            while (serverActive.get() && !socket.isClosed) {
                val frame = try {
                    LanStudioProtocol.readWebSocketFrame(input)
                } catch (_: SocketTimeoutException) {
                    missedPongs += 1
                    if (missedPongs > KEEPALIVE_MAX_MISSED_PONGS) {
                        break
                    }
                    synchronized(clientOut) {
                        clientOut.write(LanStudioProtocol.encodeWebSocketFrame(ByteArray(0), opcode = 0x9, maskClient = false))
                        clientOut.flush()
                    }
                    continue
                }
                missedPongs = 0
                if (frame.opcode == 0x8) break
                if (frame.opcode == 0xA) continue
                if (frame.opcode == 0x9) {
                    synchronized(clientOut) {
                        clientOut.write(LanStudioProtocol.encodeWebSocketFrame(frame.payload, opcode = 0xA, maskClient = false))
                        clientOut.flush()
                    }
                    continue
                }
                if (frame.opcode != 0x1) continue
                val msg = LanStudioProtocol.decodeMessage(frame.text()).getOrNull() ?: continue
                dispatchClientMessage(msg, clientOut)
            }
        } catch (t: Throwable) {
            Log.d(TAG, "LAN client closed: ${t.message}")
        } finally {
            out?.let { activeClientOutputs.remove(it) }
            activeClientSockets.remove(socket)
            _state.value = _state.value.copy(connectedClientsCount = activeClientOutputs.size)
            runCatching { socket.close() }
        }
    }

    private suspend fun dispatchClientMessage(msg: LanStudioProtocol.LanMessage, out: OutputStream) {
        when (msg.type) {
            LanStudioProtocol.MessageType.SET_BAND -> {
                val idx = msg.bandIndex ?: return
                val gain = msg.gainDb ?: return
                delegate.onRemoteSetBand(idx, gain)
            }
            LanStudioProtocol.MessageType.SET_PRESET -> {
                val pid = msg.presetId?.takeIf { it.isNotBlank() } ?: return
                delegate.onRemoteSetPreset(pid)
            }
            LanStudioProtocol.MessageType.SET_BASS -> {
                val pct = msg.percent ?: return
                delegate.onRemoteSetBass(pct)
            }
            LanStudioProtocol.MessageType.SET_PREAMP -> {
                val db = msg.preampDb ?: return
                delegate.onRemoteSetPreamp(db)
            }
            LanStudioProtocol.MessageType.SET_DSP_ENABLED -> {
                val en = msg.enabled ?: return
                delegate.onRemoteSetDspEnabled(en)
            }
            LanStudioProtocol.MessageType.SET_VOLUME_BOOST -> {
                val db = msg.boostDb ?: return
                delegate.onRemoteSetVolumeBoost(db)
            }
            LanStudioProtocol.MessageType.BACKUP_REQUEST -> {
                val backup = delegate.exportFullBackupJson()
                sendFrame(
                    out,
                    LanStudioProtocol.LanMessage(
                        type = LanStudioProtocol.MessageType.BACKUP_PAYLOAD,
                        backupJson = backup
                    ),
                    mask = false
                )
            }
            LanStudioProtocol.MessageType.RESTORE_BACKUP -> {
                val raw = msg.backupJson?.takeIf { it.isNotBlank() } ?: return
                delegate.onRemoteRestoreBackup(raw)
                sendFrame(out, LanStudioProtocol.LanMessage(type = LanStudioProtocol.MessageType.ACK), mask = false)
            }
            LanStudioProtocol.MessageType.PING -> {
                sendFrame(out, LanStudioProtocol.LanMessage(type = LanStudioProtocol.MessageType.PONG), mask = false)
            }
            else -> Unit
        }
    }

    private fun sendFrame(out: OutputStream, message: LanStudioProtocol.LanMessage, mask: Boolean) {
        val bytes = LanStudioProtocol.encodeMessage(message).toByteArray(StandardCharsets.UTF_8)
        val frame = LanStudioProtocol.encodeWebSocketFrame(bytes, opcode = 0x1, maskClient = mask)
        synchronized(out) {
            out.write(frame)
            out.flush()
        }
    }

    private fun readHttpHeaders(input: InputStream): String {
        val baos = ByteArrayOutputStream()
        var state = 0
        while (baos.size() < 8192) {
            val b = input.read()
            if (b < 0) break
            baos.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return baos.toString("ISO-8859-1")
                else -> 0
            }
        }
        return baos.toString("ISO-8859-1")
    }

    private fun registerMdnsService(port: Int) {
        val mgr = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "EquiliserPro-${android.os.Build.MODEL.replace(" ", "")}"
            serviceType = LanStudioProtocol.MDNS_SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(nsdServiceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching { mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun unregisterMdnsService() {
        val l = registrationListener ?: return
        registrationListener = null
        runCatching { nsdManager?.unregisterService(l) }
    }

    fun release() {
        stopPeerDiscovery()
        disconnectRemotePeer()
        stopServer()
    }
}
