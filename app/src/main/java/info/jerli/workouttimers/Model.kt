package info.jerli.workouttimers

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

/** Safety valve on loop iterations of one expansion, so series that add no steps cannot spin for long. */
const val MAX_WORK = 200_000

/** Deepest nesting of series followed when expanding; deeper is cut and reported as capped. */
const val MAX_DEPTH = 100

private class Frame(val seq: WorkoutSequence, val ctx: List<String>) {
    var item = 0
    var rep = 1
}

/** Iterative (explicit stack), so deeply nested sequences cannot overflow the call stack. */
fun AppData.flattenCapped(seqId: String): Flattened {
    val out = mutableListOf<Step>()
    var capped = false
    fun add(step: Step) {
        if (out.size >= MAX_STEPS) capped = true else out += step
    }
    val stack = ArrayDeque<Frame>()
    val onPath = HashSet<String>() // ids currently being expanded: cycle guard
    fun push(seq: WorkoutSequence, ctx: List<String>) {
        if (seq.id in onPath) return
        if (stack.size >= MAX_DEPTH) { capped = true; return }
        onPath += seq.id
        stack.addLast(Frame(seq, ctx))
    }
    sequence(seqId)?.let { push(it, emptyList()) }
    var work = 0 // loop iterations, also those that add nothing (empty or cyclic series)
    while (stack.isNotEmpty() && !capped) {
        if (++work > MAX_WORK) { capped = true; break }
        val f = stack.last()
        if (f.item >= f.seq.items.size) {
            stack.removeLast()
            onPath -= f.seq.id
            continue
        }
        when (val item = f.seq.items[f.item]) {
            is TimerItem -> {
                timer(item.timerId)?.let { add(Step(it.name, it.color, it.seconds, f.ctx.joinToString(" · "))) }
                f.item++
            }
            is TimerSerieItem -> {
                val t = timer(item.timerId)
                if (t == null || f.rep > item.times) {
                    f.item++; f.rep = 1
                } else {
                    add(Step(t.name, t.color, t.seconds, (f.ctx + "${t.name} ${f.rep}/${item.times}").joinToString(" · ")))
                    f.rep++
                }
            }
            is SerieItem -> {
                val sub = sequence(item.sequenceId)
                if (sub == null || sub.id in onPath || f.rep > item.times) { // missing, cyclic, or done
                    f.item++; f.rep = 1
                } else {
                    val r = f.rep++
                    push(sub, f.ctx + "${sub.name} $r/${item.times}")
                }
            }
        }
    }
    return Flattened(out, capped)
}

/** True if sequence [parent] contains [target] anywhere in its series tree (iterative, any depth). */
fun AppData.dependsOn(parent: String, target: String): Boolean {
    val seen = HashSet<String>()
    val todo = ArrayDeque<String>()
    todo.addLast(parent)
    while (todo.isNotEmpty()) {
        val id = todo.removeLast()
        if (!seen.add(id)) continue
        for (item in sequence(id)?.items.orEmpty()) {
            if (item !is SerieItem) continue
            if (item.sequenceId == target) return true
            todo.addLast(item.sequenceId)
        }
    }
    return false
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

/** Longest timer: 99:59. Same limit in the editor and for YAML import. */
const val MAX_TIMER_SECONDS = 99 * 60 + 59

/** Keeps a stored or imported duration in the editable range 1..[MAX_TIMER_SECONDS]. */
fun clampTimerSeconds(s: Int): Int = s.coerceIn(1, MAX_TIMER_SECONDS)

fun fmt(totalSeconds: Int): String = "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)

fun onColor(argb: Long): Color = if (Color(argb).luminance() > 0.5f) Color.Black else Color.White

val Palette: List<Long> = listOf(
    0xFFE53935, 0xFFD81B60, 0xFF8E24AA, 0xFF5E35B1,
    0xFF3949AB, 0xFF1E88E5, 0xFF00ACC1, 0xFF00897B,
    0xFF43A047, 0xFFFDD835, 0xFFFB8C00, 0xFF6D4C41,
)
