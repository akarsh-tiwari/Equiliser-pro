package com.equiliser.dsp.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.equiliser.dsp.BuildConfig
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * Tracks first-install timestamp, app launch sessions, Update #3 What's New dialog state,
 * and 3-day / 5-session delayed Google Play In-App Review eligibility in SharedPreferences.
 */
class EngagementPrefsManager(context: Context) {

    companion object {
        private const val PREFS_NAME = "equiliser_engagement_prefs"
        private const val KEY_FIRST_INSTALL_MS = "first_install_timestamp_ms"
        private const val KEY_LAUNCH_COUNT = "app_launch_count"
        private const val KEY_LAST_SEEN_VERSION_CODE = "last_seen_version_code"
        private const val KEY_SPOTLIGHT_GUIDE_SEEN = "spotlight_guide_seen_v1"
        private const val KEY_RATING_DONE_OR_DISMISSED = "rating_done_or_dismissed"
        private const val KEY_RATING_SNOOZE_UNTIL_MS = "rating_snooze_until_ms"

        const val MIN_DAYS_BEFORE_RATING = 3L
        const val MIN_SESSIONS_BEFORE_RATING = 5
        private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
        private const val SNOOZE_DAYS = 5L
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun recordAppLaunch(): Int {
        val now = System.currentTimeMillis()
        val firstInstall = prefs.getLong(KEY_FIRST_INSTALL_MS, 0L)
        val newLaunchCount = prefs.getInt(KEY_LAUNCH_COUNT, 0) + 1
        prefs.edit().apply {
            if (firstInstall <= 0L) {
                putLong(KEY_FIRST_INSTALL_MS, now)
            }
            putInt(KEY_LAUNCH_COUNT, newLaunchCount)
        }.apply()
        return newLaunchCount
    }

    fun getLaunchCount(): Int = prefs.getInt(KEY_LAUNCH_COUNT, 0)

    fun getFirstInstallTimestampMs(): Long = prefs.getLong(KEY_FIRST_INSTALL_MS, System.currentTimeMillis())

    fun shouldShowWhatsNewForUpdate3(): Boolean {
        val lastSeen = prefs.getInt(KEY_LAST_SEEN_VERSION_CODE, 0)
        return BuildConfig.VERSION_CODE >= 3 && lastSeen < BuildConfig.VERSION_CODE
    }

    fun markWhatsNewSeen() {
        prefs.edit().putInt(KEY_LAST_SEEN_VERSION_CODE, BuildConfig.VERSION_CODE).apply()
    }

    fun hasSeenSpotlightGuide(): Boolean = prefs.getBoolean(KEY_SPOTLIGHT_GUIDE_SEEN, false)

    fun shouldShowSpotlightGuideOnFirstOpen(): Boolean {
        return !hasSeenSpotlightGuide() && getLaunchCount() <= 1
    }

    fun markSpotlightGuideSeen() {
        prefs.edit().putBoolean(KEY_SPOTLIGHT_GUIDE_SEEN, true).apply()
    }

    fun shouldShowRatingPrompt(onboardingCompleted: Boolean): Boolean {
        if (!onboardingCompleted) return false
        if (prefs.getBoolean(KEY_RATING_DONE_OR_DISMISSED, false)) return false
        val now = System.currentTimeMillis()
        val snoozeUntil = prefs.getLong(KEY_RATING_SNOOZE_UNTIL_MS, 0L)
        if (now < snoozeUntil) return false

        val firstInstall = prefs.getLong(KEY_FIRST_INSTALL_MS, now)
        val elapsedMs = (now - firstInstall).coerceAtLeast(0L)
        val launches = prefs.getInt(KEY_LAUNCH_COUNT, 0)
        return elapsedMs >= (MIN_DAYS_BEFORE_RATING * MILLIS_PER_DAY) && launches >= MIN_SESSIONS_BEFORE_RATING
    }

    fun markRatingCompletedOrDismissed() {
        prefs.edit().putBoolean(KEY_RATING_DONE_OR_DISMISSED, true).apply()
    }

    fun snoozeRatingPrompt() {
        val until = System.currentTimeMillis() + (SNOOZE_DAYS * MILLIS_PER_DAY)
        prefs.edit().putLong(KEY_RATING_SNOOZE_UNTIL_MS, until).apply()
    }

    fun launchInAppReviewOrStore(activity: Activity, onFinished: (Boolean) -> Unit = {}) {
        runCatching {
            val reviewManager = ReviewManagerFactory.create(activity)
            val request = reviewManager.requestReviewFlow()
            request.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val reviewInfo = task.result
                    val flow = reviewManager.launchReviewFlow(activity, reviewInfo)
                    flow.addOnCompleteListener {
                        markRatingCompletedOrDismissed()
                        onFinished(true)
                    }
                } else {
                    openPlayStoreFallback(activity)
                    markRatingCompletedOrDismissed()
                    onFinished(false)
                }
            }
        }.onFailure {
            openPlayStoreFallback(activity)
            markRatingCompletedOrDismissed()
            onFinished(false)
        }
    }

    private fun openPlayStoreFallback(activity: Activity) {
        val pkg = activity.packageName
        runCatching {
            activity.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }.onFailure {
            runCatching {
                activity.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }
}
