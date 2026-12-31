package com.equiliser.dsp.audio.mic

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.KeyEvent
import com.equiliser.dsp.model.LiveMicVolumeButtonMode

enum class HardwareMicCommand {
    NONE,
    ACTIVATE_MIC_ON,
    DEACTIVATE_MIC_OFF,
    TOGGLE_MIC
}

/**
 * Pure, unit-testable state/debounce resolver for hardware Volume & Headset buttons.
 * Supports both default (`Vol+ = ON / Vol- = OFF`) and `Either Key Toggles` modes with
 * a unified 280 ms debounce guard.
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

    fun resolveVolumeDirection(
        direction: Int,
        nowMs: Long,
        mode: LiveMicVolumeButtonMode = LiveMicVolumeButtonMode.UP_ON_DOWN_OFF
    ): HardwareMicCommand {
        if (direction == 0) return HardwareMicCommand.NONE
        val cmd = if (mode == LiveMicVolumeButtonMode.EITHER_KEY_TOGGLES) {
            HardwareMicCommand.TOGGLE_MIC
        } else {
            when {
                direction > 0 -> HardwareMicCommand.ACTIVATE_MIC_ON
                direction < 0 -> HardwareMicCommand.DEACTIVATE_MIC_OFF
                else -> HardwareMicCommand.NONE
            }
        }
        return applyDebounce(cmd, nowMs)
    }

    fun resolveKeyCode(
        keyCode: Int,
        action: Int,
        nowMs: Long,
        repeatCount: Int = 0,
        mode: LiveMicVolumeButtonMode = LiveMicVolumeButtonMode.UP_ON_DOWN_OFF
    ): HardwareMicCommand {
        if (action != KeyEvent.ACTION_DOWN || repeatCount != 0) return HardwareMicCommand.NONE
        val cmd = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (mode == LiveMicVolumeButtonMode.EITHER_KEY_TOGGLES) {
                    HardwareMicCommand.TOGGLE_MIC
                } else {
                    HardwareMicCommand.ACTIVATE_MIC_ON
                }
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (mode == LiveMicVolumeButtonMode.EITHER_KEY_TOGGLES) {
                    HardwareMicCommand.TOGGLE_MIC
                } else {
                    HardwareMicCommand.DEACTIVATE_MIC_OFF
                }
            }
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
 * - Uses an active framework [MediaSession] (`STATE_PLAYING`) with [VolumeProvider.VOLUME_CONTROL_RELATIVE]
 *   so Android 9–16 delivers hardware Volume Up / Volume Down presses to `onAdjustVolume(direction)`
 *   even on the Lock Screen or with the screen off.
 * - Maintains an ultra-low-power silent PCM [AudioTrack] heartbeat (without requesting/stealing audio
 *   focus) while armed in standby/muted mode so Android keeps the MediaSession prioritized for
 *   lock-screen / screen-off volume button delivery. Immediately releases it when unmuted or disabled.
 * - Shares the exact same 280 ms debounced handler with `LockScreenMicActivity.dispatchKeyEvent`.
 * - Provides distinct [VibrationEffect] haptic feedback on ON (crisp double-tick) vs OFF (soft pulse).
 */
