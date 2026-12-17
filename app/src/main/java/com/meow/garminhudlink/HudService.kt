package com.meow.garminhudlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.meow.garminhudlink.bt.HudLink
import com.meow.garminhudlink.hud.HudCommands
import com.meow.garminhudlink.hud.HudProtocol
import com.meow.garminhudlink.nav.NavParser
import com.meow.garminhudlink.nav.NavState
import com.meow.garminhudlink.speed.SpeedSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * M4: foreground service that (a) keeps GPS Doppler speed flowing while the app is not
 * in the foreground and (b) wears the app's status on its notification — waiting to
 * connect, connected·idle, navigating·distance, plus live km/h.
 *
 * Lifecycle: started from the UI toggle ("Speed from GPS") AND from a successful BT
 * connect, so the status line is visible during drives even without GPS speed. The
 * notification "Stop" button kills the entire app (see HudLink.shutdownEntireApp).
 */
class HudService : Service() {

    private var src: SpeedSource? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var statusJob: Job? = null
    private var speedJob: Job? = null
    private var speedKeepAliveJob: Job? = null
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    override fun onCreate() {
        super.onCreate()
        // minSdk is 24: NotificationChannel / createNotificationChannel only exist on
        // API 26+ (field notes). Below 26 the NotificationCompat channel id is
        // ignored by the platform and the service still starts via the 2-arg FGS path.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "HUD Link", NotificationManager.IMPORTANCE_LOW),
            )
        }
        // Belt-and-braces: if the permission vanished between the start() guard and
        // onCreate, startForeground(location) throws SecurityException and would
        // take the whole process down (field-proven Android 16). Degrade instead.
        Log.i(TAG, "onCreate: channel ok, startForeground id=$NOTIF_ID type=${foregroundType()}")
        val fgOk = startForegroundCompat(buildNotification(currentStatus()), "onCreate")
        // 2026-12-15 A16 field report: the shade had no entry although ColorOS's
        // OplusFgsManager saw the FGS flip on — trace every step until we know.
        Log.i(TAG, "onCreate: startForeground fgOk=$fgOk")
        if (!fgOk) {
            stopSelf()
            return
        }
        instance = this
        statusJob = scope.launch {
            combine(
                HudLink.connection, HudLink.navActive, NavParser.state, HudLink.speedKmh,
            ) { conn, nav, navState, speed -> buildStatus(conn, nav, navState, speed) }
                .distinctUntilChanged()
                .collect { text ->
                    nm.notify(NOTIF_ID, buildNotification(text))
                    Log.d(TAG, "status notify: $text")
                }
        }
        speedJob = scope.launch {
            // GPS Doppler burns battery for nothing without a HUD to talk to: the speed
            // source runs only while the toggle is on AND the link is live.
            combine(HudLink.speedOn, HudLink.connected) { on, conn -> on && conn }
                .distinctUntilChanged()
                .collect { active -> if (active) ensureSpeed() else stopSpeed() }
        }
        // GPS speed is only pushed by SpeedSource when it changes by >= 1 km/h; when the
        // car holds a steady speed the HUD's own ~7 s timeout would blank the speed field.
        // Re-send the current value every 4 s while speed is on and the HUD is connected.
        speedKeepAliveJob = scope.launch {
            while (isActive) {
                delay(SPEED_KEEPALIVE_MS)
                if (HudLink.speedOn.value && HudLink.connected.value) {
                    HudLink.speedKmh.value?.let { kmh ->
                        HudLink.sendFrame(
                            HudProtocol.buildPacket(
                                HudCommands.setSpeed(kmh, true), HudLink.activeProfile,
                            ),
                        )
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Kill switch: notification "Stop" button. User intent — the ENTIRE app
            // shuts itself off (service, UI, process). Preferences stay intact: a kill
            // is "not now", not "never" — the next launch resumes what was on.
            Log.i(TAG, "stop requested from notification — killing the entire app")
            // Cancel FIRST, visibly: the shade entry must vanish the instant the tap
            // lands, otherwise a lagging shade entry invites a second tap (and a
            // system cache-kill can leak the notification as a zombie otherwise).
            nm.cancel(NOTIF_ID)
            HudLink.shutdownEntireApp()
            return START_NOT_STICKY
        }
        // Not sticky: after a system kill there is no HudLink/reconnect state to re-arm
        // (the UI owns startup and retries), so a sticky restart would only surface a
        // ghost "disconnected" notification (field notes). START_NOT_STICKY also
        // matches the notification Stop button's full-app kill path.
        return START_NOT_STICKY
    }

    /** Started-only service — never bound. */
    override fun onBind(intent: Intent?): IBinder? = null

    /** GPS follows the "Speed from GPS" toggle; the service itself outlives it (status). */
    private fun ensureSpeed() {
        if (src != null || !HudLink.speedOn.value) return
        val s = SpeedSource(applicationContext) { kmh ->
            HudLink.speedKmh.value = kmh
            HudLink.sendFrame(
                HudProtocol.buildPacket(HudCommands.setSpeed(kmh, true), HudLink.activeProfile),
            )
        }
        if (s.start()) src = s
    }

    private fun stopSpeed() {
        src?.stop()
        src = null
        HudLink.speedKmh.value = null
    }

    /** Re-run startForeground with the current status (see companion.repost). */
    private fun repostNow() {
        if (startForegroundCompat(buildNotification(currentStatus()), "repost")) {
            Log.i(TAG, "repost: FGS notification re-posted (permission granted mid-session?)")
        }
    }

    /**
     * startForeground with the right overload per API level: the 3-arg form with a
     * foregroundServiceType only exists on API 29+; below 29 the 2-arg form is the only
     * one (field notes). Any refusal (permission gone mid-flight, background-start
     * restrictions on some OEM builds) is logged and reported as false instead of
     * crashing the process.
     */
    private fun startForegroundCompat(notification: Notification, why: String): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        }.onFailure {
            Log.w(TAG, "startForeground refused ($why)", it)
        }.isSuccess

    override fun onDestroy() {
        instance = null
        statusJob?.cancel()
        speedJob?.cancel()
        speedKeepAliveJob?.cancel()
        stopSpeed()
        // Belt and braces: no stop path (kill, toggle-off, watchdog) should ever
        // leave the status notification lingering in the shade.
        nm.cancel(NOTIF_ID)
        super.onDestroy()
    }

    private fun currentStatus(): String = buildStatus(
        HudLink.connection.value, HudLink.navActive.value,
        NavParser.state.value, HudLink.speedKmh.value,
    )

    /**
     * One-line windshield-free status for the notification. Uses stable localized phases
     * instead of HudLink's raw retry counters, so the shade no longer re-posts/reshuffles
     * every retry tick (1.3.6) and is translated EN/PL/DE.
     */
    private fun buildStatus(conn: String, nav: Boolean, navState: NavState?, speed: Int?): String {
        val base = when (linkPhase(conn)) {
            LinkPhase.CONNECTED -> {
                val summary = navSummary(navState)
                when {
                    nav && summary.isNotEmpty() -> loc().getString(R.string.notif_status_navigating_summary, summary)
                    nav -> loc().getString(R.string.notif_status_navigating)
                    else -> loc().getString(R.string.notif_status_connected_idle)
                }
            }
            LinkPhase.CONNECTING -> loc().getString(R.string.home_status_connecting)
            LinkPhase.DISCONNECTED -> loc().getString(R.string.home_status_disconnected)
            LinkPhase.BLUETOOTH_OFF -> loc().getString(R.string.home_status_bt_off)
            LinkPhase.BT_PERMISSION -> loc().getString(R.string.home_status_bt_permission)
            LinkPhase.UNREACHABLE -> loc().getString(R.string.home_status_unreachable)
        }
        return if (speed != null) "$base · ${speed} km/h" else base
    }

    /** Context localized to the in-app language (falls back to the service/system locale). */
    private fun loc(): Context = AppLanguage.wrap(this)

    /** Localized "350 m · 5 min left" fragment (km/h remains universal). */
    private fun navSummary(state: NavState?): String {
        val parts = mutableListOf<String>()
        state?.distanceM?.let { d ->
            parts += if (d >= 1000) {
                loc().getString(R.string.distance_km, d / 1000f)
            } else {
                loc().getString(R.string.distance_m, d)
            }
        }
        state?.remainMin?.let { parts += loc().getString(R.string.nav_summary_min_left, it) }
        return parts.joinToString(" · ")
    }

    private fun buildNotification(text: String): Notification {
        val stopPi = PendingIntent.getService(
            this, 1,
            Intent(this, HudService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        // Tapping the status notification opens the app (field notes: there was
        // no contentIntent, so the only interaction was the destructive Stop action).
        val contentPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(loc().getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setSmallIcon(R.drawable.ic_stat_hudlink)
            .setColor(0xFF7CF2B0.toInt())
            .setContentIntent(contentPi)
            .addAction(0, loc().getString(R.string.notif_action_stop), stopPi)
            // No delete intent: an ongoing notification can't be swiped anyway, and a
            // stray system cancel shouldn't be read as a kill request. The Stop button
            // is the one explicit exit.
            .build()
    }

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0

    companion object {
        private const val CHANNEL = "hudlink"
        private const val NOTIF_ID = 1
        private const val ACTION_STOP = "com.meow.garminhudlink.STOP"
        private const val TAG = "HudService"
        private const val SPEED_KEEPALIVE_MS = 4_000L

        /** Live instance so the UI can re-run startForeground once POST_NOTIFICATIONS
         *  arrives mid-session: a post suppressed while the permission was denied does
         *  not resurrect on its own (A16 field report 2026-12-15). */
        private var instance: HudService? = null

        /** Re-post the FGS status notification. No-op when the service isn't running. */
        fun repost(ctx: Context) {
            instance?.let { it.repostNow() }
        }

        fun start(ctx: Context) {
            // Android 14+ rejects startForeground(type=location) with a SecurityException
            // when no location permission is held — and an uncaught one kills the app
            // at startup (field-proven on Android 16 / ColorOS). Without the
            // permission there is no GPS speed anyway; the permission card and the
            // speed toggle lead the user through granting.
            val granted = ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.ACCESS_FINE_LOCATION,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) {
                android.util.Log.w(TAG, "start skipped: no location permission; FGS location type would crash")
                return
            }
            // startForegroundService can throw ForegroundServiceStartNotAllowedException
            // (API 31+, a RuntimeException) when the app is in the background and no FGS
            // is running yet — e.g. a background connect retry. SecurityException and
            // IllegalStateException are RuntimeExceptions too. Never let this crash the
            // connect/retry coroutine; the next foreground action starts the service.
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, HudService::class.java))
            } catch (e: RuntimeException) {
                Log.w(
                    TAG,
                    "startForegroundService refused (${e.javaClass.simpleName}): ${e.message}",
                    e,
                )
            }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, HudService::class.java))
        }
    }
}
