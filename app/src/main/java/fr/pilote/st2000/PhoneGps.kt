package fr.pilote.st2000

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat

/** Origine de la vitesse et de la route fond affichées. */
enum class GpsSource(val label: String) {
    NMEA("Trames NMEA (passerelle)"),
    PHONE("GPS du téléphone"),
}

/**
 * GPS interne du téléphone, via le service de localisation Android (sans Google Play Services).
 * Fournit la vitesse fond et la route fond dans le même format [GpsData] que les trames NMEA.
 */
class PhoneGps(private val context: Context, private val onFix: (GpsData) -> Unit) {

    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)
    private var listener: LocationListener? = null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** Démarre l'écoute (une position par seconde). Retourne false sans autorisation ou sans puce GPS. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (listener != null) return true
        val lm = manager ?: return false
        if (!hasPermission()) return false
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val knots = if (location.hasSpeed()) location.speed * MS_TO_KNOTS else null
                // Route fond : seulement en mouvement, sinon la valeur du GPS est du bruit.
                val cog = if (location.hasBearing() && location.hasSpeed() && location.speed >= MIN_SPEED_FOR_COG) {
                    Math.round(location.bearing) % 360
                } else {
                    null
                }
                onFix(GpsData(cog = cog, sog = knots, at = System.currentTimeMillis(), fix = true))
            }

            // Méthodes abstraites sur Android < 11 : à implémenter pour éviter un AbstractMethodError.
            override fun onProviderEnabled(provider: String) {}

            override fun onProviderDisabled(provider: String) {}

            @Deprecated("Jamais appelée depuis Android 11")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        return try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, l, Looper.getMainLooper())
            listener = l
            true
        } catch (e: Exception) {
            // SecurityException (autorisation retirée) ou IllegalArgumentException (pas de fournisseur GPS)
            false
        }
    }

    fun stop() {
        val l = listener ?: return
        try {
            manager?.removeUpdates(l)
        } catch (_: Exception) {
        }
        listener = null
    }

    private companion object {
        const val MS_TO_KNOTS = 1.943844
        const val MIN_SPEED_FOR_COG = 0.5f // m/s, environ 1 nœud
    }
}
