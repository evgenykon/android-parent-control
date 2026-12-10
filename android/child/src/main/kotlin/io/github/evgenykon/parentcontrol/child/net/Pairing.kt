package io.github.evgenykon.parentcontrol.child.net

import io.github.evgenykon.parentcontrol.shared.PairClaimRequest
import io.github.evgenykon.parentcontrol.shared.PairClaimResponse
import io.github.evgenykon.parentcontrol.shared.Protocol
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

object Pairing {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json".toMediaType()

    fun normalizeBase(baseUrl: String): String {
        var base = baseUrl.trim()
        if (base.isEmpty()) throw IOException("Адрес сервера не указан")
        if (!base.startsWith("http://") && !base.startsWith("https://")) base = "https://$base"
        return base.trimEnd('/')
    }

    fun wsBase(baseUrl: String): String =
        normalizeBase(baseUrl)
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")

    fun claim(
        baseUrl: String,
        code: String,
        name: String,
        model: String,
        androidVersion: String,
        appVersion: String,
    ): PairClaimResponse {
        val payload = PairClaimRequest(
            code = code.trim(),
            name = name,
            model = model,
            androidVersion = androidVersion,
            appVersion = appVersion,
        )
        val body = Protocol.json.encodeToString(PairClaimRequest.serializer(), payload).toRequestBody(jsonMedia)
        val request = Request.Builder()
            .url(normalizeBase(baseUrl) + "/api/pair/claim")
            .post(body)
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Сервер ответил ${response.code}: $text")
            return Protocol.json.decodeFromString(PairClaimResponse.serializer(), text)
        }
    }
}
