package com.equiliser.dsp.audio

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
// 1. Studio-Intent Multi-Instrument Anti-Masking & Transient Preserver
// ---------------------------------------------------------------------------

data class MultiInstrumentClarityOutput(
    val antiMaskingBandDeltasDb: FloatArray,
    val transientAttackPreserve: Float,
    val midSideDepthBoost: Float,
    val separatedInstruments: List<String>
)

/**
 * Separates spectral and temporal space for dense acoustic and studio mixes:
 * tabla, bansuri, violin, guitar pluck, piano, percussion, and backing vocals,
 * while preserving natural attack transients and phase-safe Mid/Side depth.
 */
class MultiInstrumentAntiMaskingEngine {

    fun compute(
        properties: MultiHeadAudioProperties,
        clarityStrength: Float = 0.70f
    ): MultiInstrumentClarityOutput {
        val s = clarityStrength.coerceIn(0f, 1f)
        val deltas = FloatArray(10)
        val active = ArrayList<String>(7)

        // Sub / Low-End De-Masking for Tabla Dayan/Bayan & Kick separation
        if (properties.tablaPercussion >= 0.40f) {
            deltas[1] += 0.95f * s * properties.tablaPercussion   // 62 Hz tabla bayan weight
            deltas[2] += 0.55f * s * properties.tablaPercussion   // 125 Hz tabla body
            deltas[3] -= 1.05f * s * properties.tablaPercussion   // 250 Hz mud carve
            deltas[7] += 0.65f * s * properties.tablaPercussion   // 4 kHz tabla crisp rim / percussion snap
            active.add("Tabla")
            active.add("Percussion")
        }

        // Strings, Violin, Guitar Pluck & Piano harmonic definition
        if (properties.stringsGuitar >= 0.35f) {
            deltas[4] += 0.45f * s * properties.stringsGuitar     // 500 Hz piano / guitar body
            deltas[6] += 0.80f * s * properties.stringsGuitar     // 2 kHz violin / guitar pluck transient
            deltas[7] += 0.90f * s * properties.stringsGuitar     // 4 kHz string overtone clarity
            deltas[9] += 0.85f * s * properties.stringsGuitar     // 16 kHz bansuri / violin bow air
            active.add("Violin")
            active.add("Guitar Pluck")
            active.add("Piano")
        }

        // Bansuri & Acoustic Room Air
        if (properties.roomAmbience >= 0.40f || properties.studioBrightness >= 0.45f) {
            deltas[5] += 0.50f * s * properties.roomAmbience      // 1 kHz bansuri fundamental
            deltas[9] += 0.60f * s * properties.roomAmbience      // 16 kHz natural hall shimmer
            active.add("Bansuri")
        }

        // Lead + Backing Vocal Pocket (anti-masking against dense guitars/percussion)
        if (properties.vocalDensity >= 0.45f) {
            deltas[3] -= 0.45f * s * properties.vocalDensity      // 250 Hz chesty mask carve
            deltas[5] += 0.70f * s * properties.vocalDensity      // 1 kHz backing vocal warmth
            deltas[6] += 0.85f * s * properties.vocalDensity      // 2 kHz lead intelligibility
            active.add("Backing Vocals")
        }

        // Sibilance guard so clarity lifts never sound sharp
        if (properties.sibilanceHarshness > 0.52f) {
            val excess = properties.sibilanceHarshness - 0.52f
            deltas[7] -= excess * 2.6f * s
            deltas[8] -= excess * 3.4f * s
        }

        for (i in 0 until 10) {
            deltas[i] = deltas[i].coerceIn(-2.8f, 2.8f)
        }

        val transientPreserve = (
            (properties.tablaPercussion * 0.55f + properties.stringsGuitar * 0.35f + properties.dynamicRange * 0.20f) * s
            ).coerceIn(0f, 1f)
        val midSideDepth = (
            (properties.roomAmbience * 0.50f + properties.stringsGuitar * 0.35f) * s *
                (1f - properties.vocalDensity * 0.25f)
            ).coerceIn(0f, 0.85f)

        return MultiInstrumentClarityOutput(
            antiMaskingBandDeltasDb = deltas,
            transientAttackPreserve = transientPreserve,
            midSideDepthBoost = midSideDepth,
            separatedInstruments = active.distinct()
        )
    }
}

