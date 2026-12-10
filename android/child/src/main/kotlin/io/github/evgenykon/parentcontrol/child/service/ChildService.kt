package io.github.evgenykon.parentcontrol.child.service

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
import io.github.evgenykon.parentcontrol.child.ChildApp
import io.github.evgenykon.parentcontrol.child.R
import io.github.evgenykon.parentcontrol.child.core.DayMath
import io.github.evgenykon.parentcontrol.child.core.Platform
import io.github.evgenykon.parentcontrol.child.core.Prefs
import io.github.evgenykon.parentcontrol.child.location.LocationReporter
import io.github.evgenykon.parentcontrol.child.net.Pairing
import io.github.evgenykon.parentcontrol.child.policy.Enforcer
import io.github.evgenykon.parentcontrol.child.policy.PolicyStore
import io.github.evgenykon.parentcontrol.child.policy.UsageRepo
import io.github.evgenykon.parentcontrol.child.ui.HomeActivity
import io.github.evgenykon.parentcontrol.shared.AlertMsg
import io.github.evgenykon.parentcontrol.shared.AppInfo
import io.github.evgenykon.parentcontrol.shared.ChildState
import io.github.evgenykon.parentcontrol.shared.LocationMsg
import io.github.evgenykon.parentcontrol.shared.PolicyMsg
import io.github.evgenykon.parentcontrol.shared.Protocol
import io.github.evgenykon.parentcontrol.shared.TimeRequest
import io.github.evgenykon.parentcontrol.shared.UsageApp
import io.github.evgenykon.parentcontrol.shared.UsageMsg
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Единственный долгоживущий компонент: держит WebSocket, применяет политику,
 * отчитывается usage/state/location. Тип FGS specialUse|location (Play не нужен).
 */
