package com.lighthop.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.config.DebugTargets
import com.lighthop.app.core.accessibility.ServiceHandle
import com.lighthop.app.core.diagnostics.ProbeState
import com.lighthop.app.core.diagnostics.RecognitionProbe
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.rules.AutomaticSkip
import com.lighthop.app.data.AndroidAppInfoProvider
import com.lighthop.app.debug.RecognitionTestHooks
import com.lighthop.app.debug.TestGraph
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P2 real-device execution checks against the controlled test application (OnePlus Ace 5).
 *
 * Every positive case must produce exactly one submitted click and one confirmed content
 * window. Every negative case must submit zero clicks. Fixture-side counters (skip presses
 * reported by the controlled app) are checked independently of the service counters.
 */
@RunWith(AndroidJUnit4::class)
class ServiceRecognitionTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetPackage = DebugTargets.TEST_PACKAGE

    companion object {
        private var originalServices: String? = null
        private var hostScenario: ActivityScenario<MainActivity>? = null

        @JvmStatic
        @BeforeClass
        fun rememberSettings() {
            originalServices = DeviceTestSupport.currentEnabledServices()
        }

        @JvmStatic
        @AfterClass
        fun restoreSettings() {
            val services = originalServices ?: return
            try {
                DeviceTestSupport.shell("am force-stop com.lighthop.testapp")
                hostScenario?.close()
                hostScenario = null
            } finally {
                DeviceTestSupport.restoreAccessibilitySettings(services)
            }
        }

        @JvmStatic
        @AfterClass
        fun restoreAppDefaults() {
            val graph = TestGraph.of(InstrumentationRegistry.getInstrumentation().targetContext)
            runBlocking {
                graph.settings().setMasterEnabled(false)
                graph.settings().setRecordingEnabled(false)
                graph.config().setAppEnabled(DebugTargets.TEST_PACKAGE, false)
            }
        }
    }

    @Before
    fun setUp() {
        DeviceTestSupport.shell("am force-stop $targetPackage")
        if (!DeviceTestSupport.isConnected()) {
            // ColorOS freezes cached app processes; keep the app foreground (resumed) while
            // enabling so the system can bind the service to this process. The host activity
            // stays open so the bound service keeps observing the controlled test app.
            if (hostScenario == null) {
                hostScenario = ActivityScenario.launch(MainActivity::class.java)
            }
            DeviceTestSupport.rebindAccessibilityService()
            val connected = DeviceTestSupport.waitUntil(15_000) { DeviceTestSupport.isConnected() }
            if (!connected) {
                fail(
                    "Accessibility service did not connect; probe=${RecognitionProbe.state.value}, " +
                        "enabled=${DeviceTestSupport.currentAccessibilityEnabled()}"
                )
            }
        }
        SystemClock.sleep(300)
        // P3: the service consumes the repository-driven policy. Select the verified
        // controlled test app, keep recording off and enable the master switch for this suite.
        val graph = TestGraph.of(instrumentation.targetContext)
        runBlocking {
            graph.settings().setRecordingEnabled(false)
            graph.config().setAppEnabled(targetPackage, true)
            graph.settings().setMasterEnabled(true)
        }
        graph.runtime().refreshInstalled()
        val ready = DeviceTestSupport.waitUntil(6000) {
            val snap = graph.runtime().snapshot.value
            snap.loaded && snap.masterEnabled && targetPackage in snap.policy.allowedPackages &&
                TestGraph.enginePolicyVersion() == snap.policy.version
        }
        if (!ready) {
            fail(
                "runtime policy not applied; allowed=${graph.runtime().snapshot.value.policy.allowedPackages}, " +
                    "engineVersion=${TestGraph.enginePolicyVersion()}"
            )
        }
        SystemClock.sleep(150)
        instrumentation.runOnMainSync { RecognitionTestHooks.resetSessionAndProbe() }
    }

    @After
    fun tearDown() {
        DeviceTestSupport.shell("am force-stop $targetPackage")
        SystemClock.sleep(150)
    }

    /** Starts a controlled test-app page through the shell, avoiding blocking the test thread. */
    private fun launchTestApp(
        activityName: String = "SplashActivity",
        pos: String? = null,
        type: String? = null,
        clickable: Boolean? = null,
        target: String? = null,
        clickableAfterMs: Long? = null,
        noise: Boolean? = null,
        extraNodes: Int? = null,
        splashCheck: Long? = null,
        contentCheck: Long? = null
    ) {
        val command = buildString {
            // -S force-stops the fixture first so every launch is an independent cold start
            // with a fresh splash task (a warm task would resume the previous page instead).
            append("am start -W -S -n $targetPackage/.$activityName")
            if (pos != null) append(" --es pos $pos")
            if (type != null) append(" --es type $type")
            if (clickable != null) append(" --ez clickable $clickable")
            if (target != null) append(" --es target $target")
            if (clickableAfterMs != null) append(" --el clickableAfterMs $clickableAfterMs")
            if (noise != null) append(" --ez noise $noise")
            if (extraNodes != null) append(" --ei extraNodes $extraNodes")
            if (splashCheck != null) append(" --el splashCheck $splashCheck")
            if (contentCheck != null) append(" --el contentCheck $contentCheck")
        }
        instrumentation.waitForIdleSync()
        DeviceTestSupport.shell(command)
    }

    private fun awaitProbe(timeoutMs: Long = 8000, label: String = "", condition: (ProbeState) -> Boolean): ProbeState {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val state = RecognitionProbe.state.value
            if (condition(state)) return state
            SystemClock.sleep(50)
        }
        fail("Probe condition not met within ${timeoutMs}ms; $label state=${RecognitionProbe.state.value}")
        error("unreachable")
    }

    /** Collects token-tagged broadcasts sent by the controlled test app to this package. */
    private class TokenInbox(context: Context, action: String) {
        private val appContext = context.applicationContext
        private val lock = Object()
        private val received = mutableListOf<Intent>()
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                synchronized(lock) {
                    received += intent
                    lock.notifyAll()
                }
            }
        }

        init {
            ContextCompat.registerReceiver(
                appContext, receiver, IntentFilter(action),
                "${DebugTargets.TEST_PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", null,
                ContextCompat.RECEIVER_EXPORTED
            )
        }

        fun awaitToken(tokenName: String, token: Long, timeoutMs: Long = 6000): Intent? {
            val deadline = SystemClock.uptimeMillis() + timeoutMs
            synchronized(lock) {
                while (true) {
                    received.firstOrNull { it.getLongExtra(tokenName, -1L) == token }?.let { return it }
                    val remaining = deadline - SystemClock.uptimeMillis()
                    if (remaining <= 0) return null
                    lock.wait(remaining)
                }
            }
        }

        fun countToken(tokenName: String, token: Long): Int = synchronized(lock) {
            received.count { it.getLongExtra(tokenName, -1L) == token }
        }

        fun close() {
            appContext.unregisterReceiver(receiver)
        }
    }

    /**
     * Launches the controlled splash page and asserts: one submitted click, one confirmed
     * content window, content opened by the skip button and pressed exactly once.
     */
    private fun assertPositiveOnce(
        pos: String? = null,
        token: Long,
        target: String? = null,
        clickableAfterMs: Long? = null
    ) {
        val inbox = TokenInbox(instrumentation.targetContext, "com.lighthop.testapp.CONTENT_OPENED")
        try {
            val before = RecognitionProbe.state.value
            val beforeSubmitted = before.actionsSubmitted
            val beforeConfirmed = before.actionsConfirmed
            launchTestApp(
                "SplashActivity", pos = pos, target = target,
                clickableAfterMs = clickableAfterMs, contentCheck = token
            )
            if (target == "MOVE") {
                val initial = awaitProbe { it.lastScanReason == RejectReason.OUT_OF_REGION }
                assertEquals(beforeSubmitted, initial.actionsSubmitted)
                instrumentation.targetContext.sendBroadcast(
                    Intent("$targetPackage.MOVE").setPackage(targetPackage)
                        .putExtra("contentCheck", token)
                )
            }
            val afterLaunch = RecognitionProbe.state.value
            val state = awaitProbe(
                10_000,
                label = "positive beforeSubmitted=$beforeSubmitted beforeConfirmed=$beforeConfirmed " +
                    "afterLaunchSubmitted=${afterLaunch.actionsSubmitted} afterLaunchConfirmed=${afterLaunch.actionsConfirmed}"
            ) {
                it.actionsSubmitted == beforeSubmitted + 1 &&
                    it.actionsConfirmed == beforeConfirmed + 1
            }
            val opened = inbox.awaitToken("contentCheck", token, 3000)
            assertNotNull("content page did not report opening", opened)
            assertTrue("content page must be opened by the skip button", opened!!.getBooleanExtra("openedBySkip", false))
            assertEquals("skip button must be pressed exactly once", 1, opened.getIntExtra("skipPresses", -1))
            assertEquals("no unconfirmed outcome expected", before.actionsUnconfirmed, state.actionsUnconfirmed)
            assertEquals("exactly one submitted click per launch", before.actionsSubmitted + 1, state.actionsSubmitted)
            assertEquals("exactly one confirmed skip per launch", before.actionsConfirmed + 1, state.actionsConfirmed)
            assertEquals("one verification per click", before.verifications + 1, state.verifications)
            // A short settle period must not reveal an illegal second click or duplicate opening.
            SystemClock.sleep(150)
            assertEquals("only one submitted click allowed", before.actionsSubmitted + 1, RecognitionProbe.state.value.actionsSubmitted)
            assertEquals("content page reported more than once", 1, inbox.countToken("contentCheck", token))
        } finally {
            inbox.close()
        }
    }

    /**
     * Launches the controlled splash page where a click must NOT happen, waits for the expected
     * recognition state and asserts zero submitted clicks plus zero presses at the fixture.
     */
    private fun launchNoClickSplash(
        expected: (ProbeState) -> Boolean,
        pos: String? = null,
        type: String? = null,
        clickable: Boolean? = null,
        target: String? = null,
        noise: Boolean? = null,
        extraNodes: Int? = null,
        probeTimeoutMs: Long = 8000
    ) {
        val inbox = TokenInbox(instrumentation.targetContext, "com.lighthop.testapp.SPLASH_CHECK")
        try {
            val beforeSubmitted = RecognitionProbe.state.value.actionsSubmitted
            val beforeConfirmed = RecognitionProbe.state.value.actionsConfirmed
            val token = SystemClock.elapsedRealtimeNanos()
            launchTestApp(
                "SplashActivity", pos = pos, type = type, clickable = clickable, target = target,
                noise = noise, extraNodes = extraNodes, splashCheck = token
            )
            val state = awaitProbe(
                probeTimeoutMs,
                label = "no-click beforeSubmitted=$beforeSubmitted beforeConfirmed=$beforeConfirmed"
            ) { expected(it) }
            val report = inbox.awaitToken("splashCheck", token, 8000)
            assertNotNull("controlled splash did not report state", report)
            assertEquals("skip button must not be pressed", 0, report!!.getIntExtra("presses", -1))
            assertEquals("no click may be submitted", beforeSubmitted, state.actionsSubmitted)
            assertEquals("no confirmation may be recorded", beforeConfirmed, state.actionsConfirmed)
            SystemClock.sleep(200)
            assertEquals("no click may be submitted later", beforeSubmitted, RecognitionProbe.state.value.actionsSubmitted)
        } finally {
            inbox.close()
        }
    }

    // ---- P2 positive path ----

    @Test
    fun positive_30ConsecutiveLaunchesEachClickedOnceAndConfirmed() {
        val positions = listOf("LEFT_LOW", "TOP_RIGHT", "TOP_LEFT", "RIGHT_LOW", "CENTER", null)
        repeat(30) { index ->
            // Random position on the sixth run of each group (no pinned extra).
            val pos = positions[index % positions.size]
            assertPositiveOnce(pos = pos, token = 10_000L + index)
            if ((index + 1) % 5 == 0) {
                instrumentation.sendStatus(2, android.os.Bundle().apply {
                    putString("progress", "confirmed ${index + 1}/30")
                })
            }
            if (index < 29) {
                // Respect the 3s per-package cooldown between separate launches.
                SystemClock.sleep(3100)
            }
        }
        val state = RecognitionProbe.state.value
        assertEquals(30, state.sessionsStarted)
        assertEquals(30, state.actionsSubmitted)
        assertEquals(30, state.actionsConfirmed)
        assertEquals(30, state.verifications)
        assertEquals(0, state.actionsUnconfirmed)
        assertEquals("all clicks must be confirmed", 0, (state.rejectedOutcomes[RejectReason.EXPIRED] ?: 0))
    }

    @Test
    fun positive_delayedClickableButton_clicksOnceAfterBecomingClickable() {
        val inbox = TokenInbox(instrumentation.targetContext, "com.lighthop.testapp.CONTENT_OPENED")
        try {
            val before = RecognitionProbe.state.value
            val token = SystemClock.elapsedRealtimeNanos()
            launchTestApp(
                "SplashActivity", pos = "TOP_RIGHT", clickableAfterMs = 3000, contentCheck = token
            )
            // While not clickable the engine observes NOT_CLICKABLE and submits nothing.
            val early = awaitProbe(6000) { it.lastScanReason == RejectReason.NOT_CLICKABLE }
            assertEquals(before.actionsSubmitted, early.actionsSubmitted)
            // After the button becomes clickable, one fresh verification and one click happen.
            val confirmed = awaitProbe(10_000) { it.actionsConfirmed == before.actionsConfirmed + 1 }
            val opened = inbox.awaitToken("contentCheck", token, 3000)
            assertNotNull("content page did not report opening", opened)
            assertEquals(1, opened!!.getIntExtra("skipPresses", -1))
            assertEquals(before.actionsSubmitted + 1, confirmed.actionsSubmitted)
            assertEquals(before.actionsSubmitted + 1, RecognitionProbe.state.value.actionsSubmitted)
        } finally {
            inbox.close()
        }
    }

    // ---- Negative: zero clicks ----

    @Test
    fun negative_ambiguousPage_isRejectedAsAmbiguous_zeroClicks() {
        val inbox = TokenInbox(instrumentation.targetContext, "com.lighthop.testapp.SPLASH_CHECK")
        try {
            val before = RecognitionProbe.state.value
            val token = SystemClock.elapsedRealtimeNanos()
            launchTestApp("AmbiguousActivity", splashCheck = token)
            val state = awaitProbe(8000) { (it.rejectedOutcomes[RejectReason.AMBIGUOUS] ?: 0) >= 1 }
            val report = inbox.awaitToken("splashCheck", token, 8000)
            assertNotNull(report)
            assertEquals(0, report!!.getIntExtra("presses", -1))
            assertEquals(1, state.sessionsStarted)
            assertEquals(0, state.candidateDecisions)
            assertEquals(before.actionsSubmitted, state.actionsSubmitted)
            assertEquals(0, state.actionsConfirmed)
        } finally {
            inbox.close()
        }
    }

    @Test
    fun negative_notClickableButton_isRejected_zeroClicks() {
        launchNoClickSplash(
            expected = { it.lastScanReason == RejectReason.NOT_CLICKABLE && it.candidateDecisions == 0 },
            pos = "TOP_RIGHT", clickable = false
        )
    }

    @Test
    fun negative_customSelfDrawnView_neverMatched_zeroClicks() {
        launchNoClickSplash(
            expected = { it.lastScanReason == RejectReason.NO_MATCH && it.candidateDecisions == 0 },
            pos = "TOP_RIGHT", type = "CUSTOM"
        )
    }

    @Test
    fun negative_textViewType_neverMatched_zeroClicks() {
        launchNoClickSplash(
            expected = { it.lastScanReason == RejectReason.NO_MATCH && it.candidateDecisions == 0 },
            pos = "TOP_RIGHT", type = "TEXT_VIEW"
        )
    }

    @Test
    fun negative_largeTree_isIncompleteScan_zeroClicks() {
        val inbox = TokenInbox(instrumentation.targetContext, "com.lighthop.testapp.SPLASH_CHECK")
        try {
            val beforeSubmitted = RecognitionProbe.state.value.actionsSubmitted
            val token = SystemClock.elapsedRealtimeNanos()
            launchTestApp("SplashActivity", pos = "TOP_RIGHT", extraNodes = 240, splashCheck = token)
            val state = awaitProbe(8000) { (it.rejectedOutcomes[RejectReason.INCOMPLETE_SCAN] ?: 0) >= 1 }
            val report = inbox.awaitToken("splashCheck", token, 8000)
            assertNotNull(report)
            assertEquals("skip button must not be pressed", 0, report!!.getIntExtra("presses", -1))
            assertEquals("no click may be submitted", beforeSubmitted, state.actionsSubmitted)
            assertEquals(0, state.verifications)
        } finally {
            inbox.close()
        }
    }

    @Test
    fun negative_denseContentUpdatesWhileNotClickable_expireWithoutClick() {
        // A flood of content updates exhausts the per-session scan budget (or, if slower, the
        // rule timeout); either way the session must end with zero clicks and not clickable state.
        launchNoClickSplash(
            expected = {
                (it.rejectedOutcomes[RejectReason.BUDGET_EXHAUSTED] ?: 0) >= 1 ||
                    (it.rejectedOutcomes[RejectReason.EXPIRED] ?: 0) >= 1
            },
            pos = "TOP_RIGHT", clickable = false, noise = true, probeTimeoutMs = 10_000
        )
    }

    private fun assertOrdinaryPage(activity: String) {
        val token = SystemClock.elapsedRealtimeNanos()
        val inbox = TokenInbox(instrumentation.targetContext, "$targetPackage.SPLASH_CHECK")
        try {
            launchTestApp(activity, splashCheck = token)
            awaitProbe { it.windowStateEvents >= 1 }
            val report = requireNotNull(inbox.awaitToken("splashCheck", token))
            assertTrue(report.getBooleanExtra("foreground", false))
            assertEquals(0, report.getIntExtra("presses", -1))
            val state = RecognitionProbe.state.value
            assertEquals(0, state.sessionsStarted)
            assertEquals(0, state.scans)
            assertEquals(0, state.actionsSubmitted)
        } finally {
            inbox.close()
        }
    }

    @Test
    fun negative_fakeAdPage_isNeverScanned_zeroClicks() = assertOrdinaryPage("FakeAdActivity")

    @Test
    fun negative_contentPageWithSameId_isNeverScanned_zeroClicks() = assertOrdinaryPage("ContentActivity")

    @Test
    fun t28_sameWindowReusesIdAfterSplash_zeroClicks() {
        // The fixture removes the page marker at 700ms. If an earlier scan already saw the marker
        // the session is rejected as NOT_SPLASH_PAGE at once; if the first scan only lands after
        // the marker is gone it is treated as a still-loading splash page and ends at the rule
        // deadline with EXPIRED. Both paths must reject without a candidate or a click.
        launchNoClickSplash(
            expected = {
                val notSplashPage = (it.rejectedOutcomes[RejectReason.NOT_SPLASH_PAGE] ?: 0) == 1
                val expiredWithMarkerMissing = (it.rejectedOutcomes[RejectReason.EXPIRED] ?: 0) == 1 &&
                    it.lastScanReason == RejectReason.NOT_SPLASH_PAGE
                (notSplashPage || expiredWithMarkerMissing) && it.candidateDecisions == 0
            },
            pos = "TOP_RIGHT", target = "REUSE"
        )
    }

    @Test
    fun t26_returnFromContentAfterCooldown_doesNotClickAgain() {
        val inbox = TokenInbox(instrumentation.targetContext, "$targetPackage.SPLASH_CHECK")
        try {
            val token = SystemClock.elapsedRealtimeNanos()
            assertPositiveOnce(pos = "LEFT_LOW", token = token, target = "RETURN")
            val returned = requireNotNull(inbox.awaitToken("splashCheck", token, 8000))
            assertTrue("splash did not return to foreground", returned.getBooleanExtra("foreground", false))
            assertEquals(1, returned.getIntExtra("presses", -1))
            val state = RecognitionProbe.state.value
            assertEquals(1, state.actionsSubmitted)
            assertEquals(1, state.actionsConfirmed)
        } finally {
            inbox.close()
        }
    }

    @Test
    fun t08_pauseWhileWaitingForClickable_doesNotReplay() = checkCancellation(RejectReason.SERVICE_PAUSED)

    @Test
    fun t08_policyUpdateWhileWaitingForClickable_doesNotReplay() = checkCancellation(RejectReason.POLICY_CHANGED)

    // Real service and window; inject only the configuration change on the engine thread.
    private fun checkCancellation(reason: RejectReason) {
        val inbox = TokenInbox(instrumentation.targetContext, "$targetPackage.SPLASH_CHECK")
        val token = SystemClock.elapsedRealtimeNanos()
        val policy = DebugTargets.buildPolicy(instrumentation.targetContext)
        try {
            launchTestApp(target = "CANCEL", clickableAfterMs = 3000, splashCheck = token)
            awaitProbe { it.lastScanReason == RejectReason.NOT_CLICKABLE }
            instrumentation.runOnMainSync {
                val engine = checkNotNull(ServiceHandle.active?.engineForTests())
                if (reason == RejectReason.SERVICE_PAUSED) {
                    engine.setRunning(false)
                    engine.setRunning(true)
                } else {
                    engine.updatePolicy(policy.copy(version = policy.version + 1))
                }
            }
            val report = requireNotNull(inbox.awaitToken("splashCheck", token, 8000))
            assertTrue(report.getBooleanExtra("foreground", false))
            assertEquals(0, report.getIntExtra("presses", -1))
            val state = RecognitionProbe.state.value
            assertEquals(1, state.cancelledOutcomes[reason])
            assertEquals(0, state.actionsSubmitted)
            assertEquals(0, state.actionsConfirmed)
        } finally {
            inbox.close()
            restoreRuntimePolicy()
        }
    }

    private fun withRegions(vararg regions: Region, check: () -> Unit) {
        val policy = DebugTargets.buildPolicy(instrumentation.targetContext)
        val scoped = policy.copy(
            version = policy.version + 1,
            rules = policy.rules.map { it.copy(regions = regions.toSet()) }
        )
        instrumentation.runOnMainSync {
            checkNotNull(ServiceHandle.active?.engineForTests()).updatePolicy(scoped)
        }
        try {
            check()
        } finally {
            restoreRuntimePolicy()
        }
    }

    /**
     * Puts the live engine back on the repository-driven policy. The static debug policy has a
     * fixed version number, so restoring it directly would leave the engine behind the runtime
     * snapshot and the service would not push the same snapshot again.
     */
    private fun restoreRuntimePolicy() {
        val graph = TestGraph.of(instrumentation.targetContext)
        val runtimePolicy = graph.runtime().snapshot.value.policy
        instrumentation.runOnMainSync {
            ServiceHandle.active?.engineForTests()?.updatePolicy(runtimePolicy)
        }
    }

    /** Uses the non-persisted generic-label rules for the controlled splash page. */
    private fun withAutomaticLabelPolicy(check: () -> Unit) {
        val context = instrumentation.targetContext
        val info = requireNotNull(AndroidAppInfoProvider(context).readTarget(targetPackage))
        val base = DebugTargets.buildPolicy(context)
        val automatic = base.copy(
            version = base.version + 1,
            allowedPackages = setOf(targetPackage),
            rules = AutomaticSkip.rules(info),
            verifiedApps = mapOf(targetPackage to AppIdentity(info.versionCode, info.signatureHash)),
            confirmedContentActivities = mapOf(
                targetPackage to resolveActivityName(targetPackage, ".ContentActivity")
            )
        )
        instrumentation.runOnMainSync {
            checkNotNull(ServiceHandle.active?.engineForTests()).updatePolicy(automatic)
        }
        try {
            check()
        } finally {
            restoreRuntimePolicy()
        }
    }

    @Test
    fun t37_genericLabelRecognition_storesNoForbiddenFieldSentinelInPrivateData() {
        val graph = TestGraph.of(instrumentation.targetContext)
        runBlocking {
            graph.stats().clearAll()
            graph.settings().setRecordingEnabled(true)
        }
        assertTrue(
            "recording flag was not applied to the runtime snapshot",
            DeviceTestSupport.waitUntil(3000) { graph.runtime().snapshot.value.recordingEnabled }
        )
        withAutomaticLabelPolicy {
            assertPositiveOnce(pos = "TOP_RIGHT", token = 910_000L)
        }
        val records = runBlocking { graph.stats().records.first() }
        val record = requireNotNull(records.singleOrNull { it.ruleId.startsWith("automatic_label_") }) {
            "generic label path was not recorded"
        }
        assertEquals(targetPackage, record.packageName)

        val sentinel = "LH_FORBIDDEN_SENTINEL_7f3a9c2e".toByteArray()
        fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
            if (needle.isEmpty() || haystack.size < needle.size) return false
            outer@ for (i in 0..haystack.size - needle.size) {
                for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
                return true
            }
            return false
        }
        val context = instrumentation.targetContext
        val leaks = context.dataDir.walkTopDown()
            .filter { it.isFile && it.length() <= 16L * 1024 * 1024 }
            .filter { contains(it.readBytes(), sentinel) }
            .map { it.relativeTo(context.dataDir).path }
            .toList()
        assertTrue("forbidden-field sentinel leaked into private files: $leaks", leaks.isEmpty())
        SystemClock.sleep(150)
        assertTrue("recording toggle must not cause another click", RecognitionProbe.state.value.actionsSubmitted == 1)
    }

    @Test
    fun staleInstalledIdentity_stopsBeforeProjectingTheWindow() {
        val policy = DebugTargets.buildPolicy(instrumentation.targetContext)
        val current = policy.verifiedApps.getValue(targetPackage)
        val stale = policy.copy(
            version = policy.version + 1,
            verifiedApps = mapOf(targetPackage to current.copy(versionCode = current.versionCode + 1))
        )
        instrumentation.runOnMainSync {
            checkNotNull(ServiceHandle.active?.engineForTests()).updatePolicy(stale)
        }
        try {
            launchNoClickSplash(expected = { it.lastScanReason == RejectReason.STALE_WINDOW })
            val state = RecognitionProbe.state.value
            assertEquals(0, state.lastNodeCount)
            assertEquals(0, state.verifications)
        } finally {
            restoreRuntimePolicy()
        }
    }

    @Test
    fun t19_centerOutsideSelectedRegions_zeroClicks() = withRegions(Region.TOP_RIGHT, Region.LEFT_LOW) {
        launchNoClickSplash(
            expected = { it.lastScanReason == RejectReason.OUT_OF_REGION },
            pos = "CENTER", target = "REGION"
        )
    }

    @Test
    fun t20_moveIntoSelectedRegion_neverClickOldPosition() = withRegions(Region.TOP_RIGHT) {
        assertPositiveOnce(pos = "LEFT_LOW", token = SystemClock.elapsedRealtimeNanos(), target = "MOVE")
        assertTrue("must first observe the out-of-region button", RecognitionProbe.state.value.scans >= 2)
    }

    @Test
    fun t21_sameIdBothInsideAndOutsideRegion_zeroClicks() = withRegions(Region.TOP_RIGHT) {
        negative_ambiguousPage_isRejectedAsAmbiguous_zeroClicks()
    }

    @Test
    fun t08_revokeServiceBeforeButtonReady_zeroClicks() {
        val inbox = TokenInbox(instrumentation.targetContext, "$targetPackage.SPLASH_CHECK")
        val token = SystemClock.elapsedRealtimeNanos()
        try {
            launchTestApp(target = "CANCEL", clickableAfterMs = 3000, splashCheck = token)
            awaitProbe { it.lastScanReason == RejectReason.NOT_CLICKABLE }
            DeviceTestSupport.disableAccessibilityService()
            assertTrue(DeviceTestSupport.waitUntil(2500) { !DeviceTestSupport.isConnected() })
            val report = requireNotNull(inbox.awaitToken("splashCheck", token, 8000))
            assertTrue(report.getBooleanExtra("foreground", false))
            assertEquals(0, report.getIntExtra("presses", -1))
            val state = RecognitionProbe.state.value
            assertEquals(1, state.cancelledOutcomes[RejectReason.SERVICE_DISCONNECTED])
            assertEquals(0, state.actionsSubmitted)
        } finally {
            inbox.close()
            hostScenario?.close()
            hostScenario = null
        }
    }

    // ---- Unconfirmed outcomes ----

    @Test
    fun unconfirmed_acceptedClickWithoutPageChange_timesOut_noSuccess() {
        val graph = TestGraph.of(instrumentation.targetContext)
        fun counts() = runBlocking {
            graph.stats().records.first().count { it.packageName == targetPackage } to
                graph.stats().dailyCounts.first().filter { it.packageName == targetPackage }.sumOf { it.count }
        }
        val baseline = counts()
        val inbox = TokenInbox(instrumentation.targetContext, "com.lighthop.testapp.SPLASH_CHECK")
        try {
            runBlocking { graph.settings().setRecordingEnabled(true) }
            assertTrue(DeviceTestSupport.waitUntil(3000) { graph.runtime().snapshot.value.recordingEnabled })
            val before = RecognitionProbe.state.value
            val token = SystemClock.elapsedRealtimeNanos()
            launchTestApp("SplashActivity", pos = "LEFT_LOW", target = "STAY", splashCheck = token)
            val state = awaitProbe(10_000) {
                it.actionsSubmitted == before.actionsSubmitted + 1 &&
                    it.actionsUnconfirmed == before.actionsUnconfirmed + 1
            }
            assertEquals(RejectReason.CONFIRMATION_TIMEOUT, state.lastUnconfirmedReason)
            assertEquals(before.actionsConfirmed, state.actionsConfirmed)
            val report = inbox.awaitToken("splashCheck", token, 8000)
            assertNotNull(report)
            assertEquals("click happened once on the fixture", 1, report!!.getIntExtra("presses", -1))
            SystemClock.sleep(500)
            assertEquals(before.actionsSubmitted + 1, RecognitionProbe.state.value.actionsSubmitted)
            assertEquals(before.actionsConfirmed, RecognitionProbe.state.value.actionsConfirmed)
            // The system accepted the click, even though this fixture deliberately stayed put.
            assertEquals((baseline.first + 1) to (baseline.second + 1), counts())
        } finally {
            inbox.close()
            runBlocking { graph.settings().setRecordingEnabled(false) }
        }
    }

    @Test
    fun unconfirmed_clickLeadingToUnknownPage_isNotSuccess_andNeverClicksAgain() {
        val inbox = TokenInbox(instrumentation.targetContext, "com.lighthop.testapp.SPLASH_CHECK")
        try {
            val before = RecognitionProbe.state.value
            val token = SystemClock.elapsedRealtimeNanos()
            // Deliberately exceed the old 1.5s fixture timer. Only an actual
            // button callback may acknowledge the press on this path.
            launchTestApp("SplashActivity", pos = "LEFT_LOW", target = "OTHER", clickableAfterMs = 2100L, splashCheck = token)
            val state = awaitProbe(10_000) {
                it.actionsSubmitted == before.actionsSubmitted + 1 &&
                    it.actionsUnconfirmed == before.actionsUnconfirmed + 1
            }
            assertEquals(RejectReason.STALE_WINDOW, state.lastUnconfirmedReason)
            assertEquals(before.actionsConfirmed, state.actionsConfirmed)
            val report = inbox.awaitToken("splashCheck", token, 8000)
            assertNotNull(report)
            assertEquals(1, report!!.getIntExtra("presses", -1))
            SystemClock.sleep(1500)
            val after = RecognitionProbe.state.value
            assertEquals("unknown page must not be scanned or clicked again", before.actionsSubmitted + 1, after.actionsSubmitted)
            assertEquals(before.actionsConfirmed, after.actionsConfirmed)
        } finally {
            inbox.close()
        }
    }

    // ---- Service lifetime ----

    @Test
    fun homeClosed_serviceStillHandlesEvents_clicksOnceAndConfirms() {
        hostScenario?.close()
        hostScenario = null
        SystemClock.sleep(400)
        val disconnectsBefore = RecognitionProbe.state.value.serviceDisconnects
        assertPositiveOnce(pos = "LEFT_LOW", token = 20_000L)
        assertEquals(disconnectsBefore, RecognitionProbe.state.value.serviceDisconnects)
    }
}
