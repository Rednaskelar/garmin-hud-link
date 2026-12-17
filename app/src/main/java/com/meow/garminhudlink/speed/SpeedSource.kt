package com.meow.garminhudlink.speed

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import kotlin.math.abs

/**
 * GPS speed source for the HUD+ speed field (M5 stretch, pulled forward because the user
 * asked "how can we get it out?").
 *
 * Android's [Location] carries a Doppler-derived speed from the GNSS receiver
 * ([Location.hasSpeed] / [Location.getSpeed], m/s) — no Maps notification, no OBD dongle,
 * just the phone's GPS. Indoors there is usually no fix at all, so this is a car feature.
 *
 * Output is exponentially smoothed (α=0.3) and re-sent only on ≥1 km/h change to keep the
 * packet rate well under the HUD's 6/s window.
 */
class SpeedSource(private val ctx: Context, private val onSpeed: (Int) -> Unit) {

    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private var running = false
    private var ema = -1f
    private var lastSent = -1

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = handle(location)
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    }

    fun start(): Boolean {
        if (running || !hasPermission(ctx) || lm == null) return false
        ema = -1f
        lastSent = -1
        return try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, listener)
            running = true
            true
        } catch (e: SecurityException) {
            // Permission revoked/never granted, or an OEM location policy refused the
            // request: leave `running` false so a later start() can retry.
            running = false
            false
        } catch (e: IllegalArgumentException) {
            // GPS provider absent/disabled on this device (or invalid request args):
            // same treatment — don't leave the source stuck "running" without updates.
            running = false
            false
        }
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { lm?.removeUpdates(listener) }
    }

    private fun handle(loc: Location) {
        if (!loc.hasSpeed()) return
        val kmh = loc.speed * 3.6f
        ema = if (ema < 0f) kmh else ema * 0.7f + kmh * 0.3f
        val v = ema.toInt()
        if (abs(ema - lastSent) >= 1f) {
            lastSent = v
            onSpeed(v)
        }
    }

    companion object {
        fun hasPermission(ctx: Context): Boolean =
            ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }
}