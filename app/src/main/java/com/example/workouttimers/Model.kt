package com.example.workouttimers

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import java.util.UUID

/** A single workout task: name, background color (ARGB), duration. */
data class TimerDef(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val color: Long,
    val seconds: Int,
)

/** Entry of a sequence: either one timer, or a serie (another sequence repeated [times]). */
sealed interface Item
data class TimerItem(val timerId: String) : Item
data class SerieItem(val sequenceId: String, val times: Int) : Item

/** A single timer repeated [times] in a row (a serie of one timer). */
data class TimerSerieItem(val timerId: String, val times: Int) : Item

data class WorkoutSequence(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val items: List<Item> = emptyList(),
)

/** A sequence scheduled on a weekday, with an optional label ("Morning", "10AM", ...). */
data class WeekEntry(val sequenceId: String, val label: String = "")

data class AppData(
    val timers: List<TimerDef>,
    val sequences: List<WorkoutSequence>,
    /** Weekly plan: index 0 = Monday ... 6 = Sunday, each a list of sequence ids. */
    val week: List<List<WeekEntry>> = List(7) { emptyList() },
)

val DayNames = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
val DayKeys = DayNames.map { it.lowercase() }

/** One concrete step of a running workout, after expanding all series. */
data class Step(val name: String, val color: Long, val seconds: Int, val context: String)

fun AppData.timer(id: String) = timers.firstOrNull { it.id == id }
fun AppData.sequence(id: String) = sequences.firstOrNull { it.id == id }

/** Upper bound on the steps of one run: nested series (99 x 99 x ...) could otherwise explode. */
const val MAX_STEPS = 5000

/** "12 steps", or "5000+ steps" when the expansion was cut at [MAX_STEPS]. */
fun stepCountText(n: Int, capped: Boolean) = if (capped) "$n+ steps" else "$n steps"

/** Result of [flattenCapped]: [capped] is true only if steps were really dropped. */
class Flattened(val steps: List<Step>, val capped: Boolean)

/** Expand a sequence into the flat ordered list of steps (series unrolled), at most [MAX_STEPS]. */
fun AppData.flatten(seqId: String): List<Step> = flattenCapped(seqId).steps

fun AppData.flattenCapped(seqId: String): Flattened {
    val out = mutableListOf<Step>()
    var capped = false
    fun add(step: Step) {
        if (out.size >= MAX_STEPS) capped = true else out += step
    }
    fun walk(id: String, ctx: List<String>, stack: Set<String>) {
        if (id in stack || capped) return // cycle guard + size cap
        val seq = sequence(id) ?: return
        for (item in seq.items) {
            if (capped) return
            when (item) {
                is TimerItem -> timer(item.timerId)?.let {
                    add(Step(it.name, it.color, it.seconds, ctx.joinToString(" · ")))
                }
                is TimerSerieItem -> timer(item.timerId)?.let {
                    for (r in 1..item.times) {
                        if (capped) return
                        add(Step(it.name, it.color, it.seconds, (ctx + "${it.name} $r/${item.times}").joinToString(" · ")))
                    }
                }
                is SerieItem -> {
                    val sub = sequence(item.sequenceId) ?: continue
                    for (r in 1..item.times) {
                        if (capped) return
                        walk(sub.id, ctx + "${sub.name} $r/${item.times}", stack + id)
                    }
                }
            }
        }
    }
    walk(seqId, emptyList(), emptySet())
    return Flattened(out, capped)
}

/** True if sequence [parent] contains [target] anywhere in its series tree. */
fun AppData.dependsOn(parent: String, target: String, seen: MutableSet<String> = mutableSetOf()): Boolean {
    if (!seen.add(parent)) return false
    val seq = sequence(parent) ?: return false
    return seq.items.any {
        it is SerieItem && (it.sequenceId == target || dependsOn(it.sequenceId, target, seen))
    }
}

/** Sequences that can be added as a serie inside [seqId] without creating a loop. */
fun AppData.eligibleSeries(seqId: String): List<WorkoutSequence> =
    sequences.filter { it.id != seqId && !dependsOn(it.id, seqId) }

fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (to !in indices || from !in indices) return this
    val m = toMutableList()
    m.add(to, m.removeAt(from))
    return m
}

fun fmt(totalSeconds: Int): String = "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)

fun onColor(argb: Long): Color = if (Color(argb).luminance() > 0.5f) Color.Black else Color.White

val Palette: List<Long> = listOf(
    0xFFE53935, 0xFFD81B60, 0xFF8E24AA, 0xFF5E35B1,
    0xFF3949AB, 0xFF1E88E5, 0xFF00ACC1, 0xFF00897B,
    0xFF43A047, 0xFFFDD835, 0xFFFB8C00, 0xFF6D4C41,
)