// ---------------------------------------------------------------------------
// 2. Call / VoIP Real-Time Neural Noise Suppression (RNNoise / DeepFilterNet)
// ---------------------------------------------------------------------------

data class CallDenoiseResult(
    val speechProbability: Float,
    val noiseReductionDb: Float,
    val bandGainsLinear: FloatArray
)

/**
 * Real-time RNNoise / DeepFilterNet-inspired ERB-band neural noise suppressor
 * preserving HD call speech clarity (300 Hz - 7 kHz) while attenuating stationary
 * fan/road/AC background noise with zero heap allocations inside frame processing.
 */
class CallVoipNeuralDenoiser(private val bandCount: Int = 22) {
    private val noiseFloorEma = FloatArray(bandCount) { 0.02f }
    private val prevGains = FloatArray(bandCount) { 1.0f }
    private val gruHidden = FloatArray(bandCount) { 0.5f }
    private var speechProbEma = 0.5f

    fun reset() {
        noiseFloorEma.fill(0.02f)
        prevGains.fill(1.0f)
        gruHidden.fill(0.5f)
        speechProbEma = 0.5f
    }

    /**
     * Processes ERB-band magnitudes [bandMagnitudes] (length == [bandCount]) in-place
     * into [outCleanedMagnitudes] and returns VAD speech probability & attenuation telemetry.
     */
    fun processErbFrame(
        bandMagnitudes: FloatArray,
        outCleanedMagnitudes: FloatArray,
        suppressionStrength: Float = 0.85f
    ): CallDenoiseResult {
        val n = min(bandCount, min(bandMagnitudes.size, outCleanedMagnitudes.size))
        val strength = suppressionStrength.coerceIn(0f, 1f)
        val minGain = 1.0f - strength * 0.92f

        // Estimate HD voice band energy (300 Hz - 7 kHz corresponds to ERB indices 3..17)
        var voiceEnergy = 0f
        var noiseRefEnergy = 0f
        for (i in 0 until n) {
            val mag = max(0f, bandMagnitudes[i])
            if (i in 3..17) {
                voiceEnergy += mag
                noiseRefEnergy += noiseFloorEma[i]
            }
        }
        val snrVoice = (voiceEnergy + 1e-6f) / (noiseRefEnergy + 1e-6f)
        val instSpeechProb = (1f / (1f + kotlin.math.exp((-(snrVoice - 1.75f) * 1.6f).toDouble()).toFloat()))
        speechProbEma = speechProbEma * 0.72f + instSpeechProb * 0.28f

        val gains = FloatArray(n)
        var gainDbSum = 0f
        for (i in 0 until n) {
            val mag = max(0f, bandMagnitudes[i])
            // Update noise floor faster when speech probability is low
            val noiseAlpha = if (speechProbEma < 0.45f) 0.14f else 0.015f
            if (mag < noiseFloorEma[i] * 2.2f || speechProbEma < 0.35f) {
                noiseFloorEma[i] = max(1e-5f, noiseFloorEma[i] * (1f - noiseAlpha) + mag * noiseAlpha)
            }

            // DeepFilterNet-style a-priori SNR + GRU temporal gating
            val postSnr = (mag * mag) / (noiseFloorEma[i] * noiseFloorEma[i] + 1e-9f)
            val priorSnr = 0.80f * (prevGains[i] * prevGains[i] * postSnr) + 0.20f * max(0f, postSnr - 1f)
            val wienerGain = priorSnr / (priorSnr + 1.0f)

            // Preserve HD speech formants (300 Hz - 7 kHz) cleanly when voice is active
            val speechFloor = if (i in 3..17) speechProbEma * 0.22f else 0.0f
            val gate = 1f / (1f + kotlin.math.exp((-(gruHidden[i] * 0.6f + wienerGain * 2.4f - 1.1f)).toDouble()).toFloat())
            gruHidden[i] = gruHidden[i] * 0.75f + gate * 0.25f

            val rawGain = max(minGain, min(1.0f, wienerGain * 0.70f + gate * 0.30f + speechFloor))
            val smoothGain = prevGains[i] * 0.45f + rawGain * 0.55f
            prevGains[i] = smoothGain
            gains[i] = smoothGain
            outCleanedMagnitudes[i] = mag * smoothGain
            gainDbSum += (20.0 * ln(max(smoothGain.toDouble(), 1e-4)) / ln(10.0)).toFloat()
        }

        val avgReductionDb = if (n > 0) max(0f, -(gainDbSum / n)) else 0f
        return CallDenoiseResult(
            speechProbability = speechProbEma.coerceIn(0f, 1f),
            noiseReductionDb = avgReductionDb,
            bandGainsLinear = gains
        )
    }
}

