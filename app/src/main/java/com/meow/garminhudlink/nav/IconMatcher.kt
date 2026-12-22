package com.meow.garminhudlink.nav

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import java.io.File

/**
 * Template matcher for the maneuver_* arrow family — the fix for the 2026-12-14 tester
 * drive (field notes): on that device the platform exposes no resource name for
 * the notification largeIcon (iconResName null on all 241 records) while Maps flashed
 * turn_normal_left ×100 / turn_normal_right ×48 through a city full of turns; the HUD
 * arrow stayed pinned to STRAIGHT because the instruction text carried bare street
 * names and the icon cross-check never fired.
 *
 * The matcher identifies the icon family from raw pixels alone:
 *  - ink mask with polarity auto-detection — captured largeIcons are white arrows on a
 *    transparent background; the rendered templates (ManeuverRenderer, M0 round 8) are
 *    dark arrows on opaque white;
 *  - crop to the ink bounding box (padding differs: 126 px captures vs 192 px templates);
 *  - area-average downscale to [GRID]×[GRID], binarise at 0.5;
 *  - IoU against every template; best match at or above [MIN_IOU] wins, ties broken by
 *    name specificity (more underscores = more specific family member).
 *
 * Validated offline against the 2026-12-14 corpus (tools/icon_match_proto.py):
 * correct families score ≥ 0.93, the nearest wrong family ≤ 0.57.
 *
 * Roundabout cw/ccw siblings are ~94% identical as binary masks; their circulation is
 * carried by the gray/semi-transparent arc. Soft ink weights (kept alongside the binary
 * mask) re-rank roundabout candidates by cosine so left exits no longer flip to the
 * clockwise glyph (2026-12-22 field report).
 *
 * Pure pixel core — unit-testable on the JVM; [TemplateBank] feeds it the templates
 * rendered on-device from the installed Maps package (no artwork is bundled in the APK),
 * and NavDumper feeds it live notification bitmaps.
 */
object IconMatcher {
    const val GRID = 32
    const val MIN_IOU = 0.70
    /**
     * Minimum alpha for a pixel to count as ink. Maps' roundabout icons (field log
     * 2026-12-17: two roundabout exits) draw the ring at **alpha 127** and the
     * exit arrow at alpha 255; the old `> 128` gate dropped the whole ring, leaving a
     * bare arrow (best wrong match 0.56) and no roundabout hit. 48 keeps the semi-
     * transparent ring and antialiasing while still ignoring transparent pixels.
     */
    private const val INK_ALPHA = 48

    /**
     * One template: family name + pre-downscaled ink mask ([GRID]×[GRID], row-major).
     * [weights] is the same grid as soft ink strength (0 = background, 1 = full ink);
     * it distinguishes the gray/semi-transparent roundabout arc from the dark arc.
     */
    data class Template(
        val name: String,
        val mask: IntArray,
        val weights: FloatArray? = null,
    )

    /**
     * Cropped ink mask with its dimensions. [weights] (same dimensions) holds the soft
     * ink strength; null only for synthetic masks built without one.
     */
    data class Mask(
        val w: Int,
        val h: Int,
        val data: IntArray,
        val weights: FloatArray? = null,
    )

    private fun alpha(p: Int): Int = (p ushr 24) and 0xFF
    private fun lum(p: Int): Double =
        0.299 * ((p shr 16) and 0xFF) + 0.587 * ((p shr 8) and 0xFF) + 0.114 * (p and 0xFF)

