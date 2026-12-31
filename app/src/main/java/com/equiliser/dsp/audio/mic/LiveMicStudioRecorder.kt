package com.equiliser.dsp.audio.mic

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.equiliser.dsp.model.StudioRecorderFormat
import com.equiliser.dsp.model.StudioRecorderRetention
import com.equiliser.dsp.model.StudioRecorderSource
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Persisted metadata for a studio-enhanced voice recording stored in the Enhanced Voice Vault.
 */
data class StudioRecordingItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "Studio Session",
    val fileName: String = "",
    val filePath: String = "",
    val mediaStoreUri: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val speakerTag: String = "Stage Speaker",
    val modeTag: String = "Studio Voice",
    val format: StudioRecorderFormat = StudioRecorderFormat.AAC_M4A,
    val includesDivineBed: Boolean = false
)

/**
 * Real-time UI state for the Studio Voice Recorder & Enhanced Voice Vault.
 */
data class StudioRecorderState(
    val isRecording: Boolean = false,
    val isPausedByVad: Boolean = false,
    val elapsedMs: Long = 0L,
    val activeTitle: String = "",
    val activeFormat: StudioRecorderFormat = StudioRecorderFormat.AAC_M4A,
    val activeSource: StudioRecorderSource = StudioRecorderSource.VOICE_ONLY,
    val droppedFrames: Long = 0L,
    val totalStorageBytes: Long = 0L,
    val recordingCount: Int = 0,
    val lastError: String? = null
)

/**
 * Real-time playback state for the in-app Enhanced Voice Vault player.
 */
data class VaultPlaybackState(
    val playingItemId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val studioPolishEnabled: Boolean = true
)

/**
 * Lock-free, single-producer / single-consumer (SPSC) stereo float audio ring buffer.
 *
 * Producer (`offerStereoFrames`) runs on the real-time audio thread with ZERO heap allocations,
 * ZERO locks, and ZERO blocking. Consumer (`drainStereoFrames`) runs on `Dispatchers.IO`.
 */
class LockFreeSpscAudioRingBuffer(
    minCapacityFrames: Int = 131_072 // ~2.73 seconds at 48 kHz
) {
    val capacityFrames: Int = nextPowerOfTwo(minCapacityFrames.coerceAtLeast(1024))
    private val mask: Int = capacityFrames - 1
    private val stereoBuffer = FloatArray(capacityFrames * 2)
    private val speechFlags = ByteArray(capacityFrames)

    private val writeIndex = AtomicLong(0L)
    private val readIndex = AtomicLong(0L)
    private val droppedFramesCounter = AtomicLong(0L)

    val droppedFrames: Long
        get() = droppedFramesCounter.get()

    fun availableFramesToRead(): Int {
        val w = writeIndex.get()
        val r = readIndex.get()
        return (w - r).coerceIn(0L, capacityFrames.toLong()).toInt()
    }

    fun availableFramesToWrite(): Int {
        return (capacityFrames - availableFramesToRead()).coerceAtLeast(0)
    }

    fun reset() {
        readIndex.set(writeIndex.get())
        droppedFramesCounter.set(0L)
    }

    /**
     * Real-time audio thread producer. Never blocks, never allocates.
     * Returns the number of stereo frames written; any overflow frames are counted in [droppedFrames].
     */
    fun offerStereoFrames(
        interleavedStereo: FloatArray,
        frameCount: Int,
        isHumanSpeech: Boolean
    ): Int {
        val requested = frameCount.coerceAtMost(interleavedStereo.size / 2)
        if (requested <= 0) return 0

        val w = writeIndex.get()
        val r = readIndex.get()
        val free = (capacityFrames.toLong() - (w - r)).coerceAtLeast(0L).toInt()
        val toWrite = requested.coerceAtMost(free)
        if (toWrite < requested) {
            droppedFramesCounter.addAndGet((requested - toWrite).toLong())
        }
        if (toWrite <= 0) return 0

        val speechByte: Byte = if (isHumanSpeech) 1 else 0
        var writeCursor = w
        for (i in 0 until toWrite) {
            val slot = (writeCursor and mask.toLong()).toInt()
            stereoBuffer[slot * 2] = interleavedStereo[i * 2]
            stereoBuffer[slot * 2 + 1] = interleavedStereo[i * 2 + 1]
            speechFlags[slot] = speechByte
            writeCursor++
        }
        writeIndex.lazySet(writeCursor)
        return toWrite
    }

    /**
     * Background IO consumer. Drains up to [maxFrames] into [destStereo] and sets [outHadSpeech].
     */
    fun drainStereoFrames(
        destStereo: FloatArray,
        maxFrames: Int,
        outSpeechFlags: ByteArray? = null
    ): Int {
        val limit = maxFrames.coerceAtMost(destStereo.size / 2)
        if (limit <= 0) return 0

        val w = writeIndex.get()
        val r = readIndex.get()
        val avail = (w - r).coerceIn(0L, capacityFrames.toLong()).toInt()
        val toRead = avail.coerceAtMost(limit)
        if (toRead <= 0) return 0

        var readCursor = r
        for (i in 0 until toRead) {
            val slot = (readCursor and mask.toLong()).toInt()
            destStereo[i * 2] = stereoBuffer[slot * 2]
            destStereo[i * 2 + 1] = stereoBuffer[slot * 2 + 1]
            if (outSpeechFlags != null && i < outSpeechFlags.size) {
                outSpeechFlags[i] = speechFlags[slot]
            }
            readCursor++
        }
        readIndex.lazySet(readCursor)
        return toRead
    }

    private fun nextPowerOfTwo(n: Int): Int {
        var v = 1
        while (v < n && v < (1 shl 28)) v = v shl 1
        return v
    }
}

