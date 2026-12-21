package com.lighthop.app.core.matcher

import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.rules.AutomaticSkip

/** Fixed rejection reasons. UI and diagnostics only ever show these enum names. */
enum class RejectReason {
    PACKAGE_NOT_ALLOWED,
    NOT_SPLASH_PAGE,
    EXPIRED,
    INCOMPLETE_SCAN,
    INVALID_BOUNDS,
    NO_MATCH,
    NOT_CLICKABLE,
    OUT_OF_REGION,
    AMBIGUOUS,
    CONFLICT,
    STALE_WINDOW,
    BUDGET_EXHAUSTED,
    SCAN_FAILED,
    POLICY_CHANGED,
    SERVICE_PAUSED,
    SERVICE_DISCONNECTED,
    /** The system rejected the single click request (`performAction` returned false). */
    CLICK_REFUSED,
    /** The click attempt threw or the target could not be re-located. Never retried. */
    CLICK_FAILED,
    /** The click was accepted but no positive post-click evidence arrived in time. */
    CONFIRMATION_TIMEOUT,
    /** The package has no configured post-click confirmation page, so success cannot be claimed. */
    NO_POST_CONDITION,
    /** No click port is available (e.g. release build stub). */
    ACTION_UNAVAILABLE
}

data class MatchInput(
    val packageName: String,
    val activity: String,
    val elapsedMs: Long,
    val nodes: List<NodeSnapshot>,
    val scanComplete: Boolean,
    val windowBounds: RectI
)

/** Only a lead for re-verification inside the current session; never a click coordinate. */
data class NodeLocator(
    val viewId: String,
    val bounds: RectI,
    val className: String
)

sealed interface Decision {
    data class Candidate(val locator: NodeLocator, val ruleId: String, val evidence: PageMarker? = null) : Decision
    data class Skip(val reason: RejectReason) : Decision
}

fun interface RuleMatcher {
    fun decide(input: MatchInput, rules: List<CompiledRule>): Decision
}

/**
 * Pure Kotlin matcher. It never touches Android objects, disk, clock or logs.
 *
 * Order of checks:
 * 1. package / splash activity / enabled rules
 * 2. per-rule timeout (reaching the limit stops the rule)
 * 3. scan completeness (a truncated scan can never prove uniqueness)
 * 4. whole-window exact-feature matching (ID + type), deduplicating only the same instance
 * 5. ambiguity or conflicting rules are rejected before any region guess
 * 6. clickable + valid in-window bounds + allowed region
 */
object DefaultRuleMatcher : RuleMatcher {

