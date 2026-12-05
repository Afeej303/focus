package com.example

import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.data.FocusPreferences
import com.example.service.AppRulePolicyEngine
import com.example.service.BlockReason
import com.example.service.FocusGuardEvaluator
import com.example.service.ScanSchedulerHandler
import com.example.service.SettingsBlockAction
import com.example.service.SettingsBlockEscalator
import com.example.service.SettingsScanOutcome
import com.example.service.TimeLockEngine
import com.example.service.WebBlockSource
import com.example.service.WebGuardEngine
import com.example.service.WebGuardScanThrottle
import com.example.service.WebNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebGuardUnitTest {

    private class FakeWebNode(
        override val viewIdResourceName: String? = null,
        override val text: CharSequence? = null,
        override val contentDescription: CharSequence? = null,
        override val isEditable: Boolean = false,
        override val isPassword: Boolean = false,
        private val children: List<FakeWebNode> = emptyList(),
    ) : WebNode {
        var releaseCount: Int = 0
            private set

        override val childCount: Int
            get() = children.size

        override fun getChild(index: Int): WebNode? = children.getOrNull(index)

        override fun release() {
            releaseCount++
        }
    }

    // -------------------------------------------------------------------------
    // 1. URL Normalization & Domain Matching
    // -------------------------------------------------------------------------

    @Test
    fun normalizeHost_stripsSchemesSubdomainsPortsPathsQueriesAndFragments() {
        assertEquals("youtube.com", WebGuardEngine.normalizeHost("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("youtube.com", WebGuardEngine.normalizeHost("http://M.YOUTUBE.COM:443/watch/abc?x=1#top"))
        assertEquals("x.com", WebGuardEngine.normalizeHost("mobile.x.com/home"))
        assertEquals("reddit.com", WebGuardEngine.normalizeHost("https://user:pass@www.reddit.com:8443/r/android/"))
        assertEquals("old.reddit.com", WebGuardEngine.normalizeHost("https://old.reddit.com/r/kotlin"))
        assertEquals("youtu.be", WebGuardEngine.normalizeHost("youtu.be/abc123"))
        assertEquals("instagram.com", WebGuardEngine.normalizeHost("  www.Instagram.com.  "))
    }

    @Test
    fun normalizeHost_rejectsNonWebSchemesSearchQueriesAndInvalidHosts() {
        assertNull(WebGuardEngine.normalizeHost("chrome://settings"))
        assertNull(WebGuardEngine.normalizeHost("about:blank"))
        assertNull(WebGuardEngine.normalizeHost("javascript:alert(1)"))
        assertNull(WebGuardEngine.normalizeHost("file:///sdcard/index.html"))
        assertNull(WebGuardEngine.normalizeHost("content://com.android.browser/1"))
        assertNull(WebGuardEngine.normalizeHost("intent://scan/#Intent;end"))
        assertNull(WebGuardEngine.normalizeHost("youtube tutorial videos"))
        assertNull(WebGuardEngine.normalizeHost("localhost"))
        assertNull(WebGuardEngine.normalizeHost("youtube"))
        assertNull(WebGuardEngine.normalizeHost(""))
        assertNull(WebGuardEngine.normalizeHost("   "))
        assertNull(WebGuardEngine.normalizeHost("https://-bad.example.com"))
        assertNull(WebGuardEngine.normalizeHost("https://example..com"))
    }

    @Test
    fun matchesDomain_usesStrictDotBoundaryAndRejectsLookalikes() {
        // Exact & subdomain matches
        assertTrue(WebGuardEngine.matchesDomain("youtube.com", "youtube.com"))
        assertTrue(WebGuardEngine.matchesDomain("music.youtube.com", "youtube.com"))
        assertTrue(WebGuardEngine.matchesDomain("studio.youtube.com", "youtube.com"))
        assertTrue(WebGuardEngine.matchesDomain("x.com", "x.com"))
        assertTrue(WebGuardEngine.matchesDomain("api.x.com", "x.com"))
        assertTrue(WebGuardEngine.matchesDomain("old.reddit.com", "reddit.com"))

        // Lookalike / substring non-matches MUST be false
        assertFalse(WebGuardEngine.matchesDomain("linux.com", "x.com"))
        assertFalse(WebGuardEngine.matchesDomain("box.com", "x.com"))
        assertFalse(WebGuardEngine.matchesDomain("notyoutube.com", "youtube.com"))
        assertFalse(WebGuardEngine.matchesDomain("youtube.com.evil.org", "youtube.com"))
        assertFalse(WebGuardEngine.matchesDomain("subreddit.com", "reddit.com"))
        assertFalse(WebGuardEngine.matchesDomain("myfacebook.com", "facebook.com"))
    }

    // -------------------------------------------------------------------------
    // 2. Address Bar Extraction with Fake Node Trees
    // -------------------------------------------------------------------------

    @Test
    fun extractAddressBarHost_readsKnownBrowserViewIds() {
        val chromeRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(
                    viewIdResourceName = "com.android.chrome:id/url_bar",
                    text = "m.youtube.com/watch?v=123",
                    isEditable = true,
                ),
            ),
        )
        val chromeResult = WebGuardEngine.extractAddressBarHost(chromeRoot, "com.android.chrome")
        assertTrue(chromeResult.addressBarFound)
        assertEquals("youtube.com", chromeResult.host)

        val firefoxRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(
                    viewIdResourceName = "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
                    text = "https://www.reddit.com/r/android",
                    isEditable = false,
                ),
            ),
        )
        val firefoxResult = WebGuardEngine.extractAddressBarHost(firefoxRoot, "org.mozilla.firefox")
        assertTrue(firefoxResult.addressBarFound)
        assertEquals("reddit.com", firefoxResult.host)

        val samsungRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(
                    viewIdResourceName = "com.sec.android.app.sbrowser:id/location_bar_edit_text",
                    text = "mobile.x.com/explore",
                    isEditable = true,
                ),
            ),
        )
        val samsungResult = WebGuardEngine.extractAddressBarHost(samsungRoot, "com.sec.android.app.sbrowser")
        assertTrue(samsungResult.addressBarFound)
        assertEquals("x.com", samsungResult.host)

        val operaRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(
                    viewIdResourceName = "com.opera.browser:id/url_field",
                    text = "facebook.com/groups",
                    isEditable = true,
                ),
            ),
        )
        val operaResult = WebGuardEngine.extractAddressBarHost(operaRoot, "com.opera.browser")
        assertTrue(operaResult.addressBarFound)
        assertEquals("facebook.com", operaResult.host)

        val ddgRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(
                    viewIdResourceName = "com.duckduckgo.mobile.android:id/omnibarTextInput",
                    text = "https://instagram.com/explore",
                    isEditable = true,
                ),
            ),
        )
        val ddgResult = WebGuardEngine.extractAddressBarHost(ddgRoot, "com.duckduckgo.mobile.android")
        assertTrue(ddgResult.addressBarFound)
        assertEquals("instagram.com", ddgResult.host)
    }

    @Test
    fun extractAddressBarHost_usesFallbackEditableNodeAndSkipsPasswords() {
        val passwordNode = FakeWebNode(
            text = "youtube.com",
            isEditable = true,
            isPassword = true,
        )
        val nonEditableNode = FakeWebNode(
            text = "instagram.com",
            isEditable = false,
            isPassword = false,
        )
        val editableUrlNode = FakeWebNode(
            text = "https://www.tiktok.com/@creator",
            isEditable = true,
            isPassword = false,
        )
        val root = FakeWebNode(
            children = listOf(passwordNode, nonEditableNode, editableUrlNode),
        )

        val result = WebGuardEngine.extractAddressBarHost(root, "com.custom.browser")
        assertTrue(result.addressBarFound)
        assertEquals("tiktok.com", result.host)
        assertTrue("Child nodes should be released after traversal", passwordNode.releaseCount > 0)
        assertTrue("Child nodes should be released after traversal", editableUrlNode.releaseCount > 0)
    }

    @Test
    fun extractAddressBarHost_passwordOnlyTreeReturnsNotDetected() {
        val root = FakeWebNode(
            children = listOf(
                FakeWebNode(
                    viewIdResourceName = "com.android.chrome:id/url_bar",
                    text = "youtube.com",
                    isEditable = true,
                    isPassword = true,
                ),
                FakeWebNode(
                    text = "reddit.com",
                    isEditable = true,
                    isPassword = true,
                ),
            ),
        )
        val result = WebGuardEngine.extractAddressBarHost(root, "com.android.chrome")
        assertFalse(result.addressBarFound)
        assertNull(result.host)
    }

    @Test
    fun extractAddressBarHost_nonHostTextInKnownBarMarksDetectedWithNullHost() {
        val root = FakeWebNode(
            children = listOf(
                FakeWebNode(
                    viewIdResourceName = "com.android.chrome:id/url_bar",
                    text = "chrome://newtab",
                    isEditable = true,
                ),
            ),
        )
        val result = WebGuardEngine.extractAddressBarHost(root, "com.android.chrome")
        assertTrue(result.addressBarFound)
        assertNull(result.host)
    }

    @Test
    fun extractAddressBarHost_respectsDepthAndNodeCaps() {
        // Build a chain deeper than MAX_TREE_DEPTH (24) with target at depth 30
        var deepest = FakeWebNode(text = "youtube.com", isEditable = true)
        repeat(30) {
            deepest = FakeWebNode(children = listOf(deepest))
        }
        val deepResult = WebGuardEngine.extractAddressBarHost(deepest, "com.unknown.browser")
        assertFalse("Nodes beyond MAX_TREE_DEPTH should not be traversed", deepResult.addressBarFound)
        assertNull(deepResult.host)

        // Build > 800 sibling nodes with target after node 850
        val manyChildren = List(850) { FakeWebNode(text = "plain label $it", isEditable = false) } +
            FakeWebNode(text = "reddit.com", isEditable = true)
        val wideRoot = FakeWebNode(children = manyChildren)
        val wideResult = WebGuardEngine.extractAddressBarHost(wideRoot, "com.unknown.browser")
        assertFalse("Traversal must stop at MAX_TRAVERSED_NODES (800)", wideResult.addressBarFound)
        assertNull(wideResult.host)
    }

    // -------------------------------------------------------------------------
    // 3. Website Blocking Decisions
    // -------------------------------------------------------------------------

    @Test
    fun evaluateWebsiteBlock_blocksYouTubeSiteForBlockedAppRuleAndRespectsBlockWebsiteFlag() {
        val youtubeBlockedOn = mapOf(
            "com.google.android.youtube" to AppRule(
                packageName = "com.google.android.youtube",
                mode = AppRuleMode.BLOCKED,
                limitMinutes = 0,
                blockWebsite = true,
            ),
        )
        val blockedDecision = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "music.youtube.com",
            appBlockingEnabled = true,
            appRulesByPackage = youtubeBlockedOn,
            customBlockedDomains = emptySet(),
        )
        assertTrue(blockedDecision.shouldBlock)
        assertEquals(WebBlockSource.APP_RULE_BLOCKED, blockedDecision.source)
        assertEquals("youtube.com", blockedDecision.matchedDomain)
        assertEquals("com.google.android.youtube", blockedDecision.matchedAppPackage)

        // Short domain youtu.be also maps to YouTube
        val shortUrlDecision = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "youtu.be",
            appBlockingEnabled = true,
            appRulesByPackage = youtubeBlockedOn,
            customBlockedDomains = emptySet(),
        )
        assertTrue(shortUrlDecision.shouldBlock)
        assertEquals("youtu.be", shortUrlDecision.matchedDomain)

        // Turning blockWebsite off allows youtube.com
        val youtubeBlockedOff = mapOf(
            "com.google.android.youtube" to AppRule(
                packageName = "com.google.android.youtube",
                mode = AppRuleMode.BLOCKED,
                limitMinutes = 0,
                blockWebsite = false,
            ),
        )
        val allowedDecision = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "youtube.com",
            appBlockingEnabled = true,
            appRulesByPackage = youtubeBlockedOff,
            customBlockedDomains = emptySet(),
        )
        assertFalse(allowedDecision.shouldBlock)
    }

    @Test
    fun evaluateWebsiteBlock_dailyLimitRuleBlocksSiteOnlyWhenLimitReachedAndBlockWebsiteOn() {
        val igDailyLimit = mapOf(
            "com.instagram.android" to AppRule(
                packageName = "com.instagram.android",
                mode = AppRuleMode.DAILY_LIMIT,
                limitMinutes = 30,
                blockWebsite = true,
            ),
        )

        // Under limit (15 min) -> allowed
        val underLimit = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "instagram.com",
            appBlockingEnabled = true,
            appRulesByPackage = igDailyLimit,
            customBlockedDomains = emptySet(),
            usedTodayMillisProvider = { pkg -> if (pkg == "com.instagram.android") 15 * 60_000L else 0L },
        )
        assertFalse(underLimit.shouldBlock)

        // Limit reached (30 min) -> blocked
        val atLimit = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "instagram.com",
            appBlockingEnabled = true,
            appRulesByPackage = igDailyLimit,
            customBlockedDomains = emptySet(),
            usedTodayMillisProvider = { pkg -> if (pkg == "com.instagram.android") 30 * 60_000L else 0L },
        )
        assertTrue(atLimit.shouldBlock)
        assertEquals(WebBlockSource.APP_RULE_DAILY_LIMIT_REACHED, atLimit.source)
        assertEquals("instagram.com", atLimit.matchedDomain)
        assertEquals(30, atLimit.limitMinutes)
        assertEquals(30 * 60_000L, atLimit.usedMillisToday)

        // Limit reached with blockWebsite = false -> allowed
        val igDailyLimitWebOff = mapOf(
            "com.instagram.android" to AppRule(
                packageName = "com.instagram.android",
                mode = AppRuleMode.DAILY_LIMIT,
                limitMinutes = 30,
                blockWebsite = false,
            ),
        )
        val webOffDecision = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "instagram.com",
            appBlockingEnabled = true,
            appRulesByPackage = igDailyLimitWebOff,
            customBlockedDomains = emptySet(),
            usedTodayMillisProvider = { pkg -> if (pkg == "com.instagram.android") 45 * 60_000L else 0L },
        )
        assertFalse(webOffDecision.shouldBlock)
    }

    @Test
    fun evaluateWebsiteBlock_customDomainsAndMasterSwitchOff() {
        val customDomains = setOf("reddit.com", "news.ycombinator.com")

        val blocked = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "old.reddit.com",
            appBlockingEnabled = true,
            appRulesByPackage = emptyMap(),
            customBlockedDomains = customDomains,
        )
        assertTrue(blocked.shouldBlock)
        assertEquals(WebBlockSource.CUSTOM_DOMAIN, blocked.source)
        assertEquals("reddit.com", blocked.matchedDomain)

        val lookalike = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "subreddit.com",
            appBlockingEnabled = true,
            appRulesByPackage = emptyMap(),
            customBlockedDomains = customDomains,
        )
        assertFalse(lookalike.shouldBlock)

        // Master switch OFF allows both custom domains and app-derived domains
        val ytRule = mapOf(
            "com.google.android.youtube" to AppRule("com.google.android.youtube", AppRuleMode.BLOCKED, 0, true),
        )
        val masterOffCustom = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "reddit.com",
            appBlockingEnabled = false,
            appRulesByPackage = ytRule,
            customBlockedDomains = customDomains,
        )
        assertFalse(masterOffCustom.shouldBlock)

        val masterOffYoutube = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = "youtube.com",
            appBlockingEnabled = false,
            appRulesByPackage = ytRule,
            customBlockedDomains = customDomains,
        )
        assertFalse(masterOffYoutube.shouldBlock)
    }

    @Test
    fun hasAnyBlockableDomain_fastPathChecksRulesAndSwitch() {
        val ytOn = mapOf(
            "com.google.android.youtube" to AppRule("com.google.android.youtube", AppRuleMode.BLOCKED, 0, true),
        )
        val ytOff = mapOf(
            "com.google.android.youtube" to AppRule("com.google.android.youtube", AppRuleMode.BLOCKED, 0, false),
        )
        val unknownAppOn = mapOf(
            "com.example.unmapped" to AppRule("com.example.unmapped", AppRuleMode.BLOCKED, 0, true),
        )

        assertFalse(WebGuardEngine.hasAnyBlockableDomain(false, ytOn, setOf("reddit.com")))
        assertFalse(WebGuardEngine.hasAnyBlockableDomain(true, emptyMap(), emptySet()))
        assertFalse(WebGuardEngine.hasAnyBlockableDomain(true, ytOff, emptySet()))
        assertFalse(WebGuardEngine.hasAnyBlockableDomain(true, unknownAppOn, emptySet()))
        assertTrue(WebGuardEngine.hasAnyBlockableDomain(true, ytOn, emptySet()))
        assertTrue(WebGuardEngine.hasAnyBlockableDomain(true, emptyMap(), setOf("reddit.com")))
    }

    // -------------------------------------------------------------------------
    // 4. Time Lock Loosening Matrix
    // -------------------------------------------------------------------------

    @Test
    fun timeLockLoosening_blockWebsiteAndCustomBlockedDomains() {
        val t0 = 1_760_000_000_000L
        val locked = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 7, effectiveNowMillis = t0)

        val ytWebOn = AppRule("com.google.android.youtube", AppRuleMode.BLOCKED, 0, blockWebsite = true)
        val ytWebOff = AppRule("com.google.android.youtube", AppRuleMode.BLOCKED, 0, blockWebsite = false)
        val ytLimitWebOn = AppRule("com.google.android.youtube", AppRuleMode.DAILY_LIMIT, 30, blockWebsite = true)
        val ytLimitWebOff = AppRule("com.google.android.youtube", AppRuleMode.DAILY_LIMIT, 30, blockWebsite = false)

        // Turning OFF blockWebsite is loosening -> blocked under Time Lock
        assertTrue(AppRulePolicyEngine.isLooseningChange(ytWebOn, ytWebOff))
        assertTrue(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = AppRulePolicyEngine.isLooseningChange(ytWebOn, ytWebOff),
                effectiveNowMillis = t0 + 1_000L,
            ),
        )

        // Turning OFF blockWebsite even while tightening DAILY_LIMIT -> BLOCKED is still loosening!
        assertTrue(AppRulePolicyEngine.isLooseningChange(ytLimitWebOn, ytWebOff))

        // Turning ON blockWebsite is tightening -> allowed under Time Lock
        assertFalse(AppRulePolicyEngine.isLooseningChange(ytWebOff, ytWebOn))
        assertFalse(AppRulePolicyEngine.isLooseningChange(ytLimitWebOff, ytLimitWebOn))
        assertFalse(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = AppRulePolicyEngine.isLooseningChange(ytWebOff, ytWebOn),
                effectiveNowMillis = t0 + 1_000L,
            ),
        )

        // Adding a custom blocked domain is tightening -> allowed under Time Lock
        assertFalse(AppRulePolicyEngine.isBlockedDomainAddLoosening())
        assertFalse(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = AppRulePolicyEngine.isBlockedDomainAddLoosening(),
                effectiveNowMillis = t0 + 1_000L,
            ),
        )

        // Removing a custom blocked domain is loosening -> blocked under Time Lock
        assertTrue(AppRulePolicyEngine.isBlockedDomainRemoveLoosening())
        assertTrue(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = AppRulePolicyEngine.isBlockedDomainRemoveLoosening(),
                effectiveNowMillis = t0 + 1_000L,
            ),
        )

        // Deleting a rule with blockWebsite=true is loosening -> blocked under Time Lock
        assertTrue(AppRulePolicyEngine.isLooseningChange(ytWebOn, null))
    }

    // -------------------------------------------------------------------------
    // 5. Room Migration 5 -> 6 Verification (JVM)
    // -------------------------------------------------------------------------

    @Test
    fun roomMigration_5To6_executesExpectedNonDestructiveSchemaStatements() {
        val migration = com.example.data.VesperFocusDatabase.MIGRATION_5_6
        assertEquals(5, migration.startVersion)
        assertEquals(6, migration.endVersion)

        val executedSql = mutableListOf<String>()
        val dbProxy = java.lang.reflect.Proxy.newProxyInstance(
            androidx.sqlite.db.SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(androidx.sqlite.db.SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0].toString()
            }
            null
        } as androidx.sqlite.db.SupportSQLiteDatabase

        migration.migrate(dbProxy)

        assertEquals(2, executedSql.size)
        val alterAppRules = executedSql[0].replace(Regex("\\s+"), " ").trim()
        assertTrue(
            "Expected ALTER TABLE app_rules adding blockWebsite with DEFAULT 1, got: $alterAppRules",
            alterAppRules.contains("ALTER TABLE `app_rules` ADD COLUMN `blockWebsite` INTEGER NOT NULL DEFAULT 1"),
        )
        val createBlockedDomains = executedSql[1].replace(Regex("\\s+"), " ").trim()
        assertTrue(
            "Expected CREATE TABLE blocked_domains with primary key domain, got: $createBlockedDomains",
            createBlockedDomains.contains("CREATE TABLE IF NOT EXISTS `blocked_domains`") &&
                createBlockedDomains.contains("`domain` TEXT NOT NULL") &&
                createBlockedDomains.contains("PRIMARY KEY(`domain`)"),
        )
    }

    // -------------------------------------------------------------------------
    // 6. WebGuardScanThrottle Scheduling Tests (Fake Clock + Fake Handler)
    // -------------------------------------------------------------------------

    private class FakeClock {
        var nowMs: Long = 0L
        fun advanceBy(deltaMs: Long) {
            nowMs += deltaMs
        }
    }

    private class FakeScanSchedulerHandler(
        private val clock: FakeClock,
    ) : ScanSchedulerHandler {
        data class ScheduledTask(val runAtMs: Long, val runnable: Runnable)

        private val queue = mutableListOf<ScheduledTask>()

        val pendingCount: Int
            get() = queue.size

        override fun postDelayed(delayMs: Long, runnable: Runnable) {
            queue.add(ScheduledTask(runAtMs = clock.nowMs + delayMs, runnable = runnable))
            queue.sortBy { it.runAtMs }
        }

        override fun removeCallbacks(runnable: Runnable) {
            queue.removeAll { it.runnable === runnable }
        }

        fun runDueTasks() {
            while (true) {
                val next = queue.firstOrNull { it.runAtMs <= clock.nowMs } ?: break
                queue.remove(next)
                next.runnable.run()
            }
        }

        fun advanceAndRunTo(targetMs: Long) {
            while (true) {
                val next = queue.firstOrNull { it.runAtMs <= targetMs } ?: break
                clock.nowMs = maxOf(clock.nowMs, next.runAtMs)
                queue.remove(next)
                next.runnable.run()
            }
            if (clock.nowMs < targetMs) {
                clock.nowMs = targetMs
            }
        }
    }

    @Test
    fun webGuardThrottle_continuousContentChangesScanAtMostEvery500msAndNeverStarve() {
        val clock = FakeClock()
        val handler = FakeScanSchedulerHandler(clock)
        val scanLog = mutableListOf<Pair<Long, String>>()
        val throttle = WebGuardScanThrottle(
            clock = { clock.nowMs },
            handler = handler,
            onScan = { pkg -> scanLog += (clock.nowMs to pkg) },
        )

        // Simulate continuous content-change events arriving every 100ms for 2200ms
        // (would starve a debounce completely; throttle must scan every 500ms and within 1000ms).
        for (t in 0L..2_200L step 100L) {
            handler.advanceAndRunTo(t)
            throttle.onWindowContentChanged("com.android.chrome")
        }
        // Let the final trailing scan fire
        handler.advanceAndRunTo(3_000L)

        assertEquals(
            listOf(0L, 500L, 1_000L, 1_500L, 2_000L, 2_500L),
            scanLog.map { it.first },
        )
        // Verify consecutive scan spacing is >= 500ms and <= 1000ms
        for (i in 1 until scanLog.size) {
            val delta = scanLog[i].first - scanLog[i - 1].first
            assertTrue("Scans must be at least 500ms apart, got $delta", delta >= 500L)
            assertTrue("Guaranteed scan must occur within 1000ms, got $delta", delta <= 1_000L)
        }
    }

    @Test
    fun webGuardThrottle_windowStateChangedScansImmediatelyAndCancelsPendingContentScan() {
        val clock = FakeClock()
        val handler = FakeScanSchedulerHandler(clock)
        val scanLog = mutableListOf<Pair<Long, String>>()
        val throttle = WebGuardScanThrottle(
            clock = { clock.nowMs },
            handler = handler,
            onScan = { pkg -> scanLog += (clock.nowMs to pkg) },
        )

        // Window state change at t=0 scans immediately
        throttle.onWindowStateChanged("com.android.chrome")
        assertEquals(listOf(0L to "com.android.chrome"), scanLog)

        // Content changes at t=100 and t=150 schedule a single trailing scan for t=500
        clock.nowMs = 100L
        throttle.onWindowContentChanged("com.android.chrome")
        assertEquals(1, handler.pendingCount)
        clock.nowMs = 150L
        throttle.onWindowContentChanged("com.android.chrome")
        assertEquals(1, handler.pendingCount)
        assertEquals(1, scanLog.size)

        // Window state change at t=200 MUST scan immediately and cancel pending t=500 scan
        clock.nowMs = 200L
        throttle.onWindowStateChanged("org.mozilla.firefox")
        assertEquals(0, handler.pendingCount)
        assertEquals(
            listOf(0L to "com.android.chrome", 200L to "org.mozilla.firefox"),
            scanLog,
        )

        // Advancing past t=500 must NOT trigger the cancelled scan
        handler.advanceAndRunTo(600L)
        assertEquals(2, scanLog.size)

        // Next content change at t=650 is throttled against t=200 (450ms elapsed -> fires at t=700)
        clock.nowMs = 650L
        throttle.onWindowContentChanged("org.mozilla.firefox")
        assertEquals(2, scanLog.size)
        handler.advanceAndRunTo(699L)
        assertEquals(2, scanLog.size)
        handler.advanceAndRunTo(700L)
        assertEquals(3, scanLog.size)
        assertEquals(700L to "org.mozilla.firefox", scanLog.last())
    }

    @Test
    fun webGuardThrottle_cancelPendingDropsScheduledTrailingScan() {
        val clock = FakeClock()
        val handler = FakeScanSchedulerHandler(clock)
        val scans = mutableListOf<Long>()
        val throttle = WebGuardScanThrottle(
            clock = { clock.nowMs },
            handler = handler,
            onScan = { scans += clock.nowMs },
        )

        throttle.onWindowStateChanged("com.android.chrome")
        clock.nowMs = 100L
        throttle.onWindowContentChanged("com.android.chrome")
        assertEquals(1, handler.pendingCount)

        throttle.cancelPending()
        assertEquals(0, handler.pendingCount)
        handler.advanceAndRunTo(2_000L)
        assertEquals(listOf(0L), scans)
    }

    // -------------------------------------------------------------------------
    // 7. Block Installed Web Apps (WebAPKs) & Time Lock Loosening Tests
    // -------------------------------------------------------------------------

    @Test
    fun blockInstalledWebApps_defaultsOnAndBlocksWebApksOutsideAllowlistWhenRulesHaveBlockWebsite() {
        assertTrue("Block installed web apps must default to ON", FocusPreferences().blockInstalledWebApps)

        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val webApkPkg = "org.chromium.webapk.a91bc4f20e"
        val ruleWithWebsiteOn = mapOf(
            "com.google.android.youtube" to AppRule(
                packageName = "com.google.android.youtube",
                mode = AppRuleMode.BLOCKED,
                limitMinutes = 0,
                blockWebsite = true,
            ),
        )
        val ruleWithWebsiteOff = mapOf(
            "com.google.android.youtube" to AppRule(
                packageName = "com.google.android.youtube",
                mode = AppRuleMode.BLOCKED,
                limitMinutes = 0,
                blockWebsite = false,
            ),
        )

        // 1. App blocking ON + blockInstalledWebApps ON + rule with blockWebsite=true + outside allowlist -> BLOCKED
        val blocked = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = webApkPkg,
            ownPackageName = ownPkg,
            allowedExternalPackages = setOf("com.google.android.calendar"),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = ruleWithWebsiteOn,
            blockInstalledWebApps = true,
        )
        assertTrue("Expected WebAPK outside allowlist to be blocked", blocked.shouldBlock)
        assertEquals(BlockReason.APP_RULE_BLOCKED, blocked.reason)
        assertEquals(webApkPkg, blocked.blockedPackageName)

        // 2. WebAPK explicitly inside allowlist -> ALLOWED
        val allowlisted = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = webApkPkg,
            ownPackageName = ownPkg,
            allowedExternalPackages = setOf(webApkPkg),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = ruleWithWebsiteOn,
            blockInstalledWebApps = true,
        )
        assertFalse("Allowlisted WebAPK must not be blocked by WebAPK rule", allowlisted.shouldBlock)

        // 3. Switch turned OFF -> ALLOWED
        val switchOff = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = webApkPkg,
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = ruleWithWebsiteOn,
            blockInstalledWebApps = false,
        )
        assertFalse("WebAPK must be allowed when Block installed web apps is OFF", switchOff.shouldBlock)

        // 4. App blocking master switch OFF -> ALLOWED
        val masterOff = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = webApkPkg,
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = false,
            autoTimeEnabled = true,
            appRulesByPackage = ruleWithWebsiteOn,
            blockInstalledWebApps = true,
        )
        assertFalse("WebAPK must be allowed when App blocking is OFF", masterOff.shouldBlock)

        // 5. No rule has blockWebsite=true (either empty rules or all blockWebsite=false) -> ALLOWED
        val noWebsiteRules = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = webApkPkg,
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = ruleWithWebsiteOff,
            blockInstalledWebApps = true,
        )
        assertFalse("WebAPK must be allowed when no rule has blockWebsite=true", noWebsiteRules.shouldBlock)

        val emptyRules = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = webApkPkg,
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = emptyMap(),
            blockInstalledWebApps = true,
        )
        assertFalse("WebAPK must be allowed when there are no app rules", emptyRules.shouldBlock)

        // 6. Regular non-WebAPK package (e.g. Chrome) is NOT blocked by WebAPK prefix check
        val chromeDecision = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.chrome",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = ruleWithWebsiteOn,
            blockInstalledWebApps = true,
        )
        assertFalse("Regular browser package must not match WebAPK prefix", chromeDecision.shouldBlock)
    }

    @Test
    fun blockInstalledWebApps_turningOffIsLooseningUnderTimeLockAndTurningOnIsTightening() {
        val t0 = 1_760_000_000_000L
        val locked = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 7, effectiveNowMillis = t0)

        // Turning OFF (true -> false) is loosening -> blocked while Time Lock is active
        val turningOffLoosening = AppRulePolicyEngine.isBlockInstalledWebAppsChangeLoosening(
            currentlyEnabled = true,
            proposedEnabled = false,
        )
        assertTrue(turningOffLoosening)
        assertTrue(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = turningOffLoosening,
                effectiveNowMillis = t0 + 1_000L,
            ),
        )

        // Turning ON (false -> true) is tightening -> allowed while Time Lock is active
        val turningOnLoosening = AppRulePolicyEngine.isBlockInstalledWebAppsChangeLoosening(
            currentlyEnabled = false,
            proposedEnabled = true,
        )
        assertFalse(turningOnLoosening)
        assertFalse(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = turningOnLoosening,
                effectiveNowMillis = t0 + 1_000L,
            ),
        )
    }

    // -------------------------------------------------------------------------
    // 8. Targeted Settings Protection Scan, Escalation & Package Monitoring Tests
    // -------------------------------------------------------------------------

    @Test
    fun scanSettingsWindow_matchesProtectedLabelsCaseInsensitivelyInTextAndContentDescription() {
        val protectedLabels = listOf(
            "Vesper Focus",
            "Vesper Focus Guard",
            "Vesper Website Guard",
            "Vesper Focus Uninstall Protection",
            "com.aistudio.vesperfocus.vqtrmn",
        )

        // Match via text (mixed case)
        val appInfoRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(text = "App info"),
                FakeWebNode(text = "VESPER FOCUS"),
                FakeWebNode(text = "Force stop"),
            ),
        )
        assertEquals(
            SettingsScanOutcome.PROTECTED_LABEL_MATCHED,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(appInfoRoot, protectedLabels),
        )

        // Match via contentDescription (case-insensitive substring)
        val accessibilityToggleRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(text = "Installed apps"),
                FakeWebNode(
                    text = "On",
                    contentDescription = "Switch for vesper website guard service",
                ),
            ),
        )
        assertEquals(
            SettingsScanOutcome.PROTECTED_LABEL_MATCHED,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(accessibilityToggleRoot, protectedLabels),
        )

        // Match via package name
        val pkgNameRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(text = "Package: COM.AISTUDIO.VESPERFOCUS.VQTRMN"),
            ),
        )
        assertEquals(
            SettingsScanOutcome.PROTECTED_LABEL_MATCHED,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(pkgNameRoot, protectedLabels),
        )

        // Match via Device Admin label
        val deviceAdminRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(text = "Device admin app"),
                FakeWebNode(text = "vesper focus uninstall protection"),
            ),
        )
        assertEquals(
            SettingsScanOutcome.PROTECTED_LABEL_MATCHED,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(deviceAdminRoot, protectedLabels),
        )

        // Non-matching general Settings page (Wi-Fi / Bluetooth / Display) -> ALLOWED
        val wifiChild = FakeWebNode(text = "Home Wi-Fi 5G", contentDescription = "Connected network")
        val generalSettingsRoot = FakeWebNode(
            children = listOf(
                FakeWebNode(text = "Network & internet"),
                FakeWebNode(text = "Wi-Fi"),
                wifiChild,
                FakeWebNode(text = "Display & brightness"),
            ),
        )
        assertEquals(
            SettingsScanOutcome.ALLOWED,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(generalSettingsRoot, protectedLabels),
        )
        assertTrue("Owned child nodes must be released after Settings scan", wifiChild.releaseCount > 0)
    }

    @Test
    fun scanSettingsWindow_nullOrThrowingWindowReturnsUnreadableFailClosed() {
        val protectedLabels = listOf("Vesper Focus")

        // Null root -> UNREADABLE
        assertEquals(
            SettingsScanOutcome.UNREADABLE,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(null, protectedLabels),
        )

        // Throwing node during traversal -> UNREADABLE
        val throwingNode = object : WebNode {
            override val viewIdResourceName: String? = null
            override val text: CharSequence?
                get() = throw IllegalStateException("Window detached")
            override val isEditable: Boolean = false
            override val isPassword: Boolean = false
            override val childCount: Int = 0
            override fun getChild(index: Int): WebNode? = null
        }
        assertEquals(
            SettingsScanOutcome.UNREADABLE,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(throwingNode, protectedLabels),
        )
    }

    @Test
    fun scanSettingsWindow_respectsDepth24AndNodeCap600() {
        val protectedLabels = listOf("Vesper Focus")

        // Depth 24 is within limit -> matched
        var atDepth24 = FakeWebNode(text = "Vesper Focus")
        repeat(24) {
            atDepth24 = FakeWebNode(children = listOf(atDepth24))
        }
        assertEquals(
            SettingsScanOutcome.PROTECTED_LABEL_MATCHED,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(atDepth24, protectedLabels),
        )

        // Depth 25 exceeds SETTINGS_SCAN_MAX_DEPTH (24) -> not visited -> ALLOWED
        var atDepth25 = FakeWebNode(text = "Vesper Focus")
        repeat(25) {
            atDepth25 = FakeWebNode(children = listOf(atDepth25))
        }
        assertEquals(
            SettingsScanOutcome.ALLOWED,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(atDepth25, protectedLabels),
        )

        // Target placed after 600 sibling nodes exceeds SETTINGS_SCAN_MAX_NODES (600) -> ALLOWED
        val wideChildren = List(605) { FakeWebNode(text = "Setting row $it") } +
            FakeWebNode(text = "Vesper Focus")
        val wideRoot = FakeWebNode(children = wideChildren)
        assertEquals(
            SettingsScanOutcome.ALLOWED,
            WebGuardEngine.scanSettingsWindowForProtectedLabels(wideRoot, protectedLabels),
        )
    }

    @Test
    fun settingsBlockEscalator_performsBackThenHomeIfStillMatchedWithinTwoSeconds() {
        val escalator = SettingsBlockEscalator(
            escalationWindowMs = 2_000L,
            backSettleDelayMs = 300L,
            homeCooldownMs = 1_000L,
        )

        // First match at t=1000 -> BACK
        assertEquals(SettingsBlockAction.BACK, escalator.onMatch(1_000L))
        // Immediately during BACK transition (t=1100) -> WAIT
        assertEquals(SettingsBlockAction.WAIT, escalator.onMatch(1_100L))
        // Still matched at t=1450 (within 2000ms) -> HOME
        assertEquals(SettingsBlockAction.HOME, escalator.onMatch(1_450L))
        // Duplicate right after HOME (t=1600) -> WAIT
        assertEquals(SettingsBlockAction.WAIT, escalator.onMatch(1_600L))

        // After a clean Settings screen (onAllowed) and cooldown, next match starts with BACK again
        escalator.onAllowed()
        assertEquals(SettingsBlockAction.BACK, escalator.onMatch(3_000L))
        // If > 2000ms elapses before another match, it does BACK again rather than HOME
        assertEquals(SettingsBlockAction.BACK, escalator.onMatch(5_500L))
    }

    @Test
    fun computeMonitoredPackages_addsSettingsOnlyWhenTargetedTimeLockIsActive() {
        val browsers = setOf("com.android.chrome", "org.mozilla.firefox")
        val settings = setOf("com.android.settings", "com.samsung.android.settings", "com.miui.settings")

        // TARGETED Time Lock active -> union of browsers and Settings packages
        val withSettings = WebGuardEngine.computeMonitoredPackages(
            browserPackages = browsers,
            settingsPackages = settings,
            includeSettings = true,
        )
        assertTrue(withSettings.containsAll(browsers))
        assertTrue(withSettings.containsAll(settings))

        // Lock inactive, FULL, or NONE -> Settings packages removed, browsers preserved
        val withoutSettings = WebGuardEngine.computeMonitoredPackages(
            browserPackages = browsers,
            settingsPackages = settings,
            includeSettings = false,
        )
        assertEquals(browsers, withoutSettings)
        assertFalse(withoutSettings.contains("com.android.settings"))
        assertFalse(withoutSettings.contains("com.samsung.android.settings"))
        assertFalse(withoutSettings.contains("com.miui.settings"))
    }
}


