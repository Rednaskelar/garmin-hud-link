package com.meow.garminhudlink.bt

import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.meow.garminhudlink.AppSession
import com.meow.garminhudlink.HudService
import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.hud.HudCommands
import com.meow.garminhudlink.hud.HudOutType
import com.meow.garminhudlink.hud.HudProtocol
import com.meow.garminhudlink.hud.HudProfile
import com.meow.garminhudlink.hud.HudUnits
import com.meow.garminhudlink.nav.NavParser
import com.meow.garminhudlink.nav.ManeuverKind
import com.meow.garminhudlink.nav.NavDumper
import com.meow.garminhudlink.nav.NavState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * M2: the single owner of the HUD Bluetooth link + the keep-alive pump.
 *
 * The HUD+ auto-clears ALL fields ~7 s after the last packet (M0, measured), so while a
 * navigation is live we re-push the current [NavState] every 4 s, staggered ~120 ms apart
 * (three packets per 4 s stays far under the 6-packets-per-second window).
 *
 * Road-B additions (2026-12-13):
 *  - **reconnect on drop**: a failed write marks the link lost and retries the saved
 *    device (8 s wait + 4 s settle, up to 45 tries ≈ 9 min) instead of waiting for a
 *    manual tap;
 *  - **auto-reconnect on app start** is driven by ReconViewModel reading [HudPrefs];
 *  - **idle cat cycle**: when no navigation is live, the text field cycles MEOW ↔ MRRR
 *    as a windshield screensaver (toggleable, default on).
 *
 * Lives in a singleton so the notification-listener service can push state without the
 * UI being alive.
 */
object HudLink {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Serializes connection-state transitions: connect/disconnect/link-lost/retry arming
     * run on Main, IO coroutines and (now) NavDumper's worker, so the "is this still the
     * live session?" checks and the state they guard must be updated atomically.
     */
    private val linkLock = Any()

    @Volatile
    private var sink: BtHudSink? = null

    /**
     * Always-on packet recorder (filesDir/hud-packets.log, shipped in the recon export).
     * Set by ReconViewModel; was never wired before 2026-12-14, which is why every export
     * so far — including the tester's German-drive zip — arrived without a packet log.
     */
    @Volatile
    var packetLog: LoggingHudSink? = null
    @Volatile
    private var appCtx: Context? = null

    /** Hand the app context over at UI start. Previously only connect() set it, so
     *  asset reads (cat clips) were dead before the first link — the Meow test
     *  button silently did nothing on a fresh install (field-proven, tester's phone). */
    fun adopt(ctx: Context) {
        appCtx = ctx.applicationContext
    }
    @Volatile
    private var savedAddr: String? = null
    @Volatile
    private var savedName: String? = null

    /**
     * Connect-session generation. connect()/disconnect()/link-loss bump it; an attempt
     * (or a late result) whose generation is no longer [connectGen] is stale and must not
     * touch the link state, arm a retry loop, or pull the user back online after a manual
     * Disconnect (field notes).
     */
    @Volatile
    private var connectGen: Long = 0L

    /** True from a manual disconnect() until the next explicit connect(). */
    @Volatile
    private var manualDisconnect: Boolean = false

    val connection = MutableStateFlow("disconnected")
    val connected = MutableStateFlow(false)
    val enabled = MutableStateFlow(true)
    val catMode = MutableStateFlow(false)
    /** MEOW/MRRR cycle sub-switch; only runs when the Cat mode master is on. */
    val catWords = MutableStateFlow(true)
    /** Fake 9:99 clock in cat mode (off by default; 1.3 field feedback). */
    val catNineLives = MutableStateFlow(false)

    /** Plain-HUD VFD font lacks M (2026-12-13, hud user report) → M-free cat words. */
    val catNoM = MutableStateFlow(false)

    /** Welcome / work message on nav start — Cat corner switch; off = straight to
     *  distance like a boring adult car. */
    val catGreeting = MutableStateFlow(true)

    @Volatile
    private var keepAlive: Job? = null
    @Volatile
    private var idleClearJob: Job? = null
    @Volatile
    private var catJob: Job? = null
    @Volatile
    private var retryJob: Job? = null
    @Volatile
    private var greetJob: Job? = null
    @Volatile
    private var probeJob: Job? = null
    @Volatile
    private var suppressJob: Job? = null
    @Volatile
    private var greetingUntil = 0L
    @Volatile
    private var displayReadyAt = 0L
    @Volatile
    private var shutdownJob: Job? = null

    /**
     * Last merged nav state (null = navigation not live). Written from Main (NavDumper
     * posts parsed states there, UI sim-nav runs there) and read by IO coroutines
     * (greeting/keep-alive/cat cycles), hence volatile.
     */
    @Volatile
    private var last: NavState? = null
    /** Timestamp of the last nav state from NavDumper (even an identical re-post). */
    @Volatile
    private var lastNavAt = 0L
    @Volatile
    private var staleHoldLogged = false

    /** Live GPS speed (km/h) — owned by HudService, surfaced to the UI. */
    val speedKmh = MutableStateFlow<Int?>(null)

