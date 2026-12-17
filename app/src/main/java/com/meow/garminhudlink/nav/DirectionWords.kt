package com.meow.garminhudlink.nav

import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.hud.HudOutType

/** A resolved maneuver: HUD arrow angle + decoration + semantic kind. */
data class DirectionHit(
    val angle: HudAngle,
    val type: HudOutType = HudOutType.LANE,
    val rbExit: HudAngle? = null,
    val kind: ManeuverKind = ManeuverKind.TURN,
)

/**
 * EN/PL/DE maneuver-word tables — built from the 2026-12-13 drive corpus (PL) plus the
 * known Maps string sets for EN/DE (field notes).
 *
 * Matching is diacritic-tolerant: [norm] lowercases and strips Polish/German umlauts, so
 * "Skręć w prawo", "Skręć w prawo" and "skrec w prawo" all collapse to "skrec w prawo".
 * Order matters — specific phrases ("slight right") must win over generic ones ("right").
 *
 * Every phrase is matched on whole words (see [rx]). Substring matching turned ordinary
 * street names into maneuvers: "Brighton Road"/"Wright Street" → RIGHT, "A180"/"B180" →
 * U-turn, "Wendenstraße" → U-turn, "Rondo …" → roundabout, "Destination …" → OFF.
 * Real corpus street names in the negative test set stay street names.
 */
object DirectionWords {

    private val DIACRITICS = mapOf(
        'ą' to 'a', 'ć' to 'c', 'ę' to 'e', 'ł' to 'l', 'ń' to 'n', 'ó' to 'o',
        'ś' to 's', 'ź' to 'z', 'ż' to 'z', 'ä' to 'a', 'ö' to 'o', 'ü' to 'u',
    )

    /**
     * Collapse NBSP (U+00A0), narrow NBSP (U+202F), thin/figure/ideographic spaces and
     * ordinary whitespace runs to one ASCII space, then trim. Real dumps use U+00A0
     * ("0 m", "900 m · Skręć w lewo", "1,3 km") and the JVM `\\s` does not match it, so
     * every parser entry point normalizes through here before regex matching.
     */
    private val SPACE_RUN = Regex("[\\s\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+")

    fun normalizeSpaces(s: String): String = SPACE_RUN.replace(s, " ").trim()

    /** lowercase + strip diacritics + ß→ss; NBSP/thin spaces are normalized first. */
    fun norm(s: String): String {
        val n = normalizeSpaces(s)
        val sb = StringBuilder(n.length)
        for (ch in n.lowercase()) {
            if (ch == 'ß') { sb.append("ss"); continue }
            sb.append(DIACRITICS[ch] ?: ch)
        }
        return sb.toString()
    }

    /**
     * Build a whole-word phrase regex for text already passed through [norm].
     * `(?<![a-z0-9])…(?![a-z0-9])` is the "not glued to another word" test: it keeps
     * "Brighton Road"/"Wright Street" from matching "right", "A180"/"B180" from matching
     * "180", "Wendenstraße" from matching "wenden" and "Prostokątna" from matching
     * "prosto". Both sides are needed — a plain `\\b180\\b` still matches "A180".
     */
    private fun rx(vararg phrases: String): Regex = Regex(
        phrases.joinToString("|") {
            "(?<![a-z0-9])" + Regex.escape(norm(it)) + "(?![a-z0-9])"
        },
    )

    private val LEFT_RE = rx("lewo", "left", "links")
    private val RIGHT_RE = rx("prawo", "right", "rechts")
    private val STRAIGHT_RE = rx("prosto", "straight", "geradeaus")

