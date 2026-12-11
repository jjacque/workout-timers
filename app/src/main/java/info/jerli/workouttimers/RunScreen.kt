package info.jerli.workouttimers

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pure view over [RunState]; all ticking, sound and notification live in [WorkoutService]. */
@Composable
fun RunScreen(onExit: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val s = RunState

    if (s.startFailed) {
        LaunchedEffect(Unit) {
            Toast.makeText(context, "Could not start the workout", Toast.LENGTH_LONG).show()
            s.startFailed = false
            onExit()
        }
        return
    }

    if (s.steps.isEmpty()) {
        LaunchedEffect(Unit) { onExit() }
        return
    }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    fun exit() {
        WorkoutService.stop(context)
        onExit()
    }
    BackHandler { exit() }

    val steps = s.steps
    val step = steps[s.index.coerceIn(0, steps.lastIndex)]
    val finished = s.finished
    val bg = if (finished) Color(0xFF263238) else Color(step.color)
    val fg = if (finished) Color.White else onColor(step.color)
    val buttonColors = ButtonDefaults.buttonColors(containerColor = fg.copy(alpha = 0.18f), contentColor = fg)

    Column(
        Modifier.fillMaxSize().background(bg).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (finished) "Finished" else "Step ${s.index + 1} / ${steps.size}",
                color = fg, fontSize = 18.sp,
            )
            if (!finished && step.context.isNotEmpty()) {
                Text(step.context, color = fg.copy(alpha = 0.8f), fontSize = 16.sp, textAlign = TextAlign.Center)
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (finished) {
                Text("Done!", color = fg, fontSize = 56.sp, fontWeight = FontWeight.Bold)
            } else {
                Text(
                    step.name, color = fg, fontSize = 40.sp, lineHeight = 46.sp,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                )
                Text(fmt(((s.remainingMs + 999) / 1000).toInt()), color = fg, fontSize = 96.sp, fontWeight = FontWeight.Light)
                steps.getOrNull(s.index + 1)?.let {
                    Text(
                        "Next: ${it.name} (${fmt(it.seconds)})", color = fg.copy(alpha = 0.8f),
                        fontSize = 16.sp, textAlign = TextAlign.Center,
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (finished) {
                Button(
                    onClick = {
                        if (!WorkoutService.start(context, steps)) {
                            Toast.makeText(context, "Could not restart the workout", Toast.LENGTH_LONG).show()
                        }
                    },
                    colors = buttonColors, modifier = Modifier.weight(1f),
                ) { Text("Restart", fontSize = 18.sp) }
                Button(onClick = ::exit, colors = buttonColors, modifier = Modifier.weight(1f)) {
                    Text("Close", fontSize = 18.sp)
                }
            } else {
                Button(
                    onClick = { WorkoutService.send(context, WorkoutService.ACTION_PREV) },
                    colors = buttonColors, modifier = Modifier.weight(1f).semantics { contentDescription = "Previous step" },
                ) { Text("⏮\uFE0E", fontSize = 22.sp) }
                Button(
                    onClick = { WorkoutService.send(context, WorkoutService.ACTION_PAUSE) },
                    colors = buttonColors,
                    modifier = Modifier.weight(1f).semantics { contentDescription = if (s.paused) "Resume" else "Pause" },
                ) {
                    if (s.paused) Text("▶\uFE0E", fontSize = 22.sp) else PauseIcon()
                }
                Button(
                    onClick = { WorkoutService.send(context, WorkoutService.ACTION_NEXT) },
                    colors = buttonColors, modifier = Modifier.weight(1f).semantics { contentDescription = "Next step" },
                ) { Text("⏭\uFE0E", fontSize = 22.sp) }
                Button(
                    onClick = ::exit, colors = buttonColors,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Stop and close" },
                ) {
                    Text("✕", fontSize = 22.sp)
                }
            }
        }
    }
}

/** Two bars drawn in the content colour; the ⏸ glyph renders as a coloured emoji on some devices. */
@Composable
private fun PauseIcon() {
    val c = LocalContentColor.current
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(2) { Box(Modifier.width(5.dp).height(18.dp).background(c)) }
    }
}
