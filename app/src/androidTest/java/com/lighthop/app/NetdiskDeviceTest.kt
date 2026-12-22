package com.lighthop.app

import android.app.KeyguardManager
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.core.diagnostics.RecognitionProbe
import com.lighthop.app.debug.TestGraph
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Requires a manually authorized device and a previously added target. */
class NetdiskDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun automaticColdLaunch() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("netdisk") == "authorized")
        val i = InstrumentationRegistry.getInstrumentation()
        val context = i.targetContext
        val graph = TestGraph.of(context)
        val state = graph.runtime().snapshot
        val args = InstrumentationRegistry.getArguments()
        val pkg = if (args.getString("target") == "search") "com.baidu.searchbox" else "com.baidu.netdisk"
        val desktop = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val entry = context.packageManager.queryIntentActivities(desktop, 0)
            .first { it.activityInfo.enabled && it.activityInfo.exported }.activityInfo
        val launcher = android.content.ComponentName(pkg, entry.name).flattenToShortString()
        val rounds = args.getString("rounds")?.toIntOrNull()?.coerceIn(1, 8) ?: 3
        val device = DeviceTestSupport
        check(device.currentEnabledServices() == device.SERVICE_COMPONENT)
        ActivityScenario.launch(MainActivity::class.java).use {
            if (!device.waitUntil(3000) { device.isConnected() }) {
                check(device.currentEnabledServices() == device.SERVICE_COMPONENT)
                try {
                    device.disableAccessibilityService()
                    SystemClock.sleep(500)
                } finally {
                    device.restoreAccessibilitySettings(device.SERVICE_COMPONENT)
                }
            }
            check(device.waitUntil(15000) { device.isConnected() && state.value.loaded })
            val initial = state.value
            val app = initial.apps.getValue(pkg)
            check(app.canDetectAutomatically)
            i.sendStatus(0, Bundle().apply {
                putString("netdisk", "initialMaster=" + initial.masterEnabled +
                    " selected=" + app.selected + " covered=" + app.covered)
            })
            if (args.getString("verifyStats") == "true") {
                check(initial.masterEnabled && initial.recordingEnabled && app.covered)
                check(pkg == "com.baidu.netdisk")
                check(device.waitUntil(5000) { state.value.policy.version == TestGraph.enginePolicyVersion() })
                fun totals() = runBlocking {
                    graph.stats().records.first().count { it.packageName == pkg } to
                        graph.stats().dailyCounts.first().filter { it.packageName == pkg }.sumOf { it.count }
                }
                repeat(rounds) {
                    check(!context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
                    val before = totals()
                    device.shell("am force-stop $pkg")
                    SystemClock.sleep(500)
                    i.runOnMainSync { RecognitionProbe.startForTests() }
                    check("Status: ok" in device.shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $launcher"))
                    SystemClock.sleep(8200)
                    val p = RecognitionProbe.state.value
                    val after = totals()
                    i.sendStatus(0, Bundle().apply {
                        putString("netdisk", "submitted=${p.actionsSubmitted} confirmed=${p.actionsConfirmed} end=${p.lastOutcomeReason} records=${after.first - before.first} daily=${after.second - before.second}")
                    })
                    check(p.actionsSubmitted in 0..1 && p.actionsConfirmed in 0..p.actionsSubmitted)
                    check(after.first - before.first == p.actionsSubmitted && after.second - before.second == p.actionsSubmitted)
                    if (p.actionsSubmitted == 1) {
                        val today = com.lighthop.app.core.stats.StatsMath.today(nowMs = System.currentTimeMillis())
                        val count = runBlocking { graph.stats().dailyCounts.first() }
                            .filter { it.localDay == today }.sumOf { it.count }
                        device.shell("am start -W -f 0x10020000 -n ${context.packageName}/${MainActivity::class.java.name}")
                        compose.waitUntil(8000) {
                            listOf("今日已点击", count.toString(), app.preset.name).all {
                                compose.onAllNodesWithText(it, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                            }
                        }
                    }
                }
                return
            }
            try {
                runBlocking {
                    graph.settings().setRecordingEnabled(false)
                    graph.settings().setMasterEnabled(false)
                }
                check(device.waitUntil(5000) { !state.value.masterEnabled && !state.value.recordingEnabled })
                if (!app.selected) {
                    compose.onNodeWithText("应用").performClick()
                    compose.onNodeWithContentDescription("${app.preset.name}，已关闭").performScrollTo().performClick()
                }
                check(device.waitUntil(5000) { state.value.apps.getValue(pkg).covered })
                check(state.value.policy.rules.any { it.packageName == pkg && it.source == com.lighthop.app.core.matcher.RuleSource.AUTOMATIC })
                runBlocking { graph.settings().setMasterEnabled(true) }
                check(device.waitUntil(5000) {
                    state.value.masterEnabled && state.value.policy.version == TestGraph.enginePolicyVersion()
                })
                var completed = 0
                repeat(rounds) {
                    check(!context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
                    device.shell("am force-stop $pkg")
                    SystemClock.sleep(500)
                    check(device.shell("pidof $pkg").isBlank())
                    i.runOnMainSync { RecognitionProbe.startForTests() }
                    val start = device.shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $launcher")
                    check("Status: ok" in start)
                    SystemClock.sleep(8100)
                    val p = RecognitionProbe.state.value
                    i.sendStatus(0, Bundle().apply {
                        putString("counts", "buttons=${p.smallButtons} layouts=${p.smallContainers} leaves=${p.smallLeaves} views=${p.smallViews} composite=${p.compositeHits} hits=${p.labelHits} first=${p.firstScanMs} maxWalk=${p.maxWalkMs} incomplete=${p.incomplete}")
                        putString("netdisk", "windows=${p.windowStateEvents} sessions=${p.sessionsStarted} scans=${p.scans} verificationMs=${p.lastVerificationElapsedMs} end=${p.lastOutcomeReason} nodes=${p.lastNodeCount} complete=${p.lastScanComplete} reason=${p.lastScanReason} submitted=${p.actionsSubmitted} confirmed=${p.actionsConfirmed}")
                    })
                    check(device.isConnected() && p.windowStateEvents > 0)
                    check(p.sessionsStarted in 0..1 && p.actionsSubmitted in 0..1 && p.actionsConfirmed in 0..p.actionsSubmitted)
                    check(p.sessionsStarted == 1 && p.scans > 0)
                    if (p.lastScanComplete == true) completed++
                }
                check(completed == rounds)
            } finally {
                device.shell("am force-stop $pkg")
                runBlocking {
                    if (!app.selected) graph.runtime().setDetection(pkg, false)
                    graph.settings().setRecordingEnabled(initial.recordingEnabled)
                    graph.settings().setMasterEnabled(initial.masterEnabled)
                }
            }
        }
    }
}
