package com.lighthop.app

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.config.DebugTargets
import com.lighthop.app.core.accessibility.ServiceConnectionState
import com.lighthop.app.core.accessibility.ServiceStatusStore
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.model.Region
import com.lighthop.app.debug.TestGraph
import com.lighthop.app.data.repository.PreviewState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P3 page flows for the rule editor, location picker, simulation, deletion guard, JSON import
 * and read-only previews. Only the controlled fixture is used with the service connected.
 */
@RunWith(AndroidJUnit4::class)
class RuleFlowTest {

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

    private fun cleanupCustomRules() {
        runBlocking {
            graph.config().getStoredRules()
                .filter { it.source == RuleSource.CUSTOM }
                .forEach { graph.config().deleteCustomRule(it.id) }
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
        cleanupCustomRules()
        graph.runtime().refreshInstalled()
        assertTrue(DeviceTestSupport.waitUntil(5000) {
            val snap = graph.runtime().snapshot.value
            snap.loaded && snap.apps[targetPackage]?.approval != null &&
                ServiceStatusStore.state.value == ServiceConnectionState.DISCONNECTED
        })
    }

    @After
    fun cleanup() {
        DeviceTestSupport.disableAccessibilityService()
        cleanupCustomRules()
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

    private fun waitGone(text: String, timeoutMs: Long = 5000) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun installedPicker_receivesOnlyChosenLauncher_andReusesExistingApp() {
        val component = ComponentName(targetPackage, "$targetPackage.SplashActivity")
        val result = Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setComponent(component))
        // Intercept before Android shows the user's installed apps. Exercise the actual result callback.
        val monitor = instrumentation.addMonitor(IntentFilter(Intent.ACTION_PICK_ACTIVITY), result, true)
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForText("自动跳过")
                composeRule.onNodeWithText("应用").performClick()
                waitForDescription("添加自选应用")
                composeRule.onNodeWithContentDescription("添加自选应用").performClick()
                waitForText("选择已安装的应用")
                composeRule.onNodeWithText("选择已安装的应用").performClick()
                waitForText("查看应用详情")
                assertEquals(1, monitor.hits)
                composeRule.onNodeWithText("查看应用详情").performClick()
                waitForText("应用详情")
                waitForText(targetPackage, substring = true)
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test
    fun editor_previewControlledSplash_fillsDraftWithoutSaving() {
        DeviceTestSupport.enableAccessibilityService()
        assertTrue(DeviceTestSupport.waitUntil(10_000) { DeviceTestSupport.isConnected() })
        assertFalse(graph.runtime().snapshot.value.masterEnabled)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForText("自动跳过")
            composeRule.onNodeWithText("规则").performClick()
            waitForDescription("新增规则")
            composeRule.onNodeWithContentDescription("新增规则").performClick()
            waitForText("高级设置")
            composeRule.onNodeWithText("高级设置").performScrollTo().performClick()
            composeRule.onNodeWithTag("rule_viewid").performScrollTo().performTextReplacement("")
            composeRule.onNodeWithText("检测跳过按钮").performScrollTo().performClick()
            waitForText("同意并仅预览")
            composeRule.onNodeWithText("同意并仅预览").performClick()
            waitForText("等待启动页出现")
            try {
                DeviceTestSupport.shell("am start -W -S -n $targetPackage/.SplashActivity")
                assertTrue("no unique candidate", DeviceTestSupport.waitUntil(8000) {
                    graph.preview().state.value is PreviewState.Captured
                })
            } finally {
                DeviceTestSupport.shell("am force-stop $targetPackage")
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitForText("填入规则")
            composeRule.onNodeWithText("填入规则").performScrollTo().performClick()
            waitForText("已从启动页检测到跳过按钮。")
            composeRule.onNodeWithTag("rule_viewid").assertTextEquals("$targetPackage:id/skip_btn")
            assertTrue(runBlocking { graph.config().getStoredRules().none { it.source == RuleSource.CUSTOM } })
        }
    }

    @Test
    fun editor_leaveGuard_locations_simulation_saveToggle_andDelete() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("自动跳过")
            composeRule.onNodeWithText("规则").performClick()
            waitForText("规则管理")

            // New rule editor opens with the built-in verified app and default location.
            composeRule.onNodeWithContentDescription("新增规则").performClick()
            waitForText("新增规则")
            waitForText("测试示例页面")

            // Cancelling a target change preserves the verified values without opening the system picker.
            composeRule.onNodeWithText("受控测试应用").performClick()
            waitForText("从已安装应用选择")
            composeRule.onNodeWithText("取消").performScrollTo().performClick()
            waitGone("从已安装应用选择")
            composeRule.onNodeWithTag("rule_viewid").assertDoesNotExist()

            // Leaving a dirty draft asks first; cancelling the dialog keeps editing.
            composeRule.onNodeWithTag("rule_name").performTextReplacement("界面测试规则")
            composeRule.onNodeWithContentDescription("返回").performClick()
            waitForText("放弃未保存的修改？")
            composeRule.onNodeWithText("取消").performClick()
            waitGone("放弃未保存的修改？")
            waitForText("保存规则")

            waitForText("已从验证过的规则填入跳过按钮。")

            // Location dialog: exclusive "不限位置", multi-select, last-region warning.
            composeRule.onNodeWithText("不限位置").performScrollTo().performClick()
            waitForText("左上角")
            composeRule.onNodeWithText("左上角").performClick()
            composeRule.onNodeWithText("左上角").assertIsSelected()
            composeRule.onNodeWithText("右上角").performClick()
            composeRule.onNodeWithText("左上角").performClick()
            // One region remains: deselecting it must warn instead of leaving an empty set.
            composeRule.onNodeWithText("右上角").performClick()
            waitForText("若要取消位置限制，请选「不限位置」")
            composeRule.onNodeWithText("左上角").performClick()
            composeRule.onNodeWithText("确认").performScrollTo().performClick()
            waitGone("若要取消位置限制，请选「不限位置」", timeoutMs = 4000)
            waitForText("已选 2 个区域")

            // Simulation dialog reuses the same rule and never clicks.
            composeRule.onNodeWithText("测试示例页面").performScrollTo().performClick()
            waitForText("匹配到 1 个按钮")
            composeRule.onNodeWithText("同时两个").performClick()
            waitForText("多个候选，放弃点击")
            composeRule.onNodeWithText("其他页面").performClick()
            waitForText("未匹配 · 页面或控件不符")
            composeRule.onNodeWithText("关闭").performClick()
            waitGone("多个候选，放弃点击")

            // Save closes the editor and stores the rule disabled.
            composeRule.onNodeWithText("保存规则").performScrollTo().performClick()
            waitForText("规则管理")
            waitForText("界面测试规则")
            waitForDescription("界面测试规则，已关闭")
            val saved = runBlocking {
                graph.config().getStoredRules().firstOrNull { it.name == "界面测试规则" }
            }
            assertNotNull("saved rule missing", saved)
            assertFalse("saved rule must start disabled", saved!!.enabled)
            assertEquals(RuleSource.CUSTOM, saved.source)
            assertEquals("$targetPackage:id/skip_btn", saved.viewId)
            assertEquals(".SplashActivity", saved.activity)
            assertEquals(setOf(Region.TOP_LEFT, Region.TOP_RIGHT), saved.regions)

            // Enable on the approved built-in app, then reopen and delete with confirmation.
            composeRule.onNodeWithContentDescription("界面测试规则，已关闭").performClick()
            waitForDescription("界面测试规则，已启用")
            assertTrue(runBlocking {
                graph.config().getStoredRules().first { it.id == saved.id }.enabled
            })
            composeRule.onNodeWithText("界面测试规则").performClick()
            waitForText("编辑规则")
            composeRule.onNodeWithContentDescription("删除规则").performClick()
            waitForText("删除这条规则？")
            composeRule.onNodeWithText("删除规则").performClick()
            waitForText("规则管理")
            assertTrue(DeviceTestSupport.waitUntil(5000) {
                runBlocking { graph.config().getStoredRules().none { it.id == saved.id } }
            })

            // Built-in rules open read-only: no save button, simulation still works.
            composeRule.onNodeWithText("预设", substring = true).performClick()
            waitForText("开屏跳过")
            composeRule.onNodeWithText("开屏跳过").performClick()
            waitForText("内置规则")
            waitForText("此规则为只读定义", substring = true)
            assertTrue(
                "built-in editor must not offer save",
                composeRule.onAllNodesWithText("保存规则").fetchSemanticsNodes().isEmpty()
            )
            composeRule.onNodeWithText("测试示例页面").performScrollTo().performClick()
            waitForText("匹配到 1 个按钮")
            composeRule.onNodeWithText("同时两个").performClick()
            waitForText("多个候选，放弃点击")
            composeRule.onNodeWithText("关闭").performClick()
            composeRule.onNodeWithContentDescription("返回").performClick()
            waitForText("规则管理")
        }
    }

