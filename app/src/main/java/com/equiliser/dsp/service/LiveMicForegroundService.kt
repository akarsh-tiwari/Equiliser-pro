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
import com.equiliser.dsp.audio.mic.SystemVolumeState
import com.equiliser.dsp.ui.livemic.LiveMicLockScreenActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Dedicated Foreground Service (`microphone|mediaPlayback`) keeping Equalizer Pro's Live Mic /
 * Megaphone DSP engine alive across screen lock and app switches.
 *
 * - Hosts an active [MediaSessionCompat] (`STATE_PLAYING` while ON AIR) bound to `STREAM_MUSIC` /
 *   `VolumeProviderCompat` so hardware Volume Up/Down buttons always work on the lock screen and
 *   drive smooth system HUD + in-app animations.
 * - `ACTION_STOP_SERVICE` and `stopService()` perform an immediate, atomic teardown without ever
 *   re-promoting the notification or leaving a zombie MediaSession/WakeLock.
 */
class LiveMicForegroundService : Service() {

    private enum class VolumeProviderMode {
        LOCAL_STREAM,
        ABSOLUTE_MEDIA_VOLUME,
        RELATIVE_MIC_TRIGGER
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSessionCompat? = null
    private var volumeProviderMode = VolumeProviderMode.LOCAL_STREAM
    private var absoluteVolumeProvider: VolumeProviderCompat? = null
    private var absoluteProviderMaxVol = -1

    private val liveMic: LiveMicController
        get() = (application as EquiliserApp).liveMicController

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        acquireWakeLock()
        liveMic.volumeObserver.start()
        setupMediaSession()

        serviceScope.launch {
            combine(liveMic.state, liveMic.volumeState) { st, vol -> st to vol }
                .collectLatest { (st, vol) ->
                    val allowArm = st.isInLiveMicSection || st.keepBroadcastInBackground
                    val isOnAir = st.isLive && !st.isMuted
                    val routeSummary = formatRouteSummary(
                        inName = st.routeInfo.actualInputDeviceName.ifBlank { st.routeInfo.inputDeviceName },
                        outName = st.routeInfo.actualOutputDeviceName.ifBlank { st.routeInfo.outputDeviceName }
                    )
                    syncVolumeProvider(
                        enableTrigger = st.volumeTriggerEnabled && allowArm,
                        isOnAir = st.isLive,
                        volumeState = vol
                    )
                    updateMediaSessionState(
                        isLive = isOnAir,
                        presetName = st.activePreset.displayName,
                        routeSummary = routeSummary
                    )
                    if (st.isLive || (st.volumeTriggerEnabled && allowArm)) {
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(
                            NOTIFICATION_ID,
                            buildNotification(
                                isLive = st.isLive,
                                isMuted = st.isMuted,
                                presetLabel = st.activePreset.displayName,
                                routeSummary = routeSummary
                            )
                        )
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_ARMED

        // Handle STOP FIRST before promoteToForeground() so we never flash/leak a ghost notification.
        if (action == ACTION_STOP_SERVICE) {
            performFullStopAndTearDown()
            return START_NOT_STICKY
        }

        val st = liveMic.state.value
        val routeSummary = formatRouteSummary(
            inName = st.routeInfo.actualInputDeviceName.ifBlank { st.routeInfo.inputDeviceName },
            outName = st.routeInfo.actualOutputDeviceName.ifBlank { st.routeInfo.outputDeviceName }
        )

        promoteToForeground(
            isLive = st.isLive,
            isMuted = st.isMuted,
            presetLabel = st.activePreset.displayName,
            routeSummary = routeSummary
        )

        when (action) {
            ACTION_START_LIVE -> {
                val ok = liveMic.startLive(triggerHaptic = true)
                if (ok && liveMic.state.value.lockScreenHudEnabled) {
                    launchLockScreenHud()
                } else if (!ok) {
                    performFullStopAndTearDown()
                    return START_NOT_STICKY
                }
            }
            ACTION_START_ARMED -> {
                if (!st.isInLiveMicSection && !st.keepBroadcastInBackground) {
                    performFullStopAndTearDown()
                    return START_NOT_STICKY
                }
                syncVolumeProvider(
                    enableTrigger = st.volumeTriggerEnabled && (st.isInLiveMicSection || st.keepBroadcastInBackground),
                    isOnAir = st.isLive,
                    volumeState = liveMic.volumeState.value
                )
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
        }
        return START_STICKY
    }

    override fun onDestroy() {
        liveMic.stopLive(triggerHaptic = false)
        releaseMediaSession()
        releaseWakeLock()
        cancelNotification()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun performFullStopAndTearDown() {
        liveMic.stopLive(triggerHaptic = false)
        releaseMediaSession()
        releaseWakeLock()
        cancelNotification()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun cancelNotification() {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
        }
    }

    private fun promoteToForeground(
        isLive: Boolean,
        isMuted: Boolean,
        presetLabel: String,
        routeSummary: String
    ) {
        val notif = buildNotification(
            isLive = isLive,
            isMuted = isMuted,
            presetLabel = presetLabel,
            routeSummary = routeSummary
        )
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
            setPlaybackToLocal(AudioManager.STREAM_MUSIC)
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
                    performFullStopAndTearDown()
                }
            })
            isActive = true
        }
        mediaSession = session
        volumeProviderMode = VolumeProviderMode.LOCAL_STREAM
        val st = liveMic.state.value
        val routeSummary = formatRouteSummary(
            inName = st.routeInfo.actualInputDeviceName.ifBlank { st.routeInfo.inputDeviceName },
            outName = st.routeInfo.actualOutputDeviceName.ifBlank { st.routeInfo.outputDeviceName }
        )
        updateMediaSessionState(
            isLive = st.isLive && !st.isMuted,
            presetName = st.activePreset.displayName,
            routeSummary = routeSummary
        )
        syncVolumeProvider(
            enableTrigger = st.volumeTriggerEnabled,
            isOnAir = st.isLive,
            volumeState = liveMic.volumeState.value
        )
    }

