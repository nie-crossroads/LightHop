package com.lighthop.app

import android.app.KeyguardManager
import android.os.Bundle
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.core.diagnostics.RecognitionProbe
import com.lighthop.app.debug.TestGraph
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in only, on a dedicated test phone with LightHop manually authorized. */
class P4DeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun launchMatrix() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("p4") == "isolated")
        val i = InstrumentationRegistry.getInstrumentation()
        val context = i.targetContext
        val graph = TestGraph.of(context)
        val zhihu = "com.zhihu.android"
        val support = DeviceTestSupport
        val targets = listOf("com.baidu.searchbox", "com.anjuke.android.app", zhihu)
        val runtime = graph.runtime().snapshot
        var confirmed = 0
        var existing = emptySet<String>()
        fun ready(master: Boolean, enabled: Set<String>) {
            check(support.waitUntil(8000) {
                val s = runtime.value
                s.loaded && s.masterEnabled == master && !s.recordingEnabled &&
                    s.policy.allowedPackages == enabled + existing &&
                    TestGraph.enginePolicyVersion() == s.policy.version
            }) { "Policy not ready" }
            SystemClock.sleep(250)
        }
        fun launch(pkg: String, mode: String, cold: Boolean = true) {
            check(support.isConnected())
            check(!context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
            if (cold) {
                support.shell("am force-stop $pkg")
                check(support.shell("pidof $pkg").isBlank())
            }
            SystemClock.sleep(300)
            i.runOnMainSync { RecognitionProbe.startForTests() }
            val activity = when (pkg) {
                zhihu -> ".app.ui.activity.LauncherActivity"
                "com.baidu.searchbox" -> ".SplashActivity"
                "com.anjuke.android.app" -> ".mainmodule.WelcomeActivity"
                else -> error("Unexpected target")
            }
            if (mode == "automatic") {
                val rules = runtime.value.policy.rules.filter { it.packageName == pkg }
                check(rules.isNotEmpty())
                i.sendStatus(0, Bundle().apply {
                    putString("p4", "launcherMatched=" + rules.all { it.activity == pkg + activity })
                })
            }
            val result = support.shell("am start -W -f 0x10200000 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $pkg/$activity")
            check("Status: ok" in result)
            // Leave the 5 s automatic session and its 3 s cooldown before another cold launch.
            SystemClock.sleep(if (mode == "automatic") 8200 else if (cold) 5500 else 2000)
            val p = RecognitionProbe.state.value
            i.sendStatus(0, Bundle().apply {
                if (mode == "automatic") putString("counts", "labels=${p.labelHits} composite=${p.compositeHits} first=${p.firstScanMs} incomplete=${p.incomplete}")
                putString("p4", "$mode windows=${p.windowStateEvents} events=${p.targetPackageEvents} sessions=${p.sessionsStarted} scans=${p.scans} submitted=${p.actionsSubmitted} confirmed=${p.actionsConfirmed} reason=${p.lastOutcomeReason} ms=${p.lastVerificationElapsedMs}")
            })
            check(support.isConnected() && p.actionsSubmitted in 0..1)
            if (mode == "cold" || mode == "automatic") {
                check(p.targetPackageEvents > 0)
                if (mode == "cold") {
                    check(p.sessionsStarted == 1 && p.scans > 0)
                    check(p.actionsUnconfirmed == 0 && p.actionsConfirmed == p.actionsSubmitted)
                    confirmed += p.actionsConfirmed
                } else {
                    // Require a real scan on each spaced cold launch.
                    check(p.sessionsStarted == 1 && p.scans > 0)
                    // Neither of these versions has a verified content page. Never infer success.
                    check(p.actionsConfirmed == 0 && p.actionsUnconfirmed == p.actionsSubmitted)
                }
            } else check(p.actionsSubmitted == 0 && p.scans == 0)
        }
        check(support.currentEnabledServices() == support.SERVICE_COMPONENT) { "Manual grant required" }
        ActivityScenario.launch(MainActivity::class.java).use {
            // ColorOS can leave the manually authorized service unbound after instrumentation
            // restarts the target process. Rebind only the existing isolated test entry.
            if (!support.waitUntil(3000) { support.isConnected() }) {
                check(support.currentEnabledServices() == support.SERVICE_COMPONENT)
                try {
                    support.disableAccessibilityService()
                    SystemClock.sleep(500)
                } finally {
                    support.restoreAccessibilitySettings(support.SERVICE_COMPONENT)
                }
            }
            check(support.waitUntil(15000) { support.isConnected() && runtime.value.loaded }) { "Manual grant required" }
            val initial = runtime.value
            existing = initial.policy.allowedPackages - targets.toSet()
            check(existing.all { it == "com.baidu.netdisk" })
            check(targets.all { initial.apps.getValue(it).installed })
            check(targets.take(2).all { initial.apps.getValue(it).canDetectAutomatically })
            check(initial.apps.getValue(zhihu).enabledRuleCount == 1)
            val changed = targets.filterNot { initial.apps.getValue(it).selected }
            try {
                runBlocking {
                    graph.settings().setMasterEnabled(false)
                    graph.settings().setRecordingEnabled(false)
                }
                ready(false, initial.policy.allowedPackages)
                compose.onNodeWithText("应用").performClick()
                compose.onNodeWithText("预览").assertDoesNotExist()
                for (pkg in changed) {
                    val name = initial.apps.getValue(pkg).preset.name
                    compose.onNodeWithContentDescription("$name，已关闭").performScrollTo().performClick()
                    check(support.waitUntil(5000) { runtime.value.apps.getValue(pkg).covered })
                    compose.onNodeWithText("同意并仅预览").assertDoesNotExist()
                }
                ready(false, targets.toSet())
                launch(zhihu, "paused")
                runBlocking { graph.settings().setMasterEnabled(true) }
                ready(true, targets.toSet())
                support.shell("am force-stop $zhihu")
                SystemClock.sleep(700)
                for (pkg in targets.take(2)) {
                    i.sendStatus(0, Bundle().apply { putString("target", pkg) })
                    repeat(3) { launch(pkg, "automatic") }
                    support.shell("am force-stop $pkg")
                }
                if (args.getString("automaticOnly") == "true") return@use
                repeat(6) {
                    launch(zhihu, "cold")
                    if (it == 0) {
                        support.shell("am start -a android.intent.action.MAIN -c android.intent.category.HOME")
                        SystemClock.sleep(800)
                        launch(zhihu, "warm", false)
                    }
                }
                runBlocking { graph.runtime().setDetection(zhihu, false) }
                ready(true, targets.take(2).toSet())
                launch(zhihu, "appOff")
                assumeTrue("No confirmed ad sample. Do not claim a positive pass.", confirmed > 0)
            } finally {
                runBlocking {
                    graph.settings().setMasterEnabled(false)
                    changed.forEach { pkg -> graph.runtime().setDetection(pkg, false) }
                    if (zhihu !in changed) graph.runtime().setDetection(zhihu, true)
                    graph.settings().setRecordingEnabled(initial.recordingEnabled)
                    graph.settings().setMasterEnabled(initial.masterEnabled)
                }
                targets.forEach { pkg -> support.shell("am force-stop $pkg") }
            }
        }
    }
}
