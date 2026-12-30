package com.equiliser.dsp.audio

import com.equiliser.dsp.BuildConfig
import com.equiliser.dsp.audio.dsp.spatial.StudioSpatialFxState
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPhaseMode
import com.equiliser.dsp.model.PersistedDspConfig
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Feature-flagged Android JNI bridge to the shared C++20 64-bit SIMD `libequiliser_core` engine.
 *
 * By default (`BuildConfig.CORE_DSP_V2_DEFAULT_ENABLED == false`), Equiliser Pro runs
 * the verified Android AudioFX `DspEngineManager` pipeline alongside synced `core-dsp`
 * state whenever native NDK binaries are loaded.
 */
class CoreDspNativeBridge(
    private val sampleRate: Double = 48000.0,
    private val maxBlockSize: Int = 512,
    var featureFlagEnabled: Boolean = BuildConfig.CORE_DSP_V2_DEFAULT_ENABLED
) : AutoCloseable {

    data class CoreTelemetrySnapshot(
        val inputRmsDbfs: Double = -120.0,
        val outputRmsDbfs: Double = -120.0,
        val outputTruePeakDbfs: Double = -120.0,
        val momentaryLufs: Double = -70.0,
        val shortTermLufs: Double = -70.0,
        val integratedLufs: Double = -70.0,
        val limiterGainReductionDb: Double = 0.0,
        val resonanceAvgReductionDb: Double = 0.0,
        val latencySamples: Int = 0
    )

    data class LtasMatchBand(
        val frequencyHz: Double,
        val gainDb: Double,
        val qFactor: Double
    )

    private var nativeHandle: Long = 0L
    private var lastLoadedIrName: String? = null

    val isNativeAvailable: Boolean
        get() = libraryLoaded && nativeHandle != 0L

    val isActive: Boolean
        get() = featureFlagEnabled && isNativeAvailable

    init {
        if (libraryLoaded) {
            nativeHandle = runCatching { nativeCreate(sampleRate, maxBlockSize) }.getOrDefault(0L)
        }
    }

    fun coreVersion(): String {
        if (!libraryLoaded) return "fallback-android-audiofx"
        return runCatching { nativeVersion() }.getOrDefault("fallback-android-audiofx")
    }

    fun applyPersistedConfig(
        config: PersistedDspConfig,
        linearPhaseEnabled: Boolean = config.phaseMode == EqPhaseMode.LINEAR_PHASE_FFT,
        exciterMode: Int = if (config.studioSpatialFx.analogExciterEnabled) 1 else 0,
        resonanceDepth: Double = if (config.studioSpatialFx.suppressor24BandEnabled) {
            config.studioSpatialFx.suppressor24BandDepthPercent.coerceIn(0f, 100f) / 100.0
        } else {
            0.0
        },
        loudnessNormEnabled: Boolean = false
    ): Boolean {
        if (!isActive) return false
        val fx = config.studioSpatialFx
        val iso = DoubleArray(10) { idx ->
            config.bands.getOrNull(idx)?.let { b -> if (b.enabled) b.gainDb.toDouble() else 0.0 } ?: 0.0
        }
        val exciterDrive = if (fx.analogExciterEnabled) {
            (fx.analogExciterDrivePercent.coerceIn(0f, 100f) / 100.0)
        } else if (exciterMode > 0) {
            0.35
        } else {
            0.0
        }
        val exciterMix = if (fx.analogExciterEnabled || exciterMode > 0) 0.5 else 0.0
        val status = nativeApplyBasicParams(
            handle = nativeHandle,
            bypassed = !config.dspEnabled,
            preampDb = config.preampDb.toDouble(),
            autoPreamp = config.autoPreamp,
            isoGainsDb = iso,
            phaseMode = if (linearPhaseEnabled) EqPhaseMode.LINEAR_PHASE_FFT.nativeCode else EqPhaseMode.MINIMUM_PHASE.nativeCode,
            dynamicEqEnabled = fx.dynamicEqEnabled,
            resonanceEnabled = fx.suppressor24BandEnabled || resonanceDepth > 0.01,
            resonanceDepth = resonanceDepth.coerceIn(0.0, 1.0),
            virtualBassEnabled = config.subBassPunchPercent > 1f,
            virtualBassAmount = (config.subBassPunchPercent.coerceIn(0f, 100f) / 100.0),
            excursionHpfEnabled = config.speakerHighPassHz > 20f,
            excursionHpfHz = config.speakerHighPassHz.coerceIn(20f, 120f).toDouble(),
            multibandEnabled = config.mbcEnabled,
            loudnessNormEnabled = loudnessNormEnabled,
            targetLufs = -14.0,
            limiterEnabled = config.limiterEnabled,
            limiterCeilingDbfs = -0.5,
            autoLoudnessEnabled = config.nightModeEnabled,
            listeningVolumePct = if (config.nightModeEnabled) 25.0 else 80.0,
            exciterMode = exciterMode.coerceIn(0, 3),
            exciterDrive = exciterDrive,
            exciterMix = exciterMix,
            bs2bEnabled = config.binaural3dEnabled || fx.crossfeedEnabled,
            hrtfEnabled = config.binaural3dEnabled || fx.hrtfEnabled,
            hrtfAzimuthDeg = 0.0,
            hrtfElevationDeg = 0.0
        )
        setProPeq(
            enabled = config.proPeqEnabled,
            phaseMode = config.phaseMode,
            bands = config.proPeqBands
        )
        setStudioFx(fx)
        return status == 0
    }

    fun setProPeq(
        enabled: Boolean,
        phaseMode: EqPhaseMode,
        bands: List<EqBandConfig>
    ): Boolean {
        if (!isActive) return false
        val count = bands.size.coerceIn(0, 16)
        val types = IntArray(count) { bands[it].filterType.nativeCode }
        val freqs = DoubleArray(count) { bands[it].frequencyHz.toDouble() }
        val gains = DoubleArray(count) { bands[it].gainDb.toDouble() }
        val qs = DoubleArray(count) { bands[it].qFactor.toDouble() }
        val en = BooleanArray(count) { bands[it].enabled }
        return nativeSetProPeq(
            handle = nativeHandle,
            enabled = enabled,
            phaseMode = phaseMode.nativeCode,
            bandCount = count,
            types = types,
            freqsHz = freqs,
            gainsDb = gains,
            qFactors = qs,
            bandEnabled = en
        ) == 0
    }

    fun setStudioFx(fx: StudioSpatialFxState): Boolean {
        if (!isActive) return false
        if (fx.firConvolverEnabled && lastLoadedIrName != fx.firConvolverIrName) {
            val (leftIr, rightIr) = synthesizeStudioIrPcm(fx.firConvolverIrName, sampleRate)
            if (loadImpulseResponsePcm(leftIr, rightIr)) {
                lastLoadedIrName = fx.firConvolverIrName
            }
        } else if (!fx.firConvolverEnabled && lastLoadedIrName != null) {
            clearImpulseResponse()
            lastLoadedIrName = null
        }

        val stereoWidth = if (fx.midSideEqEnabled) {
            (1.0 + (fx.sideGainDb.coerceIn(-6f, 6f) / 6.0) * 0.65).coerceIn(0.2, 2.0)
        } else {
            1.0
        }
        val bs2bFeedDb = if (fx.crossfeedEnabled) {
            (fx.crossfeedStrengthPercent.coerceIn(0f, 100f) / 100.0) * 9.0
        } else {
            4.5
        }
        return nativeSetStudioFx(
            handle = nativeHandle,
            dynamicEqEnabled = fx.dynamicEqEnabled,
            dynamicEqThresholdDb = fx.dynamicEqThresholdDb.toDouble(),
            midSideEnabled = fx.midSideEqEnabled,
            midGainDb = fx.midGainDb.toDouble(),
            sideGainDb = fx.sideGainDb.toDouble(),
            stereoWidth = stereoWidth,
            monoBassCutoffHz = if (fx.midSideEqEnabled) 90.0 else 0.0,
            convolverEnabled = fx.firConvolverEnabled,
            convolverWet = if (fx.firConvolverEnabled) 0.35 else 0.0,
            convolverGainDb = 0.0,
            bs2bCutoffHz = 700.0,
            bs2bFeedDb = bs2bFeedDb
        ) == 0
    }

    fun processInterleavedStereo(buffer: FloatArray, frameCount: Int): Boolean {
        if (!isActive || frameCount <= 0 || buffer.size < frameCount * 2) return false
        return nativeProcessInterleavedF32(nativeHandle, buffer, frameCount) == 0
    }

    fun loadImpulseResponseWav(wavBytes: ByteArray): Boolean {
        if (!isActive || wavBytes.isEmpty()) return false
        return nativeLoadIrWav(nativeHandle, wavBytes) == 0
    }

    fun loadImpulseResponsePcm(leftIr: FloatArray, rightIr: FloatArray): Boolean {
        if (!isActive || leftIr.isEmpty() || rightIr.isEmpty()) return false
        return nativeLoadIrPcm(nativeHandle, leftIr, rightIr) == 0
    }

    fun clearImpulseResponse(): Boolean {
        if (!isActive) return false
        lastLoadedIrName = null
        return nativeClearIr(nativeHandle) == 0
    }

    fun loadHrtfImpulseResponse(leftHrir: FloatArray, rightHrir: FloatArray): Boolean {
        if (!isActive || leftHrir.isEmpty() || rightHrir.isEmpty()) return false
        return nativeLoadHrtfIr(nativeHandle, leftHrir, rightHrir) == 0
    }

    fun ltasBeginReference(): Boolean = isActive && nativeLtasBeginReference(nativeHandle) == 0

    fun ltasFeedReference(left: FloatArray, right: FloatArray, frameCount: Int): Boolean {
        if (!isActive || frameCount <= 0) return false
        return nativeLtasFeedReference(nativeHandle, left, right, frameCount) == 0
    }

    fun ltasBeginTarget(): Boolean = isActive && nativeLtasBeginTarget(nativeHandle) == 0

    fun ltasFeedTarget(left: FloatArray, right: FloatArray, frameCount: Int): Boolean {
        if (!isActive || frameCount <= 0) return false
        return nativeLtasFeedTarget(nativeHandle, left, right, frameCount) == 0
    }

    fun ltasComputeMatchEq(maxGainDb: Double = 9.0): List<LtasMatchBand> {
        if (!isActive) return emptyList()
        val packed = nativeLtasComputeMatchEq(nativeHandle, maxGainDb) ?: return emptyList()
        val count = packed.size / 3
        return List(count) { i ->
            LtasMatchBand(
                frequencyHz = packed[i * 3],
                gainDb = packed[i * 3 + 1],
                qFactor = packed[i * 3 + 2]
            )
        }
    }

    fun readTelemetry(): CoreTelemetrySnapshot {
        if (!isNativeAvailable) return CoreTelemetrySnapshot()
        val arr = nativeGetTelemetry(nativeHandle) ?: return CoreTelemetrySnapshot()
        if (arr.size < 9) return CoreTelemetrySnapshot()
        return CoreTelemetrySnapshot(
            inputRmsDbfs = arr[0],
            outputRmsDbfs = arr[1],
            outputTruePeakDbfs = arr[2],
            momentaryLufs = arr[3],
            shortTermLufs = arr[4],
            integratedLufs = arr[5],
            limiterGainReductionDb = arr[6],
            resonanceAvgReductionDb = arr[7],
            latencySamples = arr[8].toInt()
        )
    }

    fun reset() {
        if (isNativeAvailable) {
            nativeReset(nativeHandle)
        }
    }

    fun ensureInitialized() {
        if (libraryLoaded && nativeHandle == 0L) {
            nativeHandle = runCatching { nativeCreate(sampleRate, maxBlockSize) }.getOrDefault(0L)
            lastLoadedIrName = null
        }
    }

    override fun close() {
        if (libraryLoaded && nativeHandle != 0L) {
            nativeDestroy(nativeHandle)
            nativeHandle = 0L
        }
    }

    private external fun nativeVersion(): String
    private external fun nativeCreate(sampleRate: Double, maxBlockSize: Int): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeReset(handle: Long)
    private external fun nativeApplyBasicParams(
        handle: Long,
        bypassed: Boolean,
        preampDb: Double,
        autoPreamp: Boolean,
        isoGainsDb: DoubleArray,
        phaseMode: Int,
        dynamicEqEnabled: Boolean,
        resonanceEnabled: Boolean,
        resonanceDepth: Double,
        virtualBassEnabled: Boolean,
        virtualBassAmount: Double,
        excursionHpfEnabled: Boolean,
        excursionHpfHz: Double,
        multibandEnabled: Boolean,
        loudnessNormEnabled: Boolean,
        targetLufs: Double,
        limiterEnabled: Boolean,
        limiterCeilingDbfs: Double,
        autoLoudnessEnabled: Boolean,
        listeningVolumePct: Double,
        exciterMode: Int,
        exciterDrive: Double,
        exciterMix: Double,
        bs2bEnabled: Boolean,
        hrtfEnabled: Boolean,
        hrtfAzimuthDeg: Double,
        hrtfElevationDeg: Double
    ): Int

    private external fun nativeSetProPeq(
        handle: Long,
        enabled: Boolean,
        phaseMode: Int,
        bandCount: Int,
        types: IntArray,
        freqsHz: DoubleArray,
        gainsDb: DoubleArray,
        qFactors: DoubleArray,
        bandEnabled: BooleanArray
    ): Int

    private external fun nativeSetStudioFx(
        handle: Long,
        dynamicEqEnabled: Boolean,
        dynamicEqThresholdDb: Double,
        midSideEnabled: Boolean,
        midGainDb: Double,
        sideGainDb: Double,
        stereoWidth: Double,
        monoBassCutoffHz: Double,
        convolverEnabled: Boolean,
        convolverWet: Double,
        convolverGainDb: Double,
        bs2bCutoffHz: Double,
        bs2bFeedDb: Double
    ): Int

    private external fun nativeProcessInterleavedF32(
        handle: Long,
        interleavedLr: FloatArray,
        frameCount: Int
    ): Int

    private external fun nativeLoadIrWav(handle: Long, wavBytes: ByteArray): Int
    private external fun nativeLoadIrPcm(handle: Long, leftIr: FloatArray, rightIr: FloatArray): Int
    private external fun nativeClearIr(handle: Long): Int
    private external fun nativeLoadHrtfIr(handle: Long, leftHrir: FloatArray, rightHrir: FloatArray): Int
    private external fun nativeLtasBeginReference(handle: Long): Int
    private external fun nativeLtasFeedReference(handle: Long, left: FloatArray, right: FloatArray, frameCount: Int): Int
    private external fun nativeLtasBeginTarget(handle: Long): Int
    private external fun nativeLtasFeedTarget(handle: Long, left: FloatArray, right: FloatArray, frameCount: Int): Int
    private external fun nativeLtasComputeMatchEq(handle: Long, maxGainDb: Double): DoubleArray?
    private external fun nativeGetTelemetry(handle: Long): DoubleArray?

    companion object {
        val libraryLoaded: Boolean = try {
            System.loadLibrary("equiliser_core_jni")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }

        /**
         * Synthesizes a clean deterministic minimum-phase stereo room/booth/hall impulse response
         * (unity normalized) so FIR Convolver works out-of-the-box without bundled external .wav files.
         */
        fun synthesizeStudioIrPcm(
            irName: String,
            sampleRate: Double = 48000.0
        ): Pair<FloatArray, FloatArray> {
            val lower = irName.lowercase()
            val decaySec = when {
                lower.contains("hall") || lower.contains("concert") -> 0.42
                lower.contains("tube") || lower.contains("tape") -> 0.08
                lower.contains("booth") || lower.contains("nearfield") -> 0.14
                else -> 0.22
            }
            val length = (sampleRate * decaySec).toInt().coerceIn(256, 24000)
            val left = FloatArray(length)
            val right = FloatArray(length)
            left[0] = 0.85f
            right[0] = 0.85f
            val tapOffsetsMs = doubleArrayOf(3.2, 6.7, 11.4, 17.9, 26.5, 39.2)
            for ((idx, ms) in tapOffsetsMs.withIndex()) {
                val sampleIdx = (ms * sampleRate / 1000.0).toInt()
                if (sampleIdx in 1 until length) {
                    val amp = (0.28 * 0.72.pow(idx.toDouble())).toFloat()
                    left[sampleIdx] += if (idx % 2 == 0) amp else -amp * 0.85f
                    val rIdx = (sampleIdx + 17 + idx * 5).coerceAtMost(length - 1)
                    right[rIdx] += if (idx % 2 == 0) -amp * 0.88f else amp
                }
            }
            val tau = (length * 0.28).coerceAtLeast(32.0)
            for (n in 4 until length) {
                val env = exp(-n.toDouble() / tau)
                val lDiff = sin(n * 0.37 + 0.11) * sin(n * 0.071)
                val rDiff = sin(n * 0.41 + 1.07) * sin(n * 0.067)
                left[n] += (lDiff * env * 0.06).toFloat()
                right[n] += (rDiff * env * 0.06).toFloat()
            }
            return left to right
        }
    }
}
