package com.lighthop.app.core.engine

import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.PageMarker
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.InstalledAppInfo
import com.lighthop.app.core.rules.AutomaticSkip
import com.lighthop.app.core.scan.NodeScanner
import com.lighthop.app.core.scan.ScanOutcome
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Session engine tests using virtual time. Covers session control, recognition parts of
 * T01, T06–T09, T19–T21 and T30, and the guarded single-click path of P2.
 * Nothing in the engine can click without the injected [NodeClicker].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RecognitionEngineTest {

    private val pkg = "com.lighthop.testapp"
    private val splash = "com.lighthop.testapp.SplashActivity"
    private val content = "com.lighthop.testapp.ContentActivity"
    private val skipId = "$pkg:id/skip_btn"
    private val window = RectI(0, 0, 1080, 2400)

    private fun rule(
        id: String = "r1",
        regions: Set<Region> = setOf(Region.ANY),
        timeoutMs: Int = 5000,
        enabled: Boolean = true,
        activity: String = ".SplashActivity"
    ) = CompiledRule(
        id = id,
        packageName = pkg,
        activity = resolveActivityName(pkg, activity),
        viewId = skipId,
        type = ControlType.BUTTON,
        regions = regions,
        timeoutMs = timeoutMs,
        source = RuleSource.BUILTIN,
        enabled = enabled
    )

    private fun boundsAt(position: String): RectI = when (position) {
        "TOP_LEFT" -> RectI(40, 150, 260, 270)
        "TOP_RIGHT" -> RectI(820, 150, 1040, 270)
        "LEFT_LOW" -> RectI(40, 1950, 260, 2070)
        "RIGHT_LOW" -> RectI(820, 1950, 1040, 2070)
        "CENTER" -> RectI(410, 1130, 670, 1270)
        else -> error("unknown position")
    }

    private fun skipNode(position: String, clickable: Boolean = true) = NodeSnapshot(
        viewId = skipId,
        bounds = boundsAt(position),
        className = ControlType.BUTTON.className,
        clickable = clickable
    )

    private fun outcome(vararg nodes: NodeSnapshot, complete: Boolean = true) = ScanOutcome(
        nodes = nodes.toList(),
        complete = complete,
        windowBounds = window
    )

    private class ScriptedScanner : NodeScanner {
        var calls: Int = 0
            private set
        val requestedPackages = mutableListOf<String>()
        var defaultOutcome: () -> ScanOutcome = { opponentNoMatch() }
        val queue = ArrayDeque<() -> ScanOutcome>()

        override fun scan(packageName: String, windowId: Long, expectedIdentity: AppIdentity?): ScanOutcome {
            calls++
            requestedPackages += packageName
            val next = if (queue.isNotEmpty()) queue.removeFirst() else defaultOutcome
            return next()
        }

        companion object {
            fun opponentNoMatch() = ScanOutcome(emptyList(), complete = true, windowBounds = RectI(0, 0, 1080, 2400))
        }
    }

    private class RecordingClicker : NodeClicker {
        val requests = mutableListOf<ClickRequest>()
        var result: (ClickRequest) -> ClickResult = { ClickResult.Accepted }
        override fun click(request: ClickRequest): ClickResult {
            requests += request
            return result(request)
        }
    }

    private class Harness(
        val engine: RecognitionEngine,
        val scanner: ScriptedScanner,
        val clicker: RecordingClicker,
        val outcomes: MutableList<SessionOutcome>,
        val scans: MutableList<ScanReport>,
        val verifications: MutableList<VerificationReport>,
        val starts: MutableList<Long>
    )

    private fun TestScope.harness(
        rules: List<CompiledRule> = listOf(rule()),
        allowedPackages: Set<String> = setOf(pkg),
        policyVersion: Long = 1L,
        config: RecognitionConfig = RecognitionConfig(),
        confirmed: Map<String, String> = mapOf(pkg to resolveActivityName(pkg, ".ContentActivity")),
        clicker: RecordingClicker = RecordingClicker(),
        scanner: ScriptedScanner = ScriptedScanner()
    ): Harness {
        val outcomes = mutableListOf<SessionOutcome>()
        val scans = mutableListOf<ScanReport>()
        val verifications = mutableListOf<VerificationReport>()
        val starts = mutableListOf<Long>()
        val engine = RecognitionEngine(
            scope = this,
            clock = MonotonicClock { testScheduler.currentTime },
            scanner = scanner,
            config = config,
            clicker = clicker,
            onSessionStarted = { sessionId, _ -> starts += sessionId },
            onScan = { scans += it },
            onVerification = { verifications += it },
            onOutcome = { outcomes += it }
        )
        engine.updatePolicy(
            RecognitionPolicy(
                version = policyVersion,
                allowedPackages = allowedPackages,
                rules = rules,
                confirmedContentActivities = confirmed
            )
        )
        engine.setRunning(true)
        return Harness(engine, scanner, clicker, outcomes, scans, verifications, starts)
    }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun Harness.confirm(windowId: Long = 90L) {
        engine.onWindowState(pkg, content, windowId)
    }

    @Test
    fun dedicatedAdWindowSharesLaunchBudgetAndCannotReopen() = runTest {
        val entry = "$pkg.ui.Navigate"
        val ad = "$pkg.ui.SplashAdActivity"
        val h = harness(rules = AutomaticSkip.rules(InstalledAppInfo(pkg, 1, "fixture", entry)), confirmed = emptyMap())
        h.engine.onWindowState(pkg, entry, 11L)
        advance(100)
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT").copy(viewId = "$pkg:id/skip_ad")) }
        h.engine.onWindowState(pkg, ad, 12L, declaredAdPage = true)
        advance(3200)
        h.engine.onWindowState(pkg, ad, 13L, declaredAdPage = true)
        assertEquals(1, h.starts.size)
        assertEquals(3, h.scanner.calls)
        val request = h.clicker.requests.single()
        assertEquals(12L, request.windowId)
        assertEquals(ad, request.activity)
        assertEquals(5000L, request.expiresAtMs)
    }

    @Test
    fun invisibleRouterRequiresDeclaredDedicatedAdWindow() = runTest {
        val rules = AutomaticSkip.rules(InstalledAppInfo(pkg, 1, "fixture", "$pkg.ui.Navigate"))
        val h = harness(rules = rules)
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT").copy(viewId = "$pkg:id/skip_ad")) }
        val ad = "$pkg.ui.SplashAdActivity"
        h.engine.onWindowState(pkg, ad, 9L)
        h.engine.onWindowState(pkg, "$pkg.MainActivity", 10L, declaredAdPage = true)
        h.engine.onWindowState(pkg, "$pkg.LoginSplashAdActivity", 11L, declaredAdPage = true)
        assertEquals(0, h.scanner.calls)
        h.engine.onWindowState(pkg, ad, 12L, declaredAdPage = true)
        assertEquals(ad, h.clicker.requests.single().activity)
        val builtIn = harness()
        builtIn.engine.onWindowState(pkg, ad, 12L, declaredAdPage = true)
        assertEquals(0, builtIn.scanner.calls)
    }

    @Test fun lateButtonGetsFullVerificationBudgetAndEmptyLaunchDoesNotBlockNext() = runTest {
        val h = harness(rules = AutomaticSkip.rules(InstalledAppInfo(pkg, 1, "fixture", splash)))
        h.engine.onWindowState(pkg, splash, 10L)
        advance(5100)
        assertEquals(6, h.scanner.calls)
        h.engine.onWindowState(pkg, splash, 11L)
        advance(3200)
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT").copy(viewId = null, skipLabel = true)) }
        advance(900)
        assertEquals(11L, h.clicker.requests.single().windowId)
        assertEquals(10100L, h.clicker.requests.single().expiresAtMs)
    }

    @Test fun incompleteAutomaticRoundNeverClicksButFreshCompleteRoundCan() = runTest {
        val h = harness(rules = AutomaticSkip.rules(InstalledAppInfo(pkg, 1, "fixture", splash)))
        val button = skipNode("TOP_RIGHT").copy(viewId = null, skipLabel = true)
        h.scanner.queue.add { outcome(button, complete = false) }
        h.scanner.defaultOutcome = { outcome(button) }
        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.onWindowState(pkg, "android.widget.FrameLayout", 11L)
        h.engine.onContentChanged(pkg, 10L)
        assertTrue(h.clicker.requests.isEmpty())
        advance(250)
        assertEquals(3, h.scanner.calls)
        assertTrue(h.clicker.requests.single().byLabel)
    }

    @Test fun startupRedirectNeedsAnActiveSessionAndNeverExtendsDeadline() = runTest {
        val rules = AutomaticSkip.rules(InstalledAppInfo(pkg, 1, "fixture", splash))
        val page = "$pkg.ui.EntryScreen"
        val h = harness(rules = rules, confirmed = emptyMap())
        h.engine.onWindowState(pkg, page, 5L, declaredRedirect = true)
        assertEquals(0, h.scanner.calls)
        h.engine.onWindowState(pkg, splash, 6L)
        advance(60)
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT").copy(viewId = null, skipLabel = true)) }
        h.engine.onWindowState(pkg, page, 7L, declaredRedirect = true)
        assertEquals(5000L, h.clicker.requests.single().expiresAtMs)
        assertEquals(7L, h.clicker.requests.single().windowId)
        assertFalse(AutomaticSkip.canRedirect(pkg, "$pkg.ui.LoginActivity"))
        assertFalse(AutomaticSkip.canRedirect(pkg, "$pkg.ui.ChatActivity"))
        assertFalse(AutomaticSkip.canRedirect(pkg, "elsewhere.MainActivity"))
    }

    @Test fun manifestLandingAfterInvisibleRouterAllowsOneVerifiedLabel() = runTest {
        val rules = AutomaticSkip.rules(InstalledAppInfo(pkg, 1, "fixture", "$pkg.ui.Navigate"))
        val h = harness(rules = rules, confirmed = emptyMap())
        val home = "$pkg.ui.MainActivity"
        h.engine.onWindowState(pkg, home, 10L)
        h.engine.onWindowState(pkg, "$pkg.login.MainActivity", 11L, declaredLanding = true)
        assertEquals(0, h.scanner.calls)
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT").copy(viewId = null, skipLabel = true)) }
        h.engine.onWindowState(pkg, home, 12L, declaredLanding = true)
        h.engine.onWindowState(pkg, home, 12L, declaredLanding = true)
        assertEquals(0, h.scanner.calls)
        advance(200)
        assertEquals(2, h.scanner.calls)
        assertTrue(h.clicker.requests.single().byLabel)
    }

    @Test
    fun arbitraryNavigationCannotExtendAutomaticDetection() = runTest {
        val rules = AutomaticSkip.rules(InstalledAppInfo(pkg, 1, "fixture", splash))
        for (page in listOf(content, "$pkg.LoginSplashAdActivity", "other.SplashAdActivity")) {
            val h = harness(rules = rules)
            h.engine.onWindowState(pkg, splash, 11L)
            h.engine.onWindowState(pkg, page, 12L)
            h.engine.onWindowState(pkg, "$pkg.SplashAdActivity", 13L)
            assertNull(h.engine.activeSessionId)
            assertEquals(1, h.scanner.calls)
            assertTrue(h.clicker.requests.isEmpty())
        }
    }

    @Test
    fun automaticDetectionStartsOnLaunchAndRechecksOnceWithoutInventingSuccess() = runTest {
        val h = harness(
            rules = AutomaticSkip.rules(InstalledAppInfo(pkg, 1, "fixture", splash)),
            confirmed = emptyMap()
        )
        advance(60_000)
        assertEquals(0, h.scanner.calls)
        h.scanner.queue.add { outcome() }
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT").copy(viewId = "$pkg:id/skip_ad")) }
        h.engine.onWindowState(pkg, splash, 15L)
        h.engine.onContentChanged(pkg, 15L)
        advance(200)
        h.engine.onWindowState(pkg, splash, 15L)
        h.engine.onContentChanged(pkg, 15L)
        advance(5000)
        assertEquals(3, h.scanner.calls)
        assertTrue(h.clicker.requests.single().automatic)
        assertEquals(RejectReason.NO_POST_CONDITION, (h.outcomes.last() as SessionOutcome.Unconfirmed).reason)
    }

    @Test
    fun immediateFirstScan_findsUniqueCandidate_reVerifiesAndClicksOnce() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)

        // P2: the recognition scan is followed by a fresh verification read before clicking.
        assertEquals(2, h.scanner.calls)
        assertTrue(h.verifications.single().candidate)
        assertEquals(1, h.clicker.requests.size)
        val request = h.clicker.requests.single()
        assertEquals("r1", request.ruleId)
        assertEquals(skipId, request.viewId)
        assertEquals(boundsAt("LEFT_LOW"), request.bounds)
        assertEquals(1, h.outcomes.size)
        val submitted = h.outcomes.single() as SessionOutcome.ActionSubmitted
        assertEquals("r1", submitted.ruleId)
        assertEquals(1L, submitted.sessionId)
        assertNull(h.engine.activeSessionId)
        assertEquals(1L, h.engine.awaitingConfirmationSessionId)

        // Content updates during observation never scan or click again.
        h.engine.onContentChanged(pkg, 11L)
        advance(500)
        assertEquals(2, h.scanner.calls)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(1, h.outcomes.size)

        // Known content page in a new window confirms the skip inside the observation window.
        h.confirm(90L)
        val confirmed = h.outcomes.last() as SessionOutcome.Confirmed
        assertEquals("r1", confirmed.ruleId)
        assertEquals(2, h.outcomes.size)
        assertNull(h.engine.awaitingConfirmationSessionId)

        // After confirmation the content page opens no new session.
        advance(4000)
        h.engine.onContentChanged(pkg, 90L)
        advance(500)
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun idleWithoutEvents_neverScans() = runTest {
        val h = harness()
        advance(60_000)
        assertEquals(0, h.scanner.calls)
        assertEquals(0, h.outcomes.size)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t01_multipleLaunchesRotatePositions_oneClickAndConfirmationEach() = runTest {
        val h = harness()
        val positions = listOf("LEFT_LOW", "TOP_RIGHT", "TOP_LEFT")
        for ((index, position) in positions.withIndex()) {
            h.scanner.defaultOutcome = { outcome(skipNode(position)) }
            h.engine.onWindowState(pkg, splash, 100L + index)
            h.confirm(200L + index)
            assertEquals(index + 1, h.clicker.requests.size)
            assertEquals(boundsAt(position), h.clicker.requests.last().bounds)
            assertEquals(index + 1, h.outcomes.count { it is SessionOutcome.Confirmed })
            advance(3000)
        }
        assertEquals(3, h.clicker.requests.size)
        assertEquals(listOf(1L, 2L, 3L), h.starts)
    }

    @Test
    fun contentChangesAreCoalescedBy100ms_andDoNotScanImmediately() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome() }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.scanner.calls)

        repeat(5) { h.engine.onContentChanged(pkg, 11L) }
        assertEquals("content updates must not scan synchronously", 1, h.scanner.calls)
        advance(99)
        assertEquals(1, h.scanner.calls)
        advance(1)
        assertEquals("five rapid events collapse into one scan", 2, h.scanner.calls)

        // A newer event restarts the debounce window and still yields one scan.
        h.engine.onContentChanged(pkg, 11L)
        advance(50)
        h.engine.onContentChanged(pkg, 11L)
        advance(99)
        assertEquals(2, h.scanner.calls)
        advance(1)
        assertEquals(3, h.scanner.calls)
    }

    @Test
    fun t06_scanCrossingDeadline_cannotReportCandidate() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = {
            advanceTimeBy(5000)
            outcome(skipNode("TOP_RIGHT"))
        }
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(RejectReason.EXPIRED, (h.outcomes.single() as SessionOutcome.Rejected).reason)
        assertEquals(0, h.scans.single().candidateCount)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t06_slowScan_onlyUsesRulesStillValidAtCompletion() = runTest {
        val h = harness(rules = listOf(rule("a", timeoutMs = 3000), rule("b", timeoutMs = 5000)))
        h.scanner.queue += {
            advanceTimeBy(3000)
            outcome(skipNode("TOP_RIGHT"))
        }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)
        assertEquals("b", h.clicker.requests.single().ruleId)
    }

    @Test
    fun t06_verificationReadPastDeadline_neverClicks() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 5000)))
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }
        h.scanner.queue += {
            advanceTimeBy(5000)
            outcome(skipNode("TOP_RIGHT"))
        }
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(RejectReason.EXPIRED, (h.outcomes.single() as SessionOutcome.Rejected).reason)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t07_missingWindowId_cannotStartOrContinueScanning() = runTest {
        val h = harness()
        h.engine.onWindowState(pkg, splash, -1L)
        assertEquals(0, h.scanner.calls)
        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.onContentChanged(pkg, 11L)
        h.engine.onWindowState(pkg, splash, -1L)
        advance(150)
        assertEquals(1, h.scanner.calls)
        assertEquals(RejectReason.STALE_WINDOW, (h.outcomes.single() as SessionOutcome.Cancelled).reason)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t07_missingPageIdentity_discardsPendingScan() = runTest {
        val h = harness()
        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.onContentChanged(pkg, 11L)
        h.engine.onWindowState(pkg, "", 11L)
        advance(150)
        assertEquals(1, h.scanner.calls)
        assertEquals(RejectReason.STALE_WINDOW, (h.outcomes.single() as SessionOutcome.Cancelled).reason)
        assertNull(h.engine.activeSessionId)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t08_mutablePolicyInputs_cannotWidenPublishedRules() = runTest {
        val regions = mutableSetOf(Region.LEFT_LOW)
        val confirmed = mutableMapOf(pkg to resolveActivityName(pkg, ".ContentActivity"))
        val rules = mutableListOf(rule(regions = regions))
        val h = harness(rules = rules, confirmed = confirmed)
        regions.add(Region.ANY)
        rules.add(rule("extra"))
        confirmed[pkg] = "com.lighthop.testapp.FakeAdActivity"
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(RejectReason.OUT_OF_REGION, h.scans.single().reason)
        assertEquals(0, h.clicker.requests.size)
        h.engine.setRunning(false)
    }

    @Test
    fun t06_timeoutStopsSessionAndEventsDoNotExtendIt() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 5000)))
        h.scanner.defaultOutcome = { outcome() }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.scanner.calls)

        advance(1000)
        h.engine.onContentChanged(pkg, 11L) // scan at 1100
        advance(1000)
        h.engine.onContentChanged(pkg, 11L) // scan at 2100
        advance(1000)
        h.engine.onContentChanged(pkg, 11L) // scan at 3100
        advance(1000)
        h.engine.onContentChanged(pkg, 11L) // scan at 4100
        advance(1000) // t == 5000: deadline fires before any later event
        assertEquals(5, h.scanner.calls)

        val last = h.outcomes.last()
        assertTrue("expected Rejected(EXPIRED) but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.EXPIRED)
        assertNull(h.engine.activeSessionId)

        advance(1000)
        h.engine.onContentChanged(pkg, 11L)
        advance(500)
        assertEquals("events after expiry must not extend or restart the session", 5, h.scanner.calls)
        assertEquals(1, h.outcomes.size)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t06_candidateJustBeforeTimeout_isClickedAndNotAlsoExpired() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 5000)))
        h.scanner.queue += { outcome() }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        advance(4800)
        h.engine.onContentChanged(pkg, 11L) // scan scheduled for t = 4900
        advance(100)
        val last = h.outcomes.single()
        assertTrue("expected ActionSubmitted but was $last", last is SessionOutcome.ActionSubmitted)
        assertEquals(1, h.clicker.requests.size)

        advance(500) // would have been the deadline; must not also report EXPIRED
        assertEquals(1, h.outcomes.size)
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun t06_scanScheduledAtDeadlineIsExpired() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 5000)))
        h.scanner.queue += { outcome() }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        advance(4900)
        h.engine.onContentChanged(pkg, 11L) // scan would be at t = 5000 (the deadline)
        advance(100)
        val last = h.outcomes.last()
        assertTrue("expected Rejected(EXPIRED) but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.EXPIRED)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t09_scanBudgetIsEightPerSession_thenBudgetExhausted() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 8000)))
        h.scanner.defaultOutcome = { outcome() }

        h.engine.onWindowState(pkg, splash, 11L) // scan 1
        repeat(10) {
            h.engine.onContentChanged(pkg, 11L)
            advance(100)
        }
        assertEquals(8, h.scanner.calls)
        val last = h.outcomes.last()
        assertTrue("expected BUDGET_EXHAUSTED but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.BUDGET_EXHAUSTED)
        assertNull(h.engine.activeSessionId)
        assertEquals(1, h.outcomes.size)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t09_candidateOnEighthScan_hasNoVerificationBudget_neverClicks() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 8000)))
        repeat(7) { h.scanner.queue += { outcome() } }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L) // slot 1
        repeat(7) {
            advance(200)
            h.engine.onContentChanged(pkg, 11L)
            advance(100)
        }
        assertEquals(8, h.scanner.calls)
        val last = h.outcomes.last()
        assertTrue("expected BUDGET_EXHAUSTED but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.BUDGET_EXHAUSTED)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun ambiguousCandidateEndsSessionImmediately_zeroFurtherScans() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_LEFT"), skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        val last = h.outcomes.single()
        assertTrue("expected AMBIGUOUS but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.AMBIGUOUS)

        h.engine.onContentChanged(pkg, 11L)
        advance(1000)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun truncatedScanEndsSession_withIncompleteScan() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT"), complete = false) }

        h.engine.onWindowState(pkg, splash, 11L)
        val last = h.outcomes.single()
        assertTrue("expected INCOMPLETE_SCAN but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.INCOMPLETE_SCAN)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t19_restrictedRule_movedOutOfRegionEndsWithReject_neverClicks() = runTest {
        val h = harness(rules = listOf(rule(regions = setOf(Region.LEFT_LOW, Region.TOP_RIGHT, Region.TOP_LEFT))))
        h.scanner.queue += { outcome() }
        h.scanner.queue += { outcome(skipNode("CENTER")) }

        h.engine.onWindowState(pkg, splash, 11L)
        advance(200)
        h.engine.onContentChanged(pkg, 11L) // scans a moved button at CENTER
        advance(100)
        assertEquals(RejectReason.OUT_OF_REGION, h.scans.last().reason)
        assertEquals(0, h.scans.sumOf { it.candidateCount })

        // Still waiting until timeout; then rejected with EXPIRED, never falls back to ANY.
        advance(4800)
        val last = h.outcomes.last()
        assertTrue("expected Rejected(EXPIRED) but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.EXPIRED)
        assertEquals(2, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun notClickableThenClickable_isReVerifiedAndClickedOnce() = runTest {
        val h = harness()
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT", clickable = false)) }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT", clickable = true)) }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT", clickable = true)) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(RejectReason.NOT_CLICKABLE, h.scans.single().reason)
        assertEquals(0, h.outcomes.size)
        assertEquals(0, h.clicker.requests.size)

        advance(500)
        h.engine.onContentChanged(pkg, 11L)
        advance(100)
        assertTrue(h.outcomes.single() is SessionOutcome.ActionSubmitted)
        assertEquals(3, h.scanner.calls)
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun t07_windowChangeToAnotherPage_cancelsActiveSession() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome() }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.scanner.calls)

        h.engine.onWindowState(pkg, content, 11L)
        val last = h.outcomes.single()
        assertTrue("expected Cancelled(STALE_WINDOW) but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.STALE_WINDOW)
        assertNull(h.engine.activeSessionId)

        // The content page must never be scanned, and pending content events must not resurrect work.
        h.engine.onContentChanged(pkg, 11L)
        advance(1000)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t07_contentChangeFromAnotherWindow_cancelsSession() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome() }

        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.onContentChanged(pkg, 99L)
        val last = h.outcomes.single()
        assertTrue("expected STALE_WINDOW but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.STALE_WINDOW)
        advance(500)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t07_windowStateForAnotherPackage_cancelsActiveSession() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome() }

        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.onWindowState("com.other.launcher", "com.other.launcher.Home", 4L)
        val last = h.outcomes.single()
        assertTrue("expected STALE_WINDOW but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.STALE_WINDOW)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t08_pauseCancelsSession_andResumeDoesNotReplayOldEvents() = runTest {
        val h = harness()
        h.scanner.queue += { outcome() }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        advance(50)
        h.engine.onContentChanged(pkg, 11L) // pending scan scheduled for t = 150
        h.engine.setRunning(false)
        val last = h.outcomes.single()
        assertTrue("expected Cancelled(SERVICE_PAUSED) but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.SERVICE_PAUSED)

        advance(200)
        assertEquals("cancelled pending scan must not run", 1, h.scanner.calls)

        h.engine.setRunning(true)
        advance(500)
        h.engine.onContentChanged(pkg, 11L)
        advance(500)
        assertEquals("no replay without a new launch event", 1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)

        // A credible new launch after the cooldown works again and clicks once.
        advance(3000)
        h.engine.onWindowState(pkg, splash, 12L)
        assertTrue(h.outcomes.last() is SessionOutcome.ActionSubmitted)
        assertEquals(3, h.scanner.calls)
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun t08_disconnectCancelsSession_andRequiresNewLaunch() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome() }

        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.onServiceDisconnected()
        val last = h.outcomes.single()
        assertTrue("expected SERVICE_DISCONNECTED but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.SERVICE_DISCONNECTED)

        // While disconnected (running=false) window events are ignored.
        advance(3000)
        h.engine.onWindowState(pkg, splash, 12L)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)

        h.engine.setRunning(true)
        advance(3000)
        h.engine.onWindowState(pkg, splash, 13L)
        assertEquals(2, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t08_policyUpdateCancelsSession_andUsesNewVersionOnNextLaunch() = runTest {
        val h = harness(policyVersion = 1L)
        h.scanner.queue += { outcome() }
        h.scanner.queue += { outcome(skipNode("LEFT_LOW")) }
        h.scanner.queue += { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.updatePolicy(
            RecognitionPolicy(
                version = 2L,
                allowedPackages = setOf(pkg),
                rules = listOf(rule(id = "r2")),
                confirmedContentActivities = mapOf(pkg to resolveActivityName(pkg, ".ContentActivity"))
            )
        )
        val last = h.outcomes.single()
        assertTrue("expected POLICY_CHANGED but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.POLICY_CHANGED)
        assertEquals(0, h.clicker.requests.size)

        advance(3000)
        h.engine.onWindowState(pkg, splash, 12L)
        val submitted = h.outcomes.last() as SessionOutcome.ActionSubmitted
        assertEquals(2L, submitted.policyVersion)
        assertEquals("r2", submitted.ruleId)
        assertEquals("r2", h.clicker.requests.single().ruleId)
    }

    @Test
    fun duplicateWindowStateEvents_neverReopenSameLaunch() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)
        // Duplicate same-window splash event while awaiting confirmation: ignored, no second click.
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(1, h.outcomes.size)

        // Credible departure (known content page) confirms the first skip.
        h.confirm(90L)
        assertTrue(h.outcomes.last() is SessionOutcome.Confirmed)

        // After the cooldown a new launch opens a new session and clicks once.
        advance(3000)
        h.engine.onWindowState(pkg, splash, 13L)
        assertEquals(2, h.clicker.requests.size)
        assertTrue(h.outcomes.last() is SessionOutcome.ActionSubmitted)

        // Repeated window-state events for the same launch do nothing.
        h.engine.onWindowState(pkg, splash, 13L)
        h.engine.onContentChanged(pkg, 13L)
        advance(500)
        assertEquals(2, h.clicker.requests.size)
    }

    @Test
    fun cooldown_isThreeSecondsPerPackage() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L) // click at t = 0, cooldown until t = 3000
        assertEquals(1, h.clicker.requests.size)
        h.confirm(90L)

        // A brand-new launch inside the 3s cooldown is ignored, even with a new window ID.
        advance(100)
        h.engine.onWindowState(pkg, splash, 12L)
        assertEquals(1, h.clicker.requests.size)

        advance(2799) // t = 2899
        h.engine.onWindowState(pkg, splash, 13L)
        assertEquals(1, h.clicker.requests.size)

        advance(101) // t = 3000: cooldown elapsed
        h.engine.onWindowState(pkg, splash, 14L)
        assertEquals(2, h.clicker.requests.size)
    }

    @Test
    fun splashWindowStateEvent_neverStartsFromContentUpdatesAlone() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }

        // Content changes without a window-state event are ignored entirely.
        h.engine.onContentChanged(pkg, 11L)
        advance(1000)
        assertEquals(0, h.scanner.calls)
        assertEquals(0, h.outcomes.size)
        assertEquals(0, h.starts.size)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun nonAllowedPackageOrDisabledRule_neverScans() = runTest {
        val h = harness(rules = listOf(rule(enabled = false)), allowedPackages = setOf(pkg))

        h.engine.onWindowState("com.other.app", "com.other.app.SplashActivity", 1L)
        h.engine.onWindowState(pkg, splash, 2L)
        advance(1000)
        assertEquals(0, h.scanner.calls)
        assertEquals(0, h.outcomes.size)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun scannerStaleWindow_isRejectedWithoutRetry() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { ScanOutcome(emptyList(), complete = false, staleWindow = true) }

        h.engine.onWindowState(pkg, splash, 11L)
        val last = h.outcomes.single()
        assertTrue("expected STALE_WINDOW but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.STALE_WINDOW)
        h.engine.onContentChanged(pkg, 11L)
        advance(500)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun scannerFailure_isRejectedWithoutRetry_neverRepeatedClickRisk() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { ScanOutcome(emptyList(), complete = false, failed = true) }

        h.engine.onWindowState(pkg, splash, 11L)
        val last = h.outcomes.single()
        assertTrue("expected SCAN_FAILED but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.SCAN_FAILED)
        h.engine.onContentChanged(pkg, 11L)
        advance(500)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun scannerException_isRejectedAndSessionEnds() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { throw IllegalStateException("boom") }

        h.engine.onWindowState(pkg, splash, 11L)
        val last = h.outcomes.single()
        assertTrue("expected SCAN_FAILED but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.SCAN_FAILED)
        assertNull(h.engine.activeSessionId)
        assertEquals(0, h.clicker.requests.size)
    }

    private val markerViewId = "$pkg:id/ad_root"
    private val markerClass = "android.widget.RelativeLayout"
    private val pageMarker = PageMarker(markerViewId, markerClass)

    private fun markerRule() = rule().copy(marker = pageMarker)

    private fun markerNode() = NodeSnapshot(
        viewId = markerViewId,
        bounds = RectI(0, 0, 1080, 2400),
        className = markerClass,
        clickable = false
    )

    @Test
    fun splashWindowBeforeAdViewsAttach_waitsForMarkerThenClicksOnce() = runTest {
        val h = harness(rules = listOf(markerRule()))
        // First scan right after the window-state event: the activity window exists, the ad
        // views have not been attached yet, so the splash-page marker is absent.
        h.scanner.queue.add { outcome() }
        h.scanner.defaultOutcome = { outcome(markerNode(), skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals("loading page must not end the session", 1, h.scanner.calls)
        assertEquals(1L, h.engine.activeSessionId)
        assertEquals(0, h.outcomes.size)
        val loading = h.scans.single()
        assertEquals(RejectReason.NOT_SPLASH_PAGE, loading.reason)
        assertEquals(0, h.clicker.requests.size)

        // Content update once the ad is inflated: marker + skip button are now present.
        h.engine.onContentChanged(pkg, 11L)
        advance(100)
        assertEquals(1, h.clicker.requests.size)
        val request = h.clicker.requests.single()
        assertEquals("r1", request.ruleId)
        assertEquals(pageMarker, request.marker)
        assertEquals(boundsAt("TOP_RIGHT"), request.bounds)
        assertTrue(h.outcomes.last() is SessionOutcome.ActionSubmitted)

        h.confirm(90L)
        assertTrue(h.outcomes.last() is SessionOutcome.Confirmed)
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun duplicateMarkerOnFirstScan_neverRetriesEvenIfItBecomesUnique() = runTest {
        val h = harness(rules = listOf(markerRule()))
        h.scanner.queue.add { outcome(markerNode(), markerNode(), skipNode("TOP_RIGHT")) }
        h.scanner.defaultOutcome = { outcome(markerNode(), skipNode("TOP_RIGHT")) }
        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.onContentChanged(pkg, 11L)
        advance(200)
        assertEquals(RejectReason.AMBIGUOUS, h.scans.single().reason)
        assertNull(h.engine.activeSessionId)
        assertTrue(h.clicker.requests.isEmpty())
    }

    @Test
    fun markerSeenThenLost_rejectsImmediatelyAsNotSplashPage() = runTest {
        val h = harness(rules = listOf(markerRule()))
        h.scanner.queue.add { outcome(markerNode()) } // marker present, skip not yet rendered
        h.scanner.defaultOutcome = { outcome() } // marker gone without any click

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1L, h.engine.activeSessionId)
        assertEquals(0, h.outcomes.size)
        assertEquals(RejectReason.NO_MATCH, h.scans.single().reason)

        h.engine.onContentChanged(pkg, 11L)
        advance(100)
        val last = h.outcomes.single()
        assertTrue("expected NOT_SPLASH_PAGE but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.NOT_SPLASH_PAGE)
        assertNull(h.engine.activeSessionId)
        assertEquals(0, h.clicker.requests.size)

        // No further scans or clicks after the page was rejected as changed.
        h.engine.onContentChanged(pkg, 11L)
        advance(2000)
        assertEquals(2, h.scanner.calls)
    }

    @Test
    fun markerNeverAppears_exhaustsScanBudgetWithoutClick() = runTest {
        val h = harness(rules = listOf(markerRule()))
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) } // clickable target but no marker

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.outcomes.size)

        // Later content updates keep arriving but the marker never shows up.
        repeat(RecognitionConfig().maxScansPerSession - 1) {
            h.engine.onContentChanged(pkg, 11L)
            advance(100)
        }
        assertEquals(RecognitionConfig().maxScansPerSession, h.scanner.calls)
        val last = h.outcomes.single()
        assertTrue("expected BUDGET_EXHAUSTED but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.BUDGET_EXHAUSTED)
        assertEquals(0, h.clicker.requests.size)
        assertNull(h.engine.activeSessionId)
    }
}
