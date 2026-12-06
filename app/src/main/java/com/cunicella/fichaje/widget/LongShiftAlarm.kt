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
import com.cunicella.fichaje.data.Calc
import com.cunicella.fichaje.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * "¿Seguís trabajando?": cuando una jornada pasa las 8 horas trabajadas (sin contar pausas)
 * llega un aviso con "Sigo trabajando" y "Terminar jornada". Si seguís, vuelve a preguntar a las 2 horas.
 */
internal object LongShiftAlarm {
    private const val LIMIT_MS = 8 * 3_600_000L
    private const val AGAIN_MS = 2 * 3_600_000L
    private const val CHANNEL = "aviso_jornada"
    private const val ID = 3
    const val FIRE = "LongShiftFire"
    const val KEEP = "LongShiftKeep"
    const val STOP = "LongShiftStop"

    private fun prefs(c: Context) = c.getSharedPreferences("long_shift", Context.MODE_PRIVATE)

    /** Se llama cada vez que cambia el estado de la jornada. */
    fun schedule(context: Context, s: WidgetState) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = broadcast(context, FIRE, 31)
        val shift = s.shiftId
        if (!s.open || s.paused || shift == null || s.message != null) {
            am.cancel(pi)
            if (!s.open) NotificationManagerCompat.from(context).cancel(ID)
            return
        }
        val now = System.currentTimeMillis()
        val elapsed = s.workedMs + (now - s.atMs).coerceAtLeast(0)
        val p = prefs(context)
        val next = if (p.getString("shift", null) == shift) p.getLong("next", 0) else 0
        val at = maxOf(now + (LIMIT_MS - elapsed), next, now + 5_000)
        am.set(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private suspend fun fire(context: Context) {
        val s = WidgetState.load(context)
        val shift = s.shiftId ?: return
        if (!s.open || s.paused) return
        val now = System.currentTimeMillis()
        val elapsed = s.workedMs + (now - s.atMs).coerceAtLeast(0)
        val p = prefs(context)
        val next = if (p.getString("shift", null) == shift) p.getLong("next", 0) else 0
        if (elapsed < LIMIT_MS - 60_000 || now < next - 60_000) { schedule(context, s); return }
        p.edit().putString("shift", shift).putLong("next", now + AGAIN_MS).apply()
        notify(context, elapsed)
        schedule(context, s)
    }

    private fun notify(context: Context, elapsed: Long) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "¿Seguís trabajando?", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Aviso cuando la jornada abierta pasa las 8 horas, por si te olvidaste de terminarla"
                },
            )
        }
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_clock)
            .setColor(0xFFF2A54E.toInt())
            .setContentTitle("¿Seguís trabajando?")
            .setContentText("Llevás ${Calc.dur(elapsed)} de jornada. Si te olvidaste de terminarla, hacelo desde acá.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Llevás ${Calc.dur(elapsed)} de jornada. Si te olvidaste de terminarla, hacelo desde acá; si la terminaste antes, corregí la hora en Hoy."))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 30,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .addAction(0, "Sigo trabajando", broadcast(context, KEEP, 32))
            .addAction(0, "Terminar jornada", broadcast(context, STOP, 33))
        runCatching { NotificationManagerCompat.from(context).notify(ID, b.build()) }
    }

    private fun broadcast(context: Context, name: String, code: Int) = PendingIntent.getBroadcast(
        context, code,
        Intent(context, LongShiftReceiver::class.java).setAction(name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    internal suspend fun handle(context: Context, action: String) {
        when (action) {
            FIRE -> fire(context)
            KEEP -> NotificationManagerCompat.from(context).cancel(ID)
            STOP -> {
                NotificationManagerCompat.from(context).cancel(ID)
                runShiftAction(context, ShiftAction.Stop)
            }
        }
    }
}

/** Alarma de las 8 horas y botones del aviso. */
class LongShiftReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.action ?: return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try { LongShiftAlarm.handle(app, name) } finally { pending.finish() }
        }
    }
}
