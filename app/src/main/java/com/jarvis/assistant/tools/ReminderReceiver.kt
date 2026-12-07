package com.jarvis.assistant.tools

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.MainActivity

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "JARVIS Reminder"
        val details = intent.getStringExtra(EXTRA_DETAILS) ?: ""
        val id = intent.getIntExtra(EXTRA_ID, (System.currentTimeMillis() % Int.MAX_VALUE).toInt())

        val openIntent = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, JarvisApp.CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_jarvis_notif)
            .setContentTitle(title)
            .setContentText(details.ifBlank { "Scheduled by JARVIS" })
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(id, notification)
    }

    companion object {
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_DETAILS = "extra_details"
        const val EXTRA_ID = "extra_id"
    }
}
