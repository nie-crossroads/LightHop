package com.lighthop.app.core.stats

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsMathTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private fun ms(text: String): Long =
        ZonedDateTime.of(
            text.substring(0, 4).toInt(), text.substring(5, 7).toInt(), text.substring(8, 10).toInt(),
            text.substring(11, 13).toInt(), text.substring(14, 16).toInt(), 0, 0, zone
        ).toInstant().toEpochMilli()

    @Test
    fun localDay_usesLocalMidnight_notUtc() {
        // 2026-12-20 00:30 in Shanghai is still 2026-12-19 in UTC.
        val day = StatsMath.localDay(ms("2026-12-20T00:30"), zone)
        assertEquals(StatsMath.localDay(ms("2026-12-20T23:59"), zone), day)
        val today = StatsMath.today(zone, ms("2026-12-20T12:00"))
        assertEquals(day, today)
        assertEquals("2026-12-20", StatsMath.dayLabel(today))
        assertEquals("12-20", StatsMath.dayLabel(today).substring(5))
    }

    @Test
    fun sevenDayBars_includeToday_and30DayBarsSplitIntoSixGroupsOfFive() {
        val today = 20_000L
        val daily = (0 until 30).associate { offset -> (today - offset) to (offset + 1) }
        val bars7 = StatsMath.bars7(today, daily)
        assertEquals(7, bars7.size)
        assertEquals("今天", bars7.last().label)
        assertEquals(1, bars7.last().count)
        assertEquals(7, bars7.first().count)

        val bars30 = StatsMath.bars30(today, daily)
        assertEquals(6, bars30.size)
        assertEquals(listOf("1–5", "6–10", "11–15", "16–20", "21–25", "26–30"), bars30.map { it.label })
        // Earliest group holds offsets 29..25 -> counts 30+29+28+27+26 = 140
        assertEquals(140, bars30.first().count)
        // Latest group holds offsets 4..0 -> counts 5+4+3+2+1 = 15
        assertEquals(15, bars30.last().count)
        assertEquals(465, bars30.sumOf { it.count })
    }

    @Test
    fun rangeSumAndLifetimeTotal() {
        val today = 500L
        val daily = listOf(today - 6 to 2, today to 3, today - 7 to 9)
        assertEquals(5, StatsMath.sumInRange(daily, today, 7))
        assertEquals(14, StatsMath.sumInRange(daily, today, 30))
        assertEquals(114L, StatsMath.lifetimeTotal(100L, daily))
        assertEquals(100L, StatsMath.lifetimeTotal(100L, emptyList()))
    }

    @Test
    fun ranking_tiesSortByAppName_andZerosHidden() {
        val names = mapOf("p.b" to "Beta", "p.a" to "Alpha", "p.c" to "Gamma")
        val rank = StatsMath.rank(mapOf("p.a" to 3, "p.b" to 3, "p.c" to 0), names)
        assertEquals(listOf("p.a", "p.b"), rank.map { it.packageName })
        assertEquals(listOf(3, 3), rank.map { it.count })
    }

    @Test
    fun estimatedSaving_isAlwaysDerivedFromFourSeconds() {
        assertEquals(16, StatsMath.estimatedSeconds(4))
        assertEquals("1 分 4 秒", StatsMath.durationText(64))
        assertEquals("1 分 0 秒", StatsMath.durationText(60))
        assertEquals("59 秒", StatsMath.durationText(59))
        assertEquals("0 秒", StatsMath.durationText(0))
    }

    @Test
    fun historyGrouping_labelsTodayYesterdayAndDates() {
        val today = 20_000L
        val records = listOf(
            HistoryEntry("s1", 1000, today, "p.a"),
            HistoryEntry("s2", 500, today, "p.b"),
            HistoryEntry("s3", 300, today - 1, "p.a"),
            HistoryEntry("s4", 200, today - 3, "p.a")
        )
        val groups = StatsMath.historyGroups(records, today, zone)
        assertEquals(3, groups.size)
        assertEquals("今天", groups[0].label)
        assertEquals(listOf("s1", "s2"), groups[0].entries.map { it.sessionId })
        assertEquals("昨天", groups[1].label)
        assertTrue(groups[2].label.endsWith("日"))
    }
}
