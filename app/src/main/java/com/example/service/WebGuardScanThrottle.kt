package com.example.service

/**
 * Minimal handler abstraction so [WebGuardScanThrottle] can be unit-tested on the JVM
 * with a deterministic fake handler and fake monotonic clock.
 */
interface ScanSchedulerHandler {
    fun postDelayed(delayMs: Long, runnable: Runnable)
    fun removeCallbacks(runnable: Runnable)
}

/**
 * Leading-plus-trailing throttle for [WebGuardService] accessibility scans:
 * - Window-state-changed events always scan immediately (cancelling any pending delayed scan).
 * - Window-content-changed events scan at most once every [minScanIntervalMs] (500 ms), and
 *   guarantee a scan within [maxWaitMs] (1000 ms) of the first unscanned content-change event
 *   even when content-change events arrive continuously without pause.
 */
class WebGuardScanThrottle(
    private val clock: () -> Long,
    private val handler: ScanSchedulerHandler,
    private val onScan: (browserPackage: String) -> Unit,
    private val minScanIntervalMs: Long = MIN_SCAN_INTERVAL_MS,
    private val maxWaitMs: Long = MAX_WAIT_MS,
) {
    private var lastScanTimeMs: Long = Long.MIN_VALUE
    private var firstUnscannedContentEventMs: Long? = null
    private var pendingPackage: String? = null
    private var pendingRunnable: Runnable? = null
    private var scheduledRunAtMs: Long = Long.MAX_VALUE

    fun onWindowStateChanged(browserPackage: String) {
        val now = clock()
        cancelPending()
        lastScanTimeMs = now
        onScan(browserPackage)
    }

    fun onWindowContentChanged(browserPackage: String) {
        val now = clock()
        val hasPreviousScan = lastScanTimeMs != Long.MIN_VALUE
        val elapsedSinceLastScan = if (hasPreviousScan) now - lastScanTimeMs else Long.MAX_VALUE
        val firstUnscanned = firstUnscannedContentEventMs
        val maxWaitExceeded = firstUnscanned != null && (now - firstUnscanned) >= maxWaitMs

        if (!hasPreviousScan || elapsedSinceLastScan >= minScanIntervalMs || maxWaitExceeded) {
            cancelPending()
            lastScanTimeMs = now
            onScan(browserPackage)
            return
        }

        // Throttled: record first unscanned content-change timestamp and ensure a single
        // scheduled scan will fire at min(lastScan + minInterval, firstUnscanned + maxWait)
        // without pushing the deadline back as more events arrive.
        val anchorUnscanned = firstUnscanned ?: now.also { firstUnscannedContentEventMs = it }
        pendingPackage = browserPackage

        val earliestAllowedAt = lastScanTimeMs + minScanIntervalMs
        val latestGuaranteedAt = anchorUnscanned + maxWaitMs
        val targetRunAt = minOf(earliestAllowedAt, latestGuaranteedAt).coerceAtLeast(now)

        if (pendingRunnable != null && scheduledRunAtMs <= targetRunAt) {
            // Keep existing scheduled scan; never postpone it on continuous events.
            return
        }

        pendingRunnable?.let { handler.removeCallbacks(it) }
        val delayMs = (targetRunAt - now).coerceAtLeast(0L)
        lateinit var runnable: Runnable
        runnable = Runnable {
            if (pendingRunnable !== runnable) return@Runnable
            val pkg = pendingPackage
            pendingRunnable = null
            pendingPackage = null
            firstUnscannedContentEventMs = null
            scheduledRunAtMs = Long.MAX_VALUE
            if (pkg != null) {
                lastScanTimeMs = clock()
                onScan(pkg)
            }
        }
        pendingRunnable = runnable
        scheduledRunAtMs = targetRunAt
        handler.postDelayed(delayMs, runnable)
    }

    fun cancelPending() {
        pendingRunnable?.let { handler.removeCallbacks(it) }
        pendingRunnable = null
        pendingPackage = null
        firstUnscannedContentEventMs = null
        scheduledRunAtMs = Long.MAX_VALUE
    }

    companion object {
        const val MIN_SCAN_INTERVAL_MS: Long = 500L
        const val MAX_WAIT_MS: Long = 1_000L
    }
}
