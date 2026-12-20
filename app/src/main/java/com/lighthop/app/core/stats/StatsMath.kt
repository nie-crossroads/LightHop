package com.lighthop.app.core.stats

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class TrendBar(val label: String, val count: Int)

data class RankEntry(val packageName: String, val count: Int)

data class HistoryEntry(
    val sessionId: String,
    val occurredAtMs: Long,
    val localDay: Long,
    val packageName: String
)

data class HistoryGroup(
    val localDay: Long,
    val label: String,
    val entries: List<HistoryEntry>
)

/**
 * Pure statistics rules shared by home, stats and history.
 *
 * - "today" starts at local midnight of the supplied zone;
 * - 7-day and 30-day ranges include today;
 * - 30 days are split into six 5-day groups from earliest to latest;
 * - ranking counts confirmed results in the same range, ties sorted by app name.
 */
object StatsMath {
    const val DETAIL_DAYS = 30
    const val ESTIMATED_SECONDS_PER_SKIP = 4
    const val RECENT_LIMIT = 4

    fun today(zone: ZoneId = ZoneId.systemDefault(), nowMs: Long = System.currentTimeMillis()): Long =
        Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toEpochDay()

    fun localDay(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate().toEpochDay()

    fun dayLabel(localDay: Long): String = LocalDate.ofEpochDay(localDay).toString()

    fun timeLabel(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))

    /** Inclusive local-day range for the last [days] days ending at [today]. */
    fun rangeDays(today: Long, days: Int): LongRange = (today - days + 1)..today

    fun sumInRange(dailyCounts: List<Pair<Long, Int>>, today: Long, days: Int): Int {
        val range = rangeDays(today, days)
        return dailyCounts.filter { it.first in range }.sumOf { it.second }
    }

    /** Total = older folded total + all retained daily rows. */
    fun lifetimeTotal(olderCount: Long, dailyCounts: List<Pair<Long, Int>>): Long =
        olderCount + dailyCounts.sumOf { it.second.toLong() }

    fun bars7(today: Long, dailyByDay: Map<Long, Int>): List<TrendBar> {
        val days = rangeDays(today, 7).toList()
        val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
        return days.mapIndexed { index, day ->
            val label = if (day == today) "今天" else weekdays[LocalDate.ofEpochDay(day).dayOfWeek.value - 1]
            TrendBar(label = if (index == days.lastIndex) "今天" else label, count = dailyByDay[day] ?: 0)
        }
    }

    fun bars30(today: Long, dailyByDay: Map<Long, Int>): List<TrendBar> {
        val start = today - 29
        return (0 until 6).map { group ->
            val from = start + group * 5
            val to = from + 4
            val count = (from..to).sumOf { dailyByDay[it] ?: 0 }
            TrendBar(label = "${group * 5 + 1}–${group * 5 + 5}", count = count)
        }
    }

    fun rank(countByPackage: Map<String, Int>, names: Map<String, String>): List<RankEntry> =
        countByPackage.entries
            .filter { it.value > 0 }
            .map { RankEntry(it.key, it.value) }
            .sortedWith(compareByDescending<RankEntry> { it.count }.thenBy { names[it.packageName] ?: it.packageName })

    fun estimatedSeconds(count: Int): Int = count * ESTIMATED_SECONDS_PER_SKIP

    fun durationText(seconds: Int): String {
        if (seconds <= 0) return "0 秒"
        val minutes = seconds / 60
        val rest = seconds % 60
        return if (minutes > 0) "$minutes 分 $rest 秒" else "$rest 秒"
    }

    /** Groups confirmed records by local day, newest first; labels are 今天/昨天/具体日期. */
    fun historyGroups(
        records: List<HistoryEntry>,
        today: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<HistoryGroup> =
        records.groupBy { it.localDay }
            .entries
            .sortedByDescending { it.key }
            .map { (day, entries) ->
                val label = when (day) {
                    today -> "今天"
                    today - 1 -> "昨天"
                    else -> {
                        val date = LocalDate.ofEpochDay(day)
                        "${date.monthValue} 月 ${date.dayOfMonth} 日"
                    }
                }
                HistoryGroup(
                    localDay = day,
                    label = label,
                    entries = entries.sortedByDescending { it.occurredAtMs }
                )
            }
}
