package com.equiliser.dsp.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.equiliser.dsp.MainActivity
import com.equiliser.dsp.R
import java.io.File
import java.util.concurrent.TimeUnit

object UpdateNotificationHelper {
    const val CHANNEL_ID = "equiliser_updates"
    const val NOTIFICATION_ID = 4105
    const val WORK_NAME = "equiliser_periodic_update_check"
    const val EXTRA_OPEN_UPDATE_DIALOG = "equiliser_open_update_dialog"
    const val EXTRA_START_UPDATE_DOWNLOAD = "equiliser_start_update_download"
    const val EXTRA_APK_FILE_PATH = "equiliser_update_apk_path"

    const val ACTION_CANCEL_UPDATE_DOWNLOAD = "com.equiliser.dsp.update.ACTION_CANCEL_DOWNLOAD"
    const val ACTION_INSTALL_READY_UPDATE = "com.equiliser.dsp.update.ACTION_INSTALL_READY"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_updates_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_updates_channel_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun openDialogPendingIntent(
        context: Context,
        requestCode: Int,
        startDownload: Boolean
    ): PendingIntent {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATE_DIALOG, true)
            if (startDownload) {
                putExtra(EXTRA_START_UPDATE_DOWNLOAD, true)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Posts the release update notification with a direct "Download & Install" action.
     * Returns `true` if posted, or `false` when POST_NOTIFICATIONS is denied.
     */
    fun showUpdateAvailableNotification(context: Context, info: ReleaseUpdateInfo): Boolean {
        ensureChannel(context)
        if (!hasNotificationPermission(context)) {
            return false
        }
        val summary = InAppUpdateChecker.summarizeReleaseNotes(info.releaseNotes, maxLines = 2)
        val openPending = openDialogPendingIntent(context, NOTIFICATION_ID, startDownload = false)
        val downloadPending = openDialogPendingIntent(context, NOTIFICATION_ID + 1, startDownload = info.apkAsset != null)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_equalizer_notif)
            .setContentTitle("Equiliser Pro v${info.latestVersion} Available")
            .setContentText(summary.lineSequence().firstOrNull().orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPending)

        if (info.apkAsset != null) {
            builder.addAction(
                R.drawable.ic_equalizer_notif,
                context.getString(R.string.btn_download_and_install),
                downloadPending
            )
        }

        return runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
            true
        }.getOrDefault(false)
    }

    fun showDownloadProgressNotification(
        context: Context,
        version: String,
        bytesDownloaded: Long,
        totalBytes: Long,
        percent: Int
    ) {
        ensureChannel(context)
        if (!hasNotificationPermission(context)) return
        val cancelIntent = Intent(context, UpdateActionReceiver::class.java).apply {
            action = ACTION_CANCEL_UPDATE_DOWNLOAD
        }
        val cancelPending = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID + 2,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openPending = openDialogPendingIntent(context, NOTIFICATION_ID, startDownload = false)
        val mbDone = bytesDownloaded / (1024f * 1024f)
        val text = if (totalBytes > 0L) {
            val mbTotal = totalBytes / (1024f * 1024f)
            String.format(java.util.Locale.US, "%.1f / %.1f MB (%d%%)", mbDone, mbTotal, percent.coerceIn(0, 100))
        } else {
            String.format(java.util.Locale.US, "%.1f MB downloaded…", mbDone)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_equalizer_notif)
            .setContentTitle("Downloading Equiliser Pro v$version")
            .setContentText(text)
            .setProgress(100, percent.coerceIn(0, 100), totalBytes <= 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, context.getString(R.string.btn_cancel), cancelPending)
            .build()

        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    fun showVerifyingNotification(context: Context, version: String) {
        ensureChannel(context)
        if (!hasNotificationPermission(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_equalizer_notif)
            .setContentTitle("Verifying Equiliser Pro v$version")
            .setContentText("Checking SHA-256 checksum & signing certificate…")
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openDialogPendingIntent(context, NOTIFICATION_ID, startDownload = false))
            .build()

        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    fun showReadyToInstallNotification(context: Context, version: String, apkFile: File) {
        ensureChannel(context)
        if (!hasNotificationPermission(context)) return
        val installIntent = Intent(context, UpdateActionReceiver::class.java).apply {
            action = ACTION_INSTALL_READY_UPDATE
            putExtra(EXTRA_APK_FILE_PATH, apkFile.absolutePath)
        }
        val installPending = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID + 3,
            installIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_equalizer_notif)
            .setContentTitle("Equiliser Pro v$version Verified & Ready")
            .setContentText("Tap to install update now.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(installPending)
            .addAction(
                R.drawable.ic_equalizer_notif,
                context.getString(R.string.btn_install_now),
                installPending
            )
            .build()

        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    fun showDownloadErrorNotification(context: Context, message: String) {
        ensureChannel(context)
        if (!hasNotificationPermission(context)) return
        val retryPending = openDialogPendingIntent(context, NOTIFICATION_ID + 4, startDownload = false)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_equalizer_notif)
            .setContentTitle("Update Download Failed")
            .setContentText(message.take(120))
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(retryPending)
            .addAction(0, context.getString(R.string.btn_retry_update), retryPending)
            .build()

        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    fun cancelUpdateNotification(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }

    fun schedulePeriodicCheck(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
            InAppUpdateChecker.PERIODIC_CHECK_INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun cancelPeriodicCheck(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }
}
