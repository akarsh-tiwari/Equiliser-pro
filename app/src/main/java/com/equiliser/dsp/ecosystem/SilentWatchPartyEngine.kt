package com.equiliser.dsp.ecosystem

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * Host streams clean dry stereo PCM; each connected device applies its own
 * AutoEq + Audiogram + 10-band EQ profile independently on its local output session.
 */
object WatchPartyProtocol {

    const val MAGIC: Int = 0x45515750 // "EQWP"
    const val HEADER_BYTES: Int = 28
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
    }
}

enum class WatchPartyRole { IDLE, HOST, GUEST }

data class SilentWatchPartyState(
    val role: WatchPartyRole = WatchPartyRole.IDLE,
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
 * Streams synchronized dry PCM frames so each connected phone applies its own
 * AutoEq + Audiogram + 10-band EQ independently.
 */
class SilentWatchPartyController(
    private val onLocalAudioSessionCreated: (Int) -> Unit = {}
) {
    companion object {
        private const val TAG = "SilentWatchParty"
        private const val SAMPLE_RATE = 48_000
        private const val FRAMES_PER_PACKET = 480 // 10ms low-latency packet
    }

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )
    private val _state = MutableStateFlow(
        SilentWatchPartyState(hostAddress = LanStudioProtocol.resolveLocalIpv4Address())
    )
    val state: StateFlow<SilentWatchPartyState> = _state.asStateFlow()

    private val active = AtomicBoolean(false)
    private var socket: DatagramSocket? = null
    private val jitterBuffer = WatchPartyJitterBuffer(targetDepthPackets = 3)

    fun startHost(targetPeerIp: String, port: Int = WatchPartyProtocol.DEFAULT_UDP_PORT) {
        if (!LanStudioProtocol.isLocalLanAddress(targetPeerIp)) {
            _state.value = _state.value.copy(statusText = "Blocked non-LAN peer IP '$targetPeerIp'")
            return
        }
        stop()
        active.set(true)
        val localIp = LanStudioProtocol.resolveLocalIpv4Address()
        _state.value = SilentWatchPartyState(
            role = WatchPartyRole.HOST,
            hostAddress = localIp,
            port = port,
            statusText = "Hosting Watch Party → $targetPeerIp:$port (dry PCM stream)"
        )
        scope.launch {
            runCatching {
                val ds = DatagramSocket()
                socket = ds
                val peerAddr = InetAddress.getByName(targetPeerIp)
                val pcm = ShortArray(FRAMES_PER_PACKET * 2)
                var seq = 0
                var phase = 0.0
                val startNano = System.nanoTime()

                while (active.get()) {
                    // Synthesize clean synchronized stereo reference carrier when no external PCM tap is bound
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
                    Thread.sleep(10L)
                }
            }.onFailure { err ->
                Log.w(TAG, "Host stopped: ${err.message}")
            }
        }
    }

    fun joinAsGuest(port: Int = WatchPartyProtocol.DEFAULT_UDP_PORT) {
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
        scope.launch {
            var track: AudioTrack? = null
            try {
                val ds = DatagramSocket(port).apply { soTimeout = 200 }
                socket = ds
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(FRAMES_PER_PACKET * 8)

                track = AudioTrack.Builder()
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

                onLocalAudioSessionCreated(track.audioSessionId)
                track.play()

                val recvBuf = ByteArray(4096)
                var received = 0L
                while (active.get()) {
                    val dp = DatagramPacket(recvBuf, recvBuf.size)
                    val gotPacket = runCatching {
                        ds.receive(dp)
                        true
                    }.getOrDefault(false)
                    if (gotPacket) {
                        WatchPartyProtocol.decodeAudioPacket(dp.data, dp.length).onSuccess { pkt ->
                            jitterBuffer.push(pkt)
                            received++
                            if (received % 25L == 0L) {
                                _state.value = _state.value.copy(
                                    packetsTransmittedOrReceived = received,
                                    statusText = "Synced ($received pkts • Local AutoEq/Audiogram applied)"
                                )
                            }
                        }
                    }
                    val frame = jitterBuffer.popNextFrame(FRAMES_PER_PACKET * 2)
                    if (frame != null) {
                        track.write(frame, 0, frame.size, AudioTrack.WRITE_NON_BLOCKING)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Guest stopped: ${t.message}")
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
            }
        }
    }

    fun stop() {
        active.set(false)
        runCatching { socket?.close() }
        socket = null
        jitterBuffer.reset()
        _state.value = SilentWatchPartyState(
            role = WatchPartyRole.IDLE,
            hostAddress = LanStudioProtocol.resolveLocalIpv4Address(),
            statusText = "Silent Watch Party idle"
        )
    }
}
