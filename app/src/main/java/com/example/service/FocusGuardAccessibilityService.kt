package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

/**
 * Least-privilege AccessibilityService that observes only window state changes while a
 * Vesper Focus window is active (statelessly verified via [FocusSessionController.isFocusActiveNow]).
 * Never inspects window content (`canRetrieveWindowContent="false"`) or collapses the
 * notification shade; instantly kicks back out of Android Settings or any non-allowed app.
 */
class FocusGuardAccessibilityService : AccessibilityService() {

    private var lastKickbackElapsedMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        FocusSessionController.onProcessStart(applicationContext)
        FocusSessionController.onAccessibilityGuardStateChanged(applicationContext, running = true)
        FocusSessionController.refreshGuardPermissions(applicationContext)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        // Statelessly check the clock against all persisted/scheduled/prayer windows on every event
        if (!FocusSessionController.isFocusActiveNow(applicationContext)) {
            return
        }

        val packageName = event.packageName?.toString() ?: return
        if (!FocusSessionController.shouldBlockForegroundPackage(applicationContext, packageName)) {
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (now - lastKickbackElapsedMs < KICKBACK_COOLDOWN_MS) {
            return
        }
        lastKickbackElapsedMs = now

        // Exit Settings or the blocked app immediately and restore full-screen focus lock
        performGlobalAction(GLOBAL_ACTION_BACK)
        FocusSessionController.enforceReturnToLock(applicationContext)
    }

    override fun onInterrupt() {
        // No persistent speech or feedback state to tear down
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isRunning = false
        FocusSessionController.onAccessibilityGuardStateChanged(applicationContext, running = false)
        FocusSessionController.refreshGuardPermissions(applicationContext)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isRunning = false
        FocusSessionController.onAccessibilityGuardStateChanged(applicationContext, running = false)
        FocusSessionController.refreshGuardPermissions(applicationContext)
        super.onDestroy()
    }

    companion object {
        private const val KICKBACK_COOLDOWN_MS = 350L

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