    private fun syncVolumeProvider(
        enableTrigger: Boolean,
        isOnAir: Boolean,
        volumeState: SystemVolumeState
    ) {
        val session = mediaSession ?: return
        val desiredMode = when {
            enableTrigger -> VolumeProviderMode.RELATIVE_MIC_TRIGGER
            isOnAir -> VolumeProviderMode.ABSOLUTE_MEDIA_VOLUME
            else -> VolumeProviderMode.LOCAL_STREAM
        }

        if (desiredMode == VolumeProviderMode.ABSOLUTE_MEDIA_VOLUME) {
            val maxVol = volumeState.maxVolume.coerceAtLeast(1)
            val curVol = volumeState.currentVolume.coerceIn(0, maxVol)
            val needsRecreate = volumeProviderMode != VolumeProviderMode.ABSOLUTE_MEDIA_VOLUME ||
                absoluteVolumeProvider == null ||
                absoluteProviderMaxVol != maxVol
            if (needsRecreate) {
                val provider = object : VolumeProviderCompat(VOLUME_CONTROL_ABSOLUTE, maxVol, curVol) {
                    override fun onAdjustVolume(direction: Int) {
                        if (direction == 0) return
                        val updated = liveMic.volumeObserver.adjustVolume(direction, showSystemUi = true)
                        liveMic.notifyVolumeKeyPulse(direction)
                        if (currentVolume != updated.currentVolume) {
                            currentVolume = updated.currentVolume
                        }
                    }

                    override fun onSetVolumeTo(volume: Int) {
                        val updated = liveMic.volumeObserver.setVolumeIndex(volume, showSystemUi = true)
                        if (currentVolume != updated.currentVolume) {
                            currentVolume = updated.currentVolume
                        }
                    }
                }
                absoluteVolumeProvider = provider
                absoluteProviderMaxVol = maxVol
                session.setPlaybackToRemote(provider)
                session.isActive = true
                volumeProviderMode = VolumeProviderMode.ABSOLUTE_MEDIA_VOLUME
            } else {
                absoluteVolumeProvider?.let { provider ->
                    if (provider.currentVolume != curVol) {
                        provider.currentVolume = curVol
                    }
                }
            }
            return
        }

        if (desiredMode == VolumeProviderMode.RELATIVE_MIC_TRIGGER) {
            if (volumeProviderMode != VolumeProviderMode.RELATIVE_MIC_TRIGGER) {
                val provider = object : VolumeProviderCompat(VOLUME_CONTROL_RELATIVE, 100, 50) {
                    override fun onAdjustVolume(direction: Int) {
                        if (!liveMic.shouldInterceptVolumeKeys) return
                        when {
                            direction > 0 -> {
                                liveMic.notifyVolumeKeyPulse(1)
                                val wasAlreadyOn = liveMic.state.value.isLive && !liveMic.state.value.isMuted
                                if (!wasAlreadyOn) {
                                    liveMic.startLive(triggerHaptic = true)
                                }
                                if (liveMic.state.value.lockScreenHudEnabled) {
                                    launchLockScreenHud()
                                }
                            }
                            direction < 0 -> {
                                liveMic.notifyVolumeKeyPulse(-1)
                                if (liveMic.state.value.isLive) {
                                    liveMic.setMuted(true, triggerHaptic = true)
                                }
                            }
                        }
                    }
                }
                absoluteVolumeProvider = null
                absoluteProviderMaxVol = -1
                session.setPlaybackToRemote(provider)
                session.isActive = true
                volumeProviderMode = VolumeProviderMode.RELATIVE_MIC_TRIGGER
            }
            return
        }

        if (volumeProviderMode != VolumeProviderMode.LOCAL_STREAM) {
            absoluteVolumeProvider = null
            absoluteProviderMaxVol = -1
            session.setPlaybackToLocal(AudioManager.STREAM_MUSIC)
            session.isActive = true
            volumeProviderMode = VolumeProviderMode.LOCAL_STREAM
        }
    }

