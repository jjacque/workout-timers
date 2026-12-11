package info.jerli.workouttimers

import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: AppViewModel,
    onEditTimer: (TimerDef) -> Unit,
    onEditSeq: (WorkoutSequence) -> Unit,
    onRun: (WorkoutSequence, List<Step>) -> Unit,
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) } // 0 = Sequences, 1 = Timers
    var pendingDelete by remember { mutableStateOf<Any?>(null) }
    var pendingImport by remember { mutableStateOf<AppData?>(null) }
    var topMenu by remember { mutableStateOf(false) }
    var addToDay by remember { mutableStateOf<Int?>(null) }
    var newLabel by remember { mutableStateOf("") }
    var editEntry by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var editLabel by remember { mutableStateOf("") }
    var todayDate by remember { mutableStateOf(LocalDate.now()) }
    val today = todayDate.dayOfWeek.value - 1
    // Keep "today" right if the app stays open across midnight.
    LaunchedEffect(todayDate) {
        val next = todayDate.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        delay((next - System.currentTimeMillis()).coerceAtLeast(1000L) + 500L)
        todayDate = LocalDate.now()
    }
    val data = vm.data
    val history = History.entries
    val doneDays = remember(history) { history.days() }
    var showHistory by remember { mutableStateOf(false) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

    // A background write failed (disk full, read-only...): say so instead of pretending it was saved.
    val saveErrors = DiskWriter.errors.toMap()
    LaunchedEffect(saveErrors) {
        if (saveErrors.isNotEmpty()) {
            toast("Could not save " + saveErrors.entries.joinToString { "${it.key} (${it.value})" } + ". Changes may be lost when the app closes.")
            saveErrors.forEach { (k, v) -> DiskWriter.errors.remove(k, v) }
        }
    }

    // File I/O runs off the main thread: a slow or cloud-backed provider must not freeze the UI.
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (vm.recovered) toast("Saved data was unreadable: sample data loaded. The old file is kept as data.json.bad.")
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/yaml")
    ) { uri ->
        if (uri != null) {
            val bytes = Yaml.export(vm.data).toByteArray()
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        // "wt" truncates: with plain "w" some providers keep the tail of a longer old file.
                        context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                    }
                    toast("Exported")
                }.onFailure { toast("Export failed: ${it.message}") }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                pendingImport = withContext(Dispatchers.IO) {
                    val buf = ByteArray(MAX_IMPORT_BYTES + 1)
                    var n = 0
                    context.contentResolver.openInputStream(uri)!!.use { input ->
                        while (n < buf.size) {
                            val r = input.read(buf, n, buf.size - n)
                            if (r < 0) break
                            n += r
                        }
                    }
                    if (n > MAX_IMPORT_BYTES) throw IllegalArgumentException("File too large (max 5 MB)")
                    Yaml.parseExport(String(buf, 0, n, Charsets.UTF_8))
                }
            }.onFailure { toast("Import failed: ${it.message}") }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Simple Workout Timers Manager") },
                actions = {
                    Box {
                        IconButton(onClick = { topMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                        }
                        DropdownMenu(expanded = topMenu, onDismissRequest = { topMenu = false }) {
                            DropdownMenuItem(text = { Text("History") }, onClick = {
                                topMenu = false
                                showHistory = true
                            })
                            DropdownMenuItem(text = { Text("Export to file (YAML)") }, onClick = {
                                topMenu = false
                                exportLauncher.launch("workout-timers.yaml")
                            })
                            DropdownMenuItem(text = { Text("Import from file") }, onClick = {
                                topMenu = false
                                importLauncher.launch(arrayOf("*/*"))
                            })
                            DropdownMenuItem(text = { Text("Share") }, onClick = {
                                topMenu = false
                                runCatching {
                                    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
                                    val file = File(dir, "workout-timers.yaml")
                                    file.writeText(Yaml.export(vm.data))
                                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/yaml"
                                        putExtra(Intent.EXTRA_SUBJECT, "Simple Workout Timers Manager")
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(send, "Share workouts"))
                                }.onFailure { toast("Share failed: ${it.message}") }
                            })
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (tab != 2) FloatingActionButton(onClick = {
                if (tab == 1) onEditTimer(TimerDef(name = "", color = Palette[5], seconds = 30))
                else onEditSeq(WorkoutSequence(name = "Sequence ${data.sequences.size + 1}"))
            }) { Icon(Icons.Default.Add, contentDescription = "Add") }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Sequences") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Timers") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Week") })
            }
            LazyColumn(
                Modifier.padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (tab == 1) {
                    items(data.timers, key = { it.id }) { t ->
                        Card(
                            Modifier.fillMaxWidth().clickable { onEditTimer(t) },
                            colors = CardDefaults.cardColors(containerColor = Color(t.color), contentColor = onColor(t.color)),
                        ) {
                            Row(
                                Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp).fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(t.name, fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                Text(fmt(t.seconds), fontSize = 18.sp)
                                ItemMenu(
                                    onEdit = { onEditTimer(t) },
                                    onDuplicate = { vm.duplicateTimer(t.id) },
                                    onDelete = { pendingDelete = t },
                                )
                            }
                        }
                    }
                } else if (tab == 2) {
                    item {
                        val monday = weekStart(todayDate)
                        val thisWeek = history.countInWeek(monday)
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                                Stat("${currentStreak(doneDays, todayDate)}", "streak")
                                Stat("${bestStreak(doneDays)}", "best")
                                Stat("$thisWeek", "this week")
                                Stat("${history.size}", "total")
                            }
                        }
                    }
                    items(7) { day ->
                        val entries = data.week.getOrElse(day) { emptyList() }
                        val dayRes = remember(data, day) { entries.map { data.flattenCapped(it.sequenceId) } }
                        val dayFlat = dayRes.flatMap { it.steps }
                        val dayCapped = dayRes.any { it.capped }
                        val isToday = day == today
                        Card(
                            Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isToday) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                            ),
                        ) {
                            Column(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp, end = 4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            DayNames[day] + if (isToday) "  ·  today" else "",
                                            fontSize = 18.sp, fontWeight = FontWeight.Medium,
                                        )
                                        if (entries.isNotEmpty()) Text(
                                            "${stepCountText(dayFlat.size, dayCapped)} · ${fmt(dayFlat.sumOf { it.seconds })}",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    IconButton(onClick = { addToDay = day; newLabel = "" }) {
                                        Icon(Icons.Default.Add, contentDescription = "Add sequence")
                                    }
                                }
                                entries.forEachIndexed { idx, entry ->
                                    val s = data.sequence(entry.sequenceId)
                                    val steps = remember(data, entry.sequenceId) { data.flatten(entry.sequenceId) }
                                    val dayDate = weekStart(todayDate).plusDays(day.toLong())
                                    val done = history.any { it.sequenceId == entry.sequenceId && it.date() == dayDate }
                                    Row(
                                        Modifier.fillMaxWidth().clickable {
                                            editEntry = day to idx
                                            editLabel = entry.label
                                        },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            buildAnnotatedString {
                                                if (entry.label.isNotBlank()) {
                                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(entry.label) }
                                                    append("  ·  ")
                                                }
                                                append(s?.name ?: "(deleted)")
                                                if (done) append("  ✓")
                                            },
                                            fontSize = 16.sp, modifier = Modifier.weight(1f),
                                        )
                                        Text(fmt(steps.sumOf { it.seconds }), style = MaterialTheme.typography.bodySmall)
                                        IconButton(onClick = { if (s != null) onRun(s, steps) }, enabled = s != null && steps.isNotEmpty()) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Start")
                                        }
                                        IconButton(onClick = { vm.removeFromDay(day, idx) }) {
                                            Icon(Icons.Default.Close, contentDescription = "Remove from day")
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(data.sequences, key = { it.id }) { s ->
                        val res = remember(data, s.id) { data.flattenCapped(s.id) }
                        val steps = res.steps
                        Card(Modifier.fillMaxWidth().clickable { onEditSeq(s) }) {
                            Row(
                                Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp).fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.name, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        "${stepCountText(steps.size, res.capped)} · ${fmt(steps.sumOf { it.seconds })}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                IconButton(onClick = { onRun(s, steps) }, enabled = steps.isNotEmpty()) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Start")
                                }
                                ItemMenu(
                                    onEdit = { onEditSeq(s) },
                                    onDuplicate = { vm.duplicateSequence(s.id) },
                                    onDelete = { pendingDelete = s },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    addToDay?.let { day ->
        AlertDialog(
            onDismissRequest = { addToDay = null },
            title = { Text("Add to ${DayNames[day]}") },
            text = {
                Column {
                    OutlinedTextField(
                        value = newLabel, onValueChange = { newLabel = it },
                        label = { Text("Label (optional)") },
                        placeholder = { Text("Morning, 10AM, Evening…") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Pick a sequence:", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (data.sequences.isEmpty()) Text("No sequences yet. Create one on the Sequences tab.")
                        data.sequences.forEach { s ->
                            Text(
                                s.name, fontSize = 16.sp,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable { vm.addToDay(day, s.id, newLabel.trim()); addToDay = null }
                                    .padding(vertical = 12.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { addToDay = null }) { Text("Cancel") } },
        )
    }

    editEntry?.let { (day, idx) ->
        val entry = data.week.getOrNull(day)?.getOrNull(idx)
        val seq = entry?.let { data.sequence(it.sequenceId) }
        if (entry != null) AlertDialog(
            onDismissRequest = { editEntry = null },
            title = { Text("${DayNames[day]} · ${seq?.name ?: "(deleted)"}") },
            text = {
                OutlinedTextField(
                    value = editLabel, onValueChange = { editLabel = it },
                    label = { Text("Label") },
                    placeholder = { Text("Morning, 10AM, Evening…") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.setLabel(day, idx, editLabel.trim()); editEntry = null }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    if (seq != null) TextButton(onClick = { editEntry = null; onEditSeq(seq) }) { Text("Open sequence") }
                    TextButton(onClick = { editEntry = null }) { Text("Cancel") }
                }
            },
        )
    }

    if (showHistory) HistoryDialog(
        entries = history,
        onClear = { History.clear(context) },
        onDismiss = { showHistory = false },
    )

    pendingDelete?.let { target ->
        val (kind, name) = when (target) {
            is TimerDef -> "timer" to target.name
            is WorkoutSequence -> "sequence" to target.name
            else -> "" to ""
        }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete $kind \"$name\"?") },
            text = {
                Text(
                    if (target is TimerDef) "It is also removed from every sequence that uses it."
                    else "It is also removed from every serie that uses it."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    when (target) {
                        is TimerDef -> vm.deleteTimer(target.id)
                        is WorkoutSequence -> vm.deleteSequence(target.id)
                    }
                    pendingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
        )
    }

    pendingImport?.let { imp ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Import") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Found ${imp.timers.size} timers and ${imp.sequences.size} sequences.")
                    Button(
                        onClick = { vm.importData(imp, replace = false); pendingImport = null },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Add to existing") }
                    OutlinedButton(
                        onClick = { vm.importData(imp, replace = true); pendingImport = null },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Replace everything") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Cancel") } },
        )
    }
}

/** Small ⋮ drop-down: Edit, Duplicate, Delete. */
@Composable
private fun ItemMenu(onEdit: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Edit") }, onClick = { open = false; onEdit() })
            DropdownMenuItem(text = { Text("Duplicate") }, onClick = { open = false; onDuplicate() })
            DropdownMenuItem(text = { Text("Delete") }, onClick = { open = false; onDelete() })
        }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

/** Finished runs, newest first, with a confirmation before clearing. */
@Composable
private fun HistoryDialog(entries: List<HistoryEntry>, onClear: () -> Unit, onDismiss: () -> Unit) {
    var confirmClear by remember { mutableStateOf(false) }
    val fmtDate = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("History") },
        text = {
            if (entries.isEmpty()) Text("No finished runs yet.")
            else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries.asReversed()) { e ->
                    Column {
                        Text(e.name.ifBlank { "(unnamed)" }, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "${Instant.ofEpochMilli(e.finishedAtMs).atZone(ZoneId.systemDefault()).format(fmtDate)} · ${fmt(e.seconds)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            if (entries.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear") }
        },
    )
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear history?") },
        text = { Text("All recorded runs and streaks are removed. This cannot be undone.") },
        confirmButton = { TextButton(onClick = { onClear(); confirmClear = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
}

/** Largest YAML file accepted on import. */
private const val MAX_IMPORT_BYTES = 5 * 1024 * 1024