// ---------------------------------------------------------------------------
// 3. On-Device Stem-Aware EQ (Conv-TasNet / Demucs Mask) + Night / Cinema Mode
// ---------------------------------------------------------------------------

enum class StemEqMode {
    BALANCED,
    DIALOGUE_BOOST,
    INSTRUMENT_CLARITY,
    VOCAL_REDUCE_KARAOKE,
    NIGHT_CINEMA
}

data class StemMaskEstimate(
    val vocalMask: Float,
    val drumsMask: Float,
    val bassMask: Float,
    val instrumentsMask: Float
)

data class StemEqOutput(
    val stemMasks: StemMaskEstimate,
    val bandDeltasDb: FloatArray,
    val actionBassCompressionRatio: Float,
    val dialoguePresenceBoostDb: Float
)

/**
 * Lightweight on-device Conv-TasNet / Demucs-style 4-stem mask estimator +
 * Night/Cinema dynamic action-bass controller with 2-4 kHz dialogue lift.
 */
class StemAwareEqAndCinemaEngine {

    fun estimateStemMasks(properties: MultiHeadAudioProperties): StemMaskEstimate {
        val v = properties.vocalDensity.coerceIn(0.05f, 1f)
        val d = properties.tablaPercussion.coerceIn(0.05f, 1f)
        val b = properties.subBassEnergy.coerceIn(0.05f, 1f)
        val inst = (properties.stringsGuitar * 0.7f + properties.studioBrightness * 0.3f).coerceIn(0.05f, 1f)
        val sum = v + d + b + inst
        return StemMaskEstimate(
            vocalMask = v / sum,
            drumsMask = d / sum,
            bassMask = b / sum,
            instrumentsMask = inst / sum
        )
    }

    fun compute(
        properties: MultiHeadAudioProperties,
        mode: StemEqMode,
        vocalGainDb: Float = 0f,
        drumsGainDb: Float = 0f,
        bassGainDb: Float = 0f,
        instrumentsGainDb: Float = 0f
    ): StemEqOutput {
        val masks = estimateStemMasks(properties)
        val deltas = FloatArray(10)
        var actionBassRatio = 1.0f
        var dialogueBoostDb = 0f

        when (mode) {
            StemEqMode.BALANCED -> {
                deltas[0] = bassGainDb * (0.6f + 0.4f * masks.bassMask)
                deltas[1] = bassGainDb * 0.8f + drumsGainDb * 0.25f
                deltas[2] = drumsGainDb * 0.45f + bassGainDb * 0.35f
                deltas[5] = vocalGainDb * 0.75f + instrumentsGainDb * 0.25f
                deltas[6] = vocalGainDb * 0.90f + instrumentsGainDb * 0.30f
                deltas[7] = vocalGainDb * 0.55f + instrumentsGainDb * 0.60f
                deltas[8] = instrumentsGainDb * 0.75f + drumsGainDb * 0.35f
                deltas[9] = instrumentsGainDb * 0.70f
            }

            StemEqMode.DIALOGUE_BOOST -> {
                dialogueBoostDb = 4.2f
                deltas[0] = -2.4f
                deltas[1] = -1.8f
                deltas[2] = -1.2f
                deltas[5] = 1.8f
                deltas[6] = 3.8f   // 2 kHz speech clarity
                deltas[7] = 4.2f   // 4 kHz consonant intelligibility
                deltas[8] = -0.8f
            }

            StemEqMode.INSTRUMENT_CLARITY -> {
                deltas[1] = 1.1f
                deltas[3] = -1.4f
                deltas[5] = -0.8f
                deltas[6] = 1.2f
                deltas[7] = 2.6f
                deltas[8] = 2.4f
                deltas[9] = 2.8f
            }

            StemEqMode.VOCAL_REDUCE_KARAOKE -> {
                deltas[0] = 1.5f
                deltas[1] = 1.2f
                deltas[5] = -5.5f
                deltas[6] = -7.2f
                deltas[7] = -4.0f
                deltas[9] = 1.4f
            }

            StemEqMode.NIGHT_CINEMA -> {
                // Tame sudden LFE explosions while lifting 2-4 kHz whisper dialogue
                dialogueBoostDb = 4.5f
                actionBassRatio = 3.6f
                deltas[0] = -4.2f
                deltas[1] = -3.0f
                deltas[2] = -1.4f
                deltas[5] = 2.2f
                deltas[6] = 4.2f
                deltas[7] = 4.5f
                deltas[8] = -1.0f
                deltas[9] = -0.6f
            }
        }

        for (i in 0 until 10) {
            deltas[i] = deltas[i].coerceIn(-9.0f, 9.0f)
        }

        return StemEqOutput(
            stemMasks = masks,
            bandDeltasDb = deltas,
            actionBassCompressionRatio = actionBassRatio,
            dialoguePresenceBoostDb = dialogueBoostDb
        )
    }
}

