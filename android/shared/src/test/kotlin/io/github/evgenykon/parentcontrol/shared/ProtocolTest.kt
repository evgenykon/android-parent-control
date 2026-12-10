package io.github.evgenykon.parentcontrol.shared

import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Совместимость моделей с реальными ответами сервера: JSON ниже снят с работающего API.
 * Тест ловит рассинхрон имён полей (@SerialName("package")) раньше, чем это заметит телефон.
 */
class ProtocolTest {

    private val deviceViewJson = """
    {
      "id": "4509da19-2382-463f-a807-31e477844103",
      "name": "Smoke Redmi",
      "online": false,
      "batteryPct": 77,
      "isDeviceOwner": true,
      "model": "Redmi Note",
      "androidVersion": "14",
      "appVersion": "0.1.0",
      "policy": {
        "type": "policy",
        "version": 1,
        "installBlocked": true,
        "approveUntilEpochMs": 0,
        "resetTime": "04:00",
        "apps": []
      },
      "usage": { "date": "2026-12-10", "apps": [] },
      "location": null,
      "apps": [ { "package": "com.example.game", "label": "Smoke Game", "system": false } ],
      "requests": [],
      "alerts": []
    }
    """.trimIndent()

    @Test
    fun decodesRealDeviceView() {
        val views = Protocol.json.decodeFromString(ListSerializer(DeviceView.serializer()), "[$deviceViewJson]")
        assertEquals(1, views.size)
        val device = views.first()
        assertEquals("4509da19-2382-463f-a807-31e477844103", device.id)
        assertEquals(true, device.isDeviceOwner)
        assertEquals(77, device.batteryPct)
        assertNull(device.location)
        assertEquals("04:00", device.policy.resetTime)
        assertEquals("com.example.game", device.apps.first().packageName)
        assertEquals("2026-12-10", device.usage.date)
    }

    @Test
    fun decodesPolicyWithRules() {
        val json = """
        {"type":"policy","version":7,"installBlocked":false,"approveUntilEpochMs":1700000000000,
         "resetTime":"04:00","apps":[{"package":"com.example.game","label":"Game","mode":"LIMIT",
         "dailyMinutes":30,"bonusMinutes":20,"bonusDate":"2026-12-10"}]}
        """.trimIndent().replace("\n", "")
        val policy = Protocol.json.decodeFromString(PolicyMsg.serializer(), json)
        assertEquals(7, policy.version)
        assertEquals(false, policy.installBlocked)
        val rule = policy.ruleFor("com.example.game")
        assertEquals(AppMode.LIMIT, rule?.mode)
        assertEquals(30, rule?.dailyMinutes)
        assertEquals(20, rule?.bonusMinutes)
        assertEquals("2026-12-10", rule?.bonusDate)
    }

    @Test
    fun encodesPackageKeyForServer() {
        val usage = UsageMsg("2026-12-10", listOf(UsageApp("com.example.game", "Game", 60)))
        val usageJson = Protocol.json.encodeToString(UsageMsg.serializer(), usage)
        assertTrue(usageJson.contains("\"package\":\"com.example.game\""), usageJson)

        val rule = AppRule(packageName = "com.example.game", label = "Game", mode = AppMode.BLOCK, dailyMinutes = 0)
        val ruleJson = Protocol.json.encodeToString(AppRule.serializer(), rule)
        assertTrue(ruleJson.contains("\"package\":\"com.example.game\""), ruleJson)
        assertTrue(ruleJson.contains("\"mode\":\"BLOCK\""), ruleJson)
    }

    @Test
    fun decodesServerSnapshotAndUpdate() {
        val snapshot = Protocol.json.decodeFromString(
            SnapshotMsg.serializer(),
            """{"type":"snapshot","devices":[$deviceViewJson]}""",
        )
        assertEquals(1, snapshot.devices.size)

        val update = Protocol.json.decodeFromString(
            UpdateMsg.serializer(),
            """{"type":"update","device":$deviceViewJson}""",
        )
        assertEquals("Smoke Redmi", update.device.name)
    }

    @Test
    fun dayKeyRespectsResetTimeContract() {
        // Сервер присылает resetTime в формате HH:MM и bonusDate в формате YYYY-MM-DD.
        val policy = Protocol.json.decodeFromString(
            PolicyMsg.serializer(),
            """{"resetTime":"04:00","apps":[{"package":"a","bonusMinutes":5,"bonusDate":"2026-12-10"}]}""",
        )
        assertEquals("04:00", policy.resetTime)
        assertEquals("2026-12-10", policy.apps.first().bonusDate)
    }
}
