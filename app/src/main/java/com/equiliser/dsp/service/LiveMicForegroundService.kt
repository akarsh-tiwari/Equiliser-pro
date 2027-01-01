package com.equiliser.dsp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.VolumeProviderCompat
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.MainActivity
import com.equiliser.dsp.R
import com.equiliser.dsp.audio.mic.LiveMicController
import com.equiliser.dsp.ui.livemic.LiveMicLockScreenActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Dedicated Foreground Service (`microphone|mediaPlayback`) keeping Equalizer Pro's Live Mic /
 * Megaphone DSP engine alive across screen lock and app switches.
 *
 * Hardware Volume Button Control (Play-Store Safe — NO AccessibilityService required):
 * Hosts an active [MediaSessionCompat] with a relative [VolumeProviderCompat]. When
 * *"Enable Volume Button Mic Trigger"* is enabled:
 *   - Pressing **Volume Up** immediately turns Live Mic **ON** (double-tick haptic) and opens
 *     the Lock-Screen Mic HUD.
 *   - Pressing **Volume Down** immediately **MUTES** Live Mic (single long-tick haptic).
 */
class LiveMicForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSessionCompat? = null
    private var volumeProviderAttached = false

    private val liveMic: LiveMicController
        get() = (application as EquiliserApp).liveMicController

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        acquireWakeLock()
        setupMediaSession()

        serviceScope.launch {
            liveMic.state.collectLatest { st ->
                val allowArm = st.isInLiveMicSection || st.keepBroadcastInBackground
                syncVolumeProvider(st.volumeTriggerEnabled && allowArm)
                updateMediaSessionState(isLive = st.isLive && !st.isMuted, presetName = st.activePreset.displayName)
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification(isLive = st.isLive, isMuted = st.isMuted, presetLabel = st.activePreset.displayName))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_ARMED
        val st = liveMic.state.value

        promoteToForeground(
            isLive = st.isLive,
            isMuted = st.isMuted,
            presetLabel = st.activePreset.displayName
        )

        when (action) {
            ACTION_START_LIVE -> {
                val ok = liveMic.startLive(triggerHaptic = true)
                if (ok && liveMic.state.value.lockScreenHudEnabled) {
                    launchLockScreenHud()
                }
            }
            ACTION_START_ARMED -> {
                if (!st.isInLiveMicSection && !st.keepBroadcastInBackground) {
                    liveMic.stopLive(triggerHaptic = false)
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                // Keep service + MediaSession active only while inside Live Mic or keeping broadcast alive.
                syncVolumeProvider(st.volumeTriggerEnabled && (st.isInLiveMicSection || st.keepBroadcastInBackground))
            }
            ACTION_TOGGLE_MUTE -> {
                if (st.isLive) {
                    liveMic.setMuted(!st.isMuted, triggerHaptic = true)
                } else {
                    liveMic.startLive(triggerHaptic = true)
                }
            }
            ACTION_MUTE -> {
                liveMic.setMuted(true, triggerHaptic = true)
            }
            ACTION_PANIC_MUTE -> {
                liveMic.triggerPanicMute()
            }
            ACTION_STOP_SERVICE -> {
                liveMic.stopLive(triggerHaptic = false)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseMediaSession()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground(isLive: Boolean, isMuted: Boolean, presetLabel: String) {
        val notif = buildNotification(isLive = isLive, isMuted = isMuted, presetLabel = presetLabel)
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notif, fgType)
        }.onFailure {
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            }
        }
    }

    private fun setupMediaSession() {
        val session = MediaSessionCompat(this, "EquiliserLiveMicSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    liveMic.startLive(triggerHaptic = true)
                    if (liveMic.state.value.lockScreenHudEnabled) {
                        launchLockScreenHud()
                    }
                }

                override fun onPause() {
                    liveMic.setMuted(true, triggerHaptic = true)
                }

                override fun onStop() {
                    liveMic.stopLive(triggerHaptic = true)
                }
            })
            isActive = true
        }
        mediaSession = session
        syncVolumeProvider(liveMic.state.value.volumeTriggerEnabled)
    }

    private fun syncVolumeProvider(enableTrigger: Boolean) {
        val session = mediaSession ?: return
        if (enableTrigger && !volumeProviderAttached) {
            val provider = object : VolumeProviderCompat(VOLUME_CONTROL_RELATIVE, 100, 50) {
                override fun onAdjustVolume(direction: Int) {
                    if (!liveMic.shouldInterceptVolumeKeys) return
                    when {
                        direction > 0 -> {
                            // Hardware Volume UP -> LIVE MIC ON
                            val wasAlreadyOn = liveMic.state.value.isLive && !liveMic.state.value.isMuted
                            if (!wasAlreadyOn) {
                                liveMic.startLive(triggerHaptic = true)
                            }
                            if (liveMic.state.value.lockScreenHudEnabled) {
                                launchLockScreenHud()
                            }
                        }
                        direction < 0 -> {
                            // Hardware Volume DOWN -> LIVE MIC MUTE / OFF
                            if (liveMic.state.value.isLive && !liveMic.state.value.isMuted) {
                                liveMic.setMuted(true, triggerHaptic = true)
                            }
                        }
                    }
                }
            }
            session.setPlaybackToRemote(provider)
            session.isActive = true
            volumeProviderAttached = true
        } else if (!enableTrigger && volumeProviderAttached) {
            session.setPlaybackToLocal(AudioManager.STREAM_MUSIC)
            volumeProviderAttached = false
        }
    }

    private fun updateMediaSessionState(isLive: Boolean, presetName: String) {
        val session = mediaSession ?: return
        val stateCode = if (isLive) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val pbState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_STOP
            )
            .setState(stateCode, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
            .build()
        session.setPlaybackState(pbState)
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, if (isLive) "LIVE ON AIR • Megaphone" else "Live Mic • Muted Standby")
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Equalizer Pro • $presetName")
                .build()
        )
    }

    private fun releaseMediaSession() {
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        volumeProviderAttached = false
    }

    private fun launchLockScreenHud() {
        val hudIntent = Intent(this, LiveMicLockScreenActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        runCatching { startActivity(hudIntent) }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EquiliserPro:LiveMicWakeLock").apply {
            setReferenceCounted(false)
            acquire(6L * 60L * 60L * 1000L) // Safety cap 6h
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun buildNotification(isLive: Boolean, isMuted: Boolean, presetLabel: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            5101,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_LIVE_MIC_TAB, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openHudIntent = PendingIntent.getActivity(
            this,
            5102,
            Intent(this, LiveMicLockScreenActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleMuteIntent = PendingIntent.getService(
            this,
            5103,
            Intent(this, LiveMicForegroundService::class.java).setAction(ACTION_TOGGLE_MUTE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            5104,
            Intent(this, LiveMicForegroundService::class.java).setAction(ACTION_STOP_SERVICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusTitle = when {
            isLive && !isMuted -> "LIVE ON AIR • $presetLabel"
            isLive && isMuted -> "Live Mic MUTED • Standby"
            else -> "Live Mic Armed • Vol Up = ON"
        }
        val statusText = when {
            isLive && !isMuted -> "Sub-10ms voice passthrough active • Tap to open HUD"
            liveMic.state.value.volumeTriggerEnabled -> "Press Vol Up to broadcast • Vol Down to mute"
            else -> "Tap to resume Live Mic / Megaphone"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_equalizer_notif)
            .setContentTitle(statusTitle)
            .setContentText(statusText)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                R.drawable.ic_equalizer_notif,
                if (isLive && !isMuted) "Mute" else "Go Live",
                toggleMuteIntent
            )
            .addAction(R.drawable.ic_equalizer_notif, "HUD", openHudIntent)
            .addAction(R.drawable.ic_equalizer_notif, "Stop", stopIntent)

        mediaSession?.sessionToken?.let { token ->
            builder.setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        }

        return builder.build()
    }

    companion object {
        const val CHANNEL_ID = "equiliser_live_mic_channel_v1"
        const val NOTIFICATION_ID = 4208

        const val ACTION_START_LIVE = "com.equiliser.dsp.livemic.ACTION_START_LIVE"
        const val ACTION_START_ARMED = "com.equiliser.dsp.livemic.ACTION_START_ARMED"
        const val ACTION_TOGGLE_MUTE = "com.equiliser.dsp.livemic.ACTION_TOGGLE_MUTE"
        const val ACTION_MUTE = "com.equiliser.dsp.livemic.ACTION_MUTE"
        const val ACTION_PANIC_MUTE = "com.equiliser.dsp.livemic.ACTION_PANIC_MUTE"
        const val ACTION_STOP_SERVICE = "com.equiliser.dsp.livemic.ACTION_STOP_SERVICE"
        const val EXTRA_OPEN_LIVE_MIC_TAB = "extra_open_live_mic_tab"

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Live Mic & Megaphone",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps ultra-low-latency Live Mic DSP active when the screen is locked"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }

        fun startLiveService(context: Context) {
            val intent = Intent(context.applicationContext, LiveMicForegroundService::class.java).apply {
                action = ACTION_START_LIVE
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun startArmedService(context: Context) {
            val intent = Intent(context.applicationContext, LiveMicForegroundService::class.java).apply {
                action = ACTION_START_ARMED
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stopService(context: Context) {
            val intent = Intent(context.applicationContext, LiveMicForegroundService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            runCatching { context.applicationContext.startService(intent) }
        }
    }
}
