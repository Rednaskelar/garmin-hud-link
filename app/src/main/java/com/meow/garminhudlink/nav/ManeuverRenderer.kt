package com.meow.garminhudlink.nav

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import java.io.File
import java.io.FileOutputStream

/**
 * M0 round 8: render Google Maps' maneuver-arrow vectors to PNGs on-device.
 *
 * Why on-device: `aapt2 dump resources` on the user's exact Maps version
 * (26.49.00.1032234246, pulled via adb) revealed the complete `maneuver_*` family —
 * 64 drawables, ids 0x7f080901..0x7f080940: turn normal/sharp/slight × L/R, u-turns,
 * forks, merges, keeps, on/off-ramp × 6 variants each, roundabouts (enter/exit ×
 * CW/CCW × 8 directional variants), straight, arrive, depart, destination,
 * name-change. But they are binary AXML **vectors** (res/xxx.xml), not PNGs — they
 * cannot be lifted out of the APK as bitmaps. The device's own VectorDrawable
 * renderer produces crisp PNGs at any size, and this also proves the resources are
 * loadable cross-process (the same question round 7's loadDrawable test asks).
 *
 * Names are resolved at runtime via getIdentifier so the list survives Maps updates;
 * the aapt2 ids are kept in comments as ground truth for this version.
 *
 * Only rendered output is ever written (to app-private storage); no Google Maps
 * artwork is bundled or redistributed with the app (field notes).
 */
object ManeuverRenderer {
    const val MAPS_PKG = "com.google.android.apps.maps"
    const val NAVLITE_PKG = "com.google.android.apps.navlite"

    /**
     * Packages whose `maneuver_*` family is tried, in preference order: main Maps, then
     * Maps GO. The first package that resolves at least one family member supplies the
     * whole render; both are listed in the manifest `<queries>`.
     */
    val PKGS: List<String> = listOf(MAPS_PKG, NAVLITE_PKG)

    /**
     * The maneuver_* family + arrive icons, from aapt2 on Maps 26.49.00
     * (maneuver_* = 0x7f080901..0x7f080940; arrive_left = 0x7f080297,
     * ic_arrive_left = 0x7f080646, ic_arrive_right = 0x7f080648).
     */
    val NAMES: List<String> = listOf(
        "maneuver_depart",
        "maneuver_destination",
        "maneuver_destination_left",
        "maneuver_destination_right",
        "maneuver_destination_straight",
        "maneuver_fork_left",
        "maneuver_fork_right",
        "maneuver_keep_left",
        "maneuver_keep_right",
        "maneuver_merge",
        "maneuver_merge_left",
        "maneuver_merge_right",
        "maneuver_name_change",
        "maneuver_off_ramp_keep_left",
        "maneuver_off_ramp_keep_right",
        "maneuver_off_ramp_normal_left",
        "maneuver_off_ramp_normal_right",
        "maneuver_off_ramp_sharp_left",
        "maneuver_off_ramp_sharp_right",
        "maneuver_off_ramp_slight_left",
        "maneuver_off_ramp_slight_right",
        "maneuver_off_ramp_u_turn_left",
        "maneuver_off_ramp_u_turn_right",
        "maneuver_on_ramp_keep_left",
        "maneuver_on_ramp_keep_right",
        "maneuver_on_ramp_normal_left",
        "maneuver_on_ramp_normal_right",
        "maneuver_on_ramp_sharp_left",
        "maneuver_on_ramp_sharp_right",
        "maneuver_on_ramp_slight_left",
        "maneuver_on_ramp_slight_right",
        "maneuver_on_ramp_u_turn_left",
        "maneuver_on_ramp_u_turn_right",
        "maneuver_roundabout_enter_and_exit_ccw",
        "maneuver_roundabout_enter_and_exit_ccw_normal_left",
        "maneuver_roundabout_enter_and_exit_ccw_normal_right",
        "maneuver_roundabout_enter_and_exit_ccw_sharp_left",
        "maneuver_roundabout_enter_and_exit_ccw_sharp_right",
        "maneuver_roundabout_enter_and_exit_ccw_slight_left",
        "maneuver_roundabout_enter_and_exit_ccw_slight_right",
        "maneuver_roundabout_enter_and_exit_ccw_straight",
        "maneuver_roundabout_enter_and_exit_ccw_u_turn",
        "maneuver_roundabout_enter_and_exit_cw",
        "maneuver_roundabout_enter_and_exit_cw_normal_left",
        "maneuver_roundabout_enter_and_exit_cw_normal_right",
        "maneuver_roundabout_enter_and_exit_cw_sharp_left",
        "maneuver_roundabout_enter_and_exit_cw_sharp_right",
        "maneuver_roundabout_enter_and_exit_cw_slight_left",
        "maneuver_roundabout_enter_and_exit_cw_slight_right",
        "maneuver_roundabout_enter_and_exit_cw_straight",
        "maneuver_roundabout_enter_and_exit_cw_u_turn",
        "maneuver_roundabout_enter_ccw",
        "maneuver_roundabout_enter_cw",
        "maneuver_roundabout_exit_ccw",
        "maneuver_roundabout_exit_cw",
        "maneuver_straight",
        "maneuver_turn_normal_left",
        "maneuver_turn_normal_right",
        "maneuver_turn_sharp_left",
        "maneuver_turn_sharp_right",
        "maneuver_turn_slight_left",
        "maneuver_turn_slight_right",
        "maneuver_u_turn_left",
        "maneuver_u_turn_right",
        "arrive_left",
        "ic_arrive_left",
        "ic_arrive_right",
    )

