package com.meow.garminhudlink

import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.nav.DirectionWords
import com.meow.garminhudlink.nav.IconMatcher
import com.meow.garminhudlink.nav.ManeuverKind
import com.meow.garminhudlink.nav.TemplateBank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for the maneuver_* template matcher (pure pixel core, JVM-friendly). */
class IconMatcherTest {

    private val WHITE = 0xFFFFFFFF.toInt()
    private val BLACK = 0xFF000000.toInt()
    private val CLEAR = 0x00000000

    private fun px(w: Int, h: Int, fill: (x: Int, y: Int) -> Int): IntArray {
        val a = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) a[y * w + x] = fill(x, y)
        return a
    }

    @Test
    fun `transparent background with bright arrow is detected and cropped`() {
        val a = px(4, 4) { _, y -> if (y < 2) WHITE else CLEAR }
        val m = IconMatcher.maskOf(a, 4, 4)!!
        assertEquals(4, m.w)
        assertEquals(2, m.h)
        assertTrue(m.data.all { it == 1 })
    }

    @Test
    fun `semi-transparent roundabout ring is included in ink mask`() {
        // Maps draws the roundabout ring at alpha 127 and the exit arrow at alpha 255
        // (2026-12-17 field icons at two roundabout exits). A >128 gate dropped
        // the ring and left only the arrow, so the icon never matched a roundabout
        // template (best wrong match 0.56) and the HUD fell back to a straight arrow.
        val RING = 0x7FFFFFFF.toInt() // white, alpha 127
        val a = px(8, 8) { x, y ->
            when {
                x == 0 || y == 0 || x == 7 || y == 7 -> CLEAR
                x in 2..5 && y in 1..6 -> WHITE // exit arrow, alpha 255
                else -> RING // ring, alpha 127
            }
        }
        val m = IconMatcher.maskOf(a, 8, 8)!!
        assertEquals(6, m.w)
        assertEquals(6, m.h)
        assertEquals(36, m.data.count { it == 1 })
        // Soft weights keep the intensity: ring ~0.5, arrow ~1.0.
        val soft = m.weights!!
        assertEquals(36, soft.size)
        assertTrue(soft.any { it in 0.45f..0.55f })
        assertTrue(soft.any { it > 0.95f })
    }

    @Test
    fun `soft weights pick correct roundabout circulation over binary winner`() {
        // Real 2026-12-22 field scores: the captured left-exit icon was 0.918 cw vs
        // 0.911 ccw on binary IoU (wrong), but 0.99 ccw vs 0.93 cw on soft cosine.
        val n = IconMatcher.GRID
        val data = IntArray(n * n) { if (it / n < n / 2) 1 else 0 }
        val ccwArc = FloatArray(n * n) { if (it / n < n / 2) 1f else 0.35f }
        val cwArc = FloatArray(n * n) { if (it / n < n / 2) 0.35f else 1f }
        // ccw's binary mask differs slightly, so cw is the binary winner.
        val ccwMask = data.copyOf().also { a -> for (i in 0 until 16) a[i] = 0 }
        val cw = IconMatcher.Template(
            "maneuver_roundabout_enter_and_exit_cw_normal_left", data.copyOf(), cwArc,
        )
        val ccw = IconMatcher.Template(
            "maneuver_roundabout_enter_and_exit_ccw_normal_left", ccwMask, ccwArc.copyOf(),
        )
        val captured = IconMatcher.Mask(n, n, data, ccwArc.copyOf())
        val hit = IconMatcher.bestMatch(captured, listOf(cw, ccw))
        assertEquals("maneuver_roundabout_enter_and_exit_ccw_normal_left", hit?.first)
        assertTrue(hit!!.second < 1.0) // binary IoU of the ccw template

        // A genuinely clockwise capture (soft arc matching cw) still picks cw.
        val cwCapture = IconMatcher.Mask(n, n, data, cwArc.copyOf())
        assertEquals(
            "maneuver_roundabout_enter_and_exit_cw_normal_left",
            IconMatcher.bestMatch(cwCapture, listOf(cw, ccw))?.first,
        )

        // Without weights (old/test templates) there is no rerank: cw stays binary-best.
        val plain = IconMatcher.Mask(n, n, data, null)
        assertEquals(
            "maneuver_roundabout_enter_and_exit_cw_normal_left",
            IconMatcher.bestMatch(plain, listOf(cw, ccw))?.first,
        )
    }

    @Test
    fun `transparent field with dark glyph is detected - Android 16 tinted bitmap`() {
        // A16 / Maps 26.49 ships the nav arrow as a black-tinted BITMAP on a
        // transparent field: corners are transparent, so polarity must come from the
        // opaque pixels, and the transparent-black field must never read as ink.
        val a = px(4, 4) { _, y -> if (y < 2) BLACK else CLEAR }
        val m = IconMatcher.maskOf(a, 4, 4)!!
        assertEquals(4, m.w)
        assertEquals(2, m.h)
        assertTrue(m.data.all { it == 1 })
    }

    @Test
    fun `opaque white background with dark arrow is detected`() {
        val a = px(4, 4) { _, y -> if (y < 2) BLACK else WHITE }
        val m = IconMatcher.maskOf(a, 4, 4)!!
        assertEquals(2, m.h)
    }

    @Test
    fun `opaque dark background with bright arrow is detected`() {
        val a = px(4, 4) { _, y -> if (y < 2) WHITE else BLACK }
        val m = IconMatcher.maskOf(a, 4, 4)!!
        assertEquals(2, m.h)
    }

    @Test
    fun `image without ink yields null mask`() {
        assertNull(IconMatcher.maskOf(IntArray(16), 4, 4))
    }

    @Test
    fun `downscale keeps grid shape and binarises halves`() {
        val n = IconMatcher.GRID
        val data = IntArray(n * n) { if (it / n < n / 2) 1 else 0 } // top half bright
        val g = IconMatcher.downscale(IconMatcher.Mask(n, n, data), n)
        assertEquals(n * n, g.size)
        assertEquals(n * n / 2, g.count { it == 1 })
        assertEquals(1, g[0])
        assertEquals(0, g[n * n / 2])
    }

    @Test
    fun `iou is one for identical and zero for disjoint masks`() {
        val a = intArrayOf(1, 1, 0, 0)
        assertEquals(1.0, IconMatcher.iou(a, a), 1e-9)
        assertEquals(0.0, IconMatcher.iou(a, intArrayOf(0, 0, 1, 1)), 1e-9)
    }

    @Test
    fun `bestMatch picks the identical template and honours the threshold`() {
        val m = IconMatcher.maskOf(px(8, 8) { x, _ -> if (x < 4) WHITE else CLEAR }, 8, 8)!!
        val g = IconMatcher.downscale(m, IconMatcher.GRID)
        assertEquals(
            "maneuver_turn_normal_left",
            IconMatcher.bestMatch(m, listOf(IconMatcher.Template("maneuver_turn_normal_left", g)))?.first,
        )
        val checker = IntArray(IconMatcher.GRID * IconMatcher.GRID) { if (it % 2 == 0) 1 else 0 }
        assertNull(IconMatcher.bestMatch(m, listOf(IconMatcher.Template("maneuver_u_turn_left", checker))))
    }

    @Test
    fun `argmax picks the HIGHEST score - regression against inverted comparator`() {
        val m = IconMatcher.maskOf(px(8, 8) { x, _ -> if (x < 4) WHITE else CLEAR }, 8, 8)!!
        val g = IconMatcher.downscale(m, IconMatcher.GRID)
        val nearMiss = IntArray(g.size) { if (it % 20 == 0) 0 else 1 } // iou ~0.95
        val templates = listOf(
            IconMatcher.Template("maneuver_turn_sharp_left", nearMiss),
            IconMatcher.Template("maneuver_turn_normal_left", g),      // iou 1.0
        )
        assertEquals("maneuver_turn_normal_left", IconMatcher.bestMatch(m, templates)?.first)
        assertEquals("maneuver_turn_normal_left", IconMatcher.bestCandidate(m, templates)?.first)
    }

    @Test
    fun `state glyphs are excluded from match candidates but visible to bestCandidate`() {
        val m = IconMatcher.maskOf(px(8, 8) { x, _ -> if (x < 4) WHITE else CLEAR }, 8, 8)!!
        val g = IconMatcher.downscale(m, IconMatcher.GRID)
        val near = g.copyOf().also { it[0] = 0 } // one cell off: iou ~0.998
        val templates = listOf(
            IconMatcher.Template("maneuver_depart", g),          // excluded, best IoU
            IconMatcher.Template("maneuver_turn_normal_left", near),
        )
        // diagnostics see the excluded family when it wins
        assertEquals("maneuver_depart", IconMatcher.bestCandidate(m, templates)?.first)
        // …but the match answer skips it
        assertEquals(
            "maneuver_turn_normal_left",
            IconMatcher.bestMatch(m, templates)?.first,
        )
    }

    @Test
    fun `sanitize makes version stamps safe as directory names`() {
        assertEquals(
            "26.49.00.1032234246_1734123456_beta",
            TemplateBank.sanitize("26.49.00.1032234246@1734123456+beta"),
        )
    }

    @Test
    fun `score ties break toward the more specific family name`() {
        val m = IconMatcher.maskOf(px(8, 8) { x, _ -> if (x < 4) WHITE else CLEAR }, 8, 8)!!
        val g = IconMatcher.downscale(m, IconMatcher.GRID)
        assertEquals(
            "maneuver_merge_left",
            IconMatcher.bestMatch(
                m,
                listOf(
                    IconMatcher.Template("maneuver_merge", g),
                    IconMatcher.Template("maneuver_merge_left", g),
                ),
            )?.first,
        )
    }

    @Test
    fun `identical merge assets resolve to straight, never easy right`() {
        // field notes: bundled maneuver_merge, _merge_left and _merge_right are
        // byte-identical (MD5 17D0…1D7B). The old underscore/name tie-break therefore
        // always returned maneuver_merge_right → EASY_RIGHT for a straight merge.
        val m = IconMatcher.maskOf(px(8, 8) { x, _ -> if (x < 4) WHITE else CLEAR }, 8, 8)!!
        val g = IconMatcher.downscale(m, IconMatcher.GRID)
        val bank = listOf(
            IconMatcher.Template("maneuver_merge", g),
            IconMatcher.Template("maneuver_merge_left", g),
            IconMatcher.Template("maneuver_merge_right", g),
        )
        val hit = IconMatcher.bestMatch(m, bank)
        assertEquals("maneuver_merge", hit?.first)
        val dir = DirectionWords.fromIconName(hit!!.first)!!
        assertEquals(ManeuverKind.MERGE, dir.kind)
        assertEquals(HudAngle.STRAIGHT, dir.angle)

        // The diagnostics entry point resolves the same conflict (production currently
        // feeds bestCandidate's result into NavParser's icon cross-check).
        assertEquals("maneuver_merge", IconMatcher.bestCandidate(m, bank)?.first)

        // Even a bank that only carries the two side variants collapses to straight
        // rather than silently picking EASY_LEFT/EASY_RIGHT from identical pixels.
        val sidesOnly = listOf(
            IconMatcher.Template("maneuver_merge_left", g),
            IconMatcher.Template("maneuver_merge_right", g),
        )
        assertEquals("maneuver_merge", IconMatcher.bestMatch(m, sidesOnly)?.first)
        assertEquals("maneuver_merge", IconMatcher.bestCandidate(m, sidesOnly)?.first)
    }
}
