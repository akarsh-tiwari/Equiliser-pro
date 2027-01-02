package com.equiliser.dsp.audio.mic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

@Immutable
data class SystemVolumeState(
    val currentVolume: Int = 0,
    val maxVolume: Int = 15,
    val percentage: Float = 0f,
    val isMuted: Boolean = false,
    val lastChangeSeq: Long = 0L,
    val lastDirection: Int = 0 // +1 up, -1 down, 0 neutral/initial
)

/**
 * Lifecycle-safe reactive observer for Android `STREAM_MUSIC` hardware volume changes.
 * Combines `Settings.System.CONTENT_URI` ContentObserver with `android.media.VOLUME_CHANGED_ACTION`
 * BroadcastReceiver so hardware Volume Up/Down presses are reflected instantaneously across
 * Foreground Service, Lock-Screen HUD, Live Mic screen, and Main screen.
 */
class SystemVolumeObserver(context: Context) {

    private val appCtx = context.applicationContext
    private val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(readSnapshot(prevSeq = 0L, prevVol = -1, forceDirection = null))
    val state: StateFlow<SystemVolumeState> = _state.asStateFlow()

    private var registered = false
    private var lastObservedVol = _state.value.currentVolume

    private val contentObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            refreshFromSystem(emitIfUnchanged = false)
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_VOLUME_CHANGED) return
            val streamType = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, AudioManager.STREAM_MUSIC)
            if (streamType == AudioManager.STREAM_MUSIC) {
                refreshFromSystem(emitIfUnchanged = false)
            }
        }
    }

    fun start() {
        if (registered) return
        registered = true
        refreshFromSystem(emitIfUnchanged = true)
        runCatching {
            appCtx.contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                contentObserver
            )
        }
        runCatching {
            val filter = IntentFilter(ACTION_VOLUME_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // System protected broadcast requires RECEIVER_EXPORTED on API 33+ for reliable delivery.
                appCtx.registerReceiver(volumeReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appCtx.registerReceiver(volumeReceiver, filter)
            }
        }
    }

    fun stop() {
        if (!registered) return
        registered = false
        runCatching { appCtx.contentResolver.unregisterContentObserver(contentObserver) }
        runCatching { appCtx.unregisterReceiver(volumeReceiver) }
    }

    fun refreshFromSystem(emitIfUnchanged: Boolean = false) {
        val current = _state.value
        val next = readSnapshot(prevSeq = current.lastChangeSeq, prevVol = lastObservedVol, forceDirection = null)
        val changed = next.currentVolume != current.currentVolume ||
            next.maxVolume != current.maxVolume ||
            next.isMuted != current.isMuted
        if (changed || emitIfUnchanged) {
            lastObservedVol = next.currentVolume
            _state.value = next
        }
    }

    /**
     * Triggers an immediate spring animation pulse in HUD/UI even when volume hits 0 or max bounds.
     */
    fun notifyHardwareKeyPulse(direction: Int) {
        val current = _state.value
        val dir = when {
            direction > 0 -> 1
            direction < 0 -> -1
            else -> current.lastDirection
        }
        val next = readSnapshot(
            prevSeq = current.lastChangeSeq,
            prevVol = lastObservedVol,
            forceDirection = dir
        )
        lastObservedVol = next.currentVolume
        _state.value = next.copy(
            lastChangeSeq = current.lastChangeSeq + 1L,
            lastDirection = dir
        )
    }

    fun adjustVolume(direction: Int, showSystemUi: Boolean = true): SystemVolumeState {
        val flags = if (showSystemUi) AudioManager.FLAG_SHOW_UI else 0
        runCatching {
            val adj = when {
                direction > 0 -> AudioManager.ADJUST_RAISE
                direction < 0 -> AudioManager.ADJUST_LOWER
                else -> AudioManager.ADJUST_SAME
            }
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, adj, flags)
        }
        val current = _state.value
        val dir = when {
            direction > 0 -> 1
            direction < 0 -> -1
            else -> 0
        }
        val next = readSnapshot(prevSeq = current.lastChangeSeq, prevVol = lastObservedVol, forceDirection = dir)
        lastObservedVol = next.currentVolume
        _state.value = next.copy(
            lastChangeSeq = if (dir != 0) current.lastChangeSeq + 1L else next.lastChangeSeq,
            lastDirection = if (dir != 0) dir else next.lastDirection
        )
        return _state.value
    }

    fun setVolumeIndex(index: Int, showSystemUi: Boolean = true): SystemVolumeState {
        val maxVol = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
            .getOrDefault(15)
            .coerceAtLeast(1)
        val clamped = index.coerceIn(0, maxVol)
        val flags = if (showSystemUi) AudioManager.FLAG_SHOW_UI else 0
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, flags)
        }
        refreshFromSystem(emitIfUnchanged = true)
        return _state.value
    }

    fun setVolumePercent(percent01: Float, showSystemUi: Boolean = false): SystemVolumeState {
        val maxVol = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
            .getOrDefault(15)
            .coerceAtLeast(1)
        val targetIndex = (percent01.coerceIn(0f, 1f) * maxVol).roundToInt()
        return setVolumeIndex(targetIndex, showSystemUi = showSystemUi)
    }

    private fun readSnapshot(prevSeq: Long, prevVol: Int, forceDirection: Int?): SystemVolumeState {
        val maxVol = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
            .getOrDefault(15)
            .coerceAtLeast(1)
        val curVol = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }
            .getOrDefault(0)
            .coerceIn(0, maxVol)
        val muted = curVol == 0 || runCatching {
            audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
        }.getOrDefault(false)
        val dir = forceDirection ?: when {
            prevVol < 0 -> 0
            curVol > prevVol -> 1
            curVol < prevVol -> -1
            else -> 0
        }
        val nextSeq = if (prevVol >= 0 && curVol != prevVol) prevSeq + 1L else prevSeq
        return SystemVolumeState(
            currentVolume = curVol,
            maxVolume = maxVol,
            percentage = (curVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f),
            isMuted = muted,
            lastChangeSeq = nextSeq,
            lastDirection = dir
        )
    }

    companion object {
        const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    }
}
