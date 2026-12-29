package com.equiliser.dsp.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.equiliser.dsp.BuildConfig
import kotlinx.coroutines.CancellationException

class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val cacheStore = SharedPrefsUpdateCacheStore(applicationContext)
        if (!cacheStore.notifyOnNewUpdates) {
            return Result.success()
        }

        val checkResult = try {
            InAppUpdateChecker.fetchLatestReleaseWithCache(
                cacheStore = cacheStore,
                currentVersion = BuildConfig.VERSION_NAME,
                throttleMs = 0L
            )
        } catch (ce: CancellationException) {
            throw ce
        }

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
