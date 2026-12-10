package io.github.evgenykon.parentcontrol.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Общий JSON-формат клиента и сервера (см. docs/protocol.md). */
object Protocol {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }
}

@Serializable
enum class AppMode { BLOCK, LIMIT, FREE }

@Serializable
data class AppRule(
    @SerialName("package") val packageName: String,
    val label: String = "",
    val mode: AppMode = AppMode.FREE,
    val dailyMinutes: Int = 0,
    val bonusMinutes: Int = 0,
    val bonusDate: String? = null,
)

@Serializable
data class PolicyMsg(
    val type: String = "policy",
    val version: Int = 1,
    val installBlocked: Boolean = true,
    val approveUntilEpochMs: Long = 0L,
    val resetTime: String = "04:00",
    val apps: List<AppRule> = emptyList(),
) {
    fun ruleFor(packageName: String): AppRule? = apps.firstOrNull { it.packageName == packageName }
}

@Serializable
data class ChildState(
    val batteryPct: Int? = null,
    val isDeviceOwner: Boolean = false,
    val model: String? = null,
    val androidVersion: String? = null,
    val appVersion: String? = null,
)

@Serializable
data class UsageApp(
    @SerialName("package") val packageName: String,
    val label: String = "",
    val usedSeconds: Int = 0,
)

@Serializable
data class UsageMsg(
    val date: String,
    val apps: List<UsageApp> = emptyList(),
)

@Serializable
data class AppInfo(
    @SerialName("package") val packageName: String,
    val label: String = "",
    val system: Boolean = false,
)

@Serializable
data class LocationMsg(
    val lat: Double,
    val lon: Double,
    val accuracyM: Double? = null,
    val provider: String? = null,
    val timestampMs: Long,
    val batteryPct: Int? = null,
)

@Serializable
data class TimeRequest(
    val id: String,
    val kind: String,
    @SerialName("package") val packageName: String? = null,
    val label: String? = null,
    val minutes: Int? = null,
    val message: String? = null,
)

@Serializable
data class AlertMsg(
    val id: String,
    val kind: String = "SOS",
    val message: String? = null,
)

// ---- входящие от сервера -------------------------------------------------

@Serializable
data class CommandMsg(
    val type: String = "command",
    val cmd: String = "",
)

@Serializable
data class RequestDecidedMsg(
    val type: String = "requestDecided",
    val id: String = "",
    val status: String = "",
    val approveUntilEpochMs: Long = 0L,
)

@Serializable
data class PairClaimRequest(
    val code: String,
    val name: String,
    val model: String? = null,
    val androidVersion: String? = null,
    val appVersion: String? = null,
)

@Serializable
data class PairClaimResponse(
    val deviceId: String,
    val token: String,
)

// ---- снимок состояния для приложения родителя ---------------------------

@Serializable
data class RequestInfo(
    val id: String,
    val kind: String,
    @SerialName("package") val packageName: String? = null,
    val label: String? = null,
    val minutes: Int? = null,
    val message: String? = null,
    val status: String? = null,
    val createdAtMs: Long? = null,
)

@Serializable
data class DeviceView(
    val id: String,
    val name: String = "",
    val online: Boolean = false,
    val lastSeenMs: Long? = null,
    val batteryPct: Int? = null,
    val isDeviceOwner: Boolean = false,
    val model: String? = null,
    val androidVersion: String? = null,
    val appVersion: String? = null,
    val policy: PolicyMsg = PolicyMsg(),
    val usage: UsageMsg = UsageMsg(date = ""),
    val location: LocationMsg? = null,
    val apps: List<AppInfo> = emptyList(),
    val requests: List<RequestInfo> = emptyList(),
    val alerts: List<AlertMsg> = emptyList(),
)

@Serializable
data class SnapshotMsg(
    val type: String = "snapshot",
    val devices: List<DeviceView> = emptyList(),
)

@Serializable
data class UpdateMsg(
    val type: String = "update",
    val device: DeviceView,
)

@Serializable
data class GeoDay(
    val date: String,
    val points: Int = 0,
    val firstMs: Long = 0L,
    val lastMs: Long = 0L,
)

@Serializable
data class AppRulePatch(
    @SerialName("package") val packageName: String,
    val label: String = "",
    val mode: AppMode = AppMode.FREE,
    val dailyMinutes: Int = 0,
)

@Serializable
data class PolicyPatch(
    val installBlocked: Boolean? = null,
    val resetTime: String? = null,
    val apps: List<AppRulePatch>? = null,
)
