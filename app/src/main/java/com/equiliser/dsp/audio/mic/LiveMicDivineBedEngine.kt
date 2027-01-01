package com.equiliser.dsp.audio.mic

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.equiliser.dsp.model.DivineBedPreset
import com.equiliser.dsp.model.DivineBedScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Snapshot of the Divine & Auditorium Stage Background Bed state for UI telemetry.
 */
data class DivineBedRuntimeState(
    val enabled: Boolean = false,
    val preset: DivineBedPreset = DivineBedPreset.SACRED_TANPURA,
    val scale: DivineBedScale = DivineBedScale.C,
    val volumePercent: Float = 22f,
    val autoDuckDepthDb: Float = 10f,
    val currentDuckGainDb: Float = 0f,
    val isDucking: Boolean = false,
    val isBlooming: Boolean = false,
    val customTrackLoaded: Boolean = false,
    val customTrackName: String = "",
    val customTrackLoading: Boolean = false,
    val customTrackError: String? = null,
    val isBedTestRunning: Boolean = false
)

/**
 * Immutable pre-decoded stereo loop buffer for SAF-imported local audio tracks.
 * Swapped atomically from Dispatchers.IO so the real-time audio thread never allocates or blocks.
 */
class DecodedStereoLoopBuffer(
    val interleavedStereo: FloatArray,
    val frameCount: Int,
    val sampleRateHz: Int,
    val displayName: String
)

/**
 * Zero-internet, zero-copyright, zero-GC procedural ambient stage bed synthesizer & custom loop player.
 *
 * All oscillator phases, harmonic envelopes, vocal-pocket biquad filter states, auto-ducking envelopes,
 * and fade ramps are pre-allocated on construction so `renderStereoBlock(...)` performs ZERO heap
 * allocations, ZERO locks, and ZERO I/O on the real-time audio thread.
 */
