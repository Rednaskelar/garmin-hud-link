package com.meow.garminhudlink.nav

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.meow.garminhudlink.Retention
import com.meow.garminhudlink.bt.HudLink
import com.meow.garminhudlink.bt.HudPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * M0 notification dumper: captures Google Maps / Maps GO **navigation** notifications
 * (posted AND removed) with ALL extras values (class + content), the largeIcon via the
 * framework getter AND its raw extras value, plus full diagnostics.
 *
 * Only the notification whose group is `navigation_status_notification_group` is
 * processed, and a removal only clears state when it matches the tracked active nav key
 * (see [NavNotificationFilter]): Maps' other posts/removals must never hijack or clear
 * the HUD (field notes). The notification callback itself only classifies; all
 * capture work runs on a single background worker (§3.7).
 *
 * This is the sanctioned read path (no screen capture, no image comparison of the whole
 * screen). The largeIcon is the turn-arrow bitmap in the reference implementations
 * (Garminuino, CitizenOneX, Gadgetbridge) — round 5 diagnostics establish what the value
 * actually is on the user's Maps version, since `getLargeIcon()` returned null while the
 * key was present. Removing the dumper's "removed" events also feeds the arrival-detection
 * study (Garminuino flags arrival when the notification disappears with ≤ 5 minutes left).
 *
 * Capture pipeline — decode, in-memory template match, parser ingest and HUD push — runs
 * in every build. Diagnostics (notification dumps in memory, JSONL + icon PNGs in
 * `filesDir/nav-dumps/`, packet log, title-bearing log lines) are kept in **both** build
 * types with retention caps, because release field logs are the main debugging tool; the
 * release UI exposes them through the Diagnostics card. Heavy recon tools (wire matrix,
 * raw sender, template renderer, mock GPS) stay debug-only.
 */
class NavDumper : NotificationListenerService() {

