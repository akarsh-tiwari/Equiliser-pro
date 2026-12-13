package com.equiliser.dsp.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.view.HapticFeedbackConstants
import android.view.View
import com.equiliser.dsp.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Low-latency tactile UI SoundPool pop player + 2.5s studio preset preview loop routed through active DSP.
 */
class UiSoundAndPreviewController(context: Context) {

    private val appContext = context.applicationContext

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val popSoundId: Int = runCatching {
        soundPool.load(appContext, R.raw.ui_pop, 1)
    }.getOrDefault(0)

    private var previewPlayer: MediaPlayer? = null
    private var previewSessionId: Int = -1
    private var lastLeftVol: Float = 1.0f
    private var lastRightVol: Float = 1.0f

    private val _isPreviewPlaying = MutableStateFlow(false)
    val isPreviewPlaying: StateFlow<Boolean> = _isPreviewPlaying.asStateFlow()

    fun playTap(view: View?, enabled: Boolean) {
        view?.performHapticFeedback(
            HapticFeedbackConstants.CLOCK_TICK,
            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
        )
        if (enabled && popSoundId > 0) {
            runCatching {
                soundPool.play(popSoundId, 0.36f, 0.36f, 1, 0, 1.0f)
            }
        }
    }

    @Synchronized
    fun triggerPreview(dspEngine: DspEngineManager) {
        stopPreview(dspEngine)
        val mp = runCatching { MediaPlayer.create(appContext, R.raw.preset_preview_sample) }.getOrNull()
            ?: return
        val sid = runCatching { mp.audioSessionId }.getOrDefault(-1)
        previewPlayer = mp
        previewSessionId = sid

        if (sid > 0) {
            dspEngine.onAppAudioSessionOpened(sid, appContext.packageName)
        }

        mp.setOnCompletionListener {
            stopPreview(dspEngine)
        }
        mp.setOnErrorListener { _, _, _ ->
            stopPreview(dspEngine)
            true
        }

        val started = runCatching {
            mp.isLooping = false
            mp.setVolume(lastLeftVol, lastRightVol)
            mp.start()
            true
        }.getOrDefault(false)

        _isPreviewPlaying.value = started
        if (!started) {
            stopPreview(dspEngine)
        }
    }

    @Synchronized
    fun stopPreview(dspEngine: DspEngineManager? = null) {
        val player = previewPlayer
        val sid = previewSessionId
        previewPlayer = null
        previewSessionId = -1
        _isPreviewPlaying.value = false

        if (player != null) {
            runCatching {
                if (player.isPlaying) {
                    player.stop()
                }
                player.release()
            }
        }
        if (sid > 0) {
            dspEngine?.onAppAudioSessionClosed(sid)
        }
    }

    @Synchronized
    fun applyStereoVolumes(left: Float, right: Float) {
        lastLeftVol = left.coerceIn(0f, 1f)
        lastRightVol = right.coerceIn(0f, 1f)
        val player = previewPlayer ?: return
        runCatching {
            if (player.isPlaying) {
                player.setVolume(lastLeftVol, lastRightVol)
            }
        }
    }

    fun releaseAll(dspEngine: DspEngineManager? = null) {
        stopPreview(dspEngine)
        runCatching { soundPool.release() }
    }
}
