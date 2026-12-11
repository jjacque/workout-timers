package info.jerli.workouttimers

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors

/** Persists [AppData] as JSON in the app's private files dir. */
class Store(context: Context) {
    private val file = File(context.filesDir, "data.json")

    /** True when the saved file could not be read and sample data was loaded instead (a copy is in data.json.bad). */
    var recovered = false
        private set

    /** True when [recovered] and the unreadable file could not be copied aside: saves are then skipped. */
    var backupFailed = false
        private set

    fun load(): AppData = try {
        if (file.exists()) parse(file.readText()) else seed()
    } catch (e: Exception) {
        // Unreadable file: keep it aside, otherwise the next save would overwrite it with seed data.
        // A stale, unwritable data.json.bad falls back to a timestamped name; if even that fails, saving
        // is disabled for this session so the only copy of the user's data is never overwritten.
        val kept = runCatching { file.copyTo(File(file.parentFile, "data.json.bad"), overwrite = true) }.isSuccess ||
            runCatching { file.copyTo(File(file.parentFile, "data.json.bad.${System.currentTimeMillis()}")) }.isSuccess
        backupFailed = !kept
        recovered = true
        seed()
    }

    /** Serialized here, written on a background thread (in order), so edits never block the UI. */
    fun save(data: AppData) {
        if (backupFailed) return
        val json = toJson(data)
        DiskWriter.write(file, json)
    }

    private fun seed(): AppData {
        val warm = TimerDef(name = "Warm-up", color = Palette[5], seconds = 60)
        val work = TimerDef(name = "Work", color = Palette[0], seconds = 40)
        val rest = TimerDef(name = "Rest", color = Palette[8], seconds = 20)
        val round = WorkoutSequence(name = "Round", items = listOf(TimerItem(work.id), TimerItem(rest.id)))
        val workout = WorkoutSequence(
            name = "Workout",
            items = listOf(TimerItem(warm.id), SerieItem(round.id, 3)),
        )
        return AppData(listOf(warm, work, rest), listOf(round, workout))
    }

    private fun toJson(d: AppData): String = JSONObject().apply {
        put("timers", JSONArray().apply {
            d.timers.forEach {
                put(JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("seconds", it.seconds))
            }
        })
        put("week", JSONArray().apply {
            d.week.forEach { day ->
                put(JSONArray().apply {
                    day.forEach { put(JSONObject().put("seq", it.sequenceId).put("label", it.label)) }
                })
            }
        })
        put("sequences", JSONArray().apply {
            d.sequences.forEach { s ->
                put(JSONObject().put("id", s.id).put("name", s.name).put("items", JSONArray().apply {
                    s.items.forEach { i ->
                        put(
                            when (i) {
                                is TimerItem -> JSONObject().put("type", "timer").put("timerId", i.timerId)
                                is TimerSerieItem -> JSONObject().put("type", "timerSerie")
                                    .put("timerId", i.timerId).put("times", i.times)
                                is SerieItem -> JSONObject().put("type", "serie")
                                    .put("sequenceId", i.sequenceId).put("times", i.times)
                            }
                        )
                    }
                }))
            }
        })
    }.toString()

    private fun parse(text: String): AppData {
        val root = JSONObject(text)
        val timers = root.getJSONArray("timers").let { a ->
            // One damaged entry is skipped instead of discarding the whole file.
            (0 until a.length()).mapNotNull {
                runCatching {
                    val o = a.getJSONObject(it)
                    TimerDef(o.getString("id"), o.getString("name"), o.getLong("color"), clampTimerSeconds(o.getInt("seconds")))
                }.getOrNull()
            }
        }
        val seqs = root.getJSONArray("sequences").let { a ->
            (0 until a.length()).mapNotNull {
                runCatching {
                    val o = a.getJSONObject(it)
                    val items = o.getJSONArray("items").let { ia ->
                        (0 until ia.length()).mapNotNull { j ->
                            runCatching {
                                val io = ia.getJSONObject(j)
                                when (io.getString("type")) {
                                    "timer" -> TimerItem(io.getString("timerId"))
                                    "timerSerie" -> TimerSerieItem(io.getString("timerId"), io.getInt("times").coerceIn(1, 99))
                                    "serie" -> SerieItem(io.getString("sequenceId"), io.getInt("times").coerceIn(1, 99))
                                    else -> error("unknown item type") // dropped by runCatching, not guessed as a series
                                }
                            }.getOrNull()
                        }
                    }
                    WorkoutSequence(o.getString("id"), o.getString("name"), items)
                }.getOrNull()
            }
        }
        val week = if (root.has("week")) {
            val a = root.getJSONArray("week")
            List(7) { i ->
                if (i < a.length()) a.getJSONArray(i).let { x ->
                    (0 until x.length()).map { j ->
                        // older files stored a bare id string
                        x.optJSONObject(j)?.let { WeekEntry(it.getString("seq"), it.optString("label", "")) }
                            ?: WeekEntry(x.getString(j))
                    }
                }
                else emptyList()
            }
        } else List(7) { emptyList() }
        return AppData(timers, seqs, week)
    }
}

/**
 * One background thread for small file writes: keeps them off the UI thread and in order.
 * A failed write is retried once, then logged and exposed in [error] so the UI can tell the user.
 * Every save writes a full snapshot, so the next successful save repairs a missed one.
 */
object DiskWriter {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "disk-writer").apply { isDaemon = false } }

    /** Failed writes by file name. A success clears only that file's entry; the UI shows and removes them. */
    val errors = mutableStateMapOf<String, String>()

    fun write(target: File, text: String) {
        executor.execute {
            try {
                try {
                    writeAtomically(target, text)
                } catch (e: Exception) {
                    writeAtomically(target, text) // one retry (e.g. transient I/O error)
                }
                errors.remove(target.name)
            } catch (e: Exception) {
                Log.e("DiskWriter", "Could not write ${target.name}", e)
                errors[target.name] = e.javaClass.simpleName // full details are in the log
            }
        }
    }

    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        // Sync to disk before the rename: otherwise a crash or power loss can leave an empty file.
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) throw IOException("rename of ${tmp.name} failed")
    }
}