class ChildService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()
    }

    private lateinit var prefs: Prefs
    private lateinit var usageRepo: UsageRepo
    private lateinit var enforcer: Enforcer
    private lateinit var locationReporter: LocationReporter

    private var socket: WebSocket? = null
    @Volatile
    private var connected = false
    @Volatile
    private var running = false
    private var policy: PolicyMsg? = null
    private var ticks = 0
    private var reconnectAttempts = 0
    private var foregroundStarted = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            onTick()
            if (running) handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs.of(this)
        usageRepo = UsageRepo(this)
        enforcer = Enforcer(this)
        locationReporter = LocationReporter(this) { location -> sendJson(locationMessage(location)) }
        instance = this
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundIfNeeded()
        policy = PolicyStore.load(this)
        enforcer.grantRuntimePermissions()
        locationReporter.start()
        ensureConnected()
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        instance = null
        handler.removeCallbacksAndMessages(null)
        locationReporter.stop()
        socket?.close(1000, "service stop")
        socket = null
        connected = false
        super.onDestroy()
    }

    // ---- тик -----------------------------------------------------------------

    private fun onTick() {
        ticks++
        sendState()
        val current = policy
        if (current != null) {
            val now = System.currentTimeMillis()
            val dayStart = DayMath.dayStartMillis(now, current.resetTime)
            val usage = usageRepo.usageSeconds(dayStart, now)
            enforcer.applyInstallBlock(current.installBlocked && now >= current.approveUntilEpochMs)
            enforcer.applySuspensions(current, usage, now, prefs)
            if (ticks % 5 == 0) sendUsage(current)
            if (ticks % 15 == 0) locationReporter.requestOnce(force = false)
        }
        if (!connected) ensureConnected()
    }

    // ---- сокет ---------------------------------------------------------------

    private fun ensureConnected() {
        if (connected || prefs.token.isEmpty() || !running) return
        socket?.cancel()
        val url = Pairing.wsBase(prefs.serverUrl) + "/ws/child?token=" + prefs.token
        val request = Request.Builder().url(url).build()
        socket = http.newWebSocket(request, listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            connected = true
            reconnectAttempts = 0
            sendHello()
            locationReporter.requestOnce(force = true)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleServerMessage(text)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            connected = false
            scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            connected = false
            Log.w(TAG, "socket failure: ${t.message}")
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        if (!running) return
        val delayMs = (5_000L shl reconnectAttempts.coerceAtMost(4)).coerceAtMost(60_000L)
        reconnectAttempts++
        handler.postDelayed({ ensureConnected() }, delayMs)
    }

    private fun sendJson(json: String): Boolean = socket?.send(json) ?: false

    private fun handleServerMessage(text: String) {
        val element = runCatching { Protocol.json.parseToJsonElement(text) }.getOrNull() ?: return
        val obj = element as? JsonObject ?: return
        when (obj["type"]?.jsonPrimitive?.contentOrNull) {
            "policy" -> {
                val incoming = runCatching { Protocol.json.decodeFromString(PolicyMsg.serializer(), text) }.getOrNull() ?: return
                policy = incoming
                PolicyStore.save(this, incoming)
                onTick()
                sendJson(buildJsonObject { put("type", "policyAck"); put("version", incoming.version) }.toString())
            }
            "command" -> when (obj["cmd"]?.jsonPrimitive?.contentOrNull) {
                "sync" -> {
                    sendState()
                    policy?.let { sendUsage(it) }
                    sendApps()
                }
                "location" -> locationReporter.requestOnce(force = true)
            }
            "requestDecided" -> {
                // решение по запросу придёт и политикой; дополнительных действий не нужно
                sendState()
            }
        }
    }

    // ---- исходящие сообщения -------------------------------------------------

    private fun currentState(): ChildState = ChildState(
        batteryPct = Platform.batteryPct(this),
        isDeviceOwner = enforcer.isDeviceOwner(),
        model = Platform.model(),
        androidVersion = Platform.androidVersion(),
        appVersion = Platform.versionName(this),
    )

    private fun sendState() {
        val payload = buildJsonObject {
            put("type", "state")
            put("state", Protocol.json.encodeToJsonElement(ChildState.serializer(), currentState()))
        }
        sendJson(payload.toString())
    }

    private fun sendHello() {
        val payload = buildJsonObject {
            put("type", "hello")
            put("state", Protocol.json.encodeToJsonElement(ChildState.serializer(), currentState()))
            put("apps", Protocol.json.encodeToJsonElement(ListSerializer(AppInfo.serializer()), installedApps()))
        }
        sendJson(payload.toString())
    }

    private fun sendApps() {
        val payload = buildJsonObject {
            put("type", "apps")
            put("apps", Protocol.json.encodeToJsonElement(ListSerializer(AppInfo.serializer()), installedApps()))
        }
        sendJson(payload.toString())
    }

    private fun sendUsage(policy: PolicyMsg) {
        val now = System.currentTimeMillis()
        val usage = usageRepo.usageSeconds(DayMath.dayStartMillis(now, policy.resetTime), now)
        val apps = usage.map { (packageName, seconds) ->
            UsageApp(packageName = packageName, label = Platform.labelOf(this, packageName), usedSeconds = seconds.toInt())
        }
        val message = UsageMsg(date = DayMath.dayKey(now, policy.resetTime), apps = apps)
        val payload = buildJsonObject {
            put("type", "usage")
            put("usage", Protocol.json.encodeToJsonElement(UsageMsg.serializer(), message))
        }
        sendJson(payload.toString())
    }

    private fun locationMessage(location: LocationMsg): String = buildJsonObject {
        put("type", "location")
        put("location", Protocol.json.encodeToJsonElement(LocationMsg.serializer(), location))
    }.toString()

    private fun installedApps(): List<AppInfo> {
        val pm = packageManager
        return pm.getInstalledApplications(0).map { info ->
            AppInfo(
                packageName = info.packageName,
                label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName),
                system = (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0,
            )
        }
    }

    // ---- публичный API для UI ------------------------------------------------

    fun requestTime(packageName: String, label: String, minutes: Int) {
        val request = TimeRequest(
            id = UUID.randomUUID().toString(),
            kind = "TIME",
            packageName = packageName,
            label = label,
            minutes = minutes,
        )
        val payload = buildJsonObject {
            put("type", "request")
            put("request", Protocol.json.encodeToJsonElement(TimeRequest.serializer(), request))
        }
        sendJson(payload.toString())
    }

    fun requestInstall() {
        val request = TimeRequest(id = UUID.randomUUID().toString(), kind = "INSTALL")
        val payload = buildJsonObject {
            put("type", "request")
            put("request", Protocol.json.encodeToJsonElement(TimeRequest.serializer(), request))
        }
        sendJson(payload.toString())
    }

    fun sendSos(message: String) {
        val alert = AlertMsg(id = UUID.randomUUID().toString(), kind = "SOS", message = message)
        val payload = buildJsonObject {
            put("type", "alert")
            put("alert", Protocol.json.encodeToJsonElement(AlertMsg.serializer(), alert))
        }
        sendJson(payload.toString())
    }

    fun isConnected(): Boolean = connected

    fun currentPolicy(): PolicyMsg? = policy

    // ---- foreground ----------------------------------------------------------

    private fun startForegroundIfNeeded() {
        if (foregroundStarted) return
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        if (Platform.hasLocationPermission(this)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        runCatching { ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type) }
            .onFailure { Log.e(TAG, "startForeground failed", it) }
        foregroundStarted = true
    }

    private fun buildNotification(): Notification {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, HomeActivity::class.java), flags)
        return NotificationCompat.Builder(this, ChildApp.CHILD_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val TAG = "ChildService"
        private const val NOTIF_ID = 1001
        private const val TICK_MS = 60_000L

        @Volatile
        var instance: ChildService? = null
            private set

        fun start(context: Context) {
            val intent = Intent(context, ChildService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ChildService::class.java))
        }
    }
}
