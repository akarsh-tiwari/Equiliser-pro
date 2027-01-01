package com.equiliser.dsp.audio.mic

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import com.equiliser.dsp.audio.DspEngineManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Smart Auto-Ducking ("DJ Talkover Mode") controller for Live Mic.
 *
 * Behavior when the Formant Human-Voice VAD detects speech:
 * - Never pauses or kills background music (Spotify, YouTube, local player).
 * - Requests non-pausing `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` only during active speech so
 *   compliant external apps gently duck themselves while keeping playback running.
 * - Simultaneously attenuates `DspEngineManager` Session 0 / per-app `DynamicsProcessing`
 *   input gain (or fallback `Equalizer` bands) with zero system volume UI popups:
 *   - Fast attack: 22 ms down to target duck ratio (default 22% / ~-13.1 dB)
 *   - Hangover hold: 300 ms after speech stops so music doesn't pump between words
 *   - Smooth release: 400 ms fade back up to exact 0.0 dB (100% original level)
 * - Optional `STREAM_MUSIC` fallback (`flags = 0`, zero system popup) when DSP is bypassed
 *   and the user explicitly enables it, saving and restoring the exact original stream index.
 */
class AudioDuckingController(
    context: Context,
    private val onDuckStateChanged: (Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var dspEngine: DspEngineManager? = null

    @Volatile
    private var enabled: Boolean = true

    @Volatile
    private var duckLevelPercent: Float = 22f // 15%..40%

    @Volatile
    private var streamFallbackEnabled: Boolean = false

    @Volatile
    private var currentAttenDb: Float = 0f

    @Volatile
    private var isDucked: Boolean = false

    @Volatile
    private var focusHeld: Boolean = false

    @Volatile
    private var savedMusicVolumeIndex: Int? = null

    private var rampJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener {
        // Intentionally ignore loss callbacks for talkover ducking; we only borrow transient duck.
    }

    fun attachDspEngine(engine: DspEngineManager) {
        dspEngine = engine
    }

    fun configure(
        enabled: Boolean,
        duckLevelPercent: Float,
        streamFallbackEnabled: Boolean
    ) {
        this.enabled = enabled
        this.duckLevelPercent = duckLevelPercent.coerceIn(15f, 40f)
        this.streamFallbackEnabled = streamFallbackEnabled
        if (!enabled && (isDucked || focusHeld || savedMusicVolumeIndex != null || abs(currentAttenDb) > 0.01f)) {
            releaseImmediate()
        }
    }

    fun onHumanSpeakingChanged(speaking: Boolean) {
        if (!enabled) return
        if (speaking) {
            triggerDuckAttack()
        } else {
            triggerHoldAndRelease()
        }
    }

    private fun triggerDuckAttack() {
        rampJob?.cancel()
        requestTransientDuckFocus()

        val targetRatio = (duckLevelPercent / 100f).coerceIn(0.15f, 0.40f)
        val targetDb = (20.0 * log10(targetRatio.toDouble())).toFloat().coerceIn(-20f, -6f)
        val startDb = currentAttenDb
        val attackMs = 22L
        val stepMs = 4L

        setDuckedState(true)

        // Apply optional silent STREAM_MUSIC fallback only if DSP engine is not actively processing
        val engine = dspEngine
        val useStreamFallback = streamFallbackEnabled && (engine == null || !engine.isDspOutputActive)
        if (useStreamFallback) {
            applyStreamMusicDuck(targetRatio)
        }

        rampJob = scope.launch {
            val steps = (attackMs / stepMs).toInt().coerceAtLeast(1)
            for (i in 1..steps) {
                if (!isActive) return@launch
                val t = i.toFloat() / steps.toFloat()
                // Fast exponential-feel ease-out curve for crisp DJ talkover punch
                val eased = 1f - (1f - t) * (1f - t)
                val nextDb = startDb + (targetDb - startDb) * eased
                applyDspDuckDb(nextDb)
                delay(stepMs)
            }
            applyDspDuckDb(targetDb)
        }
    }

    private fun triggerHoldAndRelease() {
        rampJob?.cancel()
        rampJob = scope.launch {
            // 300 ms hangover hold so music never pumps between syllables or short pauses
            delay(HOLD_MS)
            if (!isActive) return@launch

            val startDb = currentAttenDb
            val releaseMs = 400L
            val stepMs = 16L
            val steps = (releaseMs / stepMs).toInt().coerceAtLeast(1)

            val savedIdx = savedMusicVolumeIndex
            val curIdx = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()

            for (i in 1..steps) {
                if (!isActive) return@launch
                val t = i.toFloat() / steps.toFloat()
                // Smooth cubic ease-in-out release back to 100% original music volume
                val eased = t * t * (3f - 2f * t)
                val nextDb = startDb * (1f - eased)
                applyDspDuckDb(nextDb)

                if (savedIdx != null && curIdx != null && savedIdx > curIdx) {
                    val interp = (curIdx + (savedIdx - curIdx) * eased).roundToInt().coerceIn(curIdx, savedIdx)
                    setStreamMusicVolumeSilent(interp)
                }
                delay(stepMs)
            }

            applyDspDuckDb(0f)
            restoreStreamMusicVolumeExact()
            abandonTransientDuckFocus()
            setDuckedState(false)
        }
    }

    fun releaseImmediate() {
        rampJob?.cancel()
        rampJob = null
        applyDspDuckDb(0f)
        restoreStreamMusicVolumeExact()
        abandonTransientDuckFocus()
        setDuckedState(false)
    }

    private fun applyDspDuckDb(db: Float) {
        val clamped = db.coerceIn(-48f, 0f)
        currentAttenDb = clamped
        dspEngine?.setTalkoverDuckingDb(clamped)
    }

    private fun setDuckedState(ducked: Boolean) {
        if (isDucked != ducked) {
            isDucked = ducked
            onDuckStateChanged(ducked)
        }
    }

    private fun applyStreamMusicDuck(targetRatio: Float) {
        if (savedMusicVolumeIndex != null) return
        val current = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: return
        if (current <= 0) return
        savedMusicVolumeIndex = current
        val targetIndex = (current * targetRatio).roundToInt().coerceIn(0, current)
        if (targetIndex < current) {
            setStreamMusicVolumeSilent(targetIndex)
        }
    }

    private fun restoreStreamMusicVolumeExact() {
        val saved = savedMusicVolumeIndex ?: return
        savedMusicVolumeIndex = null
        setStreamMusicVolumeSilent(saved)
    }

    private fun setStreamMusicVolumeSilent(index: Int) {
        runCatching {
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val safe = index.coerceIn(0, maxVol)
            // flags = 0 strictly avoids triggering the system volume slider popup
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, safe, 0)
        }
    }

    private fun requestTransientDuckFocus() {
        if (focusHeld) return
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
                .also { focusRequest = it }
            runCatching { audioManager.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                audioManager.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        }
        focusHeld = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }

    private fun abandonTransientDuckFocus() {
        if (!focusHeld) return
        focusHeld = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { req -> runCatching { audioManager.abandonAudioFocusRequest(req) } }
        } else {
            @Suppress("DEPRECATION")
            runCatching { audioManager.abandonAudioFocus(focusChangeListener) }
        }
    }

    companion object {
        private const val HOLD_MS = 300L
    }
}
