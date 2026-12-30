package com.equiliser.dsp.ecosystem

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Binary packet codec & NTP-style low-jitter synchronization primitives for
 * Dual-Device "Silent Watch Party" Audio Share over local Wi-Fi.
 * Host streams clean dry stereo PCM (real Android 10+ MediaProjection playback capture
 * or explicit opt-in 220 Hz calibration test tone); each connected device applies its own
 * AutoEq + Audiogram + 10-band EQ profile independently on its local output session.
 */
object WatchPartyProtocol {

    const val MAGIC: Int = 0x45515750 // "EQWP"
    const val HEADER_BYTES: Int = 28
    const val CLOCK_PING_BYTES: Int = 24
    const val CLOCK_PONG_BYTES: Int = 40
    const val DEFAULT_UDP_PORT: Int = 41928
    const val PACKET_TYPE_AUDIO: Byte = 1
    const val PACKET_TYPE_CLOCK_PING: Byte = 2
    const val PACKET_TYPE_CLOCK_PONG: Byte = 3

    data class AudioPacket(
        val sequence: Int,
        val sampleRate: Int,
        val channels: Int,
        val ptsUs: Long,
        val pcm16: ShortArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AudioPacket) return false
            return sequence == other.sequence &&
                sampleRate == other.sampleRate &&
                channels == other.channels &&
                ptsUs == other.ptsUs &&
                pcm16.contentEquals(other.pcm16)
        }

        override fun hashCode(): Int {
            var res = sequence
            res = 31 * res + sampleRate
            res = 31 * res + channels
            res = 31 * res + ptsUs.hashCode()
            res = 31 * res + pcm16.contentHashCode()
            return res
        }
    }

    data class ClockPingPacket(
        val sequence: Int,
        val t1Us: Long
    )

    data class ClockPongPacket(
        val sequence: Int,
        val t1Us: Long,
        val t2Us: Long,
        val t3Us: Long
    )

    fun inspectPacketType(raw: ByteArray, length: Int = raw.size): Byte? {
        if (length < 5) return null
        val magic = ByteBuffer.wrap(raw, 0, 4).order(ByteOrder.BIG_ENDIAN).int
        if (magic != MAGIC) return null
        return raw[4]
    }

    fun encodeAudioPacket(packet: AudioPacket): ByteArray {
        val payloadBytes = packet.pcm16.size * 2
        val buf = ByteBuffer.allocate(HEADER_BYTES + payloadBytes).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(MAGIC)
        buf.put(PACKET_TYPE_AUDIO)
        buf.put(packet.channels.coerceIn(1, 2).toByte())
        buf.putShort(packet.pcm16.size.toShort())
        buf.putInt(packet.sequence)
        buf.putInt(packet.sampleRate)
        buf.putLong(packet.ptsUs)
        val crcPos = buf.position()
        buf.putInt(0) // placeholder for CRC32
        for (sample in packet.pcm16) {
            buf.putShort(sample)
        }
        val array = buf.array()
        val crc = CRC32().apply {
            update(array, 0, crcPos)
            update(array, HEADER_BYTES, payloadBytes)
        }.value.toInt()
        buf.putInt(crcPos, crc)
        return array
    }

    fun decodeAudioPacket(raw: ByteArray, length: Int = raw.size): Result<AudioPacket> = runCatching {
        require(length >= HEADER_BYTES) { "Packet too short ($length bytes)" }
        val buf = ByteBuffer.wrap(raw, 0, length).order(ByteOrder.BIG_ENDIAN)
        val magic = buf.int
        require(magic == MAGIC) { "Invalid Watch Party magic header" }
        val type = buf.get()
        require(type == PACKET_TYPE_AUDIO) { "Expected audio packet type" }
        val channels = buf.get().toInt().coerceIn(1, 2)
        val sampleCount = buf.short.toInt() and 0xFFFF
        val seq = buf.int
        val sampleRate = buf.int
        val ptsUs = buf.long
        val expectedCrc = buf.int
        val payloadBytes = sampleCount * 2
        require(HEADER_BYTES + payloadBytes <= length) { "Truncated Watch Party PCM payload" }

        val computedCrc = CRC32().apply {
            update(raw, 0, HEADER_BYTES - 4)
            update(raw, HEADER_BYTES, payloadBytes)
        }.value.toInt()
        require(computedCrc == expectedCrc) { "Watch Party CRC-32 integrity mismatch" }

        val pcm = ShortArray(sampleCount) { buf.short }
        AudioPacket(
            sequence = seq,
            sampleRate = sampleRate,
            channels = channels,
            ptsUs = ptsUs,
            pcm16 = pcm
        )
    }

    fun encodeClockPing(ping: ClockPingPacket): ByteArray {
        val buf = ByteBuffer.allocate(CLOCK_PING_BYTES).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(MAGIC)
        buf.put(PACKET_TYPE_CLOCK_PING)
        buf.put(0)
        buf.putShort(0)
        buf.putInt(ping.sequence)
        buf.putLong(ping.t1Us)
        val array = buf.array()
        val crc = CRC32().apply { update(array, 0, CLOCK_PING_BYTES - 4) }.value.toInt()
        buf.putInt(crc)
        return array
    }

    fun decodeClockPing(raw: ByteArray, length: Int = raw.size): Result<ClockPingPacket> = runCatching {
        require(length >= CLOCK_PING_BYTES) { "CLOCK_PING packet too short ($length bytes)" }
        val buf = ByteBuffer.wrap(raw, 0, length).order(ByteOrder.BIG_ENDIAN)
        require(buf.int == MAGIC) { "Invalid Watch Party magic header" }
        require(buf.get() == PACKET_TYPE_CLOCK_PING) { "Expected CLOCK_PING packet type" }
        buf.get()
        buf.short
        val seq = buf.int
        val t1Us = buf.long
        val expectedCrc = buf.int
        val computedCrc = CRC32().apply { update(raw, 0, CLOCK_PING_BYTES - 4) }.value.toInt()
        require(computedCrc == expectedCrc) { "CLOCK_PING CRC-32 mismatch" }
        ClockPingPacket(sequence = seq, t1Us = t1Us)
    }

    fun encodeClockPong(pong: ClockPongPacket): ByteArray {
        val buf = ByteBuffer.allocate(CLOCK_PONG_BYTES).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(MAGIC)
        buf.put(PACKET_TYPE_CLOCK_PONG)
        buf.put(0)
        buf.putShort(0)
        buf.putInt(pong.sequence)
        buf.putLong(pong.t1Us)
        buf.putLong(pong.t2Us)
        buf.putLong(pong.t3Us)
        val array = buf.array()
        val crc = CRC32().apply { update(array, 0, CLOCK_PONG_BYTES - 4) }.value.toInt()
        buf.putInt(crc)
        return array
    }

    fun decodeClockPong(raw: ByteArray, length: Int = raw.size): Result<ClockPongPacket> = runCatching {
        require(length >= CLOCK_PONG_BYTES) { "CLOCK_PONG packet too short ($length bytes)" }
        val buf = ByteBuffer.wrap(raw, 0, length).order(ByteOrder.BIG_ENDIAN)
        require(buf.int == MAGIC) { "Invalid Watch Party magic header" }
        require(buf.get() == PACKET_TYPE_CLOCK_PONG) { "Expected CLOCK_PONG packet type" }
        buf.get()
        buf.short
        val seq = buf.int
        val t1Us = buf.long
        val t2Us = buf.long
        val t3Us = buf.long
        val expectedCrc = buf.int
        val computedCrc = CRC32().apply { update(raw, 0, CLOCK_PONG_BYTES - 4) }.value.toInt()
        require(computedCrc == expectedCrc) { "CLOCK_PONG CRC-32 mismatch" }
        ClockPongPacket(sequence = seq, t1Us = t1Us, t2Us = t2Us, t3Us = t3Us)
    }

    /**
     * NTP-style 4-timestamp clock offset and round-trip delay calculation.
     * t1 = guest send time, t2 = host receive time, t3 = host reply time, t4 = guest receive time (microseconds).
     */
    data class ClockSyncSample(val clockOffsetUs: Long, val rttUs: Long)

    fun computeClockSync(t1Us: Long, t2Us: Long, t3Us: Long, t4Us: Long): ClockSyncSample {
        val rtt = ((t4Us - t1Us) - (t3Us - t2Us)).coerceAtLeast(0L)
        val offset = ((t2Us - t1Us) + (t3Us - t4Us)) / 2L
        return ClockSyncSample(clockOffsetUs = offset, rttUs = rtt)
    }
}