/**
 * Pure JVM-testable Smart VAD Silence-Skip Gate with a pre-allocated 300 ms stereo pre-roll buffer.
 *
 * When [silenceSkipEnabled] is true:
 *  - Pauses writing after > 2.5 seconds of continuous non-speech.
 *  - While paused, keeps the most recent 300 ms of audio in a circular pre-roll buffer.
 *  - The moment speech resumes, flushes the full 300 ms pre-roll first so opening syllables are never clipped.
 */
class VadSilenceSkipPreRollGate(
    val sampleRateHz: Int = 48_000,
    preRollMs: Int = 300,
    silencePauseThresholdMs: Int = 2_500
) {
    val preRollCapacityFrames: Int = ((sampleRateHz.toLong() * preRollMs) / 1000L).toInt().coerceAtLeast(1)
    private val pauseThresholdFrames: Int = ((sampleRateHz.toLong() * silencePauseThresholdMs) / 1000L).toInt().coerceAtLeast(1)

    private val preRollStereo = FloatArray(preRollCapacityFrames * 2)
    private var preRollWritePos = 0
    private var preRollValidFrames = 0
    private var consecutiveSilenceFrames = 0
    private val flushScratch = FloatArray(preRollCapacityFrames * 2)

    var isPausedForSilence: Boolean = false
        private set

    fun reset() {
        preRollWritePos = 0
        preRollValidFrames = 0
        consecutiveSilenceFrames = 0
        isPausedForSilence = false
    }

    /**
     * Filters [frameCount] stereo frames through the VAD silence-skip gate and invokes [onEmitFrames]
     * with audio that should be written to disk.
     */
    fun processBlock(
        stereo: FloatArray,
        frameCount: Int,
        isSpeech: Boolean,
        silenceSkipEnabled: Boolean,
        onEmitFrames: (buffer: FloatArray, frames: Int) -> Unit
    ) {
        if (frameCount <= 0) return

        if (!silenceSkipEnabled) {
            isPausedForSilence = false
            consecutiveSilenceFrames = 0
            preRollValidFrames = 0
            onEmitFrames(stereo, frameCount)
            return
        }

        if (isSpeech) {
            consecutiveSilenceFrames = 0
            if (isPausedForSilence) {
                // Flush the 300 ms pre-roll circular buffer in exact chronological order first!
                val preFrames = drainPreRollChronologically(flushScratch)
                if (preFrames > 0) {
                    onEmitFrames(flushScratch, preFrames)
                }
                isPausedForSilence = false
            }
            onEmitFrames(stereo, frameCount)
        } else {
            if (!isPausedForSilence) {
                consecutiveSilenceFrames += frameCount
                if (consecutiveSilenceFrames > pauseThresholdFrames) {
                    isPausedForSilence = true
                    preRollWritePos = 0
                    preRollValidFrames = 0
                    pushToPreRoll(stereo, frameCount)
                } else {
                    onEmitFrames(stereo, frameCount)
                }
            } else {
                // Paused for silence: continuously refresh the 300 ms pre-roll circular buffer
                pushToPreRoll(stereo, frameCount)
            }
        }
    }

    private fun pushToPreRoll(stereo: FloatArray, frameCount: Int) {
        for (i in 0 until frameCount) {
            val slot = preRollWritePos
            preRollStereo[slot * 2] = stereo[i * 2]
            preRollStereo[slot * 2 + 1] = stereo[i * 2 + 1]
            preRollWritePos = (preRollWritePos + 1) % preRollCapacityFrames
            if (preRollValidFrames < preRollCapacityFrames) {
                preRollValidFrames++
            }
        }
    }

    private fun drainPreRollChronologically(dest: FloatArray): Int {
        val count = preRollValidFrames
        if (count <= 0) return 0
        val startSlot = (preRollWritePos - count + preRollCapacityFrames) % preRollCapacityFrames
        for (i in 0 until count) {
            val slot = (startSlot + i) % preRollCapacityFrames
            dest[i * 2] = preRollStereo[slot * 2]
            dest[i * 2 + 1] = preRollStereo[slot * 2 + 1]
        }
        preRollWritePos = 0
        preRollValidFrames = 0
        return count
    }
}

