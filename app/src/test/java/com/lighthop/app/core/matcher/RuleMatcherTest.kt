package com.lighthop.app.core.matcher

import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.model.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure matcher regression tests. Covers the recognition parts of T01–T06, T19–T21 and T36.
 * No Android framework classes are involved.
 */
class RuleMatcherTest {

    private val pkg = "com.lighthop.testapp"
    private val splash = "com.lighthop.testapp.SplashActivity"
    private val skipId = "$pkg:id/skip_btn"
    private val window = RectI(0, 0, 1080, 2400)

    private fun rule(
        id: String = "r1",
        viewId: String = skipId,
        type: ControlType = ControlType.BUTTON,
        regions: Set<Region> = setOf(Region.ANY),
        timeoutMs: Int = 5000,
        source: RuleSource = RuleSource.BUILTIN,
        enabled: Boolean = true,
        activity: String = ".SplashActivity",
        packageName: String = pkg
    ) = CompiledRule(
        id = id,
        packageName = packageName,
        activity = resolveActivityName(packageName, activity),
        viewId = viewId,
        type = type,
        regions = regions,
        timeoutMs = timeoutMs,
        source = source,
        enabled = enabled
    )

    private fun boundsAt(position: String): RectI = when (position) {
        "TOP_LEFT" -> RectI(40, 150, 260, 270)
        "TOP_RIGHT" -> RectI(820, 150, 1040, 270)
        "LEFT_LOW" -> RectI(40, 1950, 260, 2070)
        "RIGHT_LOW" -> RectI(820, 1950, 1040, 2070)
        "CENTER" -> RectI(410, 1130, 670, 1270)
        else -> error("unknown position $position")
    }

    private fun nodeAt(
        position: String,
        viewId: String? = skipId,
        className: String? = ControlType.BUTTON.className,
        clickable: Boolean = true
    ) = NodeSnapshot(viewId = viewId, bounds = boundsAt(position), className = className, clickable = clickable)

    private fun input(
        nodes: List<NodeSnapshot>,
        elapsedMs: Long = 0L,
        scanComplete: Boolean = true,
        activity: String = splash,
        packageName: String = pkg,
        windowBounds: RectI = window
    ) = MatchInput(
        packageName = packageName,
        activity = activity,
        elapsedMs = elapsedMs,
        nodes = nodes,
        scanComplete = scanComplete,
        windowBounds = windowBounds
    )

    private fun assertCandidate(decision: Decision, expectedRuleId: String, expectedPosition: String) {
        assertTrue("expected candidate but was $decision", decision is Decision.Candidate)
        decision as Decision.Candidate
        assertEquals(expectedRuleId, decision.ruleId)
        assertEquals(skipId, decision.locator.viewId)
        assertEquals(boundsAt(expectedPosition), decision.locator.bounds)
        assertEquals(ControlType.BUTTON.className, decision.locator.className)
    }

    private fun assertSkip(decision: Decision, expected: RejectReason) {
        assertTrue("expected Skip($expected) but was $decision", decision is Decision.Skip)
        assertEquals(expected, (decision as Decision.Skip).reason)
    }

    // ---- T01: ANY rule accepts the three rotating positions and every other in-window position ----

    @Test
    fun t01_anyRegion_matchesRotatingPositions() {
        val rule = rule(regions = setOf(Region.ANY))
        listOf("LEFT_LOW", "TOP_RIGHT", "TOP_LEFT", "RIGHT_LOW", "CENTER").forEach { position ->
            val decision = DefaultRuleMatcher.decide(input(listOf(nodeAt(position))), listOf(rule))
            assertCandidate(decision, "r1", position)
        }
    }

