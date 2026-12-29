package com.equiliser.dsp.ecosystem

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.EqStageMode
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.roundToInt

/**
 * Compact QR Code `.eqpro` v2 Codec + Pure-Kotlin ISO/IEC 18004 QR Code Matrix Generator.
 * - Produces compact deflated payloads (`EQQR2:<b64url>.<crc8hex>`) ideal for fast phone-to-phone
 *   and phone-to-Mac/Windows QR scanning.
 * - Zero external binary dependencies (pure JVM/Kotlin, works seamlessly in Android + JUnit tests).
 */
object QrEqProCodec {

    private const val PREFIX_V2 = "EQQR2:"
    private val gson = Gson()

    data class CompactQrPresetPayload(
        @SerializedName("v") val version: Int = 2,
        @SerializedName("n") val name: String,
        @SerializedName("s") val subtitle: String = "",
        @SerializedName("g") val gainsTenths: List<Int>,
        @SerializedName("q") val qsHundredths: List<Int>,
        @SerializedName("p") val preampTenths: Int = 0,
        @SerializedName("ap") val autoPreamp: Boolean = true,
        @SerializedName("bb") val bassBoost: Int = 0,
        @SerializedName("vt") val virtualizer: Int = 0,
        @SerializedName("vb") val volumeBoostTenths: Int = 0,
        @SerializedName("hp") val highPassHz: Int = 0,
        @SerializedName("nm") val nightMode: Boolean = false
    )

    fun encodePresetToQrString(preset: EqPreset): String {
        val compact = CompactQrPresetPayload(
            version = 2,
            name = preset.name.trim().take(36).ifEmpty { "Shared Preset" },
            subtitle = preset.subtitle.trim().take(60),
            gainsTenths = (0 until 10).map { idx ->
                val g = preset.bands.getOrNull(idx)?.gainDb ?: 0f
                (g.coerceIn(DspConstants.MIN_BAND_GAIN_DB, DspConstants.MAX_BAND_GAIN_DB) * 10f).roundToInt()
            },
            qsHundredths = (0 until 10).map { idx ->
                val q = preset.bands.getOrNull(idx)?.qFactor ?: DspConstants.DEFAULT_Q_FACTOR
                (q.coerceIn(DspConstants.MIN_Q_FACTOR, DspConstants.MAX_Q_FACTOR) * 100f).roundToInt()
            },
            preampTenths = (preset.preampDb.coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB) * 10f).roundToInt(),
            autoPreamp = preset.autoPreamp,
            bassBoost = preset.bassBoostPercent.coerceIn(0f, 100f).roundToInt(),
            virtualizer = preset.virtualizerPercent.coerceIn(0f, 100f).roundToInt(),
            volumeBoostTenths = (preset.volumeBoostDb.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB) * 10f).roundToInt(),
            highPassHz = preset.highPassHz.coerceIn(0f, 200f).roundToInt(),
            nightMode = preset.nightModeEnabled
        )
        val rawJson = gson.toJson(compact).toByteArray(StandardCharsets.UTF_8)
        val deflated = deflate(rawJson)
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(deflated)
        val crcHex = computeCrcHex(rawJson)
        return "$PREFIX_V2$b64.$crcHex"
    }

    fun decodeQrStringToPreset(rawInput: String): Result<EqPreset> = runCatching {
        val trimmed = rawInput.trim()
        require(trimmed.startsWith(PREFIX_V2)) { "Unsupported QR preset prefix (expected $PREFIX_V2)" }
        val body = trimmed.removePrefix(PREFIX_V2)
        val dotIdx = body.lastIndexOf('.')
        require(dotIdx > 0 && dotIdx < body.length - 1) { "Missing CRC-32 checksum delimiter" }
        val b64Part = body.substring(0, dotIdx)
        val expectedCrc = body.substring(dotIdx + 1).lowercase()

        val compressed = Base64.getUrlDecoder().decode(b64Part)
        val rawJsonBytes = inflate(compressed, maxBytes = 16_384)
        val actualCrc = computeCrcHex(rawJsonBytes)
        require(actualCrc == expectedCrc) { "QR preset CRC-32 integrity check failed" }

        val jsonText = String(rawJsonBytes, StandardCharsets.UTF_8)
        val compact = gson.fromJson(jsonText, CompactQrPresetPayload::class.java)
            ?: throw IllegalArgumentException("Empty QR preset payload")
        require(compact.gainsTenths.size == 10) { "QR preset must contain 10 EQ bands" }

        val bands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, hz ->
            val gainDb = (compact.gainsTenths.getOrElse(idx) { 0 } / 10f)
                .coerceIn(DspConstants.MIN_BAND_GAIN_DB, DspConstants.MAX_BAND_GAIN_DB)
            val q = (compact.qsHundredths.getOrElse(idx) { 141 } / 100f)
                .coerceIn(DspConstants.MIN_Q_FACTOR, DspConstants.MAX_Q_FACTOR)
            EqBandConfig(
                index = idx,
                frequencyHz = hz,
                gainDb = gainDb,
                qFactor = q,
                enabled = true
            ).clamped()
        }

        EqPreset(
            id = "qr_" + UUID.randomUUID().toString().take(8),
            name = compact.name.trim().ifEmpty { "QR Shared Preset" },
            subtitle = compact.subtitle.trim().ifEmpty { "Imported via QR .eqpro transfer" },
            category = "Custom",
            isBuiltIn = false,
            bands = bands,
            preampDb = (compact.preampTenths / 10f).coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
            autoPreamp = compact.autoPreamp,
            bassBoostPercent = compact.bassBoost.toFloat().coerceIn(0f, 100f),
            virtualizerPercent = compact.virtualizer.toFloat().coerceIn(0f, 100f),
            nightModeEnabled = compact.nightMode,
            volumeBoostDb = (compact.volumeBoostTenths / 10f).coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB),
            highPassHz = compact.highPassHz.toFloat().coerceIn(0f, 200f),
            limiterEnabled = true,
            mbcEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        )
    }

    private fun computeCrcHex(bytes: ByteArray): String {
        val crc = CRC32().apply { update(bytes) }.value
        return String.format(java.util.Locale.US, "%08x", crc)
    }

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(512)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count <= 0) break
                out.write(buf, 0, count)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(input: ByteArray, maxBytes: Int): ByteArray {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(512)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                }
                if (out.size() + count > maxBytes) {
                    throw IllegalArgumentException("Inflated QR payload exceeds safety limit")
                }
                out.write(buf, 0, count)
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    fun generateQrMatrixForPreset(preset: EqPreset): QrMatrix {
        val payload = encodePresetToQrString(preset)
        return QrMatrixGenerator.encode(payload)
    }
}

