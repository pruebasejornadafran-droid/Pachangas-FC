package com.example.notifications

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.data.PachangasFcRepository
import com.example.model.AttendanceStatus
import com.example.model.Convocatoria
import com.example.model.MatchAttendee
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

object MvpNotificationHelper {
    const val CHANNEL_ID_MVP = "pachangas_mvp_channel"
    const val EXTRA_OPEN_MVP_VOTING = "extra_open_mvp_voting"
    const val EXTRA_CONVOCATORIA_TITLE = "extra_convocatoria_title"

    const val ACTION_MVP_VOTE_REMINDER = "com.example.notifications.ACTION_MVP_VOTE_REMINDER"
    const val ACTION_MVP_DEADLINE_CHECK = "com.example.notifications.ACTION_MVP_DEADLINE_CHECK"

    private const val PREFS_NAME = "pachangas_mvp_notif_prefs"
    private const val KEY_VOTE_PREFIX = "mvp_vote_notified_"
    private const val KEY_WINNER_PREFIX = "mvp_winner_notified_"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID_MVP,
                "Votaciones MVP",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Avisos para votar al MVP tras el partido y anunciar al ganador del día."
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.createNotificationChannel(channel)
        }
    }

    fun wasVoteNotified(context: Context, convocatoriaId: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("$KEY_VOTE_PREFIX$convocatoriaId", false)
    }

    fun markVoteNotified(context: Context, convocatoriaId: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean("$KEY_VOTE_PREFIX$convocatoriaId", true).apply()
    }

    fun wasWinnerNotified(context: Context, convocatoriaId: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("$KEY_WINNER_PREFIX$convocatoriaId", false)
    }

    fun markWinnerNotified(context: Context, convocatoriaId: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean("$KEY_WINNER_PREFIX$convocatoriaId", true).apply()
    }

    /**
     * Programa (o cancela) la alarma de +1h para votar al MVP.
     * Solo se programa si el usuario confirmó asistencia y la votación sigue abierta.
     */
    fun syncVoteReminderAlarm(
        context: Context,
        convocatoria: Convocatoria,
        isConfirmedRegisteredAttendee: Boolean,
        hasAlreadyVoted: Boolean,
    ) {
        if (convocatoria.id.isBlank() || convocatoria.matchDateEpochMs <= 0L) return

        val nowMs = System.currentTimeMillis()
        val openAtMs = convocatoria.matchDateEpochMs + PachangasFcRepository.MVP_VOTING_OPEN_DELAY_MS
        val closeAtMs = convocatoria.matchDateEpochMs + PachangasFcRepository.MVP_VOTING_CLOSE_DELAY_MS

        if (!isConfirmedRegisteredAttendee ||
            hasAlreadyVoted ||
            convocatoria.mvpVotingClosed ||
            nowMs >= closeAtMs ||
            wasVoteNotified(context, convocatoria.id)
        ) {
            cancelAlarm(context, convocatoria.id, ACTION_MVP_VOTE_REMINDER)
            return
        }

        val triggerAtMs = maxOf(openAtMs, nowMs + 2_000L)
        scheduleAlarm(
            context = context,
            convocatoriaId = convocatoria.id,
            convocatoriaTitle = convocatoria.title,
            action = ACTION_MVP_VOTE_REMINDER,
            triggerAtMs = triggerAtMs,
        )
    }

    /**
     * Programa la alarma de cierre (+2h tras la hora del partido) para todos los miembros
     * de la peña, de modo que se cierre la votación y se notifique el MVP ganador.
     */
    fun syncDeadlineAlarm(
        context: Context,
        convocatoria: Convocatoria,
    ) {
        if (convocatoria.id.isBlank() || convocatoria.matchDateEpochMs <= 0L) return

        val nowMs = System.currentTimeMillis()
        val closeAtMs = convocatoria.matchDateEpochMs + PachangasFcRepository.MVP_VOTING_CLOSE_DELAY_MS
        val maxWindowMs = closeAtMs + TimeUnit.HOURS.toMillis(24)

        if (convocatoria.mvpVotingClosed ||
            wasWinnerNotified(context, convocatoria.id) ||
            nowMs > maxWindowMs
        ) {
            cancelAlarm(context, convocatoria.id, ACTION_MVP_DEADLINE_CHECK)
            return
        }

        val triggerAtMs = maxOf(closeAtMs, nowMs + 3_000L)
        scheduleAlarm(
            context = context,
            convocatoriaId = convocatoria.id,
            convocatoriaTitle = convocatoria.title,
            action = ACTION_MVP_DEADLINE_CHECK,
            triggerAtMs = triggerAtMs,
        )
    }

    private fun scheduleAlarm(
        context: Context,
        convocatoriaId: String,
        convocatoriaTitle: String,
        action: String,
        triggerAtMs: Long,
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, MvpAlarmReceiver::class.java).apply {
            this.action = action
            putExtra(NotificationHelper.EXTRA_CONVOCATORIA_ID, convocatoriaId)
            putExtra(EXTRA_CONVOCATORIA_TITLE, convocatoriaTitle)
        }
        val requestCode = "${action}_$convocatoriaId".hashCode()
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
        } else {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
        }
    }

    private fun cancelAlarm(
        context: Context,
        convocatoriaId: String,
        action: String,
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, MvpAlarmReceiver::class.java).apply {
            this.action = action
        }
        val requestCode = "${action}_$convocatoriaId".hashCode()
        val existing = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existing != null) {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    @SuppressLint("MissingPermission")
    fun showMvpVoteReminderNotification(
        context: Context,
        convocatoriaId: String,
        matchTitle: String,
    ) {
        ensureChannel(context)
        if (wasVoteNotified(context, convocatoriaId)) return
        if (!NotificationHelper.hasNotificationPermission(context)) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(NotificationHelper.EXTRA_CONVOCATORIA_ID, convocatoriaId)
            putExtra(EXTRA_OPEN_MVP_VOTING, true)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            "open_mvp_vote_$convocatoriaId".hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cleanTitle = matchTitle.ifBlank { "Partido de la peña" }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID_MVP)
            .setSmallIcon(android.R.drawable.btn_star_big_on)
            .setContentTitle("🏆 ¡Hora de votar al MVP!")
            .setContentText("$cleanTitle · Elige al mejor jugador del partido (tienes 1 hora).")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$cleanTitle · Ya ha pasado una hora desde el inicio. Toca para elegir al MVP del día (tienes 1 hora antes de que se cierre).")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        NotificationManagerCompat.from(context)
            .notify("mvp_vote_notif_$convocatoriaId".hashCode(), notification)
        markVoteNotified(context, convocatoriaId)
    }

    @SuppressLint("MissingPermission")
    fun showMvpWinnerNotification(
        context: Context,
        convocatoriaId: String,
        matchTitle: String,
        winnerNames: List<String>,
    ) {
        ensureChannel(context)
        if (winnerNames.isEmpty()) return
        if (wasWinnerNotified(context, convocatoriaId)) return
        if (!NotificationHelper.hasNotificationPermission(context)) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(NotificationHelper.EXTRA_CONVOCATORIA_ID, convocatoriaId)
            putExtra(EXTRA_OPEN_MVP_VOTING, false)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            "open_mvp_winner_$convocatoriaId".hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cleanTitle = matchTitle.ifBlank { "Partido de la peña" }
        val winnerLine = if (winnerNames.size == 1) {
            "El MVP del día es " + winnerNames.first() + "."
        } else {
            "Empate por el MVP del día: " + winnerNames.joinToString(" y ") + "."
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_MVP)
            .setSmallIcon(android.R.drawable.btn_star_big_on)
            .setContentTitle("🏆 ¡Ya tenemos MVP del día!")
            .setContentText("$winnerLine ($cleanTitle)")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$winnerLine Entra en $cleanTitle para ver el recuento y el ranking de la temporada.")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        NotificationManagerCompat.from(context)
            .notify("mvp_winner_notif_$convocatoriaId".hashCode(), notification)
        markWinnerNotified(context, convocatoriaId)
    }
}

class MvpAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val convocatoriaId = intent.getStringExtra(NotificationHelper.EXTRA_CONVOCATORIA_ID)
            ?.takeIf { it.isNotBlank() } ?: return
        val fallbackTitle = intent.getStringExtra(MvpNotificationHelper.EXTRA_CONVOCATORIA_TITLE).orEmpty()

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (action) {
                    MvpNotificationHelper.ACTION_MVP_VOTE_REMINDER -> {
                        handleVoteReminder(context.applicationContext, convocatoriaId, fallbackTitle)
                    }
                    MvpNotificationHelper.ACTION_MVP_DEADLINE_CHECK -> {
                        handleDeadlineCheck(context.applicationContext, convocatoriaId, fallbackTitle)
                    }
                }
            } catch (e: Exception) {
                Log.w("MvpAlarmReceiver", "Error procesando alarma MVP ($action)", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleVoteReminder(
        context: Context,
        convocatoriaId: String,
        fallbackTitle: String,
    ) {
        if (MvpNotificationHelper.wasVoteNotified(context, convocatoriaId)) return
        val uid = Firebase.auth.currentUser?.uid?.takeIf { it.isNotBlank() } ?: return
        val db = FirebaseFirestore.getInstance()

        val convRef = db.collection("convocatorias").document(convocatoriaId)
        val conv = convRef.get().await()
            .toObject(Convocatoria::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?: return

        if (conv.mvpVotingClosed || uid in conv.mvpVotes.keys) {
            MvpNotificationHelper.markVoteNotified(context, convocatoriaId)
            return
        }

        val myAttendee = convRef.collection("attendees").document(uid).get().await()
            .toObject(MatchAttendee::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?: return

        val isConfirmedRegistered = !myAttendee.guest &&
            AttendanceStatus.fromRaw(myAttendee.attendanceStatus) == AttendanceStatus.CONFIRMED

        if (isConfirmedRegistered) {
            MvpNotificationHelper.showMvpVoteReminderNotification(
                context = context,
                convocatoriaId = convocatoriaId,
                matchTitle = conv.title.ifBlank { fallbackTitle },
            )
        }
    }

    private suspend fun handleDeadlineCheck(
        context: Context,
        convocatoriaId: String,
        fallbackTitle: String,
    ) {
        if (MvpNotificationHelper.wasWinnerNotified(context, convocatoriaId)) return
        val uid = Firebase.auth.currentUser?.uid?.takeIf { it.isNotBlank() } ?: return
        val db = FirebaseFirestore.getInstance()

        val convRef = db.collection("convocatorias").document(convocatoriaId)
        var conv = convRef.get().await()
            .toObject(Convocatoria::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?: return

        if (!conv.mvpVotingClosed) {
            val attendees = convRef.collection("attendees")
                .whereArrayContains("memberUids", uid)
                .get()
                .await()
                .toObjects(MatchAttendee::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)

            PachangasFcRepository(db = db).finalizeMvpVotingIfReady(
                convocatoria = conv,
                attendees = attendees,
                forceClose = false,
            )

            conv = convRef.get().await()
                .toObject(Convocatoria::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return
        }

        if (conv.mvpVotingClosed && conv.mvpWinnerNames.isNotEmpty()) {
            MvpNotificationHelper.showMvpWinnerNotification(
                context = context,
                convocatoriaId = convocatoriaId,
                matchTitle = conv.title.ifBlank { fallbackTitle },
                winnerNames = conv.mvpWinnerNames,
            )
        }
    }
}