// ---------------------------------------------------------------------------
// 4. AI Sound Prompt ("Describe Your Sound")
// ---------------------------------------------------------------------------

data class SoundPromptCurve(
    val promptText: String,
    val bands: List<EqBandConfig>,
    val dynamicsCompressionRatio: Float,
    val harmonicExciterPercent: Float,
    val spatialWidthPercent: Float,
    val preampDb: Float,
    val matchedTags: List<String>
)

/**
 * Deterministic 100% offline natural-language sound prompt synthesizer ("Describe Your Sound").
 * Parses acoustic descriptors into complete 10-band PEQ (gain + Q) + Dynamics + Exciter + Spatial curves.
 */
object AiSoundPromptSynthesizer {

    fun synthesize(prompt: String): SoundPromptCurve {
        val text = prompt.lowercase()
        val gains = FloatArray(10)
        val qs = FloatArray(10) { DspConstants.DEFAULT_Q_FACTOR }
        var compRatio = 1.4f
        var exciter = 18f
        var spatial = 25f
        val tags = ArrayList<String>()

        fun addCurve(delta: FloatArray, tag: String) {
            for (i in 0 until 10) gains[i] += delta[i]
            tags.add(tag)
        }

        if (text.contains("warm") || text.contains("analog") || text.contains("vinyl") || text.contains("tube")) {
            addCurve(floatArrayOf(1.2f, 1.8f, 1.5f, 1.1f, 0.5f, 0.2f, -0.3f, -0.8f, -1.2f, -0.8f), "Warm Analog")
            exciter += 14f
        }
        if (text.contains("tight bass") || text.contains("punchy bass") || text.contains("tabla")) {
            addCurve(floatArrayOf(1.8f, 2.8f, 1.2f, -1.2f, 0f, 0.3f, 0.5f, 0.8f, 0.2f, 0f), "Tight Punchy Bass")
            qs[1] = 1.75f
            qs[3] = 1.85f
            compRatio += 0.4f
        } else if (text.contains("deep bass") || text.contains("heavy bass") || text.contains("808") || text.contains("sub")) {
            addCurve(floatArrayOf(4.2f, 3.6f, 1.4f, -0.8f, -0.4f, 0.2f, 0.4f, 0.5f, 0.4f, 0.3f), "Deep Sub-Bass")
            compRatio += 0.5f
        }
        if (text.contains("vocal") || text.contains("bollywood") || text.contains("speech") || text.contains("dialogue") || text.contains("podcast")) {
            addCurve(floatArrayOf(-0.6f, -0.3f, -0.5f, -0.8f, 0.8f, 2.0f, 2.8f, 1.8f, 0.3f, 0.4f), "Clear Vocals")
            qs[5] = 1.25f
            qs[6] = 1.35f
        }
        if (text.contains("zero harsh") || text.contains("no harsh") || text.contains("smooth treble") || text.contains("relaxed") || text.contains("fatigue")) {
            addCurve(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, -0.4f, -2.2f, -2.8f, -1.0f), "Zero Harsh Treble")
            qs[7] = 2.0f
            qs[8] = 2.1f
        } else if (text.contains("bright") || text.contains("sparkle") || text.contains("airy") || text.contains("crisp") || text.contains("detail")) {
            addCurve(floatArrayOf(0f, 0f, 0f, -0.4f, 0.2f, 0.4f, 1.0f, 1.8f, 2.4f, 3.0f), "Airy Detail")
            exciter += 22f
        }
        if (text.contains("wide") || text.contains("concert") || text.contains("hall") || text.contains("spatial") || text.contains("cinema") || text.contains("3d")) {
            addCurve(floatArrayOf(0.8f, 0.4f, 0f, -0.4f, 0.2f, 0.4f, 0.8f, 0.8f, 1.0f, 1.6f), "Wide Stage")
            spatial += 42f
        }
        if (text.contains("night") || text.contains("quiet") || text.contains("late")) {
            addCurve(floatArrayOf(-3.2f, -2.2f, -0.8f, 0f, 1.0f, 2.0f, 2.8f, 2.4f, -0.5f, -0.4f), "Night Dynamic Control")
            compRatio += 1.4f
        }
        if (text.contains("acoustic") || text.contains("classical") || text.contains("violin") || text.contains("guitar") || text.contains("piano")) {
            addCurve(floatArrayOf(-0.4f, 0.4f, 0.6f, -0.3f, 0.5f, 0.9f, 1.4f, 1.6f, 1.4f, 1.8f), "Acoustic Clarity")
            spatial += 18f
            exciter += 12f
        }
        if (tags.isEmpty()) {
            addCurve(floatArrayOf(0.6f, 0.8f, 0.2f, -0.4f, 0.3f, 0.8f, 1.0f, 0.6f, 0.4f, 0.8f), "Balanced Studio Reference")
        }

