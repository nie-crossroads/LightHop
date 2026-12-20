package com.lighthop.app.core.rules

import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.Decision
import com.lighthop.app.core.matcher.DefaultRuleMatcher
import com.lighthop.app.core.matcher.MatchInput
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI

data class SimulationScenario(
    val key: String,
    val label: String,
    /** Button centres in normalized window coordinates (0..1). Two points mean an ambiguous page. */
    val points: List<Pair<Double, Double>>
)

data class SimulationResult(
    val scenario: SimulationScenario,
    val matched: Boolean,
    val message: String
)

/**
 * Pure local simulation for the rule editor. It builds synthetic node snapshots only, reuses the
 * production matcher and never touches a device page or any click path.
 */
object RuleSimulator {
    val SCENARIOS: List<SimulationScenario> = listOf(
        SimulationScenario("TOP_LEFT", "左上角", listOf(0.14 to 0.135)),
        SimulationScenario("TOP_RIGHT", "右上角", listOf(0.86 to 0.135)),
        SimulationScenario("LEFT_LOW", "左侧靠下", listOf(0.14 to 0.63)),
        SimulationScenario("BOTTOM_RIGHT", "右下角", listOf(0.86 to 0.86)),
        SimulationScenario("CENTER", "中间", listOf(0.50 to 0.48)),
        SimulationScenario("TWO", "同时两个", listOf(0.86 to 0.135, 0.14 to 0.63)),
        SimulationScenario("OTHER_PAGE", "其他页面", listOf(0.86 to 0.135))
    )

    fun scenario(key: String): SimulationScenario =
        SCENARIOS.firstOrNull { it.key == key } ?: SCENARIOS.first()

    /** Evaluates [draft] against a fixed-size synthetic window at 2 seconds after launch. */
    fun simulate(draft: RuleDraft, scenarioKey: String): SimulationResult {
        val scenario = scenario(scenarioKey)
        val window = RectI(0, 0, 1080, 2400)
        val pageMatches = scenario.key != "OTHER_PAGE"
        val simulatedId = if (pageMatches) draft.viewId else "${draft.packageName}:id/other_control"
        val nodes = scenario.points.map { (x, y) ->
            val cx = x * window.width
            val cy = y * window.height
            NodeSnapshot(
                viewId = simulatedId,
                bounds = RectI(
                    left = (cx - 140).toInt(),
                    top = (cy - 60).toInt(),
                    right = (cx + 140).toInt(),
                    bottom = (cy + 60).toInt()
                ),
                className = draft.type.className,
                clickable = true
            )
        }
        val rule = CompiledRule(
            id = draft.id.ifBlank { "simulation_rule" },
            packageName = draft.packageName,
            activity = resolveActivityName(draft.packageName, draft.activity),
            viewId = draft.viewId,
            type = draft.type,
            regions = draft.regions,
            timeoutMs = draft.timeoutMs,
            source = RuleSource.CUSTOM,
            enabled = true
        )
        val input = MatchInput(
            packageName = draft.packageName,
            activity = resolveActivityName(draft.packageName, draft.activity),
            elapsedMs = 2000,
            nodes = nodes,
            scanComplete = true,
            windowBounds = window
        )
        val decision = DefaultRuleMatcher.decide(input, listOf(rule))
        return when (decision) {
            is Decision.Candidate -> SimulationResult(scenario, true, "匹配到 1 个按钮")
            is Decision.Skip -> {
                val message = when (decision.reason) {
                    RejectReason.AMBIGUOUS, RejectReason.CONFLICT -> "多个候选，放弃点击"
                    RejectReason.OUT_OF_REGION -> "未匹配 · 位置超出范围"
                    RejectReason.NOT_CLICKABLE -> "未匹配 · 控件不可点击"
                    RejectReason.EXPIRED -> "未匹配 · 已超过检测时长"
                    else -> "未匹配 · 页面或控件不符"
                }
                SimulationResult(scenario, false, message)
            }
        }
    }
}
