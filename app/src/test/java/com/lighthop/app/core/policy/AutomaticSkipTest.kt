package com.lighthop.app.core.policy

import com.lighthop.app.core.matcher.*
import com.lighthop.app.core.model.*
import com.lighthop.app.core.rules.AutomaticSkip
import com.lighthop.app.core.rules.AppPreset
import com.lighthop.app.core.rules.BuiltinCatalog
import org.junit.Assert.*
import org.junit.Test

class AutomaticSkipTest {
    private val pkg = "com.example.fixture"
    private val entry = "$pkg.SplashActivity"
    private val app = InstalledAppInfo(pkg, 7, "fixture", entry)
    private val enabled = AppSelection(pkg, true, false, 7, "fixture", entry)
    private val catalog = BuiltinCatalog(listOf(AppPreset("fixture", "测试", pkg, "测", "#111111")), emptyList())
    private fun build(selection: AppSelection? = enabled, installed: InstalledAppInfo = app) =
        PolicyBuilder.build(1, catalog, listOfNotNull(selection), emptyList(), mapOf(pkg to installed), null)

    @Test fun onlyDirectSwitchOnGrantsDetection() {
        assertTrue(build(null).policy.allowedPackages.isEmpty())
        assertTrue(build(enabled.copy(automaticLauncher = null)).policy.allowedPackages.isEmpty())
        assertTrue(build(enabled.copy(enabled = false)).policy.allowedPackages.isEmpty())
        val result = build()
        assertEquals(setOf(pkg), result.policy.allowedPackages)
        assertTrue(result.approvedPackages.isEmpty())
        assertTrue(result.apps.getValue(pkg).covered)
        assertTrue(result.policy.confirmedContentActivities.isEmpty())
    }

    @Test fun changedIdentityOrUnprovenLauncherBlocksDetection() {
        for (other in listOf(app.copy(signatureHash = "other"), app.copy(versionCode = 8),
                app.copy(launcher = "$pkg.WelcomeActivity"), app.copy(launcher = null))) {
            assertTrue(build(installed = other).policy.rules.isEmpty())
        }
        for (page in listOf("$pkg.PaymentActivity", "$pkg.LoginActivity", "elsewhere.SplashActivity")) {
            assertTrue(build(enabled.copy(automaticLauncher = page), app.copy(launcher = page)).policy.rules.isEmpty())
        }
    }

    private val target = NodeSnapshot("$pkg:id/skip_ad", RectI(800, 90, 970, 160), "android.widget.TextView", true)
    private val input = MatchInput(pkg, entry, 200, listOf(target), true, RectI(0, 0, 1000, 2000))
    private fun decide(case: MatchInput) = DefaultRuleMatcher.decide(case, build().policy.rules)

    @Test fun compositeRequiresOneLabelAndOnlyOptionalCountdown() {
        val parent = target.copy(viewId = null, className = "android.widget.FrameLayout")
        val leaf = target.copy(viewId = null, clickable = false)
        fun match(vararg parts: String) = AutomaticSkip.composite(parent, input.windowBounds,
            parts.map { leaf }) { AutomaticSkip.classify(parts[it]) }
        assertTrue(match("跳过"))
        assertTrue(match("３s", "跳过"))
        assertTrue(match("跳过广告", "(5秒)"))
        assertFalse(match("跳过", "跳过"))
        assertFalse(match("跳过", "了解更多"))
        assertFalse(match("3秒后跳过"))
        assertFalse(match("3秒"))
        val candidate = parent.copy(skipLabel = true)
        assertTrue(decide(input.copy(nodes = listOf(candidate))) is Decision.Candidate)
        assertTrue(decide(input.copy(nodes = listOf(candidate, candidate.copy()))) is Decision.Skip)
        for (invalid in listOf(leaf.copy(clickable = true), leaf.copy(className = "android.widget.EditText"),
            leaf.copy(bounds = RectI(799, 90, 970, 160)))) {
            assertFalse(AutomaticSkip.composite(parent, input.windowBounds, listOf(invalid)) {
                error("unqualified child must never be read")
            })
        }
        assertFalse(AutomaticSkip.composite(parent.copy(clickable = false), input.windowBounds, listOf(leaf)) {
            error("unqualified parent must never be read")
        })
    }

