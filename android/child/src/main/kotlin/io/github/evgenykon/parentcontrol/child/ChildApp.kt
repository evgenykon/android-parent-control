package io.github.evgenykon.parentcontrol.child

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import io.github.evgenykon.parentcontrol.child.core.Prefs
import io.github.evgenykon.parentcontrol.child.policy.PolicyStore

class ChildApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHILD_CHANNEL, getString(R.string.notif_channel_status), NotificationManager.IMPORTANCE_LOW),
        )
        Prefs.of(this)
        PolicyStore.load(this)
    }

    companion object {
        const val CHILD_CHANNEL = "child_status"
    }
}
