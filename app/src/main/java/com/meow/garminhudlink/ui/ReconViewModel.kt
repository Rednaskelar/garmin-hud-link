package com.meow.garminhudlink.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meow.garminhudlink.HudService
import com.meow.garminhudlink.R
import com.meow.garminhudlink.bt.BtDevice
import com.meow.garminhudlink.bt.BtScanner
import com.meow.garminhudlink.bt.HudLink
import com.meow.garminhudlink.bt.HudPrefs
import com.meow.garminhudlink.bt.LoggingHudSink
import com.meow.garminhudlink.dev.MockGps
import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.hud.HudCommands
import com.meow.garminhudlink.hud.HudProfile
import com.meow.garminhudlink.hud.HudProtocol
import com.meow.garminhudlink.hud.HudUnits
import com.meow.garminhudlink.nav.ManeuverRenderer
import com.meow.garminhudlink.nav.NavDumper
import com.meow.garminhudlink.nav.NavDumpRecord
import com.meow.garminhudlink.nav.NavParser
import com.meow.garminhudlink.nav.TemplateBank
import com.meow.garminhudlink.speed.SpeedSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Precise vs approximate vs missing location — drives the Permissions row and the
 *  GPS-speed toggle. Only a precise (FINE) grant enables GPS Doppler speed (§3.4). */
enum class LocationAccess { GRANTED, APPROXIMATE, MISSING }

class ReconViewModel(app: Application) : AndroidViewModel(app) {
    init {
        HudLink.adopt(app) // cat clips + prefs need a context before any connect exists
    }
    private val ctx = getApplication<Application>()
    val logging = LoggingHudSink(ctx)

    init {
        // Always wire the packet recorder into the link: diagnostics (packet log + dumps)
        // must stay reachable in release too through the Diagnostics card, which reads the
        // in-memory log and exports the on-disk stores. BuildConfig.DEV_TOOLS only gates the
        // heavy M0 dev UI/mock permission — it must not turn the recorder off.
        HudLink.packetLog = logging
        // Maps-update watcher #2: the listener bind can lag app launch, so also check
        // the template store's version stamp as soon as the UI opens.
        TemplateBank.refreshIfStale(ctx)
    }

    private val scanner = BtScanner(ctx)
    private val prefs = HudPrefs(ctx)

    /**
     * Last HUD the app connected to (persisted in HudPrefs): shown on Home's status
     * header and used by [connectSaved]. Synced on every connect(); a saved HUD also
     * makes [onboardingDone] default to true for existing installs.
     */
    val savedHudAddr = MutableStateFlow(prefs.lastAddr)
    val savedHudName = MutableStateFlow(prefs.lastName)

    /** Live link flag + live-nav flag for Home's compact status header. */
    val connected = HudLink.connected
    val navActive = HudLink.navActive

    /** Onboarding wizard state: false = wizard, true = Home/Setup. */
    val onboardingDone = MutableStateFlow(prefs.onboardingDone)

    /** Finish or skip the wizard ("Skip setup" / "Go to Home"). */
    fun completeOnboarding() {
        prefs.onboardingDone = true
        onboardingDone.value = true
    }

    /** Re-open the wizard on demand ("Run setup wizard") — existing installs/testing. */
    fun replayOnboarding() {
        prefs.onboardingDone = false
        onboardingDone.value = false
    }

    val profile = MutableStateFlow(HudProfile.DEFAULT)
    /** M2: the HUD link lives in [HudLink] (shared with the notification service). */
    val sendToBt = HudLink.enabled
    val connection = HudLink.connection
    val paired = MutableStateFlow<List<BtDevice>>(emptyList())
    val discovered = MutableStateFlow<List<BtDevice>>(emptyList())
    val scanning = MutableStateFlow(false)
    val notifAccess = MutableStateFlow(false)
    val btPerms = MutableStateFlow(false)
    val locationAccess = MutableStateFlow(LocationAccess.MISSING)

