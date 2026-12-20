package com.lighthop.app

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.config.DebugTargets
import com.lighthop.app.core.accessibility.ServiceConnectionState
import com.lighthop.app.core.accessibility.ServiceStatusStore
import com.lighthop.app.debug.TestGraph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P3 main path on device: fresh defaults -> authorize -> select app -> confirm result ->
 * pause -> restart -> clear -> revoke. Uses the verified controlled test app only.
 */
@RunWith(AndroidJUnit4::class)
class ProductFlowTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val graph by lazy { TestGraph.of(instrumentation.targetContext) }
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
            originalServices?.let(DeviceTestSupport::restoreAccessibilitySettings)
        }
    }

    @Before
    fun prepare() {
        DeviceTestSupport.shell("am force-stop com.lighthop.testapp")
        DeviceTestSupport.disableAccessibilityService()
        DeviceTestSupport.waitUntil(5000) {
            ServiceStatusStore.state.value == ServiceConnectionState.DISCONNECTED
        }
        runBlocking {
            graph.settings().setMasterEnabled(false)
            graph.settings().setRecordingEnabled(false)
            graph.settings().markGuideSeen()
            graph.config().setAppEnabled(targetPackage, false)
            graph.stats().clearAll()
        }
        graph.runtime().refreshInstalled()
        assertTrue("runtime not ready", DeviceTestSupport.waitUntil(5000) {
            val snap = graph.runtime().snapshot.value
            val info = snap.apps[targetPackage]
            snap.loaded && !snap.masterEnabled && !snap.recordingEnabled &&
                info != null && info.approval != null && !info.selected
        })
    }

    @After
    fun cleanup() {
        DeviceTestSupport.shell("am force-stop com.lighthop.testapp")
        DeviceTestSupport.disableAccessibilityService()
        runBlocking {
            graph.settings().setMasterEnabled(false)
            graph.settings().setRecordingEnabled(false)
            graph.config().setAppEnabled(targetPackage, false)
            graph.stats().clearAll()
        }
    }

    private fun waitForText(text: String, timeoutMs: Long = 10_000, substring: Boolean = false) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForDescription(description: String, timeoutMs: Long = 10_000) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun recordCount(): Int = try {
        runBlocking {
            withTimeout(1500) { graph.stats().records.first().size }
        }
    } catch (_: Exception) {
        -1
    }

    @Test
    fun mainPath_authorize_select_confirm_pause_restart_clear_revoke() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            waitForText("自动跳过")
            waitForText("需要开启无障碍服务")
            waitForDescription("自动跳过，已关闭")

            // 1. Authorize while the page is resumed so the system binds the service.
            DeviceTestSupport.enableAccessibilityService()
            assertTrue(
                "service did not connect",
                DeviceTestSupport.waitUntil(15_000) {
                    ServiceStatusStore.state.value == ServiceConnectionState.CONNECTED
                }
            )
            waitForText("所有应用已暂停", 10_000)

            // 2. Select the verified controlled app in the apps tab.
            composeRule.onNodeWithText("应用").performClick()
            waitForText("应用管理")
            waitForText("受控测试应用")
            waitForDescription("受控测试应用，已关闭")
            composeRule.onNodeWithContentDescription("受控测试应用，已关闭").performClick()
            assertTrue("app not selected/covered", DeviceTestSupport.waitUntil(6000) {
                val info = graph.runtime().snapshot.value.apps[targetPackage]
                info?.selected == true && info.covered
            })
            waitForText("内置优先", substring = true)
            waitForDescription("受控测试应用，已开启")

            // 3. Back home, turn the master switch on: running with 1 covered app.
            composeRule.onNodeWithText("首页").performClick()
            waitForText("自动跳过")
            waitForDescription("自动跳过，已关闭")
            composeRule.onNodeWithContentDescription("自动跳过，已关闭").performClick()
            assertTrue("master not enabled", DeviceTestSupport.waitUntil(5000) {
                graph.runtime().snapshot.value.masterEnabled
            })
            waitForText("已为 1 款应用开启")
            waitForText("服务运行中")

            // 4. Turn recording on from settings (UI switch).
            composeRule.onNodeWithContentDescription("设置").performClick()
            waitForText("记录跳过结果")
            waitForDescription("记录跳过结果，已关闭")
            composeRule.onNodeWithContentDescription("记录跳过结果，已关闭").performScrollTo().performClick()
            assertTrue("recording not enabled", DeviceTestSupport.waitUntil(6000) {
                runBlocking { graph.settings().snapshot().recordingEnabled }
            })
            waitForDescription("记录跳过结果，已开启")
            composeRule.onNodeWithContentDescription("返回").performClick()
            waitForText("自动跳过")

            // 5. Launch the controlled splash; one confirmed skip must be recorded and shown.
            DeviceTestSupport.shell("am start -W -S -n $targetPackage/.SplashActivity")
            assertTrue("no confirmed skip record", DeviceTestSupport.waitUntil(12_000) {
                recordCount() == 1
            })
            DeviceTestSupport.shell("am force-stop $targetPackage")
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitForText("自动跳过", 10_000)
            waitForText("受控测试应用")
            waitForText("今日跳过")

            // 6. Pause from the home hero.
            waitForDescription("自动跳过，已开启")
            composeRule.onNodeWithContentDescription("自动跳过，已开启").performClick()
            assertTrue("master not paused", DeviceTestSupport.waitUntil(5000) {
                !graph.runtime().snapshot.value.masterEnabled
            })
            waitForText("所有应用已暂停")
            waitForDescription("自动跳过，已关闭")

            // 7. Restart: revoke + recreate + re-grant. Pause is not overwritten, record retained.
            DeviceTestSupport.disableAccessibilityService()
            assertTrue(
                "service did not disconnect",
                DeviceTestSupport.waitUntil(10_000) {
                    ServiceStatusStore.state.value == ServiceConnectionState.DISCONNECTED
                }
            )
            waitForText("需要开启无障碍服务", 10_000)
            assertTrue(DeviceTestSupport.waitUntil(5000) { !graph.runtime().snapshot.value.masterEnabled })
            assertTrue("record lost across restart", recordCount() == 1)

            scenario.recreate()
            waitForText("自动跳过", 10_000)
            DeviceTestSupport.enableAccessibilityService()
            assertTrue(
                "service did not reconnect",
                DeviceTestSupport.waitUntil(15_000) {
                    ServiceStatusStore.state.value == ServiceConnectionState.CONNECTED
                }
            )
            assertTrue("policy not restored after reconnect", DeviceTestSupport.waitUntil(6000) {
                val snap = graph.runtime().snapshot.value
                snap.loaded && targetPackage in snap.policy.allowedPackages
            })
            waitForText("所有应用已暂停", 10_000)
            waitForDescription("自动跳过，已关闭")
            assertTrue("pause was overwritten on reconnect", !graph.runtime().snapshot.value.masterEnabled)

            // 8. Stats + history show the record; clearing asks for confirmation and empties both.
            composeRule.onNodeWithText("统计").performClick()
            waitForText("跳过统计")
            waitForText("跳过次数")
            waitForText("应用排行")
            waitForText("受控测试应用")
            composeRule.onNodeWithContentDescription("全部记录").performClick()
            waitForText("跳过记录")
            waitForText("今天")
            waitForText("受控测试应用")
            composeRule.onNodeWithContentDescription("清空记录").performClick()
            waitForText("清空所有跳过记录？")
            composeRule.onNodeWithText("确认清空").performClick()
            waitForText("暂无跳过记录", 10_000)
            assertTrue("records not cleared", DeviceTestSupport.waitUntil(5000) { recordCount() == 0 })
            val afterClear = graph.runtime().snapshot.value.apps[targetPackage]
            assertTrue("clearing must keep app selection", afterClear?.selected == true)
            assertTrue("clearing must keep rules", afterClear?.approval != null)

            // 9. Revoke the service: home returns to un-authorized and the switch is off.
            composeRule.onNodeWithContentDescription("返回").performClick()
            waitForText("跳过统计")
            composeRule.onNodeWithText("首页").performClick()
            waitForText("自动跳过")
            DeviceTestSupport.disableAccessibilityService()
            assertTrue(
                "service did not disconnect",
                DeviceTestSupport.waitUntil(10_000) {
                    ServiceStatusStore.state.value == ServiceConnectionState.DISCONNECTED
                }
            )
            waitForText("需要开启无障碍服务", 10_000)
            waitForDescription("自动跳过，已关闭")
            assertTrue(!graph.runtime().snapshot.value.masterEnabled)
        } finally {
            scenario.close()
        }
    }
}
