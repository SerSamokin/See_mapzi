package com.alphanav.locationcore

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Одно измерение позиции. */
data class LocationFix(
    val lat: Double,
    val lon: Double,
    val accuracyMeters: Float,
    val timeMillis: Long,
    val provider: String,
    val altitudeMeters: Double? = null,
    val speedMps: Float? = null,
    val bearingDegrees: Float? = null
) {
    val isUsable: Boolean get() = accuracyMeters.isFinite() && accuracyMeters in 0f..500f
}

class LocationPermissionMissing : IllegalStateException("Нет разрешения на геолокацию")

/**
 * LocationCore: GPS-позиция через системный LocationManager.
 * Без Google Play Services — приложение остаётся автономным.
 */
class LocationEngine(private val context: Context) {

    private val manager: LocationManager? =
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun isGpsEnabled(): Boolean = manager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true

    /** Поток обновлений позиции. Требует разрешения ACCESS_FINE_LOCATION. */
    fun fixes(intervalMs: Long = 1000L): Flow<LocationFix> = callbackFlow {
        if (!hasPermission()) {
            close(LocationPermissionMissing())
            return@callbackFlow
        }
        val lm = manager ?: run {
            close(IllegalStateException("LocationManager недоступен"))
            return@callbackFlow
        }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                trySend(location.toFix())
            }

            @Deprecated("Deprecated in API 29")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }

        val provider = when {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> {
                close(IllegalStateException("Провайдер геолокации отключён"))
                return@callbackFlow
            }
        }

        try {
            lm.requestLocationUpdates(provider, intervalMs, 0f, listener, Looper.getMainLooper())
            lm.getLastKnownLocation(provider)?.let { trySend(it.toFix()) }
        } catch (e: SecurityException) {
            close(e)
        }

        awaitClose { runCatching { lm.removeUpdates(listener) } }
    }

    private fun Location.toFix() = LocationFix(
        lat = latitude,
        lon = longitude,
        accuracyMeters = accuracy,
        timeMillis = time,
        provider = provider ?: "?",
        altitudeMeters = if (hasAltitude()) altitude else null,
        speedMps = if (hasSpeed()) speed else null,
        bearingDegrees = if (hasBearing()) bearing else null
    )
}