    private fun updateMediaSessionState(isLive: Boolean, presetName: String, routeSummary: String) {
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
                .putString(
                    MediaMetadataCompat.METADATA_KEY_TITLE,
                    if (isLive) "Equiliser Pro — Live Mic ON AIR" else "Equiliser Pro — Live Mic Standby"
                )
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "$routeSummary • $presetName")
                .build()
        )
        session.isActive = true
    }

    private fun formatRouteSummary(inName: String, outName: String): String {
        val cleanIn = inName.trim().ifBlank { "Phone Mic" }
        val cleanOut = outName.trim().ifBlank { "Phone Speaker" }
        return "$cleanIn → $cleanOut"
    }

    private fun releaseMediaSession() {
        runCatching {
            mediaSession?.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setState(PlaybackStateCompat.STATE_STOPPED, 0L, 0f)
                    .build()
            )
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        absoluteVolumeProvider = null
        absoluteProviderMaxVol = -1
        volumeProviderMode = VolumeProviderMode.LOCAL_STREAM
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
            acquire(6L * 60L * 60L * 1000L)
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

    private fun buildNotification(
        isLive: Boolean,
        isMuted: Boolean,
        presetLabel: String,
        routeSummary: String
    ): Notification {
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
            else -> "Live Mic Armed • Standby"
        }
        val statusText = when {
            isLive && !isMuted -> "$routeSummary • Lock-screen Vol active"
            liveMic.state.value.volumeTriggerEnabled -> "Press Vol Up to broadcast • Vol Down to mute"
            else -> "$routeSummary • Tap to resume"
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

        /**
         * Authoritative Stop entry point:
         * 1) Immediately stops the audio engine directly on [LiveMicController] (zero IPC delay).
         * 2) Cancels the foreground notification and stops the service cleanly via `stopService()`.
         */
        fun stopService(context: Context) {
            val appCtx = context.applicationContext
            if (appCtx is EquiliserApp) {
                appCtx.liveMicController.stopLive(triggerHaptic = false)
            }
            runCatching {
                val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIFICATION_ID)
            }
            val intent = Intent(appCtx, LiveMicForegroundService::class.java)
            runCatching { appCtx.stopService(intent) }
        }
    }
}
