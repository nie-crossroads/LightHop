package com.lighthop.app.core.engine

import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.model.AppIdentity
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
 * P2 guarded-execution tests (virtual time):
 * single click per session, fresh verification, confirmation/unconfirmed separation,
 * T19–T21 and T26–T28 execution results, interruption injection between check and action,
 * event storms, large/truncated trees and click-port failures.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExecutionEngineTest {

    private val pkg = "com.lighthop.testapp"
    private val splash = "com.lighthop.testapp.SplashActivity"
    private val content = "com.lighthop.testapp.ContentActivity"
    private val fakeAd = "com.lighthop.testapp.FakeAdActivity"
    private val skipId = "$pkg:id/skip_btn"
    private val window = RectI(0, 0, 1080, 2400)

    private fun rule(
        id: String = "r1",
        regions: Set<Region> = setOf(Region.ANY),
        timeoutMs: Int = 5000,
        enabled: Boolean = true
    ) = CompiledRule(
        id = id,
        packageName = pkg,
        activity = resolveActivityName(pkg, ".SplashActivity"),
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

    private class HookScanner : NodeScanner {
        var calls: Int = 0
            private set
        var defaultOutcome: () -> ScanOutcome = { noMatch() }
        val queue = ArrayDeque<() -> ScanOutcome>()
        var onCall: (Int) -> Unit = {}

        override fun scan(packageName: String, windowId: Long, expectedIdentity: AppIdentity?): ScanOutcome {
            calls++
            onCall(calls)
            val next = if (queue.isNotEmpty()) queue.removeFirst() else defaultOutcome
            return next()
        }

        companion object {
            fun noMatch() = ScanOutcome(emptyList(), complete = true, windowBounds = RectI(0, 0, 1080, 2400))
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
        val scanner: HookScanner,
        val clicker: RecordingClicker,
        val outcomes: MutableList<SessionOutcome>,
        val scans: MutableList<ScanReport>,
        val verifications: MutableList<VerificationReport>,
        val starts: MutableList<Long>
    )

    private fun Harness.confirm(windowId: Long = 90L) {
        engine.onWindowState(pkg, content, windowId)
    }

    private fun TestScope.harness(
        rules: List<CompiledRule> = listOf(rule()),
        allowedPackages: Set<String> = setOf(pkg),
        config: RecognitionConfig = RecognitionConfig(),
        confirmed: Map<String, String> = mapOf(pkg to resolveActivityName(pkg, ".ContentActivity")),
        clicker: RecordingClicker = RecordingClicker()
    ): Harness {
        val outcomes = mutableListOf<SessionOutcome>()
        val scans = mutableListOf<ScanReport>()
        val verifications = mutableListOf<VerificationReport>()
        val starts = mutableListOf<Long>()
        val scanner = HookScanner()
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
                version = 1L,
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

    // ---- T19 / T20 / T21 execution results ----

    @Test
    fun t20_buttonMovedOutOfAllowedRegion_beforeVerification_oldPositionNeverClicked_thenFreshTargetClickedOnce() = runTest {
        val h = harness(rules = listOf(rule(regions = setOf(Region.LEFT_LOW))))
        h.scanner.queue += { outcome(skipNode("LEFT_LOW")) }   // recognition scan
        h.scanner.queue += { outcome(skipNode("RIGHT_LOW")) }  // verification scan: moved out of region
        h.scanner.queue += { outcome(skipNode("LEFT_LOW")) }   // later re-recognition
        h.scanner.queue += { outcome(skipNode("LEFT_LOW")) }   // later verification

        h.engine.onWindowState(pkg, splash, 11L)
        // Old locator (LEFT_LOW) was discarded because fresh verification rejected the moved target.
        assertEquals(0, h.clicker.requests.size)
        assertEquals(RejectReason.OUT_OF_REGION, h.verifications.single().reason)
        assertTrue("session must keep waiting inside the remaining time", h.outcomes.isEmpty())
        assertNull(h.engine.awaitingConfirmationSessionId)

        advance(200)
        h.engine.onContentChanged(pkg, 11L)
        advance(100)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(boundsAt("LEFT_LOW"), h.clicker.requests.single().bounds)
        assertTrue(h.outcomes.last() is SessionOutcome.ActionSubmitted)
        // RIGHT_LOW was never clicked.
        assertTrue(h.clicker.requests.none { it.bounds == boundsAt("RIGHT_LOW") })
    }

    @Test
    fun t20_buttonMovedWithinAllowedRegion_clickUsesFreshBoundsOnly() = runTest {
        val h = harness(rules = listOf(rule(regions = setOf(Region.LEFT_LOW, Region.TOP_RIGHT))))
        h.scanner.queue += { outcome(skipNode("LEFT_LOW")) }
        h.scanner.queue += { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(boundsAt("TOP_RIGHT"), h.clicker.requests.single().bounds)
        assertTrue(h.verifications.single().candidate)
    }

    @Test
    fun t21_sameIdInsideAndOutsideRegion_isAmbiguous_zeroClicks() = runTest {
        val h = harness(rules = listOf(rule(regions = setOf(Region.LEFT_LOW))))
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW"), skipNode("RIGHT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        val last = h.outcomes.single()
        assertTrue("expected AMBIGUOUS but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.AMBIGUOUS)
        assertEquals(0, h.clicker.requests.size)
        assertEquals(1, h.scanner.calls)
    }

    @Test
    fun t19_restrictedRule_movedButton_neverFallsBackToAny_andNeverClicks() = runTest {
        val h = harness(rules = listOf(rule(regions = setOf(Region.LEFT_LOW, Region.TOP_RIGHT, Region.TOP_LEFT))))
        h.scanner.queue += { outcome() }
        h.scanner.queue += { outcome(skipNode("CENTER")) }
        h.scanner.queue += { outcome(skipNode("RIGHT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        advance(200)
        h.engine.onContentChanged(pkg, 11L)
        advance(100)
        assertEquals(RejectReason.OUT_OF_REGION, h.scans.last().reason)
        advance(5000)
        assertTrue(h.outcomes.last() is SessionOutcome.Rejected)
        assertEquals(0, h.clicker.requests.size)
    }

    // ---- T26 / T27 / T28 on the execution path ----

    @Test
    fun t26_nonSplashPage_isNeverScannedOrClicked_evenWithSameIdButton() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, content, 42L) // deep link / back to content page with same ID
        h.engine.onContentChanged(pkg, 42L)
        advance(1000)

        assertEquals(0, h.starts.size)
        assertEquals(0, h.scanner.calls)
        assertEquals(0, h.outcomes.size)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun t26_secondSplashDuringCooldown_isIgnored_oneAttemptPerLaunch() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        h.confirm(90L)
        assertEquals(1, h.clicker.requests.size)

        // Another splash launch immediately after (second ad / re-entry) is inside the cooldown.
        h.engine.onWindowState(pkg, splash, 12L)
        h.engine.onWindowState(pkg, splash, 13L)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(1, h.outcomes.count { it is SessionOutcome.ActionSubmitted })

        // Only a new launch after the cooldown may be attempted again, still once.
        advance(3000)
        h.engine.onWindowState(pkg, splash, 14L)
        assertEquals(2, h.clicker.requests.size)
        h.engine.onWindowState(pkg, splash, 14L)
        h.engine.onContentChanged(pkg, 14L)
        advance(500)
        assertEquals(2, h.clicker.requests.size)
    }

    @Test
    fun t27_neverClickableWithContentUpdates_usesBudgetThenExhausts_zeroClicks() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 8000)))
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT", clickable = false)) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(RejectReason.NOT_CLICKABLE, h.scans.single().reason)
        repeat(8) {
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
    fun t28_sameActivitySameWindowSwitch_neverConfirms_andOnlyButtonDisappearanceIsNotSuccess() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(1, h.outcomes.size)

        // Same window/activity page switch arrives as content changes or a duplicate window state.
        h.engine.onWindowState(pkg, splash, 11L)
        repeat(5) { h.engine.onContentChanged(pkg, 11L) }
        advance(900)
        assertNull("must still be observing", h.outcomes.last() as? SessionOutcome.Confirmed)
        assertEquals(1, h.outcomes.size)
        assertEquals(2, h.scanner.calls) // observation never scans

        // No positive evidence inside the 1s observation window -> unconfirmed, not success.
        advance(100)
        val unconfirmed = h.outcomes.last() as SessionOutcome.Unconfirmed
        assertEquals(RejectReason.CONFIRMATION_TIMEOUT, unconfirmed.reason)
        assertEquals(0, h.outcomes.count { it is SessionOutcome.Confirmed })
        assertEquals(1, h.clicker.requests.size)
    }

    // ---- Confirmation evidence ----

    @Test
    fun delayedWindowEvent_doesNotRestartExpiredDeadline() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }
        h.engine.onWindowState(pkg, splash, 11L, eventAgeMs = 5000)
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.scanner.calls)
    }

    @Test
    fun lastLookupAlsoRequiresScanBudget() = runTest {
        val h = harness(config = RecognitionConfig(maxScansPerSession = 2))
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        assertEquals(RejectReason.BUDGET_EXHAUSTED, (h.outcomes.single() as SessionOutcome.Rejected).reason)
    }

    @Test
    fun t26_returnToAlreadyClickedWindowAfterCooldown_doesNotClickAgain() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
        h.engine.onWindowState(pkg, splash, 11L)
        h.confirm()
        advance(3500)
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun t26_windowSeenDuringCooldown_isNotANewLaunchWhenEventRepeats() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
        h.engine.onWindowState(pkg, splash, 11L)
        h.confirm()
        advance(400)
        h.engine.onWindowState(pkg, splash, 12L)
        advance(3000)
        h.engine.onWindowState(pkg, splash, 12L)
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun evidenceQueuedBeforeSubmission_doesNotConfirmThisClick() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }
        advance(500)
        h.engine.onWindowState(pkg, splash, 11L)
        advance(30)
        h.engine.onWindowState(pkg, content, 12L, eventAgeMs = 200)
        assertEquals(0, h.outcomes.filterIsInstance<SessionOutcome.Confirmed>().size)
        assertEquals(RejectReason.STALE_WINDOW, (h.outcomes.last() as SessionOutcome.Unconfirmed).reason)
    }

    @Test
    fun evidenceAtDeadline_beforeTimerCallback_isNotConfirmed() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }
        h.engine.onWindowState(pkg, splash, 11L)
        advanceTimeBy(1000) // timer is queued, but has not run yet
        h.confirm()
        assertEquals(0, h.outcomes.filterIsInstance<SessionOutcome.Confirmed>().size)
        assertEquals(RejectReason.CONFIRMATION_TIMEOUT, (h.outcomes.last() as SessionOutcome.Unconfirmed).reason)
    }

    @Test
    fun t07_windowResizedBetweenReads_cannotReuseCandidate() = runTest {
        val h = harness()
        h.scanner.queue += { outcome(skipNode("TOP_LEFT")) }
        h.scanner.queue += { outcome(skipNode("TOP_LEFT")).copy(windowBounds = RectI(0, 0, 2400, 1080)) }
        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun confirmation_requiresKnownContentActivityInANewWindow() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.outcomes.size)

        // Known content activity but the same splash window ID (same-window reuse) is not evidence.
        h.engine.onWindowState(pkg, content, 11L)
        val unconfirmed = h.outcomes.last() as SessionOutcome.Unconfirmed
        assertEquals(RejectReason.STALE_WINDOW, unconfirmed.reason)
        assertEquals(1, h.outcomes.count { it is SessionOutcome.Unconfirmed })
        assertNull(h.engine.awaitingConfirmationSessionId)
        assertEquals(1, h.clicker.requests.size)
        // Content page has no rule: no new session, no scan, no extra click.
        assertEquals(2, h.scanner.calls)
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun confirmation_otherPageOrExternalApp_isUnconfirmed_andNeverClicksAgain() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)

        // Another ad-like page of the same package (not the confirmed content page).
        h.engine.onWindowState(pkg, fakeAd, 88L)
        val unconfirmed = h.outcomes.last() as SessionOutcome.Unconfirmed
        assertEquals(RejectReason.STALE_WINDOW, unconfirmed.reason)
        assertEquals(0, h.outcomes.count { it is SessionOutcome.Confirmed })
        // FakeAd has no splash rule -> no session, no scan, no second click.
        h.engine.onContentChanged(pkg, 88L)
        advance(1500)
        assertEquals(2, h.scanner.calls)
        assertEquals(1, h.clicker.requests.size)

        // After cooldown, a fresh splash launch is a new round and may be attempted once.
        advance(3000)
        h.engine.onWindowState(pkg, splash, 15L)
        h.confirm(95L)
        assertEquals(2, h.clicker.requests.size)
        assertEquals(1, h.outcomes.count { it is SessionOutcome.Confirmed })
    }

    @Test
    fun confirmation_externalPackageSwitch_cancelsObservation_noExtraClick() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        h.engine.onWindowState("com.other.app", "com.other.app.MainActivity", 7L)
        val unconfirmed = h.outcomes.last() as SessionOutcome.Unconfirmed
        assertEquals(RejectReason.STALE_WINDOW, unconfirmed.reason)

        // A known content page arriving after the observation already ended is not counted.
        h.engine.onWindowState(pkg, content, 90L)
        advance(2000)
        assertEquals(0, h.outcomes.count { it is SessionOutcome.Confirmed })
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun confirmation_exactOneSecondDeadline_andNeverScansOrClicksDuringObservation() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(2, h.scanner.calls)
        repeat(20) { h.engine.onContentChanged(pkg, 11L) }
        advance(999)
        assertTrue("observation must still be pending at 999ms", h.engine.awaitingConfirmationSessionId != null)
        assertEquals(1, h.outcomes.size)
        assertEquals(2, h.scanner.calls)

        advance(1)
        val unconfirmed = h.outcomes.last() as SessionOutcome.Unconfirmed
        assertEquals(RejectReason.CONFIRMATION_TIMEOUT, unconfirmed.reason)
        assertNull(h.engine.awaitingConfirmationSessionId)
        advance(10_000)
        assertEquals(2, h.scanner.calls)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(2, h.outcomes.size)
    }

    @Test
    fun confirmation_noConfiguredContentPage_neverReportsSuccess() = runTest {
        val h = harness(confirmed = emptyMap())
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(2, h.outcomes.size)
        assertTrue(h.outcomes.first() is SessionOutcome.ActionSubmitted)
        val unconfirmed = h.outcomes.last() as SessionOutcome.Unconfirmed
        assertEquals(RejectReason.NO_POST_CONDITION, unconfirmed.reason)
        assertNull(h.engine.awaitingConfirmationSessionId)

        // Even a content-page window later cannot retroactively confirm.
        h.confirm(90L)
        advance(2000)
        assertEquals(0, h.outcomes.count { it is SessionOutcome.Confirmed })
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun confirmation_pause_policyUpdate_disconnect_cancelObservation_withoutReplay() = runTest {
        // Pause during observation.
        run {
            val h = harness()
            h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
            h.engine.onWindowState(pkg, splash, 11L)
            h.engine.setRunning(false)
            assertTrue((h.outcomes.last() as SessionOutcome.Unconfirmed).reason == RejectReason.SERVICE_PAUSED)
            h.engine.setRunning(true)
            advance(5000)
            h.engine.onContentChanged(pkg, 11L)
            h.confirm(90L)
            advance(500)
            assertEquals(0, h.outcomes.count { it is SessionOutcome.Confirmed })
            assertEquals(1, h.clicker.requests.size)
            assertEquals(2, h.scanner.calls)
        }
        // Policy update during observation.
        run {
            val h = harness()
            h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
            h.engine.onWindowState(pkg, splash, 11L)
            h.engine.updatePolicy(
                RecognitionPolicy(1L, setOf(pkg), listOf(rule()), mapOf(pkg to resolveActivityName(pkg, ".ContentActivity")))
            )
            assertEquals(RejectReason.POLICY_CHANGED, (h.outcomes.last() as SessionOutcome.Unconfirmed).reason)
            advance(5000)
            assertEquals(1, h.clicker.requests.size)
        }
        // Service disconnect during observation.
        run {
            val h = harness()
            h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
            h.engine.onWindowState(pkg, splash, 11L)
            h.engine.onServiceDisconnected()
            assertEquals(RejectReason.SERVICE_DISCONNECTED, (h.outcomes.last() as SessionOutcome.Unconfirmed).reason)
            advance(5000)
            assertEquals(1, h.clicker.requests.size)
        }
        // Window identity lost during observation.
        run {
            val h = harness()
            h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
            h.engine.onWindowState(pkg, splash, 11L)
            h.engine.onWindowIdentityLost()
            assertEquals(RejectReason.STALE_WINDOW, (h.outcomes.last() as SessionOutcome.Unconfirmed).reason)
            advance(5000)
            assertEquals(1, h.clicker.requests.size)
        }
    }

    // ---- Click port results: never retried ----

    @Test
    fun clickRefused_endsUnconfirmed_noRetryWithinOrAcrossSession() = runTest {
        val h = harness()
        h.clicker.result = { ClickResult.Refused }
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(2, h.scanner.calls)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(1, h.outcomes.size)
        val unconfirmed = h.outcomes.single() as SessionOutcome.Unconfirmed
        assertEquals(RejectReason.CLICK_REFUSED, unconfirmed.reason)
        assertNull(h.engine.activeSessionId)
        assertNull(h.engine.awaitingConfirmationSessionId)

        h.engine.onContentChanged(pkg, 11L)
        advance(1500)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(1, h.outcomes.size)
        assertEquals(0, h.outcomes.count { it is SessionOutcome.Confirmed })
    }

    @Test
    fun clickFailed_isUnconfirmed_noRetry() = runTest {
        val h = harness()
        h.clicker.result = { ClickResult.Failed }
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)
        val unconfirmed = h.outcomes.single() as SessionOutcome.Unconfirmed
        assertEquals(RejectReason.CLICK_FAILED, unconfirmed.reason)
        advance(5000)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(1, h.outcomes.size)
    }

    @Test
    fun clickerThrows_isClickFailed_noRetry() = runTest {
        val h = harness()
        h.clicker.result = { throw IllegalStateException("boom") }
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)
        val unconfirmed = h.outcomes.single() as SessionOutcome.Unconfirmed
        assertEquals(RejectReason.CLICK_FAILED, unconfirmed.reason)
        advance(5000)
        assertEquals(1, h.clicker.requests.size)
    }

    @Test
    fun clickNotActionable_rejectedBeforeAction_noRetry() = runTest {
        val h = harness()
        h.clicker.result = { ClickResult.NotActionable(RejectReason.AMBIGUOUS) }
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.clicker.requests.size)
        val rejected = h.outcomes.single() as SessionOutcome.Rejected
        assertEquals(RejectReason.AMBIGUOUS, rejected.reason)
        h.engine.onContentChanged(pkg, 11L)
        advance(1000)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(1, h.outcomes.size)
    }

    // ---- Verification failures ----

    @Test
    fun verificationTargetVanished_oldLocatorDiscarded_laterStableTargetClickedOnce() = runTest {
        val h = harness()
        h.scanner.queue += { outcome(skipNode("LEFT_LOW")) }   // recognition
        h.scanner.queue += { outcome() }                       // verification: target vanished
        h.scanner.queue += { outcome(skipNode("CENTER")) }     // later re-recognition
        h.scanner.queue += { outcome(skipNode("CENTER")) }     // later verification

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        assertEquals(RejectReason.NO_MATCH, h.verifications.single().reason)
        assertEquals(1, h.scans.size) // old locator never reused; still waiting
        assertTrue(h.outcomes.isEmpty())

        advance(200)
        h.engine.onContentChanged(pkg, 11L)
        advance(100)
        assertEquals(1, h.clicker.requests.size)
        assertEquals(boundsAt("CENTER"), h.clicker.requests.single().bounds)
        assertTrue(h.outcomes.single() is SessionOutcome.ActionSubmitted)
    }

    @Test
    fun verificationAmbiguous_endsRejected_zeroClicks() = runTest {
        val h = harness()
        h.scanner.queue += { outcome(skipNode("LEFT_LOW")) }
        h.scanner.queue += { outcome(skipNode("LEFT_LOW"), skipNode("TOP_RIGHT")) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        assertEquals(RejectReason.AMBIGUOUS, h.verifications.single().reason)
        val last = h.outcomes.single()
        assertTrue("expected Rejected(AMBIGUOUS) but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.AMBIGUOUS)
        assertEquals(2, h.scanner.calls)
    }

    @Test
    fun verificationTruncatedScan_endsRejected_zeroClicks() = runTest {
        val h = harness()
        h.scanner.queue += { outcome(skipNode("LEFT_LOW"), complete = true) }
        h.scanner.queue += { outcome(skipNode("LEFT_LOW"), complete = false) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        assertEquals(RejectReason.INCOMPLETE_SCAN, h.verifications.single().reason)
        val last = h.outcomes.single()
        assertTrue("expected INCOMPLETE_SCAN but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.INCOMPLETE_SCAN)
    }

    // ---- Interruptions injected while checking / before execution ----

    @Test
    fun t08_pauseDuringRecognitionScan_cancelsWithoutVerificationOrClick() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
        h.scanner.onCall = { call -> if (call == 1) h.engine.setRunning(false) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(1, h.scanner.calls)
        assertEquals(0, h.clicker.requests.size)
        assertEquals(0, h.verifications.size)
        val last = h.outcomes.single()
        assertTrue("expected SERVICE_PAUSED but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.SERVICE_PAUSED)
    }

    @Test
    fun t08_pauseBetweenCheckAndClaim_cancelsWithoutClick() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
        h.scanner.onCall = { call -> if (call == 2) h.engine.setRunning(false) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        val last = h.outcomes.single()
        assertTrue("expected SERVICE_PAUSED but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.SERVICE_PAUSED)
    }

    @Test
    fun t08_ruleUpdateBetweenCheckAndClaim_cancelsWithoutClick() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
        h.scanner.onCall = { call ->
            if (call == 2) {
                h.engine.updatePolicy(
                    RecognitionPolicy(
                        version = 2L,
                        allowedPackages = setOf(pkg),
                        rules = listOf(rule(id = "r2")),
                        confirmedContentActivities = mapOf(pkg to resolveActivityName(pkg, ".ContentActivity"))
                    )
                )
            }
        }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        val last = h.outcomes.single()
        assertTrue("expected POLICY_CHANGED but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.POLICY_CHANGED)
    }

    @Test
    fun t08_serviceDisconnectBetweenCheckAndClaim_cancelsWithoutClick() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
        h.scanner.onCall = { call -> if (call == 2) h.engine.onServiceDisconnected() }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        val last = h.outcomes.single()
        assertTrue("expected SERVICE_DISCONNECTED but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.SERVICE_DISCONNECTED)
    }

    @Test
    fun t07_switchToAnotherAppBetweenCheckAndClaim_cancelsWithoutClick() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
        h.scanner.onCall = { call -> if (call == 2) h.engine.onWindowState(pkg, content, 99L) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        val last = h.outcomes.single()
        assertTrue("expected STALE_WINDOW but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.STALE_WINDOW)
        // The content page itself must never be scanned.
        advance(1000)
        assertEquals(2, h.scanner.calls)
    }

    @Test
    fun t07_rotationNewWindowIdBetweenCheckAndClaim_cancelsWithoutClick() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }
        h.scanner.onCall = { call -> if (call == 2) h.engine.onWindowState(pkg, splash, 99L) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        val last = h.outcomes.single()
        assertTrue("expected STALE_WINDOW but was $last", last is SessionOutcome.Cancelled && last.reason == RejectReason.STALE_WINDOW)
        // Same launch window event must not re-open a session through the cooldown.
        advance(1000)
        h.engine.onWindowState(pkg, splash, 99L)
        assertEquals(0, h.clicker.requests.size)
        assertEquals(2, h.scanner.calls)
    }

    // ---- Event storms / budgets / large trees ----

    @Test
    fun denseContentEvents_at120ms_exhaustBudget_zeroClicks() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 8000)))
        h.scanner.defaultOutcome = { outcome() }

        h.engine.onWindowState(pkg, splash, 11L)
        repeat(10) {
            advance(120)
            h.engine.onContentChanged(pkg, 11L)
        }
        assertEquals(8, h.scanner.calls)
        val last = h.outcomes.last()
        assertTrue("expected BUDGET_EXHAUSTED but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.BUDGET_EXHAUSTED)
        assertEquals(0, h.clicker.requests.size)
        assertEquals(0, h.outcomes.count { it is SessionOutcome.ActionSubmitted })
    }

    @Test
    fun continuousDenseEvents_neverExtendDeadline_zeroClicks() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 5000)))
        h.scanner.defaultOutcome = { outcome() }

        h.engine.onWindowState(pkg, splash, 11L)
        repeat(300) {
            advance(20)
            h.engine.onContentChanged(pkg, 11L)
        }
        assertEquals(1, h.scanner.calls)
        val last = h.outcomes.single()
        assertTrue("expected EXPIRED but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.EXPIRED)
        assertEquals(0, h.clicker.requests.size)
    }

    @Test
    fun denseEventsDuringActiveSession_neverClickMoreThanOnce() = runTest {
        val h = harness(rules = listOf(rule(timeoutMs = 8000)))
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        // One click happened; 100 content events during observation must not trigger another.
        repeat(100) {
            h.engine.onContentChanged(pkg, 11L)
            advance(10)
        }
        assertEquals(1, h.clicker.requests.size)
        assertEquals(1, h.outcomes.count { it is SessionOutcome.ActionSubmitted })
        assertEquals(2, h.scanner.calls)
    }

    @Test
    fun largeTruncatedTreeAtRecognition_neverCandidatesOrClicks() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW"), complete = false) }

        h.engine.onWindowState(pkg, splash, 11L)
        assertEquals(0, h.clicker.requests.size)
        assertEquals(0, h.verifications.size)
        val last = h.outcomes.single()
        assertTrue("expected INCOMPLETE_SCAN but was $last", last is SessionOutcome.Rejected && last.reason == RejectReason.INCOMPLETE_SCAN)
    }

    @Test
    fun idleAfterSession_neverPollsOrClicks() = runTest {
        val h = harness()
        h.scanner.defaultOutcome = { outcome(skipNode("LEFT_LOW")) }

        h.engine.onWindowState(pkg, splash, 11L)
        h.confirm(90L)
        val scansAfter = h.scanner.calls
        val clicksAfter = h.clicker.requests.size
        advance(120_000)
        assertEquals(scansAfter, h.scanner.calls)
        assertEquals(clicksAfter, h.clicker.requests.size)
        assertEquals(2, h.outcomes.size)
    }
}
