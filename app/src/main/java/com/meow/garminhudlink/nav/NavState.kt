package com.meow.garminhudlink.nav

import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.hud.HudOutType

/** What Maps' maneuver text means, beyond the raw arrow angle. */
enum class ManeuverKind {
    NONE, TURN, UTURN, ROUNDABOUT, MERGE, FORK, KEEP, CONTINUE, ARRIVE, DEPART, RECALC, NAME_CHANGE,
}

/** Distance units seen in Maps subText ("35 km", "4.6 mi"). */
enum class DistUnit { M, KM, MI, FT }

/**
 * M2 live navigation state — the merged, deduped view of the Maps notification stream.
 *
 * Field sources (confirmed on-device 2026-12-13, field notes):
 *  - distanceM  ← android.title (SpannableString! "450 m", "1,0 km", "0 m")
 *  - angle/type/kind ← android.text maneuver words (EN/PL/DE tables) or the icon's
 *    maneuver_* resource name (cross-check/fallback)
 *  - street     ← android.text when it is a bare street name ("Przykładowa", "DW000")
 *  - remainMin/remainDist/etaClock ← android.subText, split on "·":
 *    "39 min · 35 km · Będziesz o 16:26"
 *  - recalc     ← android.text == "Zmieniam trasę..." / "Recalculating…" — the last
 *    good state is held (subText goes empty while recalculating).
 */
data class NavState(
    val distanceM: Int? = null,
    val angle: HudAngle? = null,
    val type: HudOutType = HudOutType.LANE,
    val rbExit: HudAngle? = null,
    val kind: ManeuverKind = ManeuverKind.NONE,
    val remainMin: Int? = null,
    val remainDist: Double? = null,
    val remainDistUnit: DistUnit = DistUnit.KM,
    val etaClock: String? = null,
    val street: String? = null,
    val recalc: Boolean = false,
    val updatedAtMs: Long = 0,
    val rawTitle: String? = null,
    val rawText: String? = null,
    val rawSub: String? = null,
) {
    /** Content equality — updatedAt/raw fields ignored, so identical re-posts don't re-push. */
    fun sameContent(o: NavState?): Boolean =
        o != null &&
            o.distanceM == distanceM && o.angle == angle && o.type == type && o.rbExit == rbExit &&
            o.kind == kind && o.remainMin == remainMin && o.remainDist == remainDist &&
            o.remainDistUnit == remainDistUnit && o.etaClock == etaClock &&
            o.street == street && o.recalc == recalc
}