class LiveMicDivineBedEngine(
    private val sampleRateHz: Int = 48_000
) {
    // Atomic lock-free control parameters written from UI thread, read from audio thread
    @Volatile var enabled: Boolean = false
    @Volatile var preset: DivineBedPreset = DivineBedPreset.SACRED_TANPURA
    @Volatile var scale: DivineBedScale = DivineBedScale.C
    @Volatile var volumePercent: Float = 22f
    @Volatile var autoDuckDepthDb: Float = 10f
    @Volatile var bypassDuckingForTest: Boolean = false

    // Telemetry readbacks updated per block (lock-free volatile primitives)
    @Volatile var currentDuckGainDb: Float = 0f
        private set
    @Volatile var currentFadeGain: Float = 0f
        private set
    @Volatile var isDuckingActive: Boolean = false
        private set

    private val customLoopRef = AtomicReference<DecodedStereoLoopBuffer?>(null)
    private var customReadPos: Double = 0.0

    // Pre-allocated oscillator phases & envelope states (zero allocations in audio loop)
    private val oscPhases = DoubleArray(16)
    private val lfoPhases = DoubleArray(6)

    // Tanpura 4-string plucked cycle state (Pa - Sa' - Sa' - Sa)
    private var tanpuraClockSec: Double = 0.0
    private val tanpuraStringPhases = DoubleArray(4)
    private val tanpuraStringAgeSec = DoubleArray(4) { 10.0 }
    private var tanpuraLastPluckIdx: Int = -1

    // Bansuri & Temple Bell state
    private var bansuriBreathClockSec: Double = 0.0
    private var bellClockSec: Double = 0.0
    private var bellAgeSec: Double = 10.0
    private val bellPartialPhases = DoubleArray(4)

    // Santoor shimmer plucked note state
    private var santoorClockSec: Double = 0.0
    private var santoorStepIndex: Int = 0
    private val santoorVoiceFreqs = DoubleArray(4) { 261.63 }
    private val santoorVoicePhases = DoubleArray(4)
    private val santoorVoiceAgeSec = DoubleArray(4) { 10.0 }
    private val santoorVoicePan = FloatArray(4) { 0f }

    // Soft Piano / Story Bed chord progression state
    private var pianoClockSec: Double = 0.0
    private var pianoChordIdx: Int = 0
    private val pianoVoiceAgeSec = DoubleArray(4) { 10.0 }
    private val pianoVoicePhases = DoubleArray(4)

    // Pre-allocated Vocal Pocket EQ Carving biquads (-4.0 dB peaking scoop centered at 1150 Hz, Q=0.55)
    // Carves a smooth ~350 Hz – 3 kHz pocket so spoken/sung vocals sit effortlessly on top.
    private val pocketEqL = PreAllocatedBiquad()
    private val pocketEqR = PreAllocatedBiquad()

    // Gentle warmth low-pass filter (6.8 kHz) to keep bed velvety and non-fatiguing
    private val warmthLpfL = PreAllocatedBiquad()
    private val warmthLpfR = PreAllocatedBiquad()

    // Cinematic 0.45s fade-in / fade-out & auto-ducking envelopes (audible within <0.5s)
    private var fadeEnv: Float = 0f
    private var duckGainLin: Float = 1f
    private var silenceHoldSamples: Int = 0
    private var smoothedVolumeLin: Float = 0.28f

    // Precomputed constants
    private val srD: Double = sampleRateHz.coerceAtLeast(8_000).toDouble()
    private val twoPiOverSr: Double = (2.0 * PI) / srD
    private val fadeStepPerSample: Float = (1.0 / (0.45 * srD)).toFloat() // 0.45s responsive smooth fade
    private val duckAttackCoeff: Float = (1.0 - exp(-1.0 / (0.120 * srD))).toFloat() // ~120 ms attack
    private val duckReleaseCoeff: Float = (1.0 - exp(-1.0 / (0.900 * srD))).toFloat() // ~900 ms bloom release
    private val silenceBloomThresholdSamples: Int = (1.10 * srD).toInt() // >1.1s pause triggers bloom
    private val volSmoothCoeff: Float = (1.0 - exp(-1.0 / (0.045 * srD))).toFloat()

    // Raag Yaman / Bhupali harmonic ratios (Sa, Re, Ga, Pa, Dha, Sa')
    private val bhupaliRatios = doubleArrayOf(1.0, 1.125, 1.25, 1.5, 1.6667, 2.0, 2.25, 2.5)
    private val santoorPattern = intArrayOf(0, 3, 2, 5, 4, 3, 6, 5)
    private val pianoChordFreqs = arrayOf(
        doubleArrayOf(130.81, 196.00, 246.94, 329.63), // Cmaj7
        doubleArrayOf(110.00, 164.81, 220.00, 261.63), // Am7
        doubleArrayOf(174.61, 220.00, 261.63, 329.63), // Fmaj7
        doubleArrayOf(146.83, 196.00, 246.94, 293.66)  // G6/D
    )

    init {
        pocketEqL.configurePeaking(sampleRateHz.toDouble(), freqHz = 1150.0, q = 0.60, gainDb = -2.5)
        pocketEqR.configurePeaking(sampleRateHz.toDouble(), freqHz = 1150.0, q = 0.60, gainDb = -2.5)
        warmthLpfL.configureLowPass(sampleRateHz.toDouble(), freqHz = 7200.0, q = 0.707)
        warmthLpfR.configureLowPass(sampleRateHz.toDouble(), freqHz = 7200.0, q = 0.707)
    }

    fun isAudiblyActive(): Boolean = enabled || fadeEnv > 1e-4f

    fun hasCustomTrackLoaded(): Boolean = customLoopRef.get() != null

    fun currentCustomTrackName(): String = customLoopRef.get()?.displayName.orEmpty()

    fun setCustomLoopBuffer(buffer: DecodedStereoLoopBuffer?) {
        customLoopRef.set(buffer)
        customReadPos = 0.0
    }

    fun reset() {
        fadeEnv = 0f
        duckGainLin = 1f
        currentDuckGainDb = 0f
        currentFadeGain = 0f
        isDuckingActive = false
        silenceHoldSamples = 0
        customReadPos = 0.0
        oscPhases.fill(0.0)
        lfoPhases.fill(0.0)
        tanpuraStringPhases.fill(0.0)
        tanpuraStringAgeSec.fill(10.0)
        tanpuraClockSec = 0.0
        tanpuraLastPluckIdx = -1
        bansuriBreathClockSec = 0.0
        bellClockSec = 0.0
        bellAgeSec = 10.0
        bellPartialPhases.fill(0.0)
        santoorClockSec = 0.0
        santoorStepIndex = 0
        santoorVoicePhases.fill(0.0)
        santoorVoiceAgeSec.fill(10.0)
        pianoClockSec = 0.0
        pianoChordIdx = 0
        pianoVoicePhases.fill(0.0)
        pianoVoiceAgeSec.fill(10.0)
        pocketEqL.reset()
        pocketEqR.reset()
        warmthLpfL.reset()
        warmthLpfR.reset()
    }

    /**
     * Renders [frameCount] stereo interleaved float samples into [outStereo].
     *
     * Real-time audio thread safe: ZERO allocations, ZERO locks, ZERO I/O.
     *
     * @param outStereo pre-allocated stereo interleaved destination buffer (size >= frameCount * 2)
     * @param frameCount number of stereo frames to synthesize
     * @param isHumanSpeech Part 1 4-condition VAD speech confirmation flag for cinematic talk-over ducking
     * @return true if non-silent bed audio was written, false if engine is fully faded out & disabled
     */
    fun renderStereoBlock(
        outStereo: FloatArray,
        frameCount: Int,
        isHumanSpeech: Boolean
    ): Boolean {
        val frames = frameCount.coerceAtMost(outStereo.size / 2)
        if (frames <= 0) return false

        val isEnabledNow = enabled
        if (!isEnabledNow && fadeEnv <= 1e-5f) {
            for (i in 0 until frames * 2) outStereo[i] = 0f
            currentFadeGain = 0f
            currentDuckGainDb = 0f
            isDuckingActive = false
            return false
        }

        val activePreset = preset
        val tonicHz = scale.tonicHz.toDouble()
        val vNorm = volumePercent.coerceIn(0f, 100f) / 100f
        // Perceptual stage bed gain curve: 0% -> exact silence, 22% -> clearly audible soft bed (~0.29),
        // 100% -> 0.88 headroom-safe ceiling so small phone & Bluetooth speakers reproduce the bed cleanly.
        val targetVol = if (vNorm <= 0.001f) {
            0f
        } else {
            ((0.42f * sqrt(vNorm) + 0.58f * vNorm) * 0.88f).coerceIn(0f, 0.88f)
        }
        if (fadeEnv <= 1e-5f && isEnabledNow) {
            smoothedVolumeLin = targetVol
        }
        val depthDb = autoDuckDepthDb.coerceIn(4f, 18f)
        val duckTargetLin = 10.0.pow(-depthDb / 20.0).toFloat()

        // Smooth speech/pause ducking target (bypassed during solo 3-second Test Bed preview)
        if (bypassDuckingForTest) {
            isDuckingActive = false
            silenceHoldSamples = silenceBloomThresholdSamples
        } else if (isHumanSpeech) {
            silenceHoldSamples = 0
            isDuckingActive = true
        } else {
            silenceHoldSamples = (silenceHoldSamples + frames).coerceAtMost(silenceBloomThresholdSamples + sampleRateHz)
            if (silenceHoldSamples >= silenceBloomThresholdSamples) {
                isDuckingActive = false
            }
        }
        val shouldDuck = isDuckingActive

        val dt = 1.0 / srD
        val customLoop = if (activePreset == DivineBedPreset.CUSTOM_LOCAL_TRACK) customLoopRef.get() else null

        for (i in 0 until frames) {
            // 1. Cinematic 1.5s fade-in / fade-out ramp (click-free)
            fadeEnv = if (isEnabledNow) {
                (fadeEnv + fadeStepPerSample).coerceAtMost(1f)
            } else {
                (fadeEnv - fadeStepPerSample).coerceAtLeast(0f)
            }
            // Equal-power / smoothstep curve for velvety fades
            val shapedFade = fadeEnv * fadeEnv * (3f - 2f * fadeEnv)

            // 2. Smooth user volume interpolation
            smoothedVolumeLin += (targetVol - smoothedVolumeLin) * volSmoothCoeff

            // 3. Cinematic Talk-Over Auto-Ducking (~120ms attack when speaking, ~900ms bloom after >1.1s pause)
            val targetDuck = if (shouldDuck) duckTargetLin else 1f
            val duckCoeff = if (targetDuck < duckGainLin) duckAttackCoeff else duckReleaseCoeff
            duckGainLin += (targetDuck - duckGainLin) * duckCoeff

            // 4. Generate raw stereo sample according to selected Divine/Stage preset
            var rawL = 0f
            var rawR = 0f
            when {
                activePreset == DivineBedPreset.CUSTOM_LOCAL_TRACK && customLoop != null && customLoop.frameCount > 1 -> {
                    val idx0 = customReadPos.toInt() % customLoop.frameCount
                    val idx1 = (idx0 + 1) % customLoop.frameCount
                    val frac = (customReadPos - customReadPos.toInt()).toFloat()
                    val buf = customLoop.interleavedStereo
                    rawL = buf[idx0 * 2] * (1f - frac) + buf[idx1 * 2] * frac
                    rawR = buf[idx0 * 2 + 1] * (1f - frac) + buf[idx1 * 2 + 1] * frac
                    val step = customLoop.sampleRateHz.toDouble() / srD
                    customReadPos += step
                    if (customReadPos >= customLoop.frameCount) {
                        customReadPos -= customLoop.frameCount
                    }
                }
                activePreset == DivineBedPreset.SACRED_TANPURA -> {
                    renderSacredTanpuraSample(tonicHz, dt) { l, r -> rawL = l; rawR = r }
                }
                activePreset == DivineBedPreset.DIVINE_BANSURI_TEMPLE_PAD -> {
                    renderDivineBansuriTempleSample(tonicHz, dt) { l, r -> rawL = l; rawR = r }
                }
                activePreset == DivineBedPreset.VEDIC_OM_MEDITATIVE_DRONE -> {
                    renderVedicOmDroneSample(scale, dt) { l, r -> rawL = l; rawR = r }
                }
                activePreset == DivineBedPreset.DEVOTIONAL_SANTOOR_SHIMMER -> {
                    renderDevotionalSantoorSample(tonicHz, dt) { l, r -> rawL = l; rawR = r }
                }
                activePreset == DivineBedPreset.GRAND_STAGE_KEYNOTE_PAD -> {
                    renderGrandStageKeynoteSample(dt) { l, r -> rawL = l; rawR = r }
                }
                else -> {
                    // SOFT_PIANO_STORY_BED (or fallback if custom track not yet selected)
                    renderSoftPianoStorySample(dt) { l, r -> rawL = l; rawR = r }
                }
            }

            // 5. Broadcast Vocal Pocket EQ Carving (-4 dB around 350 Hz - 3 kHz) + silky warmth LPF
            val carvedL = warmthLpfL.process(pocketEqL.process(rawL))
            val carvedR = warmthLpfR.process(pocketEqR.process(rawR))

            // 6. Apply master volume, cinematic fade & auto-ducking gain
            val gain = smoothedVolumeLin * shapedFade * duckGainLin
            val finalL = (carvedL * gain).coerceIn(-0.85f, 0.85f)
            val finalR = (carvedR * gain).coerceIn(-0.85f, 0.85f)

            outStereo[i * 2] = if (finalL.isFinite()) finalL else 0f
            outStereo[i * 2 + 1] = if (finalR.isFinite()) finalR else 0f
        }

        currentFadeGain = fadeEnv
        currentDuckGainDb = (20.0 * ln(duckGainLin.coerceAtLeast(1e-4f).toDouble()) / ln(10.0)).toFloat()
        return true
    }

    /**
     * Mixes a rendered stereo bed block cleanly with post-DSP voice stereo samples in-place,
     * and feeds the exact composite speaker mono mix into [aec] via `feedReferenceAudio(...)`.
     * Pre-allocated [monoCompositeScratch] keeps this zero-allocation on the real-time thread.
     */
    fun mixWithVoiceAndFeedAecReference(
        voiceStereoInOut: FloatArray,
        bedStereo: FloatArray,
        frameCount: Int,
        aec: LiveMicAcousticEchoCanceler?,
        monoCompositeScratch: FloatArray? = null
    ) {
        val frames = frameCount.coerceAtMost(minOf(voiceStereoInOut.size, bedStereo.size) / 2)
        if (frames <= 0) return

        val monoBuf = monoCompositeScratch
        for (i in 0 until frames) {
            val l = (voiceStereoInOut[i * 2] + bedStereo[i * 2]).coerceIn(-0.98f, 0.98f)
            val r = (voiceStereoInOut[i * 2 + 1] + bedStereo[i * 2 + 1]).coerceIn(-0.98f, 0.98f)
            voiceStereoInOut[i * 2] = l
            voiceStereoInOut[i * 2 + 1] = r
            if (monoBuf != null && i < monoBuf.size) {
                monoBuf[i] = 0.5f * (l + r)
            } else {
                aec?.pushReferenceSample(0.5f * (l + r))
            }
        }
        if (monoBuf != null && aec != null) {
            aec.feedReferenceAudio(monoBuf, 0, frames.coerceAtMost(monoBuf.size))
        }
    }

    /**
     * Decodes a user-selected local audio track (SAF URI) into a seamless crossfaded stereo loop buffer
     * off the audio thread. Caps duration safely at 45 seconds (~17 MB float stereo at 48 kHz) so
     * memory stays bounded and loop playback runs with zero allocations on the audio thread.
     */
    suspend fun loadCustomLocalTrack(
        context: Context,
        uri: Uri,
        displayName: String
    ): Result<DecodedStereoLoopBuffer> = withContext(Dispatchers.IO) {
        runCatching {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                var audioTrackIndex = -1
                var format: MediaFormat? = null
                for (t in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(t)
                    val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = t
                        format = f
                        break
                    }
                }
                require(audioTrackIndex >= 0 && format != null) {
                    "Selected file does not contain a decodable audio track"
                }
                extractor.selectTrack(audioTrackIndex)
                val mime = format.getString(MediaFormat.KEY_MIME)
                    ?: error("Missing audio MIME type")
                val srcSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
                } else {
                    44_100
                }
                val srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                } else {
                    2
                }

                // Cap loop length to 45 seconds so RAM stays safe and loop feels seamless
                val maxFrames = srcSampleRate * 45
                val outPcm = FloatArray(maxFrames * 2)
                var framesWritten = 0

                val codec = MediaCodec.createDecoderByType(mime)
                try {
                    codec.configure(format, null, null, 0)
                    codec.start()

                    val bufferInfo = MediaCodec.BufferInfo()
                    var inputEos = false
                    var outputEos = false
                    var outChannels = srcChannels
                    var outRate = srcSampleRate

                    while (!outputEos && framesWritten < maxFrames) {
                        if (!inputEos) {
                            val inIdx = codec.dequeueInputBuffer(10_000L)
                            if (inIdx >= 0) {
                                val inBuf = codec.getInputBuffer(inIdx)
                                val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                                if (sampleSize < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputEos = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }

                        val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val newFmt = codec.outputFormat
                                if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                    outChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                                }
                                if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                    outRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
                                }
                            }
                            outIdx >= 0 -> {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null && bufferInfo.size > 0) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    val shortBuf = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val totalShorts = shortBuf.remaining()
                                    val availableFrames = totalShorts / outChannels
                                    val toCopy = availableFrames.coerceAtMost(maxFrames - framesWritten)
                                    for (fIdx in 0 until toCopy) {
                                        val l = shortBuf.get() / 32768f
                                        val r = if (outChannels >= 2) shortBuf.get() / 32768f else l
                                        outPcm[framesWritten * 2] = l
                                        outPcm[framesWritten * 2 + 1] = r
                                        framesWritten++
                                    }
                                }
                                codec.releaseOutputBuffer(outIdx, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputEos = true
                                }
                            }
                        }
                    }

                    require(framesWritten >= outRate / 2) {
                        "Audio track too short to build a seamless stage loop"
                    }

                    // Apply 0.8s equal-power crossfade at loop seam so looping has zero clicks
                    val crossfadeFrames = (outRate * 0.8).toInt().coerceAtMost(framesWritten / 4)
                    val trimmedFrames = framesWritten - crossfadeFrames
                    val seamlessStereo = FloatArray(trimmedFrames * 2)
                    System.arraycopy(outPcm, 0, seamlessStereo, 0, trimmedFrames * 2)
                    for (k in 0 until crossfadeFrames) {
                        val t = k.toFloat() / crossfadeFrames.coerceAtLeast(1).toFloat()
                        val fadeIn = sin(t * PI * 0.5).toFloat()
                        val fadeOut = cos(t * PI * 0.5).toFloat()
                        val tailIdx = (trimmedFrames + k) * 2
                        val headIdx = k * 2
                        seamlessStereo[headIdx] = seamlessStereo[headIdx] * fadeIn + outPcm[tailIdx] * fadeOut
                        seamlessStereo[headIdx + 1] = seamlessStereo[headIdx + 1] * fadeIn + outPcm[tailIdx + 1] * fadeOut
                    }

                    val decoded = DecodedStereoLoopBuffer(
                        interleavedStereo = seamlessStereo,
                        frameCount = trimmedFrames,
                        sampleRateHz = outRate,
                        displayName = displayName.ifBlank { "Custom Track" }
                    )
                    setCustomLoopBuffer(decoded)
                    decoded
                } finally {
                    runCatching { codec.stop() }
                    runCatching { codec.release() }
                }
            } finally {
                runCatching { extractor.release() }
            }
        }
    }

    // =========================================================================
    // 6 Built-In Zero-Allocation Procedural Ambient Synthesizers
    // =========================================================================

    private inline fun renderSacredTanpuraSample(
        saHz: Double,
        dt: Double,
        out: (Float, Float) -> Unit
    ) {
        // Classic 4-string Tanpura tuning: Pa (0.75 * Sa), Sa' (Sa), Sa' (Sa * 1.0018), Low Sa (0.5 * Sa)
        // Pluck cycle every 1.15 seconds per string (4.6s gentle meditative cycle)
        tanpuraClockSec += dt
        val stepPeriod = 1.15
        val cycleIdx = ((tanpuraClockSec / stepPeriod).toInt()) and 3
        if (cycleIdx != tanpuraLastPluckIdx) {
            tanpuraLastPluckIdx = cycleIdx
            tanpuraStringAgeSec[cycleIdx] = 0.0
        }

        // Slow jawari shimmer modulation LFO
        lfoPhases[0] = wrapPhase(lfoPhases[0] + 2.0 * PI * 0.14 * dt)
        lfoPhases[1] = wrapPhase(lfoPhases[1] + 2.0 * PI * 0.21 * dt)
        val jawariLfo = 0.5 + 0.5 * sin(lfoPhases[0])
        val stereoDrift = 0.5 + 0.5 * sin(lfoPhases[1])

        var left = 0.0
        var right = 0.0

        for (s in 0 until 4) {
            val freq = when (s) {
                0 -> saHz * 0.75        // Mandra Pa
                1 -> saHz               // Madhya Sa 1
                2 -> saHz * 1.0016      // Madhya Sa 2 (beating jawari richness)
                else -> saHz * 0.50     // Kharaj Low Sa
            }
            tanpuraStringAgeSec[s] += dt
            val age = tanpuraStringAgeSec[s]
            tanpuraStringPhases[s] = wrapPhase(tanpuraStringPhases[s] + freq * twoPiOverSr)
            val ph = tanpuraStringPhases[s]

            // Soft string swell attack (0.18s) + long resonant decay (4.8s) + continuous drone floor
            val env = ((1.0 - exp(-age / 0.18)) * exp(-age / 4.8)).coerceAtLeast(0.18)

            // Characteristic Tanpura jawari overtone bloom (harmonics bloom slightly after pluck)
            val jawariBloom = (1.0 - exp(-age / 0.65)) * exp(-age / 3.4) * (0.65 + 0.35 * jawariLfo)
            val tone = 0.44 * sin(ph) +
                0.26 * sin(2.0 * ph + 0.25) +
                (0.17 * jawariBloom) * sin(3.0 * ph + 0.5) +
                (0.11 * jawariBloom) * sin(4.0 * ph) +
                (0.08 * jawariBloom) * sin(5.0 * ph) +
                (0.05 * jawariBloom) * sin(6.0 * ph)

            val weight = if (s == 3) 0.42 else 0.32
            val pan = when (s) {
                0 -> 0.38
                1 -> 0.46 + 0.08 * stereoDrift
                2 -> 0.54 - 0.08 * stereoDrift
                else -> 0.50
            }
            val sample = tone * env * weight
            left += sample * (1.0 - pan * 0.5)
            right += sample * (0.5 + pan * 0.5)
        }
        out((left * 0.78).toFloat(), (right * 0.78).toFloat())
    }

    private inline fun renderDivineBansuriTempleSample(
        saHz: Double,
        dt: Double,
        out: (Float, Float) -> Unit
    ) {
        // Silky Raag Yaman / Bhupali harmonic flute pad + soft distant temple bell overtones
        bansuriBreathClockSec += dt
        lfoPhases[0] = wrapPhase(lfoPhases[0] + 2.0 * PI * 0.09 * dt) // Slow melodic glide
        lfoPhases[1] = wrapPhase(lfoPhases[1] + 2.0 * PI * 4.6 * dt)  // Gentle bansuri vibrato
        lfoPhases[2] = wrapPhase(lfoPhases[2] + 2.0 * PI * 0.16 * dt) // Breath swell

        // Subtle Raag Bhupali note cycle (Sa -> Ga -> Pa -> Dha -> Pa -> Ga)
        val notePhase = (bansuriBreathClockSec * 0.18) % 6.0
        val noteIdx = notePhase.toInt()
        val ratio = when (noteIdx) {
            0 -> 2.0      // Taar Sa
            1 -> 2.5      // Ga
            2 -> 3.0      // Pa
            3 -> 3.3333   // Dha
            4 -> 3.0      // Pa
            else -> 2.25  // Re
        }
        val vibrato = 1.0 + 0.0045 * sin(lfoPhases[1])
        val fluteFreq = saHz * ratio * vibrato

        // Drone foundation (Sa + Pa warm pad)
        oscPhases[0] = wrapPhase(oscPhases[0] + saHz * twoPiOverSr)
        oscPhases[1] = wrapPhase(oscPhases[1] + (saHz * 1.5) * twoPiOverSr)
        oscPhases[2] = wrapPhase(oscPhases[2] + (saHz * 2.002) * twoPiOverSr)
        oscPhases[3] = wrapPhase(oscPhases[3] + fluteFreq * twoPiOverSr)

        val breathEnv = (0.35 + 0.65 * sin(PI * (notePhase - noteIdx))).coerceIn(0.0, 1.0)
        val pad = 0.34 * sin(oscPhases[0]) +
            0.22 * sin(oscPhases[1]) +
            0.14 * sin(oscPhases[2])
        val bansuri = (0.28 * sin(oscPhases[3]) + 0.09 * sin(2.0 * oscPhases[3])) * breathEnv

        // Soft distant temple bell every 7.5 seconds
        bellClockSec += dt
        if (bellClockSec >= 7.5) {
            bellClockSec -= 7.5
            bellAgeSec = 0.0
        }
        bellAgeSec += dt
        val bellBase = saHz * 4.0
        var bellSum = 0.0
        if (bellAgeSec < 5.5) {
            val bellEnv = (1.0 - exp(-bellAgeSec / 0.015)) * exp(-bellAgeSec / 1.85)
            bellPartialPhases[0] = wrapPhase(bellPartialPhases[0] + bellBase * twoPiOverSr)
            bellPartialPhases[1] = wrapPhase(bellPartialPhases[1] + (bellBase * 2.01) * twoPiOverSr)
            bellPartialPhases[2] = wrapPhase(bellPartialPhases[2] + (bellBase * 2.756) * twoPiOverSr)
            bellSum = bellEnv * 0.14 * (
                0.55 * sin(bellPartialPhases[0]) +
                    0.30 * sin(bellPartialPhases[1]) +
                    0.15 * sin(bellPartialPhases[2])
                )
        }

        val panL = 0.55 + 0.15 * sin(lfoPhases[0])
        val panR = 0.55 - 0.15 * sin(lfoPhases[0])
        val left = pad * 0.72 + bansuri * panL + bellSum * 0.65
        val right = pad * 0.72 + bansuri * panR + bellSum * 0.95
        out((left * 0.85).toFloat(), (right * 0.85).toFloat())
    }

    private inline fun renderVedicOmDroneSample(
        selectedScale: DivineBedScale,
        dt: Double,
        out: (Float, Float) -> Unit
    ) {
        // 136.1 Hz cosmic Om fundamental (C/C#) or 432 Hz resonant sub-octave (D/G -> 108 Hz / 144 Hz / 216 Hz)
        val baseOmHz = when (selectedScale) {
            DivineBedScale.C, DivineBedScale.C_SHARP -> 136.1
            DivineBedScale.D -> 144.0 // 432 / 3
            DivineBedScale.G -> 108.0 // 432 / 4
        }
        lfoPhases[0] = wrapPhase(lfoPhases[0] + 2.0 * PI * 0.08 * dt)
        lfoPhases[1] = wrapPhase(lfoPhases[1] + 2.0 * PI * 0.13 * dt)
        val breath = 0.72 + 0.28 * sin(lfoPhases[0])
        val shimmer = 0.5 + 0.5 * sin(lfoPhases[1])

        // Warm harmonic Om chord: Fundamental, Sub-Octave, 5th, Octave, 12th, detuned chorus pair
        oscPhases[0] = wrapPhase(oscPhases[0] + (baseOmHz * 0.5) * twoPiOverSr)
        oscPhases[1] = wrapPhase(oscPhases[1] + baseOmHz * twoPiOverSr)
        oscPhases[2] = wrapPhase(oscPhases[2] + (baseOmHz * 1.0025) * twoPiOverSr)
        oscPhases[3] = wrapPhase(oscPhases[3] + (baseOmHz * 1.5) * twoPiOverSr)
        oscPhases[4] = wrapPhase(oscPhases[4] + (baseOmHz * 2.0) * twoPiOverSr)
        oscPhases[5] = wrapPhase(oscPhases[5] + (baseOmHz * 3.0) * twoPiOverSr)

        val core = 0.24 * sin(oscPhases[0]) +
            0.34 * sin(oscPhases[1]) +
            0.22 * sin(oscPhases[3]) * breath
        val leftHarm = 0.28 * sin(oscPhases[2]) + 0.14 * sin(oscPhases[4]) * (0.6 + 0.4 * shimmer) + 0.07 * sin(oscPhases[5])
        val rightHarm = 0.28 * sin(oscPhases[1] + 0.4) + 0.14 * sin(oscPhases[4] + 0.7) * (1.0 - 0.4 * shimmer) + 0.07 * sin(oscPhases[5] + 0.5)

        out(((core + leftHarm) * 0.72).toFloat(), ((core + rightHarm) * 0.72).toFloat())
    }

    private inline fun renderDevotionalSantoorSample(
        saHz: Double,
        dt: Double,
        out: (Float, Float) -> Unit
    ) {
        // Velvety devotional pad + delicate plucked Santoor harmonic resonance
        lfoPhases[0] = wrapPhase(lfoPhases[0] + 2.0 * PI * 0.11 * dt)
        val padSwell = 0.75 + 0.25 * sin(lfoPhases[0])
        oscPhases[0] = wrapPhase(oscPhases[0] + saHz * twoPiOverSr)
        oscPhases[1] = wrapPhase(oscPhases[1] + (saHz * 1.5) * twoPiOverSr)
        oscPhases[2] = wrapPhase(oscPhases[2] + (saHz * 2.0015) * twoPiOverSr)
        val pad = (0.30 * sin(oscPhases[0]) + 0.22 * sin(oscPhases[1]) + 0.14 * sin(oscPhases[2])) * padSwell

        // Trigger delicate santoor pluck every 0.92s into 4-voice polyphonic pool
        santoorClockSec += dt
        if (santoorClockSec >= 0.92) {
            santoorClockSec -= 0.92
            val voiceIdx = santoorStepIndex and 3
            val ratioIdx = santoorPattern[santoorStepIndex % santoorPattern.size]
            santoorVoiceFreqs[voiceIdx] = saHz * 2.0 * bhupaliRatios[ratioIdx]
            santoorVoiceAgeSec[voiceIdx] = 0.0
            santoorVoicePan[voiceIdx] = when (voiceIdx) {
                0 -> -0.35f
                1 -> 0.35f
                2 -> -0.20f
                else -> 0.25f
            }
            santoorStepIndex++
        }

        var pluckL = 0.0
        var pluckR = 0.0
        for (v in 0 until 4) {
            santoorVoiceAgeSec[v] += dt
            val age = santoorVoiceAgeSec[v]
            if (age < 3.6) {
                santoorVoicePhases[v] = wrapPhase(santoorVoicePhases[v] + santoorVoiceFreqs[v] * twoPiOverSr)
                val ph = santoorVoicePhases[v]
                val env = (1.0 - exp(-age / 0.008)) * exp(-age / 1.15)
                val bright = exp(-age / 0.30)
                val s = env * 0.20 * (0.62 * sin(ph) + 0.28 * bright * sin(2.0 * ph) + 0.10 * bright * sin(3.0 * ph))
                val pan = santoorVoicePan[v].toDouble()
                pluckL += s * (0.5 - pan * 0.45)
                pluckR += s * (0.5 + pan * 0.45)
            }
        }
        out(((pad * 0.65 + pluckL) * 0.88).toFloat(), ((pad * 0.65 + pluckR) * 0.88).toFloat())
    }

    private inline fun renderGrandStageKeynoteSample(
        dt: Double,
        out: (Float, Float) -> Unit
    ) {
        // Warm orchestral string stage pad (C major 9th chord with gentle stereo ensemble chorus)
        lfoPhases[0] = wrapPhase(lfoPhases[0] + 2.0 * PI * 0.07 * dt)
        lfoPhases[1] = wrapPhase(lfoPhases[1] + 2.0 * PI * 0.19 * dt)
        val swell = 0.78 + 0.22 * sin(lfoPhases[0])
        val drift = 0.0018 * sin(lfoPhases[1])

        val f0 = 130.81 // C3
        val f1 = 196.00 // G3
        val f2 = 246.94 // B3
        val f3 = 293.66 // D4
        val f4 = 329.63 // E4

        oscPhases[0] = wrapPhase(oscPhases[0] + f0 * twoPiOverSr)
        oscPhases[1] = wrapPhase(oscPhases[1] + f1 * (1.0 + drift) * twoPiOverSr)
        oscPhases[2] = wrapPhase(oscPhases[2] + f2 * (1.0 - drift) * twoPiOverSr)
        oscPhases[3] = wrapPhase(oscPhases[3] + f3 * (1.0 + drift * 0.7) * twoPiOverSr)
        oscPhases[4] = wrapPhase(oscPhases[4] + f4 * (1.0 - drift * 0.7) * twoPiOverSr)
        oscPhases[5] = wrapPhase(oscPhases[5] + (f0 * 0.5) * twoPiOverSr)

        // Warm bowed string timbre (fundamental + gentle 2nd & 3rd harmonics)
        val low = 0.22 * sin(oscPhases[5]) + 0.26 * sin(oscPhases[0]) + 0.08 * sin(2.0 * oscPhases[0])
        val midL = 0.20 * sin(oscPhases[1]) + 0.16 * sin(oscPhases[2]) + 0.12 * sin(oscPhases[4]) + 0.05 * sin(2.0 * oscPhases[1])
        val midR = 0.20 * sin(oscPhases[1] + 0.35) + 0.16 * sin(oscPhases[3]) + 0.12 * sin(oscPhases[4] + 0.45) + 0.05 * sin(2.0 * oscPhases[3])

        out(((low + midL) * swell * 0.72).toFloat(), ((low + midR) * swell * 0.72).toFloat())
    }

    private inline fun renderSoftPianoStorySample(
        dt: Double,
        out: (Float, Float) -> Unit
    ) {
        // Minimalist warm acoustic/felt piano chord atmosphere cycling every 4.2s
        pianoClockSec += dt
        if (pianoClockSec >= 4.2 || pianoVoiceAgeSec[0] > 9.0) {
            if (pianoClockSec >= 4.2) {
                pianoClockSec -= 4.2
                pianoChordIdx = (pianoChordIdx + 1) % pianoChordFreqs.size
            }
            for (v in 0 until 4) {
                pianoVoiceAgeSec[v] = -v * 0.045 // Gentle arpeggiated felt-piano roll
            }
        }

        val chord = pianoChordFreqs[pianoChordIdx]
        var left = 0.0
        var right = 0.0
        for (v in 0 until 4) {
            pianoVoiceAgeSec[v] += dt
            val age = pianoVoiceAgeSec[v]
            if (age > 0.0) {
                pianoVoicePhases[v] = wrapPhase(pianoVoicePhases[v] + chord[v] * twoPiOverSr)
                val ph = pianoVoicePhases[v]
                val env = (1.0 - exp(-age / 0.035)) * exp(-age / 2.65)
                val hammerWarmth = exp(-age / 0.55)
                val tone = env * 0.25 * (
                    0.68 * sin(ph) +
                        0.22 * hammerWarmth * sin(2.0 * ph) +
                        0.08 * hammerWarmth * sin(3.0 * ph)
                    )
                val pan = (v - 1.5) * 0.16
                left += tone * (0.55 - pan)
                right += tone * (0.55 + pan)
            }
        }
        // Subtle warm felt sustain bed underneath
        oscPhases[0] = wrapPhase(oscPhases[0] + (chord[0] * 0.5) * twoPiOverSr)
        val bed = 0.14 * sin(oscPhases[0])
        out(((left + bed) * 0.85).toFloat(), ((right + bed) * 0.85).toFloat())
    }

    private fun wrapPhase(phase: Double): Double {
        var p = phase
        val twoPi = 2.0 * PI
        if (p >= twoPi) p -= twoPi
        if (p < 0.0) p += twoPi
        return p
    }

    private class PreAllocatedBiquad {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var z1 = 0.0
        private var z2 = 0.0

        fun configurePeaking(sampleRate: Double, freqHz: Double, q: Double, gainDb: Double) {
            val w0 = 2.0 * PI * freqHz / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val a = 10.0.pow(gainDb / 40.0)
            val alpha = sinW0 / (2.0 * q)
            val a0 = 1.0 + alpha / a
            b0 = (1.0 + alpha * a) / a0
            b1 = (-2.0 * cosW0) / a0
            b2 = (1.0 - alpha * a) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha / a) / a0
        }

        fun configureLowPass(sampleRate: Double, freqHz: Double, q: Double) {
            val w0 = 2.0 * PI * freqHz / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cosW0) * 0.5) / a0
            b1 = (1.0 - cosW0) / a0
            b2 = ((1.0 - cosW0) * 0.5) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(x: Float): Float {
            val xd = x.toDouble()
            val y = b0 * xd + z1
            z1 = b1 * xd - a1 * y + z2
            z2 = b2 * xd - a2 * y
            return y.toFloat()
        }

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }
    }
}