    /** Visible explanation for a denied/approximate location request (never only in the
     *  hidden packet log — field notes). Cleared once precise location is in place. */
    val permissionNotice = MutableStateFlow<String?>(null)

    val lastExport = MutableStateFlow<String?>(null)
    val exportBusy = MutableStateFlow(false)
    val exportError = MutableStateFlow<String?>(null)
    private var exportJob: Job? = null

    /** True when a precise (FINE) location grant is held. */
    fun hasFineLocation(): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasCoarseLocation(): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** GPS Doppler speed needs a precise fix; approximate-only must keep speed off. */
    private fun canUseGpsSpeed(): Boolean =
        hasFineLocation() && SpeedSource.hasPermission(ctx)

    private fun currentLocationAccess(): LocationAccess = when {
        hasFineLocation() -> LocationAccess.GRANTED
        hasCoarseLocation() -> LocationAccess.APPROXIMATE
        else -> LocationAccess.MISSING
    }

    private fun speedBlockedNotice(): String = when {
        hasFineLocation() -> ctx.getString(R.string.notice_speed_unavailable)
        hasCoarseLocation() -> ctx.getString(R.string.notice_approx_is_granted)
        else -> ctx.getString(R.string.notice_need_location)
    }

    /** Re-read every permission-backed state. Called on first composition and on
     *  ON_RESUME so returning from system settings updates the checklist immediately
     *  (field notes), and so a revoked location permission can never leave speed "on". */
    fun refreshPermissions() {
        notifAccess.value = NavDumper.isEnabled(ctx)
        btPerms.value = BtScanner.hasScanPermission(ctx)
        val access = currentLocationAccess()
        locationAccess.value = access
        if (access == LocationAccess.GRANTED && canUseGpsSpeed()) {
            permissionNotice.value = null
        } else if (speedOn.value) {
            // Permission was revoked while the app was in the background: reset both the
            // toggle and the persisted pref (field notes — stale prefs.speedOn reset).
            setSpeedOn(false)
            permissionNotice.value = speedBlockedNotice()
        }
    }

    /**
     * Result of the FINE + COARSE request (both are requested together, as Android 12+
     * requires — field notes). Launched either from the speed switch ([enableSpeed] =
     * true) or from the Permissions card's "Grant location" button.
     *
     * Precise grant → speed may be enabled; approximate-only or denial → keep speed off,
     * reset the pref and show a visible message.
     */
    fun onLocationPermissionsResult(result: Map<String, Boolean>, enableSpeed: Boolean) {
        val fine = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarse = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        refreshPermissions()
        if (fine) {
            permissionNotice.value = null
            if (enableSpeed) {
                setSpeedOn(true)
            } else {
                logging.status("location: precise location granted")
            }
            return
        }
        setSpeedOn(false)
        permissionNotice.value = if (coarse) {
            ctx.getString(R.string.notice_approx_granted)
        } else {
            ctx.getString(R.string.notice_location_denied)
        }
        logging.status(
            if (coarse) "speed: approximate location only — precise location required"
            else "speed: location permission denied",
        )
    }

    fun setSendToBt(on: Boolean) {
        prefs.sendToBt = on
        HudLink.enabled.value = on
        logging.status(if (on) "send to HUD: on" else "send to HUD: off (packets only logged)")
    }

