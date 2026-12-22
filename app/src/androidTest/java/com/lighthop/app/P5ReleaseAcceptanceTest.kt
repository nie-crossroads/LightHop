package com.lighthop.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.config.DebugTargets
import com.lighthop.app.data.repository.AddTargetResult
import com.lighthop.app.debug.TestGraph
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P5 data-lifecycle checks (T39/T40). These tests are driven by the external acceptance steps
 * because they need the app installed fresh or restored between runs:
 *
 * - `-e p5 seed`: write fictional settings, selections, a manual app, a record and a cache file;
 * - uninstall the app and reinstall the same signed APK;
 * - `-e p5 fresh`: verify all data and switches are back to defaults;
 * - restore old private files (without the no-backup marker), then `-e p5 after_restore`.
 *
 * The ordinary suite skips them. Only build with the debug test target (versionCode 1).
 */
@RunWith(AndroidJUnit4::class)
class P5ReleaseAcceptanceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val graph by lazy { TestGraph.of(context) }
    private val mode: String get() = InstrumentationRegistry.getArguments().getString("p5").orEmpty()
    private val targetPackage = DebugTargets.TEST_PACKAGE

    @Test
    fun t39_seedFictionalStateForUninstall() {
        assumeTrue(mode == "seed")
        runBlocking {
            assertTrue(graph.installGuard().markerFile.exists())
            graph.settings().setMasterEnabled(true)
            graph.settings().setRecordingEnabled(true)
            graph.settings().markGuideSeen()
            graph.config().setAppEnabled(targetPackage, true)
            assertEquals(
                AddTargetResult.Added,
                graph.config().addManualApp("com.example.p5fixture", "P5 虚构应用")
            )
            assertTrue(
                graph.stats().recordAcceptedClick(
                    "p5-uninstall-session", targetPackage, "testapp_splash_skip_any", System.currentTimeMillis()
                )
            )
            graph.diagnostics().record(
                targetPackage, com.lighthop.app.core.matcher.RejectReason.AMBIGUOUS, recordingEnabled = true
            )
        }
        // A controlled cache file stands in for temporary input that must disappear on uninstall.
        File(context.cacheDir, P5_CACHE_FILE).writeText("P5 controlled cache fixture")
        assertTrue(graph.runtime().let { DeviceTestSupport.waitUntil(5000) {
            val snap = it.snapshot.value
            snap.loaded && snap.masterEnabled && snap.recordingEnabled
        } })
    }

    @Test
    fun t39_t40_freshInstallOrRestoredResidueHasDefaultsOnly() {
        assumeTrue(mode == "fresh" || mode == "after_restore")
        assertCleanInstall()
    }

    private fun assertCleanInstall() {
        assertTrue(
            "runtime did not finish loading",
            DeviceTestSupport.waitUntil(5000) { graph.runtime().snapshot.value.loaded }
        )
        runBlocking {
            val settings = graph.settings().snapshot()
            assertFalse("master must be off", settings.masterEnabled)
            assertFalse("recording must be off", settings.recordingEnabled)
            assertEquals("guide must be unseen", 0, settings.guideSeenVersion)
            val marker = graph.installGuard().markerFile.readText().trim()
            assertTrue(marker.isNotEmpty())
            assertEquals(marker, settings.installGeneration)
            assertEquals(marker, graph.database().installStateDao().get()?.generation)

            assertTrue("no app selection may survive", graph.config().getSelections().isEmpty())
            assertTrue("no manual app may survive", graph.config().manualAppsFlow.first().isEmpty())
            val rules = graph.database().ruleDao().getAll()
            assertTrue("no legacy/custom rules may survive", rules.all { it.source == "BUILTIN" })
            assertTrue(graph.stats().records.first().isEmpty())
            assertTrue(graph.stats().dailyCounts.first().isEmpty())
            assertEquals(0L, graph.stats().olderTotal.first()?.count ?: 0L)

            val snapshot = graph.runtime().snapshot.value
            assertFalse(snapshot.masterEnabled)
            assertFalse(snapshot.recordingEnabled)
            assertTrue("no app may be covered before user action", snapshot.policy.allowedPackages.isEmpty())
            assertTrue("no app may be selected after fresh install", snapshot.apps.values.none { it.selected })
        }
        assertFalse("temporary cache fixture must not survive", File(context.cacheDir, P5_CACHE_FILE).exists())
    }

    private companion object {
        const val P5_CACHE_FILE = "p5_fixture_cache.txt"
    }
}