    /**
     * 1 = arrow ink, 0 = background. Polarity from the corner pixels: transparent corners
     * (or a dark opaque background) mean a bright arrow; an opaque bright background means
     * a dark arrow. Cropped to the ink bounding box.
     */
    fun maskOf(pixels: IntArray, w: Int, h: Int): Mask? {
        if (w <= 0 || h <= 0 || pixels.size < w * h) return null
        val corners = intArrayOf(0, w - 1, (h - 1) * w, h * w - 1)
        val opaque = corners.all { alpha(pixels[it]) > 128 }
        val cornerLum = corners.sumOf { lum(pixels[it]) } / 4.0
        val brightInk = if (opaque) {
            cornerLum <= 128
        } else {
            // Transparent corners carry no background to read polarity from, and
            // transparent-black reads as "dark" like any pixel: fall back to the mean
            // luminance of the OPAQUE pixels. Android 16 / Maps 26.49 ships the nav
            // arrow as a black-tinted BITMAP on a transparent field — without this it
            // masks as empty and never matches (field-proven 2026-12-15).
            var n = 0
            var sum = 0.0
            for (i in pixels.indices) {
                if (alpha(pixels[i]) > INK_ALPHA) {
                    n++
                    sum += lum(pixels[i])
                }
            }
            if (n == 0) return null
            sum / n > 128
        }
        val mask = IntArray(w * h)
        val weights = FloatArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            mask[i] = when {
                brightInk -> if (alpha(p) > INK_ALPHA && lum(p) > 128) 1 else 0
                else -> if (alpha(p) > INK_ALPHA && lum(p) <= 128) 1 else 0
            }
            // Soft ink strength: 1 = solid ink, 0 = background. Captured transparent
            // icons carry the ring at alpha 127 and the arrow at 255; rendered templates
            // carry a gray arc vs black ink. Keeping that intensity (rather than only
            // the binary mask) is what separates clockwise from counter-clockwise
            // roundabout siblings.
            weights[i] = when {
                !opaque -> alpha(p) / 255f
                brightInk -> ((lum(p) - cornerLum) / maxOf(1.0, 255.0 - cornerLum))
                    .coerceIn(0.0, 1.0).toFloat()
                else -> ((cornerLum - lum(p)) / maxOf(1.0, cornerLum))
                    .coerceIn(0.0, 1.0).toFloat()
            }
        }
        var y0 = h; var y1 = -1; var x0 = w; var x1 = -1
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (mask[y * w + x] == 1) {
                    if (y < y0) y0 = y
                    if (y > y1) y1 = y
                    if (x < x0) x0 = x
                    if (x > x1) x1 = x
                }
            }
        }
        if (y1 < 0) return null
        val cw = x1 - x0 + 1
        val out = IntArray(cw * (y1 - y0 + 1))
        val outWeights = FloatArray(cw * (y1 - y0 + 1))
        for (y in y0..y1) {
            for (x in x0..x1) {
                val dst = (y - y0) * cw + (x - x0)
                out[dst] = mask[y * w + x]
                outWeights[dst] = weights[y * w + x]
            }
        }
        return Mask(cw, y1 - y0 + 1, out, outWeights)
    }

    /** Area-average downscale of [m] to n×n, binarised at 0.5. Row-major IntArray(n*n). */
    fun downscale(m: Mask, n: Int): IntArray {
        val out = IntArray(n * n)
        for (j in 0 until n) {
            val sy0 = (j * m.h) / n
            val sy1 = maxOf(sy0 + 1, ((j + 1) * m.h) / n)
            for (i in 0 until n) {
                val sx0 = (i * m.w) / n
                val sx1 = maxOf(sx0 + 1, ((i + 1) * m.w) / n)
                var sum = 0
                for (y in sy0 until sy1) {
                    for (x in sx0 until sx1) sum += m.data[y * m.w + x]
                }
                out[j * n + i] = if (sum.toDouble() / ((sy1 - sy0) * (sx1 - sx0)) > 0.5) 1 else 0
            }
        }
        return out
    }

    /** Intersection over union of two equal-length masks. */
    fun iou(a: IntArray, b: IntArray): Double {
        var inter = 0
        var union = 0
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            if (x == 1 && y == 1) inter++
            if (x == 1 || y == 1) union++
        }
        return if (union == 0) 0.0 else inter.toDouble() / union
    }

    /**
     * Area-average downscale of the soft ink weights to n×n (0..1). Null when the mask
     * has no weights. Uses the same pixel blocks as [downscale].
     */
    fun downscaleSoft(m: Mask, n: Int): FloatArray? {
        val src = m.weights ?: return null
        val out = FloatArray(n * n)
        for (j in 0 until n) {
            val sy0 = (j * m.h) / n
            val sy1 = maxOf(sy0 + 1, ((j + 1) * m.h) / n)
            for (i in 0 until n) {
                val sx0 = (i * m.w) / n
                val sx1 = maxOf(sx0 + 1, ((i + 1) * m.w) / n)
                var sum = 0.0
                for (y in sy0 until sy1) {
                    for (x in sx0 until sx1) sum += src[y * m.w + x]
                }
                out[j * n + i] = (sum / ((sy1 - sy0) * (sx1 - sx0))).toFloat()
            }
        }
        return out
    }

    /** Cosine similarity of two equal-length soft ink arrays (0 when either is empty). */
    private fun cosine(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size) return 0.0
        var dot = 0.0
        var sa = 0.0
        var sb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            sa += a[i] * a[i]
            sb += b[i] * b[i]
        }
        return if (sa == 0.0 || sb == 0.0) 0.0 else dot / kotlin.math.sqrt(sa * sb)
    }

    /**
     * State glyphs, never maneuver arrows: their shapes are near-clones of the straight
     * family and fromIconName() maps them to OFF — letting one win a match would clear
     * the HUD arrow mid-route (2026-12-14: "Richtung" glyph scored depart 0.974 vs
     * straight 0.938, and a later state "just stopped showing an arrow").
     */
    private val EXCLUDED = listOf("arrive", "depart", "destination")

    private fun candidates(templates: List<Template>) =
        templates.filter { t -> EXCLUDED.none { t.name.contains(it) } }

    /** Best candidate regardless of threshold or exclusions — pure field diagnostics. */
    fun bestCandidate(m: Mask, templates: List<Template>): Pair<String, Double>? =
        argmax(m, templates)

    /**
     * Best template for [m]: downscaled to [GRID], compared against [templates];
     * the highest IoU at or above [MIN_IOU] wins, ties broken toward the more specific
     * name (more underscores), then alphabetical for determinism. Null when nothing
     * clears the threshold — callers then keep the text-only direction path.
     *
     * Identical merge-family assets are resolved to the unsided `maneuver_merge`
     * (STRAIGHT) first — see [resolveIdenticalMergeTie].
     */
    fun bestMatch(m: Mask, templates: List<Template>): Pair<String, Double>? =
        argmax(m, candidates(templates))?.takeIf { it.second >= MIN_IOU }

    /**
     * Highest score wins. NOTE: plain [compareBy] (ascending) — maxWithOrNull then
     * returns the largest second component. The earlier compareByDescending variant
     * inverted this and returned the WORST candidate above threshold (field-proven
     * 2026-12-14: wrong family picked mid-route); ties go to the more specific name,
     * then alphabetical, for determinism.
     *
     * One tie must NOT be broken alphabetically: the rendered `maneuver_merge`,
     * `maneuver_merge_left` and `maneuver_merge_right` glyphs are identical in the
     * 2026-12-14 family (MD5 17D0…1D7B in the offline corpus), so every merge capture
     * ties at the same IoU and the old tie-break always picked `maneuver_merge_right`
     * → EASY_RIGHT. Identical glyphs cannot tell the side;
     * [resolveIdenticalMergeTie] collapses that conflict to the unsided
     * `maneuver_merge` → STRAIGHT (safe in both interpretations).
     */
    private fun argmax(m: Mask, templates: List<Template>): Pair<String, Double>? {
        if (templates.isEmpty()) return null
        val grid = downscale(m, GRID)
        val scored = templates.map { it.name to iou(grid, it.mask) }
        val bestScore = scored.maxOf { it.second }
        val top = scored.filter { it.second == bestScore }

        // Roundabout cw/ccw siblings are ~94% identical as binary masks; the actual
        // circulation lives in the gray/semi-transparent arc. When the binary winner is
        // a roundabout, rerank the roundabout family above threshold by soft cosine.
        // The returned score stays the binary IoU of the chosen template, so the
        // threshold and diagnostics keep their meaning.
        val soft = m.weights?.let { downscaleSoft(m, GRID) }
        if (soft != null && top.any { it.first.contains("roundabout") }) {
            val roundabouts = templates
                .filter { t -> t.name.contains("roundabout") && t.weights?.size == GRID * GRID }
                .map { t ->
                    val binary = iou(grid, t.mask)
                    Triple(t, binary, cosine(soft, t.weights!!))
                }
                .filter { it.second >= MIN_IOU }
            if (roundabouts.size >= 2) {
                val bestSoft = roundabouts.maxOf { it.third }
                val chosen = roundabouts.filter { it.third == bestSoft }.maxWithOrNull(
                    compareBy<Triple<Template, Double, Double>> { it.third }
                        .thenComparing { it.first.name.count { c -> c == '_' } }
                        .thenComparing { it.first.name },
                ) ?: return null
                return chosen.first.name to chosen.second
            }
        }

        resolveIdenticalMergeTie(top)?.let { return it }
        return top.maxWithOrNull(
            compareBy<Pair<String, Double>> { it.second }
                .thenComparing { it.first.count { c -> c == '_' } }
                .thenComparing { it.first },
        )
    }

    /**
     * Safe policy for the byte-identical merge family. When the top score is shared by
     * both a left- and a right-side merge template (the real bank has plain merge plus
     * both sides, all the same pixels), the side is unknowable from pixels alone, so the
     * result is the unsided `maneuver_merge` (STRAIGHT + MERGE) — never EASY_LEFT/RIGHT.
     * Partial banks that contain only one side keep the documented specificity tie-break
     * (the existing `score ties break toward the more specific family name` test).
     */
    private fun resolveIdenticalMergeTie(top: List<Pair<String, Double>>): Pair<String, Double>? {
        val merge = top.filter { it.first.lowercase().contains("merge") }
        if (merge.size < 2) return null
        val sides = merge.map { (name, _) ->
            val n = name.lowercase()
            when {
                n.contains("left") -> "left"
                n.contains("right") -> "right"
                else -> null
            }
        }.toSet()
        if (!(sides.contains("left") && sides.contains("right"))) return null
        val plain = merge.firstOrNull { (name, _) ->
            val n = name.lowercase()
            !n.contains("left") && !n.contains("right")
        }
        return (plain?.first ?: "maneuver_merge") to merge.first().second
    }
}

