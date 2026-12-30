package com.equiliser.dsp.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.MainActivity
import java.io.File
import java.util.Locale

class UpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext as? EquiliserApp
        when (action) {
            UpdateNotificationHelper.ACTION_CANCEL_UPDATE_DOWNLOAD -> {
                app?.cancelInAppUpdateDownload()
                UpdateNotificationHelper.cancelUpdateNotification(context)
            }

            UpdateNotificationHelper.ACTION_INSTALL_READY_UPDATE -> {
                val rawPath = intent.getStringExtra(UpdateNotificationHelper.EXTRA_APK_FILE_PATH) ?: return
                val updatesDir = InAppUpdateChecker.updatesDirectory(context)
                val apkFile = runCatching { File(rawPath).canonicalFile }.getOrNull() ?: return
                val allowedDir = runCatching { updatesDir.canonicalPath }.getOrNull() ?: return
                if (!apkFile.path.startsWith(allowedDir + File.separator) ||
                    !apkFile.name.lowercase(Locale.ROOT).endsWith(".apk") ||
                    !apkFile.isFile
                ) {
                    return
                }
                if (InAppUpdateChecker.canInstallPackages(context)) {
                    InAppUpdateChecker.launchApkInstaller(context, apkFile)
                } else {
                    val launchIntent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        putExtra(UpdateNotificationHelper.EXTRA_OPEN_UPDATE_DIALOG, true)
                    }
                    context.startActivity(launchIntent)
                    InAppUpdateChecker.openUnknownSourcesSettings(context)
                }
            }
        }
    }
}