data class QrMatrix(
    val version: Int,
    val size: Int,
    val modules: BooleanArray
) {
    fun get(x: Int, y: Int): Boolean = modules[y * size + x]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrMatrix) return false
        return version == other.version && size == other.size && modules.contentEquals(other.modules)
    }

    override fun hashCode(): Int {
        var r = version
        r = 31 * r + size
        r = 31 * r + modules.contentHashCode()
        return r
    }
}

/**
 * Standards-compliant ISO/IEC 18004 QR Code Encoder (Byte Mode, Error Correction Level L, Versions 1..14).
 * Implements full Reed-Solomon GF(256) ECC, multi-block interleaving, alignment patterns,
 * 8-mask penalty scoring, BCH format information, and Golay version information.
 */
object QrMatrixGenerator {

    private data class VersionSpec(
        val version: Int,
        val totalCodewords: Int,
        val ecPerBlock: Int,
        val numBlocks: Int
    )

    // ISO/IEC 18004 Table 9 — Error Correction Level L, Versions 1..14 (supports up to 458 bytes)
    private val VERSION_SPECS_L = listOf(
        VersionSpec(1, 26, 7, 1),
        VersionSpec(2, 44, 10, 1),
        VersionSpec(3, 70, 15, 1),
        VersionSpec(4, 100, 20, 1),
        VersionSpec(5, 134, 26, 1),
        VersionSpec(6, 172, 18, 2),
        VersionSpec(7, 196, 20, 2),
        VersionSpec(8, 242, 24, 2),
        VersionSpec(9, 292, 30, 2),
        VersionSpec(10, 346, 18, 4),
        VersionSpec(11, 404, 20, 4),
        VersionSpec(12, 466, 24, 4),
        VersionSpec(13, 532, 26, 4),
        VersionSpec(14, 581, 30, 4)
    )

    private val ALIGNMENT_CENTERS: Map<Int, IntArray> = mapOf(
        1 to intArrayOf(),
        2 to intArrayOf(6, 18),
        3 to intArrayOf(6, 22),
        4 to intArrayOf(6, 26),
        5 to intArrayOf(6, 30),
        6 to intArrayOf(6, 34),
        7 to intArrayOf(6, 22, 38),
        8 to intArrayOf(6, 24, 42),
        9 to intArrayOf(6, 26, 46),
        10 to intArrayOf(6, 28, 50),
        11 to intArrayOf(6, 30, 54),
        12 to intArrayOf(6, 32, 58),
        13 to intArrayOf(6, 34, 62),
        14 to intArrayOf(6, 26, 46, 66)
    )