/**
 * The maneuver_* template source — **runtime-only**, rendered on-device from the
 * *installed* Maps package:
 *
 *  - [ManeuverRenderer] renders the family from the installed Maps APK (main Maps, else
 *    Maps GO) into `filesDir/templates/<stamp>/` (white background, M0-round-8 renderer).
 *    It always matches the glyphs the device's Maps actually draws, so the matcher
 *    survives Maps updates: [refreshIfStale] compares the package's version stamp
 *    (versionName + lastUpdateTime) against the store's and re-renders when it changes.
 *  - **No bundled fallback.** The 64 rendered Google Maps PNGs under `assets/maneuvers`
 *    were removed from the app (field notes): no Maps artwork
 *    ships in the APK. When the on-device store is absent, empty or unreadable, [templates]
 *    returns an empty list; [IconMatcher] then matches nothing and NavDumper's text-only
 *    parser path decides the maneuver (the destination-icon branch stays unavailable
 *    until a template store exists).
 *
 * [noteResult] adds a second trigger: a run of icons that match nothing (glyphs redrawn
 * without a version bump, or a resource rename) forces one re-render attempt.
 *
 * Thread-safe; refreshes run off the calling (notification-listener) thread.
 */
object TemplateBank {
    private const val TAG = "TemplateBank"
    private const val MIN_TEMPLATES = 40
    private const val HEALTH_FAILS = 8
    private const val STAMP_CHECK_MS = 5 * 60 * 1000L

