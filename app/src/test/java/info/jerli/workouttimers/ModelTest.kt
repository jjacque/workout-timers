package info.jerli.workouttimers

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

    private fun chain(n: Int): Pair<AppData, List<WorkoutSequence>> {
        val t = TimerDef(name = "T", color = Palette[0], seconds = 1)
        // S0 -> S1 -> ... -> S(n-1), each a one-item serie; the last holds a timer.
        val seqs = (0 until n).map { i ->
            WorkoutSequence(id = "s$i", name = "S$i", items = listOf(if (i == n - 1) TimerItem(t.id) else SerieItem("s${i + 1}", 1)))
        }
        return AppData(listOf(t), seqs) to seqs
    }

    @Test
    fun deepChainDoesNotOverflowTheStack() {
        val (d, seqs) = chain(50_000)
        val res = d.flattenCapped(seqs[0].id) // would be a StackOverflowError with recursion
        assertTrue(res.capped) // nesting deeper than MAX_DEPTH is cut
        assertEquals(0, res.steps.size)
    }

    @Test
    fun chainWithinDepthLimitExpandsFully() {
        val (d, seqs) = chain(MAX_DEPTH)
        val res = d.flattenCapped(seqs[0].id)
        assertEquals(1, res.steps.size)
        assertFalse(res.capped)
    }

    @Test
    fun dependsOnWorksOnDeepChains() {
        val (d, seqs) = chain(50_000)
        assertTrue(d.dependsOn(seqs[0].id, seqs.last().id))
        assertFalse(d.dependsOn(seqs.last().id, seqs[0].id))
    }

    @Test
    fun eligibleSeriesRejectsLoops() {
        val (d, seqs) = chain(200)
        // s0 already contains the last one, so putting s0 inside it would loop.
        assertFalse(d.eligibleSeries(seqs.last().id).any { it.id == seqs[0].id })
        assertTrue(d.eligibleSeries(seqs[0].id).any { it.id == seqs.last().id })
    }

    @Test
    fun selfReferencingSerieWithHugeCountIsSkippedFast() {
        val t = TimerDef(name = "T", color = Palette[0], seconds = 1)
        val loop = WorkoutSequence(id = "l", name = "L", items = listOf(SerieItem("l", Int.MAX_VALUE), TimerItem(t.id)))
        val d = AppData(listOf(t), listOf(loop))
        val start = System.nanoTime()
        val res = d.flattenCapped("l")
        assertEquals(1, res.steps.size) // the cyclic item is skipped, the timer still plays
        assertFalse(res.capped)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 1000)
    }

    @Test
    fun hugeCountOfAnEmptySequenceIsBounded() {
        val empty = WorkoutSequence(id = "e", name = "E")
        val outer = WorkoutSequence(id = "o", name = "O", items = listOf(SerieItem("e", Int.MAX_VALUE)))
        val d = AppData(emptyList(), listOf(empty, outer))
        val start = System.nanoTime()
        val res = d.flattenCapped("o")
        assertTrue(res.capped) // work budget hit
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2000)
    }

    @Test
    fun clampTimerSecondsKeepsEditableRange() {
        assertEquals(1, clampTimerSeconds(0))
        assertEquals(1, clampTimerSeconds(-5))
        assertEquals(30, clampTimerSeconds(30))
        assertEquals(MAX_TIMER_SECONDS, clampTimerSeconds(1_000_000))
    }
}