    @Test
    fun t01_multiRegion_matchesSelectedRegionsOnly() {
        val rule = rule(regions = setOf(Region.LEFT_LOW, Region.TOP_RIGHT, Region.TOP_LEFT))
        listOf("LEFT_LOW", "TOP_RIGHT", "TOP_LEFT").forEach { position ->
            assertCandidate(DefaultRuleMatcher.decide(input(listOf(nodeAt(position))), listOf(rule)), "r1", position)
        }
        assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt("CENTER"))), listOf(rule)), RejectReason.OUT_OF_REGION)
    }

    // ---- T02: same ID on another page or another package ----

    @Test
    fun t02_sameIdOnContentPage_isNotSplashPage() {
        val decision = DefaultRuleMatcher.decide(
            input(listOf(nodeAt("TOP_RIGHT")), activity = "com.lighthop.testapp.ContentActivity"),
            listOf(rule())
        )
        assertSkip(decision, RejectReason.NOT_SPLASH_PAGE)
    }

    @Test
    fun t02_sameIdInOtherPackage_isRejected() {
        val decision = DefaultRuleMatcher.decide(
            input(listOf(nodeAt("TOP_RIGHT")), packageName = "com.other.app", activity = "com.other.app.SplashActivity"),
            listOf(rule())
        )
        assertSkip(decision, RejectReason.PACKAGE_NOT_ALLOWED)
    }

    @Test
    fun disabledRule_isNeverUsed() {
        val decision = DefaultRuleMatcher.decide(
            input(listOf(nodeAt("TOP_RIGHT"))),
            listOf(rule(enabled = false))
        )
        assertSkip(decision, RejectReason.NOT_SPLASH_PAGE)
    }

    // ---- T03: two candidates or truncated scan ----

    @Test
    fun t03_twoMatchingNodes_areAmbiguous() {
        val nodes = listOf(nodeAt("TOP_LEFT"), nodeAt("TOP_RIGHT"))
        assertSkip(DefaultRuleMatcher.decide(input(nodes), listOf(rule())), RejectReason.AMBIGUOUS)
        // Even a single-region rule must not guess which of the two same-ID nodes is real.
        assertSkip(
            DefaultRuleMatcher.decide(input(nodes), listOf(rule(regions = setOf(Region.TOP_LEFT)))),
            RejectReason.AMBIGUOUS
        )
    }

    @Test
    fun t03_truncatedScanWithOneCandidate_isRejected() {
        val decision = DefaultRuleMatcher.decide(
            input(listOf(nodeAt("TOP_RIGHT")), scanComplete = false),
            listOf(rule())
        )
        assertSkip(decision, RejectReason.INCOMPLETE_SCAN)
    }

    @Test
    fun t03_truncatedScanWithNoCandidate_isRejected() {
        val decision = DefaultRuleMatcher.decide(input(emptyList(), scanComplete = false), listOf(rule()))
        assertSkip(decision, RejectReason.INCOMPLETE_SCAN)
    }

    // ---- T04: same node satisfies two rules -> one merged candidate, one chance ----

    @Test
    fun t04_twoRulesSameNode_mergeIntoOneCandidateWithBuiltinPriority() {
        val rules = listOf(
            rule(id = "custom_rule", source = RuleSource.CUSTOM, regions = setOf(Region.TOP_RIGHT)),
            rule(id = "builtin_rule", source = RuleSource.BUILTIN, regions = setOf(Region.ANY))
        )
        val decision = DefaultRuleMatcher.decide(input(listOf(nodeAt("TOP_RIGHT"))), rules)
        assertCandidate(decision, "builtin_rule", "TOP_RIGHT")
    }

    @Test
    fun t04_twoRulesSameNode_priorityOrderBuiltinCustomGeneric() {
        val rules = listOf(
            rule(id = "generic_rule", source = RuleSource.CONFIRMED_GENERIC),
            rule(id = "custom_rule", source = RuleSource.CUSTOM),
            rule(id = "builtin_rule", source = RuleSource.BUILTIN)
        )
        assertCandidate(DefaultRuleMatcher.decide(input(listOf(nodeAt("LEFT_LOW"))), rules), "builtin_rule", "LEFT_LOW")
        val withoutBuiltin = rules.filter { it.id != "builtin_rule" }
        assertCandidate(DefaultRuleMatcher.decide(input(listOf(nodeAt("LEFT_LOW"))), withoutBuiltin), "custom_rule", "LEFT_LOW")
        val onlyGeneric = rules.filter { it.id == "generic_rule" }
        assertCandidate(DefaultRuleMatcher.decide(input(listOf(nodeAt("LEFT_LOW"))), onlyGeneric), "generic_rule", "LEFT_LOW")
    }

    // ---- T05: invalid targets are abandoned, never handled with gestures ----

    @Test
    fun t05_notClickable_isRejected() {
        val decision = DefaultRuleMatcher.decide(input(listOf(nodeAt("TOP_RIGHT", clickable = false))), listOf(rule()))
        assertSkip(decision, RejectReason.NOT_CLICKABLE)
    }

    @Test
    fun t05_missingStableViewId_isRejected() {
        assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt("TOP_RIGHT", viewId = null))), listOf(rule())), RejectReason.NO_MATCH)
        assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt("TOP_RIGHT", viewId = ""))), listOf(rule())), RejectReason.NO_MATCH)
    }

    @Test
    fun t05_selfDrawnCustomClass_isRejected() {
        val nodes = listOf(nodeAt("TOP_RIGHT", className = "com.lighthop.testapp.CustomSkipView"))
        assertSkip(DefaultRuleMatcher.decide(input(nodes), listOf(rule())), RejectReason.NO_MATCH)
    }

    @Test
    fun t05_wrongType_isRejected() {
        val nodes = listOf(nodeAt("TOP_RIGHT", className = ControlType.TEXT_VIEW.className))
        assertSkip(DefaultRuleMatcher.decide(input(nodes), listOf(rule(type = ControlType.BUTTON))), RejectReason.NO_MATCH)
        // TextView rule accepts the same node when TextView is the configured type.
        val textDecision = DefaultRuleMatcher.decide(input(nodes), listOf(rule(type = ControlType.TEXT_VIEW)))
        assertTrue(textDecision is Decision.Candidate)
        textDecision as Decision.Candidate
        assertEquals("r1", textDecision.ruleId)
        assertEquals(ControlType.TEXT_VIEW.className, textDecision.locator.className)
        assertEquals(boundsAt("TOP_RIGHT"), textDecision.locator.bounds)
    }

    @Test
    fun t05_invalidOrOutOfWindowBounds_areRejected() {
        val zeroArea = NodeSnapshot(skipId, RectI(100, 100, 100, 200), ControlType.BUTTON.className, true)
        assertSkip(DefaultRuleMatcher.decide(input(listOf(zeroArea)), listOf(rule())), RejectReason.INVALID_BOUNDS)

        val partlyOutside = NodeSnapshot(skipId, RectI(900, 100, 1200, 220), ControlType.BUTTON.className, true)
        assertSkip(DefaultRuleMatcher.decide(input(listOf(partlyOutside)), listOf(rule())), RejectReason.INVALID_BOUNDS)

        val inverted = NodeSnapshot(skipId, RectI(300, 300, 200, 200), ControlType.BUTTON.className, true)
        assertSkip(DefaultRuleMatcher.decide(input(listOf(inverted)), listOf(rule())), RejectReason.INVALID_BOUNDS)

        val badWindow = input(listOf(nodeAt("TOP_RIGHT")), windowBounds = RectI(0, 0, 0, 0))
        assertSkip(DefaultRuleMatcher.decide(badWindow, listOf(rule())), RejectReason.INVALID_BOUNDS)
    }

    @Test
    fun noMatchingNode_isNoMatch() {
        val other = nodeAt("TOP_RIGHT", viewId = "$pkg:id/other_btn")
        assertSkip(DefaultRuleMatcher.decide(input(listOf(other)), listOf(rule())), RejectReason.NO_MATCH)
        assertSkip(DefaultRuleMatcher.decide(input(emptyList()), listOf(rule())), RejectReason.NO_MATCH)
    }

    // ---- T06 matcher part: timeout boundary ----

    @Test
    fun t06_timeoutBoundary_stopsAtLimit() {
        val rule = rule(timeoutMs = 5000)
        assertCandidate(DefaultRuleMatcher.decide(input(listOf(nodeAt("TOP_RIGHT")), elapsedMs = 4999), listOf(rule)), "r1", "TOP_RIGHT")
        assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt("TOP_RIGHT")), elapsedMs = 5000), listOf(rule)), RejectReason.EXPIRED)
        assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt("TOP_RIGHT")), elapsedMs = 9000), listOf(rule)), RejectReason.EXPIRED)
    }

    @Test
    fun t06_rulesExpireIndependently_andOneSharedChanceRemains() {
        val rules = listOf(
            rule(id = "short_rule", timeoutMs = 3000),
            rule(id = "long_rule", timeoutMs = 8000)
        )
        // The 3000ms rule is expired at 3500ms, the 8000ms rule is still active.
        assertCandidate(DefaultRuleMatcher.decide(input(listOf(nodeAt("LEFT_LOW")), elapsedMs = 3500), rules), "long_rule", "LEFT_LOW")
        // At exactly 8000ms every rule has expired.
        assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt("LEFT_LOW")), elapsedMs = 8000), rules), RejectReason.EXPIRED)
    }

    // ---- T19: a region-limited rule never falls back to ANY ----

    @Test
    fun t19_restrictedRegions_rejectMovedButtonWithoutFallback() {
        val rule = rule(regions = setOf(Region.LEFT_LOW, Region.TOP_RIGHT, Region.TOP_LEFT))
        assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt("CENTER"))), listOf(rule)), RejectReason.OUT_OF_REGION)
        assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt("RIGHT_LOW"))), listOf(rule)), RejectReason.OUT_OF_REGION)
    }

    @Test
    fun t19_singleRegion_leftLowOnly() {
        val rule = rule(regions = setOf(Region.LEFT_LOW))
        assertCandidate(DefaultRuleMatcher.decide(input(listOf(nodeAt("LEFT_LOW"))), listOf(rule)), "r1", "LEFT_LOW")
        listOf("TOP_LEFT", "TOP_RIGHT", "RIGHT_LOW", "CENTER").forEach { position ->
            assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt(position))), listOf(rule)), RejectReason.OUT_OF_REGION)
        }
    }

    @Test
    fun regionBoundaries_matchDocumentedFractions() {
        // TOP_LEFT / TOP_RIGHT: upper third and matching side third (inclusive).
        assertTrue(Region.TOP_LEFT.contains(1.0 / 3.0, 1.0 / 3.0))
        assertFalse(Region.TOP_LEFT.contains(1.0 / 3.0 + 0.01, 0.1))
        assertTrue(Region.TOP_RIGHT.contains(2.0 / 3.0, 1.0 / 3.0))
        assertFalse(Region.TOP_RIGHT.contains(0.5, 0.1))
        // LEFT_LOW: x <= 1/3 and y >= 1/2 (includes left middle-lower and left bottom corner).
        assertTrue(Region.LEFT_LOW.contains(1.0 / 3.0, 0.5))
        assertFalse(Region.LEFT_LOW.contains(0.34, 0.9))
        assertFalse(Region.LEFT_LOW.contains(0.1, 0.49))
        assertTrue(Region.LEFT_LOW.contains(0.05, 0.55))
        // RIGHT_LOW: right third and bottom third (inclusive).
        assertTrue(Region.RIGHT_LOW.contains(2.0 / 3.0, 2.0 / 3.0))
        assertFalse(Region.RIGHT_LOW.contains(0.66, 0.9))
        assertFalse(Region.RIGHT_LOW.contains(0.9, 0.66))
        // ANY accepts everything; it only removes the region restriction.
        assertTrue(Region.ANY.contains(0.0, 0.0))
        assertTrue(Region.ANY.contains(0.5, 0.5))
        assertTrue(Region.ANY.contains(1.0, 1.0))
    }

    // ---- T20 recognition part: moved button is re-evaluated, old position never reused ----

    @Test
    fun t20_buttonMovedWithinRegion_followsCurrentBoundsOnly() {
        val rule = rule(regions = setOf(Region.LEFT_LOW, Region.TOP_RIGHT))
        val movedInside = nodeAt("TOP_RIGHT")
        val decision = DefaultRuleMatcher.decide(input(listOf(movedInside)), listOf(rule))
        assertCandidate(decision, "r1", "TOP_RIGHT")
        // A stale position from an earlier round is not part of the input; when the fresh scan
        // shows the button at CENTER, the round is rejected.
        assertSkip(DefaultRuleMatcher.decide(input(listOf(nodeAt("CENTER"))), listOf(rule)), RejectReason.OUT_OF_REGION)
    }

    // ---- T21: same ID inside and outside the region is still ambiguous ----

    @Test
    fun t21_sameIdInsideAndOutsideRegion_isAmbiguous() {
        val rule = rule(regions = setOf(Region.LEFT_LOW))
        val nodes = listOf(nodeAt("LEFT_LOW"), nodeAt("TOP_RIGHT"))
        assertSkip(DefaultRuleMatcher.decide(input(nodes), listOf(rule)), RejectReason.AMBIGUOUS)
    }

    // ---- Deduplication & T36 conflict ----

    @Test
    fun identicalNodeListedTwice_isDeduplicated() {
        val node = nodeAt("TOP_RIGHT")
        assertCandidate(DefaultRuleMatcher.decide(input(listOf(node, node)), listOf(rule())), "r1", "TOP_RIGHT")
    }

    @Test
    fun t03_distinctOverlappingNodes_cannotProveUniqueness() {
        val node = nodeAt("TOP_RIGHT")
        for (second in listOf(node.copy(), node.copy(clickable = false))) {
            for (nodes in listOf(listOf(node, second), listOf(second, node))) {
                assertSkip(DefaultRuleMatcher.decide(input(nodes), listOf(rule())), RejectReason.AMBIGUOUS)
            }
        }
    }

    @Test
    fun sameIdDifferentBounds_isAmbiguousNotDeduplicated() {
        val nodes = listOf(nodeAt("TOP_RIGHT"), nodeAt("LEFT_LOW"))
        assertSkip(DefaultRuleMatcher.decide(input(nodes), listOf(rule())), RejectReason.AMBIGUOUS)
    }

    @Test
    fun t36_builtinAndCustomPointingAtDifferentTargets_conflict() {
        val rules = listOf(
            rule(id = "builtin_rule", viewId = skipId, source = RuleSource.BUILTIN),
            rule(id = "custom_rule", viewId = "$pkg:id/second_skip", source = RuleSource.CUSTOM)
        )
        val nodes = listOf(
            nodeAt("TOP_RIGHT"),
            nodeAt("LEFT_LOW", viewId = "$pkg:id/second_skip")
        )
        assertSkip(DefaultRuleMatcher.decide(input(nodes), rules), RejectReason.CONFLICT)
    }

    @Test
    fun resolveActivityName_handlesRelativeAndFullNames() {
        assertEquals("com.lighthop.testapp.SplashActivity", resolveActivityName("com.lighthop.testapp", ".SplashActivity"))
        assertEquals("com.lighthop.testapp.SplashActivity", resolveActivityName("com.lighthop.testapp", "SplashActivity"))
        assertEquals("com.other.Splash", resolveActivityName("com.lighthop.testapp", "com.other.Splash"))
        assertEquals(
            "com.lighthop.testapp.ui.SplashActivity",
            resolveActivityName("com.lighthop.testapp", ".ui.SplashActivity")
        )
    }
}