    @Test fun limitedLabelRecognition() {
        for (value in listOf("跳过", "跳过广告", "跳过 3 秒", "5s | 跳过", "跳过(3s)", "跳 过｜３ 秒", "（3s）跳过", "跳过\n5s")) {
            assertTrue(value, AutomaticSkip.matchesLabel(value))
        }
        for (value in listOf(null, "跳过登录", "3秒后跳过", "跳过验证", "略过", "点击跳过广告")) {
            assertFalse(AutomaticSkip.matchesLabel(value))
        }
        val label = target.copy(viewId = null, skipLabel = true)
        assertTrue(decide(input.copy(nodes = listOf(label))) is Decision.Candidate)
        assertTrue(decide(input.copy(nodes = listOf(label.copy(bounds = RectI(400, 800, 600, 920))))) is Decision.Candidate)
        for (nodes in listOf(listOf(label, target), listOf(label, label.copy()),
            listOf(label.copy(clickable = false)), listOf(label.copy(className = "android.widget.EditText")),
            listOf(label.copy(bounds = RectI(-1, 800, 100, 920))))) {
            assertTrue(decide(input.copy(nodes = nodes)) is Decision.Skip)
        }
    }

    @Test fun nonstandardDesktopTargetsRequireSeparateAdEvidence() {
        val container = NodeSnapshot("$pkg:id/launch_ad_layout", input.windowBounds, "android.widget.FrameLayout", false)
        for (page in listOf("$pkg.MainActivity", "$pkg.ui.Navigate", "$pkg.x.y")) {
            val rules = build(enabled.copy(automaticLauncher = page), app.copy(launcher = page)).policy.rules
            assertTrue(rules.isNotEmpty())
            fun match(vararg nodes: NodeSnapshot) = DefaultRuleMatcher.decide(
                input.copy(activity = page, nodes = nodes.toList()), rules)
            assertTrue(match(target) is Decision.Skip)
            val button = target.copy(viewId = "$pkg:id/btn_skip")
            assertTrue(match(button) is Decision.Skip)
            assertTrue(match(button, container.copy(viewId = "other:id/launch_ad_layout")) is Decision.Skip)
            assertTrue(match(button, container.copy(bounds = RectI(0, 0, 300, 800))) is Decision.Skip)
            assertTrue(match(button, container, container.copy()) is Decision.Skip)
            val ok = match(button, container) as Decision.Candidate
            assertEquals(container.viewId, ok.evidence?.viewId)
        }
    }

    @Test fun onlyUniqueAdSpecificButtonInBoundSplashWindowIsEligible() {
        assertTrue(decide(input) is Decision.Candidate)
        for (bad in listOf(target.copy(viewId = "$pkg:id/skip"), target.copy(viewId = "other:id/skip_ad"),
                target.copy(viewId = null), target.copy(clickable = false), target.copy(className = "android.view.View"),
                target.copy(bounds = RectI(500, 0, 1000, 120)))) {
            assertTrue(decide(input.copy(nodes = listOf(bad))) is Decision.Skip)
        }
        assertTrue(decide(input.copy(activity = "$pkg.MainActivity")) is Decision.Skip)
        assertTrue(decide(input.copy(scanComplete = false)) is Decision.Skip)
        assertTrue(decide(input.copy(elapsedMs = 5000)) is Decision.Skip)
        assertEquals(Decision.Skip(RejectReason.AMBIGUOUS),
            decide(input.copy(nodes = listOf(target, target.copy(viewId = "$pkg:id/ad_skip", clickable = false)))))
    }
}
