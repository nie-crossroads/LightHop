package com.lighthop.app.core.engine

import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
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

/** T34: read-only preview timing, cancellation, expiry and isolation from the click path. */
@OptIn(ExperimentalCoroutinesApi::class)
class PreviewEngineTest {

    private val pkg = "com.example.app"
    private val activity = "$pkg.SplashActivity"
    private val window = RectI(0, 0, 1080, 2400)
    private val windowId = 42L

    private class FakeClock : MonotonicClock {
        var now = 1_000L
        override fun nowMs(): Long = now
    }

    private class QueueScanner : NodeScanner {
        val results = ArrayDeque<ScanOutcome>()
        var calls = 0
        override fun scan(packageName: String, windowId: Long, expectedIdentity: AppIdentity?): ScanOutcome {
            calls += 1
            return results.removeFirstOrNull() ?: emptyOutcome()
        }
        private fun emptyOutcome() = ScanOutcome(emptyList(), complete = true, windowBounds = RectI(0, 0, 1080, 2400))
    }

    private fun skip(id: String = "$pkg:id/skip_btn") = NodeSnapshot(
        id, RectI(800, 200, 1040, 320), "android.widget.Button", true
    )

    private fun outcome(vararg nodes: NodeSnapshot, complete: Boolean = true) =
        ScanOutcome(nodes.toList(), complete, RectI(0, 0, 1080, 2400))

    private class Fixture(scope: TestScope) {
        val clock = FakeClock()
        val scanner = QueueScanner()
        val outcomes = mutableListOf<PreviewOutcome>()
        val engine = PreviewEngine(scope, clock, scanner) { outcomes += it }
    }

    private fun request(timeoutMs: Int = 8000) = PreviewRequest(7, pkg, activity, timeoutMs)

    @Test
    fun uniqueCandidate_finishesWithMetadata_andStopsAllFurtherScans() = runTest {
        val f = Fixture(this)
        f.scanner.results += outcome(skip(), NodeSnapshot("$pkg:id/other", RectI(0, 0, 10, 10), "android.widget.Button", true))
        f.engine.start(request())
        f.engine.onWindowState(pkg, activity, windowId, 0)
        runCurrent()

        val matched = f.outcomes.single() as PreviewOutcome.Matched
        assertEquals("$pkg:id/skip_btn", matched.candidate.viewId)
        assertNull(f.engine.activeRequestId)
        f.engine.onContentChanged(pkg, windowId)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(1, f.scanner.calls)
        assertEquals(1, f.outcomes.size)
    }

    @Test
    fun t34_cancel_beforeMatchDestroysRequest_andIgnoresLaterPages() = runTest {
        val f = Fixture(this)
        f.engine.start(request())
        f.engine.cancel()
        runCurrent()
        assertTrue(f.outcomes.single() is PreviewOutcome.Cancelled)

        // The page appears after cancellation: no scan, no candidate, no authorization.
        f.engine.onWindowState(pkg, activity, windowId, 0)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(0, f.scanner.calls)
        assertEquals(1, f.outcomes.size)
    }

    @Test
    fun t34_otherPackageOrActivity_neverScanned() = runTest {
        val f = Fixture(this)
        f.engine.start(request())
        f.engine.onWindowState("other.pkg", activity, windowId, 0)
        f.engine.onWindowState(pkg, "$pkg.OtherActivity", windowId, 0)
        f.engine.onContentChanged(pkg, windowId)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(0, f.scanner.calls)
        assertTrue(f.outcomes.isEmpty())
    }

    @Test
    fun t34_timeout_destroysRequestAndLaterContentCannotMatch() = runTest {
        val f = Fixture(this)
        f.scanner.results += outcome()
        f.engine.start(request(timeoutMs = 8000))
        f.engine.onWindowState(pkg, activity, windowId, 0)
        runCurrent()
        assertEquals(1, f.scanner.calls)

        // Scanning stops at the 8s limit even without new events.
        advanceTimeBy(8001)
        runCurrent()
        assertEquals(PreviewOutcome.Failed(7, RejectReason.EXPIRED), f.outcomes.single())
        assertNull(f.engine.activeRequestId)

        f.scanner.results += outcome(skip())
        f.engine.onContentChanged(pkg, windowId)
        advanceTimeBy(1000)
        runCurrent()
        assertEquals(1, f.scanner.calls)
    }

    @Test
    fun ambiguousOrIncomplete_failsTerminallyWithoutClick() = runTest {
        val f = Fixture(this)
        f.scanner.results += outcome(skip(), skip())
        f.engine.start(request())
        f.engine.onWindowState(pkg, activity, windowId, 0)
        runCurrent()
        assertEquals(PreviewOutcome.Failed(7, RejectReason.AMBIGUOUS), f.outcomes.single())

        val second = Fixture(this)
        second.scanner.results += outcome(skip(), complete = false)
        second.engine.start(request())
        second.engine.onWindowState(pkg, activity, windowId, 0)
        runCurrent()
        assertEquals(PreviewOutcome.Failed(7, RejectReason.INCOMPLETE_SCAN), second.outcomes.single())
    }

    @Test
    fun contentEventsCoalesce_andScanBudgetIsBounded() = runTest {
        val f = Fixture(this)
        f.engine.start(request())
        f.engine.onWindowState(pkg, activity, windowId, 0)
        runCurrent()
        assertEquals(1, f.scanner.calls)
        repeat(12) {
            f.engine.onContentChanged(pkg, windowId)
            advanceTimeBy(150)
            runCurrent()
        }
        assertEquals(8, f.scanner.calls)
        val last = f.outcomes.last()
        assertTrue(last is PreviewOutcome.Failed && last.reason == RejectReason.BUDGET_EXHAUSTED)
    }

    @Test
    fun serviceDisconnectOrIdentityLoss_cancelsWithoutCandidate() = runTest {
        val f = Fixture(this)
        f.engine.start(request())
        f.engine.onWindowState(pkg, activity, windowId, 0)
        runCurrent()
        f.engine.onServiceDisconnected()
        runCurrent()
        assertEquals(PreviewOutcome.Cancelled(7, RejectReason.SERVICE_DISCONNECTED), f.outcomes.single())

        val g = Fixture(this)
        g.engine.start(request())
        g.engine.onWindowState(pkg, activity, -1L, 0)
        runCurrent()
        assertEquals(PreviewOutcome.Failed(7, RejectReason.STALE_WINDOW), g.outcomes.single())
        assertEquals(0, g.scanner.calls)
    }

    @Test
    fun alreadyExpiredWindowEvent_isRejectedWithoutScan() = runTest {
        val f = Fixture(this)
        f.engine.start(request(timeoutMs = 3000))
        f.engine.onWindowState(pkg, activity, windowId, eventAgeMs = 3500)
        runCurrent()
        assertEquals(PreviewOutcome.Failed(7, RejectReason.EXPIRED), f.outcomes.single())
        assertEquals(0, f.scanner.calls)
    }
}
