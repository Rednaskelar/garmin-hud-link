package com.meow.garminhudlink.dev

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Dev-only virtual drive: the app becomes its own mock GPS provider and walks a
 * synthetic square loop, so Maps advances through the notification shapes
 * (depart → turn approach with distance → …) and the speed push plus watchdog can
 * be exercised on the bench — no car required (field need: 2026-12-15, the
 * Android 16 phone has no road to drive on).
 *
 * Permission: ACCESS_MOCK_LOCATION is a normal permission (granted at install).
 * Some OEMs additionally require the developer-options "Select mock location
 * app" tap; [start] logs loudly when the system refuses.
 */
object MockGps {
    private const val TAG = "MockGps"

    val running = MutableStateFlow(false)

    /** Why the switch is or isn't on — surfaced in the UI caption (no-logcat devices). */
    val status = MutableStateFlow<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val active = mutableListOf<String>()
    private var runningContext: Context? = null
    private var lastRefusal: String? = null

    /**
     * Walk a [sideM] square loop at [speedKmh], one fix every [stepMs].
     *
     * Every location call is wrapped in runCatching and the dev-only ACCESS_MOCK_LOCATION
     * permission is declared in the manifest; a refusal is reported via [status] instead
     * of crashing (lint cannot see through the runCatching wrappers).
     */
    @SuppressLint("MissingPermission", "InlinedApi")
    fun start(ctx: Context, sideM: Double = 400.0, stepMs: Long = 2000, speedKmh: Double = 15.0) {
        Log.i(TAG, "start requested")
        lastRefusal = null
        if (running.value) return
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val last = listOf("gps", "network", "passive").firstNotNullOfOrNull { p ->
            runCatching { lm.getLastKnownLocation(p) }.getOrNull()
        }
        val lat0 = last?.latitude ?: 50.0647
        val lon0 = last?.longitude ?: 19.9450
        val dLat = sideM / 111_320.0
        val dLon = sideM / (111_320.0 * Math.cos(Math.toRadians(lat0)))
        val corners = listOf(
            lat0 - dLat to lon0 - dLon,
            lat0 - dLat to lon0 + dLon,
            lat0 + dLat to lon0 + dLon,
            lat0 + dLat to lon0 - dLon,
        )
        val perSide = sideM
        val stepM = speedKmh / 3.6 * stepMs / 1000.0

        active.clear()
        for (name in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            val ok = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // ProviderProperties.Builder exists since API 31 (the old gate at 36
                    // left Android 12–15 on the deprecated int overload, which AOSP
                    // rejects when powerUsage/accuracy are 0 — field error 2026-12-15).
                    val props = android.location.provider.ProviderProperties.Builder()
                        .setPowerUsage(android.location.provider.ProviderProperties.POWER_USAGE_LOW)
                        .setAccuracy(android.location.provider.ProviderProperties.ACCURACY_FINE)
                        .setHasSatelliteRequirement(true)
                        .setHasSpeedSupport(true)
                        .setHasBearingSupport(true)
                        .setHasAltitudeSupport(true)
                        .build()
                    lm.addTestProvider(name, props)
                } else {
                    // API 24–30: the deprecated int overload takes powerUsage/accuracy
                    // as Criteria ints; 0 is lint WrongConstant and rejected by AOSP
                    // 31+. ProviderProperties declares the same values (LOW=1, FINE=1)
                    // and is what lint's WrongConstant check expects for these two
                    // parameters; they are compile-time constants, inlined here, so the
                    // API 24–30 runtime sees the same valid ints. supportsSpeed=true
                    // because the mock loop drives the HUD speed field.
                    @Suppress("DEPRECATION")
                    lm.addTestProvider(
                        name,
                        /* requiresNetwork = */ false,
                        /* requiresSatellite = */ false,
                        /* requiresCell = */ false,
                        /* hasMonetaryCost = */ false,
                        /* supportsAltitude = */ true,
                        /* supportsSpeed = */ true,
                        /* supportsBearing = */ true,
                        android.location.provider.ProviderProperties.POWER_USAGE_LOW,
                        android.location.provider.ProviderProperties.ACCURACY_FINE,
                    )
                }
                lm.setTestProviderEnabled(name, true)
            }.onFailure {
                Log.w(TAG, "test provider '$name' refused: ${it.javaClass.simpleName}: ${it.message}")
                lastRefusal = "${it.javaClass.simpleName}: ${it.message}"
            }.isSuccess
            if (ok) active += name
        }
        if (active.isEmpty()) {
            Log.e(TAG, "no mock provider could be registered — mock-location not allowed for this app")
            status.value = "refused: ${lastRefusal ?: "no provider registered"}"
            return
        }
        runningContext = ctx.applicationContext
        running.value = true
        status.value = "loop live (providers: ${active.joinToString()})"
        job = scope.launch {
            var t = 0.0 // metres walked along the perimeter
            Log.i(TAG, "mock loop live: sides=${sideM}m speed=${speedKmh}km/h providers=$active")
            while (running.value) {
                val seg = (t / perSide).toInt() % 4
                val f = (t % perSide) / perSide
                val a = corners[seg]
                val b = corners[(seg + 1) % 4]
                val loc = Location("mockgps")
                loc.latitude = a.first + (b.first - a.first) * f
                loc.longitude = a.second + (b.second - a.second) * f
                loc.setAltitude(200.0)
                loc.setSpeed((speedKmh / 3.6).toFloat())
                val segFrom = Location("seg").apply {
                    latitude = a.first
                    longitude = a.second
                }
                loc.setBearing(
                    segFrom.bearingTo(
                        Location("seg2").apply {
                            latitude = b.first
                            longitude = b.second
                        },
                    ),
                )
                loc.time = System.currentTimeMillis()
                loc.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                // setTestProviderLocation validates hasTime AND hasAccuracy on newer
                // platforms ("incomplete location object, missing timestamp or
                // accuracy?" — field error 2026-12-15).
                loc.setAccuracy(5f)
                for (name in active) {
                    loc.provider = name
                    runCatching { lm.setTestProviderLocation(name, loc) }
                        .onFailure { Log.w(TAG, "inject refused: ${it.message}") }
                }
                delay(stepMs)
                t += stepM
            }
        }
    }

    fun stop() {
        running.value = false
        job?.cancel()
        job = null
        val lm = runningContext?.let {
            it.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        }
        if (lm != null) {
            for (name in active) {
                runCatching { lm.setTestProviderEnabled(name, false) }
                runCatching { lm.removeTestProvider(name) }
            }
        }
        active.clear()
        // Don't retain the Context that started the loop (the app context is fine, but a
        // stopped mock session has no reason to hold it at all).
        runningContext = null
        status.value = "stopped"
        Log.i(TAG, "mock loop stopped")
    }
}