    /** Turn-angle phrase table, specific → generic. */
    private val TURNS: List<Pair<Regex, DirectionHit>> = listOf(
        // PL (observed in the drive corpus)
        rx("skrec w prawo") to DirectionHit(HudAngle.RIGHT),
        rx("skrec w lewo") to DirectionHit(HudAngle.LEFT),
        rx("lekko w prawo") to DirectionHit(HudAngle.EASY_RIGHT),
        rx("lekko w lewo") to DirectionHit(HudAngle.EASY_LEFT),
        rx("ostro w prawo") to DirectionHit(HudAngle.SHARP_RIGHT),
        rx("ostro w lewo") to DirectionHit(HudAngle.SHARP_LEFT),
        // EN — "Turn slightly left/right" (Maps EN wording) must beat the plain turn
        // entries farther down; "slightly"/"slight" with a side is a slight turn.
        rx("turn slightly right", "turn slight right", "slightly right", "slight right") to DirectionHit(HudAngle.EASY_RIGHT),
        rx("turn slightly left", "turn slight left", "slightly left", "slight left") to DirectionHit(HudAngle.EASY_LEFT),
        rx("bear right") to DirectionHit(HudAngle.EASY_RIGHT),
        rx("bear left") to DirectionHit(HudAngle.EASY_LEFT),
        rx("sharp right") to DirectionHit(HudAngle.SHARP_RIGHT),
        rx("sharp left") to DirectionHit(HudAngle.SHARP_LEFT),
        rx("turn right") to DirectionHit(HudAngle.RIGHT),
        rx("right turn") to DirectionHit(HudAngle.RIGHT),
        rx("turn left") to DirectionHit(HudAngle.LEFT),
        rx("left turn") to DirectionHit(HudAngle.LEFT),
        // DE — "Biegen Sie rechts/links ab" and its leicht/scharf variants (German Maps
        // phrasing; no German drive corpus for turns yet → medium confidence), plus the
        // corpus forms "Bieg rechts" / "nach rechts" / "rechts abbiegen".
        rx("biegen sie leicht rechts ab") to DirectionHit(HudAngle.EASY_RIGHT),
        rx("biegen sie leicht links ab") to DirectionHit(HudAngle.EASY_LEFT),
        rx("biegen sie scharf rechts ab") to DirectionHit(HudAngle.SHARP_RIGHT),
        rx("biegen sie scharf links ab") to DirectionHit(HudAngle.SHARP_LEFT),
        rx("biegen sie rechts ab") to DirectionHit(HudAngle.RIGHT),
        rx("biegen sie links ab") to DirectionHit(HudAngle.LEFT),
        rx("rechts abbiegen") to DirectionHit(HudAngle.RIGHT),
        rx("bieg rechts") to DirectionHit(HudAngle.RIGHT),
        rx("nach rechts") to DirectionHit(HudAngle.RIGHT),
        rx("links abbiegen") to DirectionHit(HudAngle.LEFT),
        rx("bieg links") to DirectionHit(HudAngle.LEFT),
        rx("nach links") to DirectionHit(HudAngle.LEFT),
        rx("leicht rechts") to DirectionHit(HudAngle.EASY_RIGHT),
        rx("leicht links") to DirectionHit(HudAngle.EASY_LEFT),
        rx("scharf rechts") to DirectionHit(HudAngle.SHARP_RIGHT),
        rx("scharf links") to DirectionHit(HudAngle.SHARP_LEFT),
        // generic fallbacks last
        rx("right") to DirectionHit(HudAngle.RIGHT),
        rx("left") to DirectionHit(HudAngle.LEFT),
    )

    /** "jedź dalej"/"jedź dalej" normalize to the same phrase — keep one copy. */
    private val CONTINUE_RE = rx(
        "straight", "continue", "keep going", "geradeaus", "weiter",
        "jedz dalej", "prosto",
    )

    private val RECALC_RE = rx(
        "zmieniam trase", "recalculating", "neue route", "umleitung", "rerouting", "route wird",
    )

    fun isRecalc(raw: String): Boolean = RECALC_RE.containsMatchIn(norm(raw))

    // --- phrase families ---

    private val UTURN_RE = Regex(
        "(?<![a-z0-9])(?:u-turn|uturn|turn around|zawroc|zawracaj|wenden|180)(?![a-z0-9])",
    )

    /** Polish "rondo" inflections only — "Rondowa" (a street) must not match. */
    private val ROUNDABOUT_RE = Regex(
        "(?<![a-z0-9])(?:roundabout|kreisverkehr|rondo|ronda|rondzie|rondem|rondka|rondko|rondku|rondach)(?![a-z0-9])",
    )

    /** "Rondo Przykładowe" is a street/landmark name unless the same string also carries
     *  a movement/exit instruction ("Na rondzie skręć w lewo", "Rondo, drugi zjazd"). */
    private val RONDO_STREET_RE = Regex("^rondo\\s+[a-z0-9]")
    private val ROUNDABOUT_ACTION_RE = rx(
        "skrec", "skrecaj", "jedz", "wjedz", "wyjedz", "zjedz", "przejedz",
        "wyjazd", "zjazd", "take", "enter", "exit", "leave",
        "prosto", "lewo", "prawo", "left", "right", "straight",
    )

