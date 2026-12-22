package com.lighthop.app

import androidx.room.Room
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lighthop.app.config.DebugTargets
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.rules.BuiltinCatalog
import com.lighthop.app.data.SystemAppClock
import com.lighthop.app.data.local.AppPolicyEntity
import com.lighthop.app.data.local.LightHopDatabase
import com.lighthop.app.data.local.InstallStateEntity
import com.lighthop.app.data.local.RuleEntity
import com.lighthop.app.data.repository.ConfigRepository
import com.lighthop.app.data.repository.SettingsRepository
import com.lighthop.app.debug.TestGraph
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T39 / T40 (local part): restored preferences or database rows never survive without the
 * matching no-backup install marker. A missing or mismatched marker wipes selections, rules,
 * records and settings, then re-seeds the built-in catalog; a matching marker keeps user data.
 */
@RunWith(AndroidJUnit4::class)
class InstallMigrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val graph by lazy { TestGraph.of(instrumentation.targetContext) }
    private val targetPackage = DebugTargets.TEST_PACKAGE

    @Before
    fun prepare() {
        runBlocking {
            val guard = graph.installGuard()
            if (!guard.markerFile.exists() || graph.settings().snapshot().installGeneration == null) {
                guard.ensureInitialized()
            }
            graph.settings().setMasterEnabled(false)
            graph.settings().setRecordingEnabled(false)
            graph.config().setAppEnabled(targetPackage, false)
            graph.stats().clearAll()
        }
    }

    @After
    fun cleanup() {
        runBlocking {
            graph.settings().setMasterEnabled(false)
            graph.settings().setRecordingEnabled(false)
            graph.stats().clearAll()
            graph.database().manualAppDao().clear()
        }
    }

    @Test
    fun restoredBackupWithoutMatchingMarker_isWiped_andAllDefaultsOff() = runBlocking {
        val settings = graph.settings()
        val config = graph.config()
        val stats = graph.stats()
        settings.setMasterEnabled(true)
        settings.setRecordingEnabled(true)
        settings.markGuideSeen()
        config.setAppEnabled(targetPackage, true)
        assertTrue(stats.recordAcceptedClick("mig-session", targetPackage, "testapp_splash_skip_any", System.currentTimeMillis()))
        assertTrue(stats.records.first().isNotEmpty())
        val builtinCount = config.getStoredRules().size

        // Restored data still carries the old generation; the no-backup marker belongs to this install.
        val newMarker = "restored-" + UUID.randomUUID()
        graph.installGuard().markerFile.writeText(newMarker)
        graph.installGuard().ensureInitialized()

        val after = settings.snapshot()
        assertFalse("master switch must reset off", after.masterEnabled)
        assertFalse("recording must reset off", after.recordingEnabled)
        assertEquals(0, after.guideSeenVersion)
        assertFalse(newMarker == after.installGeneration)
        assertEquals(after.installGeneration, graph.installGuard().markerFile.readText().trim())
        assertTrue(config.getSelections().isEmpty())
        assertTrue(stats.records.first().isEmpty())
        assertTrue(stats.dailyCounts.first().isEmpty())
        assertEquals(0L, stats.olderTotal.first()?.count ?: 0L)
        val rules = config.getStoredRules()
        assertEquals(builtinCount, rules.size)
    }

    @Test
    fun missingMarkerWithStoredInstallValue_wipesRestoredData() = runBlocking {
        graph.settings().setMasterEnabled(true)
        graph.config().setAppEnabled(targetPackage, true)
        val markerFile = graph.installGuard().markerFile
        assertTrue(markerFile.delete())

        graph.installGuard().ensureInitialized()

        assertFalse(graph.settings().snapshot().masterEnabled)
        assertTrue(graph.config().getSelections().isEmpty())
        assertTrue(markerFile.exists())
        val regenerated = markerFile.readText().trim()
        assertTrue(regenerated.isNotEmpty())
        assertEquals(regenerated, graph.settings().snapshot().installGeneration)
    }

    @Test
    fun databaseOnlyRestoreWithStaleGeneration_isWiped() = runBlocking {
        val settings = graph.settings()
        val config = graph.config()
        val stats = graph.stats()
        settings.setMasterEnabled(true)
        settings.setRecordingEnabled(true)
        config.setAppEnabled(targetPackage, true)
        assertTrue(stats.recordAcceptedClick("db-only-session", targetPackage, "testapp_splash_skip_any", System.currentTimeMillis()))
        val currentMarker = checkNotNull(settings.snapshot().installGeneration)
        // Simulate only the database being restored from an older install while preferences and
        // the no-backup marker still belong to this one.
        graph.database().installStateDao().upsert(InstallStateEntity(generation = "older-install-" + UUID.randomUUID()))

        graph.installGuard().ensureInitialized()

        val after = settings.snapshot()
        assertFalse(after.masterEnabled)
        assertFalse(after.recordingEnabled)
        assertTrue(config.getSelections().isEmpty())
        assertTrue(stats.records.first().isEmpty())
        assertFalse(currentMarker == after.installGeneration)
        assertEquals(after.installGeneration, graph.database().installStateDao().get()?.generation)
    }

    @Test
    fun databaseResidueWithoutMarkerOrStoredGeneration_isWiped() = runBlocking {
        val settings = graph.settings()
        val config = graph.config()
        val stats = graph.stats()
        settings.setMasterEnabled(true)
        settings.setRecordingEnabled(true)
        config.setAppEnabled(targetPackage, true)
        assertTrue(config.addManualApp("com.example.p5fixture", "P5 虚构应用") is com.lighthop.app.data.repository.AddTargetResult.Added)
        assertTrue(stats.recordAcceptedClick("both-missing", targetPackage, "testapp_splash_skip_any", System.currentTimeMillis()))

        // Simulate the state left by a partial restore that brings the database but neither
        // preferences nor the no-backup marker: the old guard treated this as a fresh install.
        assertTrue(graph.installGuard().markerFile.delete())
        forgetStoredInstallGeneration(settings)
        graph.installGuard().ensureInitialized()

        val after = settings.snapshot()
        assertTrue(graph.installGuard().markerFile.exists())
        val regenerated = graph.installGuard().markerFile.readText().trim()
        assertTrue(regenerated.isNotEmpty())
        assertEquals(regenerated, after.installGeneration)
        assertEquals(regenerated, graph.database().installStateDao().get()?.generation)
        assertFalse(after.masterEnabled)
        assertFalse(after.recordingEnabled)
        assertTrue(config.getSelections().isEmpty())
        assertTrue(config.manualAppsFlow.first().isEmpty())
        assertTrue(stats.records.first().isEmpty())
    }

    @Test
    fun legacyDatabaseWithoutGeneration_adoptsMarkerAndKeepsUserData() = runBlocking {
        val settings = graph.settings()
        val marker = checkNotNull(settings.snapshot().installGeneration)
        settings.setMasterEnabled(true)
        graph.config().setAppEnabled(targetPackage, true)
        val field = SettingsRepository::class.java.getDeclaredField("dataStore")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val store = field.get(settings) as DataStore<Preferences>
        store.edit { it.remove(androidx.datastore.preferences.core.booleanPreferencesKey("database_bound")) }
        val sql = graph.database().openHelper.writableDatabase
        sql.execSQL("DROP TABLE install_state")
        LightHopDatabase.MIGRATION_2_3.migrate(sql)

        graph.installGuard().ensureInitialized()

        assertTrue("normal in-place upgrade must keep the master switch", settings.snapshot().masterEnabled)
        assertTrue(graph.config().getSelections().any { it.packageName == targetPackage && it.enabled })
        assertEquals(marker, graph.database().installStateDao().get()?.generation)
    }

    @Test
    fun missingGenerationOrRepeatedUpgrade_resetsPermissions() = runBlocking {
        val dao = graph.database().installStateDao()
        repeat(2) { attempt ->
            graph.settings().setMasterEnabled(true)
            graph.config().setAppEnabled(targetPackage, true)
            if (attempt == 0) dao.clear()
            else dao.upsert(InstallStateEntity(generation = LightHopDatabase.LEGACY_PENDING))
            graph.installGuard().ensureInitialized()
            assertFalse(graph.settings().snapshot().masterEnabled)
            assertTrue(graph.config().getSelections().isEmpty())
        }
    }

    @Test
    fun legacyImplicitApprovalIsRevokedWithoutTouchingOtherSelections() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, LightHopDatabase::class.java).build()
        try {
            val policy = db.appPolicyDao()
            val rules = db.ruleDao()
            val config = ConfigRepository(
                db, policy, rules, db.manualAppDao(), BuiltinCatalog(emptyList(), emptyList()), SystemAppClock()
            )
            val otherPackage = "com.lighthop.fixture.other"
            policy.upsert(AppPolicyEntity(targetPackage, true, true, 1L, "fixture-signature"))
            policy.upsert(AppPolicyEntity(otherPackage, true))
            rules.insert(RuleEntity(
                id = "legacy_generic", packageName = targetPackage, name = "旧通用规则",
                source = "CONFIRMED_GENERIC", enabled = true, activity = ".SplashActivity",
                viewId = "$targetPackage:id/skip_btn", controlType = ControlType.BUTTON.name,
                regions = Region.ANY.name, timeoutMs = 5000
            ))

            repeat(2) { config.revokeLegacyGenericApprovals() }

            val revoked = checkNotNull(policy.get(targetPackage))
            assertFalse(revoked.enabled)
            assertFalse(revoked.genericConfirmed)
            assertEquals(null, revoked.confirmedSignatureHash)
            assertFalse(checkNotNull(rules.get("legacy_generic")).enabled)
            assertTrue(checkNotNull(policy.get(otherPackage)).enabled)
        } finally {
            db.close()
        }
    }

    @Test
    fun matchingMarker_keepsUserSelectionsAndSwitch() = runBlocking {
        val before = graph.settings().snapshot()
        val markerValue = before.installGeneration
        assertNotNull(markerValue)
        graph.settings().setMasterEnabled(true)
        graph.config().setAppEnabled(targetPackage, true)
        try {
            graph.installGuard().ensureInitialized()

            assertTrue(graph.settings().snapshot().masterEnabled)
            assertTrue(graph.config().getSelections().any { it.packageName == targetPackage && it.enabled })
            assertEquals(markerValue, graph.settings().snapshot().installGeneration)
        } finally {
            graph.settings().setMasterEnabled(false)
            graph.config().setAppEnabled(targetPackage, false)
        }
    }

    /**
     * Removes only the preferences generation while keeping the active DataStore file and all
     * database rows. This is a test-only way to simulate a partial restore of another source.
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun forgetStoredInstallGeneration(settings: SettingsRepository) {
        val field = SettingsRepository::class.java.getDeclaredField("dataStore")
        field.isAccessible = true
        val store = field.get(settings) as DataStore<Preferences>
        store.edit { it.remove(stringPreferencesKey("install_generation")) }
    }
}