    /** Mirrored "speed from GPS" toggle; HudService owns the actual GPS + lifecycle. */
    val speedOn = MutableStateFlow(false)

    /** Live nav on/off + one-line summary, surfaced on the foreground-service status. */
    val navActive = MutableStateFlow(false)
    val navSummary = MutableStateFlow("")

    /** Time field shows the ETA clock instead of remaining time (persisted in prefs). */
    val etaMode = MutableStateFlow(false)

    /**
     * Wire profile every frame is built with (set by the VM). Written on Main, read by
     * IO coroutines (frame/put/packet log), hence volatile. frame() used to hardcode
     * HudProfile.DEFAULT, so non-default profiles got mixed framing on the wire
     * (field notes).
     */
    @Volatile
    var activeProfile: HudProfile = HudProfile.DEFAULT

    /** Address of the device the current link (or last connect attempt) targets. */
    val connectedAddr: String? get() = savedAddr

    private const val KEEP_ALIVE_MS = 4_000L
    /** Idle (no nav, no cat words) blank refresh: keeps the HUD out of its "____" idle
     *  screen without showing stale nav or cat content (user report 2026-12-17). */
    private const val IDLE_KEEPALIVE_MS = 4_000L
    /** If Maps stops posting nav updates for this long, check whether the navigation
     *  notification is still active. Quiet Maps at a red light or on a motorway is NOT
     *  end-of-route; only a notification that is actually gone ends the route. The grace
     *  period avoids a binder/notification race right after the last update. */
    private const val NAV_STALE_MS = 10_000L
    private const val STAGGER_MS = 120L
    /** How long the Setup/onboarding test arrow stays up before an explicit clear. */
    private const val TEST_PROBE_HOLD_MS = 5_000L

    /**
     * Initial connect retry cadence: 28 tries × 20 s ≈ 9 min 20 s, which leaves room for
     * the "still no HUD" message to land before the 10-minute watchdog kills the app.
     * (The old 90 × 20 s = 30 min loop could never finish — field notes.)
     */
    private const val CONNECT_RETRY_MS = 20_000L
    private const val INITIAL_RETRY_MAX = 28

    /**
     * Link-lost reconnect cadence: 8 s wait + 4 s settle ≈ 12 s per try; 45 tries ≈ 9 min,
     * so "reconnect gave up" is reachable before the same 10-minute watchdog. (The old
     * 60 × 12 s = 12 min loop never reached its gave-up branch.)
     */
    private const val RETRY_MS = 8_000L
    private const val RETRY_SETTLE_MS = 4_000L
    private const val RECONNECT_RETRY_MAX = 45

    private const val GREET_MS = 5_600L
    private const val GREET_WORD_MS = 1_400L

    /** After (re)connect the HUD may still be running its own boot/pairing screen —
     *  its "OK" fights anything we send. Hold all display writes for this long. */
    private const val BOOT_GRACE_MS = 4_500L

    /** No link for this long → stop the foreground service, GPS and retries
     *  ("shut itself off when disconnected"). */
    private const val DISCONNECT_SHUTDOWN_MS = 10 * 60_000L

    fun connect(ctx: Context, addr: String, name: String?) {
        appCtx = ctx.applicationContext
        val gen = synchronized(linkLock) {
            savedAddr = addr
            savedName = name
            manualDisconnect = false
            connectGen += 1
            // An explicit Connect supersedes any waiting retry loop and pauses the
            // watchdog while the attempt is in flight (a failed attempt re-arms it).
            retryJob?.cancel()
            retryJob = null
            shutdownJob?.cancel()
            shutdownJob = null
            connection.value = "connecting…"
            connectGen
        }
        scope.launch {
            val ok = attemptConnect(gen, addr, name)
            if (ok) return@launch
            synchronized(linkLock) {
                if (gen != connectGen || manualDisconnect) return@launch
                // Failure while this is still the live session: arm the
                // wait-for-ignition retry loop and the 10-minute watchdog.
                startConnectRetryLocked(gen)
                scheduleDisconnectShutdown()
            }
        }
    }