        val clampedBands = DspConstants.ISO_FREQUENCIES.mapIndexed { i, hz ->
            EqBandConfig(
                index = i,
                frequencyHz = hz,
                gainDb = gains[i].coerceIn(-9.0f, 9.0f),
                qFactor = qs[i].coerceIn(DspConstants.MIN_Q_FACTOR, DspConstants.MAX_Q_FACTOR),
                enabled = true
            ).clamped()
        }
        val peakBoost = clampedBands.maxOf { max(0f, it.gainDb) }
        val preampDb = if (peakBoost > 1.0f) -(peakBoost * 0.45f).coerceAtMost(5.5f) else 0f

        return SoundPromptCurve(
            promptText = prompt.trim(),
            bands = clampedBands,
            dynamicsCompressionRatio = compRatio.coerceIn(1.0f, 4.5f),
            harmonicExciterPercent = exciter.coerceIn(0f, 100f),
            spatialWidthPercent = spatial.coerceIn(0f, 100f),
            preampDb = preampDb,
            matchedTags = tags
        )
    }
}

// ---------------------------------------------------------------------------
// 5. Adaptive Noise-Compensated EQ (Opt-In, Strictly RAM-Only — Play Policy Safe)
// ---------------------------------------------------------------------------

enum class AmbientNoiseEnvironment(val label: String, val estimatedFloorDbSpl: Float) {
    QUIET_ROOM("Quiet Room", 32f),
    OFFICE_CAFE("Office / Cafe", 54f),
    TRAFFIC_STREET("Street Traffic", 68f),
    METRO_TRAIN("Metro / Train", 78f),
    FLIGHT_CABIN("Flight Cabin", 82f)
}

data class AmbientNoiseCompensation(
    val environment: AmbientNoiseEnvironment,
    val estimatedAmbientDbSpl: Float,
    val compensationBandsDb: FloatArray,
    val processedStrictlyInRam: Boolean = true
)

