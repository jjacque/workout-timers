package info.jerli.workouttimers

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen
    data class EditSeq(val draft: WorkoutSequence) : Screen
    data class EditTimer(val draft: TimerDef) : Screen
    data object Run : Screen
    data object Program : Screen
}

class MainActivity : ComponentActivity() {
    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                App()
            }
        }
    }
}

@Composable
fun App(vm: AppViewModel = viewModel()) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        if (RunMarker.consumeInterrupted(context)) {
            // Notification so it stays visible; toast if notifications are off.
            if (!WorkoutService.notifyInterrupted(context)) {
                Toast.makeText(context, "The previous workout was interrupted: the system closed the app.", Toast.LENGTH_LONG).show()
            }
        }
    }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { History.load(context) } } // file read off the main thread
    // Reopening the app (e.g. from the notification) while a run is active returns to it.
    var screen by remember { mutableStateOf<Screen>(if (RunState.active) Screen.Run else Screen.Home) }
    fun run(seq: WorkoutSequence, steps: List<Step>) {
        if (steps.isEmpty()) return
        if (WorkoutService.start(context, steps, seq.id, seq.name)) screen = Screen.Run
        else Toast.makeText(context, "Could not start the workout", Toast.LENGTH_LONG).show()
    }
    when (val s = screen) {
        Screen.Home -> HomeScreen(
            vm,
            onEditTimer = { screen = Screen.EditTimer(it) },
            onEditSeq = { screen = Screen.EditSeq(it) },
            onRun = ::run,
            onOpenProgram = { screen = Screen.Program },
        )
        is Screen.EditTimer -> TimerEditor(vm, s.draft, onClose = { screen = Screen.Home })
        is Screen.EditSeq -> SequenceEditor(vm, s.draft, onClose = { screen = Screen.Home }, onRun = ::run)
        Screen.Run -> RunScreen(onExit = { screen = Screen.Home })
        Screen.Program -> {
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) vm.importProgram(uri)
            }
            LaunchedEffect(vm.hasProgram) { if (!vm.hasProgram) screen = Screen.Home }
            if (vm.hasProgram) androidx.compose.runtime.key(vm.programVersion) { ProgramScreen(
                onClose = { screen = Screen.Home },
                onReplace = { picker.launch(arrayOf("application/pdf")) },
                onRemove = { vm.removeProgram() },
            ) }
        }
    }
}
