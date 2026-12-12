package info.jerli.workouttimers

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import android.net.Uri
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    var data by mutableStateOf(store.load())
        private set

    /** The saved file was unreadable and sample data was loaded; the old file is kept as data.json.bad. */
    val recovered: Boolean get() = store.recovered
    val backupFailed: Boolean get() = store.backupFailed

    /** Parsed file waiting for the user to choose "add" or "replace". */
    var pendingImport by mutableStateOf<AppData?>(null)

    /** One-shot message for the UI (shown as a toast, then cleared). */
    var message by mutableStateOf<String?>(null)

    /** Whether a program PDF is stored (see [ProgramPdf]). Not part of the YAML export. */
    var hasProgram by mutableStateOf(ProgramPdf.file(app).exists())
        private set

    /** Bumped whenever the stored PDF changes, so an open reader reloads it. */
    var programVersion by mutableStateOf(0)
        private set

    /** Adding/replacing the PDF runs one at a time, so two picks never touch the same temp file. */
    private val programLock = kotlinx.coroutines.sync.Mutex()

    fun importProgram(uri: Uri) {
        val target = ProgramPdf.file(getApplication())
        viewModelScope.launch {
            message = try {
                programLock.withLock {
                    withContext(Dispatchers.IO) {
                        val tmp = java.io.File.createTempFile("program", ".pdf.tmp", target.parentFile)
                        try {
                            var n = 0L
                            getApplication<Application>().contentResolver.openInputStream(uri)!!.use { input ->
                                tmp.outputStream().use { out ->
                                    val buf = ByteArray(64 * 1024)
                                    while (true) {
                                        val r = input.read(buf)
                                        if (r < 0) break
                                        n += r
                                        if (n > ProgramPdf.MAX_BYTES) throw IllegalArgumentException("File too large (max 30 MB)")
                                        out.write(buf, 0, r)
                                    }
                                }
                            }
                            if (!ProgramPdf.isValid(tmp)) throw IllegalArgumentException("not a readable PDF")
                            if (!tmp.renameTo(target)) throw java.io.IOException("could not store the file")
                        } finally {
                            tmp.delete() // no-op after a successful rename
                        }
                    }
                    // Still under the lock: the last file operation also decides what the UI shows.
                    hasProgram = true
                    programVersion++
                }
                "Guide PDF saved"
            } catch (e: Exception) {
                "Could not add the PDF: ${e.message}"
            }
        }
    }

    fun removeProgram() {
        val f = ProgramPdf.file(getApplication())
        // Same lock as imports, so the last operation decides the stored state; file I/O off the main thread.
        viewModelScope.launch {
            programLock.withLock {
                val gone = withContext(Dispatchers.IO) { f.delete() || !f.exists() }
                // Only forget the PDF once it is really gone; otherwise it would silently come back on next launch.
                if (gone) hasProgram = false else message = "Could not remove the guide PDF"
            }
        }
    }

    fun exportTo(uri: Uri) {
        val snapshot = data // immutable; serialized off the main thread
        viewModelScope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    val bytes = Yaml.export(snapshot).toByteArray()
                    // "wt" truncates: with plain "w" some providers keep the tail of a longer old file.
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                }
                "Exported"
            } catch (e: Exception) {
                "Export failed: ${e.message}"
            }
        }
    }

    fun importFrom(uri: Uri) {
        viewModelScope.launch {
            try {
                pendingImport = withContext(Dispatchers.IO) {
                    val buf = ByteArray(MAX_IMPORT_BYTES + 1)
                    var n = 0
                    getApplication<Application>().contentResolver.openInputStream(uri)!!.use { input ->
                        while (n < buf.size) {
                            val r = input.read(buf, n, buf.size - n)
                            if (r < 0) break
                            n += r
                        }
                    }
                    if (n > MAX_IMPORT_BYTES) throw IllegalArgumentException("File too large (max 5 MB)")
                    Yaml.parseExport(String(buf, 0, n, Charsets.UTF_8))
                }
            } catch (e: Exception) {
                message = "Import failed: ${e.message}"
            }
        }
    }

    private fun update(f: (AppData) -> AppData) {
        data = f(data)
        store.save(data)
    }

    /** Insert or replace. */
    fun saveTimer(t: TimerDef) = update { d ->
        val exists = d.timers.any { it.id == t.id }
        d.copy(timers = if (exists) d.timers.map { if (it.id == t.id) t else it } else d.timers + t)
    }

    fun deleteTimer(id: String) = update { d ->
        d.copy(
            timers = d.timers.filterNot { it.id == id },
            sequences = d.sequences.map { s ->
                s.copy(items = s.items.filterNot {
                    (it is TimerItem && it.timerId == id) || (it is TimerSerieItem && it.timerId == id)
                })
            },
        )
    }

    fun duplicateTimer(id: String) = update { d ->
        val t = d.timer(id) ?: return@update d
        val i = d.timers.indexOf(t)
        val copy = t.copy(id = UUID.randomUUID().toString(), name = "${t.name} (copy)")
        d.copy(timers = d.timers.toMutableList().also { it.add(i + 1, copy) })
    }

    /** Insert or replace. */
    fun saveSequence(s: WorkoutSequence) = update { d ->
        val exists = d.sequences.any { it.id == s.id }
        d.copy(sequences = if (exists) d.sequences.map { if (it.id == s.id) s else it } else d.sequences + s)
    }

    fun deleteSequence(id: String) = update { d ->
        d.copy(
            sequences = d.sequences.filterNot { it.id == id }.map { s ->
                s.copy(items = s.items.filterNot { it is SerieItem && it.sequenceId == id })
            },
            week = d.week.map { day -> day.filterNot { it.sequenceId == id } },
        )
    }

    fun duplicateSequence(id: String) = update { d ->
        val s = d.sequence(id) ?: return@update d
        val i = d.sequences.indexOf(s)
        val copy = s.copy(id = UUID.randomUUID().toString(), name = "${s.name} (copy)")
        d.copy(sequences = d.sequences.toMutableList().also { it.add(i + 1, copy) })
    }

    fun importData(imported: AppData, replace: Boolean) = update { d ->
        if (replace) imported else AppData(
            d.timers + imported.timers,
            d.sequences + imported.sequences,
            d.week.zip(imported.week) { a, b -> a + b },
        )
    }

    fun addToDay(day: Int, seqId: String, label: String) = update { d ->
        d.copy(week = d.week.mapIndexed { i, es -> if (i == day) es + WeekEntry(seqId, label) else es })
    }

    fun setLabel(day: Int, index: Int, label: String) = update { d ->
        d.copy(week = d.week.mapIndexed { i, es ->
            if (i == day) es.mapIndexed { j, e -> if (j == index) e.copy(label = label) else e } else es
        })
    }

    fun removeFromDay(day: Int, index: Int) = update { d ->
        d.copy(week = d.week.mapIndexed { i, ids ->
            if (i == day) ids.filterIndexed { j, _ -> j != index } else ids
        })
    }
}

/** Largest YAML file accepted on import. */
private const val MAX_IMPORT_BYTES = 5 * 1024 * 1024
