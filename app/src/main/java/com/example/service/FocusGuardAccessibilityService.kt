package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.example.AppLog
import com.example.BuildConfig

/**
 * Least-privilege AccessibilityService that observes ONLY window state changes
 * (`TYPE_WINDOW_STATE_CHANGED`, `canRetrieveWindowContent="false"`) and inspects ONLY
 * `event.packageName` and `event.className` (plus `event.text` in debug-only logging) —
 * never reading screen hierarchy or notification shade.
 *
 * Enforces:
 * - Time Lock anti-tamper blocking (package installers, Settings packages, OEM restricted packages, class-name layer)
 * - Fail-closed restriction when Automatic Date & Time (`Settings.Global.AUTO_TIME`) is off
 * - Active focus session allowlist enforcement (statelessly checked via [FocusSessionController.isFocusActiveNow])
 * - Per-app BLOCKED and DAILY_LIMIT rules (with single-shot delayed limit check, zero polling)
 */
class FocusGuardAccessibilityService : AccessibilityService() {

    private var lastKickbackElapsedMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        activeInstance = this
        FocusSessionController.onProcessStart(applicationContext)
        FocusSessionController.onAccessibilityGuardStateChanged(applicationContext, running = true)
        FocusSessionController.refreshGuardPermissions(applicationContext)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        val packageName = event.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return
        val className = event.className?.toString()

        if (BuildConfig.DEBUG && FocusGuardEvaluator.isSettingsPackageForBlocking(
                packageName = packageName,
                resolvedSettingsPackages = FocusSessionController.getResolvedSettingsPackages(),
            )
        ) {
            AppLog.d(SETTINGS_CLASS_RECORDER_TAG) {
                val eventText = event.text
                    ?.joinToString(separator = " | ") { it?.toString().orEmpty() }
                    .orEmpty()
                "package=$packageName className=${className ?: "<null>"} text=[$eventText]"
            }
        }

        val decision = FocusSessionController.onAccessibilityWindowStateChanged(
            context = applicationContext,
            packageName = packageName,
            className = className,
        )
        if (!decision.shouldBlock) {
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (now - lastKickbackElapsedMs < KICKBACK_COOLDOWN_MS) {
            return
        }
        lastKickbackElapsedMs = now

        // Exit Settings or the blocked app immediately using the unified kickback
        performGlobalAction(GLOBAL_ACTION_BACK)
        FocusSessionController.enforceBlockDecision(applicationContext, decision)
    }

    override fun onInterrupt() {
        // No persistent speech or feedback state to tear down
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isRunning = false
        if (activeInstance === this) {
            activeInstance = null
        }
        FocusSessionController.onAccessibilityGuardStateChanged(applicationContext, running = false)
        FocusSessionController.refreshGuardPermissions(applicationContext)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isRunning = false
        if (activeInstance === this) {
            activeInstance = null
        }
        FocusSessionController.onAccessibilityGuardStateChanged(applicationContext, running = false)
        FocusSessionController.refreshGuardPermissions(applicationContext)
        super.onDestroy()
    }

    companion object {
        private const val KICKBACK_COOLDOWN_MS = 350L
        private const val SETTINGS_CLASS_RECORDER_TAG = "SettingsClassRecorder"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var activeInstance: FocusGuardAccessibilityService? = null

        /**
         * Performs `GLOBAL_ACTION_BACK` when a single-shot daily limit check expires while a
         * limited app is in the foreground, using the exact same kickback as instant blocking.
         */
        fun requestBackAction(): Boolean {
            val service = activeInstance ?: return false
            return runCatching { service.performGlobalAction(GLOBAL_ACTION_BACK) }.getOrDefault(false)
        }
    }
}
