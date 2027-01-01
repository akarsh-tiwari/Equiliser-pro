package com.equiliser.dsp.audio.mic

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * High-quality local PCM 16-bit mono WAV recorder for Live Mic / Megaphone broadcasts.
 * Writes inside app-specific Music/LiveMic storage (zero runtime storage permissions required).
 */
class LiveMicWavRecorder(private val context: Context) {

    private var raf: RandomAccessFile? = null
    private var activeFile: File? = null
    private var sampleRateHz = 48000
    private var totalPcmBytes = 0L
    private var byteScratch = ByteArray(4096)

    @Volatile
    var isRecording: Boolean = false
        private set

    fun recordingsDir(): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        return File(base, "LiveMic").apply { if (!exists()) mkdirs() }
    }

    @Synchronized
    fun start(sampleRate: Int): File? {
        stop()
        sampleRateHz = sampleRate.coerceIn(8000, 96000)
        totalPcmBytes = 0L
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(recordingsDir(), "EquiliserPro_LiveMic_$stamp.wav")
        return runCatching {
            val file = RandomAccessFile(outFile, "rw")
            // Reserve 44-byte RIFF/WAVE header (updated cleanly in stop()).
            file.write(ByteArray(44))
            raf = file
            activeFile = outFile
            isRecording = true
            outFile
        }.getOrNull()
    }

    @Synchronized
    fun writeFloatSamples(samples: FloatArray, count: Int) {
        val file = raf ?: return
        if (!isRecording || count <= 0) return
        val neededBytes = count * 2
        if (byteScratch.size < neededBytes) {
            byteScratch = ByteArray(neededBytes)
        }
        var outIdx = 0
        for (i in 0 until count) {
            val pcm = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            byteScratch[outIdx++] = (pcm and 0xFF).toByte()
            byteScratch[outIdx++] = ((pcm shr 8) and 0xFF).toByte()
        }
        runCatching {
            file.write(byteScratch, 0, neededBytes)
            totalPcmBytes += neededBytes
        }
    }

    @Synchronized
    fun stop(): File? {
        val file = raf
        val outFile = activeFile
        raf = null
        activeFile = null
        isRecording = false
        if (file == null || outFile == null) return null
        runCatching {
            writeWavHeader(file, sampleRateHz, channels = 1, bitsPerSample = 16, dataBytes = totalPcmBytes)
            file.close()
        }
        return if (outFile.exists() && totalPcmBytes > 0L) outFile else {
            outFile.delete()
            null
        }
    }

    fun listSavedRecordings(): List<LiveMicRecordingInfo> {
        return runCatching {
            recordingsDir().listFiles { f -> f.isFile && f.extension.equals("wav", true) }
                ?.sortedByDescending { it.lastModified() }
                ?.take(20)
                ?.map {
                    LiveMicRecordingInfo(
                        fileName = it.name,
                        absolutePath = it.absolutePath,
                        sizeBytes = it.length(),
                        lastModifiedMs = it.lastModified()
                    )
                }
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    fun deleteRecording(absolutePath: String): Boolean {
        val dirPath = recordingsDir().canonicalPath
        val target = File(absolutePath)
        val canonical = runCatching { target.canonicalPath }.getOrNull() ?: return false
        if (!canonical.startsWith(dirPath)) return false
        return target.delete()
    }

    private fun writeWavHeader(
        file: RandomAccessFile,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        dataBytes: Long
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val riffChunkSize = (36L + dataBytes).coerceAtMost(0xFFFFFFFFL).toInt()
        val dataChunkSize = dataBytes.coerceAtMost(0xFFFFFFFFL).toInt()

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('R'.code.toByte()); put('I'.code.toByte()); put('F'.code.toByte()); put('F'.code.toByte())
            putInt(riffChunkSize)
            put('W'.code.toByte()); put('A'.code.toByte()); put('V'.code.toByte()); put('E'.code.toByte())
            put('f'.code.toByte()); put('m'.code.toByte()); put('t'.code.toByte()); put(' '.code.toByte())
            putInt(16) // PCM subchunk size
            putShort(1) // AudioFormat = 1 (PCM)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put('d'.code.toByte()); put('a'.code.toByte()); put('t'.code.toByte()); put('a'.code.toByte())
            putInt(dataChunkSize)
        }.array()

        file.seek(0L)
        file.write(header)
    }
}
