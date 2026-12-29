package com.equiliser.dsp.audio.power

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

data class AmbientMixerState(
    @SerializedName("enabled") val enabled: Boolean = false,
    @SerializedName("masterLevel") val masterLevel: Float = 0.35f,
    @SerializedName("rainLevel") val rainLevel: Float = 0.55f,
    @SerializedName("brownNoiseLevel") val brownNoiseLevel: Float = 0.35f,
    @SerializedName("vinylCrackleLevel") val vinylCrackleLevel: Float = 0.25f,
    @SerializedName("syncWithSleepTimer") val syncWithSleepTimer: Boolean = true
) {
    fun clamped(): AmbientMixerState = copy(
        masterLevel = masterLevel.coerceIn(0f, 1f),
        rainLevel = rainLevel.coerceIn(0f, 1f),
        brownNoiseLevel = brownNoiseLevel.coerceIn(0f, 1f),
        vinylCrackleLevel = vinylCrackleLevel.coerceIn(0f, 1f)
    )
}

/**
 * Lock-free procedural Ambient Focus / Sleep Sound Mixer.
 * Layers synthesized Rain, Brown Noise, and Vinyl Crackle beneath music/sleep timer
 * using a lightweight stereo AudioTrack (zero external audio asset bloat, zero network).
 */
class AmbientSoundMixerEngine {

    companion object {
        private const val TAG = "AmbientSoundMixer"
        const val SAMPLE_RATE = 44_100
        private const val FRAMES_PER_CHUNK = 1024

        /**
         * Pure deterministic stereo synthesis kernel (zero heap allocations inside frame loop)
         * usable both by the real-time audio worker thread and JVM unit tests.
         */
        fun synthesizeStereoChunk(
            outPcm16: ShortArray,
            state: AmbientMixerState,
            fadeGainLinear: Float,
            dspState: SynthState
        ) {
            val frames = outPcm16.size / 2
            val safeFade = if (fadeGainLinear.isFinite()) fadeGainLinear.coerceIn(0f, 1f) else 0f
            val safeMaster = if (state.masterLevel.isFinite()) state.masterLevel.coerceIn(0f, 1f) else 0f
            val master = (safeMaster * safeFade * 0.42f)
            val rainGain = if (state.rainLevel.isFinite()) state.rainLevel.coerceIn(0f, 1f) else 0f
            val brownGain = if (state.brownNoiseLevel.isFinite()) state.brownNoiseLevel.coerceIn(0f, 1f) else 0f
            val vinylGain = if (state.vinylCrackleLevel.isFinite()) state.vinylCrackleLevel.coerceIn(0f, 1f) else 0f

            for (i in 0 until frames) {
                val rL = dspState.nextWhite()
                val rR = dspState.nextWhite()

                // 1. Rain: soft pink-ish filtered stereo bed + subtle stochastic droplet impulses
                dspState.pinkL0 = 0.997f * dspState.pinkL0 + rL * 0.029f
                dspState.pinkL1 = 0.985f * dspState.pinkL1 + rL * 0.032f
                dspState.pinkL2 = 0.950f * dspState.pinkL2 + rL * 0.048f
                val rainBedL = (dspState.pinkL0 + dspState.pinkL1 + dspState.pinkL2 + rL * 0.035f) * 0.85f

                dspState.pinkR0 = 0.997f * dspState.pinkR0 + rR * 0.029f
                dspState.pinkR1 = 0.985f * dspState.pinkR1 + rR * 0.032f
                dspState.pinkR2 = 0.950f * dspState.pinkR2 + rR * 0.048f
                val rainBedR = (dspState.pinkR0 + dspState.pinkR1 + dspState.pinkR2 + rR * 0.035f) * 0.85f

                val dropTrigger = dspState.nextUniform01()
                if (dropTrigger > 0.99935f) {
                    dspState.dropEnvL = 0.35f + (dropTrigger - 0.99935f) * 450f
                }
                if (dropTrigger < 0.00065f) {
                    dspState.dropEnvR = 0.35f + (0.00065f - dropTrigger) * 450f
                }
                dspState.dropEnvL *= 0.988f
                dspState.dropEnvR *= 0.988f
                val rainL = rainBedL + rL * dspState.dropEnvL * 0.45f
                val rainR = rainBedR + rR * dspState.dropEnvR * 0.45f

                // 2. Brown noise: leaky integrator with gentle stereo decorrelation
                dspState.brownL = (dspState.brownL + rL * 0.022f) * 0.994f
                dspState.brownR = (dspState.brownR + rR * 0.022f) * 0.994f
                if (dspState.brownL > 1f) dspState.brownL = 1f else if (dspState.brownL < -1f) dspState.brownL = -1f
                if (dspState.brownR > 1f) dspState.brownR = 1f else if (dspState.brownR < -1f) dspState.brownR = -1f
                val brownL = dspState.brownL * 1.35f
                val brownR = dspState.brownR * 1.35f

                // 3. Vinyl crackle: warm low hiss + rare micro dust pops + subtle 50Hz warmth
                dspState.vinylPhase += (2.0 * PI * 50.0 / SAMPLE_RATE).toFloat()
                if (dspState.vinylPhase > (2.0 * PI).toFloat()) {
                    dspState.vinylPhase -= (2.0 * PI).toFloat()
                }
                val vinylWarm = sin(dspState.vinylPhase) * 0.018f
                dspState.vinylHpL = 0.85f * (dspState.vinylHpL + rL - dspState.prevWhiteL)
                dspState.prevWhiteL = rL
                dspState.vinylHpR = 0.85f * (dspState.vinylHpR + rR - dspState.prevWhiteR)
                dspState.prevWhiteR = rR

                val popRoll = dspState.nextUniform01()
                var popL = 0f
                var popR = 0f
                if (popRoll > 0.99965f) {
                    popL = (0.45f + (popRoll - 0.99965f) * 900f) * if (rL >= 0f) 1f else -1f
                    popR = popL * 0.65f
                } else if (popRoll < 0.00028f) {
                    popR = (0.40f + (0.00028f - popRoll) * 850f) * if (rR >= 0f) 1f else -1f
                    popL = popR * 0.55f
                }
                val vinylL = vinylWarm + dspState.vinylHpL * 0.045f + popL * 0.55f
                val vinylR = vinylWarm + dspState.vinylHpR * 0.045f + popR * 0.55f

                // Smooth master gain ramp to eliminate clicks on start/stop/slider drag
                dspState.smoothedMaster += (master - dspState.smoothedMaster) * 0.004f
                val mixL = ((rainL * rainGain + brownL * brownGain + vinylL * vinylGain) * dspState.smoothedMaster)
                    .coerceIn(-0.98f, 0.98f)
                val mixR = ((rainR * rainGain + brownR * brownGain + vinylR * vinylGain) * dspState.smoothedMaster)
                    .coerceIn(-0.98f, 0.98f)

                outPcm16[i * 2] = (mixL * 32767f).toInt().toShort()
                outPcm16[i * 2 + 1] = (mixR * 32767f).toInt().toShort()
            }
        }
    }

