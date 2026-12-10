package io.github.evgenykon.parentcontrol.child.policy

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import io.github.evgenykon.parentcontrol.child.admin.AdminReceiver
import io.github.evgenykon.parentcontrol.child.core.DayMath
import io.github.evgenykon.parentcontrol.child.core.Prefs
import io.github.evgenykon.parentcontrol.shared.AppMode
import io.github.evgenykon.parentcontrol.shared.PolicyMsg

/**
 * Применение политики через DevicePolicyManager.
 * Suspend — основной механизм лимитов: система сама показывает "приложение приостановлено".
 */
class Enforcer(private val context: Context) {
    private val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val admin = ComponentName(context, AdminReceiver::class.java)

    fun isDeviceOwner(): Boolean = runCatching { dpm.isDeviceOwnerApp(context.packageName) }.getOrDefault(false)

    fun grantRuntimePermissions() {
        if (!isDeviceOwner()) return
        val grants = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        for (permission in grants) {
            runCatching {
                dpm.setPermissionGrantState(
                    admin,
                    context.packageName,
                    permission,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
                )
            }
        }
    }

    /** Окно установки: блокировка снимается на TTL и возвращается сама по тику. */
    fun applyInstallBlock(blocked: Boolean) {
        if (!isDeviceOwner()) return
        val restrictions = listOf(UserManager.DISALLOW_INSTALL_APPS, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
        for (restriction in restrictions) {
            runCatching {
                if (blocked) dpm.addUserRestriction(admin, restriction) else dpm.clearUserRestriction(admin, restriction)
            }
        }
    }

    /** Возвращает набор пакетов, которые должны быть приостановлены сейчас. */
    fun applySuspensions(policy: PolicyMsg, usageSeconds: Map<String, Long>, nowMs: Long, prefs: Prefs): Set<String> {
        if (!isDeviceOwner()) return emptySet()
        val desired = desiredSuspended(policy, usageSeconds, nowMs)
        val current = prefs.suspendedPackages

        val toSuspend = desired - current
        val toRelease = current - desired
        if (toSuspend.isNotEmpty()) {
            runCatching { dpm.setPackagesSuspended(admin, toSuspend.toTypedArray(), true) }
                .onFailure { /* пакет мог исчезнуть — продолжаем */ }
        }
        if (toRelease.isNotEmpty()) {
            runCatching { dpm.setPackagesSuspended(admin, toRelease.toTypedArray(), false) }
        }
        val applied = desired.intersect(installedPackages(desired))
        prefs.suspendedPackages = applied
        return applied
    }

    fun desiredSuspended(policy: PolicyMsg, usageSeconds: Map<String, Long>, nowMs: Long): Set<String> {
        val dayKey = DayMath.dayKey(nowMs, policy.resetTime)
        val result = mutableSetOf<String>()
        for (rule in policy.apps) {
            if (rule.packageName == context.packageName) continue
            if (rule.packageName in PROTECTED_PACKAGES) continue
            when (rule.mode) {
                AppMode.BLOCK -> result += rule.packageName
                AppMode.LIMIT -> {
                    val bonus = if (rule.bonusDate == dayKey) rule.bonusMinutes else 0
                    val limitSeconds = (rule.dailyMinutes + bonus).toLong() * 60L
                    val used = usageSeconds[rule.packageName] ?: 0L
                    if (limitSeconds > 0 && used >= limitSeconds) result += rule.packageName
                }
                AppMode.FREE -> Unit
            }
        }
        return result
    }

    fun isSuspended(packageName: String): Boolean =
        runCatching { dpm.isPackageSuspended(admin, packageName) }.getOrDefault(false)

    /** true, если пакет можно приостановить (не системный, не наш). */
    fun canSuspend(packageName: String): Boolean {
        if (packageName == context.packageName) return false
        if (packageName in PROTECTED_PACKAGES) return false
        return installedPackages(setOf(packageName)).isNotEmpty()
    }

    private fun installedPackages(candidates: Set<String>): Set<String> {
        val pm = context.packageManager
        return candidates.filter { pkg ->
            runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess
        }.toSet()
    }

    companion object {
        /** Никогда не блокируем то, без чего телефон станет кирпичом. */
        val PROTECTED_PACKAGES: Set<String> = setOf(
            "com.android.settings",
            "com.android.phone",
            "com.android.server.telecom",
            "com.android.dialer",
            "com.google.android.dialer",
            "com.android.systemui",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.miui.securitycenter",
            "com.miui.securityadd",
            "com.android.emergency",
            "com.android.launcher",
            "com.miui.home",
        )
    }
}