    fun refreshPaired() {
        try {
            paired.value = scanner.pairedDevices()
        } catch (e: RuntimeException) {
            logging.status("paired list failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    fun startScan() {
        if (!BtScanner.hasScanPermission(ctx)) {
            logging.status("scan blocked: missing Bluetooth permissions")
            return
        }
        val ok = scanner.startScan(
            onDevice = { d ->
                discovered.update { list ->
                    (listOf(d) + list.filterNot { it.address == d.address }).take(50)
                }
            },
            onFinished = { scanning.value = false },
        )
        scanning.value = ok
        if (!ok) logging.status("scan failed to start (Bluetooth off or unavailable?)")
    }

    fun stopScan() {
        scanner.stopScan()
        scanning.value = false
    }

    fun enableBt() {
        try {
            ctx.startActivity(
                Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: RuntimeException) {
            logging.status("cannot open Bluetooth enable dialog: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    fun connect(addr: String, name: String?) {
        stopScan()
        // Remember the target immediately: Home's primary action and the status header
        // should show the HUD being connected even if the attempt is still retrying.
        savedHudAddr.value = addr
        savedHudName.value = name
        // Per-device wire profile: every HUD unit remembers its own framing scheme,
        // so a plain HUD and a HUD+ can coexist across phones without re-picking.
        prefs.profileIdFor(addr)?.let { id ->
            HudProfile.ALL.firstOrNull { it.id == id }?.let {
                profile.value = it
                HudLink.activeProfile = it
            }
        }
        logging.status("BT connect requested: ${name ?: addr}")
        HudLink.connect(ctx, addr, name)
    }

    /**
     * Home primary action when a HUD is already saved. Uses the same [connect] path as
     * the device list, so the existing auto-retry/boot-grace behavior is unchanged.
     * (Auto-connect at launch still runs from init when [HudPrefs.lastAddr] exists.)
     */
    fun connectSaved() {
        val addr = prefs.lastAddr ?: savedHudAddr.value
        if (addr == null) {
            logging.status("connect: no saved HUD yet — open Setup")
            return
        }
        connect(addr, prefs.lastName ?: savedHudName.value)
    }

    fun setProfile(p: HudProfile) {
        profile.value = p
        HudLink.activeProfile = p
        prefs.saveProfileFor(HudLink.connectedAddr ?: prefs.lastAddr, p.id)
    }

    fun disconnect() {
        HudLink.disconnect()
        logging.status("BT disconnect requested")
    }

    /** Build [payload] under [p], log it, and write to the HUD when enabled + connected. */
    fun sendPayload(desc: String, payload: ByteArray, p: HudProfile = profile.value) {
        val packet = HudProtocol.buildPacket(payload, p)
        logging.record(desc, packet, p.label)
        writeIfEnabled(packet, desc)
    }

    /** Send an already-framed wire packet verbatim. */
    fun sendRawFrame(desc: String, frame: ByteArray) {
        logging.record(desc, frame, "raw frame")
        writeIfEnabled(frame, desc)
    }

    private fun writeIfEnabled(packet: ByteArray, desc: String) {
        if (sendToBt.value) {
            HudLink.sendFrame(packet)
            logging.status("→ queued for BT [$desc]")
        }
    }

    /** Clear the on-screen log; core's [LoggingHudSink.clear] also truncates the file. */
    fun clearLog() {
        try {
            logging.clear()
        } catch (e: RuntimeException) {
            logging.status("clear log failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Delete captured dumps + icon PNGs and clear the in-memory list (core's
     * [NavDumper.clearDumps]). Runs off the main thread because a long drive leaves
     * hundreds of PNGs; the record list is a StateFlow, so the UI follows automatically.
     */
    fun clearDumps() {
        if (exportBusy.value) {
            logging.status("clear dumps skipped: export in progress")
            return
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { NavDumper.clearDumps(ctx) }
            }.onSuccess {
                maneuverRender.value = null
                logging.status("notification dumps cleared")
            }.onFailure {
                logging.status("clear dumps failed: ${it.javaClass.simpleName}: ${it.message}")
            }
        }
    }

    fun exportRecon() {
        // Busy is set synchronously so a double tap or a Clear dumps tap cannot race the
        // export (the buttons are disabled while busy as well).
        if (exportBusy.value) return
        exportBusy.value = true
        exportError.value = null
        lastExport.value = null
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            try {
                runCatching { Exporter.zipAndPublish(ctx) }
                    .onSuccess {
                        lastExport.value = it
                        logging.status("export: $it")
                    }
                    .onFailure { t ->
                        // Never swallow cancellation as an "export failed" message.
                        if (t is CancellationException) throw t
                        // The UI message is localized (it is user-visible in the release
                        // Diagnostics card); the on-disk log keeps the stable English line.
                        val detail = t.javaClass.simpleName + (t.message?.let { ": $it" } ?: "")
                        exportError.value =
                            ctx.getString(R.string.diagnostics_export_failed, detail)
                        logging.status("Export failed: $detail")
                    }
            } finally {
                exportBusy.value = false
            }
        }
    }

    val maneuverRender = MutableStateFlow<String?>(null)

    /** M0 round 8: render Maps' maneuver_* vectors (aapt2-found family) to PNGs. */
    fun renderManeuvers() {
        viewModelScope.launch {
            maneuverRender.value = "rendering…"
            val result = withContext(Dispatchers.IO) {
                runCatching { ManeuverRenderer.render(ctx) }
                    .getOrElse { "crash: ${it.javaClass.simpleName}: ${it.message}" }
            }
            maneuverRender.value = result
            logging.status("maneuver render: $result")
        }
    }

    // ---------- M2 live view ----------

    /** Live merged navigation state (fed by NavDumper → NavParser). */
    val liveState = NavParser.state

    /** Cat mode is the master cat switch: ON = cat screens when no route is live. */
    val catMode = HudLink.catMode

    fun catModeOn() {
        prefs.catEnabled = true
        HudLink.catModeOn()
        logging.status("cat mode on")
    }

    fun catModeOff() {
        prefs.catEnabled = false
        HudLink.catModeOff()
        logging.status("cat mode off: plain HUD")
    }

    /** MEOW/MRRR sub-switch; Cat mode master still gates everything. */
    val catWords = MutableStateFlow(prefs.catWords)

    fun setCatWords(on: Boolean) {
        prefs.catWords = on
        catWords.value = on
        HudLink.setCatWords(on)
    }

    /** Optional fake 9:99 clock in cat mode (off by default). */
    val catNineLives = MutableStateFlow(prefs.catNineLives)

    fun setCatNineLives(on: Boolean) {
        prefs.catNineLives = on
        catNineLives.value = on
        HudLink.catNineLives.value = on
        if (!on) HudLink.clearCatTime()
    }

    /** Welcome / work message on nav start ("ME WORK NOW MEOW"; no-M: NEKO WORK NOW PRRR). */
    val catGreeting = MutableStateFlow(prefs.catGreeting)

    fun setCatGreeting(on: Boolean) {
        prefs.catGreeting = on
        catGreeting.value = on
        HudLink.catGreeting.value = on
    }



    /**
     * M2 pre-drive test: inject a scripted notification sequence through the REAL
     * parser → HudLink path (everything except the notification listener itself):
     * turn-left + 450 m + 39 min → street-name state → recalc hold → turn-right + 0 m
     * → notification removed (clear). Watch the HUD: the arrow must never blink off —
     * that's the 4 s keep-alive proving itself against the ~7 s auto-clear.
     */
    fun simulateNav() {
        viewModelScope.launch {
            fun rec(
                t: Long,
                title: String? = null,
                text: String? = null,
                sub: String? = null,
                removed: Boolean = false,
            ) = NavDumpRecord(
                timeMs = t, removed = removed, pkg = "com.google.android.apps.maps",
                key = "sim", id = 1, tag = null, group = null, isOngoing = true,
                title = title, text = text, subText = sub, bigText = null,
                extraKeys = emptyList(), extraStrings = emptyMap(), extraDump = emptyMap(),
                iconFile = null, iconW = 0, iconH = 0, iconDiag = null, iconResName = null,
            )
            logging.status("sim nav: start (40 s script)")
            HudLink.onNavState(NavParser.ingest(rec(0, "450 m", "Skręć w lewo", "99 min · 35 km · Będziesz o ${etaAfterMin(99)}")))
            delay(8_000)
            HudLink.onNavState(NavParser.ingest(rec(8_000, null, "Szlak Czerwony")))
            delay(8_000)
            HudLink.onNavState(NavParser.ingest(rec(16_000, "", "Zmieniam trasę…", "")))
            delay(8_000)
            HudLink.onNavState(NavParser.ingest(rec(24_000, "0 m", "Skręć w prawo", "5 min · 2 km · ${etaAfterMin(5)}")))
            delay(8_000)
            HudLink.onNavState(NavParser.ingest(rec(32_000, removed = true)))
            logging.status("sim nav: end")
        }
    }

    /** Sim ETA = phone clock + remaining minutes, so scripted drives look believable
     *  (the old hardcoded "16:26" showed a stale clock at noon). API-safe on minSdk 24. */
    private fun etaAfterMin(min: Int): String {
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.MINUTE, min)
        return java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(cal.time)
    }

    // ---------- Road B: idle cat + GPS speed ----------

    val catNoM = HudLink.catNoM
    val catSounds = MutableStateFlow(prefs.catSounds)

    fun setCatSounds(on: Boolean) {
        prefs.catSounds = on
        catSounds.value = on // the switch renders from this flow, not from prefs
    }

    /** "Meow test" button: audio-path check without a connect cycle. */
    fun testCatSound() {
        HudLink.playCatSoundNow()
    }

    /** Last cat-sound attempt, surfaced in the Live card (tester's phone has no logcat). */
    val catSoundStatus = HudLink.catSoundStatus

    // ---------- Dev: virtual drive (mock GPS loop) ----------

    val mockGpsRunning = MockGps.running.asStateFlow()
    val mockGpsStatus = MockGps.status.asStateFlow()

    fun setMockGps(on: Boolean) {
        android.util.Log.i("MockGps", "setMockGps($on), running=${MockGps.running.value}")
        if (on) MockGps.start(getApplication()) else MockGps.stop()
    }

    fun toggleMockGps() {
        setMockGps(!MockGps.running.value)
    }

    val devMode = MutableStateFlow(prefs.devMode)
    fun setDevMode(on: Boolean) {
        prefs.devMode = on
        devMode.value = on
    }

    val showAllBt = MutableStateFlow(prefs.showAllBt)
    fun setShowAllBt(on: Boolean) {
        prefs.showAllBt = on
        showAllBt.value = on
    }

    fun setCatNoM(on: Boolean) {
        HudLink.catNoM.value = on
        prefs.catNoM = on
    }

    /**
    * Setup / onboarding "test arrow": send a right-turn arrow + 300 m so the user can
     * confirm the HUD actually paints. HudLink holds it for ~5 s and then explicitly
     * clears direction/distance/time, so the arrow cannot stay on the display. Same wire
     * profile and "Send to HUD" gate as live nav. No-op (logged) while disconnected.
     */
    fun sendTestArrow() {
        if (!HudLink.connected.value) {
            logging.status("test arrow: HUD not connected")
            return
        }
        if (!sendToBt.value) {
            logging.status("test arrow: Send to HUD is off")
            return
        }
        if (HudLink.sendTestProbe()) {
            logging.status("test arrow: right arrow + 300 m, auto-clear after 5 s")
        } else {
            logging.status("test arrow: link not ready")
        }
    }

    /** Plain-HUD font mapping: three 4-letter probes cover every letter the HUD+ set
     *  has minus M — the hud user reports which glyphs render blank. */
    fun fontSweep() {
        viewModelScope.launch {
            logging.status("font sweep: WORK / PANE / NICE — report blank letters")
            HudLink.suppressCatFor(9_000)
            for (w in listOf("WORK", "PANE", "NICE")) {
                HudLink.sendFrame(
                    HudProtocol.buildPacket(
                        HudCommands.alphabet(w[0], w[1], w[2], w[3]), profile.value,
                    ),
                )
                delay(2_500)
            }
            logging.status("font sweep: done")
        }
    }

    /** GPS Doppler speed lives in HudService (foreground service) so it keeps flowing
     *  with the app in the background; the VM only mirrors it for the UI. */
    val speedKmh = HudLink.speedKmh
    /** "Speed from GPS" toggle lives in HudLink (HudService mirrors it) so the
     *  notification kill switch and the 10-min watchdog can flip it too. */
    val speedOn = HudLink.speedOn

    /** Time field: ETA clock vs remaining time (persisted). */
    val etaMode = HudLink.etaMode
    fun setEtaMode(on: Boolean) {
        etaMode.value = on
        prefs.etaMode = on
        logging.status(if (on) "time field: ETA clock mode" else "time field: remaining-time mode")
    }

    /**
     * "Speed from GPS" toggle: owns the HudService lifecycle. Indoors there is no fix.
     * Precise (FINE) location is required: approximate-only keeps speed off and the
     * persisted pref is reset so a stale [HudPrefs.speedOn] can't auto-enable it later.
     */
    fun setSpeedOn(on: Boolean) {
        if (on) {
            if (!canUseGpsSpeed()) {
                speedOn.value = false
                prefs.speedOn = false
                permissionNotice.value = speedBlockedNotice()
                logging.status("speed: GPS permission missing or unavailable")
                return
            }
            speedOn.value = true
            prefs.speedOn = true
            permissionNotice.value = null
            runCatching { HudService.start(ctx) }
                .onFailure { logging.status("speed: foreground service start failed (${it.javaClass.simpleName})") }
            logging.status("speed source: foreground service started — GPS survives background")
        } else {
            val wasOn = speedOn.value
            speedOn.value = false
            prefs.speedOn = false
            // The service also carries the status line while connected — only tear it
            // down entirely when there is no link left to report on (and only if the
            // toggle actually was on: a refresh must not stop the status service).
            if (wasOn && !HudLink.connected.value) HudService.stop(ctx)
            HudLink.speedKmh.value = null
        }
    }

    // NB: stays LAST in the class — it calls connect()/setSpeedOn(), which touch the
    // StateFlows declared above; an init block here would run before they exist (NPE).
    init {
        // "Send to HUD" preference (default on) is the source of truth for HudLink.enabled.
        HudLink.enabled.value = prefs.sendToBt
        HudLink.catMode.value = prefs.catEnabled
        HudLink.catWords.value = prefs.catWords
        HudLink.catNineLives.value = prefs.catNineLives
        HudLink.catNoM.value = prefs.catNoM
        HudLink.catGreeting.value = prefs.catGreeting
        HudLink.etaMode.value = prefs.etaMode
        locationAccess.value = currentLocationAccess()
        // The status notification ("waiting to connect" …) belongs to the whole session,
        // not just to a live link — start it up front; the 10-min no-connection watchdog
        // and the notification Stop button are its exit doors.
        HudService.start(ctx)
        // Road B: auto-reconnect to the last connected HUD+ when the app starts
        val addr = prefs.lastAddr
        if (addr != null && BtScanner.hasScanPermission(ctx)) {
            connect(addr, prefs.lastName)
        }
        // Never auto-enable speed from a stale pref when precise location is missing
        // (field notes): reset the pref and say why instead of showing a dead switch.
        if (prefs.speedOn) {
            if (canUseGpsSpeed()) {
                setSpeedOn(true)
            } else {
                prefs.speedOn = false
                speedOn.value = false
                permissionNotice.value = speedBlockedNotice()
            }
        }
    }

    override fun onCleared() {
        // The UI is gone for good (not a rotation): don't leave discovery, the dev mock
        // drive or an in-flight export running behind it (field notes).
        exportJob?.cancel()
        exportJob = null
        try {
            scanner.stopScan()
        } catch (_: RuntimeException) {
            // Best-effort cleanup: the receiver is unregistered defensively by BtScanner.
        }
        scanning.value = false
        if (MockGps.running.value) {
            try {
                MockGps.stop()
            } catch (_: RuntimeException) {
                // Best-effort cleanup: the dev tool is torn down with the process anyway.
            }
        }
        // ViewModel.onCleared() is an empty hook: nothing else to tear down here.
    }
}
