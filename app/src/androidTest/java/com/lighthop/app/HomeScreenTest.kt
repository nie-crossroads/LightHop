package com.lighthop.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.core.accessibility.ServiceConnectionState
import com.lighthop.app.core.accessibility.ServiceStatusStore
import com.lighthop.app.debug.TestGraph
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P3 Compose UI checks for the fixed-dark V1 pages: home, bottom navigation, the
 * accessibility usage guide, settings and privacy. Runs without granting accessibility.
 */
@RunWith(AndroidJUnit4::class)
class HomeScreenTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val graph by lazy {
        TestGraph.of(InstrumentationRegistry.getInstrumentation().targetContext)
    }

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
        DeviceTestSupport.disableAccessibilityService()
        DeviceTestSupport.waitUntil(5000) {
            ServiceStatusStore.state.value == ServiceConnectionState.DISCONNECTED
        }
        runBlocking {
            graph.settings().setMasterEnabled(false)
            graph.settings().setRecordingEnabled(false)
            graph.settings().markGuideSeen()
        }
        graph.runtime().refreshInstalled()
        DeviceTestSupport.waitUntil(5000) {
            val snap = graph.runtime().snapshot.value
            snap.loaded && !snap.masterEnabled && !snap.recordingEnabled
        }
    }

    @After
    fun cleanup() {
        DeviceTestSupport.disableAccessibilityService()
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

    @Test
    fun homeNavigation_mainFourPages_andGuideRefusalReturnsHome() {
        runBlocking {
            graph.settings().setRecordingEnabled(true)
        }
        DeviceTestSupport.waitUntil(4000) { graph.runtime().snapshot.value.recordingEnabled }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("自动跳过")
            waitForText("需要开启无障碍服务")
            composeRule.onNodeWithText("开启服务").assertIsDisplayed()
            // Fixed bottom navigation: 首页 / 应用 / 规则 / 统计.
            composeRule.onNodeWithText("首页").assertIsDisplayed()
            composeRule.onNodeWithText("应用").assertIsDisplayed()
            composeRule.onNodeWithText("规则").assertIsDisplayed()
            composeRule.onNodeWithText("统计").assertIsDisplayed()

            composeRule.onNodeWithText("应用").performClick()
            waitForText("应用管理")
            waitForText("已开启", substring = true)

            composeRule.onNodeWithText("规则").performClick()
            waitForText("规则管理")
            waitForText("条规则已启用", substring = true)
            assertTrue(
                composeRule.onAllNodesWithText("自定义", substring = true).fetchSemanticsNodes().isNotEmpty()
            )
            assertTrue(
                composeRule.onAllNodesWithText("预设", substring = true).fetchSemanticsNodes().isNotEmpty()
            )

            composeRule.onNodeWithText("统计").performClick()
            waitForText("跳过统计")
            waitForText("跳过次数")
            composeRule.onNodeWithText("应用排行").assertIsDisplayed()

            composeRule.onNodeWithText("首页").performClick()
            waitForText("自动跳过")
            waitForText("最近跳过")

            // The service explanation opens from the hero health row; refusal returns home.
            composeRule.onNodeWithText("开启服务").performClick()
            waitForText("无障碍服务说明")
            composeRule.onNodeWithText("可读取的屏幕信息", substring = true)
                .performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("不读取的内容", substring = true)
                .performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("暂不开启").performScrollTo().performClick()
            waitForText("自动跳过")
            waitForText("需要开启无障碍服务")
        }
    }

    @Test
    fun settingsAndPrivacy_workWithoutGrantedPermission_andKeepRecordingOff() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("自动跳过")
            composeRule.onNodeWithContentDescription("设置").performClick()
            waitForText("设置")
            composeRule.onNodeWithText("无障碍服务").assertIsDisplayed()
            composeRule.onNodeWithText("记录跳过结果").assertIsDisplayed()
            waitForDescription("记录跳过结果，已关闭")

            composeRule.onNodeWithText("隐私说明").performScrollTo().performClick()
            waitForText("只处理开屏跳过")
            assertTrue(
                composeRule.onAllNodesWithText("不申请联网权限", substring = true).fetchSemanticsNodes().isNotEmpty()
            )
            composeRule.onNodeWithText("本地数据与删除").performScrollTo().assertIsDisplayed()

            composeRule.onNodeWithContentDescription("返回").performClick()
            waitForText("关于轻跃")
            composeRule.onNodeWithText("关于轻跃").performScrollTo().performClick()
            waitForText("轻跃 · LightHop")
            composeRule.onNodeWithText("知道了").performClick()
            waitForText("记录跳过结果")

            composeRule.onNodeWithContentDescription("返回").performClick()
            waitForText("自动跳过")
        }
    }

    @Test
    fun emptyStates_whenRecordingOffAndNoHistory() {
        runBlocking {
            graph.settings().setRecordingEnabled(false)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("自动跳过")
            // Clear any retained history so the guide-less empty states are visible.
            runBlocking { graph.stats().clearAll() }
            waitForText("记录已关闭", substring = true)
            waitForText("不记录也能自动跳过", substring = true)

            composeRule.onNodeWithText("统计").performClick()
            waitForText("跳过统计")
            waitForText("开启记录后，这里会显示跳过趋势和排行。")

            composeRule.onNodeWithText("首页").performClick()
            waitForText("自动跳过")
            composeRule.onNodeWithText("全部记录").performClick()
            waitForText("跳过记录")
            waitForText("暂无跳过记录")
        }
    }
}
