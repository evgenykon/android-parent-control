package io.github.evgenykon.parentcontrol.parent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.evgenykon.parentcontrol.parent.core.Prefs
import io.github.evgenykon.parentcontrol.parent.service.PushService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Prefs.of(context).isConfigured) return
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) PushService.start(context)
    }
}
