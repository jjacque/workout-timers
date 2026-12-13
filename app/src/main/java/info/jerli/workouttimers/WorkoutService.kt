package info.jerli.workouttimers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Run state shared between [WorkoutService] (writer) and the UI (reader). Same process. */
object RunState {
    var steps by mutableStateOf<List<Step>>(emptyList())
    var index by mutableIntStateOf(0)
    var remainingMs by mutableLongStateOf(0L)
    var paused by mutableStateOf(false)
    var finished by mutableStateOf(false)
    var active by mutableStateOf(false)

    /** Set by the service when startForeground() failed after start() had already returned true. */
    var startFailed by mutableStateOf(false)
    var sequenceId = ""
    var sequenceName = ""

    /** Time actually played (not paused, not skipped), for the history log. */
    var elapsedMs = 0L

    fun begin(newSteps: List<Step>, id: String, name: String) {
        steps = newSteps
        sequenceId = id
        sequenceName = name
        elapsedMs = 0L
        paused = false
        finished = false
        startFailed = false
        active = true
        index = 0
        remainingMs = newSteps.firstOrNull()?.seconds?.times(1000L) ?: 0L
    }

    fun goTo(i: Int) {
        if (i > steps.lastIndex) {
            finished = true
            remainingMs = 0
            return
        }
        finished = false
        index = i.coerceAtLeast(0)
        remainingMs = steps[index].seconds * 1000L
    }
}

/**
 * Marker file present while a run is in progress. If the process is killed (e.g. by HyperOS) the
 * marker survives, so the next launch can tell the user the workout was interrupted.
 */
object RunMarker {
    private fun file(context: Context) = java.io.File(context.filesDir, "run.active")
    fun set(context: Context) { try { file(context).createNewFile() } catch (_: Exception) {} }
    fun clear(context: Context) { try { file(context).delete() } catch (_: Exception) {} }

    /** True (and clears the marker) if a previous run ended without finishing or being stopped. */
    fun consumeInterrupted(context: Context): Boolean {
        if (RunState.active) return false
        val f = file(context)
        return f.exists().also { if (it) try { f.delete() } catch (_: Exception) {} }
    }
}

