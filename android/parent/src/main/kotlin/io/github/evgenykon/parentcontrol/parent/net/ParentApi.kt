package io.github.evgenykon.parentcontrol.parent.net

import android.content.Context
import io.github.evgenykon.parentcontrol.parent.core.Prefs
import io.github.evgenykon.parentcontrol.shared.DeviceView
import io.github.evgenykon.parentcontrol.shared.GeoDay
import io.github.evgenykon.parentcontrol.shared.LocationMsg
import io.github.evgenykon.parentcontrol.shared.PolicyPatch
import io.github.evgenykon.parentcontrol.shared.Protocol
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** REST-клиент родителя. Все методы блокирующие — вызывать из Dispatchers.IO. */
class ParentApi(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json".toMediaType()

    private fun prefs(): Prefs = Prefs.of(context)

    fun normalizeBase(baseUrl: String): String {
        var base = baseUrl.trim()
        if (base.isEmpty()) throw IOException("Адрес сервера не указан")
        if (!base.startsWith("http://") && !base.startsWith("https://")) base = "https://$base"
        return base.trimEnd('/')
    }

    fun wsUrl(path: String): String =
        normalizeBase(prefs().serverUrl)
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + path

    private fun call(method: String, path: String, body: String? = null, withAuth: Boolean = true): String {
        val builder = Request.Builder().url(normalizeBase(prefs().serverUrl) + path)
        if (withAuth) builder.header("X-Parent-Token", prefs().parentToken)
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post((body ?: "{}").toRequestBody(jsonMedia))
            "PUT" -> builder.put((body ?: "{}").toRequestBody(jsonMedia))
        }
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Сервер ответил ${response.code}: $text")
            return text
        }
    }

    fun pairStart(): String {
        val text = call("POST", "/api/pair/start", "{}")
        return Protocol.json.parseToJsonElement(text).jsonObject["code"]?.jsonPrimitive?.contentOrNull ?: ""
    }

    fun snapshot(): List<DeviceView> {
        val text = call("GET", "/api/devices")
        return Protocol.json.decodeFromString(ListSerializer(DeviceView.serializer()), text)
    }

    fun putPolicy(deviceId: String, patch: PolicyPatch): DeviceView? {
        val body = Protocol.json.encodeToString(PolicyPatch.serializer(), patch)
        val text = call("PUT", "/api/devices/$deviceId/policy", body)
        return viewFromEnvelope(text)
    }

    fun approveInstall(deviceId: String, minutes: Int): DeviceView? {
        val text = call("POST", "/api/devices/$deviceId/approve", """{"minutes":$minutes}""")
        return viewFromEnvelope(text)
    }

    fun decide(deviceId: String, requestId: String, approve: Boolean, minutes: Int?): DeviceView? {
        val body = buildJsonObject {
            put("approve", approve)
            if (minutes != null) put("minutes", minutes)
        }.toString()
        val text = call("POST", "/api/devices/$deviceId/requests/$requestId/decide", body)
        return viewFromEnvelope(text)
    }

    fun command(deviceId: String, cmd: String) {
        call("POST", "/api/devices/$deviceId/command", """{"cmd":"$cmd"}""")
    }

    fun ackAlert(deviceId: String, alertId: String) {
        call("POST", "/api/devices/$deviceId/alerts/$alertId/ack", "{}")
    }

    fun geo(deviceId: String, fromMs: Long, toMs: Long): List<LocationMsg> {
        val text = call("GET", "/api/devices/$deviceId/geo?fromMs=$fromMs&toMs=$toMs")
        return Protocol.json.decodeFromString(ListSerializer(LocationMsg.serializer()), text)
    }

    fun geoDays(deviceId: String): List<GeoDay> {
        val text = call("GET", "/api/devices/$deviceId/geo/days?days=30")
        return Protocol.json.decodeFromString(ListSerializer(GeoDay.serializer()), text)
    }

    private fun viewFromEnvelope(text: String): DeviceView? {
        val obj: JsonObject = Protocol.json.parseToJsonElement(text) as? JsonObject ?: return null
        val view = obj["view"] ?: obj["device"] ?: return null
        return runCatching { Protocol.json.decodeFromJsonElement(DeviceView.serializer(), view) }.getOrNull()
    }
}
