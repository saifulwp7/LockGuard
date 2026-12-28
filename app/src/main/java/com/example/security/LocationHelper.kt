package com.example.security

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

data class CapturedLocation(
    val name: String,
    val latitude: Double,
    val longitude: Double
) {
    val mapsUrl: String
        get() = "https://maps.google.com/?q=$latitude,$longitude"
}

/**
 * Resolves the device's current human-readable location name using Android's
 * LocationManager and Geocoder.
 *
 * Strictly returns null whenever:
 * - Location permission is not granted, OR
 * - The phone's system GPS / Location toggle is turned OFF.
 */
object LocationHelper {

    private const val LOCATION_TIMEOUT_MS = 4_500L
    private const val GEOCODE_TIMEOUT_MS = 3_500L

    fun hasLocationPermission(context: Context): Boolean = runCatching {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        fine || coarse
    }.getOrDefault(false)

    fun isLocationEnabled(context: Context): Boolean {
        val manager = context.getSystemService(LocationManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { manager.isLocationEnabled }.getOrDefault(false)
        } else {
            runCatching {
                manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(false)
        }
    }

    /**
     * Fetches the current location name if and only if permission is granted AND
     * system GPS/Location is currently ON. Returns null otherwise.
     */
    suspend fun getCurrentLocationNameIfEnabled(context: Context): CapturedLocation? {
        if (!hasLocationPermission(context) || !isLocationEnabled(context)) {
            return null
        }

        val location = fetchCurrentLocation(context.applicationContext) ?: return null
        val readableName = reverseGeocodeName(
            context = context.applicationContext,
            latitude = location.latitude,
            longitude = location.longitude
        ) ?: String.format(Locale.US, "%.5f, %.5f", location.latitude, location.longitude)

        return CapturedLocation(
            name = readableName,
            latitude = location.latitude,
            longitude = location.longitude
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchCurrentLocation(context: Context): Location? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        if (!isLocationEnabled(context)) return null

        val candidateProviders = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }
        val preferredProviders = candidateProviders.filter { provider ->
            runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        }

        if (preferredProviders.isEmpty()) return null

        // Try live current location fix on API 30+ with a short timeout
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            for (provider in preferredProviders) {
                val live = withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        val signal = CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        try {
                            manager.getCurrentLocation(
                                provider,
                                signal,
                                ContextCompat.getMainExecutor(context)
                            ) { loc ->
                                if (cont.isActive) cont.resume(loc)
                            }
                        } catch (_: Exception) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
                if (live != null) return live
            }
        }

        // Only when GPS/Location is currently ON, allow freshest cached fix as fallback
        return preferredProviders
            .mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }
            .maxByOrNull { it.time }
    }

    private suspend fun reverseGeocodeName(
        context: Context,
        latitude: Double,
        longitude: Double
    ): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())

        val address: Address = withTimeoutOrNull(GEOCODE_TIMEOUT_MS) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    try {
                        geocoder.getFromLocation(
                            latitude,
                            longitude,
                            1,
                            object : Geocoder.GeocodeListener {
                                override fun onGeocode(addresses: MutableList<Address>) {
                                    if (cont.isActive) cont.resume(addresses.firstOrNull())
                                }

                                override fun onError(errorMessage: String?) {
                                    if (cont.isActive) cont.resume(null)
                                }
                            }
                        )
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    runCatching { geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull() }
                        .getOrNull()
                }
            }
        } ?: return null

        return formatAddressName(address)
    }

    private fun formatAddressName(address: Address): String? {
        val parts = linkedSetOf<String>()
        address.thoroughfare?.takeIf { it.isNotBlank() }?.let(parts::add)
        address.subLocality?.takeIf { it.isNotBlank() }?.let(parts::add)
        address.locality?.takeIf { it.isNotBlank() }?.let(parts::add)
        address.subAdminArea?.takeIf { it.isNotBlank() && parts.size < 3 }?.let(parts::add)
        address.adminArea?.takeIf { it.isNotBlank() && parts.size < 3 }?.let(parts::add)
        address.countryName?.takeIf { it.isNotBlank() }?.let(parts::add)

        if (parts.isNotEmpty()) return parts.joinToString(", ")

        return address.getAddressLine(0)?.takeIf { it.isNotBlank() }
    }
}
