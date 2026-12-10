package io.github.evgenykon.parentcontrol.parent

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import io.github.evgenykon.parentcontrol.parent.core.Prefs
import io.github.evgenykon.parentcontrol.parent.service.PushService
import io.github.evgenykon.parentcontrol.parent.ui.MainScreen
import io.github.evgenykon.parentcontrol.parent.ui.ParentTheme
import io.github.evgenykon.parentcontrol.parent.ui.SetupScreen

class MainActivity : ComponentActivity() {

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askNotifications()
        if (Prefs.of(this).isConfigured) PushService.start(this)

        setContent {
            ParentTheme {
                var configured by remember { mutableStateOf(Prefs.of(this).isConfigured) }
                if (!configured) {
                    SetupScreen(onConfigured = {
                        PushService.start(this)
                        configured = true
                    })
                } else {
                    MainScreen()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (Prefs.of(this).isConfigured) PushService.start(this)
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
