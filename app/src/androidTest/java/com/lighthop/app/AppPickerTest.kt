package com.lighthop.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.debug.TestGraph
import org.junit.Rule
import org.junit.Test

class AppPickerTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun multipleSelectionsSurviveSearchAndCancelWithoutSaving() {
        val graph = TestGraph.of(InstrumentationRegistry.getInstrumentation().targetContext)
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.waitUntil(10000) { graph.runtime().snapshot.value.loaded }
            val before = graph.runtime().snapshot.value.apps.mapValues { it.value.selected }
            ui.onNodeWithText("规则").assertDoesNotExist()
            ui.onNodeWithText("应用").performClick()
            ui.onNodeWithContentDescription("添加自选应用").performClick()
            val available = isToggleable() and isEnabled()
            ui.waitUntil(15000) { ui.onAllNodes(available).fetchSemanticsNodes().size >= 2 }
            ui.onAllNodes(available)[0].performClick()
            ui.onAllNodes(available)[1].performClick()
            ui.onNodeWithText("添加并开启（2）").assertIsEnabled()
            ui.onNode(hasSetTextAction()).performTextInput("com.lighthop.app.nonexistent")
            ui.onNodeWithText("没有匹配的应用").assertExists()
            ui.onNode(hasSetTextAction()).performTextClearance()
            ui.onNodeWithText("添加并开启（2）").assertIsEnabled()
            ui.onNodeWithContentDescription("返回").performClick()
            ui.onNodeWithText("应用管理").assertExists()
            check(before == graph.runtime().snapshot.value.apps.mapValues { it.value.selected })
        }
    }

    @Test fun reenableTwoSelectedTargetsTogether() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("batch") == "authorized")
        val runtime = TestGraph.of(InstrumentationRegistry.getInstrumentation().targetContext).runtime()
        val targets = listOf("com.baidu.netdisk", "com.baidu.searchbox")
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.waitUntil(10000) { runtime.snapshot.value.loaded }
            check(targets.all { runtime.snapshot.value.apps[it]?.covered == true })
            try {
                kotlinx.coroutines.runBlocking { targets.forEach { runtime.setDetection(it, false) } }
                ui.waitUntil(8000) { targets.all { runtime.snapshot.value.apps[it]?.selected == false } }
                ui.onNodeWithText("应用").performClick()
                ui.onNodeWithContentDescription("添加自选应用").performClick()
                for (pkg in targets) {
                    ui.onNode(hasSetTextAction()).performTextReplacement(pkg)
                    ui.waitUntil(15000) { ui.onAllNodes(hasText(pkg) and isToggleable()).fetchSemanticsNodes().size == 1 }
                    ui.onNode(hasText(pkg) and isToggleable()).performClick()
                }
                ui.onNodeWithText("添加并开启（2）").performClick()
                ui.waitUntil(8000) { targets.all { runtime.snapshot.value.apps[it]?.covered == true } }
                ui.onNodeWithText("应用管理").assertExists()
            } finally {
                kotlinx.coroutines.runBlocking { targets.forEach { runtime.setDetection(it, true) } }
            }
        }
    }
}
