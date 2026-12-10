package io.github.evgenykon.parentcontrol.child.location

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import io.github.evgenykon.parentcontrol.child.core.Platform
import io.github.evgenykon.parentcontrol.shared.LocationMsg
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Дебаунс на устройстве: отправляем, только если сдвинулись > 50 м или прошло > 10 минут.
 * Это первая линия экономии батареи; вторая — дебаунс на сервере (20 м / 5 мин).
 */
class LocationReporter(
    private val context: Context,
    private val onLocation: (LocationMsg) -> Unit,
) {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var lastLat: Double? = null
    private var lastLon: Double? = null
    private var lastSentAtMs: Long = 0L
    private var started = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            maybeSend(location, force = false)
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

        override fun onProviderEnabled(provider: String) = Unit

        override fun onProviderDisabled(provider: String) = Unit
    }

    fun start() {
        if (started || !Platform.hasLocationPermission(context)) return
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        for (provider in providers) {
            if (!manager.isProviderEnabled(provider)) continue
            runCatching {
                manager.requestLocationUpdates(provider, MIN_TIME_MS, MIN_DISTANCE_M, listener, Looper.getMainLooper())
            }
        }
        started = true
    }

    fun stop() {
        if (!started) return
        runCatching { manager.removeUpdates(listener) }
        started = false
    }

    /** Принудительный замер (по команде родителя или при старте). */
    fun requestOnce(force: Boolean = true) {
        if (!Platform.hasLocationPermission(context)) return
        val last = runCatching {
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()
        if (last != null) {
            maybeSend(last, force = force)
            return
        }
        if (!started) start()
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching {
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }
        }
    }

    private fun maybeSend(location: Location, force: Boolean) {
        val now = System.currentTimeMillis()
        val ts = if (location.time > 0) location.time else now
        val prevLat = lastLat
        val prevLon = lastLon
        if (!force && prevLat != null && prevLon != null) {
            val meters = distanceMeters(prevLat, prevLon, location.latitude, location.longitude)
            val elapsed = now - lastSentAtMs
            if (meters < MIN_MOVE_M && elapsed < MAX_SILENCE_MS) return
        }
        lastLat = location.latitude
        lastLon = location.longitude
        lastSentAtMs = now
        onLocation(
            LocationMsg(
                lat = location.latitude,
                lon = location.longitude,
                accuracyM = location.accuracy.toDouble(),
                provider = location.provider,
                timestampMs = ts,
                batteryPct = Platform.batteryPct(context),
            ),
        )
    }

    private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadius = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * earthRadius * asin(min(1.0, sqrt(a)))
    }

    companion object {
        private const val MIN_TIME_MS = 60_000L
        private const val MIN_DISTANCE_M = 50f
        private const val MIN_MOVE_M = 50.0
        private const val MAX_SILENCE_MS = 10 * 60_000L
    }
}
