package com.example.workouttimers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Full-screen timer editor: ✕ discards, ✓ saves. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimerEditor(vm: AppViewModel, initial: TimerDef, onClose: () -> Unit) {
    val isNew = vm.data.timer(initial.id) == null
    var name by remember { mutableStateOf(initial.name) }
    var color by remember { mutableStateOf(initial.color) }
    var min by remember { mutableStateOf((initial.seconds / 60).toString()) }
    var sec by remember { mutableStateOf((initial.seconds % 60).toString()) }
    val total = ((min.toIntOrNull() ?: 0) * 60 + (sec.toIntOrNull() ?: 0)).coerceAtMost(MAX_TIMER_SECONDS)
    val numeric = KeyboardOptions(keyboardType = KeyboardType.Number)

    BackHandler { onClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "New timer" else "Edit timer") },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Cancel") }
                },
                actions = {
                    IconButton(
                        enabled = total > 0,
                        onClick = {
                            vm.saveTimer(initial.copy(name = name.trim().ifBlank { "Timer" }, color = color, seconds = total))
                            onClose()
                        },
                    ) { Icon(Icons.Default.Check, contentDescription = "Save") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(Color(color)).padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(name.ifBlank { "Timer" }, color = onColor(color), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(fmt(total), color = onColor(color), fontSize = 32.sp)
                }
            }
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = min, onValueChange = { min = it.filter(Char::isDigit).take(2) },
                    label = { Text("Minutes") }, singleLine = true, keyboardOptions = numeric,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = sec, onValueChange = { sec = it.filter(Char::isDigit).take(2) },
                    label = { Text("Seconds") }, singleLine = true, keyboardOptions = numeric,
                    modifier = Modifier.weight(1f),
                )
            }
            Text("Color", style = MaterialTheme.typography.labelLarge)
            Palette.chunked(6).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { c ->
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .then(
                                    if (c == color) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    else Modifier
                                )
                                .clickable { color = c }
                        )
                    }
                }
            }
        }
    }
}
