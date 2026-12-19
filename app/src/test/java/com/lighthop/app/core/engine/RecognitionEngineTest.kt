package com.lighthop.app.core.engine

import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.scan.NodeScanner
import com.lighthop.app.core.scan.ScanOutcome
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Session engine tests using virtual time. Covers the recognition parts of T01, T06–T09,
 * T19–T21 and T30. Nothing in the engine can click.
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
        var requestedPackages = mutableListOf<String>()
        var defaultOutcome: () -> ScanOutcome = { opponentNoMatch() }
        val queue = ArrayDeque<() -> ScanOutcome>()

        override fun scan(packageName: String, windowId: Long): ScanOutcome {
            calls++
            requestedPackages += packageName
            val next = if (queue.isNotEmpty()) queue.removeFirst() else defaultOutcome
            return next()
        }

        companion object {
            fun opponentNoMatch() = ScanOutcome(emptyList(), complete = true, windowBounds = RectI(0, 0, 1080, 2400))
        }
    }

    private class Harness(
        val engine: RecognitionEngine,
        val scanner: ScriptedScanner,
        val outcomes: MutableList<SessionOutcome>,
        val scans: MutableList<ScanReport>,
        val starts: MutableList<Long>
    )

    private fun TestScope.harness(
        rules: List<CompiledRule> = listOf(rule()),
        allowedPackages: Set<String> = setOf(pkg),
        policyVersion: Long = 1L,
        config: RecognitionConfig = RecognitionConfig()
    ): Harness {
        val scanner = ScriptedScanner()
        val outcomes = mutableListOf<SessionOutcome>()
        val scans = mutableListOf<ScanReport>()
        val starts = mutableListOf<Long>()
        val engine = RecognitionEngine(
            scope = this,
            clock = MonotonicClock { testScheduler.currentTime },
            scanner = scanner,
            config = config,
            onSessionStarted = { sessionId, _ -> starts += sessionId },
            onScan = { scans += it },
            onOutcome = { outcomes += it }
        )
        engine.updatePolicy(RecognitionPolicy(policyVersion, allowedPackages, rules))
        engine.setRunning(true)
        return Harness(engine, scanner, outcomes, scans, starts)
    }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun immediateFirstScan_findsUniqueCandidate() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)

        assertEquals(1, h.scanner.calls)
        assertEquals(1, h.outcomes.size)
        val outcome = h.outcomes.single() as SessionOutcome.CandidateFound
        assertEquals("r1", outcome.ruleId)
        assertEquals(1, outcome.scans)
        assertNull(h.engine.activeSessionId)
        // Session ends immediately; later content changes must not scan again.
        h.engine.onContentChanged(pkg, 11L)
        advance(500)
        assertEquals(1, h.scanner.calls)
    }

    @Test
    fun idleWithoutEvents_neverScans() = runTest {
        val h = harness()
        advance(60_000)
        assertEquals(0, h.scanner.calls)
        assertEquals(0, h.outcomes.size)
    }

    @Test
    fun t01_multipleLaunchesRotatePositions() = runTest {
        val h = harness()
        val positions = listOf("LEFT_LOW", "TOP_RIGHT", "TOP_LEFT")
        var next = 0
        h.scanner.defaultOutcome = { outcome(skipNode(positions[next++ % positions.size])) }

        for (launch in 0 until positions.size) {
            h.engine.onWindowState(pkg, splash, 100L + launch)
            assertEquals(launch + 1, h.outcomes.size)
            assertTrue(h.outcomes.last() is SessionOutcome.CandidateFound)
            advance(3000)
        }
        assertEquals(3, h.scanner.calls)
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
    }

    @Test
    fun t06_slowScan_onlyUsesRulesStillValidAtCompletion() = runTest {
        val h = harness(rules = listOf(rule("a", timeoutMs = 3000), rule("b", timeoutMs = 5000)))
        h.scanner.defaultOutcome = {
            advanceTimeBy(3000)
            outcome(skipNode("TOP_RIGHT"))
        }
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals("b", (h.outcomes.single() as SessionOutcome.CandidateFound).ruleId)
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
    }

    @Test
    fun t08_mutablePolicyInputs_cannotWidenPublishedRules() = runTest {
        val regions = mutableSetOf(Region.LEFT_LOW)
        val rules = mutableListOf(rule(regions = regions))
        val h = harness(rules = rules)
        regions.add(Region.ANY)
        rules.add(rule("extra"))
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(RejectReason.OUT_OF_REGION, h.scans.single().reason)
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
    }

    @Test
    fun t06_candidateJustBeforeTimeoutIsAccepted() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 5000)))
        h.scanner.queue += { outcome() }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        advance(4800)
        h.engine.onContentChanged(pkg, 11L) // scan scheduled for t = 4900
        advance(100)
        val last = h.outcomes.last()
        assertTrue("expected CandidateFound but was $last", last is SessionOutcome.CandidateFound)

        advance(500) // would have been the deadline; must not also report EXPIRED
        assertEquals(1, h.outcomes.size)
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
    }

    @Test
    fun truncatedScanEndsSession_withIncompleteScan() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT"), complete = false) }

        h.engine.onWindowState(pkg, splash, 11L)
        val last = h.outcomes.single()
        assertTrue("expected INCOMPLETE_SCAN but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.INCOMPLETE_SCAN)
        assertEquals(1, h.scanner.calls)
    }

    @Test
    fun t19_restrictedRule_movedOutOfRegionEndsWithReject() = runTest {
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
    }

    @Test
    fun notClickableThenClickable_isRescannedWithinSession() = runTest {
        val h = harness()
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT", clickable = false)) }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT", clickable = true)) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(RejectReason.NOT_CLICKABLE, h.scans.single().reason)
        assertEquals(0, h.outcomes.size)

        advance(500)
        h.engine.onContentChanged(pkg, 11L)
        advance(100)
        assertTrue(h.outcomes.single() is SessionOutcome.CandidateFound)
        assertEquals(2, h.scanner.calls)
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
    }

    @Test
    fun t08_pauseCancelsSession_andResumeDoesNotReplayOldEvents() = runTest {
        val h = harness()
        h.scanner.queue += { outcome() }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        advance(50)
        h.engine.onContentChanged(pkg, 11L) // pending scan scheduled for t = 100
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

        // A credible new launch after the cooldown works again.
        advance(3000)
        h.engine.onWindowState(pkg, splash, 12L)
        assertEquals(2, h.scanner.calls)
        assertTrue(h.outcomes.last() is SessionOutcome.CandidateFound)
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

        h.engine.setRunning(true)
        advance(3000)
        h.engine.onWindowState(pkg, splash, 13L)
        assertEquals(2, h.scanner.calls)
    }

    @Test
    fun t08_policyUpdateCancelsSession_andUsesNewVersionOnNextLaunch() = runTest {
        val h = harness(policyVersion = 1L)
        h.scanner.queue += { outcome() }
        h.scanner.queue += { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.updatePolicy(
            RecognitionPolicy(version = 2L, allowedPackages = setOf(pkg), rules = listOf(rule(id = "r2")))
        )
        val last = h.outcomes.single()
        assertTrue("expected POLICY_CHANGED but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.POLICY_CHANGED)

        advance(3000)
        h.engine.onWindowState(pkg, splash, 12L)
        val found = h.outcomes.last() as SessionOutcome.CandidateFound
        assertEquals(2L, found.policyVersion)
        assertEquals("r2", found.ruleId)
    }

    @Test
    fun duplicateWindowStateEvents_neverReopenSameLaunch() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.scanner.calls)

        // Repeated window-state events for the same launch (immediately and after cooldown) do nothing.
        h.engine.onWindowState(pkg, splash, 11L)
        advance(4000)
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.scanner.calls)
        assertEquals(1, h.outcomes.size)

        // Credible departure (another page) followed by a new launch opens a new session.
        h.engine.onWindowState(pkg, content, 11L)
        advance(100)
        h.engine.onWindowState(pkg, splash, 12L)
        assertEquals(2, h.scanner.calls)
        assertTrue(h.outcomes.last() is SessionOutcome.CandidateFound)
    }

    @Test
    fun cooldown_isThreeSecondsPerPackage() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.scanner.calls)

        // A brand-new launch inside the 3s cooldown is ignored, even with a new window ID.
        advance(100)
        h.engine.onWindowState(pkg, splash, 12L)
        advance(2799) // t = 2899
        h.engine.onWindowState(pkg, splash, 13L)
        assertEquals(1, h.scanner.calls)

        advance(101) // t = 3000: cooldown elapsed
        h.engine.onWindowState(pkg, splash, 14L)
        assertEquals(2, h.scanner.calls)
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
    }

    @Test
    fun nonAllowedPackageOrDisabledRule_neverScans() = runTest {
        val h = harness(rules = listOf(rule(enabled = false)), allowedPackages = setOf(pkg))

        h.engine.onWindowState("com.other.app", "com.other.app.SplashActivity", 1L)
        h.engine.onWindowState(pkg, splash, 2L)
        advance(1000)
        assertEquals(0, h.scanner.calls)
        assertEquals(0, h.outcomes.size)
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
    }

    @Test
    fun scannerException_isRejectedAndSessionEnds() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { throw IllegalStateException("boom") }

        h.engine.onWindowState(pkg, splash, 11L)
        val last = h.outcomes.single()
        assertTrue("expected SCAN_FAILED but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.SCAN_FAILED)
        assertNull(h.engine.activeSessionId)
    }
}
