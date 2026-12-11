package info.jerli.workouttimers

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import java.util.UUID

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    var data by mutableStateOf(store.load())
        private set

    /** The saved file was unreadable and sample data was loaded; the old file is kept as data.json.bad. */
    val recovered: Boolean get() = store.recovered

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
