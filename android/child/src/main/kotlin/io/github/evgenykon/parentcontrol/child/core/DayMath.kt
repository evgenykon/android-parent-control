package io.github.evgenykon.parentcontrol.child.core

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * "Сутки" у ребёнка начинаются не в 00:00, а в reset_time из политики (например 04:00).
 * Всё, что связано с лимитами и бонусами, считается от этой границы.
 */
object DayMath {
    fun parseReset(resetTime: String): Pair<Int, Int> {
        val parts = resetTime.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 4
        val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        return hour to minute
    }

    fun dayStartMillis(nowMs: Long, resetTime: String, zone: TimeZone = TimeZone.getDefault()): Long {
        val (hour, minute) = parseReset(resetTime)
        val midnight = Calendar.getInstance(zone).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        var candidate = midnight + hour * 3_600_000L + minute * 60_000L
        if (candidate > nowMs) candidate -= 24 * 3_600_000L
        return candidate
    }

    fun dayKey(nowMs: Long, resetTime: String, zone: TimeZone = TimeZone.getDefault()): String {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone }
        return format.format(Date(dayStartMillis(nowMs, resetTime, zone)))
    }
}
