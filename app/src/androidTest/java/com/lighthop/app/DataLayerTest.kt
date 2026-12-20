package com.lighthop.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.config.DebugTargets
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.rules.RuleDraft
import com.lighthop.app.data.AndroidAppInfoProvider
import com.lighthop.app.data.SystemAppClock
import com.lighthop.app.data.local.LightHopDatabase
import com.lighthop.app.data.repository.ImportCommitResult
import com.lighthop.app.data.repository.RuleToggleResult
import com.lighthop.app.data.repository.SaveRuleResult
import com.lighthop.app.data.repository.StatsRepository
import com.lighthop.app.debug.TestGraph
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-side data checks for the P3 persistence boundaries: confirmed results are counted once,
 * stopping recording freezes history, diagnostics live only in memory while recording, and
 * rule edits/imports never widen permissions or partially write.
 */
@RunWith(AndroidJUnit4::class)
class DataLayerTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val graph by lazy { TestGraph.of(instrumentation.targetContext) }
    private val targetPackage = DebugTargets.TEST_PACKAGE

    @Before
    fun prepare() {
        runBlocking {
            graph.settings().setMasterEnabled(false)
            graph.settings().setRecordingEnabled(false)
            graph.stats().clearAll()
            graph.diagnostics().clear()
            graph.config().getStoredRules()
                .filter { it.source == RuleSource.CUSTOM }
                .forEach { graph.config().deleteCustomRule(it.id) }
        }
    }

    @After
    fun cleanup() {
        runBlocking {
            graph.settings().setRecordingEnabled(false)
            graph.stats().clearAll()
            graph.diagnostics().clear()
            graph.config().getStoredRules()
                .filter { it.source == RuleSource.CUSTOM }
                .forEach { graph.config().deleteCustomRule(it.id) }
        }
    }

    @Test
    fun t11_t12_confirmedResultCountsOnce_andStoppingRecordingFreezesHistory() = runBlocking {
        val stats = graph.stats()
        val settings = graph.settings()
        settings.setRecordingEnabled(true)
        val now = System.currentTimeMillis()

        assertTrue(stats.recordConfirmed("sess-1", targetPackage, "testapp_splash_skip_any", now))
        // A duplicate confirmation for the same session must not add another record or count.
        stats.recordConfirmed("sess-1", targetPackage, "testapp_splash_skip_any", now + 10)
        assertEquals(1, stats.records.first().size)
        assertEquals(1, stats.dailyCounts.first().single().count)
        assertEquals("sess-1", stats.records.first().single().sessionId)

        // Stop recording: history stays readable, but a new confirmed result writes nothing.
        settings.setRecordingEnabled(false)
        assertFalse(stats.recordConfirmed("sess-2", targetPackage, "testapp_splash_skip_any", now + 20))
        assertEquals(1, stats.records.first().size)
        assertEquals(1, stats.dailyCounts.first().single().count)

        // Re-enabling does not backfill the result skipped while recording was off.
        settings.setRecordingEnabled(true)
        assertEquals(1, stats.records.first().size)

        // Clearing removes details and aggregates; nothing old returns afterwards.
        assertTrue(stats.clearAll())
        assertTrue(stats.records.first().isEmpty())
        assertTrue(stats.dailyCounts.first().isEmpty())
    }

    @Test
    fun t13_confirmationsQueuedBeforeClearCannotReappear() = runBlocking {
        val context = instrumentation.targetContext
        val db = Room.inMemoryDatabaseBuilder(context, LightHopDatabase::class.java).build()
        try {
            val firstDispatch = CompletableDeferred<Runnable>()
            val gated = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    if (!firstDispatch.complete(block)) Dispatchers.Default.dispatch(context, block)
                }
            }
            val settings = graph.settings()
            settings.setRecordingEnabled(true)
            val stats = StatsRepository(db, db.statsDao(), settings, SystemAppClock(), CoroutineScope(gated))
            val now = System.currentTimeMillis()
            val old = stats.submitConfirmed("before-clear", targetPackage, "test-rule", now)
            val queued = withTimeout(5000) { firstDispatch.await() }
            assertTrue(stats.clearAll())
            Dispatchers.Default.dispatch(EmptyCoroutineContext, queued)
            withTimeout(5000) { old.join() }
            assertTrue(stats.records.first().isEmpty())
            assertTrue(stats.dailyCounts.first().isEmpty())

            val fresh = stats.submitConfirmed("after-clear", targetPackage, "test-rule", now)
            withTimeout(5000) { fresh.join() }
            assertEquals("after-clear", stats.records.first().single().sessionId)
            assertEquals(1, stats.dailyCounts.first().single().count)
        } finally {
            db.close()
        }
    }

    @Test
    fun previewConfirmation_staysOffAndReplacesTheOldTarget() = runBlocking {
        val context = instrumentation.targetContext
        val installed = checkNotNull(AndroidAppInfoProvider(context).read(targetPackage))
        val identity = AppIdentity(installed.versionCode, installed.signatureHash)
        val config = graph.config()
        try {
            config.setAppEnabled(targetPackage, true)
            assertTrue(config.confirmGeneric(targetPackage, ".SplashActivity", "$targetPackage:id/skip_btn", "android.widget.Button", identity))
            assertTrue(config.confirmGeneric(targetPackage, ".SplashActivity", "$targetPackage:id/new_skip", "android.widget.Button", identity))
            val selection = config.getSelections().single { it.packageName == targetPackage }
            assertTrue(selection.genericConfirmed)
            assertFalse(selection.enabled)
            val rule = config.getStoredRules().single { it.packageName == targetPackage && it.source == RuleSource.CONFIRMED_GENERIC }
            assertFalse(rule.enabled)
            assertEquals("$targetPackage:id/new_skip", rule.viewId)
        } finally {
            graph.installGuard().markerFile.delete()
            graph.installGuard().ensureInitialized()
        }
    }

    @Test
    fun t32_diagnostics_areInMemoryOnly_andOnlyWrittenWhileRecording() {
        val diagnostics = graph.diagnostics()
        diagnostics.clear()

        diagnostics.record(targetPackage, RejectReason.AMBIGUOUS, recordingEnabled = false)
        assertTrue(diagnostics.lastReasons.value.isEmpty())

        diagnostics.record(targetPackage, RejectReason.AMBIGUOUS, recordingEnabled = true)
        assertEquals(RejectReason.AMBIGUOUS, diagnostics.lastReasons.value[targetPackage])

        // A confirmation clears that app's last reason only while recording stays on.
        diagnostics.onConfirmed(targetPackage, recordingEnabled = false)
        assertEquals(RejectReason.AMBIGUOUS, diagnostics.lastReasons.value[targetPackage])
        diagnostics.onConfirmed(targetPackage, recordingEnabled = true)
        assertTrue(diagnostics.lastReasons.value.isEmpty())

        diagnostics.record(targetPackage, RejectReason.NOT_CLICKABLE, recordingEnabled = true)
        diagnostics.clear()
        assertTrue(diagnostics.lastReasons.value.isEmpty())
    }

    @Test
    fun ruleEditsAndImports_neverGrantPermissions_orWritePartialBatches() = runBlocking {
        val config = graph.config()
        val customId = "data_layer_custom"
        val draft = RuleDraft(
            id = customId,
            packageName = targetPackage,
            name = "数据层测试规则",
            activity = ".SplashActivity",
            viewId = "$targetPackage:id/skip_btn",
            type = ControlType.BUTTON,
            regions = setOf(Region.TOP_RIGHT),
            timeoutMs = 5000
        )
        assertTrue(config.saveCustomRule(draft, editingId = null) is SaveRuleResult.Saved)
        val saved = config.getStoredRules().first { it.id == customId }
        assertFalse("saved rules always start disabled", saved.enabled)
        assertEquals(RuleSource.CUSTOM, saved.source)

        // Enabling without an approved app is refused and leaves the rule disabled.
        val refused = config.setRuleEnabled(customId, true) { false }
        assertTrue(refused is RuleToggleResult.Refused)
        assertFalse(config.getStoredRules().first { it.id == customId }.enabled)
        assertTrue(config.setRuleEnabled(customId, true) { true } is RuleToggleResult.Changed)
        config.setRuleEnabled(customId, false) { true }

        // Built-in rules cannot be rewritten or deleted through the custom paths.
        val builtin = config.getStoredRules().first { it.source == RuleSource.BUILTIN }
        assertTrue(config.saveCustomRule(draft, editingId = builtin.id) is SaveRuleResult.Rejected)
        assertFalse(config.deleteCustomRule(builtin.id))

        // A batch with an existing ID is rejected as a whole: the new first rule is not written.
        val firstNew = draft.copy(id = "data_layer_batch_first")
        val duplicate = draft.copy(id = builtin.id, name = "重复编号")
        val result = config.importRules(listOf(firstNew, duplicate))
        assertTrue(result is ImportCommitResult.Rejected)
        assertTrue(config.getStoredRules().none { it.id == "data_layer_batch_first" })

        // Single-region legacy restriction is kept on import; nothing is enabled implicitly.
        val imported = config.importRules(
            listOf(draft.copy(id = "data_layer_batch_ok", regions = setOf(Region.LEFT_LOW)))
        )
        assertTrue(imported is ImportCommitResult.Imported)
        val row = config.getStoredRules().first { it.id == "data_layer_batch_ok" }
        assertFalse(row.enabled)
        assertEquals(setOf(Region.LEFT_LOW), row.regions)

        // Clearing stats preserves selections and rules.
        config.setAppEnabled(targetPackage, true)
        graph.stats().clearAll()
        assertTrue(config.getStoredRules().any { it.id == customId })
        assertTrue(config.getSelections().any { it.packageName == targetPackage && it.enabled })
        config.setAppEnabled(targetPackage, false)
    }
}