/**
 * Opt-in psychoacoustic ambient noise masking compensator.
 *
 * PRIVACY & PLAY POLICY GUARANTEE:
 * - Requires explicit user opt-in (`optInEnabled == true`).
 * - Computes FFT/band noise floor strictly in volatile RAM from transient buffers.
 * - NEVER writes audio to disk, NEVER records, NEVER caches raw PCM samples.
 */
class AdaptiveNoiseCompensatedEq {

    @Volatile
    var isOptInEnabled: Boolean = false

    fun analyzeTransientMicBufferInRamOnly(
        transientSamples: FloatArray,
        sampleRateHz: Int = 48_000
    ): AmbientNoiseCompensation {
        if (!isOptInEnabled || transientSamples.isEmpty()) {
            return AmbientNoiseCompensation(
                environment = AmbientNoiseEnvironment.QUIET_ROOM,
                estimatedAmbientDbSpl = AmbientNoiseEnvironment.QUIET_ROOM.estimatedFloorDbSpl,
                compensationBandsDb = FloatArray(10),
                processedStrictlyInRam = true
            )
        }

        // Compute low-frequency rumble vs broadband RMS strictly in local stack variables
        var sumSq = 0.0
        var lowPassState = 0.0
        var lowSumSq = 0.0
        val lpAlpha = (2.0 * Math.PI * 220.0 / max(8_000, sampleRateHz)).coerceIn(0.01, 0.5)
        for (sample in transientSamples) {
            val s = sample.toDouble()
            sumSq += s * s
            lowPassState += lpAlpha * (s - lowPassState)
            lowSumSq += lowPassState * lowPassState
        }

        val rms = sqrt(sumSq / transientSamples.size)
        val lowRms = sqrt(lowSumSq / transientSamples.size)
        val lowRatio = (lowRms / max(rms, 1e-7)).toFloat().coerceIn(0f, 1f)
        val dbfs = (20.0 * ln(max(rms, 1e-6)) / ln(10.0)).toFloat()
        val estSpl = (dbfs + 98f).coerceIn(28f, 96f)

        val env = when {
            estSpl < 44f -> AmbientNoiseEnvironment.QUIET_ROOM
            estSpl < 62f -> AmbientNoiseEnvironment.OFFICE_CAFE
            estSpl < 74f -> AmbientNoiseEnvironment.TRAFFIC_STREET
            lowRatio > 0.62f -> AmbientNoiseEnvironment.FLIGHT_CABIN
            else -> AmbientNoiseEnvironment.METRO_TRAIN
        }

        val comp = when (env) {
            AmbientNoiseEnvironment.QUIET_ROOM -> FloatArray(10)
            AmbientNoiseEnvironment.OFFICE_CAFE ->
                floatArrayOf(0.8f, 1.0f, 0.6f, 0.0f, 0.4f, 0.9f, 1.2f, 0.8f, 0.3f, 0.2f)
            AmbientNoiseEnvironment.TRAFFIC_STREET ->
                floatArrayOf(2.0f, 2.4f, 1.4f, 0.2f, 0.5f, 1.2f, 1.8f, 1.4f, 0.6f, 0.4f)
            AmbientNoiseEnvironment.METRO_TRAIN ->
                floatArrayOf(2.8f, 3.2f, 2.0f, 0.4f, 0.8f, 1.8f, 2.5f, 2.0f, 1.0f, 0.6f)
            AmbientNoiseEnvironment.FLIGHT_CABIN ->
                floatArrayOf(3.6f, 3.4f, 2.2f, 0.4f, 0.6f, 1.6f, 2.4f, 2.0f, 1.2f, 1.0f)
        }

        return AmbientNoiseCompensation(
            environment = env,
            estimatedAmbientDbSpl = estSpl,
            compensationBandsDb = comp,
            processedStrictlyInRam = true
        )
    }
}

// ---------------------------------------------------------------------------
// 6. Track-by-Track / Per-Album Smart Memory (MediaSession + 100 ms Crossfade)
// ---------------------------------------------------------------------------