    override fun decide(input: MatchInput, rules: List<CompiledRule>): Decision {
        val packageRules = rules.filter { it.packageName == input.packageName }
        if (packageRules.isEmpty()) return Decision.Skip(RejectReason.PACKAGE_NOT_ALLOWED)

        val activity = resolveActivityName(input.packageName, input.activity)
        val pageRules = packageRules.filter { resolveActivityName(it.packageName, it.activity) == activity }
        val enabledPageRules = pageRules.filter { it.enabled }
        if (enabledPageRules.isEmpty()) return Decision.Skip(RejectReason.NOT_SPLASH_PAGE)

        val activeRules = enabledPageRules.filter { input.elapsedMs < it.timeoutMs }
        if (activeRules.isEmpty()) return Decision.Skip(RejectReason.EXPIRED)

        if (!input.scanComplete) return Decision.Skip(RejectReason.INCOMPLETE_SCAN)
        if (!input.windowBounds.isValid) return Decision.Skip(RejectReason.INVALID_BOUNDS)

        var evidence: PageMarker? = null
        if (activeRules.any { it.source == RuleSource.AUTOMATIC }) {
            var target: NodeSnapshot? = null
            var container: NodeSnapshot? = null
            for (node in input.nodes) {
                if (AutomaticSkip.isMarker(input.packageName, node.viewId, node.className)) {
                    if (container != null && container !== node) return Decision.Skip(RejectReason.AMBIGUOUS)
                    container = node
                }
                if (!node.skipLabel && !AutomaticSkip.isTarget(input.packageName, node.viewId)) continue
                if (target != null && target !== node) return Decision.Skip(RejectReason.AMBIGUOUS)
                target = node
            }
            if (target == null) return Decision.Skip(RejectReason.NO_MATCH)
            if (target.skipLabel) {
                if (!AutomaticSkip.eligibleButton(target, input.windowBounds)) return Decision.Skip(RejectReason.OUT_OF_REGION)
                val rule = activeRules.singleOrNull { it.source == RuleSource.AUTOMATIC && it.byLabel &&
                    it.type.className == target.className } ?: return Decision.Skip(RejectReason.CONFLICT)
                return Decision.Candidate(NodeLocator(target.viewId.orEmpty(), target.bounds,
                    rule.type.className), rule.id)
            }
            if (AutomaticSkip.requiresMarker(activity, requireNotNull(target.viewId))) {
                val marker = container ?: return Decision.Skip(RejectReason.NO_MATCH)
                if (!marker.bounds.isValid || !input.windowBounds.contains(marker.bounds) ||
                    !marker.bounds.contains(target.bounds)) return Decision.Skip(RejectReason.INVALID_BOUNDS)
                evidence = PageMarker(requireNotNull(marker.viewId), requireNotNull(marker.className))
            }
            if (target.bounds.width > input.windowBounds.width / 3 ||
                    target.bounds.height > input.windowBounds.height / 6) {
                return Decision.Skip(RejectReason.INVALID_BOUNDS)
            }
        }

        // Splash-page evidence: an authorised page marker must be present exactly once.
        val markers = activeRules.mapNotNull { it.marker }.distinct()
        for (marker in markers) {
            val count = input.nodes.count { it.viewId == marker.viewId && it.className == marker.className }
            if (count > 1) return Decision.Skip(RejectReason.AMBIGUOUS)
            if (count == 0) return Decision.Skip(RejectReason.NOT_SPLASH_PAGE)
        }

        // Each visited node produces a fresh snapshot. Identical fields or overlapping
        // rectangles do not prove identity. Only repeated references can be merged.
        val exactMatches = mutableListOf<Pair<CompiledRule, NodeSnapshot>>()
        for (rule in activeRules) {
            if (rule.byLabel) continue
            var match: NodeSnapshot? = null
            for (node in input.nodes) {
                if (node.viewId != rule.viewId || node.className != rule.type.className) continue
                if (match != null && match !== node) return Decision.Skip(RejectReason.AMBIGUOUS)
                match = node
            }
            if (match != null) exactMatches += rule to match
        }

        // Different rules that point at different exact-feature nodes conflict as targets.
        if (exactMatches.any { it.second !== exactMatches.first().second }) return Decision.Skip(RejectReason.CONFLICT)

        var sawNotClickable = false
        var sawInvalidBounds = false
        var sawOutOfRegion = false
        val validTargets = mutableListOf<Pair<CompiledRule, NodeSnapshot>>()

        for ((rule, node) in exactMatches) {
            if (!node.clickable) {
                sawNotClickable = true
                continue
            }
            if (!node.bounds.isValid || !input.windowBounds.contains(node.bounds)) {
                sawInvalidBounds = true
                continue
            }
            val center = node.normalizedCenter(input.windowBounds)
            if (center == null) {
                sawInvalidBounds = true
                continue
            }
            if (!rule.allows(center.first, center.second)) {
                sawOutOfRegion = true
                continue
            }
            validTargets += rule to node
        }

        if (validTargets.isEmpty()) {
            val reason = when {
                sawNotClickable -> RejectReason.NOT_CLICKABLE
                sawInvalidBounds -> RejectReason.INVALID_BOUNDS
                sawOutOfRegion -> RejectReason.OUT_OF_REGION
                else -> RejectReason.NO_MATCH
            }
            return Decision.Skip(reason)
        }

        // Several rules hitting the exact same node collapse into one candidate (one chance).
        val chosen = validTargets.minWith(compareBy({ it.first.source.priority }, { it.first.id }))
        val node = chosen.second
        return Decision.Candidate(
            locator = NodeLocator(
                viewId = requireNotNull(node.viewId),
                bounds = node.bounds,
                className = requireNotNull(node.className)
            ),
            ruleId = chosen.first.id,
            evidence = evidence
        )
    }

    private fun CompiledRule.allows(normalizedX: Double, normalizedY: Double): Boolean =
        if (Region.ANY in regions) true else regions.any { it != Region.ANY && it.contains(normalizedX, normalizedY) }
}
