package com.example.workouttimers

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class HistoryTest {
    private val today = LocalDate.of(2026, 12, 9) // Wednesday

    private fun days(vararg offsets: Long) = offsets.map { today.plusDays(it) }.toSet()

    @Test
    fun streakEmpty() = assertEquals(0, currentStreak(emptySet(), today))

    @Test
    fun streakIncludesToday() = assertEquals(3, currentStreak(days(0, -1, -2, -4), today))

    @Test
    fun streakStillAliveIfLastRunWasYesterday() = assertEquals(2, currentStreak(days(-1, -2), today))

    @Test
    fun streakBrokenAfterAGap() = assertEquals(0, currentStreak(days(-2, -3), today))

    @Test
    fun bestStreakPicksLongest() = assertEquals(3, bestStreak(days(0, -1, -5, -6, -7)))

    @Test
    fun bestStreakEmpty() = assertEquals(0, bestStreak(emptySet()))

    @Test
    fun weekStartIsMonday() {
        assertEquals(LocalDate.of(2026, 12, 7), weekStart(today))
        assertEquals(LocalDate.of(2026, 12, 7), weekStart(LocalDate.of(2026, 12, 13))) // Sunday
        assertEquals(LocalDate.of(2026, 12, 7), weekStart(LocalDate.of(2026, 12, 7)))
    }

    @Test
    fun countInWeekIgnoresOtherWeeks() {
        val zone = java.time.ZoneOffset.UTC
        fun at(d: LocalDate) = HistoryEntry("s", "S", d.atStartOfDay(zone).toInstant().toEpochMilli(), 10)
        val monday = weekStart(today)
        val entries = listOf(
            at(monday.minusDays(1)), // last Sunday
            at(monday), at(today), at(monday.plusDays(6)), // this week
            at(monday.plusDays(7)), // next Monday (e.g. clock corrected backward)
        )
        assertEquals(3, entries.countInWeek(monday, zone))
    }
}
