package com.example.service

import com.example.data.AppRule
import com.example.data.AppRuleMode
import java.util.ArrayDeque
import java.util.Locale

/**
 * Lightweight tree-node interface hiding `AccessibilityNodeInfo` so address bar extraction
 * can be thoroughly unit-tested on the JVM with fake nodes.
 */
interface WebNode {
    val viewIdResourceName: String?
    val text: CharSequence?
    val contentDescription: CharSequence?
        get() = null
    val isEditable: Boolean
    val isPassword: Boolean
    val childCount: Int
    fun getChild(index: Int): WebNode?
    fun release() {}
}

enum class SettingsScanOutcome {
    ALLOWED,
    PROTECTED_LABEL_MATCHED,
    UNREADABLE,
}

enum class SettingsBlockAction {
    BACK,
    HOME,
    WAIT,
}

/**
 * Escalates a targeted Settings match from `GLOBAL_ACTION_BACK` to `GLOBAL_ACTION_HOME`
 * if a match is still detected within [escalationWindowMs] (default 2000 ms), after a brief
 * [backSettleDelayMs] grace window so outgoing transition events do not immediately trigger HOME.
 */
class SettingsBlockEscalator(
    private val escalationWindowMs: Long = 2_000L,
    private val backSettleDelayMs: Long = 300L,
    private val homeCooldownMs: Long = 1_000L,
) {
    private var lastBackElapsedMs: Long = -1L
    private var lastHomeElapsedMs: Long = -1L

    fun onMatch(nowElapsedMs: Long): SettingsBlockAction {
        if (lastHomeElapsedMs >= 0L && (nowElapsedMs - lastHomeElapsedMs) in 0L until homeCooldownMs) {
            return SettingsBlockAction.WAIT
        }
        if (lastBackElapsedMs >= 0L) {
            val elapsedSinceBack = nowElapsedMs - lastBackElapsedMs
            if (elapsedSinceBack in 0L until backSettleDelayMs) {
                return SettingsBlockAction.WAIT
            }
            if (elapsedSinceBack in backSettleDelayMs..escalationWindowMs) {
                lastBackElapsedMs = -1L
                lastHomeElapsedMs = nowElapsedMs
                return SettingsBlockAction.HOME
            }
        }
        lastBackElapsedMs = nowElapsedMs
        return SettingsBlockAction.BACK
    }

    fun onAllowed() {
        lastBackElapsedMs = -1L
    }

    fun reset() {
        lastBackElapsedMs = -1L
        lastHomeElapsedMs = -1L
    }
}

data class AddressBarExtractionResult(
    val addressBarFound: Boolean,
    val host: String?,
)

enum class WebBlockSource {
    NONE,
    APP_RULE_BLOCKED,
    APP_RULE_DAILY_LIMIT_REACHED,
    CUSTOM_DOMAIN,
}

data class WebBlockDecision(
    val shouldBlock: Boolean,
    val source: WebBlockSource = WebBlockSource.NONE,
    val matchedDomain: String? = null,
    val matchedAppPackage: String? = null,
    val limitMinutes: Int? = null,
    val usedMillisToday: Long = 0L,
)

data class BrowserDetectionStatus(
    val packageName: String,
    val addressBarDetected: Boolean,
    val lastDetectedAtMillis: Long?,
)

/**
 * Pure, unit-testable engine for Website guard:
 * - Built-in app-package-to-domains map
 * - Known browser packages & address bar view IDs
 * - URL normalization & dot-boundary suffix domain matching
 * - Bounded, password-safe address bar extraction over [WebNode]
 * - Website blocking decision (master switch, BLOCKED app rules, DAILY_LIMIT app rules, custom domains)
 */
object WebGuardEngine {

    const val MAX_TREE_DEPTH: Int = 24
    const val MAX_TRAVERSED_NODES: Int = 800
    const val SETTINGS_SCAN_MAX_DEPTH: Int = 24
    const val SETTINGS_SCAN_MAX_NODES: Int = 600

    val KNOWN_BROWSER_PACKAGES: Set<String> = linkedSetOf(
        "com.android.chrome",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "com.sec.android.app.sbrowser",
        "com.brave.browser",
        "com.microsoft.emmx",
        "com.opera.browser",
        "com.duckduckgo.mobile.android",
        "com.vivaldi.browser",
        "com.kiwibrowser.browser",
    )

