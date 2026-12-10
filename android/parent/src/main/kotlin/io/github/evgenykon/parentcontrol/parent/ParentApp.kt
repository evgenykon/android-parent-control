package io.github.evgenykon.parentcontrol.parent

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

class ParentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(PUSH_CHANNEL, "События и запросы", NotificationManager.IMPORTANCE_HIGH),
        )
        nm.createNotificationChannel(
            NotificationChannel(SERVICE_CHANNEL, "Постоянная связь с устройством", NotificationManager.IMPORTANCE_LOW),
        )
    }

    companion object {
        const val PUSH_CHANNEL = "parent_events"
        const val SERVICE_CHANNEL = "parent_service"
    }
}
