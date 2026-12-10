package io.github.evgenykon.parentcontrol.parent.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.evgenykon.parentcontrol.parent.MainActivity
import io.github.evgenykon.parentcontrol.parent.ParentApp
import io.github.evgenykon.parentcontrol.parent.R
import io.github.evgenykon.parentcontrol.parent.core.Prefs
import io.github.evgenykon.parentcontrol.parent.net.ParentApi
import io.github.evgenykon.parentcontrol.parent.state.ParentState
import io.github.evgenykon.parentcontrol.shared.DeviceView
import io.github.evgenykon.parentcontrol.shared.Protocol
import io.github.evgenykon.parentcontrol.shared.RequestInfo
import io.github.evgenykon.parentcontrol.shared.SnapshotMsg
import io.github.evgenykon.parentcontrol.shared.UpdateMsg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Постоянный канал родителя: FCM в РФ ненадёжен, поэтому держим свой WebSocket
 * и показываем локальные уведомления на запросы и тревоги.
 */
class PushService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    private var socket: WebSocket? = null
    @Volatile
    private var connected = false
    private var running = false
    private var attempts = 0
    private var foregroundStarted = false

    override fun onCreate() {
        super.onCreate()
        running = true
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundStarted) {
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    buildServiceNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            }
            foregroundStarted = true
        }
        connect()
        refreshOnce()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        instance = null
        socket?.close(1000, "stop")
        socket = null
        connected = false
        ParentState.connected.value = false
        super.onDestroy()
    }

    private fun connect() {
        val prefs = Prefs.of(this)
        if (!prefs.isConfigured || !running) return
        socket?.cancel()
        val url = ParentApi(this).wsUrl("/ws/parent?token=" + prefs.parentToken)
        socket = http.newWebSocket(Request.Builder().url(url).build(), listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            connected = true
            attempts = 0
            ParentState.connected.value = true
            ParentState.error.value = null
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleMessage(text)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            connected = false
            ParentState.connected.value = false
            scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            connected = false
            ParentState.connected.value = false
            ParentState.error.value = t.message
            Log.w(TAG, "ws failure: ${t.message}")
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        if (!running) return
        val delayMs = (5_000L shl attempts.coerceAtMost(4)).coerceAtMost(60_000L)
        attempts++
        handler.postDelayed({ connect() }, delayMs)
    }

    private fun handleMessage(text: String) {
        val obj = runCatching { Protocol.json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return
        when (obj["type"]?.jsonPrimitive?.contentOrNull) {
            "snapshot" -> {
                val snapshot = runCatching {
                    Protocol.json.decodeFromString(SnapshotMsg.serializer(), text)
                }.getOrNull() ?: return
                applyView(snapshot.devices.firstOrNull())
            }
            "update" -> {
                val update = runCatching {
                    Protocol.json.decodeFromString(UpdateMsg.serializer(), text)
                }.getOrNull() ?: return
                applyView(update.device)
            }
        }
    }

    private fun applyView(view: DeviceView?) {
        ParentState.apply(view)
        notifyNew(view)
    }

    private fun notifyNew(view: DeviceView?) {
        if (view == null) return
        val prefs = Prefs.of(this)
        val notified = prefs.notifiedIds.toMutableSet()
        var changed = false

        for (request in view.requests) {
            val key = "req:${request.id}"
            if (notified.add(key)) {
                changed = true
                notifyEvent(NOTIF_EVENT_BASE + key.hashCode(), "Запрос от ребёнка", describeRequest(request))
            }
        }
        for (alert in view.alerts) {
            val key = "alert:${alert.id}"
            if (notified.add(key)) {
                changed = true
                notifyEvent(NOTIF_EVENT_BASE + key.hashCode(), "Тревога", alert.message ?: "Ребёнок просит помощи")
            }
        }
        if (changed) prefs.notifiedIds = notified.toList().takeLast(200).toSet()
    }

    private fun describeRequest(request: RequestInfo): String = when (request.kind) {
        "INSTALL" -> "Просит установить ${request.label ?: request.packageName ?: "приложение"}"
        else -> "Просит ${request.minutes ?: 30} мин для ${request.label ?: request.packageName ?: "приложения"}"
    }

    /** Подтянуть состояние REST-ом, если WS ещё не прислал snapshot. */
    private fun refreshOnce() {
        scope.launch {
            runCatching { ParentApi(this@PushService).snapshot() }
                .onSuccess { devices -> if (ParentState.view.value == null) applyView(devices.firstOrNull()) }
                .onFailure { ParentState.error.value = it.message }
        }
    }

    private fun notifyEvent(id: Int, title: String, text: String) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val intent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flags,
        )
        val notification: Notification = NotificationCompat.Builder(this, ParentApp.PUSH_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bell)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(intent)
            .build()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        runCatching { manager.notify(id, notification) }
    }

    private fun buildServiceNotification(): Notification = NotificationCompat.Builder(this, ParentApp.SERVICE_CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_bell)
        .setContentTitle(getString(R.string.service_title))
        .setContentText(getString(R.string.service_text))
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()

    companion object {
        private const val TAG = "PushService"
        private const val NOTIF_ID = 2001
        private const val NOTIF_EVENT_BASE = 5000

        @Volatile
        var instance: PushService? = null
            private set

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, PushService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PushService::class.java))
        }
    }
}