    fun encode(text: String): QrMatrix {
        val dataBytes = text.toByteArray(StandardCharsets.UTF_8)
        val spec = VERSION_SPECS_L.firstOrNull { s ->
            val dataCap = s.totalCodewords - s.ecPerBlock * s.numBlocks
            val charCountBits = if (s.version <= 9) 8 else 16
            val neededBits = 4 + charCountBits + dataBytes.size * 8
            (neededBits + 7) / 8 <= dataCap
        } ?: throw IllegalArgumentException("QR payload too large (${dataBytes.size} bytes, max 458 bytes)")

        val dataCap = spec.totalCodewords - spec.ecPerBlock * spec.numBlocks
        val bits = BitBuffer()
        bits.append(0b0100, 4) // Byte mode
        bits.append(dataBytes.size, if (spec.version <= 9) 8 else 16)
        for (b in dataBytes) {
            bits.append(b.toInt() and 0xFF, 8)
        }
        val capBits = dataCap * 8
        val terminator = minOf(4, capBits - bits.length)
        bits.append(0, terminator)
        val padZero = (8 - (bits.length % 8)) % 8
        bits.append(0, padZero)
        var padToggle = true
        while (bits.length < capBits) {
            bits.append(if (padToggle) 0xEC else 0x11, 8)
            padToggle = !padToggle
        }

        val dataCodewords = bits.toByteArray()
        val interleaved = addEccAndInterleave(dataCodewords, spec)
        val size = spec.version * 4 + 17
        val modules = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)

        drawFunctionPatterns(spec.version, size, modules, isFunction)
        drawCodewords(interleaved, size, modules, isFunction)

