package com.example.workouttimers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {
    @Test
    fun flattenCapsNestedSeries() {
        val t = TimerDef(name = "T", color = Palette[0], seconds = 1)
        val a = WorkoutSequence(name = "A", items = listOf(TimerSerieItem(t.id, 99)))
        val b = WorkoutSequence(name = "B", items = listOf(SerieItem(a.id, 99)))
        val c = WorkoutSequence(name = "C", items = listOf(SerieItem(b.id, 99))) // 970,299 steps uncapped
        val d = AppData(listOf(t), listOf(a, b, c))
        val start = System.nanoTime()
        val steps = d.flatten(c.id)
        assertEquals(MAX_STEPS, steps.size)
        assertTrue(d.flattenCapped(c.id).capped)
        assertTrue("flatten too slow", (System.nanoTime() - start) / 1_000_000 < 2000)
    }

    @Test
    fun flattenSmallSequenceIsUntouched() {
        val t = TimerDef(name = "T", color = Palette[0], seconds = 5)
        val s = WorkoutSequence(name = "S", items = listOf(TimerItem(t.id), TimerSerieItem(t.id, 3)))
        assertEquals(4, AppData(listOf(t), listOf(s)).flatten(s.id).size)
    }

    @Test
    fun stepCountTextMarksTheCap() {
        assertEquals("4 steps", stepCountText(4, false))
        assertEquals("5000+ steps", stepCountText(MAX_STEPS, true))
    }

    @Test
    fun skippedRunsDoNotCount() {
        assertTrue(countsAsCompleted(100, 100_000))
        assertTrue(countsAsCompleted(100, 50_000))
        assertFalse(countsAsCompleted(100, 49_999))
        assertFalse(countsAsCompleted(100, 0)) // Next pressed through every step
        assertFalse(countsAsCompleted(0, 0))
    }

    @Test
    fun halfTimeIsCheckedInMilliseconds() {
        assertTrue(countsAsCompleted(3, 1_500)) // 1.5 s of a 3 s plan
        assertFalse(countsAsCompleted(3, 1_499))
    }

    @Test
    fun exactlyMaxStepsIsNotCapped() {
        val t = TimerDef(name = "T", color = Palette[0], seconds = 1)
        fun seq(n: Int) = AppData(listOf(t), listOf(WorkoutSequence(id = "s", name = "S", items = listOf(TimerSerieItem(t.id, n)))))
        val exact = seq(MAX_STEPS).flattenCapped("s")
        assertEquals(MAX_STEPS, exact.steps.size)
        assertFalse(exact.capped)
        val over = seq(MAX_STEPS + 1).flattenCapped("s")
        assertEquals(MAX_STEPS, over.steps.size)
        assertTrue(over.capped)
    }
}
