package com.taylor.spooklit

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Calendar

/**
 * Lembretes diarios de leitura (um ou mais horarios HH:mm) via AlarmManager.
 * Sem dependencia externa: alarme diario inexato + notificacao local.
 */
object Lembretes {
    private const val PREFS = "spooklit_lembretes"
    private const val KEY_HORARIOS = "horarios"
    private const val CANAL = "spooklit_lembretes_canal"

    fun listar(context: Context): List<String> {
        val salvo = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_HORARIOS, emptySet()) ?: emptySet()
        return salvo.filter { Regex("^\\d{2}:\\d{2}$").matches(it) }.sorted()
    }

    fun adicionar(context: Context, hora: String): List<String> {
        val limpa = normalizarHora(hora) ?: return listar(context)
        val nova = (listar(context) + limpa).distinct().sorted()
        salvar(context, nova)
        reagendar(context)
        return nova
    }

    fun remover(context: Context, hora: String): List<String> {
        val nova = listar(context).filterNot { it == hora }
        salvar(context, nova)
        reagendar(context)
        return nova
    }

    private fun salvar(context: Context, horarios: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_HORARIOS, horarios.toSet()).apply()
    }

    fun normalizarHora(texto: String): String? {
        val m = Regex("^\\s*(\\d{1,2})[:h.,](\\d{2})\\s*$").find(texto) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        if (h !in 0..23 || min !in 0..59) return null
        return "%02d:%02d".format(h, min)
    }

    fun reagendar(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val horarios = listar(context)
        for (h in horarios) {
            val partes = h.split(":")
            val hora = partes.getOrNull(0)?.toIntOrNull() ?: continue
            val minuto = partes.getOrNull(1)?.toIntOrNull() ?: continue
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hora)
                set(Calendar.MINUTE, minuto)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            val intent = Intent(context, LembreteReceiver::class.java).apply {
                action = LembreteReceiver.ACAO_LEMBRETE
                putExtra("hora", h)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                h.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            try {
                am.setInexactRepeating(
                    AlarmManager.RTC_WAKEUP,
                    cal.timeInMillis,
                    AlarmManager.INTERVAL_DAY,
                    pi
                )
            } catch (_: Exception) {
            }
        }
    }

    fun garantirCanal(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CANAL) != null) return
        val canal = NotificationChannel(
            CANAL,
            "Reading reminders",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Daily nudges to read in SpookLit"
        }
        nm.createNotificationChannel(canal)
    }

    fun notificar(context: Context) {
        garantirCanal(context)
        if (Build.VERSION.SDK_INT >= 33) {
            val ok = ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!ok) return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val abrir = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            0,
            abrir,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_leitura)
            .setContentTitle("SpookLit")
            .setContentText("Time to read! Your daily goal is waiting.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            nm.notify(1001, notif)
        } catch (_: Exception) {
        }
    }
}

class LembreteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Lembretes.reagendar(context)
            ACAO_LEMBRETE, null -> Lembretes.notificar(context)
        }
    }

    companion object {
        const val ACAO_LEMBRETE = "com.taylor.spooklit.LEMBRETE"
    }
}