/**
 * Low-jitter adaptive reorder buffer for Silent Watch Party playback.
 */
class WatchPartyJitterBuffer(
    private val targetDepthPackets: Int = 3,
    private val maxDepthPackets: Int = 12
) {
    private val queue = TreeMap<Int, WatchPartyProtocol.AudioPacket>()
    private var nextExpectedSeq: Int = -1
    private var primed: Boolean = false
    var droppedLateCount: Int = 0
        private set
    var concealedUnderrunCount: Int = 0
        private set
    var smoothedClockOffsetUs: Long = 0L
        private set
    var smoothedRttUs: Long = 0L
        private set
    private var clockSyncSamples: Int = 0

    @Synchronized
    fun updateClockSync(offsetUs: Long, rttUs: Long) {
        if (clockSyncSamples == 0) {
            smoothedClockOffsetUs = offsetUs
            smoothedRttUs = rttUs
        } else {
            smoothedClockOffsetUs = ((smoothedClockOffsetUs * 3L) + offsetUs) / 4L
            smoothedRttUs = ((smoothedRttUs * 3L) + rttUs) / 4L
        }
        clockSyncSamples++
    }

    @Synchronized
    fun push(packet: WatchPartyProtocol.AudioPacket) {
        if (nextExpectedSeq >= 0 && packet.sequence < nextExpectedSeq) {
            droppedLateCount++
            return
        }
        queue[packet.sequence] = packet
        while (queue.size > maxDepthPackets) {
            queue.pollFirstEntry()
        }
        if (!primed && queue.size >= targetDepthPackets) {
            primed = true
            nextExpectedSeq = queue.firstKey()
        }
    }

    @Synchronized
    fun popNextFrame(fallbackSampleCount: Int = 512): ShortArray? {
        if (!primed) return null
        val exact = queue.remove(nextExpectedSeq)
        if (exact != null) {
            nextExpectedSeq++
            return exact.pcm16
        }
        val firstKey = queue.firstKeyOrNull()
        if (firstKey != null && abs(firstKey - nextExpectedSeq) > maxDepthPackets / 2) {
            val jumped = queue.remove(firstKey)!!
            nextExpectedSeq = firstKey + 1
            return jumped.pcm16
        }
        concealedUnderrunCount++
        nextExpectedSeq++
        return ShortArray(fallbackSampleCount) // clean silence concealment
    }

    private fun TreeMap<Int, WatchPartyProtocol.AudioPacket>.firstKeyOrNull(): Int? =
        if (isEmpty()) null else firstKey()

    @Synchronized
    fun bufferedPackets(): Int = queue.size

    @Synchronized
    fun reset() {
        queue.clear()
        nextExpectedSeq = -1
        primed = false
        droppedLateCount = 0
        concealedUnderrunCount = 0
        smoothedClockOffsetUs = 0L
        smoothedRttUs = 0L
        clockSyncSamples = 0
    }
}

