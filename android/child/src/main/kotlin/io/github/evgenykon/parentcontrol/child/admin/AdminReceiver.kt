package io.github.evgenykon.parentcontrol.child.admin

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import io.github.evgenykon.parentcontrol.child.service.ChildService

/**
 * Компонент, который получает роль Device Owner:
 * `adb shell dpm set-device-owner io.github.evgenykon.parentcontrol.child/.admin.AdminReceiver`
 */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        ChildService.start(context)
    }
}
