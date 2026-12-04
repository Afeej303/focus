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
import com.example.data.AppRule
import com.example.data.AppRuleMode
import java.util.Locale

enum class BlockReason {
    NONE,
    AUTO_TIME_DISABLED,
    FOCUS_SESSION,
    APP_RULE_BLOCKED,
    APP_RULE_DAILY_LIMIT_REACHED,
}

data class BlockDecision(
    val shouldBlock: Boolean,
    val reason: BlockReason,
    val blockedPackageName: String? = null,
    val ruleMode: AppRuleMode? = null,
    val limitMinutes: Int? = null,
    val usedMillisToday: Long = 0L,
)

/**
 * Pure package-allowlist evaluator and Android system permission/foreground helper
 * shared by both FocusGuardAccessibilityService (instant kickback) and the
 * UsageStatsManager fallback monitor.
 */
object FocusGuardEvaluator {

    private const val TAG = "FocusGuardEvaluator"

    /**
     * Dialer, telecom, InCallUI, and emergency packages that remain reachable even in
     * fail-closed auto-time restricted mode and during active focus windows.
     */
    val DIALER_AND_EMERGENCY_PACKAGES: Set<String> = setOf(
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
        "com.android.emergency",
        "com.google.android.apps.safetyhub",
        "com.samsung.android.emergency",
    )

    /**
     * System and safety-critical packages that must ALWAYS remain reachable during an active
     * focus window: dialer/telecom/incallui (including Samsung variants), emergency dialer,
     * SystemUI, the "android" system package, Google Play services dialogs, and
     * DocumentsUI / Photo Picker.
     */
    val ALWAYS_ALLOWED_SYSTEM_PACKAGES: Set<String> = DIALER_AND_EMERGENCY_PACKAGES + setOf(
        // SystemUI & Android framework dialogs
        "com.android.systemui",
        "android",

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

    private val SETTINGS_PACKAGES = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
    )