enum class WatchPartyRole { IDLE, HOST, GUEST }

enum class WatchPartySourceMode(val displayLabel: String) {
    MEDIA_PROJECTION_CAPTURE("System Audio Capture"),
    TEST_TONE_220HZ("Test Tone (220 Hz)")
}

data class SilentWatchPartyState(
    val role: WatchPartyRole = WatchPartyRole.IDLE,
    val sourceMode: WatchPartySourceMode = WatchPartySourceMode.TEST_TONE_220HZ,
    val hostAddress: String = "127.0.0.1",
    val port: Int = WatchPartyProtocol.DEFAULT_UDP_PORT,
    val targetJitterMs: Int = 35,
    val estimatedRttMs: Float = 0f,
    val clockOffsetMs: Float = 0f,
    val packetsTransmittedOrReceived: Long = 0L,
    val independentLocalDspActive: Boolean = true,
    val statusText: String = "Silent Watch Party idle"
)

/**
 * Dual-Device "Silent Watch Party" controller over local Wi-Fi UDP.
 * Streams synchronized dry PCM frames (via Android 10+ MediaProjection AudioPlaybackCapture
 * or explicit opt-in 220 Hz test tone) with active NTP CLOCK_PING/CLOCK_PONG sync so each
 * connected phone applies its own AutoEq + Audiogram + 10-band EQ independently.
 */
