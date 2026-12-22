package com.lighthop.app.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "app_policy")
data class AppPolicyEntity(
    @PrimaryKey val packageName: String,
    val enabled: Boolean = false,
    val genericConfirmed: Boolean = false,
    val confirmedVersionCode: Long? = null,
    val confirmedSignatureHash: String? = null,
    val updatedAtMs: Long = 0L,
    val automaticLauncher: String? = null
)

@Entity(tableName = "rules", indices = [Index("packageName")])
data class RuleEntity(
    @PrimaryKey val id: String,
    val packageName: String,
    val name: String,
    val source: String,
    val enabled: Boolean,
    val activity: String,
    val viewId: String,
    val controlType: String,
    /** "ANY" or a comma separated list of 1–4 named regions. */
    val regions: String,
    val timeoutMs: Int,
    val formatVersion: Int = 1,
    val createdAtMs: Long = 0L
)

@Entity(tableName = "skip_records", indices = [Index("localDay", "packageName")])
data class SkipRecordEntity(
    @PrimaryKey val sessionId: String,
    val occurredAtMs: Long,
    val localDay: Long,
    val packageName: String,
    val ruleId: String
)

@Entity(tableName = "daily_counts", primaryKeys = ["localDay", "packageName"])
data class DailyCountEntity(
    val localDay: Long,
    val packageName: String,
    val count: Int
)

@Entity(tableName = "older_total")
data class OlderTotalEntity(
    @PrimaryKey val id: Int = 0,
    val count: Long = 0L
)

@Entity(tableName = "manual_apps")
data class ManualAppEntity(
    @PrimaryKey val packageName: String,
    val name: String,
    val addedAtMs: Long
)

/**
 * Install generation copied into the database so a database restored on its own cannot be
 * mistaken for the current install's data. The no-backup marker remains the primary evidence.
 */
@Entity(tableName = "install_state")
data class InstallStateEntity(
    @PrimaryKey val id: Int = 0,
    val generation: String
)

@Dao
interface InstallStateDao {
    @Query("SELECT * FROM install_state WHERE id = 0 LIMIT 1")
    suspend fun get(): InstallStateEntity?

    @Upsert
    suspend fun upsert(row: InstallStateEntity)

    @Query("DELETE FROM install_state")
    suspend fun clear()
}

@Dao
interface AppPolicyDao {
    @Query("SELECT * FROM app_policy")
    fun observeAll(): Flow<List<AppPolicyEntity>>

    @Query("SELECT * FROM app_policy")
    suspend fun getAll(): List<AppPolicyEntity>

    @Query("SELECT * FROM app_policy WHERE packageName = :packageName LIMIT 1")
    suspend fun get(packageName: String): AppPolicyEntity?

    @Upsert
    suspend fun upsert(row: AppPolicyEntity)

    @Query("DELETE FROM app_policy")
    suspend fun clear()
}

@Dao
interface RuleDao {
    @Query("SELECT * FROM rules WHERE source = 'BUILTIN' ORDER BY createdAtMs ASC, id ASC")
    fun observeAll(): Flow<List<RuleEntity>>

    @Query("SELECT * FROM rules")
    suspend fun getAll(): List<RuleEntity>

    @Query("SELECT * FROM rules WHERE id = :id LIMIT 1")
    suspend fun get(id: String): RuleEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(row: RuleEntity)

    @Update
    suspend fun update(row: RuleEntity)

    @Query("DELETE FROM rules")
    suspend fun clear()
}

@Dao
interface ManualAppDao {
    @Query("SELECT * FROM manual_apps ORDER BY addedAtMs ASC")
    fun observeAll(): Flow<List<ManualAppEntity>>

    @Query("SELECT * FROM manual_apps")
    suspend fun getAll(): List<ManualAppEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(row: ManualAppEntity)

    @Query("DELETE FROM manual_apps WHERE packageName = :packageName")
    suspend fun delete(packageName: String)

    @Query("DELETE FROM manual_apps")
    suspend fun clear()
}

@Dao
interface StatsDao {
    @Query("SELECT * FROM skip_records ORDER BY occurredAtMs DESC")
    fun observeRecords(): Flow<List<SkipRecordEntity>>

    @Query("SELECT * FROM skip_records ORDER BY occurredAtMs DESC LIMIT :limit OFFSET :offset")
    suspend fun records(limit: Int, offset: Int): List<SkipRecordEntity>

    @Query("SELECT * FROM daily_counts")
    fun observeDaily(): Flow<List<DailyCountEntity>>

    @Query("SELECT * FROM daily_counts")
    suspend fun daily(): List<DailyCountEntity>

    @Query("SELECT * FROM daily_counts WHERE localDay = :localDay AND packageName = :packageName LIMIT 1")
    suspend fun dailyCount(localDay: Long, packageName: String): DailyCountEntity?

    @Upsert
    suspend fun upsertDaily(row: DailyCountEntity)

    @Query("SELECT * FROM older_total WHERE id = 0 LIMIT 1")
    fun observeOlder(): Flow<OlderTotalEntity?>

    @Query("SELECT * FROM older_total WHERE id = 0 LIMIT 1")
    suspend fun older(): OlderTotalEntity?

    @Upsert
    suspend fun upsertOlder(row: OlderTotalEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRecord(row: SkipRecordEntity): Long

    @Query("DELETE FROM skip_records WHERE localDay < :cutoff")
    suspend fun deleteRecordsBefore(cutoff: Long): Int

    @Query("DELETE FROM daily_counts WHERE localDay < :cutoff")
    suspend fun deleteDailyBefore(cutoff: Long): Int

    @Query("DELETE FROM skip_records")
    suspend fun clearRecords()

    @Query("DELETE FROM daily_counts")
    suspend fun clearDaily()

    @Query("DELETE FROM older_total")
    suspend fun clearOlder()
}

@Database(
    entities = [
        AppPolicyEntity::class,
        RuleEntity::class,
        SkipRecordEntity::class,
        DailyCountEntity::class,
        OlderTotalEntity::class,
        ManualAppEntity::class,
        InstallStateEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class LightHopDatabase : RoomDatabase() {
    abstract fun appPolicyDao(): AppPolicyDao
    abstract fun ruleDao(): RuleDao
    abstract fun statsDao(): StatsDao
    abstract fun manualAppDao(): ManualAppDao
    abstract fun installStateDao(): InstallStateDao

    companion object {
        const val NAME = "lighthop.db"
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                // Existing selections never acquire automatic detection during an update.
                db.execSQL("ALTER TABLE app_policy ADD COLUMN automaticLauncher TEXT")
            }
        }
        const val LEGACY_PENDING = "pending-v2-upgrade"
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                // The first rc8 launch adopts the current no-backup marker into this table.
                db.execSQL(
                    "CREATE TABLE `install_state` " +
                        "(`id` INTEGER NOT NULL, `generation` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("INSERT INTO install_state (id, generation) VALUES (0, ?)", arrayOf(LEGACY_PENDING))
            }
        }
    }
}