class LiveMicHardwareButtonController(
    context: Context,
    private val onActivateMicOn: (triggerSource: String) -> Unit,
    private val onDeactivateMicOff: (triggerSource: String) -> Unit,
    private val onToggleMic: (triggerSource: String) -> Unit
) {
    companion object {
        private const val TAG = "LiveMicHwButtons"
        private const val HEARTBEAT_SAMPLE_RATE_HZ = 8_000
        private const val HEARTBEAT_FRAMES = 2_048 // 256 ms silent static loop
    }

    private val appContext = context.applicationContext
    private val resolver = HardwareButtonActionResolver(debounceMs = 280L)
    private var mediaSession: MediaSession? = null
    private var silentHeartbeatTrack: AudioTrack? = null
    private val heartbeatLock = Any()

    @Volatile var volumeButtonMode: LiveMicVolumeButtonMode = LiveMicVolumeButtonMode.UP_ON_DOWN_OFF
    private var isArmed = false
    private var isStandbyMuted = false

    fun getSessionToken(): MediaSession.Token? = mediaSession?.sessionToken

    fun setArmed(armed: Boolean) {
        if (armed == isArmed) return
        isArmed = armed
        if (armed) {
            activateSession()
            updateSilentHeartbeat()
        } else {
            stopSilentHeartbeat()
            deactivateSession()
        }
    }

    /**
     * Informs the controller whether Live Mic is currently armed in standby/muted mode (no audible
     * mic stream playing). When `armed && standbyMuted`, keeps the ultra-low-power silent PCM
     * AudioTrack heartbeat running without touching audio focus so lock-screen/screen-off volume
     * presses continue to arrive reliably.
     */
    fun setStandbyMutedState(standbyMuted: Boolean) {
        if (isStandbyMuted == standbyMuted) return
        isStandbyMuted = standbyMuted
        updateSilentHeartbeat()
    }

    /**
     * Shared 280 ms debounced entry point invoked from `LockScreenMicActivity.dispatchKeyEvent`.
     * Returns `true` if the volume key event was intercepted and consumed.
     */
    fun handleActivityKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        if (!isArmed) return false
        val isVolumeKey = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!isVolumeKey) return false

        // Consume ACTION_UP / repeat events for volume keys too so system volume slider stays hidden
        if (action != KeyEvent.ACTION_DOWN || repeatCount != 0) {
            return true
        }

        val cmd = synchronized(resolver) {
            resolver.resolveKeyCode(
                keyCode = keyCode,
                action = action,
                nowMs = nowMs,
                repeatCount = repeatCount,
                mode = volumeButtonMode
            )
        }
        val source = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> "lock_screen_volume_up"
            KeyEvent.KEYCODE_VOLUME_DOWN -> "lock_screen_volume_down"
            else -> "lock_screen_key"
        }
        if (cmd != HardwareMicCommand.NONE) {
            dispatchCommand(cmd, source)
        }
        return true
    }

    /**
     * Emits distinct hardware tactile feedback on every Mic ON / OFF transition:
     * - Mic ON: crisp double-tick
     * - Mic OFF: soft single pulse
     */
    fun triggerTransitionHaptic(isMicOn: Boolean) {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return@runCatching
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (isMicOn) {
                    // Crisp double-tick for Mic ON
                    VibrationEffect.createWaveform(
                        longArrayOf(0L, 22L, 48L, 28L),
                        intArrayOf(0, 210, 0, 255),
                        -1
                    )
                } else {
                    // Soft single pulse for Mic OFF
                    VibrationEffect.createOneShot(38L, 115)
                }
                vibrator.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                if (isMicOn) {
                    vibrator.vibrate(longArrayOf(0L, 22L, 48L, 28L), -1)
                } else {
                    vibrator.vibrate(38L)
                }
            }
        }
    }

    /**
     * Re-asserts active PlaybackState on screen-off / standby transitions so Android 12–16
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
            updateSilentHeartbeat()
        }
    }

    fun release() {
        isArmed = false
        isStandbyMuted = false
        stopSilentHeartbeat()
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
    }

    private fun updateSilentHeartbeat() {
        if (isArmed && isStandbyMuted) {
            startSilentHeartbeat()
        } else {
            stopSilentHeartbeat()
        }
    }

    private fun startSilentHeartbeat() {
        synchronized(heartbeatLock) {
            if (silentHeartbeatTrack != null) return
            runCatching {
                val bufferBytes = HEARTBEAT_FRAMES * 2 // 16-bit mono PCM silence
                val silentPcm = ByteArray(bufferBytes)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(HEARTBEAT_SAMPLE_RATE_HZ)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    track.write(silentPcm, 0, silentPcm.size)
                    track.setLoopPoints(0, HEARTBEAT_FRAMES, -1)
                    track.setVolume(0f)
                    track.play()
                    silentHeartbeatTrack = track
                    Log.d(TAG, "Silent standby MediaSession heartbeat started (no audio focus stolen)")
                } else {
                    track.release()
                }
            }.onFailure { e ->
                Log.w(TAG, "Silent heartbeat init skipped: ${e.message}")
            }
        }
    }

    private fun stopSilentHeartbeat() {
        synchronized(heartbeatLock) {
            val track = silentHeartbeatTrack ?: return
            silentHeartbeatTrack = null
            runCatching { track.pause() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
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
        synchronized(resolver) { resolver.reset() }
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
                            val cmd = synchronized(resolver) {
                                resolver.resolveKeyCode(
                                    keyCode = event.keyCode,
                                    action = event.action,
                                    nowMs = SystemClock.elapsedRealtime(),
                                    repeatCount = event.repeatCount,
                                    mode = volumeButtonMode
                                )
                            }
                            if (cmd != HardwareMicCommand.NONE) {
                                dispatchCommand(cmd, "headset_media_button")
                                return true
                            }
                        }
                        return super.onMediaButtonEvent(mediaButtonIntent)
                    }

                    override fun onPlay() {
                        val cmd = synchronized(resolver) {
                            resolver.resolveKeyCode(
                                KeyEvent.KEYCODE_MEDIA_PLAY,
                                KeyEvent.ACTION_DOWN,
                                SystemClock.elapsedRealtime(),
                                mode = volumeButtonMode
                            )
                        }
                        if (cmd != HardwareMicCommand.NONE) {
                            dispatchCommand(cmd, "media_play")
                        }
                    }

                    override fun onPause() {
                        val cmd = synchronized(resolver) {
                            resolver.resolveKeyCode(
                                KeyEvent.KEYCODE_MEDIA_PAUSE,
                                KeyEvent.ACTION_DOWN,
                                SystemClock.elapsedRealtime(),
                                mode = volumeButtonMode
                            )
                        }
                        if (cmd != HardwareMicCommand.NONE) {
                            dispatchCommand(cmd, "media_pause")
                        }
                    }

                    override fun onStop() {
                        val cmd = synchronized(resolver) {
                            resolver.resolveKeyCode(
                                KeyEvent.KEYCODE_MEDIA_STOP,
                                KeyEvent.ACTION_DOWN,
                                SystemClock.elapsedRealtime(),
                                mode = volumeButtonMode
                            )
                        }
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
                        val cmd = synchronized(resolver) {
                            resolver.resolveVolumeDirection(
                                direction = direction,
                                nowMs = SystemClock.elapsedRealtime(),
                                mode = volumeButtonMode
                            )
                        }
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
            Log.i(TAG, "Hardware button MediaSession armed (mode=${volumeButtonMode.name})")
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
