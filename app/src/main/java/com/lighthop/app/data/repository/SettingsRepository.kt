package com.lighthop.app.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lighthop.app.core.time.AppClock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class AppSettings(
    val masterEnabled: Boolean = false,
    val recordingEnabled: Boolean = false,
    val guideSeenVersion: Int = 0,
    val installGeneration: String? = null,
    val databaseBound: Boolean = false
)

/**
 * Single stored preference document. New installs default to everything off; there is no
 * appearance or theme key (the UI is always dark).
 */
@Singleton
class SettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val clock: AppClock
) {
    private object Keys {
        val MASTER = booleanPreferencesKey("master_enabled")
        val RECORDING = booleanPreferencesKey("recording_enabled")
        val GUIDE = intPreferencesKey("guide_seen_version")
        val INSTALL = stringPreferencesKey("install_generation")
        val DATABASE_BOUND = booleanPreferencesKey("database_bound")
    }

    val flow: Flow<AppSettings> = dataStore.data.map { prefs ->
        AppSettings(
            masterEnabled = prefs[Keys.MASTER] ?: false,
            recordingEnabled = prefs[Keys.RECORDING] ?: false,
            guideSeenVersion = prefs[Keys.GUIDE] ?: 0,
            installGeneration = prefs[Keys.INSTALL],
            databaseBound = prefs[Keys.DATABASE_BOUND] ?: false
        )
    }

    suspend fun snapshot(): AppSettings = flow.first()

    suspend fun setMasterEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.MASTER] = enabled }
    }

    suspend fun setRecordingEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.RECORDING] = enabled }
    }

    suspend fun markGuideSeen(version: Int = GUIDE_VERSION) {
        dataStore.edit { it[Keys.GUIDE] = maxOf(it[Keys.GUIDE] ?: 0, version) }
    }

    suspend fun markDatabaseBound() {
        dataStore.edit { it[Keys.DATABASE_BOUND] = true }
    }

    /** Wipes every setting back to defaults while keeping the new install-generation marker. */
    suspend fun resetForInstall(marker: String) {
        dataStore.edit { prefs ->
            prefs.clear()
            prefs[Keys.INSTALL] = marker
            prefs[Keys.DATABASE_BOUND] = true
        }
    }

    companion object {
        const val GUIDE_VERSION = 1
    }
}