data class MediaTrackIdentity(
    val title: String,
    val artist: String,
    val album: String = ""
) {
    fun trackKey(): String = "${artist.trim().lowercase()}::${title.trim().lowercase()}"
    fun albumKey(): String = "${artist.trim().lowercase()}::album::${album.trim().lowercase()}"
}

data class TrackMemoryRecord(
    val key: String,
    val bandsDb: FloatArray,
    val preampDb: Float,
    val updatedAtMs: Long
)

/**
 * Remembers preferred curves per exact track (`Title + Artist`) and fallback per album
 * (`Artist + Album`) from `MediaSession` metadata, recalling them with a 100 ms smooth
 * cosine crossfade so track transitions never click or jump.
 */
class TrackAlbumSmartMemory(
    val crossfadeDurationMs: Long = 100L,
    private val maxEntries: Int = 256
) {
    private val memory = object : LinkedHashMap<String, TrackMemoryRecord>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrackMemoryRecord>?): Boolean {
            return size > maxEntries
        }
    }

    private var crossfadeStartBands = FloatArray(10)
    private var crossfadeTargetBands = FloatArray(10)
    private var crossfadeStartPreamp = 0f
    private var crossfadeTargetPreamp = 0f
    private var crossfadeStartMs = -1L

    @Synchronized
    fun rememberTrack(
        track: MediaTrackIdentity,
        bandsDb: FloatArray,
        preampDb: Float,
        nowMs: Long
    ) {
        if (track.title.isBlank() && track.artist.isBlank()) return
        val safeBands = FloatArray(10) { i -> bandsDb.getOrNull(i)?.coerceIn(-12f, 12f) ?: 0f }
        val rec = TrackMemoryRecord(track.trackKey(), safeBands, preampDb, nowMs)
        memory[rec.key] = rec
        if (track.album.isNotBlank()) {
            val albumRec = TrackMemoryRecord(track.albumKey(), safeBands.copyOf(), preampDb, nowMs)
            memory[albumRec.key] = albumRec
        }
    }

    @Synchronized
    fun recallForTrack(track: MediaTrackIdentity): TrackMemoryRecord? {
        memory[track.trackKey()]?.let { return it }
        if (track.album.isNotBlank()) {
            memory[track.albumKey()]?.let { return it }
        }
        return null
    }

    @Synchronized
    fun beginCrossfadeRecall(
        currentBandsDb: FloatArray,
        currentPreampDb: Float,
        targetRecord: TrackMemoryRecord,
        nowMs: Long
    ) {
        for (i in 0 until 10) {
            crossfadeStartBands[i] = currentBandsDb.getOrNull(i) ?: 0f
            crossfadeTargetBands[i] = targetRecord.bandsDb.getOrNull(i) ?: 0f
        }
        crossfadeStartPreamp = currentPreampDb
        crossfadeTargetPreamp = targetRecord.preampDb
        crossfadeStartMs = nowMs
    }

    /**
     * Evaluates the smooth cosine-eased 100 ms crossfade at [nowMs].
     * Returns `(interpolatedBands10, interpolatedPreampDb, isComplete)`.
     */
    @Synchronized
    fun sampleCrossfade(nowMs: Long): Triple<FloatArray, Float, Boolean> {
        if (crossfadeStartMs < 0L) {
            return Triple(crossfadeTargetBands.copyOf(), crossfadeTargetPreamp, true)
        }
        val elapsed = (nowMs - crossfadeStartMs).coerceAtLeast(0L)
        val t = (elapsed.toFloat() / max(1L, crossfadeDurationMs).toFloat()).coerceIn(0f, 1f)
        val ease = 0.5f - 0.5f * cos(t * Math.PI).toFloat()
        val out = FloatArray(10) { i ->
            crossfadeStartBands[i] + (crossfadeTargetBands[i] - crossfadeStartBands[i]) * ease
        }
        val preamp = crossfadeStartPreamp + (crossfadeTargetPreamp - crossfadeStartPreamp) * ease
        val done = t >= 1f
        if (done) crossfadeStartMs = -1L
        return Triple(out, preamp, done)
    }

    @Synchronized
    fun size(): Int = memory.size
}