class SilentWatchPartyController(
    private val onLocalAudioSessionCreated: (Int) -> Unit = {},
    private val onProjectionStopped: () -> Unit = {}
) {
    companion object {
        private const val TAG = "SilentWatchParty"
        private const val SAMPLE_RATE = 48_000
        private const val FRAMES_PER_PACKET = 480 // 10ms low-latency packet
        private const val CLOCK_PING_INTERVAL_MS = 2_000L
    }

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )
    private val _state = MutableStateFlow(
        SilentWatchPartyState(hostAddress = LanStudioProtocol.resolveLocalIpv4Address())
    )
    val state: StateFlow<SilentWatchPartyState> = _state.asStateFlow()

    private val active = AtomicBoolean(false)
    @Volatile
    private var socket: DatagramSocket? = null
    @Volatile
    private var activeProjection: MediaProjection? = null
    @Volatile
    private var activeProjectionCallback: MediaProjection.Callback? = null
    @Volatile
    private var workerJob: Job? = null
    @Volatile
    private var clockResponderJob: Job? = null
    private val jitterBuffer = WatchPartyJitterBuffer(targetDepthPackets = 3)

    /**
     * Backwards-compatible host entry point defaulting to the explicit 220 Hz calibration test tone.
     */
    fun startHost(targetPeerIp: String, port: Int = WatchPartyProtocol.DEFAULT_UDP_PORT) {
        startHostTestTone(targetPeerIp, port)
    }

    /**
     * Hosts a Watch Party using Android 10+ MediaProjection AudioPlaybackCapture so real system
     * media audio (Spotify, YouTube, Movies) is streamed as dry stereo PCM16 to the guest device.
     */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun startHostWithMediaProjection(
        targetPeerIp: String,
        mediaProjection: MediaProjection,
        port: Int = WatchPartyProtocol.DEFAULT_UDP_PORT
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            _state.value = _state.value.copy(
                statusText = "System Audio Capture requires Android 10+; use Test Tone (220 Hz) instead"
            )
            runCatching { mediaProjection.stop() }
            onProjectionStopped()
            return
        }
        if (port !in 1024..65535 || !LanStudioProtocol.isLocalLanAddress(targetPeerIp)) {
            _state.value = _state.value.copy(statusText = "Blocked invalid port or non-LAN peer IP '$targetPeerIp'")
            runCatching { mediaProjection.stop() }
            onProjectionStopped()
            return
        }
        stop()
        active.set(true)
        activeProjection = mediaProjection
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                if (activeProjection === mediaProjection) {
                    stop()
                    onProjectionStopped()
                }
            }
        }
        activeProjectionCallback = callback
        runCatching {
            mediaProjection.registerCallback(callback, android.os.Handler(android.os.Looper.getMainLooper()))
        }.onFailure { err ->
            Log.w(TAG, "Unable to register MediaProjection callback: ${err.message}")
        }
        val localIp = LanStudioProtocol.resolveLocalIpv4Address()
        _state.value = SilentWatchPartyState(
            role = WatchPartyRole.HOST,
            sourceMode = WatchPartySourceMode.MEDIA_PROJECTION_CAPTURE,
            hostAddress = localIp,
            port = port,
            statusText = "Hosting System Audio Capture → $targetPeerIp:$port"
        )
        workerJob = scope.launch {
            var recorder: AudioRecord? = null
            var localSocket: DatagramSocket? = null
            try {
                val ds = DatagramSocket().apply { soTimeout = 250 }
                localSocket = ds
                socket = ds
                launchHostClockResponder(ds)

                val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val audioFormat = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
                val minBytes = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(FRAMES_PER_PACKET * 8)

                val rec = AudioRecord.Builder()
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(minBytes * 2)
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .build()
                recorder = rec
                check(rec.state == AudioRecord.STATE_INITIALIZED) {
                    "AudioRecord failed to initialize for MediaProjection capture"
                }
                rec.startRecording()

                val peerAddr = InetAddress.getByName(targetPeerIp)
                val pcm = ShortArray(FRAMES_PER_PACKET * 2)
                var seq = 0
                val startNano = System.nanoTime()

                while (isActive && active.get()) {
                    val read = rec.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                    if (read < 0) break
                    if (read == 0) continue
                    val slice = if (read == pcm.size) pcm else pcm.copyOf(read)
                    val ptsUs = (System.nanoTime() - startNano) / 1000L
                    val bytes = WatchPartyProtocol.encodeAudioPacket(
                        WatchPartyProtocol.AudioPacket(
                            sequence = seq++,
                            sampleRate = SAMPLE_RATE,
                            channels = 2,
                            ptsUs = ptsUs,
                            pcm16 = slice
                        )
                    )
                    ds.send(DatagramPacket(bytes, bytes.size, peerAddr, port))
                    if (seq % 25 == 0) {
                        _state.value = _state.value.copy(packetsTransmittedOrReceived = seq.toLong())
                    }
                }
            } catch (err: Throwable) {
                Log.w(TAG, "System Audio Capture host stopped: ${err.message}")
                if (active.get()) {
                    _state.value = _state.value.copy(statusText = "Capture stopped: ${err.message ?: "error"}")
                }
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                runCatching { localSocket?.close() }
                if (socket === localSocket) socket = null
            }
        }
    }

    /**
     * Explicit opt-in 220 Hz calibration Test Tone host stream for verifying Wi-Fi latency and
     * local guest DSP independent of MediaProjection capture.
     */
    @Synchronized
    fun startHostTestTone(targetPeerIp: String, port: Int = WatchPartyProtocol.DEFAULT_UDP_PORT) {
        if (port !in 1024..65535 || !LanStudioProtocol.isLocalLanAddress(targetPeerIp)) {
            _state.value = _state.value.copy(statusText = "Blocked invalid port or non-LAN peer IP '$targetPeerIp'")
            return
        }
        stop()
        active.set(true)
        val localIp = LanStudioProtocol.resolveLocalIpv4Address()
        _state.value = SilentWatchPartyState(
            role = WatchPartyRole.HOST,
            sourceMode = WatchPartySourceMode.TEST_TONE_220HZ,
            hostAddress = localIp,
            port = port,
            statusText = "Hosting Test Tone (220 Hz) → $targetPeerIp:$port"
        )
        workerJob = scope.launch {
            var localSocket: DatagramSocket? = null
            try {
                val ds = DatagramSocket().apply { soTimeout = 250 }
                localSocket = ds
                socket = ds
                launchHostClockResponder(ds)

                val peerAddr = InetAddress.getByName(targetPeerIp)
                val pcm = ShortArray(FRAMES_PER_PACKET * 2)
                var seq = 0
                var phase = 0.0
                val startNano = System.nanoTime()

                while (isActive && active.get()) {
                    for (i in 0 until FRAMES_PER_PACKET) {
                        val s = (sin(phase) * 0.08 * 32767.0).toInt().toShort()
                        pcm[i * 2] = s
                        pcm[i * 2 + 1] = s
                        phase += 2.0 * PI * 220.0 / SAMPLE_RATE
                        if (phase >= 2.0 * PI) phase -= 2.0 * PI
                    }
                    val ptsUs = (System.nanoTime() - startNano) / 1000L
                    val bytes = WatchPartyProtocol.encodeAudioPacket(
                        WatchPartyProtocol.AudioPacket(
                            sequence = seq++,
                            sampleRate = SAMPLE_RATE,
                            channels = 2,
                            ptsUs = ptsUs,
                            pcm16 = pcm
                        )
                    )
                    ds.send(DatagramPacket(bytes, bytes.size, peerAddr, port))
                    if (seq % 25 == 0) {
                        _state.value = _state.value.copy(packetsTransmittedOrReceived = seq.toLong())
                    }
                    kotlinx.coroutines.delay(10L)
                }
            } catch (err: Throwable) {
                Log.w(TAG, "Test tone host stopped: ${err.message}")
            } finally {
                runCatching { localSocket?.close() }
                if (socket === localSocket) socket = null
            }
        }
    }

    private fun launchHostClockResponder(ds: DatagramSocket) {
        clockResponderJob?.cancel()
        clockResponderJob = scope.launch {
            val ctrlBuf = ByteArray(128)
            while (isActive && active.get() && !ds.isClosed) {
                val dp = DatagramPacket(ctrlBuf, ctrlBuf.size)
                val got = runCatching {
                    ds.receive(dp)
                    true
                }.getOrDefault(false)
                if (!got) continue
                if (WatchPartyProtocol.inspectPacketType(dp.data, dp.length) == WatchPartyProtocol.PACKET_TYPE_CLOCK_PING) {
                    val t2Us = System.nanoTime() / 1000L
                    WatchPartyProtocol.decodeClockPing(dp.data, dp.length).onSuccess { ping ->
                        val t3Us = System.nanoTime() / 1000L
                        val pongBytes = WatchPartyProtocol.encodeClockPong(
                            WatchPartyProtocol.ClockPongPacket(
                                sequence = ping.sequence,
                                t1Us = ping.t1Us,
                                t2Us = t2Us,
                                t3Us = t3Us
                            )
                        )
                        runCatching {
                            ds.send(DatagramPacket(pongBytes, pongBytes.size, dp.address, dp.port))
                        }
                    }
                }
            }
        }
    }

    @Synchronized
    fun joinAsGuest(port: Int = WatchPartyProtocol.DEFAULT_UDP_PORT) {
        if (port !in 1024..65535) {
            _state.value = _state.value.copy(statusText = "Invalid Watch Party UDP port: $port")
            return
        }
        stop()
        active.set(true)
        jitterBuffer.reset()
        val localIp = LanStudioProtocol.resolveLocalIpv4Address()
        _state.value = SilentWatchPartyState(
            role = WatchPartyRole.GUEST,
            hostAddress = localIp,
            port = port,
            independentLocalDspActive = true,
            statusText = "Listening on $localIp:$port (Local AutoEq + Audiogram active)"
        )
        workerJob = scope.launch {
            var track: AudioTrack? = null
            var localSocket: DatagramSocket? = null
            try {
                val ds = DatagramSocket(port).apply { soTimeout = 100 }
                localSocket = ds
                socket = ds
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(FRAMES_PER_PACKET * 8)

                val createdTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track = createdTrack
                check(createdTrack.state == AudioTrack.STATE_INITIALIZED) {
                    "Guest AudioTrack failed to initialize"
                }

                onLocalAudioSessionCreated(createdTrack.audioSessionId)
                createdTrack.play()

                val recvBuf = ByteArray(4096)
                var received = 0L
                var lastPingMs = 0L
                var pingSeq = 0
                var hostReplyAddr: InetAddress? = null
                var hostReplyPort = -1

                while (isActive && active.get()) {
                    val dp = DatagramPacket(recvBuf, recvBuf.size)
                    val gotPacket = runCatching {
                        ds.receive(dp)
                        true
                    }.getOrDefault(false)
                    if (gotPacket) {
                        when (WatchPartyProtocol.inspectPacketType(dp.data, dp.length)) {
                            WatchPartyProtocol.PACKET_TYPE_AUDIO -> {
                                hostReplyAddr = dp.address
                                hostReplyPort = dp.port
                                WatchPartyProtocol.decodeAudioPacket(dp.data, dp.length).onSuccess { pkt ->
                                    jitterBuffer.push(pkt)
                                    received++
                                    if (received % 25L == 0L) {
                                        _state.value = _state.value.copy(
                                            packetsTransmittedOrReceived = received,
                                            estimatedRttMs = jitterBuffer.smoothedRttUs / 1000f,
                                            clockOffsetMs = jitterBuffer.smoothedClockOffsetUs / 1000f,
                                            statusText = "Synced ($received pkts • Local AutoEq/Audiogram applied)"
                                        )
                                    }
                                }
                            }
                            WatchPartyProtocol.PACKET_TYPE_CLOCK_PONG -> {
                                val t4Us = System.nanoTime() / 1000L
                                WatchPartyProtocol.decodeClockPong(dp.data, dp.length).onSuccess { pong ->
                                    val sync = WatchPartyProtocol.computeClockSync(
                                        t1Us = pong.t1Us,
                                        t2Us = pong.t2Us,
                                        t3Us = pong.t3Us,
                                        t4Us = t4Us
                                    )
                                    jitterBuffer.updateClockSync(sync.clockOffsetUs, sync.rttUs)
                                    _state.value = _state.value.copy(
                                        estimatedRttMs = jitterBuffer.smoothedRttUs / 1000f,
                                        clockOffsetMs = jitterBuffer.smoothedClockOffsetUs / 1000f
                                    )
                                }
                            }
                        }
                    }

                    // Active NTP CLOCK_PING every 2 seconds once host address is discovered
                    val nowMs = System.currentTimeMillis()
                    if (hostReplyAddr != null && hostReplyPort > 0 && nowMs - lastPingMs >= CLOCK_PING_INTERVAL_MS) {
                        lastPingMs = nowMs
                        val pingBytes = WatchPartyProtocol.encodeClockPing(
                            WatchPartyProtocol.ClockPingPacket(
                                sequence = pingSeq++,
                                t1Us = System.nanoTime() / 1000L
                            )
                        )
                        runCatching {
                            ds.send(DatagramPacket(pingBytes, pingBytes.size, hostReplyAddr, hostReplyPort))
                        }
                    }

                    val frame = jitterBuffer.popNextFrame(FRAMES_PER_PACKET * 2)
                    if (frame != null) {
                        val written = createdTrack.write(frame, 0, frame.size, AudioTrack.WRITE_NON_BLOCKING)
                        if (written < 0) break
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Guest stopped: ${t.message}")
            } finally {
                runCatching { track?.pause() }
                runCatching { track?.flush() }
                runCatching { track?.stop() }
                runCatching { track?.release() }
                runCatching { localSocket?.close() }
                if (socket === localSocket) socket = null
            }
        }
    }

    @Synchronized
    fun stop() {
        active.set(false)
        clockResponderJob?.cancel()
        clockResponderJob = null
        workerJob?.cancel()
        workerJob = null
        runCatching { socket?.close() }
        socket = null
        val proj = activeProjection
        val cb = activeProjectionCallback
        activeProjection = null
        activeProjectionCallback = null
        if (proj != null && cb != null) {
            runCatching { proj.unregisterCallback(cb) }
        }
        runCatching { proj?.stop() }
        jitterBuffer.reset()
        _state.value = SilentWatchPartyState(
            role = WatchPartyRole.IDLE,
            hostAddress = LanStudioProtocol.resolveLocalIpv4Address(),
            statusText = "Silent Watch Party idle"
        )
    }
}
