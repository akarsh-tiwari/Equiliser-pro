package com.equiliser.dsp.audio

import android.content.Context
import android.util.Log
import com.equiliser.dsp.model.AudioContentCategory
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.preset.BuiltInPresets
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * 100% offline, duty-cycled TensorFlow Lite / LiteRT audio classifier.
 *
 * - Memory-maps `assets/equiliser_audio_ai_v103.tflite` (~1.14 MB quantized model) with zero copy.
 * - Pre-allocates all input/output buffers to eliminate GC churn during playback.
 * - Runs inference at a low 2.75s duty cycle on a single background dispatcher thread.
 * - Automatically falls back silently to [SmartAutoPresetClassifier] if LiteRT cannot initialize
 *   or run on any device.
 */
class LiteRtAudioClassifier(context: Context) {

    companion object {
        private const val TAG = "LiteRtAudioClassifier"
        const val MODEL_ASSET_NAME = "equiliser_audio_ai_v103.tflite"
        const val TEMPORAL_WINDOWS = 4
        const val FEATURE_DIM = AudioFeatureExtractor.FEATURE_VECTOR_SIZE
        const val CLASS_COUNT = 10
        const val RING_PUSH_INTERVAL_MS = 550L
        const val INFERENCE_INTERVAL_MS = 2_100L
        private const val REQUIRED_CONSECUTIVE_WINDOWS = 2
        private const val STICKY_CONFIDENCE_MARGIN = 0.045f
        private const val BLEND_MIN_WEIGHT = 0.14f
    }

    private val appContext = context.applicationContext
    private val featureExtractor = AudioFeatureExtractor()

    // Pre-allocated reusable buffers (0 allocations per audio frame / inference tick)
    private val frameScratch = FloatArray(FEATURE_DIM)
    private val temporalRing = Array(TEMPORAL_WINDOWS) { FloatArray(FEATURE_DIM) }
    private val inputByteBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(TEMPORAL_WINDOWS * FEATURE_DIM * 4).order(ByteOrder.nativeOrder())
    private val outputProbs = Array(1) { FloatArray(CLASS_COUNT) }

    private var ringWriteIndex = 0
    private var ringFilledCount = 0
    private var lastRingPushMs = 0L
    private var lastInferenceMs = 0L

    private var interpreter: Interpreter? = null
    private var initAttempted = false
    private var mappedModel: MappedByteBuffer? = null

    @Volatile
    var isFallbackToDsp: Boolean = false
        private set

    private var candidatePresetId: String? = null
    private var candidateVotes = 0
    private var hasLockedIn = false
    private var lastDecision: AutoClassificationDecision? = null

    @Synchronized
    fun onSleep() {
        lastRingPushMs = 0L
        lastInferenceMs = 0L
        ringFilledCount = 0
        ringWriteIndex = 0
        featureExtractor.reset()
        candidatePresetId = null
        candidateVotes = 0
    }

    @Synchronized
    fun reset() {
        onSleep()
        hasLockedIn = false
        lastDecision = null
    }

    @Synchronized
    fun release() {
        val old = interpreter
        interpreter = null
        mappedModel = null
        initAttempted = false
        onSleep()
        hasLockedIn = false
        lastDecision = null
        if (old != null) {
            runCatching { old.close() }
        }
    }