    /**
     * Renders every [NAMES] drawable to a [sizePx]×[sizePx] PNG (white background so
     * black artwork stays visible) into [dir]. The template store passes
     * `filesDir/templates/<stamp>`; the default `filesDir/nav-dumps` is only the
     * dev-mode "render maneuvers" button target. Tries main Maps, then Maps GO.
     * Returns a one-line diagnostic for the UI + log (which package was used, or why
     * none was usable).
     */
    fun render(context: Context, sizePx: Int = 192, dir: File = File(context.filesDir, "nav-dumps")): String {
        val unavailable = mutableListOf<String>()
        var chosenPkg: String? = null
        var chosenRes: Resources? = null
        for (candidate in PKGS) {
            val r: Resources = try {
                context.packageManager.getResourcesForApplication(candidate)
            } catch (e: Exception) {
                unavailable += "$candidate unavailable (${e.javaClass.simpleName}: ${e.message})"
                continue
            }
            val hasFamily = NAMES.any { name ->
                (runCatching { r.getIdentifier(name, "drawable", candidate) }.getOrNull() ?: 0) != 0
            }
            if (!hasFamily) {
                unavailable += "$candidate has no maneuver_* drawables"
                continue
            }
            chosenPkg = candidate
            chosenRes = r
            break
        }
        val pkg = chosenPkg
            ?: return "Maps resources unavailable: " + unavailable.joinToString("; ")
        val res = chosenRes ?: return "Maps resources unavailable: $pkg"
        dir.mkdirs()
        var ok = 0
        val failures = mutableListOf<String>()
        for (name in NAMES) {
            val id = runCatching { res.getIdentifier(name, "drawable", pkg) }.getOrNull() ?: 0
            if (id == 0) {
                failures += "$name: not found"
                continue
            }
            val d: Drawable? = runCatching { res.getDrawable(id, null) }.getOrNull()
            if (d == null) {
                failures += "$name: load failed"
                continue
            }
            val out = runCatching {
                val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                c.drawColor(Color.WHITE)
                d.setBounds(0, 0, sizePx, sizePx)
                d.draw(c)
                FileOutputStream(File(dir, "$name.png")).use {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bmp.recycle()
            }
            if (out.isSuccess) ok++ else failures += "$name: ${fmtErr(out.exceptionOrNull())}"
        }
        val head = "rendered $ok/${NAMES.size} maneuver PNGs @ ${sizePx}px from $pkg"
        return if (failures.isEmpty()) head else "$head | failures(${failures.size}): " +
            failures.joinToString("; ")
    }

    private fun fmtErr(t: Throwable?): String =
        t?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "null"
}