    @Test
    fun import_rejectsForbiddenFields_andCancelKeepsConfig_thenPreviewRefusal() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("自动跳过")
            composeRule.onNodeWithText("规则").performClick()
            waitForText("规则管理")
            composeRule.onNodeWithContentDescription("离线导入规则").performClick()
            waitForText("粘贴 JSON")

            // Legacy text field in match is rejected outright.
            composeRule.onNodeWithTag("import_json").performTextReplacement(
                """{"version":1,"rules":[{"id":"legacy_1","packageName":"$targetPackage","name":"旧规则","enabled":false,"activity":".SplashActivity","match":{"viewId":"$targetPackage:id/skip_btn","type":"Button","region":"ANY","text":"跳过"},"timeoutMs":5000,"action":"CLICK"}]}"""
            )
            composeRule.onNodeWithText("校验并预览").performScrollTo().performClick()
            waitForText("不支持的字段", substring = true)
            assertTrue(runBlocking { graph.config().getStoredRules().none { it.id == "legacy_1" } })

            // Rule targeting an unconfirmed package rejects the whole batch.
            composeRule.onNodeWithTag("import_json").performTextReplacement(
                """{"version":1,"rules":[{"id":"other_app","packageName":"com.other.untrusted","name":"越权","enabled":false,"activity":".SplashActivity","match":{"viewId":"com.other.untrusted:id/skip","type":"Button","region":"ANY"},"timeoutMs":5000,"action":"CLICK"}]}"""
            )
            composeRule.onNodeWithText("校验并预览").performScrollTo().performClick()
            waitForText("目标应用未在轻跃中确认", substring = true)