    /**
     * All capture work (extras walk, drawable/bitmap, template match, PNG/JSONL writes,
     * parser ingest) runs on this single worker. Notification callbacks arrive on the
     * main thread; they only do a cheap package/group/key check before queueing here,
     * so 600–960 captures per drive cannot jank or ANR the driver's phone
     * (field notes). One thread also preserves post/remove ordering end-to-end:
     * decisions are made in callback order, tasks run FIFO, and HUD states are posted
     * back to the main thread in that same order.
     */
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "NavDumper-capture").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Captured icon PNGs written since the last retention prune (debug builds only). */
    private var iconsSincePrune = 0

    /** Guards [activeNavKey] (main-thread callbacks + [clearDumps]-adjacent state). */
    private val navKeyLock = Any()

    /**
     * Key of the Maps navigation notification currently tracked (null = none, or unknown
     * after a process restart). Removal of anything else must not clear the HUD; the
     * rules live in [NavNotificationFilter].
     */
    @Volatile
    private var activeNavKey: String? = null

    override fun onCreate() {
        super.onCreate()
        currentInstance = this
    }

    override fun onListenerConnected() {
        connectedFlag = true
        // Maps-update watcher: re-render the maneuver_* template family from the
        // installed package when its version stamp changed since the last store.
        // Heavy (reads the Maps APK/resources) → on the worker, ahead of any capture
        // queued after it, so captures see the refreshed templates.
        submit("listenerConnected") {
            TemplateBank.refreshIfStale(applicationContext)
        }
    }

    override fun onListenerDisconnected() {
        connectedFlag = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        handle(sbn, removed = false)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        handle(sbn, removed = true)
    }

    /**
     * Main-thread entry point: classify the event and advance the tracked nav key. Only
     * the Maps navigation notification (group [NavNotificationFilter.NAV_GROUP]) is
     * queued; non-nav Maps posts/removals are dropped without touching the HUD.
     */
    private fun handle(sbn: StatusBarNotification, removed: Boolean) {
        val decision = synchronized(navKeyLock) {
            NavNotificationFilter.decide(
                removed = removed,
                pkg = sbn.packageName,
                group = sbn.notification?.group,
                key = sbn.key,
                activeKey = activeNavKey,
            ).also { activeNavKey = it.activeKey }
        }
        when (decision.action) {
            NavNotificationFilter.Action.IGNORE -> return
            NavNotificationFilter.Action.NAV_POST,
            NavNotificationFilter.Action.NAV_REMOVED -> submit(if (removed) "removed" else "posted") {
                capture(sbn, removed)
            }
        }
    }

    /**
     * Queue one task on the single capture worker. The top-level try/catch here is the
     * listener boundary: a malformed notification, a drawable/resource failure, a parser
     * exception or a storage error is logged and can never take the process down.
     */
    private fun submit(what: String, block: () -> Unit) {
        if (worker.isShutdown) return
        try {
            worker.execute {
                runCatching { block() }.onFailure {
                    Log.w(TAG, "capture task failed ($what)", it)
                }
            }
        } catch (e: RejectedExecutionException) {
            Log.w(TAG, "capture task rejected ($what): listener shutting down", e)
        }
    }

    override fun onDestroy() {
        // Drop queued captures and stop the worker; a later bind gets a fresh instance.
        if (currentInstance === this) currentInstance = null
        connectedFlag = false
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun capture(sbn: StatusBarNotification, removed: Boolean) {
        // App shut itself off (Stop button / 10-min watchdog): the system re-binds
        // this listener after process death, but it stays silent until the app is
        // opened again (MainActivity clears the flag).
        if (HudPrefs(applicationContext).shutDown) return
        val n: Notification = sbn.notification
        val extras = n.extras

        // Diagnostics split: only debug builds collect/write the extras dump and the
        // captured dump records (field notes).
        val debug = true
        val stringExtras = LinkedHashMap<String, String>()
        val extraDump = LinkedHashMap<String, String>()
        if (debug) {
            extras?.keySet()?.forEach { k ->
                val v = extras.get(k)
                if (v is String && v.isNotEmpty() && v.length <= 500) stringExtras[k] = v
            }

            // M0 round 5: dump EVERY extras value (class name + content, truncated). The old
            // dumper recorded String values only, so android.text-as-Spanned and the raw
            // android.largeIcon value were invisible. Gadgetbridge/CitizenOneX/Garminuino all
            // read direction from the largeIcon; we must know what that value really is on the
            // user's Maps version before deciding the arrow strategy.
            // Debug-only: the dump contains notification text (street names, ETAs).
            extras?.keySet()?.forEach { k ->
                val v = extras.get(k)
                extraDump[k] = if (v == null) {
                    "null"
                } else {
                    val s = runCatching { v.toString() }.getOrNull()?.take(200) ?: "<toString threw>"
                    "${v.javaClass.name}=$s"
                }
            }
        }

        var iconFile: String? = null
        var w = 0
        var h = 0
        var iconResName: String? = null
        // M0 round 7: resolve the largeIcon for real.
        //  Round 4: n.largeIcon (framework getter) → NULL while the key is present.
        //  Round 6: extras.get("android.largeIcon") → android.graphics.drawable.Icon
        //            (getType()=1 TYPE_RESOURCE; toString "Icon(typ=BITMAP size=95x95)").
        //  Round 7: try loadDrawable with our own context, then with a Maps package
        //            context (TYPE_RESOURCE ids resolve only against the owner's
        //            resources). This decides whether the icon is a live fallback
        //            (resolvable) or truly unreachable (text-only direction).
        val iconDiag: String = try {
            val fw = n.largeIcon
            val raw = extras?.get(Notification.EXTRA_LARGE_ICON)
            val parts = mutableListOf<String>()
            parts += if (fw == null) "fw=NULL" else "fw=Icon"
            if (raw == null) {
                parts += "raw=NULL"
            } else if (raw is android.graphics.drawable.Icon) {
                // Icon.getType() is API 28; minSdk is 24 (field notes).
                val rawType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    runCatching { raw.type }.getOrNull()
                } else {
                    null
                }
                parts += "raw=Icon(type=$rawType, ${raw.toString().take(80)})"
                // M0 round 8: identify the underlying resource — the decisive
                // cross-check that the notification arrow IS the maneuver_* family
                // aapt2 found in the APK (names/ids, Maps 26.49.00).
                val resId = runCatching {
                    val f = raw.javaClass.getDeclaredField("mResId")
                    f.isAccessible = true
                    f.getInt(raw)
                }.getOrNull()
                if (resId != null && resId != 0) {
                    val rname = runCatching {
                        packageManager.getResourcesForApplication(sbn.packageName)
                            .getResourceName(resId)
                    }.getOrNull()
                    iconResName = rname
                    parts += "resId=0x${Integer.toHexString(resId)}" +
                        (rname?.let { " name=$it" } ?: " name=<unresolved>")
                }
                val rSelf = runCatching { raw.loadDrawable(this) }
                val rPkg = runCatching { raw.loadDrawable(createPackageContext(sbn.packageName, 0)) }
                val d = rSelf.getOrNull() ?: rPkg.getOrNull()
                if (d != null) {
                    val via = if (rSelf.getOrNull() != null) "SELF" else "MAPSCTX"
                    val bmp = Bitmap.createBitmap(
                        d.intrinsicWidth.coerceAtLeast(1),
                        d.intrinsicHeight.coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888,
                    )
                    val c = Canvas(bmp)
                    d.setBounds(0, 0, bmp.width, bmp.height)
                    d.draw(c)
                    // M4: identify the icon family by template match when the platform
                    // gives no resource name (tester's device 2026-12-14: iconResName
                    // null on all 241 records while Maps flashed turn_normal_left ×100).
                    // The matched name feeds NavParser's icon cross-check like resId would.
                    runCatching {
                        val px = IntArray(bmp.width * bmp.height)
                        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                        val mask = IconMatcher.maskOf(px, bmp.width, bmp.height)
                        val templates = TemplateBank.templates(this)
                        // Diagnostics: the unfiltered best candidate (state glyphs
                        // included) — misses are what we tune against, and a silent miss
                        // is invisible in the field.
                        val cand = mask?.let { IconMatcher.bestCandidate(it, templates) }
                        cand?.let { parts += "best ${it.first} (iou=${"%.2f".format(it.second)})" }
                        // Production match: exclusion-aware, so arrive/depart/destination
                        // state glyphs cannot hijack the maneuver arrow (field notes
                        // EXCLUDED bypass). The one deliberate exception is the
                        // destination/arrival glyph: NavParser consumes an iconResName
                        // matching DirectionWords.isDestinationIcon() to show the
                        // RIGHT_FLAG arrival approach, and the corpus shows resId never
                        // resolves on the test devices (all iconResName values come from
                        // this match). Maps 26.49 uses `arrive_left` (IoU 0.91) here, not a
                        // maneuver_destination_* name — recover either family only when it
                        // is the top pixel match above threshold.
                        val maneuverHit = mask?.let { IconMatcher.bestMatch(it, templates) }
                        val destinationHit = cand?.takeIf {
                            DirectionWords.isDestinationIcon(it.first) &&
                                it.second >= IconMatcher.MIN_IOU
                        }
                        val hit = destinationHit ?: maneuverHit
                        if (hit != null && iconResName == null) {
                            iconResName = hit.first
                            parts += "matched ${hit.first} (iou=${"%.2f".format(hit.second)})"
                        }
                        // Health probe: 8 consecutive no-match icons mean the template
                        // store is stale for this device's Maps → force one re-render
                        // attempt (the trigger used to be dead: health was never passed).
                        TemplateBank.noteResult(iconResName != null)
                        if (iconResName == null) {
                            TemplateBank.refreshIfStale(applicationContext, health = true)
                        }
                    }.onFailure {
                        parts += "match error: ${it.javaClass.simpleName}: ${it.message}"
                    }
                    w = bmp.width
                    h = bmp.height
                    // Debug-only capture: only dev builds persist the captured Maps
                    // artwork to filesDir/nav-dumps (with retention pruning). Release
                    // still decoded and matched the icon in memory above; a storage
                    // failure must never abort the match or the parser feed.
                    if (debug) {
                        runCatching {
                            val name = "icon_${System.currentTimeMillis()}_${sbn.id}.png"
                            val dir = File(filesDir, "nav-dumps")
                            dir.mkdirs()
                            FileOutputStream(File(dir, name)).use {
                                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                            }
                            iconFile = name
                            if (iconsSincePrune++ % ICON_PRUNE_EVERY == 0) pruneIcons(dir)
                        }.onFailure {
                            parts += "icon write failed: ${it.javaClass.simpleName}: ${it.message}"
                        }
                    }
                    parts += "resolved via $via -> ${bmp.width}x${bmp.height}" +
                        (iconFile?.let { " ($it)" } ?: "")
                } else {
                    parts += "resolve FAILED self=" + fmtErr(rSelf.exceptionOrNull()) +
                        " pkg=" + fmtErr(rPkg.exceptionOrNull())
                }
            } else {
                parts += "raw=${raw.javaClass.name}=" +
                    (runCatching { raw.toString() }.getOrNull()?.take(120) ?: "<toString threw>")
            }
            parts.joinToString(" | ")
        } catch (t: Throwable) {
            "diag error: ${t.javaClass.simpleName}: ${t.message}"
        }

        val rec = NavDumpRecord(
            timeMs = System.currentTimeMillis(),
            removed = removed,
            pkg = sbn.packageName,
            key = sbn.key,
            id = sbn.id,
            tag = sbn.tag,
            group = n.group,
            isOngoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0,
            // M2: title/text are SpannableStrings in Maps — getString() returns NULL for
            // them (the round-6 blind spot). Raw toString() is what the parser needs.
            title = extras?.get(Notification.EXTRA_TITLE)?.toString(),
            text = extras?.get(Notification.EXTRA_TEXT)?.toString(),
            subText = extras?.get(Notification.EXTRA_SUB_TEXT)?.toString(),
            bigText = extras?.getString(Notification.EXTRA_BIG_TEXT),
            extraKeys = extras?.keySet()?.toList() ?: emptyList(),
            extraStrings = stringExtras,
            extraDump = extraDump,
            iconFile = iconFile,
            iconW = w,
            iconH = h,
            iconDiag = iconDiag,
            iconResName = iconResName,
            // Android 16 nav notifications dropped the distance extras; the progress
            // bar is the only remaining-distance source left (field notes).
            progressM = (extras?.get("android.progress") as? Number)?.toLong(),
            progressMaxM = (extras?.get("android.progressMax") as? Number)?.toLong(),
        )
        // Diagnostics (every build): keep the record for the Diagnostics UI, append it
        // to the JSONL (rotated at ~8 MB) and log the title-bearing summary.
        if (debug) {
            // Field-visibility: the icon story per record without adb (2026-12-14 tester
            // drive: arrow stuck while Maps showed a turn — iconResName/iconDiag told why).
            Log.i(
                TAG,
                "rec title=${rec.title} res=${rec.iconResName} icon=${rec.iconFile != null} " +
                    "diag=${rec.iconDiag?.take(200)}",
            )
            _records.update { (listOf(rec) + it).take(200) }
            runCatching { appendDump(rec) }
                .onFailure { Log.w(TAG, "dump write failed", it) }
        }

        // M2: feed the live state machine; HudLink pushes/keeps-alive the HUD display.
        // The parser is no longer expected to throw on ordinary field input, but the
        // listener boundary still guards it. A failed removal still ends navigation on
        // the HUD; a failed post keeps the last good state instead of blanking it.
        val parsed = runCatching { NavParser.ingest(rec) }
        if (parsed.isSuccess) {
            postNavState(parsed.getOrNull())
        } else {
            Log.w(TAG, "NavParser.ingest failed (removed=$removed)", parsed.exceptionOrNull())
            if (removed) postNavState(null)
        }
    }

    /** Deliver a parsed state to HudLink on the main thread, preserving post/remove order. */
    private fun postNavState(st: NavState?) {
        mainHandler.post {
            runCatching { HudLink.onNavState(st) }.onFailure {
                Log.w(TAG, "HudLink.onNavState failed", it)
            }
        }
    }

    /**
     * Append [rec] to `nav-dumps/dumps.jsonl`, rotating the live file to `dumps.1.jsonl`
     * (one backup; the previous `.1` is replaced) when the write would cross
     * [Retention.DUMPS_CAP_BYTES]. Debug builds only; the caller's runCatching keeps any
     * storage failure harmless to navigation.
     */
    private fun appendDump(rec: NavDumpRecord) {
        val dir = File(filesDir, "nav-dumps")
        dir.mkdirs()
        val dumps = File(dir, "dumps.jsonl")
        val bytes = (rec.toJson() + "\n").toByteArray()
        if (Retention.shouldRotate(dumps.length(), bytes.size, Retention.DUMPS_CAP_BYTES)) {
            val backup = File(dir, "dumps.1.jsonl")
            if (backup.exists()) backup.delete()
            // If the rename is unavailable, drop the old file rather than grow forever.
            if (!dumps.renameTo(backup)) dumps.delete()
        }
        FileOutputStream(dumps, true).use { it.write(bytes) }
    }

    /**
     * Prune the oldest captured `icon_*.png` in [dir] beyond [Retention.ICON_MAX_FILES]
     * files / [Retention.ICON_MAX_BYTES] total (field notes). Only `icon_*.png`
     * files are candidates: `dumps*.jsonl` and the dev "render maneuvers"
     * `maneuver_*.png` are left alone, and the template store lives in
     * `filesDir/templates/` and is never touched. Called every [ICON_PRUNE_EVERY]
     * captures so the cap can be overshot by at most that many files.
     */
    private fun pruneIcons(dir: File) {
        runCatching {
            val icons = dir.listFiles { f ->
                f.isFile && f.name.startsWith("icon_") && f.extension.equals("png", ignoreCase = true)
            } ?: return@runCatching
            val total = icons.sumOf { it.length() }
            if (icons.size <= Retention.ICON_MAX_FILES && total <= Retention.ICON_MAX_BYTES) {
                return@runCatching
            }
            val oldestFirst = icons.sortedBy { it.lastModified() }.map { it.name to it.length() }
            Retention.oldestToPrune(oldestFirst).forEach { name ->
                runCatching { File(dir, name).delete() }
            }
        }.onFailure { Log.w(TAG, "icon prune failed", it) }
    }

    private fun fmtErr(t: Throwable?): String =
        t?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "null"

    companion object {
        private const val TAG = "NavDumper"

        /** Icon retention prune cadence: caps can be overshot by at most this many PNGs. */
        private const val ICON_PRUNE_EVERY = 32

        /** Google Maps (main) + Maps GO (lite). */
        val PKGS = NavNotificationFilter.PKGS

        private val _records = MutableStateFlow<List<NavDumpRecord>>(emptyList())
        val records: StateFlow<List<NavDumpRecord>> = _records.asStateFlow()

        @Volatile
        var connectedFlag: Boolean = false
            private set

        /** The currently bound listener instance (for the liveness check). */
        @Volatile
        private var currentInstance: NavDumper? = null

        /** True when the user granted notification access to this app's listener. */
        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ) ?: return false
            return flat.contains(context.packageName + "/" + NavDumper::class.java.name)
        }

        /**
         * Is the Maps navigation notification we are tracking still posted?
         *
         * The HUD's keep-alive uses this before treating silence as end-of-route: Maps can
         * stay quiet for 20–80 s at a red light or at a steady motorway speed while the
         * navigation notification remains active (2026-12-20 field log). Only a missing
         * notification (or a real removal) ends the route. If the listener is not bound
         * we return false (no nav source can update us); a transient binder/read error
         * returns true so it never wipes a live route by itself.
         */
        fun isNavNotificationActive(): Boolean {
            if (!connectedFlag) return false
            val instance = currentInstance ?: return false
            return try {
                val current = instance.activeNotifications ?: return true
                val tracked = instance.activeNavKey
                current.any { sbn ->
                    NavNotificationFilter.isTrackedNavNotification(
                        activeKey = tracked,
                        pkg = sbn.packageName,
                        group = sbn.notification?.group,
                        key = sbn.key,
                    )
                }
            } catch (_: Throwable) {
                true
            }
        }

        /**
         * Delete all captured nav dumps: clears the in-memory [records] list and removes
         * `filesDir/nav-dumps/` — `dumps.jsonl`, the rotated `dumps.1.jsonl`, the captured
         * icon PNGs and any dev-rendered `maneuver_*.png` (the directory itself is
         * recreated by the next debug capture). The runtime template store under
         * `filesDir/templates/` is NOT deleted. Non-suspend and safe to call from any thread
         * (UI "Clear dumps" action; field notes).
         */
        fun clearDumps(context: Context) {
            _records.value = emptyList()
            runCatching {
                val dir = File(context.filesDir, "nav-dumps")
                if (dir.exists()) dir.deleteRecursively()
            }.onFailure { Log.w(TAG, "clearDumps failed", it) }
        }
    }
}
