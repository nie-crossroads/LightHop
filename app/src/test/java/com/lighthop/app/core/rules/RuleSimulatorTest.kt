package com.lighthop.app.core.rules

import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleSimulatorTest {

    private val draft = RuleDraft(
        id = "custom_sim", packageName = "com.example.app", name = "模拟",
        activity = ".SplashActivity", viewId = "com.example.app:id/skip_btn",
        type = ControlType.BUTTON, regions = setOf(Region.ANY), timeoutMs = 5000
    )

    @Test
    fun anyRegion_matchesAllSinglePositions_butTwoButtonsAreAmbiguous() {
        for (scenario in listOf("TOP_LEFT", "TOP_RIGHT", "LEFT_LOW", "BOTTOM_RIGHT", "CENTER")) {
            val result = RuleSimulator.simulate(draft, scenario)
            assertTrue("$scenario should match", result.matched)
            assertEquals("匹配到 1 个按钮", result.message)
        }
        val two = RuleSimulator.simulate(draft, "TWO")
        assertFalse(two.matched)
        assertEquals("多个候选，放弃点击", two.message)
    }

    @Test
    fun selectedRegion_rejectsOtherPositions_withoutFallingBackToAny() {
        val topRight = draft.copy(regions = setOf(Region.TOP_RIGHT))
        assertTrue(RuleSimulator.simulate(topRight, "TOP_RIGHT").matched)
        val center = RuleSimulator.simulate(topRight, "CENTER")
        assertEquals("未匹配 · 位置超出范围", center.message)
        val leftLow = RuleSimulator.simulate(topRight.copy(regions = setOf(Region.TOP_RIGHT, Region.LEFT_LOW)), "LEFT_LOW")
        assertTrue(leftLow.matched)
    }

    @Test
    fun otherPageOrMismatchedControl_neverMatches() {
        assertEquals("未匹配 · 页面或控件不符", RuleSimulator.simulate(draft, "OTHER_PAGE").message)

        val wrongType = draft.copy(type = ControlType.TEXT_VIEW)
        assertEquals("未匹配 · 页面或控件不符", RuleSimulator.simulate(wrongType, "OTHER_PAGE").message)
        val wrongId = draft.copy(viewId = "com.example.app:id/other")
        assertTrue(RuleSimulator.simulate(wrongId, "TOP_RIGHT").matched)
        assertEquals("未匹配 · 页面或控件不符", RuleSimulator.simulate(wrongId, "OTHER_PAGE").message)
    }
}
