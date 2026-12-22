package com.example.lorameshapp.util

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.coroutines.resume

object LocationUtil {

    // "41.015137, 28.979530" -> (41.015137, 28.979530). Hatalı ya da aralık dışıysa null.
    fun parseLatLon(text: String): Pair<Double, Double>? {
        val m = Regex("""(-?\d{1,2}(?:\.\d+)?)\s*[,;\s]\s*(-?\d{1,3}(?:\.\d+)?)""").find(text.trim()) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return lat to lon
    }

    fun format(lat: Double?, lon: Double?): String? =
        if (lat == null || lon == null) null
        else String.format(Locale.US, "%.6f,%.6f", lat, lon)

    // Telefonun anlık konumu (Google Play Services gerektirmez). İzin verilmemişse
    // ya da 10 sn içinde konum bulunamazsa son bilinen konumu, o da yoksa null döner.
    @SuppressLint("MissingPermission")
    suspend fun currentLocation(context: Context): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        val lastKnown = providers
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || providers.isEmpty()) return lastKnown

        val fresh = withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine<Location?> { cont ->
                val executor = Executors.newSingleThreadExecutor()
                try {
                    lm.getCurrentLocation(providers.first(), null, executor) { loc ->
                        executor.shutdown()
                        if (cont.isActive) cont.resume(loc)
                    }
                } catch (e: SecurityException) {
                    executor.shutdown()
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
        return fresh ?: lastKnown
    }
}
