package com.lighthop.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lighthop.app.core.accessibility.ServiceStatusStore
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose UI checks for the fixed dark home screen and the accessibility usage guide. */
@RunWith(AndroidJUnit4::class)
class HomeScreenTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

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
    fun disableService() {
        DeviceTestSupport.disableAccessibilityService()
        DeviceTestSupport.waitUntil(5000) { ServiceStatusStore.state.value.name == "DISCONNECTED" }
    }

    @After
    fun cleanup() {
        DeviceTestSupport.disableAccessibilityService()
    }

    private fun waitForText(text: String, timeoutMs: Long = 10_000) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun unauthorizedHome_opensGuide_refusalReturnsHome() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("需要开启无障碍服务")
            composeRule.onNodeWithText("了解用途并开启").assertIsDisplayed()
            composeRule.onNodeWithText("仅在受控测试应用的启动页", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("每次启动最多自动点击一次", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("了解用途并开启").performClick()

            waitForText("无障碍服务说明")
            composeRule.onNodeWithText("会读取什么").assertIsDisplayed()
            composeRule.onNodeWithText("不会读取什么").performScrollTo().assertIsDisplayed()

            // Scroll to the refusal button at the bottom of the guide.
            composeRule.onNodeWithText("暂不开启").performScrollTo().performClick()
            waitForText("需要开启无障碍服务")
            composeRule.onNodeWithText("了解用途并开启").assertIsDisplayed()
        }
    }

    @Test
    fun homeDismissGuide_keepsRefusalState_andCanReopenGuide() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("需要开启无障碍服务")
            composeRule.onNodeWithText("暂不开启").performScrollTo().performClick()
            waitForText("查看服务说明")
            composeRule.onNodeWithText("查看服务说明").assertIsDisplayed()
            composeRule.onNodeWithText("查看服务说明").performClick()
            waitForText("无障碍服务说明")
            composeRule.onNodeWithText("前往系统设置").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun connectedHome_showsRunningState_andControlledClickScope() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("需要开启无障碍服务")

            // Keep the activity resumed while enabling so the system can bind the service to
            // this process (pausing would send the app to background and it gets frozen here).
            DeviceTestSupport.enableAccessibilityService()
            assertTrue(
                "service did not connect; probe=${com.lighthop.app.core.diagnostics.RecognitionProbe.state.value}",
                DeviceTestSupport.waitUntil(15_000) {
                    ServiceStatusStore.state.value.name == "CONNECTED"
                }
            )

            waitForText("服务运行中", 15_000)
            composeRule.onNodeWithText("当前阶段：受控执行（仅测试应用）").assertIsDisplayed()
            composeRule.onNodeWithText("查看服务说明").assertIsDisplayed()
            // Debug panel is visible only in debug builds and shows counters/enums only.
            composeRule.onNodeWithText("调试观测（仅调试构建）").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun revokingPermissionInSettings_returnsHomeToNeedsPermission() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("需要开启无障碍服务")

            DeviceTestSupport.enableAccessibilityService()
            assertTrue(
                "service did not connect",
                DeviceTestSupport.waitUntil(15_000) {
                    ServiceStatusStore.state.value.name == "CONNECTED"
                }
            )
            waitForText("服务运行中", 15_000)

            // Simulate the user turning the service off in system settings. The service unbinds,
            // the app re-reads the system setting and the home screen returns to un-authorized.
            DeviceTestSupport.disableAccessibilityService()
            assertTrue(
                "service did not disconnect",
                DeviceTestSupport.waitUntil(10_000) {
                    ServiceStatusStore.state.value.name == "DISCONNECTED"
                }
            )

            waitForText("需要开启无障碍服务")
            composeRule.onNodeWithText("需要开启无障碍服务").assertIsDisplayed()
        }
    }
}