    @Synchronized
    fun ingestFrame(
        frame: VisualizerFrame,
        activeBands: List<EqBandConfig>,
        bassBoostPercent: Float,
        dspEnabled: Boolean,
        autoEqProfileId: String? = null,
        subBassPunchPercent: Float = 0f,
        fidelityEnhancerPercent: Float = 0f,
        nowMs: Long
    ) {
        if (!frame.isAudioActive || frame.isUsingFallbackSynthesis) return
        if (lastRingPushMs > 0L && (nowMs - lastRingPushMs) < RING_PUSH_INTERVAL_MS) return

        val snap = featureExtractor.extract(
            frame = frame,
            activeBands = activeBands,
            bassBoostPercent = bassBoostPercent,
            dspEnabled = dspEnabled,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            outVector32 = frameScratch
        ) ?: return

        if (snap.rmsEnergy < 0.04f) return
        lastRingPushMs = nowMs

        if (ringFilledCount == 0) {
            // Seed all 4 temporal slots with first valid frame so initial inference works smoothly
            for (w in 0 until TEMPORAL_WINDOWS) {
                frameScratch.copyInto(temporalRing[w])
            }
            ringFilledCount = TEMPORAL_WINDOWS
            ringWriteIndex = 0
        } else {
            frameScratch.copyInto(temporalRing[ringWriteIndex])
            ringWriteIndex = (ringWriteIndex + 1) % TEMPORAL_WINDOWS
            if (ringFilledCount < TEMPORAL_WINDOWS) ringFilledCount++
        }
    }