    private val KEEP_LEFT_RE = rx(
        "keep left", "left keep", "links halten", "bleiben sie links", "trzymaj sie lewo",
    )
    private val KEEP_RIGHT_RE = rx(
        "keep right", "right keep", "rechts halten", "bleiben sie rechts", "trzymaj sie prawo",
    )

    private val MERGE_RE = rx(
        "merge", "zusammenfuhrung", "wlacz sie", "scel sie", "scal sie",
        "auffahrt", "einfahrt", "on ramp", "on-ramp",
    )

    private val FORK_RE = rx("fork", "gabelung", "teilt sich")

    private val ARRIVE_RE = Regex(
        "(?<![a-z0-9])(?:arriv(?:e|ed|es|ing)|at your destination|at destination|destination reached|" +
            "ziel erreicht\\w*|angekommen|ankunft|" +
            "dojechal\\w*|dotarl\\w*|jestes? na miejscu)(?![a-z0-9])",
    )

    private val DEPART_RE = Regex("(?<![a-z0-9])depart(?:s|ed|ing)?(?![a-z0-9])")

    /** Off-ramp / exit wording. Side is optional; right-hand traffic is the default
     *  ("Exit onto A4", "Take exit 42", DE "Ausfahrt 56a …") — the same default the icon
     *  path uses for generic ramp/exit glyphs. */
    private val EXIT_RE = rx(
        "exit", "ausfahrt", "abfahrt", "zjazd", "wyjazd", "ramp", "off ramp", "off-ramp",
    )

    /**
     * Resolve maneuver text → [DirectionHit], or null when it is a bare street name /
     * unrecognized. Handles roundabouts, keep/merge/fork, U-turns, exit wording,
     * arrive/depart and the turn-angle table.
     */
    fun match(raw: String): DirectionHit? {
        val t = norm(raw)
        if (t.isEmpty()) return null

        // --- U-turns (before the plain-turn table; "turn around" must not read as TURN).
        // Word boundaries matter here: "Wendenstraße" and "A180"/"B180" are streets. ---
        if (UTURN_RE.containsMatchIn(t)) {
            val angle = when {
                LEFT_RE.containsMatchIn(t) -> HudAngle.LEFT_DOWN
                RIGHT_RE.containsMatchIn(t) -> HudAngle.RIGHT_DOWN
                else -> HudAngle.LEFT_DOWN
            }
            return DirectionHit(angle, HudOutType.LANE, null, ManeuverKind.UTURN)
        }

        // --- Roundabouts --- ("rond" catches rondo/rondzie/rondka).
        // Text never carries the circulation direction; right-hand traffic (both users'
        // countries) circulates CCW → RightRoundabout decoration (Garmin §5.3). The exit
        // side is the arrow AND the repeated byte-2 exit angle. "prosto"/"straight"
        // ("Na rondzie jedź prosto") is a straight-through roundabout exit, not LEFT.
        val roundabout = ROUNDABOUT_RE.containsMatchIn(t) &&
            !(RONDO_STREET_RE.containsMatchIn(t) && !ROUNDABOUT_ACTION_RE.containsMatchIn(t))
        if (roundabout) {
            val angle = when {
                LEFT_RE.containsMatchIn(t) -> HudAngle.LEFT
                RIGHT_RE.containsMatchIn(t) -> HudAngle.RIGHT
                STRAIGHT_RE.containsMatchIn(t) -> HudAngle.STRAIGHT
                else -> HudAngle.LEFT
            }
            return DirectionHit(angle, HudOutType.RIGHT_ROUNDABOUT, angle, ManeuverKind.ROUNDABOUT)
        }

        // --- Keep left/right ---
        if (KEEP_LEFT_RE.containsMatchIn(t)) {
            return DirectionHit(HudAngle.EASY_LEFT, HudOutType.LANE, null, ManeuverKind.KEEP)
        }
        if (KEEP_RIGHT_RE.containsMatchIn(t)) {
            return DirectionHit(HudAngle.EASY_RIGHT, HudOutType.LANE, null, ManeuverKind.KEEP)
        }

        // --- Merge (also on-ramp wording: "Auffahrt", "on ramp") ---
        if (MERGE_RE.containsMatchIn(t)) {
            val angle = when {
                LEFT_RE.containsMatchIn(t) -> HudAngle.EASY_LEFT
                RIGHT_RE.containsMatchIn(t) -> HudAngle.EASY_RIGHT
                else -> HudAngle.STRAIGHT
            }
            return DirectionHit(angle, HudOutType.LANE, null, ManeuverKind.MERGE)
        }

        // --- Fork ---
        if (FORK_RE.containsMatchIn(t)) {
            val angle = if (LEFT_RE.containsMatchIn(t)) HudAngle.EASY_LEFT else HudAngle.EASY_RIGHT
            return DirectionHit(angle, HudOutType.LANE, null, ManeuverKind.FORK)
        }

        // --- Arrive / depart ---
        // "destination" alone is deliberately NOT an arrival phrase: "Destination Drive"
        // is a street. Explicit arrival wording ("arrived", "at your destination",
        // "Jesteś na miejscu", "Ziel erreicht") is required; the destination *icon* is
        // handled by the caller (NavParser) and by fromIconName().
        if (ARRIVE_RE.containsMatchIn(t)) {
            return DirectionHit(HudAngle.AS_DIRECTION, HudOutType.OFF, null, ManeuverKind.ARRIVE)
        }
        if (DEPART_RE.containsMatchIn(t)) {
            return DirectionHit(HudAngle.AS_DIRECTION, HudOutType.OFF, null, ManeuverKind.DEPART)
        }

        // --- Exit / ramp wording ("Exit onto A4", "Take exit 42", "Ausfahrt 56a …") ---
        if (EXIT_RE.containsMatchIn(t)) {
            val angle = if (LEFT_RE.containsMatchIn(t)) HudAngle.EASY_LEFT else HudAngle.EASY_RIGHT
            return DirectionHit(angle, HudOutType.LANE, null, ManeuverKind.FORK)
        }

        // --- Continue straight ---
        if (CONTINUE_RE.containsMatchIn(t)) {
            return DirectionHit(HudAngle.STRAIGHT, HudOutType.LANE, null, ManeuverKind.CONTINUE)
        }

        // --- Turn-angle table ---
        for ((re, hit) in TURNS) {
            if (re.containsMatchIn(t)) return hit
        }
        return null
    }

