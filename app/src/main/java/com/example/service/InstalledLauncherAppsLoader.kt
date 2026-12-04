package com.example.service

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.TimeZone

data class InstalledLauncherApp(
    val packageName: String,
    val appName: String,
    val iconBitmap: ImageBitmap?,
)

/**
 * Loads installed launcher apps using the `<queries>` ACTION_MAIN/CATEGORY_LAUNCHER intent
 * and reads Android [UsageStatsManager] foreground/background events mapped into the
 * anchor-corrected clock for per-app daily limits.
 */
object InstalledLauncherAppsLoader {

    @Suppress("DEPRECATION")
    fun loadInstalledLauncherApps(context: Context): List<InstalledLauncherApp> {
        val pm = context.packageManager
        val ownPackage = context.packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    launcherIntent,
                    PackageManager.ResolveInfoFlags.of(0L),
                )
            } else {
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        val seenPackages = hashSetOf<String>()
        val result = mutableListOf<InstalledLauncherApp>()

        for (info in resolved) {
            val activityInfo = info.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            if (pkg == ownPackage) continue
            if (FocusGuardEvaluator.isSettingsOrRestrictedSystemPackage(pkg)) continue
            if (pkg in FocusGuardEvaluator.ALWAYS_ALLOWED_SYSTEM_PACKAGES) continue
            if (!seenPackages.add(pkg)) continue

            val label = runCatching { info.loadLabel(pm)?.toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: pkg
            val icon = runCatching { drawableToImageBitmap(info.loadIcon(pm)) }.getOrNull()
            result.add(
                InstalledLauncherApp(
                    packageName = pkg,
                    appName = label,
                    iconBitmap = icon,
                ),
            )
        }

        return result.sortedBy { it.appName.lowercase() }
    }

    fun resolveAppLabel(context: Context, packageName: String): String {
        if (packageName.isBlank()) return ""
        val pm = context.packageManager
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() } ?: packageName
        }.getOrDefault(packageName)
    }

    /**
     * Queries Android [UsageStatsManager] events since local midnight in [pinnedTimeZone]
     * using the anchor-corrected [effectiveNowMillis] clock, returning foreground milliseconds
     * accumulated by [targetPackage] today.
     */
    fun computeUsedTodayMillis(
        context: Context,
        targetPackage: String,
        effectiveNowMillis: Long,
        nowWallMillis: Long,
        pinnedTimeZone: TimeZone,
    ): Long {
        if (targetPackage.isBlank()) return 0L
        if (!FocusGuardEvaluator.isUsageAccessGranted(context)) return 0L
        val midnightEffective = AppRulePolicyEngine.localMidnightMillis(effectiveNowMillis, pinnedTimeZone)
        val events = queryUsageEventsForRange(
            context = context,
            midnightEffective = midnightEffective,
            effectiveNowMillis = effectiveNowMillis,
            nowWallMillis = nowWallMillis,
            filterPackage = targetPackage,
        )
        return AppRulePolicyEngine.computeForegroundUsageMillis(
            targetPackage = targetPackage,
            events = events,
            midnightMillis = midnightEffective,
            effectiveNowMillis = effectiveNowMillis,
        )
    }

    /**
     * Computes today's foreground usage in milliseconds for a batch of [targetPackages] with
     * a single [UsageStatsManager.queryEvents] pass (used by the App Rules UI).
     */
    fun computeUsedTodayMillisBatch(
        context: Context,
        targetPackages: Set<String>,
        effectiveNowMillis: Long,
        nowWallMillis: Long,
        pinnedTimeZone: TimeZone,
    ): Map<String, Long> {
        if (targetPackages.isEmpty()) return emptyMap()
        if (!FocusGuardEvaluator.isUsageAccessGranted(context)) return emptyMap()
        val midnightEffective = AppRulePolicyEngine.localMidnightMillis(effectiveNowMillis, pinnedTimeZone)
        val events = queryUsageEventsForRange(
            context = context,
            midnightEffective = midnightEffective,
            effectiveNowMillis = effectiveNowMillis,
            nowWallMillis = nowWallMillis,
            filterPackage = null,
        )
        return targetPackages.associateWith { pkg ->
            AppRulePolicyEngine.computeForegroundUsageMillis(
                targetPackage = pkg,
                events = events,
                midnightMillis = midnightEffective,
                effectiveNowMillis = effectiveNowMillis,
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun queryUsageEventsForRange(
        context: Context,
        midnightEffective: Long,
        effectiveNowMillis: Long,
        nowWallMillis: Long,
        filterPackage: String?,
    ): List<UsageEventSample> {
        val usageStatsManager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()

        // Map anchor-corrected [midnightEffective, effectiveNowMillis] to Android's wall clock
        // so clock tampering cannot hide today's usage events.
        val wallOffsetMillis = effectiveNowMillis - nowWallMillis
        val queryStartWall = (midnightEffective - wallOffsetMillis).coerceAtLeast(0L)
        val queryEndWall = nowWallMillis.coerceAtLeast(queryStartWall)

        val rawEvents = runCatching {
            usageStatsManager.queryEvents(queryStartWall, queryEndWall)
        }.getOrNull() ?: return emptyList()

        val resumedType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            UsageEvents.Event.ACTIVITY_RESUMED
        } else {
            UsageEvents.Event.MOVE_TO_FOREGROUND
        }
        val pausedType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            UsageEvents.Event.ACTIVITY_PAUSED
        } else {
            UsageEvents.Event.MOVE_TO_BACKGROUND
        }

        val samples = mutableListOf<UsageEventSample>()
        val event = UsageEvents.Event()
        while (rawEvents.hasNextEvent()) {
            rawEvents.getNextEvent(event)
            val pkg = event.packageName.orEmpty()
            val eventType = event.eventType

            val kind: UsageEventKind? = when {
                eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && eventType == UsageEvents.Event.DEVICE_SHUTDOWN) ->
                    UsageEventKind.SCREEN_OFF
                eventType == resumedType || eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ->
                    UsageEventKind.FOREGROUND
                eventType == pausedType ||
                    eventType == UsageEvents.Event.MOVE_TO_BACKGROUND ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && eventType == UsageEvents.Event.ACTIVITY_STOPPED) ->
                    UsageEventKind.BACKGROUND
                else -> null
            }
            if (kind == null) continue
            if (kind != UsageEventKind.SCREEN_OFF && filterPackage != null && pkg != filterPackage) {
                continue
            }

            val effectiveTs = event.timeStamp + wallOffsetMillis
            samples.add(
                UsageEventSample(
                    packageName = pkg,
                    kind = kind,
                    timestampMillis = effectiveTs,
                    className = event.className.orEmpty(),
                ),
            )
        }
        return samples
    }

    private fun drawableToImageBitmap(drawable: Drawable?, sizePx: Int = 96): ImageBitmap? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap.asImageBitmap()
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }
}