    /**
     * One connection attempt for session [gen]. Sets the user-facing failure message
     * itself; the caller decides whether to arm a retry loop. Returns true only when the
     * link is established and [gen] is still the live session.
     */
    private suspend fun attemptConnect(
        gen: Long,
        addr: String,
        name: String?,
        retryNote: String = "every 20 s",
    ): Boolean {
        val ctx = appCtx ?: return false
        if (!isCurrentSession(gen)) return false
        val adapter = runCatching {
            (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        }.getOrNull()
        if (adapter == null || !adapter.isEnabled) {
            if (isCurrentSession(gen)) connection.value = "Bluetooth off — retrying $retryNote…"
            return false
        }
        val device = runCatching { adapter.getRemoteDevice(addr) }.getOrNull()
        if (device == null) {
            if (isCurrentSession(gen)) connection.value = "HUD not found — retrying $retryNote…"
            return false
        }
        val s = BtHudSink(device, "BT")
        val result = try {
            s.connect()
        } catch (e: CancellationException) {
            // A manual Connect/Disconnect cancelled this retry/attempt while the RFCOMM
            // socket was opening: close the socket before unwinding (field notes).
            s.close()
            throw e
        }
        if (result.isFailure) {
            s.close()
            val e = result.exceptionOrNull()
            if (isCurrentSession(gen)) {
                // Never surface raw exception text: the HUD may simply be off
                // (app opened before the car). Keep knocking instead.
                connection.value = if (e is SecurityException) {
                    "missing Bluetooth permission — grant Nearby-devices, retry follows"
                } else {
                    "HUD not reachable (off? out of range?) — retrying $retryNote…"
                }
            }
            return false
        }
        // Apply the result only if this attempt is still the live session: a manual
        // Disconnect may have landed while the RFCOMM socket was opening. Otherwise the
        // late success would resurrect the link the user just turned off.
        val applied = synchronized(linkLock) {
            if (gen != connectGen || manualDisconnect) {
                false
            } else {
                sink?.close()
                sink = s
                connected.value = true
                shutdownJob?.cancel()
                shutdownJob = null
                // Publish the connected state under the same lock as the socket swap, so
                // a racing Disconnect() cannot be overwritten with "connected" afterwards.
                connection.value = "connected — ${name ?: addr}"
                displayReadyAt = System.currentTimeMillis() + BOOT_GRACE_MS
                true
            }
        }
        if (!applied) {
            s.close()
            return false
        }
        // A manual Disconnect may have landed between applying the socket and the side
        // effects below; don't start the service/greeting/cat for a dead session.
        if (!isCurrentSession(gen)) return false
        Log.i(TAG, "connected; boot grace ${BOOT_GRACE_MS}ms before first display write")
        // The status notification belongs to a driving session too, not just to the GPS
        // toggle — start it whenever the link lands (start() catches background refusals).
        HudService.start(ctx)
        playCatSound()
        HudPrefs(ctx).let { p ->
            p.lastAddr = addr
            p.lastName = name
        }
        if (last != null) startGreeting()
        // Cat mode is the master cat switch: when on and no route is live, the cat
        // screensaver takes over. When off, the HUD stays plain (1.3 field feedback).
        if (last == null && catMode.value && catWords.value) startCatCycle()
        startIdleKeepAlive()
        return true
    }

    /** True while [gen] is still the live session and the user has not disconnected. */
    private fun isCurrentSession(gen: Long): Boolean =
        synchronized(linkLock) { gen == connectGen && !manualDisconnect }

    /**
     * Arm the initial-connect wait loop. Caller must hold [linkLock]. Only one retry
     * loop may exist at a time; a manual Connect or disconnect cancels it.
     */
    private fun startConnectRetryLocked(gen: Long) {
        if (gen != connectGen || manualDisconnect) return
        if (retryJob?.isActive == true) return
        retryJob = scope.launch { runInitialRetry(gen) }
    }

    /**
     * Startup/connect retry loop: the driver may open the app before the ignition is on,
     * so a failed connect is not an error — it's a wait state. Knock every 20 s, up to
     * [INITIAL_RETRY_MAX] (28) tries ≈ 9 min 20 s, so the gave-up message is reachable
     * before the 10-minute watchdog shuts the app down (field notes; the old
     * 90 × 20 s = 30 min count could never be reached). A manual Connect or disconnect
     * cancels it.
     */
    private suspend fun runInitialRetry(gen: Long) {
        var attempts = 0
        while (isCurrentSession(gen) && !connected.value && attempts < INITIAL_RETRY_MAX) {
            delay(CONNECT_RETRY_MS)
            if (!isCurrentSession(gen) || connected.value) break
            attempts++
            connection.value = "HUD not reachable — retry $attempts/$INITIAL_RETRY_MAX (every 20 s)…"
            val ctx = appCtx ?: break
            val addr = savedAddr ?: break
            attemptConnect(gen, addr, savedName)
        }
        if (isCurrentSession(gen) && !connected.value) {
            connection.value = "still no HUD after $INITIAL_RETRY_MAX tries — tap Connect once the car runs"
        }
    }

    fun disconnect() {
        val oldSink: BtHudSink?
        synchronized(linkLock) {
            // Mark the session stale and user-disconnected BEFORE closing anything: an
            // in-flight write failure or a connect that lands late will see this and
            // must not call onLinkLost()/start a retry loop after a manual Disconnect
            // (field notes).
            manualDisconnect = true
            connectGen += 1
            oldSink = sink
            sink = null
            connected.value = false
            connection.value = "disconnected"
            keepAlive?.cancel()
            keepAlive = null
            idleClearJob?.cancel()
            idleClearJob = null
            catJob?.cancel()
            catJob = null
            retryJob?.cancel()
            retryJob = null
            greetJob?.cancel()
            greetJob = null
            greetingUntil = 0
            probeJob?.cancel()
            probeJob = null
            suppressJob?.cancel()
            suppressJob = null
        }
        runCatching { oldSink?.close() }
        // Same 10-minute no-link watchdog as a failed connect/auto-retry.
        scheduleDisconnectShutdown()
    }

    /** Called by NavDumper/NavParser on every merged state; null = navigation ended. */
    fun onNavState(s: NavState?) {
        Log.i(
            TAG,
            "onNavState ${if (s == null) "NULL" else "live"} firstNav=${last == null} " +
                "angle=${s?.angle} type=${s?.type} dist=${s?.distanceM} eta=${s?.etaClock}",
        )
        // Idempotent end-of-nav: Maps can remove/re-post its notification more than once,
        // and NavDumper may forward a removal after a process restart. Repeated nulls
        // must not re-clear the HUD (3 frames each) or restart the idle cat cycle
        // (field notes).
        if (s != null && !isDisplayable(s)) {
            // Arrival wording / clear-only state has nothing to paint; treating it as the
            // end of nav avoids a blank direction frame being re-sent by the keep-alive
            // every 4 s (user report 2026-12-17: "displays ____").
            Log.i(TAG, "onNavState non-displayable (arrival/clear) — treating as ended")
            onNavState(null)
            return
        }
        if (s == null) {
            lastNavAt = 0L
            staleHoldLogged = false
        } else {
            lastNavAt = System.currentTimeMillis()
            staleHoldLogged = false
        }
        if (s == null && last == null) {
            navActive.value = false
            navSummary.value = ""
            return
        }
        // Identical re-post (Maps re-posts every 0.3–4 s in pairs) — skip the push;
        // the keep-alive loop refreshes the display independently. Cat mode (master)
        // survives nav; only the cat cycle pauses while a route is live.
        if (s != null && last != null && s.sameContent(last)) return
        catJob?.cancel()
        catJob = null
        // Compute BEFORE reassigning last — otherwise firstNav is always false and the
        // nav-start greeting never fires (2026-12-13 trace-proven bug).
        val firstNav = s != null && last == null
        last = s
        navActive.value = s != null
        navSummary.value = s?.let { st ->
            val parts = mutableListOf<String>()
            st.distanceM?.let { d ->
                parts += if (d >= 1000) "%.1f km".format(d / 1000.0) else "${d} m"
            }
            st.remainMin?.let { parts += "${it} min left" }
            if (parts.isEmpty()) "nav live" else parts.joinToString(" · ")
        } ?: ""
        if (s == null) {
            // Nav ended: the greeting must not keep cycling or re-push the captured old
            // state after the clear frames (field notes stale-greeting race).
            greetJob?.cancel()
            greetJob = null
            greetingUntil = 0
            keepAlive?.cancel()
            keepAlive = null
            scope.launch { clearAll() }
            // no information on the HUD → cat screensaver, but only when cat mode is on
            if (catMode.value && catWords.value) startCatCycle()
        } else {
            // A live route owns the display now: cancel any test-probe clear timer so it
            // cannot wipe a real maneuver five seconds in.
            probeJob?.cancel()
            probeJob = null
            scope.launch { push(s) }
            startKeepAlive()
            if (firstNav && catGreeting.value) startGreeting()
        }
    }

    /** True when a state has something visible for the HUD (arrow, distance or time). */
    private fun isDisplayable(s: NavState): Boolean {
        // Explicit arrival wording ("Jesteś na miejscu") clears the arrow and distance;
        // a leftover 0-min subText must not keep a 0:00 frame alive every 4 s.
        if (s.kind == ManeuverKind.ARRIVE && s.type == HudOutType.OFF) return false
        val arrow = s.angle != null &&
            !(s.angle == HudAngle.AS_DIRECTION && s.type == HudOutType.OFF)
        return arrow || s.distanceM != null || s.remainMin != null ||
            (etaMode.value && s.etaClock != null)
    }

    /**
     * Nav-start greeting: cycle a cute 4-glyph phrase in the text field for ~5.6 s while
     * direction/time keep flowing, then hand the field back to distance. M-capable units
     * get "ME WORK NOW MEOW"; no-M (plain HUD) units get "NEKO WORK NOW PRRR" — both use
     * only hardware-confirmed letters for their font.
     *
     * Always reads the CURRENT [last] state (never a captured first-nav snapshot) and
     * bails out at every await if navigation ended meanwhile, so a stale distance/arrow is
     * never written after the end-of-nav clear (field notes).
     */
    private fun startGreeting() {
        // Cat mode is the master switch for cat output; OFF means no greeting either.
        if (!catMode.value || !catGreeting.value) return
        greetingUntil = System.currentTimeMillis() + GREET_MS
        Log.i(TAG, "startGreeting window=${GREET_MS}ms connected=${connected.value}")
        greetJob?.cancel()
        greetJob = scope.launch {
            // Nav can start before the HUD link exists (app launch, retry loop):
            // wait for the link instead of spending greeting words into the void.
            val deadline = System.currentTimeMillis() + 30_000
            while (!connected.value && System.currentTimeMillis() < deadline) delay(300)
            if (!connected.value) {
                Log.w(TAG, "startGreeting gave up: not connected")
                return@launch
            }
            if (last == null) {
                Log.i(TAG, "startGreeting cancelled: nav ended before greeting started")
                return@launch
            }
            // Let the HUD finish its own boot/pairing screen FIRST, then open the
            // greeting window — otherwise the boot grace eats the greeting itself
            // (trace-proven: window opened at connect, first word landed at +5.2 s
            // of a 5.6 s window, cycle died after one word).
            val grace = displayReadyAt - System.currentTimeMillis()
            if (grace > 0) {
                Log.i(TAG, "greeting waits ${grace}ms of boot grace first")
                delay(grace)
            }
            // Re-check after the grace window: nav may have ended meanwhile, or a newer
            // maneuver may have arrived. Push the current state, not the captured one.
            val current = last
            if (current == null) {
                Log.i(TAG, "startGreeting cancelled: nav ended during boot grace")
                return@launch
            }
            greetingUntil = System.currentTimeMillis() + GREET_MS
            Log.i(TAG, "greeting window opens; push+cycle start")
            push(current)
            delay(500)
            if (last == null) return@launch
            greetCycle()
            Log.i(TAG, "greeting cycle done, hand back to nav")
            last?.let { push(it) }
        }
    }

    private suspend fun greetCycle() {
        val words = if (catNoM.value) {
            listOf("NEKO", "WORK", "NOW ", "PRRR")
        } else {
            listOf("ME  ", "WORK", "NOW ", "MEOW")
        }
        var i = 0
        while (last != null && System.currentTimeMillis() < greetingUntil) {
            // Re-check right before each write: the nav end clears the fields and the
            // greeting must not paint a word over the cleared display.
            if (last == null) return
            val w = words[i % words.size]
            Log.i(TAG, "greet word[$i]='$w'")
            // The first write right after (re)connect can be swallowed by the stack;
            // retry once so the opening word actually lands on the windshield.
            val packet = frame(HudCommands.alphabet(w[0], w[1], w[2], w[3]))
            if (!put(packet)) {
                delay(250)
                put(packet)
            }
            i++
            delay(GREET_WORD_MS)
        }
    }

    private fun startCatCycle() {
        if (!catMode.value || !catWords.value || last != null) return
        if (catJob?.isActive == true) return
        catJob = scope.launch { catCycle() }
    }

    /** Silence the cat cycle for [ms] — probes/sweeps overwrite the text field. */
    fun suppressCatFor(ms: Long) {
        catJob?.cancel()
        catJob = null
        suppressJob?.cancel()
        suppressJob = scope.launch {
            delay(ms)
            if (last == null && catMode.value && catWords.value) startCatCycle()
        }
    }

    private fun startKeepAlive() {
        if (keepAlive?.isActive == true) return
        keepAlive = scope.launch {
            while (isActive) {
                delay(KEEP_ALIVE_MS)
                val current = last ?: break
                if (!navActive.value) break
                val seenNavAt = lastNavAt
                if (System.currentTimeMillis() - seenNavAt > NAV_STALE_MS) {
                    // A fresh nav update may have landed while we were deciding; never
                    // clear the new route.
                    if (lastNavAt != seenNavAt) continue
                    if (NavDumper.isNavNotificationActive()) {
                        // Maps is still showing the navigation notification, it just has
                        // not re-posted: red light / steady motorway speed can leave
                        // 20–80 s gaps. Hold the last valid state and keep refreshing the
                        // HUD instead of dropping into cat/idle (2026-12-20 field report).
                        if (!staleHoldLogged) {
                            Log.i(TAG, "nav updates quiet >${NAV_STALE_MS}ms — notification still active, holding last state")
                            staleHoldLogged = true
                        }
                    } else {
                        // Notification is gone and no removal reached us. Clear the HUD;
                        // cat/idle resumes only through the normal end-of-nav path.
                        if (lastNavAt != seenNavAt) continue
                        Log.i(TAG, "nav updates stale ${NAV_STALE_MS}ms and notification gone — treating as ended")
                        onNavState(null)
                        break
                    }
                }
                push(current)
            }
        }
    }

    /**
     * While the HUD is connected with no route and no MEOW/MRRR cycle, send a cleared
     * face every 4 s. The Garmin HUD drops to an idle "____" screen after ~7 s without
     * packets; pure silence is therefore wrong for the no-cat/no-nav state (user
     * clarification 2026-12-17: "there has to be injection, otherwise it shows ____").
     * Cleared frames show nothing while keeping the display awake. Skipped while a nav
     * route, cat cycle, greeting, test probe or font sweep owns the display.
     */
    private fun startIdleKeepAlive() {
        if (idleClearJob?.isActive == true) return
        idleClearJob = scope.launch {
            while (isActive) {
                delay(IDLE_KEEPALIVE_MS)
                if (!connected.value || !enabled.value) continue
                if (last != null) continue
                if (greetJob?.isActive == true ||
                    probeJob?.isActive == true ||
                    suppressJob?.isActive == true
                ) {
                    continue
                }
                if (catMode.value && catWords.value) {
                    if (catJob?.isActive != true) startCatCycle()
                    continue
                }
                clearAll()
            }
        }
    }

    /** Raw framed-packet passthrough (matrix / raw-send / font probes / speed). */
    fun sendFrame(frame: ByteArray) {
        scope.launch { put(frame) }
    }

    /**
     * Setup/onboarding probe: right-turn arrow + 300 m for ~5 s, then explicitly clear
     * direction/distance/time instead of relying on the HUD's own timeout (the test arrow
     * used to sit on the display indefinitely). Skipped if a real route starts in the
     * meantime; the cat screen resumes after the clear only when cat mode is on.
     */
    fun sendTestProbe(): Boolean {
        if (!enabled.value || !connected.value) return false
        probeJob?.cancel()
        // Keep the cat cycle from overwriting the probe while it is up; after the clear we
        // restart it ourselves when cat mode is on.
        suppressCatFor(TEST_PROBE_HOLD_MS + 1_500)
        probeJob = scope.launch {
            put(frame(HudCommands.direction(HudAngle.RIGHT)))
            delay(250)
            put(frame(HudCommands.distance(300f, HudUnits.METRES)))
            delay(TEST_PROBE_HOLD_MS)
            if (last == null && connected.value) {
                clearAll()
                if (catMode.value && catWords.value) startCatCycle()
                Log.i(TAG, "test probe cleared after ${TEST_PROBE_HOLD_MS}ms")
            }
        }
        return true
    }

    /**
     * Cat mode is the master cat switch (1.3): when ON and no route is live, the HUD
     * cycles **MEOW** / **MRRR**; the optional 9:99 clock is a separate switch (default
     * off). When OFF, no cat text/greeting/9:99 is emitted. A live route keeps the HUD,
     * and the cat screen resumes automatically when the route ends.
     *
     * Hardware-confirmed font (M0 round 4 + 2026-12-13 probes): {A,C,E,I,K,M,P,R,O,W,N};
     * Y and everything outside that set renders blank ("NYAA" came back without its Y).
     * NOTE: alphabet and distance share the 0x03 display field (user-observed: MEME
     * overwritten by "999 m" 120 ms later), so cat mode never sends distance while text
     * is live.
     */
    fun catModeOn() {
        catMode.value = true
        // Turning cat mode on during a probe cancels the probe instead of letting its
        // delayed clear wipe the cat screen.
        probeJob?.cancel()
        probeJob = null
        suppressJob?.cancel()
        suppressJob = null
        greetJob?.cancel()
        greetJob = null
        greetingUntil = 0
        if (last == null) {
            keepAlive?.cancel()
            keepAlive = null
            // Clear any leftover arrow/distance/9:99 from a probe or previous screen
            // before the cat words take over (one coroutine, so the clear cannot land
            // after the first 9:99 frame).
            catJob?.cancel()
            catJob = scope.launch {
                clearAll()
                if (catWords.value) catCycle()
            }
        }
    }

    /** Leave cat mode: stop all cat output. With no route the HUD is cleared; with a
     *  route the nav frames keep running. */
    fun catModeOff() {
        catMode.value = false
        catJob?.cancel()
        catJob = null
        probeJob?.cancel()
        probeJob = null
        suppressJob?.cancel()
        suppressJob = null
        greetJob?.cancel()
        greetJob = null
        greetingUntil = 0
        if (last == null) {
            scope.launch { clearAll() }
        } else {
            startKeepAlive()
        }
    }

    /** Turning the optional 9:99 clock off mid-cat-mode must actually blank the time. */
    fun clearCatTime() {
        if (!catMode.value || last != null) return
        scope.launch { put(frame(HudCommands.clearTimeFull())) }
    }

    /**
     * MEOW/MRRR sub-switch. Turning it off stops the word (and optional 9:99) cycle and
     * clears the idle HUD; greeting/connect sounds still follow the master + their own
     * switches. Turning it on starts the cycle again when Cat mode is on and no route is
     * live.
     */
    fun setCatWords(on: Boolean) {
        if (catWords.value == on) return
        catWords.value = on
        if (!on) {
            catJob?.cancel()
            catJob = null
            if (catMode.value && last == null) scope.launch { clearAll() }
        } else if (catMode.value && last == null) {
            startCatCycle()
        }
    }

    private suspend fun catCycle() {
        var flip = false
        while (true) {
            val active = catMode.value && catWords.value && last == null
            if (!active) return
            val words = if (catNoM.value) listOf("NEKO", "PRRR") else listOf("MEOW", "MRRR")
            val word = words[if (flip) 1 else 0]
            put(frame(HudCommands.alphabet(word[0], word[1], word[2], word[3])))
            if (catNineLives.value) {
                delay(150)
                put(frame(HudCommands.remainTime(9, 99, false)))
            }
            delay(2_850)
            flip = !flip
        }
    }

    private suspend fun push(s: NavState) {
        if (!enabled.value) return
        // Nav may have ended between scheduling this push and running it: never write a
        // captured pre-end state over the end-of-nav clear frames (field notes).
        if (last == null) return
        if (s.angle != null) {
            put(frame(HudCommands.direction(s.angle, s.type, s.rbExit ?: HudAngle.AS_DIRECTION)))
            delay(STAGGER_MS)
        }
        if (last == null) return
        // During the greeting window the text field belongs to the greeting; distance
        // (same 0x03 field) waits until it ends, direction/time keep flowing.
        s.distanceM?.let { d ->
            if (System.currentTimeMillis() >= greetingUntil) {
                Log.i(TAG, "push distance=${d} (gate open)")
                val payload = if (d >= 1000) {
                    HudCommands.distance(d / 1000f, HudUnits.KILOMETRES)
                } else {
                    HudCommands.distance(d.toFloat(), HudUnits.METRES)
                }
                put(frame(payload))
                delay(STAGGER_MS)
            } else {
                Log.i(TAG, "push distance=${d} GATED (until +${greetingUntil - System.currentTimeMillis()}ms)")
            }
        }
        if (last == null) return
        // Time field: ETA clock mode ("18:26") when the switch is on and Maps gave us
        // an arrival time; otherwise remaining time ("1:39") as before.
        val clock = if (etaMode.value) NavParser.parseEtaClock(s.etaClock) else null
        if (clock != null) {
            put(frame(HudCommands.setTime(clock.first, clock.second, true, false, true, true)))
        } else {
            s.remainMin?.let { m -> put(frame(HudCommands.remainTime(m / 60, m % 60, false))) }
        }
    }

    private suspend fun clearAll() {
        put(frame(HudCommands.direction(HudAngle.AS_DIRECTION, HudOutType.OFF)))
        delay(STAGGER_MS)
        put(frame(HudCommands.clearDistance()))
        delay(STAGGER_MS)
        put(frame(HudCommands.clearTimeFull()))
    }

    /** Write one frame; a failed write on a live link triggers the reconnect loop.
     *  During the post-connect boot grace the write is held (not dropped) so the
     *  HUD's own boot screen finishes before we paint anything. */
    private suspend fun put(frame: ByteArray): Boolean {
        // "Send to HUD when connected" gates every writer, including cat cycles, greetings,
        // clear frames and GPS speed — not just push() (field notes).
        if (!enabled.value) return false
        if (sink == null) return false
        val hold = displayReadyAt - System.currentTimeMillis()
        if (hold > 0) {
            Log.i(TAG, "put held ${hold}ms (HUD boot grace)")
            delay(hold.coerceAtMost(8_000L))
        }
        // Re-read after the grace wait: the link may have been replaced or closed while
        // we were waiting; writing to the current sink avoids a false link-loss.
        val s = sink ?: return false
        val ok = try {
            s.write(frame)
        } catch (e: CancellationException) {
            // A cancelled keep-alive/cat/greeting write is not a link failure: rethrow so
            // the job unwinds instead of triggering onLinkLost()/reconnect.
            throw e
        } catch (_: Throwable) {
            false
        }
        packetLog?.record("tx", frame, activeProfile.label)
        if (!ok) onLinkLost(s)
        return ok
    }

    /**
     * Link dropped mid-session: retry the saved device instead of dying silently.
     *
     * A failure only counts as "link lost" when [from] is still the live sink and the
     * user has not manually disconnected — an in-flight write that fails while the user
     * taps Disconnect must not pull the link back up (field notes). The loop runs
     * ~12 s per try (8 s wait + 4 s settle) for up to [RECONNECT_RETRY_MAX] (45) tries
     * ≈ 9 min, so the gave-up message lands before the 10-minute watchdog (the old
     * 60 × 12 s count was unreachable).
     */
    private fun onLinkLost(from: BtHudSink) {
        synchronized(linkLock) {
            if (manualDisconnect || sink !== from) return
            connected.value = false
            connection.value = "link lost — retrying…"
            runCatching { from.close() }
            sink = null
            connectGen += 1
            val gen = connectGen
            if (retryJob?.isActive != true) {
                retryJob = scope.launch { runReconnectRetry(gen) }
            }
            scheduleDisconnectShutdown()
        }
    }

    /**
     * Reconnect loop after an unexpected link loss. Every iteration: wait 8 s, attempt a
     * connect, then settle 4 s before re-checking (≈ 12 s per try). 45 tries ≈ 9 min, so
     * "reconnect gave up" is reachable before the 10-minute watchdog (field notes).
     */
    private suspend fun runReconnectRetry(gen: Long) {
        var attempts = 0
        while (isCurrentSession(gen) && !connected.value && attempts < RECONNECT_RETRY_MAX) {
            delay(RETRY_MS)
            if (!isCurrentSession(gen) || connected.value) break
            attempts++
            connection.value = "link lost — retry $attempts/$RECONNECT_RETRY_MAX (every 12 s)…"
            val ctx = appCtx ?: break
            val addr = savedAddr ?: break
            val ok = attemptConnect(gen, addr, savedName, retryNote = "every 12 s")
            if (ok || !isCurrentSession(gen)) break
            delay(RETRY_SETTLE_MS) // let the failed connect settle before re-checking
        }
        if (isCurrentSession(gen) && !connected.value) {
            connection.value = "reconnect gave up — tap Connect"
        }
    }

    /** Frames are built with the selected wire profile — not always DEFAULT (§5.1). */
    private fun frame(payload: ByteArray) = HudProtocol.buildPacket(payload, activeProfile)

    /**
     * "Shut itself off when disconnected": after 10 minutes without any link, stop the
     * foreground service (GPS + notification), cancel the retry loop, and park the
     * speed toggle off. Any successful connect cancels this watchdog.
     */
    /** KittyCatMeowMeow greeting: one random clip from assets/cat-sounds when the link
     *  lands, if the user flipped the switch. MediaPlayer lives on the main thread so its
     *  completion callback has a Looper to post to. */
    private fun playCatSound() {
        val ctx = appCtx ?: return
        if (!catMode.value) {
            catSoundStatus.value = "cat mode is off"
            return
        }
        val on = HudPrefs(ctx).catSounds
        Log.i(TAG, "connect: catSounds switch=$on")
        if (!on) {
            catSoundStatus.value = "switch is off — flip it in this card"
            return
        }
        playCatClip("connect")
    }

    /** In-app cat-sound diagnostic: result of the last attempt. Shown in the Live
     *  nav card so a phone without adb/logcat (the tester's) can still report why
     *  the meow did or didn't happen. */
    val catSoundStatus = MutableStateFlow<String?>(null)

    /** Live-nav entry for the "Meow test" button: plays a clip regardless of the switch. */
    fun playCatSoundNow() {
        Log.i(TAG, "manual meow test")
        playCatClip("manual")
    }

    private fun playCatClip(why: String) {
        val ctx = appCtx ?: return
        Handler(Looper.getMainLooper()).post {
            runCatching {
                // 96 kbps mono MP3s (ffmpeg-converted from the 44.1 kHz stereo WAVs):
                // 1.73 MB → 0.13 MB, indistinguishable for cat noises.
                val names = ctx.assets.list("cat-sounds")?.filter { it.endsWith(".mp3") }
                val pick = names?.randomOrNull()
                Log.i(TAG, "cat clip ($why): pick=$pick of ${names?.size ?: 0}")
                if (pick == null) {
                    catSoundStatus.value = "no clips found in assets ($why)"
                    return@post
                }
                // openFd wants the full asset path — assets.list() returns bare names.
                val afd = ctx.assets.openFd("cat-sounds/$pick")
                val player = android.media.MediaPlayer()
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                player.setOnCompletionListener { it.release() }
                player.setOnErrorListener { _, what, extra ->
                    catSoundStatus.value = "playback error what=$what extra=$extra"
                    player.release()
                    true
                }
                player.prepare()
                player.start()
                catSoundStatus.value = "playing $pick ($why)"
            }.onFailure {
                Log.w(TAG, "cat clip ($why) failed", it)
                catSoundStatus.value = "failed: ${it.javaClass.simpleName}: ${it.message}"
            }
        }
    }

    private fun scheduleDisconnectShutdown() {
        // Edge-triggered: arm ONCE per loss of link. The connect-retry loop knocks every
        // 20 s; re-arming on every failed knock pushed the deadline 10 min forward each
        // time, so the shutdown landed ~40 min in instead of 10 (field-proven 2026-12-14:
        // user had to kill the app manually). A successful connect cancels the job (above).
        synchronized(linkLock) {
            if (shutdownJob?.isActive == true) return
            shutdownJob = scope.launch {
                delay(DISCONNECT_SHUTDOWN_MS)
                if (!connected.value) {
                    Log.i(TAG, "no connection for 10 min — shutting the entire app down")
                    shutdownEntireApp()
                }
            }
        }
    }

    /**
     * Full self-shutdown: stop the service, finish every activity, then take the whole
     * process down with us. Used by the notification Stop button and the 10-minute
     * no-connection watchdog — "shut itself off", the entire app, not just a setting.
     */
    fun shutdownEntireApp() {
        Log.i(TAG, "shutdown entire app: service + activities + process")
        val oldSink: BtHudSink?
        synchronized(linkLock) {
            // Nothing may reconnect while we tear down (watchdog / notification Stop):
            // mark the session stale first, then cancel every loop and close the link.
            manualDisconnect = true
            connectGen += 1
            oldSink = sink
            sink = null
            connected.value = false
            keepAlive?.cancel()
            keepAlive = null
            idleClearJob?.cancel()
            idleClearJob = null
            catJob?.cancel()
            catJob = null
            retryJob?.cancel()
            retryJob = null
            greetJob?.cancel()
            greetJob = null
            greetingUntil = 0
            probeJob?.cancel()
            probeJob = null
            suppressJob?.cancel()
            suppressJob = null
            shutdownJob?.cancel()
            shutdownJob = null
        }
        runCatching { oldSink?.close() }
        appCtx?.let {
            HudService.stop(it)
            // Keep the system-re-bound NavDumper silent until the app is opened again.
            HudPrefs(it).shutDown = true
        }
        speedOn.value = false
        speedKmh.value = null
        AppSession.activities.forEach { runCatching { it.finish() } }
        // Give finish() a moment to run, then take the process down with us.
        Handler(Looper.getMainLooper()).postDelayed({
            Process.killProcess(Process.myPid())
            System.exit(0)
        }, 400)
    }

    private const val TAG = "HudLink"
}
