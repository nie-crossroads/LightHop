package com.lighthop.app.data.repository

import android.content.Context
import com.lighthop.app.data.local.LightHopDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Install-generation guard in a no-backup private directory. Restored preferences or database
 * contents without the matching marker are wiped before any repository reads them, so a backup
 * or clone can never resurrect old selections, rules, statistics or click permissions.
 */
@Singleton
class InstallGuard @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: LightHopDatabase,
    private val settings: SettingsRepository,
    private val config: ConfigRepository
) {
    val markerFile: File get() = File(context.noBackupFilesDir, MARKER_NAME)

    suspend fun ensureInitialized() {
        val fileValue = markerFile.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
        val stored = settings.snapshot().installGeneration
        when {
            fileValue == null && stored == null -> {
                val fresh = UUID.randomUUID().toString()
                markerFile.writeText(fresh)
                settings.setInstallGeneration(fresh)
            }
            fileValue == null -> {
                val fresh = UUID.randomUUID().toString()
                markerFile.writeText(fresh)
                wipe(fresh)
            }
            stored != fileValue -> wipe(fileValue)
        }
        config.revokeLegacyGenericApprovals()
        config.seedBuiltinRules()
    }

    private suspend fun wipe(marker: String) {
        db.clearAllTables()
        settings.resetForInstall(marker)
    }

    companion object {
        const val MARKER_NAME = "install_generation"
    }
}
