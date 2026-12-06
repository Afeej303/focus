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
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.example.AppLog
import com.example.data.AllowedAppRuleEntity
import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.data.CustomAllowedAppEntity
import java.util.Locale

enum class BlockReason {
    NONE,
    AUTO_TIME_DISABLED,
    TIME_LOCK_PROTECTED,
    FOCUS_SESSION,
    APP_RULE_BLOCKED,
    APP_RULE_DAILY_LIMIT_REACHED,
    WEB_BLOCKED,
}

data class BlockDecision(
    val shouldBlock: Boolean,
    val reason: BlockReason,
    val blockedPackageName: String? = null,
    val ruleMode: AppRuleMode? = null,
    val limitMinutes: Int? = null,
    val usedMillisToday: Long = 0L,
    val blockedSite: String? = null,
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
        "com.android.intentresolver",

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

    val KNOWN_SETTINGS_PACKAGES: Set<String> = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
    )

    val OEM_SETTINGS_LIKE_PACKAGES: Set<String> = setOf(
        "com.miui.settings",
        "com.coloros.settings",
        "com.oplus.settings",
        "com.oneplus.settings",
        "com.vivo.settings",
        "com.huawei.settings",
        "com.hihonor.settings",
        "com.oppo.settings",
        "com.realme.settings",
        "com.asus.settings",
        "com.motorola.settings",
        "com.sonyericsson.settings",
        "com.lge.settings",
        "com.nothing.settings",
        "com.transsion.settings",
    )

    /**
     * Android package-installer packages blocked (including uninstall confirmation dialogs)
     * whenever a Time Lock is active.
     */
    val PACKAGE_INSTALLER_PACKAGES: Set<String> = setOf(
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.samsung.android.packageinstaller",
    )

    /**
     * Single easy-to-edit list of Settings window `AccessibilityEvent.className` substrings
     * blocked while a Time Lock is active (no screen content reading).
     */
    val TIME_LOCK_BLOCKED_SETTINGS_CLASS_SUBSTRINGS: List<String> = listOf(
        "DeviceAdmin",
        "Accessibility",
        "InstalledAppDetails",
        "AppInfo",
        "AppDetail",
    )

    /**
     * OEM device-care, security-center, and permission-manager packages that can force-stop,
     * disable services, or uninstall apps. Blocked during active focus sessions and whenever
     * a Time Lock is active.
     */
    val OEM_RESTRICTED_SYSTEM_PACKAGES: Set<String> = setOf(
        "com.miui.securitycenter",
        "com.coloros.safecenter",
        "com.oplus.safecenter",
        "com.samsung.android.lool",
        "com.iqoo.secure",
        "com.vivo.permissionmanager",
        "com.huawei.systemmanager",
    )

    /**
     * Package prefix used by Chromium-installed Progressive Web Apps (WebAPKs).
     */
    const val WEBAPK_PACKAGE_PREFIX: String = "org.chromium.webapk."

    /**
     * System dialog `AccessibilityEvent.className` substrings (credential confirmation and
     * runtime permission prompts) allowed when hosted by a Settings or PermissionController
     * package, unless the class name also matches a sensitive token in
     * [TIME_LOCK_BLOCKED_SETTINGS_CLASS_SUBSTRINGS].
     */
    val SYSTEM_DIALOG_CLASS_TOKENS: List<String> = listOf(
        "ConfirmDeviceCredential",
        "ConfirmLock",
        "GrantPermissions",
    )

    val PERMISSION_CONTROLLER_PACKAGES: Set<String> = setOf(
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.samsung.android.permissioncontroller",
    )

    private val SETTINGS_AND_RESTRICTED_PACKAGES = KNOWN_SETTINGS_PACKAGES +
        PACKAGE_INSTALLER_PACKAGES +
        OEM_RESTRICTED_SYSTEM_PACKAGES +
        PERMISSION_CONTROLLER_PACKAGES

    /**
     * Exact match for legitimate Android Settings packages allowed in the fail-closed
     * auto-time state (no `.settings` suffix matching so spoofed packages cannot slip through).
     */
    fun isSettingsPackage(
        packageName: String,
        resolvedSettingsPackages: Set<String> = emptySet(),
    ): Boolean {
        return packageName in KNOWN_SETTINGS_PACKAGES || packageName in resolvedSettingsPackages
    }

    /**
     * Blocking-side Settings matcher used for Time Lock package-level Settings blocking
     * and debug-only SettingsClassRecorder logging.
     */
    fun isSettingsPackageForBlocking(
        packageName: String,
        resolvedSettingsPackages: Set<String> = emptySet(),
    ): Boolean {
        if (isSettingsPackage(packageName, resolvedSettingsPackages)) return true
        return packageName.lowercase(Locale.US).endsWith(".settings")
    }

    fun isPackageInstallerPackage(packageName: String): Boolean {
        return packageName.lowercase(Locale.US) in PACKAGE_INSTALLER_PACKAGES
    }

    fun isOemRestrictedSystemPackage(packageName: String): Boolean {
        return packageName.lowercase(Locale.US) in OEM_RESTRICTED_SYSTEM_PACKAGES
    }

    fun isInstalledWebAppPackage(packageName: String): Boolean {
        return packageName.lowercase(Locale.US).startsWith(WEBAPK_PACKAGE_PREFIX)
    }

    fun isPermissionControllerPackage(packageName: String): Boolean {
        val lower = packageName.lowercase(Locale.US)
        return lower in PERMISSION_CONTROLLER_PACKAGES || lower.endsWith(".permissioncontroller")
    }

    fun isTimeLockBlockedSettingsClass(className: String?): Boolean {
        if (className.isNullOrBlank()) return false
        return TIME_LOCK_BLOCKED_SETTINGS_CLASS_SUBSTRINGS.any { token ->
            className.contains(token, ignoreCase = true)
        }
    }

    fun isAllowedSystemDialogClass(className: String?): Boolean {
        if (className.isNullOrBlank()) return false
        if (isTimeLockBlockedSettingsClass(className)) return false
        return SYSTEM_DIALOG_CLASS_TOKENS.any { token ->
            className.contains(token, ignoreCase = true)
        }
    }

    /**
     * Blocking-side matcher for Settings, PermissionController, PackageInstaller, and
     * OEM security/device-care packages. Intentionally keeps suffix matching on the
     * blocking side to catch OEM variants and spoofed names.
     */
    fun isSettingsOrRestrictedSystemPackage(
        packageName: String,
        resolvedSettingsPackages: Set<String> = emptySet(),
    ): Boolean {
        if (packageName in resolvedSettingsPackages) return true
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
        resolvedSettingsPackages: Set<String> = emptySet(),
    ): Boolean {
        if (packageName == ownPackageName) return true
        if (isSettingsPackage(packageName, resolvedSettingsPackages)) return true
        if (packageName == "com.android.systemui") return true
        if (packageName in DIALER_AND_EMERGENCY_PACKAGES) return true
        if (packageName in dialerAndEmergencyPackages) return true
        return false
    }

    /**
     * Evaluates whether [packageName] (and optional [className] from `AccessibilityEvent.className`,
     * never screen content) must be kicked back, returning both the boolean decision and [BlockReason]:
     *
     * 1. **Time Lock anti-tamper protection (when [isTimeLockActive] is `true`)**:
     *    - Always blocks [PACKAGE_INSTALLER_PACKAGES] (including uninstall dialogs).
     *    - Blocks the entire Settings package ([isSettingsPackageForBlocking]) when
     *      [settingsProtection] is [SettingsProtection.FULL], OR when [settingsProtection] is
     *      [SettingsProtection.TARGETED] and [webGuardRunning] is `false` (fail-closed),
     *      even outside focus windows and before the [autoTimeEnabled] fail-closed branch.
     *      When [settingsProtection] is [SettingsProtection.NONE], or [SettingsProtection.TARGETED]
     *      with [webGuardRunning] `true`, does not block Settings at the package level.
     *    - Always blocks [OEM_RESTRICTED_SYSTEM_PACKAGES] (Samsung Device Care, iQOO/Vivo,
     *      Huawei, MIUI, ColorOS/Oplus security managers).
     *    - Always blocks [TIME_LOCK_BLOCKED_SETTINGS_CLASS_SUBSTRINGS] sensitive tamper classes
     *      (DeviceAdmin, Accessibility, AppInfo/InstalledAppDetails) for non-SystemUI packages.
     *    - When [isTimeLockActive] is `false`, none of these checks apply.
     * 2. **Fail-closed on AUTO_TIME (only when NO focus window is active)**: if [autoTimeEnabled]
     *    is `false` and [isFocusActive] is `false`, block EVERY package except exact known/resolved
     *    Settings packages, SystemUI, dialer/emergency packages, and [ownPackageName].
     * 3. **Per-app rules** ([appRulesByPackage], gated by [appBlockingEnabled]).
     * 4. **Active focus window**: whenever [isFocusActive] is `true`, ALWAYS enforce Settings,
     *    PermissionController, PackageInstaller, OEM restricted packages, and non-allowlisted app blocking.
     */
    fun evaluatePackageBlock(
        packageName: String?,
        ownPackageName: String,
        allowedExternalPackages: Set<String>,
        activeImePackages: Set<String>,
        isFocusActive: Boolean,
        appBlockingEnabled: Boolean = true,
        autoTimeEnabled: Boolean = true,
        dialerAndEmergencyPackages: Set<String> = emptySet(),
        resolvedSettingsPackages: Set<String> = emptySet(),
        appRulesByPackage: Map<String, AppRule> = emptyMap(),
        usedTodayMillisProvider: (String) -> Long = { 0L },
        className: String? = null,
        isTimeLockActive: Boolean = false,
        blockInstalledWebApps: Boolean = true,
        settingsProtection: SettingsProtection = SettingsProtection.NONE,
        webGuardRunning: Boolean = false,
    ): BlockDecision {
        if (packageName.isNullOrBlank()) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        if (packageName == ownPackageName) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }

        val isSettingsBlocking = isSettingsPackageForBlocking(packageName, resolvedSettingsPackages)
        val isAllowedSystemDialog = isAllowedSystemDialogClass(className) &&
            (isSettingsBlocking || isPermissionControllerPackage(packageName)) &&
            !isPackageInstallerPackage(packageName) &&
            !isOemRestrictedSystemPackage(packageName)

        // 1. While a Time Lock is active, always block package installers, OEM restricted
        // system packages, and sensitive class-name tokens; block the entire Settings package
        // when FULL, or fail-closed when TARGETED and WebGuardService is not running
        // (always checked before the auto-time branch), while still permitting safe system
        // credential/permission dialogs from Settings or PermissionController.
        if (isTimeLockActive) {
            if (isPackageInstallerPackage(packageName)) {
                return BlockDecision(
                    shouldBlock = true,
                    reason = BlockReason.TIME_LOCK_PROTECTED,
                    blockedPackageName = packageName,
                )
            }
            if (isOemRestrictedSystemPackage(packageName)) {
                return BlockDecision(
                    shouldBlock = true,
                    reason = BlockReason.TIME_LOCK_PROTECTED,
                    blockedPackageName = packageName,
                )
            }
            if (isAllowedSystemDialog) {
                return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
            }
            val blockWholeSettingsPackage = settingsProtection == SettingsProtection.FULL ||
                (settingsProtection == SettingsProtection.TARGETED && !webGuardRunning)
            if (blockWholeSettingsPackage && isSettingsBlocking) {
                return BlockDecision(
                    shouldBlock = true,
                    reason = BlockReason.TIME_LOCK_PROTECTED,
                    blockedPackageName = packageName,
                )
            }
            if (packageName !in ALWAYS_ALLOWED_SYSTEM_PACKAGES &&
                isTimeLockBlockedSettingsClass(className)
            ) {
                return BlockDecision(
                    shouldBlock = true,
                    reason = BlockReason.TIME_LOCK_PROTECTED,
                    blockedPackageName = packageName,
                )
            }
        }

        // 2. Fail-closed on automatic date & time ONLY when no focus window is active.
        // Allows non-sensitive Settings (e.g. Date & Time) so the user can re-enable AUTO_TIME.
        if (!autoTimeEnabled && !isFocusActive) {
            return if (isFailClosedAutoTimeAllowedPackage(
                    packageName = packageName,
                    ownPackageName = ownPackageName,
                    dialerAndEmergencyPackages = dialerAndEmergencyPackages,
                    resolvedSettingsPackages = resolvedSettingsPackages,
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

        // 3. Per-app rules (BLOCKED or DAILY_LIMIT reached), gated by App blocking master switch
        val appRule = appRulesByPackage[packageName]
        if (appRule != null &&
            appBlockingEnabled &&
            packageName !in ALWAYS_ALLOWED_SYSTEM_PACKAGES &&
            packageName !in activeImePackages &&
            !isSettingsOrRestrictedSystemPackage(packageName, resolvedSettingsPackages)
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

        // 3b. Installed WebAPKs (org.chromium.webapk.*): when App blocking and "Block installed
        // web apps" are ON and at least one rule has blockWebsite=true, deny WebAPKs outside the allowlist.
        if (appBlockingEnabled &&
            blockInstalledWebApps &&
            isInstalledWebAppPackage(packageName) &&
            packageName !in allowedExternalPackages &&
            packageName !in ALWAYS_ALLOWED_SYSTEM_PACKAGES &&
            packageName !in activeImePackages &&
            !isSettingsOrRestrictedSystemPackage(packageName, resolvedSettingsPackages) &&
            appRulesByPackage.values.any { it.blockWebsite }
        ) {
            return BlockDecision(
                shouldBlock = true,
                reason = BlockReason.APP_RULE_BLOCKED,
                blockedPackageName = packageName,
                ruleMode = AppRuleMode.BLOCKED,
            )
        }

        // 4. Active focus window allowlist enforcement (always active during focus windows)
        if (!isFocusActive) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        if (isAllowedSystemDialog) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        if (isSettingsOrRestrictedSystemPackage(packageName, resolvedSettingsPackages)) {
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
        appBlockingEnabled: Boolean = true,
        autoTimeEnabled: Boolean = true,
        dialerAndEmergencyPackages: Set<String> = emptySet(),
        resolvedSettingsPackages: Set<String> = emptySet(),
        appRulesByPackage: Map<String, AppRule> = emptyMap(),
        usedTodayMillisProvider: (String) -> Long = { 0L },
        className: String? = null,
        isTimeLockActive: Boolean = false,
        blockInstalledWebApps: Boolean = true,
        settingsProtection: SettingsProtection = SettingsProtection.NONE,
        webGuardRunning: Boolean = false,
    ): Boolean = evaluatePackageBlock(
        packageName = packageName,
        ownPackageName = ownPackageName,
        allowedExternalPackages = allowedExternalPackages,
        activeImePackages = activeImePackages,
        isFocusActive = isFocusActive,
        appBlockingEnabled = appBlockingEnabled,
        autoTimeEnabled = autoTimeEnabled,
        dialerAndEmergencyPackages = dialerAndEmergencyPackages,
        resolvedSettingsPackages = resolvedSettingsPackages,
        appRulesByPackage = appRulesByPackage,
        usedTodayMillisProvider = usedTodayMillisProvider,
        className = className,
        isTimeLockActive = isTimeLockActive,
        blockInstalledWebApps = blockInstalledWebApps,
        settingsProtection = settingsProtection,
        webGuardRunning = webGuardRunning,
    ).shouldBlock

    /**
     * Resolves the exact Settings package handling [Settings.ACTION_DATE_SETTINGS] via
     * [PackageManager.resolveActivity] (default handler or system app only).
     */
    @Suppress("DEPRECATION")
    fun resolveDateSettingsPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val ownPackage = context.packageName
        val intent = Intent(Settings.ACTION_DATE_SETTINGS)
        val resolved = linkedSetOf<String>()

        val defaultActivity = runCatching {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull()?.activityInfo
        if (defaultActivity != null &&
            !defaultActivity.packageName.isNullOrBlank() &&
            defaultActivity.packageName != ownPackage &&
            !isChooserActivity(defaultActivity)
        ) {
            resolved.add(defaultActivity.packageName)
        }

        if (resolved.isEmpty()) {
            val systemActivity = runCatching {
                pm.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY)
            }.getOrNull()?.activityInfo
            if (systemActivity != null &&
                !systemActivity.packageName.isNullOrBlank() &&
                systemActivity.packageName != ownPackage &&
                !isChooserActivity(systemActivity) &&
                isSystemApplication(systemActivity.applicationInfo)
            ) {
                resolved.add(systemActivity.packageName)
            }
        }
        return resolved
    }

    /**
     * Resolves all Settings packages to monitor during targeted Settings protection:
     * known Settings packages, known OEM Settings-like packages, resolved handlers for
     * Settings / Date Settings / Accessibility Settings intents, and any visible launcher
     * package matching [isSettingsPackageForBlocking].
     */
    @Suppress("DEPRECATION")
    fun resolveAllSettingsPackages(context: Context): Set<String> {
        val packages = linkedSetOf<String>()
        packages.addAll(KNOWN_SETTINGS_PACKAGES)
        packages.addAll(OEM_SETTINGS_LIKE_PACKAGES)
        packages.addAll(resolveDateSettingsPackages(context))

        val pm = context.packageManager
        val ownPackage = context.packageName
        val settingsIntents = listOf(
            Intent(Settings.ACTION_SETTINGS),
            Intent(Settings.ACTION_DATE_SETTINGS),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        )
        val flags = PackageManager.MATCH_ALL
        settingsIntents.forEach { intent ->
            val resolved = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
                } else {
                    pm.queryIntentActivities(intent, flags)
                }
            }.getOrDefault(emptyList())
            resolved.forEach { info ->
                val activityInfo = info.activityInfo ?: return@forEach
                val pkg = activityInfo.packageName ?: return@forEach
                if (pkg.isNotBlank() &&
                    pkg != ownPackage &&
                    pkg != "android" &&
                    !isChooserActivity(activityInfo)
                ) {
                    packages.add(pkg)
                }
            }
        }

        // Also inspect launcher activities for any OEM *.settings package
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launcherResolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())
        launcherResolved.forEach { info ->
            val pkg = info.activityInfo?.packageName ?: return@forEach
            if (pkg.isNotBlank() &&
                pkg != ownPackage &&
                pkg != "android" &&
                isSettingsPackageForBlocking(pkg, packages)
            ) {
                packages.add(pkg)
            }
        }
        return packages
    }

    /**
     * Returns true when Accessibility Guard is off while either:
     * - a Time Lock is active (regardless of app rule count or the App blocking switch), or
     * - App blocking is enabled and at least one per-app rule exists.
     *
     * Triggers degraded UsageStats fallback polling (2000ms while interactive) and the
     * persistent "Guard is off" notification.
     */
    fun isDegradedAppRulesMode(
        accessibilityRunning: Boolean,
        appRuleCount: Int,
        appBlockingEnabled: Boolean = true,
        isTimeLockActive: Boolean = false,
    ): Boolean = !accessibilityRunning && (isTimeLockActive || (appBlockingEnabled && appRuleCount > 0))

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
     * Pure helper that merges user-added [customAllowedApps] into [basePackages] while
     * stripping blank names, [ownPackageName], `"android"`, and any Settings / restricted
     * system package so custom allowlist entries can never weaken anti-bypass enforcement.
     */
    fun mergeCustomAllowedPackages(
        basePackages: Set<String>,
        customAllowedApps: List<CustomAllowedAppEntity>,
        ownPackageName: String,
        resolvedSettingsPackages: Set<String> = emptySet(),
    ): Set<String> {
        val merged = linkedSetOf<String>()
        merged.addAll(basePackages)
        customAllowedApps.forEach { app ->
            val pkg = app.packageName.trim()
            if (pkg.isNotBlank() &&
                pkg != ownPackageName &&
                pkg != "android" &&
                !isSettingsOrRestrictedSystemPackage(pkg, resolvedSettingsPackages)
            ) {
                merged.add(pkg)
            }
        }
        return merged
    }

    /**
     * Resolves allowed external app packages (core dialer/emergency handlers plus any valid
     * user-added [customAllowedApps]). Built-in default app presets are no longer used.
     */
    @Suppress("DEPRECATION")
    fun resolveAllowedExternalPackages(
        context: Context,
        permittedRules: List<AllowedAppRuleEntity> = emptyList(),
        customAllowedApps: List<CustomAllowedAppEntity> = emptyList(),
    ): Set<String> {
        val ownPackage = context.packageName
        val resolvedPackages = linkedSetOf<String>()
        val resolvedSettings = resolveDateSettingsPackages(context)

        // Always resolve default dialer and emergency dialer handlers if present
        resolvedPackages.addAll(resolveDialerAndEmergencyPackages(context))

        val finalPackages = mergeCustomAllowedPackages(
            basePackages = resolvedPackages,
            customAllowedApps = customAllowedApps,
            ownPackageName = ownPackage,
            resolvedSettingsPackages = resolvedSettings,
        )

        AppLog.d(TAG) {
            val combinedDebugSet = (ALWAYS_ALLOWED_SYSTEM_PACKAGES + finalPackages).sorted()
            "Resolved allowed packages (external=${finalPackages.sorted()}, total=${combinedDebugSet.size}): $combinedDebugSet"
        }
        return finalPackages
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

    fun isWebGuardEnabled(context: Context): Boolean {
        if (WebGuardService.isRunning) return true
        val expectedComponent = ComponentName(context, WebGuardService::class.java)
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
        accessibilityEnabled: Boolean,
        usageAccessGranted: Boolean,
        autoTimeEnabled: Boolean,
    ): Boolean = autoTimeEnabled && (accessibilityEnabled || usageAccessGranted)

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

}
