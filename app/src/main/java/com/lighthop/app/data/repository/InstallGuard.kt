package com.lighthop.app.data.repository

import android.content.Context
import com.lighthop.app.data.local.InstallStateEntity
import com.lighthop.app.data.local.LightHopDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Install-generation guard in a no-backup private directory. Restored preferences or database
 * contents without the matching marker are wiped before any repository reads them, so a backup
 * partial restores cannot silently reuse old click permissions. A full clone may copy all markers.
 *
 * The preferences value is copied into the database as well. A database restored on its own
 * (while preferences and the no-backup marker belong to the current install) therefore still
 * fails the generation check and is wiped. A database from the previous schema adopts the
 * current marker once, preserving a normal in-place upgrade.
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
        val fileValue = markerFile.takeIf { it.exists() }?.readText()?.trim()
            ?.takeIf { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) }
        val stored = settings.snapshot()
        val databaseValue = db.installStateDao().get()?.generation
        val upgrading = databaseValue == LightHopDatabase.LEGACY_PENDING && !stored.databaseBound
        if (fileValue != null && stored.installGeneration == fileValue && (upgrading || databaseValue == fileValue)) {
            if (upgrading) db.installStateDao().upsert(InstallStateEntity(generation = fileValue))
            if (!stored.databaseBound) settings.markDatabaseBound()
        } else {
            // Fresh install, backup/restore, missing one of the three copies, or a legacy
            // combination with residual rows: never keep partially matching state.
            val fresh = UUID.randomUUID().toString()
            markerFile.writeText(fresh)
            wipe(fresh)
            db.installStateDao().upsert(InstallStateEntity(generation = fresh))
        }
        config.revokeLegacyGenericApprovals()
        config.seedBuiltinRules()
    }

    private suspend fun wipe(marker: String) {
        // Discard stale temporary files before committing the new generation. Never follow links.
        val cache = context.cacheDir.toPath()
        Files.walkFileTree(cache, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): java.nio.file.FileVisitResult {
                Files.deleteIfExists(file)
                return java.nio.file.FileVisitResult.CONTINUE
            }
        })
        db.clearAllTables()
        settings.resetForInstall(marker)
    }

    companion object {
        const val MARKER_NAME = "install_generation"
    }
}
