package com.example.service

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.MediaStore
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.example.data.AllowedAppRuleEntity
import java.util.Locale

/**
 * Pure package-allowlist evaluator and Android system permission/foreground helper
 * shared by both FocusGuardAccessibilityService (instant kickback) and the
 * UsageStatsManager fallback monitor.
 */
object FocusGuardEvaluator {

    private val SYSTEM_UI_PACKAGES = setOf(
        "com.android.systemui",
    )

    private val SETTINGS_AND_RESTRICTED_PACKAGES = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.miui.securitycenter",
        "com.coloros.safecenter",
        "com.oplus.safecenter",
        "com.vivo.permissionmanager",
    )

    fun isSettingsOrRestrictedSystemPackage(packageName: String): Boolean {
        val lower = packageName.lowercase(Locale.US)
        if (lower in SETTINGS_AND_RESTRICTED_PACKAGES) return true
        return lower.endsWith(".settings") ||
            lower.endsWith(".permissioncontroller") ||
            lower.endsWith(".packageinstaller")
    }

    /**
     * Returns true if [packageName] must be immediately kicked back to the Vesper Focus lock screen.
     * Keeps the notification shade (SystemUI), active keyboards (IME), Vesper Focus itself,
     * and any external app explicitly enabled in the Rules tab accessible.
     */
    fun shouldBlockPackage(
        packageName: String?,
        ownPackageName: String,
        allowedExternalPackages: Set<String>,
        activeImePackages: Set<String>,
        isFocusActive: Boolean,
        guardEnabled: Boolean,
    ): Boolean {
        if (!isFocusActive || !guardEnabled || packageName.isNullOrBlank()) return false
        if (packageName == ownPackageName) return false
        if (isSettingsOrRestrictedSystemPackage(packageName)) return true
        if (packageName in SYSTEM_UI_PACKAGES) return false
        if (packageName in activeImePackages) return false
        if (packageName in allowedExternalPackages) return false
        return true
    }

    @Suppress("DEPRECATION")
    fun resolveAllowedExternalPackages(
        context: Context,
        permittedRules: List<AllowedAppRuleEntity>,
    ): Set<String> {
        val pm = context.packageManager
        val resolvedPackages = mutableSetOf<String>()
        permittedRules
            .filter { it.isPermitted }
            .forEach { rule ->
                intentsForRuleKey(rule.iconKey).forEach { intent ->
                    runCatching {
                        pm.queryIntentActivities(intent, 0)
                            .mapNotNull { it.activityInfo?.packageName }
                            .forEach { pkg ->
                                if (pkg != context.packageName && !isSettingsOrRestrictedSystemPackage(pkg)) {
                                    resolvedPackages.add(pkg)
                                }
                            }
                    }
                }
            }
        return resolvedPackages
    }

    fun resolveActiveImePackages(context: Context): Set<String> {
        return runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return emptySet()
            imm.enabledInputMethodList.mapNotNull { it.packageName }.toSet()
        }.getOrDefault(emptySet())
    }

    fun isAccessibilityGuardEnabled(context: Context): Boolean {
        if (FocusGuardAccessibilityService.isRunning) return true
        val expectedComponent = ComponentName(context, FocusGuardAccessibilityService::class.java)
        val flattened = expectedComponent.flattenToString()
        val shortFlattened = expectedComponent.flattenToShortString()
        val enabledServices = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        }.getOrNull().orEmpty()
        if (enabledServices.isBlank()) return false
        return enabledServices
            .split(':')
            .any { entry ->
                entry.equals(flattened, ignoreCase = true) ||
                    entry.equals(shortFlattened, ignoreCase = true)
            }
    }

    @Suppress("DEPRECATION")
    fun isUsageAccessGranted(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        val mode = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
            } else {
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
            }
        }.getOrDefault(AppOpsManager.MODE_DEFAULT)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    @Suppress("DEPRECATION")
    fun queryRecentForegroundPackage(context: Context): String? {
        if (!isUsageAccessGranted(context)) return null
        val usageStatsManager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return null
        val now = System.currentTimeMillis()
        val events = runCatching {
            usageStatsManager.queryEvents(now - 5_000L, now)
        }.getOrNull() ?: return null

        val event = UsageEvents.Event()
        var latestPackage: String? = null
        var latestTimestamp = -1L

        val resumedEventType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            UsageEvents.Event.ACTIVITY_RESUMED
        } else {
            UsageEvents.Event.MOVE_TO_FOREGROUND
        }

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if ((event.eventType == resumedEventType || event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) &&
                event.timeStamp >= latestTimestamp
            ) {
                latestTimestamp = event.timeStamp
                latestPackage = event.packageName
            }
        }
        return latestPackage
    }

    private fun intentsForRuleKey(iconKey: String): List<Intent> = when (iconKey) {
        "calendar" -> listOf(
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR),
            Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.calendar/time/")),
        )
        "phone" -> listOf(
            Intent(Intent.ACTION_DIAL),
        )
        "messages" -> listOf(
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        )
        "maps" -> listOf(
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS),
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")),
        )
        "camera" -> listOf(
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        )
        else -> emptyList()
    }
}
