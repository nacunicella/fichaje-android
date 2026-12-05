package com.cunicella.fichaje.widget

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.cunicella.fichaje.R
import com.cunicella.fichaje.data.Offline
import com.cunicella.fichaje.data.Store
import com.cunicella.fichaje.data.Supa
import com.cunicella.fichaje.data.Task
import com.cunicella.fichaje.data.TaskRepo
import com.cunicella.fichaje.ui.MainActivity
import com.cunicella.fichaje.ui.Sync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/**
 * Notificación fija con la tarea que tenés en curso: nombre, tiempo corriendo
 * y botones Pausar y Terminar. Aparece aparte de la de la jornada.
 */
internal object TaskNotification {
    private const val CHANNEL = "tarea"
    private const val ID = 2
    const val PAUSE = "TaskPause"
    const val DONE = "TaskDone"
    private const val EXTRA = "task"

    /** Muestra (o saca) la notificación según lo que diga la última carga. */
    fun sync(context: Context, store: Store) {
        val me = store.me ?: return cancel(context)
        val t = store.tasks.firstOrNull { it.running && it.runner == me.id }
        if (t == null) cancel(context) else show(context, t)
    }

    fun cancel(context: Context) = NotificationManagerCompat.from(context).cancel(ID)

    private fun show(context: Context, t: Task) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(context)
        val worked = t.workedMs(Clock.System.now())
        val steps = if (t.steps.isNotEmpty()) " · ${t.stepsDone}/${t.steps.size} pasos" else ""
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_clock)
            .setColor(0xFF4FCB98.toInt())
            .setContentTitle(t.title)
            .setContentText("Tarea en curso$steps")
            .setSubText("Tarea")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            // el reloj del sistema cuenta el tiempo trabajado en la tarea
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis() - worked)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 20,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .addAction(0, "Pausar", action(context, PAUSE, t.id, 21))
            .addAction(0, "Terminar", action(context, DONE, t.id, 22))
        runCatching { NotificationManagerCompat.from(context).notify(ID, b.build()) }
    }

    private fun action(context: Context, name: String, taskId: String, code: Int) = PendingIntent.getBroadcast(
        context, code,
        Intent(context, TaskActionReceiver::class.java).setAction(name).putExtra(EXTRA, taskId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Tarea en curso", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Muestra la tarea que estás haciendo con botones para pausar y terminar"
                    setShowBadge(false)
                },
            )
        }
    }

    internal suspend fun handle(context: Context, action: String, taskId: String) {
        // se saca enseguida para que el toque se note; si algo falla vuelve con la próxima carga
        cancel(context)
        runCatching {
            Offline.init(context)
            if (!Supa.awaitSession()) return
            val store = Store.load()
            val me = store.me ?: return
            val t = store.task(taskId)
            if (t != null && t.running && t.runner == me.id) {
                if (action == PAUSE) TaskRepo.pause(t, me, store, newDue = null, keepDue = true, release = false)
                else TaskRepo.finish(t, me, store, comment = null)
            }
            sync(context, Store.load())
        }
        ClockWidget.refreshAll(context)
        Sync.changed(this)
    }
}

/** Recibe Pausar y Terminar de la notificación de la tarea. */
class TaskActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.action ?: return
        if (name != TaskNotification.PAUSE && name != TaskNotification.DONE) return
        val id = intent.getStringExtra("task") ?: return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try { TaskNotification.handle(app, name, id) } finally { pending.finish() }
        }
    }
}
