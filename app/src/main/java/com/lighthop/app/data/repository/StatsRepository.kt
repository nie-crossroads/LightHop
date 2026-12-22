package com.lighthop.app.data.repository

import androidx.room.withTransaction
import com.lighthop.app.core.stats.StatsMath
import com.lighthop.app.core.time.AppClock
import com.lighthop.app.data.local.DailyCountEntity
import com.lighthop.app.data.local.LightHopDatabase
import com.lighthop.app.data.local.OlderTotalEntity
import com.lighthop.app.data.local.SkipRecordEntity
import com.lighthop.app.data.local.StatsDao
import com.lighthop.app.di.ApplicationScope
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Click statistics store. Only system-accepted clicks are written, only while the user
 * keeps recording on. Clearing increments a generation token so an in-flight write from before
 * the clear is rejected. Detailed records and daily counts keep 30 days; older days are folded
 * into a package-less total.
 */
@Singleton
class StatsRepository @Inject constructor(
    private val db: LightHopDatabase,
    private val dao: StatsDao,
    private val settings: SettingsRepository,
    private val clock: AppClock,
    @ApplicationScope private val scope: CoroutineScope
) {
    private val mutex = Mutex()
    private val generation = AtomicLong(0)

    private val _writeError = MutableStateFlow<String?>(null)
    val writeError: StateFlow<String?> = _writeError.asStateFlow()

    val records: Flow<List<SkipRecordEntity>> = dao.observeRecords()
    val dailyCounts: Flow<List<DailyCountEntity>> = dao.observeDaily()
    val olderTotal: Flow<OlderTotalEntity?> = dao.observeOlder()

    /** Fire-and-forget persistence used by the service; failure never triggers another click. */
    fun submitAcceptedClick(sessionId: String, packageName: String, ruleId: String, occurredAtMs: Long): Job {
        val submittedGeneration = generation.get()
        return scope.launch {
            recordAcceptedClick(sessionId, packageName, ruleId, occurredAtMs, ZoneId.systemDefault(), submittedGeneration)
        }
    }

    suspend fun recordAcceptedClick(
        sessionId: String,
        packageName: String,
        ruleId: String,
        occurredAtMs: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): Boolean = recordAcceptedClick(sessionId, packageName, ruleId, occurredAtMs, zone, generation.get())

    private suspend fun recordAcceptedClick(
        sessionId: String,
        packageName: String,
        ruleId: String,
        occurredAtMs: Long,
        zone: ZoneId,
        submittedGeneration: Long
    ): Boolean {
        return try {
            mutex.withLock {
                if (!settings.snapshot().recordingEnabled || generation.get() != submittedGeneration) return false
                db.withTransaction {
                    val today = StatsMath.localDay(clock.wallMs(), zone)
                    cleanupLocked(today)
                    val day = StatsMath.localDay(occurredAtMs, zone)
                    val inserted = dao.insertRecord(
                        SkipRecordEntity(
                            sessionId = sessionId,
                            occurredAtMs = occurredAtMs,
                            localDay = day,
                            packageName = packageName,
                            ruleId = ruleId
                        )
                    )
                    if (inserted != -1L) {
                        val existing = dao.dailyCount(day, packageName)
                        dao.upsertDaily(
                            DailyCountEntity(day, packageName, (existing?.count ?: 0) + 1)
                        )
                    }
                }
                _writeError.value = null
                true
            }
        } catch (_: Exception) {
            _writeError.value = "记录未能更新，本次结果未保存"
            false
        }
    }

    /** Deletes detail and aggregate rows atomically; app selections and rules are preserved. */
    suspend fun clearAll(): Boolean {
        return try {
            mutex.withLock {
                generation.incrementAndGet()
                db.withTransaction {
                    dao.clearRecords()
                    dao.clearDaily()
                    dao.clearOlder()
                }
                _writeError.value = null
                true
            }
        } catch (_: Exception) {
            _writeError.value = "清空失败，旧记录仍保留"
            false
        }
    }

    suspend fun cleanupNow(zone: ZoneId = ZoneId.systemDefault()) {
        try {
            mutex.withLock {
                db.withTransaction { cleanupLocked(StatsMath.localDay(clock.wallMs(), zone)) }
            }
        } catch (_: Exception) {
            // Cleanup failure never blocks browsing existing consistent stats.
        }
    }

    /**
     * Must run inside the transaction and mutex. Days older than the 30-day detail window are
     * summed into OlderTotal (without package names) before their rows are removed.
     */
    private suspend fun cleanupLocked(today: Long) {
        val cutoff = today - (StatsMath.DETAIL_DAYS - 1)
        val expired = dao.daily().filter { it.localDay < cutoff }
        if (expired.isNotEmpty()) {
            val older = dao.older()?.count ?: 0L
            dao.upsertOlder(OlderTotalEntity(count = older + expired.sumOf { it.count.toLong() }))
            dao.deleteDailyBefore(cutoff)
        }
        dao.deleteRecordsBefore(cutoff)
    }
}