    /**
     * Single constant mapping blocked app packages to their built-in website domains.
     */
    val BUILTIN_APP_WEBSITE_DOMAINS: Map<String, List<String>> = mapOf(
        "com.google.android.youtube" to listOf("youtube.com", "youtu.be"),
        "com.instagram.android" to listOf("instagram.com", "instagr.am"),
        "com.facebook.katana" to listOf("facebook.com", "fb.com", "fb.watch"),
        "com.facebook.lite" to listOf("facebook.com", "fb.com", "fb.watch"),
        "com.twitter.android" to listOf("x.com", "twitter.com", "t.co"),
        "com.snapchat.android" to listOf("snapchat.com"),
        "com.zhiliaoapp.musically" to listOf("tiktok.com"),
        "com.ss.android.ugc.trill" to listOf("tiktok.com"),
    )

    /**
     * Known address bar view resource IDs per browser package.
     */
    val BROWSER_ADDRESS_BAR_VIEW_IDS: Map<String, List<String>> = mapOf(
        "com.android.chrome" to listOf("url_bar"),
        "org.mozilla.firefox" to listOf("mozac_browser_toolbar_url_view", "url_bar_title"),
        "org.mozilla.firefox_beta" to listOf("mozac_browser_toolbar_url_view", "url_bar_title"),
        "org.mozilla.fenix" to listOf("mozac_browser_toolbar_url_view", "url_bar_title"),
        "com.sec.android.app.sbrowser" to listOf("location_bar_edit_text"),
        "com.brave.browser" to listOf("url_bar"),
        "com.microsoft.emmx" to listOf("url_bar"),
        "com.opera.browser" to listOf("url_field"),
        "com.duckduckgo.mobile.android" to listOf("omnibarTextInput"),
        "com.vivaldi.browser" to listOf("url_bar"),
        "com.kiwibrowser.browser" to listOf("url_bar"),
    )

    private val STRIPPED_SUBDOMAIN_PREFIXES: List<String> = listOf("www.", "m.", "mobile.")

    fun builtInDomainsForPackage(packageName: String): List<String> {
        return BUILTIN_APP_WEBSITE_DOMAINS[packageName].orEmpty()
    }

    /**
     * Normalizes a raw URL or domain string into a clean lowercase host:
     * - Trims and lowercases
     * - Strips `http://` / `https://` scheme (rejects non-web schemes such as `chrome://`, `about:`, `javascript:`)
     * - Strips userinfo (`user@`), path (`/`), port (`:`), query (`?`), fragment (`#`)
     * - Repeatedly strips leading `www.`, `m.`, `mobile.`
     * - Validates dot-separated hostname labels so non-domain text (search queries, numbers) returns `null`
     */
    fun normalizeHost(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim().lowercase(Locale.US)
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null

        var remainder = trimmed
        val schemeIdx = remainder.indexOf("://")
        if (schemeIdx >= 0) {
            val scheme = remainder.substring(0, schemeIdx)
            if (scheme != "http" && scheme != "https") return null
            remainder = remainder.substring(schemeIdx + 3)
        } else {
            // Reject non-URL schemes such as "about:blank", "javascript:...", "mailto:..."
            val colonIdx = remainder.indexOf(':')
            if (colonIdx >= 0) {
                val beforeColon = remainder.substring(0, colonIdx)
                val afterColon = remainder.substring(colonIdx + 1)
                val looksLikePort = afterColon.isNotEmpty() &&
                    afterColon.takeWhile { it != '/' && it != '?' && it != '#' }.all { it.isDigit() }
                if (!looksLikePort && !beforeColon.contains('.')) {
                    return null
                }
            }
        }

        // Take authority before / ? #
        val endAuthority = remainder.indexOfAny(charArrayOf('/', '?', '#'))
        var authority = if (endAuthority >= 0) remainder.substring(0, endAuthority) else remainder
        if (authority.isEmpty()) return null

        // Strip optional userinfo (user:pass@host)
        val atIdx = authority.lastIndexOf('@')
        if (atIdx >= 0) {
            authority = authority.substring(atIdx + 1)
        }

        // Strip optional :port (IPv6 brackets are not domain names)
        if (authority.startsWith("[")) return null
        val portColon = authority.indexOf(':')
        var host = if (portColon >= 0) authority.substring(0, portColon) else authority

        // Strip trailing dots (FQDN)
        while (host.endsWith('.')) {
            host = host.dropLast(1)
        }
        if (host.isEmpty()) return null

        // Strip leading www., m., mobile. repeatedly (e.g. www.m.youtube.com -> youtube.com)
        var stripped = true
        while (stripped) {
            stripped = false
            for (prefix in STRIPPED_SUBDOMAIN_PREFIXES) {
                if (host.startsWith(prefix) && host.length > prefix.length) {
                    val candidate = host.substring(prefix.length)
                    if (candidate.contains('.')) {
                        host = candidate
                        stripped = true
                        break
                    }
                }
            }
        }

        if (!isValidHostName(host)) return null
        return host
    }

