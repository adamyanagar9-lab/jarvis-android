package com.jarvis.assistant

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.jarvis.assistant.core.JarvisConfig
import com.jarvis.assistant.memory.JarvisDatabase
import com.jarvis.assistant.memory.MemoryRepository

/**
 * Application entry point for JARVIS.
 * Initializes secure configuration, Room persistence, and notification channels
 * with minimal startup memory overhead for 4 GB RAM devices.
 */
class JarvisApp : Application() {

    lateinit var config: JarvisConfig
        private set

    lateinit var database: JarvisDatabase
        private set

    lateinit var memoryRepository: MemoryRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        config = JarvisConfig(this)
        database = JarvisDatabase.getInstance(this)
        memoryRepository = MemoryRepository(database)
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return

            val serviceChannel = NotificationChannel(
                CHANNEL_SERVICE,
                getString(R.string.notif_channel_service),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps hands-free Hey Jarvis wake-word detection active"
                setShowBadge(false)
            }

            val reminderChannel = NotificationChannel(
                CHANNEL_REMINDERS,
                getString(R.string.notif_channel_reminders),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Reminders and alerts created by JARVIS"
            }

            manager.createNotificationChannel(serviceChannel)
            manager.createNotificationChannel(reminderChannel)
        }
    }

    companion object {
        const val CHANNEL_SERVICE = "jarvis_service_channel"
        const val CHANNEL_REMINDERS = "jarvis_reminders_channel"

        @Volatile
        lateinit var instance: JarvisApp
            private set
    }
}
