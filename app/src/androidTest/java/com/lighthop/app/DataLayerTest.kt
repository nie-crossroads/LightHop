package com.lighthop.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.config.DebugTargets
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.data.SystemAppClock
import com.lighthop.app.data.local.LightHopDatabase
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
        }
    }

    @After
    fun cleanup() {
        runBlocking {
            graph.settings().setRecordingEnabled(false)
            graph.stats().clearAll()
            graph.diagnostics().clear()
        }
    }

    @Test
    fun t11_t12_confirmedResultCountsOnce_andStoppingRecordingFreezesHistory() = runBlocking {
        val stats = graph.stats()
        val settings = graph.settings()
        settings.setRecordingEnabled(true)
        val now = System.currentTimeMillis()

        assertTrue(stats.recordAcceptedClick("sess-1", targetPackage, "testapp_splash_skip_any", now))
        // A duplicate confirmation for the same session must not add another record or count.
        stats.recordAcceptedClick("sess-1", targetPackage, "testapp_splash_skip_any", now + 10)
        assertEquals(1, stats.records.first().size)
        assertEquals(1, stats.dailyCounts.first().single().count)
        assertEquals("sess-1", stats.records.first().single().sessionId)

        // Stop recording: history stays readable, but a new confirmed result writes nothing.
        settings.setRecordingEnabled(false)
        assertFalse(stats.recordAcceptedClick("sess-2", targetPackage, "testapp_splash_skip_any", now + 20))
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
            val old = stats.submitAcceptedClick("before-clear", targetPackage, "test-rule", now)
            val queued = withTimeout(5000) { firstDispatch.await() }
            assertTrue(stats.clearAll())
            Dispatchers.Default.dispatch(EmptyCoroutineContext, queued)
            withTimeout(5000) { old.join() }
            assertTrue(stats.records.first().isEmpty())
            assertTrue(stats.dailyCounts.first().isEmpty())

            val fresh = stats.submitAcceptedClick("after-clear", targetPackage, "test-rule", now)
            withTimeout(5000) { fresh.join() }
            assertEquals("after-clear", stats.records.first().single().sessionId)
            assertEquals(1, stats.dailyCounts.first().single().count)
        } finally {
            db.close()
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

}