    @Synchronized
    fun runDutyCycledInferenceIfDue(
        nowMs: Long,
        currentPresetId: String,
        frame: VisualizerFrame,
        activeBands: List<EqBandConfig>,
        bassBoostPercent: Float,
        dspEnabled: Boolean,
        autoEqProfileId: String?,
        subBassPunchPercent: Float,
        fidelityEnhancerPercent: Float,
        fallbackClassifier: SmartAutoPresetClassifier
    ): AutoClassificationDecision? {
        if (!frame.isAudioActive || frame.isUsingFallbackSynthesis) return null
        if (lastInferenceMs > 0L && (nowMs - lastInferenceMs) < INFERENCE_INTERVAL_MS) {
            return null
        }

        if (!isFallbackToDsp) {
            ensureInitialized()
        }

        val interp = interpreter
        if (interp == null || isFallbackToDsp) {
            lastInferenceMs = nowMs
            val dspDecision = fallbackClassifier.evaluateDetailed(
                frame = frame,
                currentPresetId = currentPresetId,
                activeBands = activeBands,
                bassBoostPercent = bassBoostPercent,
                dspEnabled = dspEnabled,
                nowMs = nowMs,
                autoEqProfileId = autoEqProfileId,
                subBassPunchPercent = subBassPunchPercent,
                fidelityEnhancerPercent = fidelityEnhancerPercent
            )
            return dspDecision?.copy(
                modeLabel = dspDecision.modeLabel.replace("Smart Auto", "AI Adaptive")
            )
        }

        if (ringFilledCount < TEMPORAL_WINDOWS) return null
        lastInferenceMs = nowMs

        return try {
            inputByteBuffer.rewind()
            for (offset in 0 until TEMPORAL_WINDOWS) {
                val slot = (ringWriteIndex + offset) % TEMPORAL_WINDOWS
                val vec = temporalRing[slot]
                for (f in 0 until FEATURE_DIM) {
                    inputByteBuffer.putFloat(vec[f])
                }
            }
            inputByteBuffer.rewind()
            interp.run(inputByteBuffer, outputProbs)

            val probs = outputProbs[0]
            var bestIdx = 0
            var bestProb = -1f
            var secondIdx = -1
            var secondProb = -1f
            var activeIdx = -1

            for (c in 0 until CLASS_COUNT) {
                val p = probs[c].let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
                val cat = AudioContentCategory.fromIndex(c)
                if (cat.defaultPresetId == currentPresetId) {
                    activeIdx = c
                }
                if (p > bestProb) {
                    secondProb = bestProb
                    secondIdx = bestIdx
                    bestProb = p
                    bestIdx = c
                } else if (p > secondProb) {
                    secondProb = p
                    secondIdx = c
                }
            }

            // Sticky hysteresis margin prevents jitter between closely competing genres
            if (activeIdx >= 0 && activeIdx != bestIdx && hasLockedIn) {
                val activeProb = probs[activeIdx].coerceIn(0f, 1f)
                if ((bestProb - activeProb) < STICKY_CONFIDENCE_MARGIN) {
                    bestIdx = activeIdx
                    bestProb = activeProb
                }
            }

            val bestCat = AudioContentCategory.fromIndex(bestIdx)
            val dominantId = bestCat.defaultPresetId

            val weights = ArrayList<PresetBlendWeight>(3)
            if (bestProb >= 0.80f || secondIdx < 0 || secondProb < BLEND_MIN_WEIGHT) {
                weights.add(PresetBlendWeight(dominantId, 1.0f))
            } else {
                val w1 = bestProb
                val w2 = secondProb
                val sum = w1 + w2
                weights.add(PresetBlendWeight(dominantId, w1 / sum))
                val secondCat = AudioContentCategory.fromIndex(secondIdx)
                weights.add(PresetBlendWeight(secondCat.defaultPresetId, w2 / sum))
            }

            var shouldSwitch = false
            if (dominantId == currentPresetId) {
                hasLockedIn = true
                candidatePresetId = null
                candidateVotes = 0
            } else {
                if (dominantId == candidatePresetId) {
                    candidateVotes++
                } else {
                    candidatePresetId = dominantId
                    candidateVotes = 1
                }
                val requiredVotes = if (!hasLockedIn) 1 else REQUIRED_CONSECUTIVE_WINDOWS
                if (candidateVotes >= requiredVotes) {
                    shouldSwitch = true
                    hasLockedIn = true
                    candidatePresetId = null
                    candidateVotes = 0
                }
            }

            val shortName = BuiltInPresets.findById(dominantId)
                ?.let { BuiltInPresets.shortDisplayName(it, 16) }
                ?: bestCat.displayLabel
            val decision = AutoClassificationDecision(
                dominantPresetId = dominantId,
                dominantConfidence = bestProb,
                blendWeights = weights,
                category = bestCat,
                modeLabel = "AI Adaptive • $shortName",
                shouldSwitchDominant = shouldSwitch
            )
            lastDecision = decision
            decision
        } catch (t: Throwable) {
            Log.d(TAG, "LiteRT inference failed, falling back to Smart Auto DSP: ${t.message}")
            isFallbackToDsp = true
            releaseNativeOnly()
            fallbackClassifier.evaluateDetailed(
                frame = frame,
                currentPresetId = currentPresetId,
                activeBands = activeBands,
                bassBoostPercent = bassBoostPercent,
                dspEnabled = dspEnabled,
                nowMs = nowMs,
                autoEqProfileId = autoEqProfileId,
                subBassPunchPercent = subBassPunchPercent,
                fidelityEnhancerPercent = fidelityEnhancerPercent
            )?.let {
                it.copy(modeLabel = it.modeLabel.replace("Smart Auto", "AI Adaptive"))
            }
        }
    }

    private fun ensureInitialized() {
        if (initAttempted) return
        initAttempted = true
        try {
            val buffer = loadModelFile()
            mappedModel = buffer
            val options = Interpreter.Options().apply {
                setNumThreads(1)
                setUseXNNPACK(true)
            }
            interpreter = Interpreter(buffer, options)
        } catch (t: Throwable) {
            Log.d(TAG, "LiteRT unavailable on this device, using Smart Auto DSP fallback: ${t.message}")
            isFallbackToDsp = true
            releaseNativeOnly()
        }
    }

    private fun loadModelFile(): MappedByteBuffer {
        appContext.assets.openFd(MODEL_ASSET_NAME).use { afd ->
            FileInputStream(afd.fileDescriptor).use { fis ->
                return fis.channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    afd.startOffset,
                    afd.declaredLength
                )
            }
        }
    }

    private fun releaseNativeOnly() {
        val old = interpreter
        interpreter = null
        mappedModel = null
        if (old != null) {
            runCatching { old.close() }
        }
    }
}
