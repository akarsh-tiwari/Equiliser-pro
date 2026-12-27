package com.equiliser.dsp.audio

import com.equiliser.dsp.BuildConfig
import com.equiliser.dsp.model.PersistedDspConfig

/**
 * Feature-flagged Android JNI bridge to the shared C++20 64-bit SIMD `libequiliser_core` engine.
 *
 * By default (`BuildConfig.CORE_DSP_V2_DEFAULT_ENABLED == false`), Equiliser Pro continues to run
 * the verified Android AudioFX `DspEngineManager` pipeline as fallback until native NDK parity is
 * explicitly enabled or validated on-device.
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

    private var nativeHandle: Long = 0L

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
        linearPhaseEnabled: Boolean = false,
        exciterMode: Int = 0,
        resonanceDepth: Double = 0.0,
        loudnessNormEnabled: Boolean = false
    ): Boolean {
        if (!isActive) return false
        val iso = DoubleArray(10) { idx ->
            config.bands.getOrNull(idx)?.let { b -> if (b.enabled) b.gainDb.toDouble() else 0.0 } ?: 0.0
        }
        val status = nativeApplyBasicParams(
            handle = nativeHandle,
            bypassed = !config.dspEnabled,
            preampDb = config.preampDb.toDouble(),
            autoPreamp = config.autoPreamp,
            isoGainsDb = iso,
            phaseMode = if (linearPhaseEnabled) 1 else 0,
            dynamicEqEnabled = false,
            resonanceEnabled = resonanceDepth > 0.01,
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
            exciterDrive = if (exciterMode > 0) 0.35 else 0.0,
            exciterMix = if (exciterMode > 0) 0.5 else 0.0,
            bs2bEnabled = config.binaural3dEnabled,
            hrtfEnabled = config.binaural3dEnabled,
            hrtfAzimuthDeg = 0.0,
            hrtfElevationDeg = 0.0
        )
        return status == 0
    }

    fun processInterleavedStereo(buffer: FloatArray, frameCount: Int): Boolean {
        if (!isActive || frameCount <= 0 || buffer.size < frameCount * 2) return false
        return nativeProcessInterleavedF32(nativeHandle, buffer, frameCount) == 0
    }

    fun loadImpulseResponseWav(wavBytes: ByteArray): Boolean {
        if (!isActive || wavBytes.isEmpty()) return false
        return nativeLoadIrWav(nativeHandle, wavBytes) == 0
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

    private external fun nativeProcessInterleavedF32(
        handle: Long,
        interleavedLr: FloatArray,
        frameCount: Int
    ): Int

    private external fun nativeLoadIrWav(handle: Long, wavBytes: ByteArray): Int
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
    }
}