        // Evaluate masks 0..7 and pick lowest penalty
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0 until 8) {
            applyMask(mask, size, modules, isFunction)
            drawFormatBits(mask, size, modules, isFunction)
            val penalty = computePenaltyScore(size, modules)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
            }
            applyMask(mask, size, modules, isFunction) // revert XOR
        }
        applyMask(bestMask, size, modules, isFunction)
        drawFormatBits(bestMask, size, modules, isFunction)

        return QrMatrix(version = spec.version, size = size, modules = modules)
    }

    private fun addEccAndInterleave(data: ByteArray, spec: VersionSpec): ByteArray {
        val numBlocks = spec.numBlocks
        val shortBlockLen = spec.totalCodewords / numBlocks
        val numShortBlocks = numBlocks - (spec.totalCodewords % numBlocks)
        val rsDiv = rsComputeDivisor(spec.ecPerBlock)

        val dataBlocks = ArrayList<ByteArray>(numBlocks)
        val eccBlocks = ArrayList<ByteArray>(numBlocks)
        var offset = 0
        for (i in 0 until numBlocks) {
            val blockDataLen = shortBlockLen - spec.ecPerBlock + if (i < numShortBlocks) 0 else 1
            val block = data.copyOfRange(offset, offset + blockDataLen)
            offset += blockDataLen
            dataBlocks.add(block)
            eccBlocks.add(rsComputeRemainder(block, rsDiv))
        }

        val result = ByteArrayOutputStream(spec.totalCodewords)
        val maxDataLen = dataBlocks.maxOf { it.size }
        for (i in 0 until maxDataLen) {
            for (b in dataBlocks) {
                if (i < b.size) result.write(b[i].toInt() and 0xFF)
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (e in eccBlocks) {
                result.write(e[i].toInt() and 0xFF)
            }
        }
        return result.toByteArray()
    }

    private fun rsMultiply(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z
    }

    private fun rsComputeDivisor(degree: Int): ByteArray {
        val result = ByteArray(degree)
        result[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in 0 until degree) {
                result[j] = rsMultiply(result[j].toInt() and 0xFF, root).toByte()
                if (j + 1 < degree) {
                    result[j] = ((result[j].toInt() and 0xFF) xor (result[j + 1].toInt() and 0xFF)).toByte()
                }
            }
            root = rsMultiply(root, 0x02)
        }
        return result
    }

    private fun rsComputeRemainder(data: ByteArray, divisor: ByteArray): ByteArray {
        val result = ByteArray(divisor.size)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor (result[0].toInt() and 0xFF)
            System.arraycopy(result, 1, result, 0, result.size - 1)
            result[result.size - 1] = 0
            for (i in divisor.indices) {
                result[i] = ((result[i].toInt() and 0xFF) xor rsMultiply(divisor[i].toInt() and 0xFF, factor)).toByte()
            }
        }
        return result
    }

    private fun drawFunctionPatterns(version: Int, size: Int, modules: BooleanArray, isFunc: BooleanArray) {
        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                modules[y * size + x] = dark
                isFunc[y * size + x] = true
            }
        }

        // Timing patterns
        for (i in 0 until size) {
            setFunc(6, i, i % 2 == 0)
            setFunc(i, 6, i % 2 == 0)
        }

        // 3 Finder patterns + separators
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunc(cx + dx, cy + dy, dist != 2 && dist != 4)
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        // Alignment patterns
        val centers = ALIGNMENT_CENTERS[version] ?: intArrayOf()
        for (i in centers.indices) {
            for (j in centers.indices) {
                val isCorner = (i == 0 && j == 0) ||
                    (i == 0 && j == centers.lastIndex) ||
                    (i == centers.lastIndex && j == 0)
                if (isCorner) continue
                val cx = centers[i]
                val cy = centers[j]
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunc(cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }

        // Reserve format bits & dark module
        drawFormatBits(0, size, modules, isFunc)

        // Version bits for versions >= 7
        if (version >= 7) {
            var rem = version
            for (i in 0 until 12) {
                rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
            }
            val bits = (version shl 12) or rem
            for (i in 0 until 18) {
                val dark = ((bits ushr i) and 1) != 0
                val a = size - 11 + (i % 3)
                val b = i / 3
                setFunc(a, b, dark)
                setFunc(b, a, dark)
            }
        }
    }

    private fun drawFormatBits(mask: Int, size: Int, modules: BooleanArray, isFunc: BooleanArray) {
        fun setFunc(x: Int, y: Int, dark: Boolean) {
            modules[y * size + x] = dark
            isFunc[y * size + x] = true
        }
        // EC Level L format indicator = 01 (1)
        val data = (0b01 shl 3) or (mask and 0x7)
        var rem = data
        for (i in 0 until 10) {
            rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) setFunc(8, i, ((bits ushr i) and 1) != 0)
        setFunc(8, 7, ((bits ushr 6) and 1) != 0)
        setFunc(8, 8, ((bits ushr 7) and 1) != 0)
        setFunc(7, 8, ((bits ushr 8) and 1) != 0)
        for (i in 9..14) setFunc(14 - i, 8, ((bits ushr i) and 1) != 0)

        for (i in 0..7) setFunc(size - 1 - i, 8, ((bits ushr i) and 1) != 0)
        for (i in 8..14) setFunc(8, size - 15 + i, ((bits ushr i) and 1) != 0)
        setFunc(8, size - 8, true) // fixed dark module
    }

    private fun drawCodewords(data: ByteArray, size: Int, modules: BooleanArray, isFunc: BooleanArray) {
        var bitIndex = 0
        val totalBits = data.size * 8
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                val upward = ((right + 1) and 2) == 0
                val y = if (upward) size - 1 - vert else vert
                for (j in 0..1) {
                    val x = right - j
                    if (!isFunc[y * size + x]) {
                        val dark = if (bitIndex < totalBits) {
                            ((data[bitIndex ushr 3].toInt() ushr (7 - (bitIndex and 7))) and 1) != 0
                        } else {
                            false
                        }
                        modules[y * size + x] = dark
                        bitIndex++
                    }
                }
            }
            right -= 2
        }
    }

    private fun applyMask(mask: Int, size: Int, modules: BooleanArray, isFunc: BooleanArray) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (isFunc[y * size + x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> ((x / 3) + (y / 2)) % 2 == 0
                    5 -> (x * y) % 2 + (x * y) % 3 == 0
                    6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                    7 -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                    else -> false
                }
                if (invert) modules[y * size + x] = !modules[y * size + x]
            }
        }
    }

    private fun computePenaltyScore(size: Int, modules: BooleanArray): Int {
        var penalty = 0
        // Adjacent modules in row/col
        for (y in 0 until size) {
            var runColor = modules[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runColor = modules[x]
            var runLen = 1
            for (y in 1 until size) {
                val c = modules[y * size + x]
                if (c == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = c
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        // 2x2 blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (c == modules[y * size + x + 1] &&
                    c == modules[(y + 1) * size + x] &&
                    c == modules[(y + 1) * size + x + 1]
                ) {
                    penalty += 3
                }
            }
        }
        return penalty
    }

    private class BitBuffer {
        private val bytes = ByteArrayOutputStream()
        private var currentByte = 0
        private var numBitsInCurrent = 0
        var length: Int = 0
            private set

        fun append(value: Int, bitCount: Int) {
            for (i in bitCount - 1 downTo 0) {
                currentByte = (currentByte shl 1) or ((value ushr i) and 1)
                numBitsInCurrent++
                length++
                if (numBitsInCurrent == 8) {
                    bytes.write(currentByte)
                    currentByte = 0
                    numBitsInCurrent = 0
                }
            }
        }

        fun toByteArray(): ByteArray {
            if (numBitsInCurrent > 0) {
                bytes.write(currentByte shl (8 - numBitsInCurrent))
                currentByte = 0
                numBitsInCurrent = 0
            }
            return bytes.toByteArray()
        }
    }
}