    fun normalizeDomainInput(raw: String?): String? = normalizeHost(raw)

    private fun isValidHostName(host: String): Boolean {
        if (host.length > 253 || !host.contains('.')) return false
        if (host.startsWith('.') || host.endsWith('.')) return false
        val labels = host.split('.')
        if (labels.size < 2) return false
        for (label in labels) {
            if (label.isEmpty() || label.length > 63) return false
            if (label.startsWith('-') || label.endsWith('-')) return false
            if (!label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }) return false
        }
        val tld = labels.last()
        // Reject purely numeric TLDs (e.g., "1.5" or IPv4) and single-char TLDs
        if (tld.length < 2 || tld.all { it.isDigit() }) return false
        return true
    }

    /**
     * Dot-boundary suffix match: `host == d || host.endsWith(".$d")`.
     * Ensures `"linux.com"` does NOT match `"x.com"` and `"notyoutube.com"` does NOT match `"youtube.com"`.
     */
    fun matchesDomain(rawHost: String?, rawBlockedDomain: String?): Boolean {
        val host = normalizeHost(rawHost) ?: return false
        val domain = normalizeHost(rawBlockedDomain) ?: return false
        return host == domain || host.endsWith(".$domain")
    }

    /**
     * Fast-path check for whether any website could possibly be blocked right now.
     * Used to skip address bar scanning entirely when App blocking is off or no rules/domains exist.
     */
    fun hasAnyBlockableDomain(
        appBlockingEnabled: Boolean,
        appRulesByPackage: Map<String, AppRule>,
        customBlockedDomains: Collection<String>,
    ): Boolean {
        if (!appBlockingEnabled) return false
        if (customBlockedDomains.any { normalizeHost(it) != null }) return true
        return appRulesByPackage.values.any { rule ->
            rule.blockWebsite && BUILTIN_APP_WEBSITE_DOMAINS[rule.packageName]?.isNotEmpty() == true
        }
    }

    /**
     * Pure blocking decision for a detected browser URL/host.
     *
     * A domain is blocked when [appBlockingEnabled] is `true` and ANY of the following holds:
     * 1. An app rule for that app is [AppRuleMode.BLOCKED] and `blockWebsite == true`.
     * 2. An app rule for that app is [AppRuleMode.DAILY_LIMIT], its daily limit has been reached
     *    today (via [usedTodayMillisProvider]), and `blockWebsite == true`.
     * 3. The domain matches any entry in [customBlockedDomains].
     *
     * Applies even when the browser is on the focus allowlist. Web time never counts toward any daily limit.
     */
    fun evaluateWebsiteBlock(
        rawUrlOrHost: String?,
        appBlockingEnabled: Boolean,
        appRulesByPackage: Map<String, AppRule>,
        customBlockedDomains: Collection<String>,
        usedTodayMillisProvider: (String) -> Long = { 0L },
    ): WebBlockDecision {
        if (!appBlockingEnabled) {
            return WebBlockDecision(shouldBlock = false, source = WebBlockSource.NONE)
        }
        val host = normalizeHost(rawUrlOrHost)
            ?: return WebBlockDecision(shouldBlock = false, source = WebBlockSource.NONE)

        // 1 & 2: Built-in domains linked to BLOCKED or DAILY_LIMIT app rules with blockWebsite = true
        for ((packageName, rule) in appRulesByPackage) {
            if (!rule.blockWebsite) continue
            val mappedDomains = BUILTIN_APP_WEBSITE_DOMAINS[packageName] ?: continue
            val matchedDomain = mappedDomains.firstOrNull { domain ->
                host == domain || host.endsWith(".$domain")
            } ?: continue

            when (rule.mode) {
                AppRuleMode.BLOCKED -> {
                    return WebBlockDecision(
                        shouldBlock = true,
                        source = WebBlockSource.APP_RULE_BLOCKED,
                        matchedDomain = matchedDomain,
                        matchedAppPackage = packageName,
                    )
                }
                AppRuleMode.DAILY_LIMIT -> {
                    val usedMillis = usedTodayMillisProvider(packageName)
                    if (AppRulePolicyEngine.isDailyLimitReached(usedMillis, rule.limitMinutes)) {
                        return WebBlockDecision(
                            shouldBlock = true,
                            source = WebBlockSource.APP_RULE_DAILY_LIMIT_REACHED,
                            matchedDomain = matchedDomain,
                            matchedAppPackage = packageName,
                            limitMinutes = rule.limitMinutes,
                            usedMillisToday = usedMillis,
                        )
                    }
                }
            }
        }

        // 3: Custom blocked domains
        for (rawCustom in customBlockedDomains) {
            val normalizedCustom = normalizeHost(rawCustom) ?: continue
            if (host == normalizedCustom || host.endsWith(".$normalizedCustom")) {
                return WebBlockDecision(
                    shouldBlock = true,
                    source = WebBlockSource.CUSTOM_DOMAIN,
                    matchedDomain = normalizedCustom,
                )
            }
        }

        return WebBlockDecision(shouldBlock = false, source = WebBlockSource.NONE)
    }

    /**
     * Extracts the browser address bar host from [root] with:
     * - Per-browser known view ID matching first
     * - Fallback to the first editable non-password node whose text parses as a valid host
     * - Password node skipping
     * - Strict depth limit ([maxDepth]) and visited-node cap ([maxNodes] = 800)
     */
    fun extractAddressBarHost(
        root: WebNode?,
        browserPackage: String,
        maxDepth: Int = MAX_TREE_DEPTH,
        maxNodes: Int = MAX_TRAVERSED_NODES,
    ): AddressBarExtractionResult {
        if (root == null) {
            return AddressBarExtractionResult(addressBarFound = false, host = null)
        }
        val knownIds = BROWSER_ADDRESS_BAR_VIEW_IDS[browserPackage].orEmpty()
        var visited = 0
        var fallbackEditableHost: String? = null

        data class QueueItem(val node: WebNode, val depth: Int, val ownedByTraversal: Boolean)

        val queue = ArrayDeque<QueueItem>()
        queue.add(QueueItem(root, depth = 0, ownedByTraversal = false))

        try {
            while (queue.isNotEmpty() && visited < maxNodes) {
                val item = queue.removeFirst()
                val node = item.node
                visited++

                try {
                    if (node.isPassword) {
                        continue
                    }

                    val viewId = node.viewIdResourceName
                    if (knownIds.isNotEmpty() && matchesAnyKnownViewId(viewId, browserPackage, knownIds)) {
                        val host = normalizeHost(node.text?.toString())
                        return AddressBarExtractionResult(addressBarFound = true, host = host)
                    }

                    if (fallbackEditableHost == null && node.isEditable) {
                        val candidateHost = normalizeHost(node.text?.toString())
                        if (candidateHost != null) {
                            fallbackEditableHost = candidateHost
                        }
                    }

                    if (item.depth < maxDepth && visited + queue.size < maxNodes) {
                        val count = node.childCount.coerceAtLeast(0)
                        for (i in 0 until count) {
                            if (visited + queue.size >= maxNodes) break
                            val child = node.getChild(i) ?: continue
                            queue.addLast(QueueItem(child, depth = item.depth + 1, ownedByTraversal = true))
                        }
                    }
                } finally {
                    if (item.ownedByTraversal) {
                        node.release()
                    }
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                val remaining = queue.removeFirst()
                if (remaining.ownedByTraversal) {
                    remaining.node.release()
                }
            }
        }

        return if (fallbackEditableHost != null) {
            AddressBarExtractionResult(addressBarFound = true, host = fallbackEditableHost)
        } else {
            AddressBarExtractionResult(addressBarFound = false, host = null)
        }
    }

    /**
     * Computes the `AccessibilityServiceInfo.packageNames` set for [WebGuardService]:
     * adds [settingsPackages] while a targeted Time Lock is active, and removes them otherwise.
     */
    fun computeMonitoredPackages(
        browserPackages: Set<String>,
        settingsPackages: Set<String>,
        includeSettings: Boolean,
    ): Set<String> {
        if (!includeSettings) return browserPackages.toSet()
        return linkedSetOf<String>().apply {
            addAll(browserPackages)
            addAll(settingsPackages)
        }
    }

    /**
     * Scans a Settings window node tree for any node whose `text` or `contentDescription`
     * contains any entry of [protectedLabels] (case-insensitively), bounded by [maxDepth] (24)
     * and [maxNodes] (600).
     *
     * - Returns [SettingsScanOutcome.UNREADABLE] if [root] is `null` or reading the tree throws
     *   (fail-closed).
     * - Never stores, logs, or returns any text from the screen.
     */
    fun scanSettingsWindowForProtectedLabels(
        root: WebNode?,
        protectedLabels: Collection<String>,
        maxDepth: Int = SETTINGS_SCAN_MAX_DEPTH,
        maxNodes: Int = SETTINGS_SCAN_MAX_NODES,
    ): SettingsScanOutcome {
        if (root == null) return SettingsScanOutcome.UNREADABLE
        val cleanLabels = protectedLabels
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        var visited = 0

        data class QueueItem(val node: WebNode, val depth: Int, val ownedByTraversal: Boolean)

        val queue = ArrayDeque<QueueItem>()
        queue.add(QueueItem(root, depth = 0, ownedByTraversal = false))

        return try {
            while (queue.isNotEmpty() && visited < maxNodes) {
                val item = queue.removeFirst()
                val node = item.node
                visited++

                try {
                    if (node.isPassword) {
                        continue
                    }

                    if (cleanLabels.isNotEmpty()) {
                        val nodeText = node.text?.toString()
                        if (!nodeText.isNullOrEmpty() &&
                            cleanLabels.any { label -> nodeText.contains(label, ignoreCase = true) }
                        ) {
                            return SettingsScanOutcome.PROTECTED_LABEL_MATCHED
                        }

                        val nodeDesc = node.contentDescription?.toString()
                        if (!nodeDesc.isNullOrEmpty() &&
                            cleanLabels.any { label -> nodeDesc.contains(label, ignoreCase = true) }
                        ) {
                            return SettingsScanOutcome.PROTECTED_LABEL_MATCHED
                        }
                    }

                    if (item.depth < maxDepth && visited + queue.size < maxNodes) {
                        val count = node.childCount.coerceAtLeast(0)
                        for (i in 0 until count) {
                            if (visited + queue.size >= maxNodes) break
                            val child = node.getChild(i) ?: continue
                            queue.addLast(QueueItem(child, depth = item.depth + 1, ownedByTraversal = true))
                        }
                    }
                } finally {
                    if (item.ownedByTraversal) {
                        runCatching { node.release() }
                    }
                }
            }
            SettingsScanOutcome.ALLOWED
        } catch (_: Throwable) {
            SettingsScanOutcome.UNREADABLE
        } finally {
            while (queue.isNotEmpty()) {
                val remaining = queue.removeFirst()
                if (remaining.ownedByTraversal) {
                    runCatching { remaining.node.release() }
                }
            }
        }
    }

    private fun matchesAnyKnownViewId(
        viewIdResourceName: String?,
        browserPackage: String,
        knownIds: List<String>,
    ): Boolean {
        if (viewIdResourceName.isNullOrBlank()) return false
        return knownIds.any { shortId ->
            viewIdResourceName == "$browserPackage:id/$shortId" ||
                viewIdResourceName.endsWith(":id/$shortId") ||
                viewIdResourceName == shortId
        }
    }
}
