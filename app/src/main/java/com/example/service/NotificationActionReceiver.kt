package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.NotificationManager
import com.example.data.AppDatabase
import com.example.data.NotificationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val logId = intent.getLongExtra("log_id", -1L)
        val notifId = intent.getIntExtra("notif_id", -1)

        // Stop the looping alert sound immediately
        NotificationReceiverService.stopAlertSoundStatic(context)

        // Cancel our styled notification from the status bar
        if (notifId != -1) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            try {
                notificationManager.cancel(notifId)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // Update status in the database
        if (logId != -1L) {
            val database = AppDatabase.getDatabase(context.applicationContext)
            val repository = NotificationRepository(database.notificationLogDao())
            val status = when (action) {
                "com.example.ACTION_SEEN" -> "SEEN"
                "com.example.ACTION_IGNORE" -> "IGNORED"
                else -> "IGNORED"
            }
            CoroutineScope(Dispatchers.IO).launch {
                repository.updateStatus(logId, status)
            }
        }
    }
}