    class SynthState(seed: Long = 0x5EED105AL) {
        private var rngState: Long = if (seed == 0L) 0x5EED105AL else seed
        var pinkL0: Float = 0f
        var pinkL1: Float = 0f
        var pinkL2: Float = 0f
        var pinkR0: Float = 0f
        var pinkR1: Float = 0f
        var pinkR2: Float = 0f
        var dropEnvL: Float = 0f
        var dropEnvR: Float = 0f
        var brownL: Float = 0f
        var brownR: Float = 0f
        var vinylHpL: Float = 0f
        var vinylHpR: Float = 0f
        var prevWhiteL: Float = 0f
        var prevWhiteR: Float = 0f
        var vinylPhase: Float = 0f
        var smoothedMaster: Float = 0f

        fun nextUniform01(): Float {
            // Fast xorshift64* PRNG (zero allocation, real-time safe)
            var x = rngState
            x = x xor (x ushr 12)
            x = x xor (x shl 25)
            x = x xor (x ushr 27)
            rngState = x
            val bits = ((x * 0x2545F4914F6CDD1DL) ushr 40).toInt()
            return bits / 16777216.0f
        }

        fun nextWhite(): Float = nextUniform01() * 2.0f - 1.0f
    }

    private val _state = MutableStateFlow(AmbientMixerState())
    val state: StateFlow<AmbientMixerState> = _state.asStateFlow()

    private val configRef = AtomicReference(AmbientMixerState())
    private val running = AtomicBoolean(false)

    @Volatile
    private var sleepFadeAttenuationDb: Float = 0f

    @Volatile
    private var workerThread: Thread? = null
    @Volatile
    private var activeTrack: AudioTrack? = null
    @Volatile
    private var workerGeneration: Long = 0L

    fun updateState(transform: (AmbientMixerState) -> AmbientMixerState) {
        val next = transform(configRef.get()).clamped()
        configRef.set(next)
        _state.value = next
        if (next.enabled) {
            startIfNeeded()
        } else {
            stop()
        }
    }

    fun setState(newState: AmbientMixerState) {
        val clean = newState.clamped()
        configRef.set(clean)
        _state.value = clean
        if (clean.enabled) {
            startIfNeeded()
        } else {
            stop()
        }
    }

    fun setSleepFadeAttenuationDb(attenuationDb: Float) {
        sleepFadeAttenuationDb = attenuationDb.coerceIn(-60f, 0f)
    }

    fun onSleepTimerExpired() {
        val current = configRef.get()
        if (current.enabled && current.syncWithSleepTimer) {
            setState(current.copy(enabled = false))
        }
    }

    @Synchronized
    private fun startIfNeeded() {
        if (running.get()) return
        running.set(true)
        val gen = ++workerGeneration
        val thread = Thread({ runAudioLoop(gen) }, "EquiliserAmbientMixer").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
        }
        workerThread = thread
        thread.start()
    }

    @Synchronized
    fun stop() {
        workerGeneration++
        running.set(false)
        val t = activeTrack
        activeTrack = null
        runCatching { t?.pause(); t?.flush(); t?.stop() }
        workerThread?.interrupt()
        workerThread = null
    }

    private fun runAudioLoop(gen: Long) {
        var track: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(FRAMES_PER_CHUNK * 4)

            val created = AudioTrack.Builder()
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
            track = created
            if (created.state != AudioTrack.STATE_INITIALIZED) return
            if (gen != workerGeneration || !running.get()) return
            activeTrack = created
            created.play()
            val pcmBuffer = ShortArray(FRAMES_PER_CHUNK * 2)
            val synthState = SynthState()

            while (gen == workerGeneration && running.get() && !Thread.currentThread().isInterrupted) {
                val cfg = configRef.get()
                if (!cfg.enabled) break
                val fadeDb = if (cfg.syncWithSleepTimer) sleepFadeAttenuationDb else 0f
                val fadeLin = if (fadeDb <= -55f) 0f else 10.0.pow(fadeDb / 20.0).toFloat()
                synthesizeStereoChunk(pcmBuffer, cfg, fadeLin, synthState)
                val written = created.write(pcmBuffer, 0, pcmBuffer.size, AudioTrack.WRITE_BLOCKING)
                if (written < 0) break
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Ambient mixer stopped: ${t.message}")
        } finally {
            if (activeTrack === track) activeTrack = null
            if (gen == workerGeneration) {
                running.set(false)
            }
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
    }
}
