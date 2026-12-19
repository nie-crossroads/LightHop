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
import com.lighthop.app.core.diagnostics.ProbeState
import com.lighthop.app.core.diagnostics.RecognitionProbe
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.debug.RecognitionTestHooks
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-device recognition checks against the controlled test application (OnePlus Ace 5).
 * Duplicate window-state events are possible. Check the fixture's actual click count
 * and foreground state independently of the recognition service.
 */
@RunWith(AndroidJUnit4::class)
class ServiceRecognitionTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetPackage = DebugTargets.TEST_PACKAGE

    companion object {
        private var originalServices: String? = null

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

        private var hostScenario: ActivityScenario<MainActivity>? = null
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
            DeviceTestSupport.enableAccessibilityService()
            val connected = DeviceTestSupport.waitUntil(15_000) { DeviceTestSupport.isConnected() }
            if (!connected) {
                fail(
                    "Accessibility service did not connect; probe=${RecognitionProbe.state.value}, " +
                        "enabled=${DeviceTestSupport.currentAccessibilityEnabled()}"
                )
            }
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync { RecognitionTestHooks.resetSessionAndProbe() }
    }

    @After
    fun tearDown() {
        DeviceTestSupport.shell("am force-stop $targetPackage")
        SystemClock.sleep(150)
    }

    /**
     * Starts a controlled test-app page through the shell. This stays reliable while the app
     * process is in the background and avoids blocking the instrumentation thread.
     */
    private fun launchTestApp(
        activityName: String, pos: String? = null, type: String? = null,
        clickable: Boolean = true, splashCheck: Long? = null
    ) {
        val command = buildString {
            append("am start -W -n $targetPackage/.$activityName")
            if (pos != null) append(" --es pos $pos")
            if (type != null) append(" --es type $type")
            if (!clickable) append(" --ez clickable false")
            if (splashCheck != null) append(" --el splashCheck $splashCheck")
        }
        instrumentation.waitForIdleSync()
        DeviceTestSupport.shell(command)
    }

    private fun awaitProbe(timeoutMs: Long = 8000, condition: (ProbeState) -> Boolean): ProbeState {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val state = RecognitionProbe.state.value
            if (condition(state)) return state
            SystemClock.sleep(50)
        }
        fail("Probe condition not met within ${timeoutMs}ms; state=${RecognitionProbe.state.value}")
        error("unreachable")
    }

    private fun assertSingleCandidateWithoutClick(position: String? = null) {
        val context = instrumentation.targetContext
        val check = SystemClock.elapsedRealtimeNanos()
        val received = CountDownLatch(1)
        var presses = -1
        var foreground = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getLongExtra("splashCheck", -1L) != check) return
                presses = intent.getIntExtra("presses", -1)
                foreground = intent.getBooleanExtra("foreground", false)
                received.countDown()
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter("$targetPackage.SPLASH_CHECK"),
            "$targetPackage.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", null, ContextCompat.RECEIVER_EXPORTED
        )
        try {
            launchTestApp("SplashActivity", pos = position, splashCheck = check)
            awaitProbe { it.candidateDecisions >= 1 }
            assertTrue("missing controlled splash result", received.await(5, TimeUnit.SECONDS))
            assertEquals("unexpected button presses", 0, presses)
            assertTrue("splash lost foreground", foreground)
        } finally {
            context.unregisterReceiver(receiver)
        }
        val state = RecognitionProbe.state.value
        assertEquals(1, state.sessionsStarted)
        assertEquals(1, state.candidateDecisions)
        assertTrue("no rejection expected, was ${state.rejectedOutcomes}", state.rejectedOutcomes.isEmpty())
        assertTrue("system did not provide a page/activity identity", state.pageIdentityObserved)
        assertTrue("system did not provide a window identity", state.windowIdentityObserved)
        assertTrue("node scan must see at least the root and the button", state.lastNodeCount >= 2)
        assertEquals(true, state.lastScanComplete)
        assertEquals(null, state.lastScanReason)

    }

    @Test
    fun splash_leftLow_producesOneCandidate_andSystemProvidesPageAndWindowIdentity() {
        assertSingleCandidateWithoutClick("LEFT_LOW")
    }

    @Test
    fun splash_topRight_producesOneCandidate() {
        assertSingleCandidateWithoutClick("TOP_RIGHT")
    }

    @Test
    fun splash_topLeft_producesOneCandidate() {
        assertSingleCandidateWithoutClick("TOP_LEFT")
    }

    @Test
    fun splash_randomPosition_producesOneCandidate() {
        assertSingleCandidateWithoutClick()
    }

    @Test
    fun ambiguousPage_isRejectedAsAmbiguous_neverCandidate() {
        launchTestApp("AmbiguousActivity")
        val state = awaitProbe { (it.rejectedOutcomes[RejectReason.AMBIGUOUS] ?: 0) >= 1 }
        assertEquals(1, state.sessionsStarted)
        assertEquals(0, state.candidateDecisions)
        assertEquals(1, state.rejectedOutcomes[RejectReason.AMBIGUOUS])
    }

    @Test
    fun fakeAdPage_isNeverScanned() {
        launchTestApp("FakeAdActivity")
        awaitProbe { it.windowStateEvents >= 1 }
        SystemClock.sleep(800)
        val state = RecognitionProbe.state.value
        assertEquals("a non-splash page must not open a session", 0, state.sessionsStarted)
        assertEquals("a non-splash page must not be scanned", 0, state.scans)
        assertEquals(0, state.candidateDecisions)
    }

    @Test
    fun contentPageWithSameId_isNeverScanned() {
        launchTestApp("ContentActivity")
        awaitProbe { it.windowStateEvents >= 1 }
        SystemClock.sleep(800)
        val state = RecognitionProbe.state.value
        assertEquals(0, state.sessionsStarted)
        assertEquals(0, state.scans)
        assertEquals(0, state.candidateDecisions)
    }

    @Test
    fun nonClickableButton_isRejected_notCandidate() {
        launchTestApp("SplashActivity", pos = "TOP_RIGHT", clickable = false)
        val state = awaitProbe { it.scans >= 1 && it.lastScanReason != null }
        assertEquals(RejectReason.NOT_CLICKABLE, state.lastScanReason)
        assertEquals(0, state.candidateDecisions)
    }

    @Test
    fun customSelfDrawnView_isNeverMatched() {
        launchTestApp("SplashActivity", pos = "TOP_RIGHT", type = "CUSTOM")
        val state = awaitProbe { it.scans >= 1 && it.lastScanReason != null }
        assertEquals(RejectReason.NO_MATCH, state.lastScanReason)
        assertEquals(0, state.candidateDecisions)
    }

    @Test
    fun textViewType_isNeverMatchedByButtonRule() {
        launchTestApp("SplashActivity", pos = "TOP_RIGHT", type = "TEXT_VIEW")
        val state = awaitProbe { it.scans >= 1 && it.lastScanReason != null }
        assertEquals(RejectReason.NO_MATCH, state.lastScanReason)
        assertEquals(0, state.candidateDecisions)
    }
}
