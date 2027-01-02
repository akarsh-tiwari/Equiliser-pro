package com.equiliser.dsp.audio.mic

/**
 * JNI bridge to Google Oboe (AAudio / OpenSL ES) full-duplex Live Mic engine
 * (`libequiliser_live_mic_jni.so`). Gracefully reports `libraryLoaded == false` when NDK/Oboe
 * binaries are not bundled in the build so `LiveMicController` seamlessly uses the single
 * Kotlin `AudioRecord` + `AudioTrack` DSP engine.
 */
class LiveMicNativeBridge : AutoCloseable {

    interface SpeakingListener {
        fun onHumanSpeakingChanged(speaking: Boolean)
    }

    @Volatile
    private var nativeHandle: Long = 0L

    val isAvailable: Boolean
        get() = libraryLoaded && nativeHandle != 0L

    init {
        if (libraryLoaded) {
            nativeHandle = runCatching { nativeCreate() }.getOrDefault(0L)
        }
    }

    fun ensureCreated(): Boolean {
        if (!libraryLoaded) return false
        if (nativeHandle == 0L) {
            nativeHandle = runCatching { nativeCreate() }.getOrDefault(0L)
        }
        return nativeHandle != 0L
    }

    fun setSpeakingListener(listener: SpeakingListener?): Boolean {
        if (!ensureCreated()) return false
        return runCatching { nativeSetSpeakingListener(nativeHandle, listener) }.getOrDefault(false)
    }

    fun start(
        inputDeviceId: Int,
        outputDeviceId: Int,
        isBluetoothInput: Boolean,
        isBluetoothOutput: Boolean
    ): Boolean {
        if (!ensureCreated()) return false
        return runCatching {
            nativeStart(
                handle = nativeHandle,
                inputDeviceId = inputDeviceId,
                outputDeviceId = outputDeviceId,
                isBluetoothInput = isBluetoothInput,
                isBluetoothOutput = isBluetoothOutput
            )
        }.getOrDefault(false)
    }

    fun stop() {
        val h = nativeHandle
        if (h != 0L) {
            runCatching { nativeStop(h) }
        }
    }

    fun setMuted(muted: Boolean) {
        val h = nativeHandle
        if (h != 0L) {
            runCatching { nativeSetMuted(h, muted) }
        }
    }

    fun setSafetyAttenuation(active: Boolean) {
        val h = nativeHandle
        if (h != 0L) {
            runCatching { nativeSetSafetyAttenuation(h, active) }
        }
    }

    fun setRecordingEnabled(enabled: Boolean) {
        val h = nativeHandle
        if (h != 0L) {
            runCatching { nativeSetRecordingEnabled(h, enabled) }
        }
    }

    fun applyParams(params: LiveMicParams) {
        val h = nativeHandle
        if (h == 0L) return
        runCatching {
            nativeSetParams(
                handle = h,
                preampGainDb = params.preampGainDb,
                bassBoostDb = params.bassBoostDb,
                bassFreqHz = params.bassFreqHz,
                vocalPresenceDb = params.vocalPresenceDb,
                vocalPresenceFreqHz = params.vocalPresenceFreqHz,
                rumbleHpfHz = params.rumbleHpfHz,
                noiseGateEnabled = params.noiseGateEnabled,
                noiseGateThresholdDb = params.noiseGateThresholdDb,
                strictVoiceVadEnabled = params.strictVoiceVadEnabled,
                dePlosiveEnabled = params.dePlosiveEnabled,
                dePlosiveStrength = params.dePlosiveStrength,
                agcEnabled = params.agcEnabled,
                agcTargetDb = params.agcTargetDb,
                agcMaxBoostDb = params.agcMaxBoostDb,
                compThresholdDb = params.compThresholdDb,
                compRatio = params.compRatio,
                limiterCeilingDb = params.limiterCeilingDb,
                freqShiftEnabled = params.freqShiftEnabled,
                freqShiftHz = params.freqShiftHz,
                phaseInvertEnabled = params.phaseInvertEnabled,
                autoNotchEnabled = params.autoNotchEnabled,
                panicDuckingEnabled = params.panicDuckingEnabled
            )
        }
    }

    fun readRecordedPcm(outBuffer: FloatArray, maxSamples: Int): Int {
        val h = nativeHandle
        if (h == 0L || maxSamples <= 0) return 0
        return runCatching { nativeReadRecordedPcm(h, outBuffer, maxSamples) }.getOrDefault(0)
    }

    fun readTelemetry(outValues27: FloatArray): Boolean {
        val h = nativeHandle
        if (h == 0L || outValues27.size < 27) return false
        return runCatching { nativeReadTelemetry(h, outValues27) }.getOrDefault(false)
    }

    fun getActualDeviceIds(outIds2: IntArray): Boolean {
        val h = nativeHandle
        if (h == 0L || outIds2.size < 2) return false
        return runCatching { nativeGetActualDeviceIds(h, outIds2) }.getOrDefault(false)
    }

    override fun close() {
        val h = nativeHandle
        nativeHandle = 0L
        if (h != 0L) {
            runCatching {
                nativeStop(h)
                nativeDestroy(h)
            }
        }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeSetSpeakingListener(handle: Long, listener: SpeakingListener?): Boolean
    private external fun nativeStart(
        handle: Long,
        inputDeviceId: Int,
        outputDeviceId: Int,
        isBluetoothInput: Boolean,
        isBluetoothOutput: Boolean
    ): Boolean
    private external fun nativeStop(handle: Long)
    private external fun nativeSetMuted(handle: Long, muted: Boolean)
    private external fun nativeSetSafetyAttenuation(handle: Long, active: Boolean)
    private external fun nativeSetRecordingEnabled(handle: Long, enabled: Boolean)
    private external fun nativeSetParams(
        handle: Long,
        preampGainDb: Float,
        bassBoostDb: Float,
        bassFreqHz: Float,
        vocalPresenceDb: Float,
        vocalPresenceFreqHz: Float,
        rumbleHpfHz: Float,
        noiseGateEnabled: Boolean,
        noiseGateThresholdDb: Float,
        strictVoiceVadEnabled: Boolean,
        dePlosiveEnabled: Boolean,
        dePlosiveStrength: Float,
        agcEnabled: Boolean,
        agcTargetDb: Float,
        agcMaxBoostDb: Float,
        compThresholdDb: Float,
        compRatio: Float,
        limiterCeilingDb: Float,
        freqShiftEnabled: Boolean,
        freqShiftHz: Float,
        phaseInvertEnabled: Boolean,
        autoNotchEnabled: Boolean,
        panicDuckingEnabled: Boolean
    )
    private external fun nativeReadRecordedPcm(handle: Long, outBuffer: FloatArray, maxSamples: Int): Int
    private external fun nativeReadTelemetry(handle: Long, outValues27: FloatArray): Boolean
    private external fun nativeGetActualDeviceIds(handle: Long, outIds2: IntArray): Boolean

    companion object {
        val libraryLoaded: Boolean = try {
            System.loadLibrary("equiliser_live_mic_jni")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
