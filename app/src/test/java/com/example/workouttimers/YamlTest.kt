package com.example.workouttimers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YamlTest {
    private fun sample(): AppData {
        val a = TimerDef(name = "Work: \"hard\" # 1", color = Palette[0], seconds = 40)
        val b = TimerDef(name = "Rest", color = Palette[8], seconds = 20)
        val round = WorkoutSequence(name = "Round", items = listOf(TimerItem(a.id), TimerItem(b.id)))
        val full = WorkoutSequence(name = "Full", items = listOf(TimerItem(b.id), SerieItem(round.id, 3)))
        return AppData(listOf(a, b), listOf(round, full))
    }

    @Test
    fun roundTrip() {
        val d = sample()
        val back = Yaml.parseExport(Yaml.export(d))
        assertEquals(d.timers.map { Triple(it.name, it.color, it.seconds) }, back.timers.map { Triple(it.name, it.color, it.seconds) })
        assertEquals(listOf("Round", "Full"), back.sequences.map { it.name })
        // same expanded workout
        val orig = d.flatten(d.sequences[1].id).map { it.name to it.seconds }
        val again = back.flatten(back.sequences[1].id).map { it.name to it.seconds }
        assertEquals(orig, again)
        assertEquals(7, again.size)
    }

    @Test
    fun timerSerie() {
        val t = TimerDef(name = "Plank", color = Palette[2], seconds = 30)
        val seq = WorkoutSequence(name = "S", items = listOf(TimerSerieItem(t.id, 3), TimerItem(t.id)))
        val d = AppData(listOf(t), listOf(seq))
        assertEquals(4, d.flatten(seq.id).size)
        assertEquals("Plank 2/3", d.flatten(seq.id)[1].context)
        val back = Yaml.parseExport(Yaml.export(d))
        assertEquals(4, back.flatten(back.sequences[0].id).size)
        assertTrue(back.sequences[0].items[0] is TimerSerieItem)
        assertTrue(back.sequences[0].items[1] is TimerItem)
    }

    @Test
    fun weekRoundTrip() {
        val d0 = sample()
        val a = d0.sequences[0].id
        val b = d0.sequences[1].id
        val d = d0.copy(week = listOf(
            listOf(WeekEntry(a, "Morning"), WeekEntry(b)), emptyList(), listOf(WeekEntry(b, "10AM: \"hard\"")),
            emptyList(), emptyList(), emptyList(), listOf(WeekEntry(a)),
        ))
        val back = Yaml.parseExport(Yaml.export(d))
        assertEquals(listOf(2, 0, 1, 0, 0, 0, 1), back.week.map { it.size })
        assertEquals(listOf("Round", "Full"), back.week[0].map { back.sequence(it.sequenceId)!!.name })
        assertEquals(listOf("Morning", ""), back.week[0].map { it.label })
        assertEquals("10AM: \"hard\"", back.week[2][0].label)
        assertEquals("Round", back.sequence(back.week[6][0].sequenceId)!!.name)
    }

    @Test
    fun emptyAndHandWritten() {
        val empty = Yaml.export(AppData(emptyList(), emptyList()))
        try { Yaml.parseExport(empty); assertTrue(false) } catch (e: IllegalArgumentException) { }
        val hand = """
            version: 1
            timers:
            - id: a
              name: Squats   # comment
              color: "#00ff00"
              seconds: 45
            sequences:
            - id: x
              name: 'It''s on'
              items:
              - timer: a
              - serie: x
                times: 2
        """.trimIndent()
        val d = Yaml.parseExport(hand)
        assertEquals("Squats", d.timers[0].name)
        assertEquals(0xFF00FF00, d.timers[0].color)
        assertEquals("It's on", d.sequences[0].name)
        // self-serie loop is dropped
        assertEquals(1, d.sequences[0].items.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun garbage() {
        Yaml.parseExport("just text")
    }

    @Test
    fun controlCharactersSurviveRoundTrip() {
        val t = TimerDef(name = "A\tB\r\nC \u0001 \"q\" \\", color = Palette[0], seconds = 10)
        val d = AppData(listOf(t), listOf(WorkoutSequence(name = "S", items = listOf(TimerItem(t.id)))))
        val back = Yaml.parseExport(Yaml.export(d))
        assertEquals(t.name, back.timers[0].name)
    }

    @Test
    fun tabInsideQuotedValueIsKept() {
        val d = Yaml.parseExport("timers:\n  - id: a\n    name: \"x\ty\"\n    seconds: 5\n")
        assertEquals("x\ty", d.timers[0].name)
    }

    @Test
    fun unterminatedQuoteIsRejected() {
        for (bad in listOf("timers:\n  - id: a\n    name: \"oops\n", "timers:\n  - id: a\n    name: 'oops\n")) {
            try { Yaml.parseExport(bad); assertTrue("accepted: $bad", false) } catch (e: IllegalArgumentException) { }
        }
    }

    @Test
    fun longTimerIsClampedToEditorLimit() {
        val d = Yaml.parseExport("timers:\n  - id: a\n    name: Long\n    seconds: 99999\n")
        assertEquals(MAX_TIMER_SECONDS, d.timers[0].seconds)
    }
}
