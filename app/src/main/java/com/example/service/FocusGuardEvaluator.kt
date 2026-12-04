package com.example.service

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import com.example.data.AllowedAppRuleEntity
import java.util.Locale

/**
 * Pure package-allowlist evaluator and Android system permission/foreground helper
 * shared by both FocusGuardAccessibilityService (instant kickback) and the
 * UsageStatsManager fallback monitor.
 */
object FocusGuardEvaluator {

    private const val TAG = "FocusGuardEvaluator"

    /**
     * System and safety-critical packages that must ALWAYS remain reachable during an active
     * focus window: dialer/telecom/incallui (including Samsung variants), emergency dialer,
     * SystemUI, the "android" system package, Google Play services dialogs, and
     * DocumentsUI / Photo Picker.
     */
    val ALWAYS_ALLOWED_SYSTEM_PACKAGES: Set<String> = setOf(
        // SystemUI & Android framework dialogs
        "com.android.systemui",
        "android",

        // Dialer / Telecom / InCallUI (AOSP, Google, Samsung, OEM variants)
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.server.telecom",
        "com.android.telecom",
        "com.android.incallui",
        "com.android.phone",
        "com.samsung.android.dialer",
        "com.samsung.android.incallui",
        "com.samsung.android.telecom",
        "com.samsung.android.app.telephonyui",
        "com.sec.android.app.telecom",
        "com.sec.phone",

        // Emergency dialer / safety hub
        "com.android.emergency",
        "com.google.android.apps.safetyhub",
        "com.samsung.android.emergency",

        // Google Play services dialogs
        "com.google.android.gms",
        "com.google.android.gsf",

        // DocumentsUI & Android Photo Picker
        "com.android.documentsui",
        "com.google.android.documentsui",
        "com.android.providers.media.module",
        "com.google.android.providers.media.module",
        "com.android.providers.media",
    )

    private val SETTINGS_AND_RESTRICTED_PACKAGES = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.samsung.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.samsung.android.packageinstaller",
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
     * Always blocks Settings, PermissionController, and PackageInstaller. Always allows Vesper
     * Focus itself, essential system packages (dialer/telecom/incallui, emergency dialer,
     * SystemUI, "android", Play services dialogs, documentsui/photopicker), active keyboards,
     * and any external app explicitly enabled in the Rules tab.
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
        if (packageName in ALWAYS_ALLOWED_SYSTEM_PACKAGES) return false
        if (packageName in activeImePackages) return false
        if (packageName in allowedExternalPackages) return false
        return true
    }

    /**
     * Resolves allowed external app packages using [PackageManager.resolveActivity] (default
     * handler or system apps only) rather than `queryIntentActivities`. Logs the resolved
     * package set at debug level.
     */
    @Suppress("DEPRECATION")
    fun resolveAllowedExternalPackages(
        context: Context,
        permittedRules: List<AllowedAppRuleEntity>,
    ): Set<String> {
        val pm = context.packageManager
        val ownPackage = context.packageName
        val resolvedPackages = linkedSetOf<String>()

        // Always resolve default dialer and emergency dialer handlers if present
        val coreSystemIntents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent("com.android.phone.EmergencyDialer.DIAL"),
        )
        coreSystemIntents.forEach { intent ->
            resolveDefaultOrSystemPackage(pm, intent, ownPackage)?.let { pkg ->
                resolvedPackages.add(pkg)
            }
        }

        // Resolve each user-permitted rule via resolveActivity (default handler or system app only)
        permittedRules
            .filter { it.isPermitted }
            .forEach { rule ->
                intentsForRuleKey(rule.iconKey).forEach { intent ->
                    resolveDefaultOrSystemPackage(pm, intent, ownPackage)?.let { pkg ->
                        resolvedPackages.add(pkg)
                    }
                }
            }

        val combinedDebugSet = (ALWAYS_ALLOWED_SYSTEM_PACKAGES + resolvedPackages).sorted()
        runCatching {
            Log.d(
                TAG,
                "Resolved allowed packages (external=${resolvedPackages.sorted()}, total=${combinedDebugSet.size}): $combinedDebugSet",
            )
        }
        return resolvedPackages
    }

    @Suppress("DEPRECATION")
    private fun resolveDefaultOrSystemPackage(
        pm: PackageManager,
        intent: Intent,
        ownPackage: String,
    ): String? {
        // 1. Default handler via resolveActivity(MATCH_DEFAULT_ONLY)
        val defaultResolve = runCatching {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull()
        val defaultActivity = defaultResolve?.activityInfo
        if (defaultActivity != null) {
            val pkg = defaultActivity.packageName
            if (isValidResolvedPackage(pkg, ownPackage) && !isChooserActivity(defaultActivity)) {
                return pkg
            }
        }

        // 2. Fallback to system app handler via resolveActivity(MATCH_SYSTEM_ONLY)
        val systemResolve = runCatching {
            pm.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY)
        }.getOrNull()
        val systemActivity = systemResolve?.activityInfo
        if (systemActivity != null) {
            val pkg = systemActivity.packageName
            if (isValidResolvedPackage(pkg, ownPackage) &&
                !isChooserActivity(systemActivity) &&
                isSystemApplication(systemActivity.applicationInfo)
            ) {
                return pkg
            }
        }

        return null
    }

    private fun isValidResolvedPackage(pkg: String?, ownPackage: String): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (pkg == ownPackage || pkg == "android") return false
        if (isSettingsOrRestrictedSystemPackage(pkg)) return false
        return true
    }

    private fun isChooserActivity(activityInfo: ActivityInfo): Boolean {
        val name = activityInfo.name.orEmpty()
        return activityInfo.packageName == "android" ||
            name.contains("ResolverActivity", ignoreCase = true) ||
            name.contains("ChooserActivity", ignoreCase = true)
    }

    private fun isSystemApplication(appInfo: ApplicationInfo?): Boolean {
        if (appInfo == null) return false
        val flags = appInfo.flags
        return (flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
            (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    }

    fun resolveActiveImePackages(context: Context): Set<String> {
        return runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return emptySet()
            val packages = mutableSetOf<String>()
            val defaultIme = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD,
            )
            if (!defaultIme.isNullOrBlank()) {
                ComponentName.unflattenFromString(defaultIme)?.packageName?.let { packages.add(it) }
            }
            imm.enabledInputMethodList.mapNotNull { it.packageName }.forEach { packages.add(it) }
            packages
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

    fun isAutoTimeEnabled(context: Context): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, 1) == 1
    }.getOrDefault(true)

    fun isGuardArmed(
        guardEnabled: Boolean,
        accessibilityEnabled: Boolean,
        usageAccessGranted: Boolean,
        autoTimeEnabled: Boolean,
    ): Boolean = guardEnabled && autoTimeEnabled && (accessibilityEnabled || usageAccessGranted)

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
