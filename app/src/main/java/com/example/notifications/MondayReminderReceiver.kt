package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class MondayReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        NotificationHelper.showConvocatoriaNotification(
            context = context,
            convocatoriaId = null,
            title = "¡Hoy es lunes de fútbol!",
            body = "Entra a Pachangas FC para confirmar tu asistencia al partido de esta semana."
        )
    }
}