            // Approving the app does not authorize importing a rule for its content page.
            composeRule.onNodeWithTag("import_json").performTextReplacement(
                """{"version":1,"rules":[{"id":"other_page","packageName":"$targetPackage","name":"正文规则","enabled":false,"activity":".ContentActivity","match":{"viewId":"$targetPackage:id/skip_btn","type":"Button","region":"ANY"},"timeoutMs":5000,"action":"CLICK"}]}"""
            )
            composeRule.onNodeWithText("校验并预览").performScrollTo().performClick()
            waitForText("规则超出已确认的启动页或控件范围", substring = true)
            assertTrue(runBlocking { graph.config().getStoredRules().none { it.id == "other_page" } })

            // Valid sample: review dialog then cancel writes nothing.
            composeRule.onNodeWithText("填入示例").performScrollTo().performClick()
            composeRule.onNodeWithText("校验并预览").performScrollTo().performClick()
            waitForText("确认导入 1 条规则？")
            composeRule.onNodeWithText("取消").performClick()
            waitGone("确认导入 1 条规则？")
            assertTrue(
                "cancelled import must not write",
                runBlocking { graph.config().getStoredRules().none { it.id == "demo_example" } }
            )

            // Confirm imports the batch disabled and returns to the rule list.
            composeRule.onNodeWithText("校验并预览").performScrollTo().performClick()
            waitForText("确认导入 1 条规则？")
            composeRule.onNodeWithText("确认导入").performClick()
            waitForText("规则管理")
            waitForText("示例跳过")
            waitForDescription("示例跳过，已关闭")
            val imported = runBlocking {
                graph.config().getStoredRules().firstOrNull { it.id == "demo_example" }
            }
            assertNotNull("imported rule missing", imported)
            assertFalse("imported rule must be disabled", imported!!.enabled)
            assertEquals(RuleSource.CUSTOM, imported.source)

            // Generic preview without a connected service refuses and writes nothing.
            composeRule.onNodeWithText("应用").performClick()
            waitForText("应用管理")
            waitForText("百度")
            composeRule.onAllNodesWithText("预览")[0].performClick()
            waitForText("通用识别预览")
            composeRule.onNodeWithText("同意并仅预览").performClick()
            waitForText("预览未完成")
            composeRule.waitUntil(4000) {
                composeRule.onAllNodesWithText("无法核对该应用的安装信息，请确认包名与安装状态").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithText("请先开启无障碍服务并等待连接").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("关闭").performClick()
            waitGone("预览未完成")
            assertTrue(
                "refused preview must not add rules",
                runBlocking { graph.config().getStoredRules().none { it.packageName == "com.baidu.searchbox" } }
            )
            // The existing imported rule is untouched by preview refusal.
            assertNotNull(runBlocking {
                graph.config().getStoredRules().firstOrNull { it.id == "demo_example" }
            })
        }
    }
}
