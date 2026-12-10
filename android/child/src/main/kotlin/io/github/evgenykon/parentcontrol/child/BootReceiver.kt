package io.github.evgenykon.parentcontrol.child

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.evgenykon.parentcontrol.child.core.Prefs
import io.github.evgenykon.parentcontrol.child.service.ChildService

/** После перезагрузки HyperOS не поднимает сервис сам — стартуем из BOOT_COMPLETED. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Prefs.of(context).token.isEmpty()) return
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            ChildService.start(context)
        }
    }
}
