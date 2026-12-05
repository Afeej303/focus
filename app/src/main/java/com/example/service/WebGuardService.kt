package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import com.example.AppLog
import com.example.R

/**
 * Second, opt-in AccessibilityService that:
 * 1. Reads the browser address bar to enforce website blocking for blocked apps
 *    (with `blockWebsite = true`) and custom blocked domains.
 * 2. Only while a Time Lock with [SettingsProtection.TARGETED] is active, adds Android Settings
 *    packages to `serviceInfo.packageNames` and scans Settings screens for Vesper Focus's own
 *    protected labels so Settings stays usable while Vesper's own pages remain protected.
 *
 * - Never stores or transmits URLs, browsing history, or screen text.
 * - Dynamically updates `serviceInfo.packageNames` without modifying `canRetrieveWindowContent`.
 * - Scans only while the screen is interactive, with throttled content-changed handling
 *   (at most once per 500 ms, guaranteed within 1000 ms).
 */
class WebGuardService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scanThrottle = WebGuardScanThrottle(
        clock = SystemClock::elapsedRealtime,
        handler = object : ScanSchedulerHandler {
            override fun postDelayed(delayMs: Long, runnable: Runnable) {
                mainHandler.postDelayed(runnable, delayMs)
            }

            override fun removeCallbacks(runnable: Runnable) {
                mainHandler.removeCallbacks(runnable)
            }
        },
        onScan = ::scanActiveWindow,
    )
    private val settingsEscalator = SettingsBlockEscalator()
    private var pendingSettingsRecheckRunnable: Runnable? = null
    private var packageChangeReceiver: BroadcastReceiver? = null

    @Volatile
    private var monitoredBrowserPackages: Set<String> = WebGuardEngine.KNOWN_BROWSER_PACKAGES

    @Volatile
    private var monitoredSettingsPackages: Set<String> = emptySet()

    @Volatile
    private var monitoredPackages: Set<String> = WebGuardEngine.KNOWN_BROWSER_PACKAGES

    @Volatile
    private var cachedProtectedLabels: List<String> = emptyList()

    private var lastKickbackElapsedMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        isRunning = true
        cachedProtectedLabels = collectProtectedLabels(applicationContext)
        FocusSessionController.onProcessStart(applicationContext)
        refreshMonitoredPackages()
        registerPackageChangeReceiver()
        FocusSessionController.onWebGuardStateChanged(applicationContext, running = true)
        FocusSessionController.refreshGuardPermissions(applicationContext)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val eventType = event.eventType
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }

        if (!FocusSessionController.isScreenInteractive.value) return

        val eventPackage = event.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return
        val isSettingsEvent = eventPackage in monitoredSettingsPackages &&
            FocusSessionController.isTargetedSettingsLockActive(applicationContext)
        val isBrowserEvent = eventPackage in monitoredBrowserPackages &&
            FocusSessionController.hasAnyBlockableWebsite()
        if (!isSettingsEvent && !isBrowserEvent) return

        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            scanThrottle.onWindowStateChanged(eventPackage)
        } else {
            scanThrottle.onWindowContentChanged(eventPackage)
        }
    }

    override fun onInterrupt() {
        scanThrottle.cancelPending()
        cancelPendingSettingsRecheck()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardownService()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardownService()
        super.onDestroy()
    }

    private fun teardownService() {
        scanThrottle.cancelPending()
        cancelPendingSettingsRecheck()
        settingsEscalator.reset()
        unregisterPackageChangeReceiver()
        if (activeInstance === this) {
            activeInstance = null
        }
        isRunning = false
        FocusSessionController.onWebGuardStateChanged(applicationContext, running = false)
        FocusSessionController.refreshGuardPermissions(applicationContext)
    }

    private fun scanActiveWindow(triggerPackage: String) {
        if (!FocusSessionController.isScreenInteractive.value) return

        if (triggerPackage in monitoredSettingsPackages &&
            FocusSessionController.isTargetedSettingsLockActive(applicationContext)
        ) {
            scanActiveSettingsWindow(triggerPackage)
            return
        }
        if (triggerPackage in monitoredBrowserPackages &&
            FocusSessionController.hasAnyBlockableWebsite()
        ) {
            scanActiveBrowserWindow(triggerPackage)
        }
    }

    private fun scanActiveSettingsWindow(settingsPackage: String) {
        if (!FocusSessionController.isScreenInteractive.value) return
        if (!FocusSessionController.isTargetedSettingsLockActive(applicationContext)) {
            cancelPendingSettingsRecheck()
            settingsEscalator.reset()
            return
        }

        val rootResult = runCatching { rootInActiveWindow }
        val root = rootResult.getOrNull()
        val outcome = if (rootResult.isFailure || root == null) {
            SettingsScanOutcome.UNREADABLE
        } else {
            val rootPackage = runCatching { root.packageName?.toString() }.getOrNull()
            if (!rootPackage.isNullOrBlank() && rootPackage !in monitoredSettingsPackages) {
                recycleSafely(root)
                cancelPendingSettingsRecheck()
                settingsEscalator.onAllowed()
                return
            }
            val labels = cachedProtectedLabels.ifEmpty {
                collectProtectedLabels(applicationContext).also { cachedProtectedLabels = it }
            }
            try {
                WebGuardEngine.scanSettingsWindowForProtectedLabels(
                    root = AccessibilityWebNode(root),
                    protectedLabels = labels,
                )
            } finally {
                recycleSafely(root)
            }
        }

        when (outcome) {
            SettingsScanOutcome.ALLOWED -> {
                cancelPendingSettingsRecheck()
                settingsEscalator.onAllowed()
            }
            SettingsScanOutcome.PROTECTED_LABEL_MATCHED,
            SettingsScanOutcome.UNREADABLE,
            -> {
                AppLog.d(TAG) { "protected label matched" }
                val decision = BlockDecision(
                    shouldBlock = true,
                    reason = BlockReason.TIME_LOCK_PROTECTED,
                    blockedPackageName = settingsPackage,
                )
                when (settingsEscalator.onMatch(SystemClock.elapsedRealtime())) {
                    SettingsBlockAction.BACK -> {
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        FocusSessionController.enforceBlockDecision(
                            context = applicationContext,
                            decision = decision,
                            launchAppToFront = false,
                        )
                        scheduleSettingsRecheck(settingsPackage)
                    }
                    SettingsBlockAction.HOME -> {
                        cancelPendingSettingsRecheck()
                        performGlobalAction(GLOBAL_ACTION_HOME)
                        FocusSessionController.enforceBlockDecision(
                            context = applicationContext,
                            decision = decision,
                            launchAppToFront = true,
                        )
                    }
                    SettingsBlockAction.WAIT -> Unit
                }
            }
        }
    }

    private fun scheduleSettingsRecheck(settingsPackage: String) {
        cancelPendingSettingsRecheck()
        val runnable = Runnable {
            pendingSettingsRecheckRunnable = null
            scanActiveSettingsWindow(settingsPackage)
        }
        pendingSettingsRecheckRunnable = runnable
        mainHandler.postDelayed(runnable, SETTINGS_RECHECK_DELAY_MS)
    }

    private fun cancelPendingSettingsRecheck() {
        val existing = pendingSettingsRecheckRunnable ?: return
        pendingSettingsRecheckRunnable = null
        mainHandler.removeCallbacks(existing)
    }

    private fun scanActiveBrowserWindow(browserPackage: String) {
        if (!FocusSessionController.isScreenInteractive.value) return
        if (!FocusSessionController.hasAnyBlockableWebsite()) return

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val rootPackage = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: browserPackage
        if (rootPackage !in monitoredBrowserPackages) {
            recycleSafely(root)
            return
        }

        val extraction = try {
            WebGuardEngine.extractAddressBarHost(
                root = AccessibilityWebNode(root),
                browserPackage = rootPackage,
            )
        } finally {
            recycleSafely(root)
        }

        if (extraction.addressBarFound) {
            FocusSessionController.recordBrowserAddressBarDetected(applicationContext, rootPackage)
        }

        val host = extraction.host ?: return
        val decision = FocusSessionController.onWebGuardHostDetected(
            context = applicationContext,
            browserPackage = rootPackage,
            detectedHost = host,
        )
        if (!decision.shouldBlock) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastKickbackElapsedMs < KICKBACK_COOLDOWN_MS) {
            return
        }
        lastKickbackElapsedMs = now

        AppLog.d(TAG) { "Blocked domain: ${decision.blockedSite.orEmpty()}" }

        performGlobalAction(GLOBAL_ACTION_HOME)
        FocusSessionController.enforceBlockDecision(applicationContext, decision)
    }

    internal fun refreshMonitoredPackages() {
        val browsers = resolveMonitoredBrowserPackages(applicationContext)
        val includeSettings = FocusSessionController.isTargetedSettingsLockActive(applicationContext)
        val settings = if (includeSettings) {
            FocusGuardEvaluator.resolveAllSettingsPackages(applicationContext)
        } else {
            emptySet()
        }
        val combined = WebGuardEngine.computeMonitoredPackages(
            browserPackages = browsers,
            settingsPackages = settings,
            includeSettings = includeSettings,
        )
        monitoredBrowserPackages = browsers
        monitoredSettingsPackages = settings
        monitoredPackages = combined
        if (!includeSettings) {
            cancelPendingSettingsRecheck()
            settingsEscalator.reset()
        }
        runCatching {
            val info = serviceInfo ?: return
            info.packageNames = combined.toTypedArray()
            setServiceInfo(info)
        }
        FocusSessionController.refreshInstalledBrowsers(applicationContext)
    }

    private fun registerPackageChangeReceiver() {
        if (packageChangeReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_PACKAGE_ADDED,
                    Intent.ACTION_PACKAGE_REMOVED,
                    Intent.ACTION_PACKAGE_REPLACED,
                    -> refreshMonitoredPackages()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        runCatching {
            ContextCompat.registerReceiver(
                applicationContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
            packageChangeReceiver = receiver
        }
    }

    private fun unregisterPackageChangeReceiver() {
        val existing = packageChangeReceiver ?: return
        packageChangeReceiver = null
        runCatching { applicationContext.unregisterReceiver(existing) }
    }

    private class AccessibilityWebNode(
        private val node: AccessibilityNodeInfo,
    ) : WebNode {
        override val viewIdResourceName: String?
            get() = node.viewIdResourceName

        override val text: CharSequence?
            get() = node.text

        override val contentDescription: CharSequence?
            get() = node.contentDescription

        override val isEditable: Boolean
            get() = node.isEditable

        override val isPassword: Boolean
            get() = node.isPassword

        override val childCount: Int
            get() = node.childCount

        override fun getChild(index: Int): WebNode? {
            val child = node.getChild(index) ?: return null
            return AccessibilityWebNode(child)
        }

        override fun release() {
            recycleSafely(node)
        }
    }

    companion object {
        private const val TAG = "WebGuardService"
        private const val KICKBACK_COOLDOWN_MS = 1_000L
        private const val SETTINGS_RECHECK_DELAY_MS = 450L

        @Volatile
        private var activeInstance: WebGuardService? = null

        @Volatile
        var isRunning: Boolean = false
            private set

        fun refreshMonitoredPackagesIfRunning() {
            val instance = activeInstance ?: return
            instance.mainHandler.post {
                if (activeInstance === instance && isRunning) {
                    instance.refreshMonitoredPackages()
                }
            }
        }

        /**
         * Collects Vesper Focus's own protected labels for targeted Settings screen scanning:
         * - App label from `applicationInfo.loadLabel(packageManager)`
         * - Labels of both Accessibility Services (`FocusGuardAccessibilityService`, `WebGuardService`)
         * - Label of the Device Admin receiver (`AdminReceiver`)
         * - The app's package name
         */
        @Suppress("DEPRECATION")
        fun collectProtectedLabels(context: Context): List<String> {
            val pm = context.packageManager
            val labels = linkedSetOf<String>()

            fun addIfNonBlank(raw: CharSequence?) {
                val trimmed = raw?.toString()?.trim()
                if (!trimmed.isNullOrEmpty()) {
                    labels.add(trimmed)
                }
            }

            addIfNonBlank(runCatching { context.applicationInfo.loadLabel(pm) }.getOrNull())
            addIfNonBlank(runCatching { context.getString(R.string.app_name) }.getOrNull())

            val guardComponent = ComponentName(context, FocusGuardAccessibilityService::class.java)
            addIfNonBlank(
                runCatching { pm.getServiceInfo(guardComponent, 0).loadLabel(pm) }.getOrNull(),
            )
            addIfNonBlank(runCatching { context.getString(R.string.accessibility_guard_service_label) }.getOrNull())

            val webGuardComponent = ComponentName(context, WebGuardService::class.java)
            addIfNonBlank(
                runCatching { pm.getServiceInfo(webGuardComponent, 0).loadLabel(pm) }.getOrNull(),
            )
            addIfNonBlank(runCatching { context.getString(R.string.web_guard_service_label) }.getOrNull())

            val adminComponent = ComponentName(context, AdminReceiver::class.java)
            addIfNonBlank(
                runCatching { pm.getReceiverInfo(adminComponent, 0).loadLabel(pm) }.getOrNull(),
            )
            addIfNonBlank(runCatching { context.getString(R.string.device_admin_label) }.getOrNull())

            addIfNonBlank(context.packageName)
            return labels.toList()
        }

        @Suppress("DEPRECATION")
        private fun recycleSafely(node: AccessibilityNodeInfo) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { node.recycle() }
            }
        }

        /**
         * Returns the union of [WebGuardEngine.KNOWN_BROWSER_PACKAGES] and every installed app
         * that resolves an `ACTION_VIEW` `https` intent (excluding Vesper Focus and system choosers).
         */
        @Suppress("DEPRECATION")
        fun resolveMonitoredBrowserPackages(context: Context): Set<String> {
            val packages = linkedSetOf<String>()
            packages.addAll(WebGuardEngine.KNOWN_BROWSER_PACKAGES)

            val pm = context.packageManager
            val ownPackage = context.packageName
            val httpsIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
            val flags = PackageManager.MATCH_ALL
            val resolved = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(httpsIntent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
                } else {
                    pm.queryIntentActivities(httpsIntent, flags)
                }
            }.getOrDefault(emptyList())

            resolved.forEach { info ->
                val activityInfo = info.activityInfo ?: return@forEach
                val pkg = activityInfo.packageName ?: return@forEach
                val name = activityInfo.name.orEmpty()
                if (pkg.isBlank() ||
                    pkg == ownPackage ||
                    pkg == "android" ||
                    name.contains("ResolverActivity", ignoreCase = true) ||
                    name.contains("ChooserActivity", ignoreCase = true)
                ) {
                    return@forEach
                }
                packages.add(pkg)
            }
            return packages
        }

        /**
         * Returns `(packageName to displayLabel)` for installed browsers from
         * [resolveMonitoredBrowserPackages], sorted alphabetically by label.
         */
        @Suppress("DEPRECATION")
        fun resolveInstalledBrowsers(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            val candidates = resolveMonitoredBrowserPackages(context)
            val installed = mutableListOf<Pair<String, String>>()
            candidates.forEach { pkg ->
                val appInfo = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
                    } else {
                        pm.getApplicationInfo(pkg, 0)
                    }
                }.getOrNull() ?: return@forEach
                val label = runCatching {
                    pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() }
                }.getOrNull() ?: pkg
                installed.add(pkg to label)
            }
            return installed.sortedBy { it.second.lowercase() }
        }
    }
}
