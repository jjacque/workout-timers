package com.example.workouttimers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val PICK_NONE = 0
private const val PICK_TIMER = 1
private const val PICK_SERIE = 2

/** Sequence editor working on a local draft: ✕ discards, ✓ saves. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SequenceEditor(
    vm: AppViewModel,
    initial: WorkoutSequence,
    onClose: () -> Unit,
    onRun: (WorkoutSequence, List<Step>) -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    var picker by remember { mutableIntStateOf(PICK_NONE) }
    val data = vm.data
    val isNew = data.sequence(initial.id) == null
    val preview = remember(data, draft) { data.copy(sequences = data.sequences.filter { it.id != draft.id } + draft) }
    val flat = remember(preview) { preview.flattenCapped(draft.id) }
    val steps = flat.steps

    BackHandler { onClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "New sequence" else "Edit sequence") },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Cancel") }
                },
                actions = {
                    IconButton(onClick = {
                        vm.saveSequence(draft.copy(name = draft.name.trim().ifBlank { "Sequence" }))
                        onClose()
                    }) { Icon(Icons.Default.Check, contentDescription = "Save") }
                },
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { picker = PICK_TIMER }, modifier = Modifier.weight(1f)) { Text("+ Timer") }
                OutlinedButton(onClick = { picker = PICK_SERIE }, modifier = Modifier.weight(1f)) { Text("+ Serie") }
                Button(onClick = { onRun(draft, steps) }, enabled = steps.isNotEmpty(), modifier = Modifier.weight(1f)) {
                    Text("Start")
                }
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = draft.name,
                        onValueChange = { draft = draft.copy(name = it) },
                        label = { Text("Name") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "${stepCountText(steps.size, flat.capped)} · ${fmt(steps.sumOf { it.seconds })}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            itemsIndexed(draft.items) { i, item ->
                ItemRow(
                    data = data, preview = preview, item = item,
                    canUp = i > 0, canDown = i < draft.items.lastIndex,
                    onUp = { draft = draft.copy(items = draft.items.moved(i, i - 1)) },
                    onDown = { draft = draft.copy(items = draft.items.moved(i, i + 1)) },
                    onDelete = { draft = draft.copy(items = draft.items.filterIndexed { j, _ -> j != i }) },
                    onTimes = { t ->
                        draft = draft.copy(items = draft.items.mapIndexed { j, x ->
                            if (j != i) x else when (x) {
                                is SerieItem -> x.copy(times = t.coerceIn(1, 99))
                                is TimerSerieItem -> x.copy(times = t.coerceIn(1, 99))
                                is TimerItem -> x
                            }
                        })
                    },
                )
            }
        }
    }

    when (picker) {
        PICK_TIMER -> PickDialog(
            title = "Add timer",
            empty = "No timers yet. Create some on the Timers tab.",
            options = data.timers.map { Triple(it.id, "${it.name}  (${fmt(it.seconds)})", it.color) },
            onPick = { draft = draft.copy(items = draft.items + TimerItem(it)); picker = PICK_NONE },
            onDismiss = { picker = PICK_NONE },
        )
        PICK_SERIE -> PickDialog(
            title = "Add serie (repeat a timer or a sequence)",
            empty = "Nothing to repeat yet.",
            options = data.timers.map { Triple("t:${it.id}", "${it.name}  (${fmt(it.seconds)})", it.color) } +
                data.eligibleSeries(draft.id).map { Triple("s:${it.id}", "Sequence: ${it.name}", null) },
            onPick = {
                val item = if (it.startsWith("t:")) TimerSerieItem(it.drop(2), 2) else SerieItem(it.drop(2), 2)
                draft = draft.copy(items = draft.items + item)
                picker = PICK_NONE
            },
            onDismiss = { picker = PICK_NONE },
        )
    }
}

@Composable
private fun ItemRow(
    data: AppData,
    preview: AppData,
    item: Item,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onDelete: () -> Unit,
    onTimes: (Int) -> Unit,
) {
    val timer = when (item) {
        is TimerItem -> data.timer(item.timerId)
        is TimerSerieItem -> data.timer(item.timerId)
        is SerieItem -> null
    }
    val colors = if (timer != null) {
        CardDefaults.cardColors(containerColor = Color(timer.color), contentColor = onColor(timer.color))
    } else {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    }
    Card(Modifier.fillMaxWidth(), colors = colors) {
        Row(
            Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                when (item) {
                    is TimerItem -> {
                        Text(timer?.name ?: "(deleted)", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        if (timer != null) Text(fmt(timer.seconds), style = MaterialTheme.typography.bodySmall)
                    }
                    is TimerSerieItem -> {
                        Text("Serie: ${timer?.name ?: "(deleted)"}  (${timer?.let { fmt(it.seconds) } ?: ""})", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        TimesStepper(item.times, onTimes)
                    }
                    is SerieItem -> {
                        val sub = preview.sequence(item.sequenceId)
                        Text("Serie: ${sub?.name ?: "(deleted)"}", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        TimesStepper(item.times, onTimes)
                    }
                }
            }
            IconButton(onClick = onUp, enabled = canUp) { Icon(Icons.Default.KeyboardArrowUp, "Move up") }
            IconButton(onClick = onDown, enabled = canDown) { Icon(Icons.Default.KeyboardArrowDown, "Move down") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Remove") }
        }
    }
}

@Composable
private fun TimesStepper(times: Int, onTimes: (Int) -> Unit) {
    val keep = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("×", fontSize = 16.sp)
        TextButton(onClick = { onTimes(times - 1) }, colors = keep) { Text("−", fontSize = 20.sp) }
        Text("$times", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        TextButton(onClick = { onTimes(times + 1) }, colors = keep) { Text("+", fontSize = 20.sp) }
    }
}

@Composable
private fun PickDialog(
    title: String,
    empty: String,
    options: List<Triple<String, String, Long?>>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (options.isEmpty()) Text(empty)
                options.forEach { (id, label, color) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(id) }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (color != null) {
                            Box(
                                Modifier
                                    .padding(end = 12.dp)
                                    .size(16.dp)
                                    .background(Color(color), CircleShape)
                            )
                        }
                        Text(label, fontSize = 16.sp)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
