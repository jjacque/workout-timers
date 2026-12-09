package com.example.workouttimers

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One finished run. [name] is a snapshot, so it survives the sequence being renamed or deleted. */
data class HistoryEntry(
    val sequenceId: String,
    val name: String,
    val finishedAtMs: Long,
    val seconds: Int,
)

fun HistoryEntry.date(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(finishedAtMs).atZone(zone).toLocalDate()

/** Days with at least one finished run. */
fun List<HistoryEntry>.days(zone: ZoneId = ZoneId.systemDefault()): Set<LocalDate> =
    mapTo(mutableSetOf()) { it.date(zone) }

/**
 * Consecutive days with a finished run, ending today. A streak that ended yesterday is still
 * alive (you can keep it going today), so it is counted until today is over.
 */
fun currentStreak(days: Set<LocalDate>, today: LocalDate): Int {
    var d = if (today in days) today else today.minusDays(1)
    var n = 0
    while (d in days) {
        n++
        d = d.minusDays(1)
    }
    return n
}

/** Longest run of consecutive days ever recorded. */
fun bestStreak(days: Set<LocalDate>): Int {
    var best = 0
    for (d in days) {
        if (d.minusDays(1) in days) continue // not the start of a streak
        var n = 0
        var x = d
        while (x in days) {
            n++
            x = x.plusDays(1)
        }
        best = maxOf(best, n)
    }
    return best
}

/** Monday of the week containing [date]. */
fun weekStart(date: LocalDate): LocalDate = date.with(DayOfWeek.MONDAY)

/** A run is logged only if at least half of its planned time was really played (not just skipped with Next). */
fun countsAsCompleted(plannedSeconds: Int, elapsedMs: Long): Boolean =
    plannedSeconds > 0 && elapsedMs * 2 >= plannedSeconds * 1000L

/** Runs finished from [weekStart] (a Monday) through the following Sunday; later or earlier dates are ignored. */
fun List<HistoryEntry>.countInWeek(weekStart: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Int =
    count { it.date(zone) in weekStart..weekStart.plusDays(6) }

/** Device-local run log, kept in its own file so it is not touched by import/export or "replace everything". */
object History {
    private const val MAX = 1000
    private const val FILE = "history.json"

    var entries by mutableStateOf<List<HistoryEntry>>(emptyList())
        private set
    private var loaded = false

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        entries = runCatching {
            val f = File(context.filesDir, FILE)
            if (!f.exists()) emptyList() else parse(f.readText())
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(context: Context, e: HistoryEntry) {
        load(context)
        entries = (entries + e).takeLast(MAX)
        save(context)
    }

    @Synchronized
    fun clear(context: Context) {
        load(context)
        entries = emptyList()
        save(context)
    }

    /** Best effort: a full disk must not break a run. The in-memory list is still updated. */
    private fun save(context: Context) {
        val dir = context.filesDir
        val json = toJson(entries)
        DiskWriter.run {
            val tmp = File(dir, "$FILE.tmp")
            tmp.writeText(json)
            tmp.renameTo(File(dir, FILE))
        }
    }

    internal fun toJson(list: List<HistoryEntry>): String = JSONArray().apply {
        list.forEach {
            put(
                JSONObject().put("seq", it.sequenceId).put("name", it.name)
                    .put("at", it.finishedAtMs).put("seconds", it.seconds)
            )
        }
    }.toString()

    internal fun parse(text: String): List<HistoryEntry> = JSONArray(text).let { a ->
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            HistoryEntry(o.optString("seq"), o.optString("name"), o.getLong("at"), o.optInt("seconds"))
        }
    }
}