/** Foreground service: keeps the workout ticking (and beeping) with screen off or app in background. */
class WorkoutService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var tone: ToneGenerator? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val a = intent?.action
        if ((a == ACTION_PAUSE || a == ACTION_NEXT || a == ACTION_PREV) && (!RunState.active || RunState.finished)) {
            // Stale intent (old notification, restarted process): nothing to control, don't leave an idle service.
            stopSelf()
            return START_NOT_STICKY
        }
        when (a) {
            ACTION_PAUSE -> RunState.paused = !RunState.paused
            ACTION_NEXT -> {
                val wasFinished = RunState.finished
                RunState.goTo(RunState.index + 1)
                if (!wasFinished && RunState.finished) {
                    // Next on the last step completes the run, same as the timer expiring.
                    job?.cancel()
                    finishRun()
                    return START_NOT_STICKY
                }
            }
            ACTION_PREV -> RunState.goTo(RunState.index - 1)
            ACTION_STOP -> {
                stopRun()
                return START_NOT_STICKY
            }
            else -> startRun()
        }
        if (RunState.active) notifyNow()
        return START_NOT_STICKY
    }

    private fun startRun() {
        createChannel()
        val n = buildNotification()
        // startForegroundService() requires startForeground() promptly, even if we stop right after.
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: RuntimeException) {
            // start() already returned true (it can only see the enqueue): tell the UI so it leaves the run screen.
            RunState.active = false
            RunState.startFailed = true
            stopSelf()
            return
        }
        if (RunState.steps.isEmpty()) {
            stopRun()
            return
        }
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "workouttimers:run").apply {
                acquire(6 * 60 * 60 * 1000L)
            }
        }
        // The constructor throws when audio resources are unavailable: run silently rather than crash.
        if (tone == null) tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 90) }.getOrNull()
        RunMarker.set(this)
        job?.cancel()
        job = scope.launch { loop() }
    }

    private suspend fun loop() {
        val s = RunState
        var last = SystemClock.elapsedRealtime()
        var lastBeep = -1
        var lastKey = ""
        while (scope.isActive) {
            delay(100)
            val now = SystemClock.elapsedRealtime()
            val dt = now - last
            last = now
            if (!s.paused && !s.finished) {
                // A late tick can overshoot the step: only count the time that was really left.
                s.elapsedMs += dt.coerceAtMost(s.remainingMs.coerceAtLeast(0L))
                s.remainingMs -= dt
                val sec = ((s.remainingMs + 999) / 1000).toInt()
                if (sec > 3) lastBeep = -1
                if (sec in 1..3 && sec != lastBeep) {
                    lastBeep = sec
                    tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 100)
                }
                if (s.remainingMs <= 0) {
                    tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
                    vibrate()
                    lastBeep = -1
                    s.goTo(s.index + 1)
                    if (s.finished) {
                        finishRun()
                        return
                    }
                }
            }
            val key = "${s.index}|${(s.remainingMs + 999) / 1000}|${s.paused}"
            if (key != lastKey) {
                lastKey = key
                notifyNow()
            }
        }
    }

    private fun vibrate() {
        val v = getSystemService(Vibrator::class.java)
        v?.vibrate(VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun finishRun() {
        val planned = RunState.steps.sumOf { it.seconds }
        val playedMs = RunState.elapsedMs
        if (countsAsCompleted(planned, playedMs)) {
            val played = ((playedMs + 500) / 1000).toInt() // nearest second
            History.add(this, HistoryEntry(RunState.sequenceId, RunState.sequenceName, System.currentTimeMillis(), played))
        }
        releaseLock()
        RunMarker.clear(this)
        stopForeground(STOP_FOREGROUND_DETACH)
        notifyNow() // replaces the ongoing notification with a dismissible "Finished" one
        stopSelf()
    }

    private fun stopRun() {
        job?.cancel()
        releaseLock()
        RunMarker.clear(this)
        RunState.active = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
        stopSelf()
    }

    private fun releaseLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        releaseLock()
        tone?.release()
        tone = null
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Workout", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notifyNow() {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, buildNotification())
    }

    private fun action(name: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this, requestCode,
            Intent(this, WorkoutService::class.java).setAction(name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    @Suppress("DEPRECATION")
    private fun buildNotification(): Notification {
        val s = RunState
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_dumbbell)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_WORKOUT)
        if (s.finished) {
            b.setContentTitle("Workout finished").setOngoing(false).setAutoCancel(true)
        } else {
            val step = s.steps.getOrNull(s.index)
            val sec = ((s.remainingMs + 999) / 1000).toInt()
            b.setContentTitle("${step?.name ?: ""}  ${fmt(sec)}${if (s.paused) " (paused)" else ""}")
                .setContentText("Step ${s.index + 1}/${s.steps.size}" +
                    (step?.context?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""))
                .setOngoing(true)
                .addAction(0, if (s.paused) "Resume" else "Pause", action(ACTION_PAUSE, 1))
                .addAction(0, "Next", action(ACTION_NEXT, 2))
                .addAction(0, "Stop", action(ACTION_STOP, 3))
        }
        return b.build()
    }

    companion object {
        private const val CHANNEL = "workout"
        private const val NOTIF_ID = 1
        private const val NOTIF_INTERRUPTED_ID = 2

        /**
         * Notification (kept in the shade) for a run that the system killed. A dead process cannot post
         * anything, so this is called on the next launch. Returns false if notifications are not allowed.
         */
        fun notifyInterrupted(context: Context): Boolean {
            val nm = context.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (!nm.areNotificationsEnabled()) return false
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Workout", NotificationManager.IMPORTANCE_LOW))
            }
            // The user can block just this channel while app notifications stay enabled.
            if (nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
            nm.notify(
                NOTIF_INTERRUPTED_ID,
                Notification.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_dumbbell)
                    .setContentTitle("Workout interrupted")
                    .setContentText("The system closed the app during your workout. Open it to start again.")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
            return true
        }

        const val ACTION_PAUSE = "info.jerli.workouttimers.PAUSE"
        const val ACTION_NEXT = "info.jerli.workouttimers.NEXT"
        const val ACTION_PREV = "info.jerli.workouttimers.PREV"
        const val ACTION_STOP = "info.jerli.workouttimers.STOP"

        /** Begin (or restart) a run. Call from a visible activity. */
        fun start(context: Context, steps: List<Step>, sequenceId: String = RunState.sequenceId, sequenceName: String = RunState.sequenceName): Boolean {
            // Start the service first: delivery is queued on the main thread, so begin() below still runs
            // before onStartCommand, and a failure leaves RunState (e.g. the finished screen) untouched.
            return try {
                context.startForegroundService(Intent(context, WorkoutService::class.java))
                RunState.begin(steps, sequenceId, sequenceName)
                true
            } catch (e: RuntimeException) { // e.g. not allowed to start a foreground service right now
                false
            }
        }

        fun send(context: Context, action: String) {
            context.startService(Intent(context, WorkoutService::class.java).setAction(action))
        }

        fun stop(context: Context) {
            RunState.active = false
            context.startService(Intent(context, WorkoutService::class.java).setAction(ACTION_STOP))
        }
    }
}