    /**
     * Fallback/cross-check path: map a `maneuver_*` resource name (the arrow icon's identity,
     * round 8) to a DirectionHit. Names come from the 64-entry maneuver_* family found in
     * the Maps APK (field notes).
     */
    fun fromIconName(name: String): DirectionHit? {
        val n = name.lowercase()
        if (n.contains("u_turn_left")) return DirectionHit(HudAngle.LEFT_DOWN, HudOutType.LANE, null, ManeuverKind.UTURN)
        if (n.contains("u_turn_right")) return DirectionHit(HudAngle.RIGHT_DOWN, HudOutType.LANE, null, ManeuverKind.UTURN)
        if (n.contains("turn_sharp_left")) return DirectionHit(HudAngle.SHARP_LEFT, HudOutType.LANE, null, ManeuverKind.TURN)
        if (n.contains("turn_sharp_right")) return DirectionHit(HudAngle.SHARP_RIGHT, HudOutType.LANE, null, ManeuverKind.TURN)
        if (n.contains("turn_slight_left")) return DirectionHit(HudAngle.EASY_LEFT, HudOutType.LANE, null, ManeuverKind.TURN)
        if (n.contains("turn_slight_right")) return DirectionHit(HudAngle.EASY_RIGHT, HudOutType.LANE, null, ManeuverKind.TURN)
        if (n.contains("turn_normal_left")) return DirectionHit(HudAngle.LEFT, HudOutType.LANE, null, ManeuverKind.TURN)
        if (n.contains("turn_normal_right")) return DirectionHit(HudAngle.RIGHT, HudOutType.LANE, null, ManeuverKind.TURN)
        if (n.contains("keep_left")) return DirectionHit(HudAngle.EASY_LEFT, HudOutType.LANE, null, ManeuverKind.KEEP)
        if (n.contains("keep_right")) return DirectionHit(HudAngle.EASY_RIGHT, HudOutType.LANE, null, ManeuverKind.KEEP)
        if (n.contains("merge")) {
            // merge_left/merge_right carry the side; plain merge stays straight.
            val angle = when {
                n.contains("merge_left") -> HudAngle.EASY_LEFT
                n.contains("merge_right") -> HudAngle.EASY_RIGHT
                else -> HudAngle.STRAIGHT
            }
            return DirectionHit(angle, HudOutType.LANE, null, ManeuverKind.MERGE)
        }
        if (n.contains("fork")) {
            return if (n.contains("left")) DirectionHit(HudAngle.EASY_LEFT, HudOutType.LANE, null, ManeuverKind.FORK)
            else DirectionHit(HudAngle.EASY_RIGHT, HudOutType.LANE, null, ManeuverKind.FORK)
        }
        if (n.contains("roundabout")) {
            // Garmin §5.3: the TYPE byte carries the circulation (CCW exits →
            // RightRoundabout, CW → LeftRoundabout); the exit angle is the arrow the
            // driver takes and byte 2 repeats it. A U-turn at a roundabout is Down.
            // No circulation token → assume CCW: right-hand traffic is both users' world.
            val cw = n.contains("cw") && !n.contains("ccw")
            val type = if (cw) HudOutType.LEFT_ROUNDABOUT else HudOutType.RIGHT_ROUNDABOUT
            val angle = when {
                n.contains("u_turn") -> HudAngle.DOWN
                n.contains("sharp_left") -> HudAngle.SHARP_LEFT
                n.contains("sharp_right") -> HudAngle.SHARP_RIGHT
                n.contains("slight_left") -> HudAngle.EASY_LEFT
                n.contains("slight_right") -> HudAngle.EASY_RIGHT
                n.contains("straight") -> HudAngle.STRAIGHT
                n.contains("left") -> HudAngle.LEFT
                n.contains("right") -> HudAngle.RIGHT
                else -> HudAngle.LEFT
            }
            return DirectionHit(angle, type, angle, ManeuverKind.ROUNDABOUT)
        }
        // --- Ramps / exits (field-proven 2026-12-14: on/off-ramp names contain NO
        // "turn" token, so they fell through to null and street text won → HUD stuck
        // on STRAIGHT through whole ramp stretches). Side AND modifier decide; a
        // flattening to EASY_* painted normal ramp turns as slight bends. Roundabout
        // exits are handled above and must stay ahead of the generic "exit" catch. ---
        if (n.contains("on_ramp")) {
            return DirectionHit(rampAngle(n), HudOutType.LANE, null, ManeuverKind.MERGE)
        }
        if (n.contains("off_ramp")) {
            // Same modifier-aware mapping as on_ramp (field notes: off_ramp_sharp_left
            // used to flatten to LEFT, off_ramp_slight_right to RIGHT).
            return DirectionHit(rampAngle(n), HudOutType.LANE, null, ManeuverKind.TURN)
        }
        if (n.contains("ramp") || n.contains("exit")) {
            return if (n.contains("left")) DirectionHit(HudAngle.EASY_LEFT, HudOutType.LANE, null, ManeuverKind.FORK)
            else DirectionHit(HudAngle.EASY_RIGHT, HudOutType.LANE, null, ManeuverKind.FORK)
        }
        if (n.contains("arrive") || n.contains("destination")) {
            return DirectionHit(HudAngle.AS_DIRECTION, HudOutType.OFF, null, ManeuverKind.ARRIVE)
        }
        if (n.contains("depart")) return DirectionHit(HudAngle.AS_DIRECTION, HudOutType.OFF, null, ManeuverKind.DEPART)
        if (n.contains("straight") || n.contains("name_change")) {
            return DirectionHit(HudAngle.STRAIGHT, HudOutType.LANE, null, ManeuverKind.CONTINUE)
        }
        return null
    }

