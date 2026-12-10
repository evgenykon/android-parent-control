package io.github.evgenykon.parentcontrol.child.policy

import android.app.usage.UsageStatsManager
import android.content.Context

class UsageRepo(private val context: Context) {
    private val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager

    /** packageName -> секунды в foreground за интервал. Без доступа к usage-статистике вернёт пустую карту. */
    fun usageSeconds(startMs: Long, endMs: Long = System.currentTimeMillis()): Map<String, Long> {
        val stats = runCatching { usm.queryAndAggregateUsageStats(startMs, endMs) }.getOrNull() ?: return emptyMap()
        val result = HashMap<String, Long>(stats.size)
        for ((packageName, usage) in stats) {
            val seconds = usage.totalTimeInForeground / 1000
            if (seconds > 0) result[packageName] = seconds
        }
        return result
    }
}