/**
 * Common interface for studio audio file writers (Lossless WAV PCM and Hardware AAC .m4a).
 */
interface StudioAudioFileWriter {
    val file: File
    val totalFramesWritten: Long
    fun writeStereoFloatFrames(stereo: FloatArray, frameCount: Int)
    fun finalizeFile(): Boolean
}

/**
 * Pure JVM-testable 16-bit PCM Stereo RIFF/WAVE writer with reliable header finalization.
 */
class WavPcmFileWriter(
    override val file: File,
    private val sampleRateHz: Int = 48_000,
    private val channels: Int = 2
) : StudioAudioFileWriter {

    private val outputStream: BufferedOutputStream
    private var bytesWritten: Long = 0L
    override var totalFramesWritten: Long = 0L
        private set
    private var finalized = false
    private val byteScratch = ByteArray(8192)

    init {
        file.parentFile?.mkdirs()
        outputStream = BufferedOutputStream(FileOutputStream(file), 32_768)
        writePlaceholderHeader()
    }

    private fun writePlaceholderHeader() {
        val header = ByteArray(44)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val byteRate = sampleRateHz * channels * 2
        val blockAlign = (channels * 2).toShort()
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36) // Placeholder chunk size
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16) // PCM subchunk1 size
        bb.putShort(1) // PCM format
        bb.putShort(channels.toShort())
        bb.putInt(sampleRateHz)
        bb.putInt(byteRate)
        bb.putShort(blockAlign)
        bb.putShort(16) // 16 bits per sample
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(0) // Placeholder data size
        outputStream.write(header)
    }

    override fun writeStereoFloatFrames(stereo: FloatArray, frameCount: Int) {
        if (finalized || frameCount <= 0) return
        var frameIdx = 0
        val maxFramesPerChunk = byteScratch.size / (channels * 2)
        while (frameIdx < frameCount) {
            val chunkFrames = (frameCount - frameIdx).coerceAtMost(maxFramesPerChunk)
            var outBytePos = 0
            for (i in 0 until chunkFrames) {
                val base = (frameIdx + i) * 2
                val l = (stereo[base].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                byteScratch[outBytePos++] = (l and 0xFF).toByte()
                byteScratch[outBytePos++] = ((l ushr 8) and 0xFF).toByte()
                if (channels >= 2) {
                    val r = (stereo[base + 1].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                    byteScratch[outBytePos++] = (r and 0xFF).toByte()
                    byteScratch[outBytePos++] = ((r ushr 8) and 0xFF).toByte()
                }
            }
            outputStream.write(byteScratch, 0, outBytePos)
            bytesWritten += outBytePos
            totalFramesWritten += chunkFrames
            frameIdx += chunkFrames
        }
    }

    override fun finalizeFile(): Boolean {
        if (finalized) return true
        finalized = true
        return runCatching {
            outputStream.flush()
            outputStream.close()
            val dataSize = bytesWritten.coerceAtMost(Int.MAX_VALUE.toLong() - 44L).toInt()
            val riffSize = dataSize + 36
            RandomAccessFile(file, "rw").use { raf ->
                val bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                raf.seek(4L)
                bb.putInt(riffSize)
                raf.write(bb.array())

                bb.clear()
                raf.seek(40L)
                bb.putInt(dataSize)
                raf.write(bb.array())
            }
            true
        }.getOrDefault(false)
    }
}

/**
 * Hardware-accelerated AAC-LC (.m4a) encoder using Android [MediaCodec] + [MediaMuxer].
 */
class AacM4aFileWriter(
    override val file: File,
    private val sampleRateHz: Int = 48_000,
    private val channels: Int = 2,
    bitrateBps: Int = 160_000
) : StudioAudioFileWriter {

    private val codec: MediaCodec
    private val muxer: MediaMuxer
    private val bufferInfo = MediaCodec.BufferInfo()
    private var trackIndex = -1
    private var muxerStarted = false
    private var finalized = false
    override var totalFramesWritten: Long = 0L
        private set

    init {
        file.parentFile?.mkdirs()
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            sampleRateHz,
            channels
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32_768)
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    override fun writeStereoFloatFrames(stereo: FloatArray, frameCount: Int) {
        if (finalized || frameCount <= 0) return
        var offsetFrames = 0
        while (offsetFrames < frameCount) {
            val inIdx = codec.dequeueInputBuffer(10_000L)
            if (inIdx >= 0) {
                val inBuf = codec.getInputBuffer(inIdx) ?: continue
                inBuf.clear()
                val maxFramesInBuf = inBuf.capacity() / (channels * 2)
                val chunk = (frameCount - offsetFrames).coerceAtMost(maxFramesInBuf)
                inBuf.order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until chunk) {
                    val base = (offsetFrames + i) * 2
                    val l = (stereo[base].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
                    inBuf.putShort(l)
                    if (channels >= 2) {
                        val r = (stereo[base + 1].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
                        inBuf.putShort(r)
                    }
                }
                val ptsUs = (totalFramesWritten * 1_000_000L) / sampleRateHz.toLong()
                codec.queueInputBuffer(inIdx, 0, chunk * channels * 2, ptsUs, 0)
                totalFramesWritten += chunk
                offsetFrames += chunk
            }
            drainEncoder(endOfStream = false)
        }
    }

    override fun finalizeFile(): Boolean {
        if (finalized) return true
        finalized = true
        return runCatching {
            val inIdx = codec.dequeueInputBuffer(15_000L)
            if (inIdx >= 0) {
                val ptsUs = (totalFramesWritten * 1_000_000L) / sampleRateHz.toLong()
                codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainEncoder(endOfStream = true)
            true
        }.also {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (muxerStarted) {
                runCatching { muxer.stop() }
            }
            runCatching { muxer.release() }
        }.getOrDefault(false)
    }

    private fun drainEncoder(endOfStream: Boolean) {
        val timeoutUs = if (endOfStream) 10_000L else 0L
        var eosLoops = 0
        while (true) {
            val outIdx = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++eosLoops > 20) break
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                }
                outIdx >= 0 -> {
                    val encodedData = codec.getOutputBuffer(outIdx)
                    if (encodedData != null && bufferInfo.size > 0 &&
                        (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                        muxerStarted && trackIndex >= 0
                    ) {
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
            }
        }
    }
}

/**
 * Broadcast-grade background Studio Voice Recorder & Enhanced Voice Vault manager.
 *
 * - Real-time audio thread calls `pushStereoFramesFromAudioThread(...)` into a pre-allocated
 *   lock-free SPSC ring buffer (zero allocations, zero blocking).
 * - Dedicated `Dispatchers.IO` coroutine drains the ring buffer, applies optional Smart VAD
 *   Silence-Skip (with 300 ms pre-roll), encodes to AAC `.m4a` (48 kHz, 160 kbps) or Lossless `.wav`,
 *   auto-splits sessions > 60 minutes, publishes via Scoped Storage (`MediaStore`) to
 *   `Music/EquiliserPro/MicRecordings/`, enforces storage retention, and manages the in-app
 *   Enhanced Voice Vault + Studio Playback Polish player.
 */
class LiveMicStudioRecorder(
    private val context: Context?,
    private val vaultRootDir: File = File(
        context?.filesDir ?: File(System.getProperty("java.io.tmpdir") ?: "."),
        "mic_recordings"
    ),
    private val sampleRateHz: Int = 48_000
) {
    companion object {
        const val MAX_SESSION_DURATION_MS = 60L * 60L * 1000L // 60-minute auto-split safety
        private const val METADATA_FILE_NAME = "voice_vault_index.json"
        private const val MEDIA_STORE_RELATIVE_DIR = "Music/EquiliserPro/MicRecordings/"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()
    private val ringBuffer = LockFreeSpscAudioRingBuffer(minCapacityFrames = 131_072)
    private val vadGate = VadSilenceSkipPreRollGate(sampleRateHz = sampleRateHz)

    private val recordingActive = AtomicBoolean(false)
    private var writerJob: Job? = null

    @Volatile var vadSilenceSkipEnabled: Boolean = false
    @Volatile var preferredFormat: StudioRecorderFormat = StudioRecorderFormat.AAC_M4A
    @Volatile var preferredSource: StudioRecorderSource = StudioRecorderSource.VOICE_ONLY
    @Volatile var retentionPolicy: StudioRecorderRetention = StudioRecorderRetention.KEEP_LAST_50

    private val _recorderState = MutableStateFlow(StudioRecorderState())
    val recorderStateFlow: StateFlow<StudioRecorderState> = _recorderState.asStateFlow()

    private val _recordings = MutableStateFlow<List<StudioRecordingItem>>(emptyList())
    val recordingsFlow: StateFlow<List<StudioRecordingItem>> = _recordings.asStateFlow()

    private val _playbackState = MutableStateFlow(VaultPlaybackState())
    val playbackStateFlow: StateFlow<VaultPlaybackState> = _playbackState.asStateFlow()

    // In-app Voice Vault player state
    private var mediaPlayer: MediaPlayer? = null
    private var polishEqualizer: Equalizer? = null
    private var playbackProgressJob: Job? = null
    private val playbackLock = Any()

    // Session context
    @Volatile private var activeSpeakerTag: String = "Stage Speaker"
    @Volatile private var activeModeTag: String = "Studio Voice"
    @Volatile private var activeIncludesBed: Boolean = false
    private val sessionPartCounter = AtomicInteger(1)

    val isRecording: Boolean
        get() = recordingActive.get()

    init {
        vaultRootDir.mkdirs()
        scope.launch {
            loadVaultIndexFromDisk()
        }
    }

    /**
     * Real-time audio thread hook. Zero allocations, zero blocking, zero locks.
     */
    fun pushStereoFramesFromAudioThread(
        interleavedStereo: FloatArray,
        frameCount: Int,
        isHumanSpeech: Boolean
    ) {
        if (!recordingActive.get()) return
        ringBuffer.offerStereoFrames(interleavedStereo, frameCount, isHumanSpeech)
    }

    fun startRecording(
        speakerTag: String,
        modeTag: String,
        format: StudioRecorderFormat = preferredFormat,
        source: StudioRecorderSource = preferredSource,
        vadSilenceSkip: Boolean = vadSilenceSkipEnabled,
        retention: StudioRecorderRetention = retentionPolicy,
        includesDivineBed: Boolean = (source == StudioRecorderSource.VOICE_PLUS_DIVINE_BED)
    ): Boolean {
        if (!recordingActive.compareAndSet(false, true)) return true

        preferredFormat = format
        preferredSource = source
        vadSilenceSkipEnabled = vadSilenceSkip
        retentionPolicy = retention
        activeSpeakerTag = speakerTag.ifBlank { "Stage Speaker" }
        activeModeTag = modeTag.ifBlank { "Studio Voice" }
        activeIncludesBed = includesDivineBed
        sessionPartCounter.set(1)

        ringBuffer.reset()
        vadGate.reset()

        val initialTitle = buildSessionTitle(partNumber = 1)
        _recorderState.value = _recorderState.value.copy(
            isRecording = true,
            isPausedByVad = false,
            elapsedMs = 0L,
            activeTitle = initialTitle,
            activeFormat = format,
            activeSource = source,
            droppedFrames = 0L,
            lastError = null
        )

        writerJob = scope.launch {
            runBackgroundWriterLoop(initialTitle, format)
        }
        return true
    }

    fun stopRecording() {
        if (!recordingActive.compareAndSet(true, false)) return
        val jobToJoin = writerJob
        writerJob = null
        scope.launch {
            runCatching { jobToJoin?.cancelAndJoin() }
            _recorderState.value = _recorderState.value.copy(
                isRecording = false,
                isPausedByVad = false
            )
            refreshStorageMetrics()
        }
    }

    /**
     * Synchronous-friendly stop for clean teardown in tests or service destroy.
     */
    suspend fun stopRecordingAndAwaitFinalize() {
        recordingActive.set(false)
        val jobToJoin = writerJob
        writerJob = null
        runCatching { jobToJoin?.join() }
        _recorderState.value = _recorderState.value.copy(
            isRecording = false,
            isPausedByVad = false
        )
        refreshStorageMetrics()
    }

    private suspend fun runBackgroundWriterLoop(
        initialTitle: String,
        requestedFormat: StudioRecorderFormat
    ) {
        val drainChunkFrames = 2048
        val drainStereo = FloatArray(drainChunkFrames * 2)
        val drainSpeech = ByteArray(drainChunkFrames)

        var currentTitle = initialTitle
        var actualFormat = requestedFormat
        var writer: StudioAudioFileWriter? = null
        var startedAtMs = System.currentTimeMillis()
        var currentFile: File? = null

        fun openNewSegment(partNum: Int): StudioAudioFileWriter? {
            currentTitle = buildSessionTitle(partNum)
            startedAtMs = System.currentTimeMillis()
            val safeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startedAtMs))
            val suffix = if (partNum > 1) "_pt$partNum" else ""

            return if (requestedFormat == StudioRecorderFormat.AAC_M4A) {
                val targetFile = File(vaultRootDir, "EquiliserPro_${safeStamp}${suffix}.m4a")
                runCatching {
                    actualFormat = StudioRecorderFormat.AAC_M4A
                    currentFile = targetFile
                    AacM4aFileWriter(targetFile, sampleRateHz = sampleRateHz, channels = 2, bitrateBps = 160_000)
                }.getOrElse {
                    // Graceful fallback to lossless WAV if device hardware AAC codec is unavailable
                    val wavFile = File(vaultRootDir, "EquiliserPro_${safeStamp}${suffix}.wav")
                    actualFormat = StudioRecorderFormat.LOSSLESS_WAV
                    currentFile = wavFile
                    WavPcmFileWriter(wavFile, sampleRateHz = sampleRateHz, channels = 2)
                }
            } else {
                val wavFile = File(vaultRootDir, "EquiliserPro_${safeStamp}${suffix}.wav")
                actualFormat = StudioRecorderFormat.LOSSLESS_WAV
                currentFile = wavFile
                WavPcmFileWriter(wavFile, sampleRateHz = sampleRateHz, channels = 2)
            }
        }

        fun closeAndPublishSegment(activeWriter: StudioAudioFileWriter?, file: File?) {
            if (activeWriter == null || file == null) return
            val ok = activeWriter.finalizeFile()
            val frames = activeWriter.totalFramesWritten
            val durationMs = (frames * 1000L) / sampleRateHz.toLong()
            if (!ok || !file.exists() || file.length() <= 44L || frames <= 0L) {
                runCatching { file.delete() }
                return
            }
            val mediaUri = publishToScopedMediaStore(file, currentTitle, actualFormat)
            val item = StudioRecordingItem(
                id = UUID.randomUUID().toString(),
                title = currentTitle,
                fileName = file.name,
                filePath = file.absolutePath,
                mediaStoreUri = mediaUri.orEmpty(),
                timestampMs = startedAtMs,
                durationMs = durationMs,
                sizeBytes = file.length(),
                speakerTag = activeSpeakerTag,
                modeTag = activeModeTag,
                format = actualFormat,
                includesDivineBed = activeIncludesBed
            )
            addRecordingToVault(item)
            enforceRetentionLimit()
        }

        try {
            writer = openNewSegment(sessionPartCounter.get())
            if (writer == null) {
                recordingActive.set(false)
                _recorderState.value = _recorderState.value.copy(
                    isRecording = false,
                    lastError = "Unable to create studio recording file"
                )
                return
            }

            while (recordingActive.get() || ringBuffer.availableFramesToRead() > 0) {
                val drained = ringBuffer.drainStereoFrames(drainStereo, drainChunkFrames, drainSpeech)
                if (drained > 0) {
                    var anySpeech = false
                    for (i in 0 until drained) {
                        if (drainSpeech[i].toInt() != 0) {
                            anySpeech = true
                            break
                        }
                    }

                    val activeWriter = writer
                    if (activeWriter != null) {
                        vadGate.processBlock(
                            stereo = drainStereo,
                            frameCount = drained,
                            isSpeech = anySpeech,
                            silenceSkipEnabled = vadSilenceSkipEnabled
                        ) { emitBuf, emitFrames ->
                            activeWriter.writeStereoFloatFrames(emitBuf, emitFrames)
                        }

                        val elapsedMs = (activeWriter.totalFramesWritten * 1000L) / sampleRateHz.toLong()
                        _recorderState.value = _recorderState.value.copy(
                            isRecording = recordingActive.get(),
                            isPausedByVad = vadGate.isPausedForSilence,
                            elapsedMs = elapsedMs,
                            activeTitle = currentTitle,
                            activeFormat = actualFormat,
                            droppedFrames = ringBuffer.droppedFrames
                        )

                        // Auto-split sessions > 60 minutes without dropping audio
                        if (recordingActive.get() && elapsedMs >= MAX_SESSION_DURATION_MS) {
                            closeAndPublishSegment(writer, currentFile)
                            writer = openNewSegment(sessionPartCounter.incrementAndGet())
                            vadGate.reset()
                        }
                    }
                } else {
                    if (!recordingActive.get()) break
                    delay(12L)
                }
            }
        } catch (t: Throwable) {
            _recorderState.value = _recorderState.value.copy(
                lastError = t.message ?: "Studio recorder interrupted"
            )
        } finally {
            closeAndPublishSegment(writer, currentFile)
            recordingActive.set(false)
            _recorderState.value = _recorderState.value.copy(
                isRecording = false,
                isPausedByVad = false
            )
            refreshStorageMetrics()
        }
    }

    private fun publishToScopedMediaStore(
        sourceFile: File,
        title: String,
        format: StudioRecorderFormat
    ): String? {
        val ctx = context ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, sourceFile.name)
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.MIME_TYPE, format.mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, MEDIA_STORE_RELATIVE_DIR)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values) ?: return@runCatching null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 32_768)
                }
            }
            val publishValues = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(uri, publishValues, null, null)
            uri.toString()
        }.getOrNull()
    }

    private fun buildSessionTitle(partNumber: Int): String {
        val stamp = SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(Date())
        return if (partNumber <= 1) {
            "Stage Voice • $stamp"
        } else {
            "Stage Voice • $stamp (Part $partNumber)"
        }
    }

    // =========================================================================
    // Enhanced Voice Vault Management (List, Rename, Delete, Share, Retention)
    // =========================================================================

    fun refreshVault() {
        scope.launch {
            loadVaultIndexFromDisk()
        }
    }

    fun renameRecording(itemId: String, newTitle: String) {
        val clean = newTitle.trim().take(64)
        if (clean.isBlank()) return
        scope.launch {
            val updated = _recordings.value.map { item ->
                if (item.id == itemId) {
                    updateMediaStoreTitle(item.mediaStoreUri, clean)
                    item.copy(title = clean)
                } else {
                    item
                }
            }
            _recordings.value = updated
            saveVaultIndexToDisk(updated)
        }
    }

    fun deleteRecording(itemId: String) {
        if (_playbackState.value.playingItemId == itemId) {
            stopPlayback()
        }
        scope.launch {
            val target = _recordings.value.firstOrNull { it.id == itemId } ?: return@launch
            runCatching { File(target.filePath).delete() }
            if (target.mediaStoreUri.isNotBlank()) {
                runCatching { context?.contentResolver?.delete(Uri.parse(target.mediaStoreUri), null, null) }
            }
            val remaining = _recordings.value.filterNot { it.id == itemId }
            _recordings.value = remaining
            saveVaultIndexToDisk(remaining)
            refreshStorageMetrics()
        }
    }

    fun buildShareIntent(context: Context, item: StudioRecordingItem): Intent? {
        val file = File(item.filePath)
        if (!file.exists()) return null
        val contentUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrElse {
            if (item.mediaStoreUri.isNotBlank()) Uri.parse(item.mediaStoreUri) else return null
        }
        return Intent(Intent.ACTION_SEND).apply {
            type = item.format.mimeType
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, item.title)
            putExtra(Intent.EXTRA_TITLE, item.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun updateMediaStoreTitle(uriString: String, newTitle: String) {
        if (uriString.isBlank()) return
        val ctx = context ?: return
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.TITLE, newTitle)
            }
            ctx.contentResolver.update(Uri.parse(uriString), values, null, null)
        }
    }

    private fun addRecordingToVault(item: StudioRecordingItem) {
        val updated = (listOf(item) + _recordings.value).sortedByDescending { it.timestampMs }
        _recordings.value = updated
        saveVaultIndexToDisk(updated)
    }

    private fun enforceRetentionLimit() {
        val maxKeep = retentionPolicy.maxSessions
        if (maxKeep <= 0) return
        val current = _recordings.value
        if (current.size <= maxKeep) return
        val keep = current.take(maxKeep)
        val evict = current.drop(maxKeep)
        for (old in evict) {
            runCatching { File(old.filePath).delete() }
            if (old.mediaStoreUri.isNotBlank()) {
                runCatching { context?.contentResolver?.delete(Uri.parse(old.mediaStoreUri), null, null) }
            }
        }
        _recordings.value = keep
        saveVaultIndexToDisk(keep)
    }

    private fun loadVaultIndexFromDisk() {
        vaultRootDir.mkdirs()
        val metaFile = File(vaultRootDir, METADATA_FILE_NAME)
        val loaded = if (metaFile.exists()) {
            runCatching {
                val type = object : TypeToken<List<StudioRecordingItem>>() {}.type
                gson.fromJson<List<StudioRecordingItem>>(metaFile.readText(), type).orEmpty()
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val existingOnly = loaded
            .filter { it.filePath.isNotBlank() && File(it.filePath).exists() }
            .sortedByDescending { it.timestampMs }
        _recordings.value = existingOnly
        refreshStorageMetrics()
    }

    private fun saveVaultIndexToDisk(items: List<StudioRecordingItem>) {
        runCatching {
            vaultRootDir.mkdirs()
            val metaFile = File(vaultRootDir, METADATA_FILE_NAME)
            metaFile.writeText(gson.toJson(items))
        }
    }

    private fun refreshStorageMetrics() {
        val list = _recordings.value
        val totalBytes = list.sumOf { item ->
            val f = File(item.filePath)
            if (f.exists()) f.length() else item.sizeBytes
        }
        _recorderState.value = _recorderState.value.copy(
            totalStorageBytes = totalBytes,
            recordingCount = list.size
        )
    }

    // =========================================================================
    // Built-In Enhanced Voice Vault Player + "Studio Playback Polish"
    // =========================================================================

    fun togglePlayRecording(item: StudioRecordingItem) {
        val current = _playbackState.value
        if (current.playingItemId == item.id && mediaPlayer != null) {
            synchronized(playbackLock) {
                val mp = mediaPlayer ?: return
                if (mp.isPlaying) {
                    runCatching { mp.pause() }
                    _playbackState.value = _playbackState.value.copy(isPlaying = false)
                } else {
                    runCatching { mp.start() }
                    _playbackState.value = _playbackState.value.copy(isPlaying = true)
                    startPlaybackProgressTicker()
                }
            }
            return
        }

        stopPlayback()
        val file = File(item.filePath)
        if (!file.exists()) return

        synchronized(playbackLock) {
            runCatching {
                val mp = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(file.absolutePath)
                    setOnCompletionListener {
                        _playbackState.value = _playbackState.value.copy(
                            isPlaying = false,
                            positionMs = _playbackState.value.durationMs
                        )
                    }
                    prepare()
                    start()
                }
                mediaPlayer = mp
                attachOrUpdatePlaybackPolish(mp.audioSessionId, _playbackState.value.studioPolishEnabled)
                _playbackState.value = _playbackState.value.copy(
                    playingItemId = item.id,
                    isPlaying = true,
                    positionMs = 0L,
                    durationMs = mp.duration.toLong().coerceAtLeast(item.durationMs)
                )
                startPlaybackProgressTicker()
            }.onFailure {
                stopPlayback()
            }
        }
    }

    fun seekPlaybackTo(positionMs: Long) {
        synchronized(playbackLock) {
            val mp = mediaPlayer ?: return
            val clamped = positionMs.coerceIn(0L, mp.duration.toLong().coerceAtLeast(0L))
            runCatching { mp.seekTo(clamped.toInt()) }
            _playbackState.value = _playbackState.value.copy(positionMs = clamped)
        }
    }

    fun setStudioPlaybackPolishEnabled(enabled: Boolean) {
        _playbackState.value = _playbackState.value.copy(studioPolishEnabled = enabled)
        synchronized(playbackLock) {
            val mp = mediaPlayer
            if (mp != null) {
                attachOrUpdatePlaybackPolish(mp.audioSessionId, enabled)
            }
        }
    }

    fun stopPlayback() {
        playbackProgressJob?.cancel()
        playbackProgressJob = null
        synchronized(playbackLock) {
            runCatching { polishEqualizer?.release() }
            polishEqualizer = null
            runCatching { mediaPlayer?.stop() }
            runCatching { mediaPlayer?.release() }
            mediaPlayer = null
        }
        _playbackState.value = _playbackState.value.copy(
            playingItemId = null,
            isPlaying = false,
            positionMs = 0L,
            durationMs = 0L
        )
    }

    private fun attachOrUpdatePlaybackPolish(audioSessionId: Int, enabled: Boolean) {
        runCatching { polishEqualizer?.release() }
        polishEqualizer = null
        if (!enabled || audioSessionId <= 0) return
        runCatching {
            val eq = Equalizer(0, audioSessionId)
            val bands = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()
            for (b in 0 until bands) {
                val centerHz = eq.getCenterFreq(b.toShort()) / 1000
                // Light warmth & broadcast clarity polish on playback
                val targetMb = when {
                    centerHz in 80..190 -> 200    // +2.0 dB vocal warmth
                    centerHz in 200..450 -> -150  // -1.5 dB mud cleanup
                    centerHz in 2000..4500 -> 250 // +2.5 dB crisp clarity
                    centerHz >= 7500 -> 150       // +1.5 dB silk air
                    else -> 50
                }.coerceIn(minMb, maxMb).toShort()
                eq.setBandLevel(b.toShort(), targetMb)
            }
            eq.enabled = true
            polishEqualizer = eq
        }
    }

    private fun startPlaybackProgressTicker() {
        playbackProgressJob?.cancel()
        playbackProgressJob = scope.launch {
            while (isActive) {
                val snapshot = synchronized(playbackLock) {
                    val mp = mediaPlayer
                    if (mp != null && mp.isPlaying) {
                        mp.currentPosition.toLong() to mp.duration.toLong()
                    } else {
                        null
                    }
                }
                if (snapshot == null) break
                _playbackState.value = _playbackState.value.copy(
                    positionMs = snapshot.first,
                    durationMs = snapshot.second.coerceAtLeast(_playbackState.value.durationMs)
                )
                delay(150L)
            }
        }
    }

    fun release() {
        stopPlayback()
        stopRecording()
    }
}