    /**
     * True for Maps' endpoint/arrival glyphs (`maneuver_destination_*`, `arrive_left`,
     * `arrive_right`, `ic_arrive_*`). NavDumper recovers these from the unfiltered
     * bestCandidate even though [IconMatcher] excludes state glyphs from maneuver
     * matching; NavParser turns them into the HUD's arrival flag. Real field logs from
     * 2026-12-15 show Maps 26.49 using `arrive_left` (IoU 0.91) for the destination
     * approach, not a `maneuver_destination_*` name.
     */
    fun isDestinationIcon(name: String): Boolean =
        name.contains("destination", ignoreCase = true) || name.contains("arrive", ignoreCase = true)

    /** Modifier + side for ramp icon names: sharp → SHARP_*, slight → EASY_*, else the
     *  plain side; a side-less ramp u-turn is the straight Down glyph (side-bearing
     *  u-turns are caught by the global u_turn_* branches before this helper). */
    private fun rampAngle(n: String): HudAngle {
        val left = n.contains("left")
        return when {
            n.contains("u_turn") -> HudAngle.DOWN
            n.contains("sharp") -> if (left) HudAngle.SHARP_LEFT else HudAngle.SHARP_RIGHT
            n.contains("slight") -> if (left) HudAngle.EASY_LEFT else HudAngle.EASY_RIGHT
            else -> if (left) HudAngle.LEFT else HudAngle.RIGHT
        }
    }
}
