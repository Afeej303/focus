package com.example.service

/**
 * Thread-safe, main-thread-safe cache of per-package daily foreground usage with
 * monotonic `elapsedRealtime` extrapolation while a package stays in the foreground.
 *
 * - Callers on the main thread (such as [FocusGuardAccessibilityService]) read
 *   [getEstimatedUsedMillis] instantaneously without calling `UsageStatsManager.queryEvents`.
 * - When [needsRefresh] returns `true` (cache miss, TTL expired after 5–10s, or local
 *   midnight rolled over), callers refresh asynchronously on a background dispatcher and
 *   feed the result back into [updateFromQuery].
 */
class ForegroundUsageCache(
    val cacheTtlMillis: Long = DEFAULT_CACHE_TTL_MS,
) {
    private data class Entry(
        val baseUsedMillis: Long,
        val fetchedElapsedMillis: Long,
        val dayMidnightMillis: Long,
        val inForeground: Boolean,
        val foregroundSinceElapsedMillis: Long,
    )

    private val lock = Any()
    private val entries = mutableMapOf<String, Entry>()

    @Volatile
    private var activeForegroundPackage: String? = null

    /**
     * Updates foreground tracking when the active window changes to [newForegroundPackage]
     * (pass `null` if unknown). Freezes elapsed extrapolation on the previously foreground
     * package and begins extrapolating on [newForegroundPackage] if cached.
     */
    fun onForegroundPackageChanged(
        newForegroundPackage: String?,
        nowElapsedMillis: Long,
        currentMidnightMillis: Long,
    ) {
        synchronized(lock) {
            val prev = activeForegroundPackage
            if (prev == newForegroundPackage) {
                if (prev != null) {
                    val existing = entries[prev]
                    if (existing != null &&
                        existing.dayMidnightMillis == currentMidnightMillis &&
                        !existing.inForeground
                    ) {
                        entries[prev] = existing.copy(
                            inForeground = true,
                            foregroundSinceElapsedMillis = nowElapsedMillis,
                        )
                    }
                }
                return
            }

            if (prev != null) {
                freezeForegroundLocked(prev, nowElapsedMillis)
            }
            activeForegroundPackage = newForegroundPackage

            if (newForegroundPackage != null) {
                val existing = entries[newForegroundPackage]
                if (existing != null && existing.dayMidnightMillis == currentMidnightMillis) {
                    entries[newForegroundPackage] = existing.copy(
                        inForeground = true,
                        foregroundSinceElapsedMillis = nowElapsedMillis,
                    )
                }
            }
        }
    }

    /**
     * Freezes any active foreground extrapolation when the screen turns off so screen-off
     * time is never counted toward a package's daily usage.
     */
    fun onScreenOff(nowElapsedMillis: Long) {
        synchronized(lock) {
            val prev = activeForegroundPackage
            if (prev != null) {
                freezeForegroundLocked(prev, nowElapsedMillis)
            }
        }
    }

    /**
     * Returns the cached daily usage for [packageName], extrapolating with [nowElapsedMillis]
     * if [packageName] is currently in the foreground. Returns `0L` on a cold miss or day rollover.
     */
    fun getEstimatedUsedMillis(
        packageName: String,
        nowElapsedMillis: Long,
        currentMidnightMillis: Long,
    ): Long {
        synchronized(lock) {
            val entry = entries[packageName] ?: return 0L
            if (entry.dayMidnightMillis != currentMidnightMillis) {
                return 0L
            }
            if (!entry.inForeground) {
                return entry.baseUsedMillis.coerceAtLeast(0L)
            }
            val extra = (nowElapsedMillis - entry.foregroundSinceElapsedMillis).coerceAtLeast(0L)
            return (entry.baseUsedMillis + extra).coerceAtLeast(0L)
        }
    }

    /**
     * Returns `true` when [packageName] has no cached entry for [currentMidnightMillis],
     * the monotonic clock reset across a reboot, or the entry is older than [cacheTtlMillis].
     */
    fun needsRefresh(
        packageName: String,
        nowElapsedMillis: Long,
        currentMidnightMillis: Long,
    ): Boolean {
        synchronized(lock) {
            val entry = entries[packageName] ?: return true
            if (entry.dayMidnightMillis != currentMidnightMillis) return true
            if (nowElapsedMillis < entry.fetchedElapsedMillis) return true
            return (nowElapsedMillis - entry.fetchedElapsedMillis) >= cacheTtlMillis
        }
    }

    /**
     * Records an authoritative background `UsageStatsManager` query result.
     */
    fun updateFromQuery(
        packageName: String,
        queriedUsedMillis: Long,
        queryElapsedMillis: Long,
        dayMidnightMillis: Long,
        isCurrentlyForeground: Boolean = activeForegroundPackage == packageName,
    ) {
        synchronized(lock) {
            entries[packageName] = Entry(
                baseUsedMillis = queriedUsedMillis.coerceAtLeast(0L),
                fetchedElapsedMillis = queryElapsedMillis,
                dayMidnightMillis = dayMidnightMillis,
                inForeground = isCurrentlyForeground,
                foregroundSinceElapsedMillis = queryElapsedMillis,
            )
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            activeForegroundPackage = null
        }
    }

    private fun freezeForegroundLocked(packageName: String, nowElapsedMillis: Long) {
        val entry = entries[packageName] ?: return
        if (!entry.inForeground) return
        val extra = (nowElapsedMillis - entry.foregroundSinceElapsedMillis).coerceAtLeast(0L)
        entries[packageName] = entry.copy(
            baseUsedMillis = (entry.baseUsedMillis + extra).coerceAtLeast(0L),
            inForeground = false,
            foregroundSinceElapsedMillis = nowElapsedMillis,
        )
    }

    companion object {
        /** 7.5s cache TTL (within the 5-10s budget) before background UsageStats refresh. */
        const val DEFAULT_CACHE_TTL_MS: Long = 7_500L
    }
}
