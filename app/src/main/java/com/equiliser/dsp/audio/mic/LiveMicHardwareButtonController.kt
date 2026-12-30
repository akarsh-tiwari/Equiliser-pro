package com.equiliser.dsp.audio.mic

import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent

enum class HardwareMicCommand {
    NONE,
    ACTIVATE_MIC_ON,
    DEACTIVATE_MIC_OFF,
    TOGGLE_MIC
}

/**
 * Pure, unit-testable state/debounce resolver for hardware Volume & Headset buttons.
 */
class HardwareButtonActionResolver(
    private val debounceMs: Long = 280L
) {
    private var lastAcceptedMs: Long = -10_000L
    private var lastCommand: HardwareMicCommand = HardwareMicCommand.NONE

    fun reset() {
        lastAcceptedMs = -10_000L
        lastCommand = HardwareMicCommand.NONE
    }

    fun resolveVolumeDirection(direction: Int, nowMs: Long): HardwareMicCommand {
        val cmd = when {
            direction > 0 -> HardwareMicCommand.ACTIVATE_MIC_ON
            direction < 0 -> HardwareMicCommand.DEACTIVATE_MIC_OFF
            else -> HardwareMicCommand.NONE
        }
        return applyDebounce(cmd, nowMs)
    }

    fun resolveKeyCode(keyCode: Int, action: Int, nowMs: Long): HardwareMicCommand {
        if (action != KeyEvent.ACTION_DOWN) return HardwareMicCommand.NONE
        val cmd = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> HardwareMicCommand.ACTIVATE_MIC_ON
            KeyEvent.KEYCODE_VOLUME_DOWN -> HardwareMicCommand.DEACTIVATE_MIC_OFF
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> HardwareMicCommand.TOGGLE_MIC
            KeyEvent.KEYCODE_MEDIA_PLAY -> HardwareMicCommand.ACTIVATE_MIC_ON
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP -> HardwareMicCommand.DEACTIVATE_MIC_OFF
            else -> HardwareMicCommand.NONE
        }
        return applyDebounce(cmd, nowMs)
    }

    private fun applyDebounce(cmd: HardwareMicCommand, nowMs: Long): HardwareMicCommand {
        if (cmd == HardwareMicCommand.NONE) return HardwareMicCommand.NONE
        if (cmd == lastCommand && (nowMs - lastAcceptedMs) < debounceMs) {
            return HardwareMicCommand.NONE
        }
        lastAcceptedMs = nowMs
        lastCommand = cmd
        return cmd
    }
}

/**
 * Background & Lock-Screen Hardware Button Controller for Pro Live Mic.
 *
 * Uses a framework [MediaSession] with [VolumeProvider.VOLUME_CONTROL_RELATIVE] + [MediaMetadata]
 * so Android 9-16 routes hardware Volume UP (Mic ON), Volume DOWN (Mic OFF), and wired/BT headset
 * inline buttons directly to [LiveMicEngine] even when the screen is locked/off or another app is
 * in the foreground.
 *
 * Only active while Pro Live Mic is armed/ON-AIR and `hardwareButtonControlEnabled == true`;
 * immediately deactivates when Live Mic stops so normal phone volume works untouched.
 */
