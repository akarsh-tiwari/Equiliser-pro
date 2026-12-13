package com.equiliser.dsp.audio

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.equiliser.dsp.model.AppEqProfile
import com.equiliser.dsp.model.InstalledAppItem

/**
 * Discovers installed launcher apps and resolves the active audio-playing or foreground app
 * against user-configured per-app EQ bindings.
 */
object PerAppAudioDetector {

    private val POPULAR_MEDIA_AND_GAME_PACKAGES = setOf(
        "com.spotify.music",
        "com.google.android.youtube",
        "com.google.android.apps.youtube.music",
        "com.pubg.imobile",
        "com.tencent.ig",
        "com.activision.callofduty.shooter",
        "com.dts.freefireth",
        "com.dts.freefiremax",
        "com.miHoYo.GenshinImpact",
        "com.apple.android.music",
        "com.jio.media.jiobeats",
        "com.gaana",
        "com.bsbportal.music",
        "com.amazon.mp3",
        "com.netflix.mediaclient",
        "com.amazon.avod.thirdpartyclient",
        "in.startv.hotstar",
        "com.instagram.android",
        "org.videolan.vlc",
        "com.mxtech.videoplayer.ad",
        "com.discord",
        "com.soundcloud.android",
        "com.audible.application"
    )

    @Suppress("DEPRECATION")
    fun hasUsageStatsPermission(context: Context): Boolean {
        return runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    fun queryInstalledApps(context: Context): List<InstalledAppItem> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                pm.queryIntentActivities(intent, 0)
            }
        }.getOrDefault(emptyList())

        val seen = LinkedHashMap<String, InstalledAppItem>()
        for (info in activities) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || seen.containsKey(pkg)) continue
            val label = runCatching { info.loadLabel(pm)?.toString()?.trim() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: pkg
            val isPopular = pkg in POPULAR_MEDIA_AND_GAME_PACKAGES
            seen[pkg] = InstalledAppItem(
                packageName = pkg,
                appName = label,
                isPopularMediaOrGame = isPopular
            )
        }

        return seen.values.sortedWith(
            compareByDescending<InstalledAppItem> { it.isPopularMediaOrGame }
                .thenBy { it.appName.lowercase() }
        )
    }

    fun detectForegroundPackage(context: Context): String? {
        if (!hasUsageStatsPermission(context)) return null
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val homePkg = runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        }.getOrNull()

        val now = System.currentTimeMillis()
        var latestPkg: String? = null
        var latestTs = 0L

        runCatching {
            val events = usm.queryEvents(now - 180_000L, now)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isForegroundEvent = event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    @Suppress("DEPRECATION")
                    (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
                if (isForegroundEvent && event.timeStamp >= latestTs) {
                    val pkg = event.packageName
                    if (!pkg.isNullOrBlank() &&
                        pkg != "com.android.systemui" &&
                        pkg != homePkg
                    ) {
                        latestTs = event.timeStamp
                        latestPkg = pkg
                    }
                }
            }
        }

        if (latestPkg != null) return latestPkg

        return runCatching {
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 3_600_000L, now)
            stats
                ?.asSequence()
                ?.filter {
                    it.lastTimeUsed > now - 120_000L &&
                        it.packageName != "com.android.systemui" &&
                        it.packageName != homePkg
                }
                ?.maxByOrNull { it.lastTimeUsed }
                ?.packageName
        }.getOrNull()
    }

    fun resolveActiveBoundApp(
        context: Context,
        bindings: List<AppEqProfile>,
        activeSessionPackages: Collection<String>
    ): AppEqProfile? {
        val enabled = bindings.filter { it.enabled }
        if (enabled.isEmpty()) return null

        val fgPkg = detectForegroundPackage(context)
        if (fgPkg != null && fgPkg != context.packageName) {
            enabled.firstOrNull { it.packageName == fgPkg }?.let { return it }
        }

        // Fallback/background check: match active AudioEffect sessions opened by players like Spotify
        for (sessionPkg in activeSessionPackages) {
            enabled.firstOrNull { it.packageName == sessionPkg }?.let { return it }
        }
        return null
    }
}