    @Volatile
    private var cache: List<IconMatcher.Template>? = null

    /** Version stamp the cached templates came from (null = no on-device store loaded). */
    @Volatile
    private var cacheStamp: String? = null

    @Volatile
    private var rendering = false

    @Volatile
    private var lastStampCheckMs = 0L

    private var failStreak = 0

    /**
     * Fast path: cached templates, else load the on-device store. Never loads bundled
     * assets — there are none. If the store is missing/empty/unreadable the returned
     * list is empty and the caller falls back to the text-only parser path.
     */
    fun templates(context: Context): List<IconMatcher.Template> {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val storeStamp = readStamp(context)
            val fromStore = storeStamp?.let { loadDir(storeDir(context, it)) }
            // A sparse store is still used (better than matching nothing); the next
            // [refreshIfStale] re-renders a complete one, and [doRefresh] only replaces
            // the store when the fresh render reaches [MIN_TEMPLATES].
            val list = fromStore ?: emptyList()
            cache = list
            cacheStamp = if (fromStore != null) storeStamp else null
            return list
        }
    }

    /**
     * Called from the notification path (throttled) and after match failures: re-render
     * the maneuver_* family from the live Maps package when its version stamp no longer
     * matches the store, or when [HEALTH_FAILS] icons in a row matched nothing.
     */
    fun refreshIfStale(context: Context, health: Boolean = false) {
        val app = context.applicationContext
        if (rendering) return
        val now = System.currentTimeMillis()
        if (!health && now - lastStampCheckMs < STAMP_CHECK_MS) return
        lastStampCheckMs = now
        val stamp = mapsStamp(app) ?: return
        if (!health) {
            if (cacheStamp == stamp) return
        } else if (failStreak < HEALTH_FAILS) {
            return
        }
        Log.i(TAG, "template store stale or unseeded (maps=$stamp, cache=$cacheStamp, health=$health) — re-rendering")
        rendering = true
        Thread {
            try {
                doRefresh(app, stamp)
            } catch (t: Throwable) {
                Log.w(TAG, "template refresh failed: $t")
            } finally {
                rendering = false
                failStreak = 0
            }
        }.start()
    }

    /**
     * Feed matcher outcomes: 8 consecutive no-match icons force a re-render attempt even
     * when the version stamp looks unchanged.
     */
    fun noteResult(matched: Boolean) {
        failStreak = if (matched) 0 else failStreak + 1
    }

    /**
     * Version stamp of the first installed Maps package, e.g. "26.49.00…@1734123456"
     * for main Maps. Maps GO (when main Maps is absent) is prefixed with its package
     * name so its store never collides with a main-Maps store, and its updates trigger
     * a re-render too. Null when neither package is installed.
     */
    fun mapsStamp(context: Context): String? {
        for (pkg in ManeuverRenderer.PKGS) {
            val stamp = runCatching {
                val pi = context.packageManager.getPackageInfo(pkg, 0)
                "${pi.versionName}@${pi.lastUpdateTime}"
            }.getOrNull() ?: continue
            return if (pkg == ManeuverRenderer.MAPS_PKG) stamp else "$pkg:$stamp"
        }
        return null
    }

    internal fun sanitize(stamp: String): String =
        stamp.map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }.joinToString("")

    private fun doRefresh(app: Context, stamp: String) {
        val dir = File(app.filesDir, "templates")
        val stampDir = File(dir, sanitize(stamp))
        val diag = ManeuverRenderer.render(app, 192, stampDir)
        val pngs = stampDir.listFiles { f -> f.extension == "png" }?.size ?: 0
        Log.i(TAG, "refresh for $stamp: $pngs PNGs — $diag")
        if (pngs < MIN_TEMPLATES) {
            Log.w(TAG, "refresh too sparse ($pngs < $MIN_TEMPLATES); keeping previous templates")
            return
        }
        dir.mkdirs()
        File(dir, "stamp.txt").writeText(stamp)
        dir.listFiles { f -> f.isDirectory }?.forEach {
            if (it.name != stampDir.name) it.deleteRecursively()
        }
        val list = loadDir(stampDir) ?: run {
            Log.w(TAG, "reload of the fresh store failed; keeping previous templates")
            return
        }
        synchronized(this) {
            cache = list
            cacheStamp = stamp
        }
        Log.i(TAG, "template store now $stamp with ${list.size} templates")
    }

    private fun readStamp(context: Context): String? =
        runCatching { File(context.filesDir, "templates/stamp.txt").readText().trim() }
            .getOrNull()?.takeIf { it.isNotEmpty() }

    private fun storeDir(context: Context, stamp: String) =
        File(context.filesDir, "templates/${sanitize(stamp)}")

    private fun loadDir(dir: File): List<IconMatcher.Template>? {
        val files = dir.listFiles { f -> f.extension.equals("png", ignoreCase = true) }?.sortedBy { it.name }
            ?: return null
        if (files.isEmpty()) return null
        val list = ArrayList<IconMatcher.Template>(files.size)
        for (f in files) {
            loadFrom(f.inputStream(), f.name.removeSuffix(".png"))?.let { list.add(it) }
        }
        return if (list.isEmpty()) null else list
    }

    private fun loadFrom(stream: java.io.InputStream, name: String): IconMatcher.Template? =
        runCatching {
            val bmp = BitmapFactory.decodeStream(stream) ?: return@runCatching null
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val m = IconMatcher.maskOf(px, bmp.width, bmp.height) ?: return@runCatching null
            IconMatcher.Template(
                name,
                IconMatcher.downscale(m, IconMatcher.GRID),
                IconMatcher.downscaleSoft(m, IconMatcher.GRID),
            )
        }.getOrNull()
}
