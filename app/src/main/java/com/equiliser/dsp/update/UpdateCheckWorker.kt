package com.equiliser.dsp.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.equiliser.dsp.BuildConfig

class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val cacheStore = SharedPrefsUpdateCacheStore(applicationContext)
        if (!cacheStore.notifyOnNewUpdates) {
            return Result.success()
        }

        val checkResult = InAppUpdateChecker.fetchLatestReleaseWithCache(
            cacheStore = cacheStore,
            currentVersion = BuildConfig.VERSION_NAME,
            throttleMs = 0L
        )

        val info = checkResult.getOrNull() ?: return Result.retry()
        if (InAppUpdateChecker.shouldNotifyForRelease(info, cacheStore)) {
            val posted = UpdateNotificationHelper.showUpdateAvailableNotification(applicationContext, info)
            if (posted) {
                InAppUpdateChecker.markReleaseNotified(info, cacheStore)
            }
        }
        return Result.success()
    }
}