    private val SETTINGS_AND_RESTRICTED_PACKAGES = SETTINGS_PACKAGES + setOf(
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

    fun isSettingsPackage(packageName: String): Boolean {
        val lower = packageName.lowercase(Locale.US)
        return lower in SETTINGS_PACKAGES || lower.endsWith(".settings")
    }

    fun isSettingsOrRestrictedSystemPackage(packageName: String): Boolean {
        val lower = packageName.lowercase(Locale.US)
        if (lower in SETTINGS_AND_RESTRICTED_PACKAGES) return true
        return lower.endsWith(".settings") ||
            lower.endsWith(".permissioncontroller") ||
            lower.endsWith(".packageinstaller")
    }

    fun isFailClosedAutoTimeAllowedPackage(
        packageName: String,
        ownPackageName: String,
        dialerAndEmergencyPackages: Set<String> = emptySet(),
    ): Boolean {
        if (packageName == ownPackageName) return true
        if (isSettingsPackage(packageName)) return true
        if (packageName == "com.android.systemui") return true
        if (packageName in DIALER_AND_EMERGENCY_PACKAGES) return true
        if (packageName in dialerAndEmergencyPackages) return true
        return false
    }

    /**
     * Evaluates whether [packageName] must be kicked back, returning both the boolean decision
     * and the exact [BlockReason]:
     *
     * 1. **Fail-closed on AUTO_TIME**: if [autoTimeEnabled] is `false`, block EVERY package
     *    except Android Settings, SystemUI, dialer/emergency packages, and [ownPackageName].
     * 2. **Per-app rules** ([appRulesByPackage]): if the package has a [AppRuleMode.BLOCKED] rule,
     *    or a [AppRuleMode.DAILY_LIMIT] rule with `usedToday >= limitMinutes`, block it.
     * 3. **Active focus window**: if [isFocusActive] and [guardEnabled], block Settings,
     *    PermissionController, PackageInstaller, and any app outside the allowlist.
     */
    fun evaluatePackageBlock(
        packageName: String?,
        ownPackageName: String,
        allowedExternalPackages: Set<String>,
        activeImePackages: Set<String>,
        isFocusActive: Boolean,
        guardEnabled: Boolean,
        autoTimeEnabled: Boolean = true,
        dialerAndEmergencyPackages: Set<String> = emptySet(),
        appRulesByPackage: Map<String, AppRule> = emptyMap(),
        usedTodayMillisProvider: (String) -> Long = { 0L },
    ): BlockDecision {
        if (packageName.isNullOrBlank()) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        if (packageName == ownPackageName) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }

        // 1. Fail-closed on automatic date & time: always restricted regardless of focus window
        if (!autoTimeEnabled) {
            return if (isFailClosedAutoTimeAllowedPackage(
                    packageName = packageName,
                    ownPackageName = ownPackageName,
                    dialerAndEmergencyPackages = dialerAndEmergencyPackages,
                )
            ) {
                BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
            } else {
                BlockDecision(
                    shouldBlock = true,
                    reason = BlockReason.AUTO_TIME_DISABLED,
                    blockedPackageName = packageName,
                )
            }
        }

        // 2. Per-app rules (BLOCKED or DAILY_LIMIT reached)
        val appRule = appRulesByPackage[packageName]
        if (appRule != null &&
            guardEnabled &&
            packageName !in ALWAYS_ALLOWED_SYSTEM_PACKAGES &&
            packageName !in activeImePackages &&
            !isSettingsOrRestrictedSystemPackage(packageName)
        ) {
            when (appRule.mode) {
                AppRuleMode.BLOCKED -> {
                    return BlockDecision(
                        shouldBlock = true,
                        reason = BlockReason.APP_RULE_BLOCKED,
                        blockedPackageName = packageName,
                        ruleMode = AppRuleMode.BLOCKED,
                    )
                }
                AppRuleMode.DAILY_LIMIT -> {
                    val usedMillis = usedTodayMillisProvider(packageName)
                    if (AppRulePolicyEngine.isDailyLimitReached(usedMillis, appRule.limitMinutes)) {
                        return BlockDecision(
                            shouldBlock = true,
                            reason = BlockReason.APP_RULE_DAILY_LIMIT_REACHED,
                            blockedPackageName = packageName,
                            ruleMode = AppRuleMode.DAILY_LIMIT,
                            limitMinutes = appRule.limitMinutes,
                            usedMillisToday = usedMillis,
                        )
                    }
                }
            }
        }

        // 3. Active focus window allowlist enforcement
        if (!isFocusActive || !guardEnabled) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        if (isSettingsOrRestrictedSystemPackage(packageName)) {
            return BlockDecision(
                shouldBlock = true,
                reason = BlockReason.FOCUS_SESSION,
                blockedPackageName = packageName,
            )
        }
        if (packageName in ALWAYS_ALLOWED_SYSTEM_PACKAGES) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        if (packageName in activeImePackages) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        if (packageName in allowedExternalPackages) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        return BlockDecision(
            shouldBlock = true,
            reason = BlockReason.FOCUS_SESSION,
            blockedPackageName = packageName,
        )
    }

    /**
     * Returns true if [packageName] must be immediately kicked back to Vesper Focus.
     */
    fun shouldBlockPackage(
        packageName: String?,
        ownPackageName: String,
        allowedExternalPackages: Set<String>,
        activeImePackages: Set<String>,
        isFocusActive: Boolean,
        guardEnabled: Boolean,
        autoTimeEnabled: Boolean = true,
        dialerAndEmergencyPackages: Set<String> = emptySet(),
        appRulesByPackage: Map<String, AppRule> = emptyMap(),
        usedTodayMillisProvider: (String) -> Long = { 0L },
    ): Boolean = evaluatePackageBlock(
        packageName = packageName,
        ownPackageName = ownPackageName,
        allowedExternalPackages = allowedExternalPackages,
        activeImePackages = activeImePackages,
        isFocusActive = isFocusActive,
        guardEnabled = guardEnabled,
        autoTimeEnabled = autoTimeEnabled,
        dialerAndEmergencyPackages = dialerAndEmergencyPackages,
        appRulesByPackage = appRulesByPackage,
        usedTodayMillisProvider = usedTodayMillisProvider,
    ).shouldBlock

    @Suppress("DEPRECATION")
    fun resolveDialerAndEmergencyPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val ownPackage = context.packageName
        val resolved = linkedSetOf<String>()
        val coreSystemIntents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent("com.android.phone.EmergencyDialer.DIAL"),
        )
        coreSystemIntents.forEach { intent ->
            resolveDefaultOrSystemPackage(pm, intent, ownPackage)?.let { pkg ->
                resolved.add(pkg)
            }
        }
        return resolved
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
        resolvedPackages.addAll(resolveDialerAndEmergencyPackages(context))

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