class LiveMicHardwareButtonController(
    context: Context,
    private val onActivateMicOn: (triggerSource: String) -> Unit,
    private val onDeactivateMicOff: (triggerSource: String) -> Unit,
    private val onToggleMic: (triggerSource: String) -> Unit
) {
    companion object {
        private const val TAG = "LiveMicHwButtons"
    }

    private val appContext = context.applicationContext
    private val resolver = HardwareButtonActionResolver()
    private var mediaSession: MediaSession? = null
    private var isArmed = false

    fun getSessionToken(): MediaSession.Token? = mediaSession?.sessionToken

    fun setArmed(armed: Boolean) {
        if (armed == isArmed) return
        isArmed = armed
        if (armed) {
            activateSession()
        } else {
            deactivateSession()
        }
    }

    /**
     * Re-asserts active PlaybackState on screen-off / standby transitions so Android 12-16
     * keeps Volume UP / Volume DOWN routed to Pro Live Mic while the phone is locked in a pocket.
     */
    fun reassertSessionFocus() {
        if (!isArmed) return
        runCatching {
            val session = mediaSession ?: run {
                activateSession()
                return
            }
            session.setPlaybackState(buildPlayingState())
            session.isActive = true
        }
    }

    fun release() {
        isArmed = false
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
    }

    private fun buildPlayingState(): PlaybackState {
        return PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_STOP
            )
            .setState(PlaybackState.STATE_PLAYING, 0L, 1.0f)
            .build()
    }

    private fun activateSession() {
        resolver.reset()
        runCatching {
            val session = mediaSession ?: MediaSession(appContext, "EquiliserProLiveMicButtons").also { ms ->
                ms.setCallback(object : MediaSession.Callback() {
                    override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                        val event: KeyEvent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                        }
                        if (event != null) {
                            val cmd = resolver.resolveKeyCode(
                                keyCode = event.keyCode,
                                action = event.action,
                                nowMs = SystemClock.elapsedRealtime()
                            )
                            if (cmd != HardwareMicCommand.NONE) {
                                dispatchCommand(cmd, "headset_media_button")
                                return true
                            }
                        }
                        return super.onMediaButtonEvent(mediaButtonIntent)
                    }

                    override fun onPlay() {
                        val cmd = resolver.resolveKeyCode(
                            KeyEvent.KEYCODE_MEDIA_PLAY,
                            KeyEvent.ACTION_DOWN,
                            SystemClock.elapsedRealtime()
                        )
                        if (cmd != HardwareMicCommand.NONE) {
                            dispatchCommand(cmd, "media_play")
                        }
                    }

                    override fun onPause() {
                        val cmd = resolver.resolveKeyCode(
                            KeyEvent.KEYCODE_MEDIA_PAUSE,
                            KeyEvent.ACTION_DOWN,
                            SystemClock.elapsedRealtime()
                        )
                        if (cmd != HardwareMicCommand.NONE) {
                            dispatchCommand(cmd, "media_pause")
                        }
                    }

                    override fun onStop() {
                        val cmd = resolver.resolveKeyCode(
                            KeyEvent.KEYCODE_MEDIA_STOP,
                            KeyEvent.ACTION_DOWN,
                            SystemClock.elapsedRealtime()
                        )
                        if (cmd != HardwareMicCommand.NONE) {
                            dispatchCommand(cmd, "media_stop")
                        }
                    }
                })

                val metadata = MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "Equiliser Pro Live Mic")
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "Vol+ Speak • Vol− Mic Off")
                    .build()
                ms.setMetadata(metadata)

                val volumeProvider = object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
                    override fun onAdjustVolume(direction: Int) {
                        val cmd = resolver.resolveVolumeDirection(direction, SystemClock.elapsedRealtime())
                        when (cmd) {
                            HardwareMicCommand.ACTIVATE_MIC_ON -> dispatchCommand(cmd, "volume_up")
                            HardwareMicCommand.DEACTIVATE_MIC_OFF -> dispatchCommand(cmd, "volume_down")
                            HardwareMicCommand.TOGGLE_MIC -> dispatchCommand(cmd, "volume_toggle")
                            HardwareMicCommand.NONE -> Unit
                        }
                    }
                }
                ms.setPlaybackToRemote(volumeProvider)
                mediaSession = ms
            }

            session.setPlaybackState(buildPlayingState())
            session.isActive = true
            Log.i(TAG, "Hardware button MediaSession armed (Vol+ = MIC ON, Vol- = MIC OFF)")
        }.onFailure { e ->
            Log.w(TAG, "Failed to arm hardware button MediaSession: ${e.message}")
        }
    }

    private fun deactivateSession() {
        runCatching {
            mediaSession?.let { session ->
                val stopped = PlaybackState.Builder()
                    .setState(PlaybackState.STATE_STOPPED, 0L, 0f)
                    .build()
                session.setPlaybackState(stopped)
                session.isActive = false
            }
            Log.i(TAG, "Hardware button MediaSession disarmed")
        }
    }

    private fun dispatchCommand(cmd: HardwareMicCommand, source: String) {
        when (cmd) {
            HardwareMicCommand.ACTIVATE_MIC_ON -> onActivateMicOn(source)
            HardwareMicCommand.DEACTIVATE_MIC_OFF -> onDeactivateMicOff(source)
            HardwareMicCommand.TOGGLE_MIC -> onToggleMic(source)
            HardwareMicCommand.NONE -> Unit
        }
    }
}
