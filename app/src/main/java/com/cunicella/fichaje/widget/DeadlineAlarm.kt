package com.cunicella.fichaje.widget

import android.Manifest
import android.app.AlarmManager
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
import com.cunicella.fichaje.data.DeadlineRepo
import com.cunicella.fichaje.data.DeadlineText
import com.cunicella.fichaje.data.Dates
import com.cunicella.fichaje.data.Repo
import com.cunicella.fichaje.data.Supa
import com.cunicella.fichaje.ui.MainActivity
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Aviso de vencimientos: todos los días a las 9 se fija qué está por vencer y avisa
 * a quien lo tiene que renovar (si es libre, a los admins). Para no molestar todos los días,
 * avisa la primera vez que entra en el plazo, a 7 días, el día anterior, el día que vence
 * y, si quedó vencido, una vez por semana.
 */
internal object DeadlineAlarm {
    private const val CHANNEL = "vencimientos"
    const val FIRE = "DeadlineFire"
    private const val HOUR = 9

    private fun prefs(c: Context) = c.getSharedPreferences("deadlines", Context.MODE_PRIVATE)

    /** Programa el próximo control (mañana o hoy a las 9). Se llama al abrir la app y al prender el teléfono. */
    fun schedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, HOUR); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, broadcast(context)) }
    }

    private fun broadcast(context: Context) = PendingIntent.getBroadcast(
        context, 41,
        Intent(context, DeadlineReceiver::class.java).setAction(FIRE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    internal suspend fun check(context: Context) {
        try {
            val today = Dates.today().toString()
            if (prefs(context).getString("last", null) == today) return // ya avisó hoy
            if (!Supa.awaitSession() || !Supa.ensureSession()) return
            val me = Repo.me() ?: return
            DeadlineRepo.ensureTasks()
            val list = runCatching { DeadlineRepo.all() }.getOrNull() ?: return
            val p = prefs(context)
            val seen = p.getStringSet("seen", emptySet()).orEmpty().toMutableSet()
            for (d in list) {
                val mine = d.assigneeId == me.id || (d.assigneeId == null && me.isAdmin)
                if (!mine || !d.near()) { seen.remove(d.id + "@" + d.dueDate); continue }
                val key = d.id + "@" + d.dueDate // si se renueva, cambia la fecha y vuelve a avisar
                val n = d.daysLeft()
                val first = key !in seen
                if (first || n == 7 || n == 1 || n == 0 || (n < 0 && -n % 7 == 0)) notify(context, d.id, d.name, DeadlineText.due(d))
                seen += key
            }
            p.edit().putStringSet("seen", seen).putString("last", today).apply()
        } finally {
            schedule(context)
        }
    }

    private fun notify(context: Context, id: String, name: String, due: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Vencimientos", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Aviso antes de que venza un matafuegos, un seguro, la VTV u otro vencimiento cargado"
                },
            )
        }
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_clock)
            .setColor(0xFFF2A54E.toInt())
            .setContentTitle("$name · ${due.substringBefore(" · ").lowercase()}")
            .setContentText("Está en Tareas para renovarlo.")
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 42,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        runCatching { NotificationManagerCompat.from(context).notify("vence:$id", 4, b.build()) }
    }
}

/** Control diario de vencimientos; también reprograma al prender el teléfono. */
class DeadlineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.action != DeadlineAlarm.FIRE) { DeadlineAlarm.schedule(app); return }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { DeadlineAlarm.check(app) } finally { pending.finish() }
        }
    }
}
