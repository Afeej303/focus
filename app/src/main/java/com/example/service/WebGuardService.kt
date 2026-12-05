package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import com.example.BuildConfig

/**
 * Second, opt-in AccessibilityService that reads ONLY the browser address bar to enforce
 * website blocking for blocked apps (with `blockWebsite = true`) and custom blocked domains.
 *
 * - Never stores or transmits URLs, browsing history, or page text.
 * - Dynamically restricts `serviceInfo.packageNames` to known browsers union installed HTTPS handlers
 *   (and refreshes on package add/remove), without modifying `canRetrieveWindowContent`.
 * - Scans only while the screen is interactive and at least one blockable website exists, with
 *   throttled content-changed handling (at most once per 500 ms, guaranteed within 1000 ms) and a
 *   kickback cooldown to avoid loops.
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
        onScan = ::scanActiveBrowserWindow,
    )
    private var packageChangeReceiver: BroadcastReceiver? = null

    @Volatile
    private var monitoredPackages: Set<String> = WebGuardEngine.KNOWN_BROWSER_PACKAGES

    private var lastKickbackElapsedMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        FocusSessionController.onProcessStart(applicationContext)
        refreshMonitoredBrowserPackages()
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

        // Fast-path skip when screen is off or nothing could possibly be blocked
        if (!FocusSessionController.isScreenInteractive.value) return
        if (!FocusSessionController.hasAnyBlockableWebsite()) return

        val browserPackage = event.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return
        if (browserPackage !in monitoredPackages) return

        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            scanThrottle.onWindowStateChanged(browserPackage)
        } else {
            scanThrottle.onWindowContentChanged(browserPackage)
        }
    }

    override fun onInterrupt() {
        scanThrottle.cancelPending()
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
        unregisterPackageChangeReceiver()
        isRunning = false
        FocusSessionController.onWebGuardStateChanged(applicationContext, running = false)
        FocusSessionController.refreshGuardPermissions(applicationContext)
    }

    private fun scanActiveBrowserWindow(browserPackage: String) {
        if (!FocusSessionController.isScreenInteractive.value) return
        if (!FocusSessionController.hasAnyBlockableWebsite()) return

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val rootPackage = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: browserPackage
        if (rootPackage !in monitoredPackages) {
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

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Blocked domain: ${decision.blockedSite.orEmpty()}")
        }

        performGlobalAction(GLOBAL_ACTION_HOME)
        FocusSessionController.enforceBlockDecision(applicationContext, decision)
    }

    private fun refreshMonitoredBrowserPackages() {
        val resolved = resolveMonitoredBrowserPackages(applicationContext)
        monitoredPackages = resolved
        runCatching {
            val info = serviceInfo ?: return
            info.packageNames = resolved.toTypedArray()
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
                    -> refreshMonitoredBrowserPackages()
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

        override val isEditable: Boolean
            get() = node.isEditable

        override val isPassword: Boolean
            get() = node.isPassword

        override val childCount: Int
            get() = node.childCount

        override fun getChild(index: Int): WebNode? {
            val child = runCatching { node.getChild(index) }.getOrNull() ?: return null
            return AccessibilityWebNode(child)
        }

        override fun release() {
            recycleSafely(node)
        }
    }

    companion object {
        private const val TAG = "WebGuardService"
        private const val KICKBACK_COOLDOWN_MS = 1_000L

        @Volatile
        var isRunning: Boolean = false
            private set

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
