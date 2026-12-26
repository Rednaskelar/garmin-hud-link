package com.meow.garminhudlink.nav

import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.hud.HudOutType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * M2 parser: turns the captured Maps notification records into a live [NavState].
 *
 * Pure merge logic — latest-wins per field, content-deduped, recalc holds the last good
 * state. The state machine rules come from the 2026-12-13 drive session (field notes):
 *  - Maps re-posts the notification every 0.3–4 s in pairs → dedupe on content, not time;
 *  - mid-drive recalculations post "Zmieniam trasę…" with an EMPTY subText → hold;
 *  - android.title / android.text are SpannableStrings → callers must pass the raw
 *    toString() (NavDumper does); getString() would return null.
 */
object NavParser {

    val state = MutableStateFlow<NavState?>(null)

    /** Captures that arrived redacted ("sensitive content hidden") this session — the
     *  permissions card shows it so the lock-screen privacy trap that ate turns on the
     *  2026-12-15 drive is visible instead of silent. */
    private val _redactedCount = MutableStateFlow(0)
    val redactedCount: StateFlow<Int> = _redactedCount

    private data class TextPart(
        val recalc: Boolean,
        val hit: DirectionHit?,
        val street: String?,
    )

    /** All parser entry points start here: real dumps carry U+00A0 / U+202F / thin spaces
     *  ("0 m", "900 m · Skręć w lewo", "1,3 km") which JVM `\\s` does not match. */
    private fun normalize(raw: String?): String? =
        raw?.let { DirectionWords.normalizeSpaces(it) }

    /** "450 m" → 450 · "1,0 km" → 1000 · "0.5 mi" → 804 · "450 ft" → 137 · null for non-distance.
     *  Anchored at the start of the title so route labels such as "A1 40 km" are not read as
     *  a 40 km distance banner. Grouping separators and NBSP/thin spaces are accepted:
     *  "1,234.5 km", "1.234,5 km", "1 234 km", "1.234 km" (1234 km). */
    fun parseTitle(raw: String?): Int? {
        val s = normalize(raw) ?: return null
        if (s.isEmpty()) return null
        val m = TITLE_RE.find(s) ?: return null
        val num = parseNumber(m.groupValues[1]) ?: return null
        val meters = when (m.groupValues[2].lowercase()) {
            "km" -> num * 1000.0
            "mi" -> num * 1609.34
            "ft" -> num * 0.3048
            else -> num
        }
        return meters.toInt()
    }

    /** Start-anchored: "450 m", "1,5 km · Testowo", "50 m · Przykładowa", "1 234 m" match;
     *  "A1 40 km" and "Kieruj się …" do not. */
    private val TITLE_RE = Regex("^(\\d[\\d\\s.,]*?)\\s*(km|mi|ft|m)(?![a-z])", RegexOption.IGNORE_CASE)

    /** Same distance prefix, also capturing the remainder after an optional "·" so a
     *  merged A16 title ("900 m · Skręć w lewo", "50 m · Przykładowa") does not leak the
     *  distance into `street`. */
    private val TITLE_PREFIX_RE = Regex(
        "^(\\d[\\d\\s.,]*?)\\s*(km|mi|ft|m)(?![a-z])\\s*(?:[·•∙]\\s*)?(.*)$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Parse a grouped/decimal distance number: "1,234.5" → 1234.5, "1.234,5" → 1234.5,
     * "1 234" → 1234, "1.234" → 1234 (grouping), "0.5" → 0.5, "1,0" → 1.0, "4.6" → 4.6.
     * When both `,` and `.` appear, the last one is the decimal mark. A lone separator
     * followed by exactly three digits with a 1–3 digit head is grouping unless the head
     * is "0". Never throws; junk returns null.
     */
    private fun parseNumber(raw: String): Double? {
        val token = raw.trim()
        if (token.isEmpty() || token.any { it.isLetter() }) return null
        val cleaned = token.filterNot { it.isWhitespace() }
        val hasComma = ',' in cleaned
        val hasDot = '.' in cleaned
        val normalized: String = when {
            hasComma && hasDot -> {
                if (cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')) {
                    cleaned.replace(".", "").replace(',', '.')
                } else {
                    cleaned.replace(",", "")
                }
            }
            !hasComma && !hasDot -> cleaned
            else -> {
                val sep = if (hasComma) ',' else '.'
                val parts = cleaned.split(sep)
                if (parts.size > 2) {
                    val grouped = parts.drop(1).all { it.length == 3 } && parts[0].length in 1..3
                    if (grouped) parts.joinToString("")
                    else parts.dropLast(1).joinToString("") + "." + parts.last()
                } else {
                    val head = parts[0]
                    val tail = parts[1]
                    val grouped = tail.length == 3 && head.length in 1..3 && head != "0"
                    if (grouped) head + tail else "$head.$tail"
                }
            }
        }
        return normalized.toDoubleOrNull()
    }

    /** subText "39 min · 35 km · Będziesz o 16:26" → (39, 35.0 KM, "16:26").
     *  Hour-aware: German "3 Std 40 Min" / Polish "3 godz 40 min" / EN "3 hr 40 min"
     *  collapse to 220 total minutes, not the first bare number.
     *
     *  Android 16 / Maps 26.49 sends an ETA-only subText ("Dotrzesz o 12:43"): the ETA
     *  hour is NOT a duration. Segment 0 only becomes remainMin when it carries a duration
     *  keyword (min/h/Std/godz/…), or — for multi-segment layouts — when it is a bare
     *  number. An ETA-only string yields min=null (ingest keeps the previous value, which
     *  is null on a fresh A16 state). */
    fun parseSub(raw: String?): Triple<Int?, Pair<Double, DistUnit>?, String?> {
        val s = normalize(raw) ?: return Triple(null, null, null)
        if (s.isEmpty()) return Triple(null, null, null)
        val segments = s.split(SEP_RE).map { it.trim() }.filter { it.isNotEmpty() }
        val min = parseDuration(segments)
        var dist: Pair<Double, DistUnit>? = null
        for (seg in segments) {
            val m = SUB_DIST_RE.find(seg) ?: continue
            val v = parseNumber(m.groupValues[1]) ?: continue
            dist = v to unitOf(m.groupValues[2])
            break
        }
        // ETA is searched over the whole string: segment order varies by locale/version.
        val eta = ETA_RE.find(s)?.groupValues?.get(1)
        return Triple(min, dist, eta)
    }

    /** Real Maps uses U+00B7 ("·"); accept the common bullet lookalikes too and ignore
     *  empty segments ("39 min · · 35 km"). */
    private val SEP_RE = Regex("[·•∙]")

    /** Hours: "4 h 54 min", "3 Std 40 Min", "2 godz 15 min", "1h23min", "3 hours 40 min". */
    private val SUB_HOUR_RE = Regex(
        "(\\d+)\\s*(?:std\\.?|stunden?|godzin\\w*|godz\\.?|hrs?\\.?|hours?|h)(?![a-z])",
        RegexOption.IGNORE_CASE,
    )

    /** Minutes: "39 min", "39 Min", "39 minutes", "39 minut", "39 mins", "39 Min.". */
    private val SUB_MIN_RE = Regex(
        "(\\d+)\\s*(?:min(?:\\.|uten|utes)?|mins?\\.?|minutes?|minut\\w*|minuten?)(?![a-z])",
        RegexOption.IGNORE_CASE,
    )

    private val BARE_MIN_RE = Regex("\\d{1,3}")

    /**
     * Duration from the first segment carrying an hour/minute keyword; otherwise (only for
     * multi-segment layouts) a bare integer in segment 0. A clock ("12:43") or a distance
     * ("35 km") is never read as minutes.
     */
    private fun parseDuration(segments: List<String>): Int? {
        for (seg in segments) {
            val h = SUB_HOUR_RE.find(seg)?.groupValues?.get(1)?.toIntOrNull()
            val m = SUB_MIN_RE.find(seg)?.groupValues?.get(1)?.toIntOrNull()
            if (h != null || m != null) return (h ?: 0) * 60 + (m ?: 0)
        }
        val first = segments.firstOrNull() ?: return null
        return if (segments.size > 1 && BARE_MIN_RE.matches(first)) first.toIntOrNull() else null
    }

    /** Distance inside one subText segment: "35 km", "4.6 mi", "1,234.5 km", "1.234,5 km",
     *  "1 234 km". Number characters cannot cross letters, so "39 min" / "16:26" do not
     *  match and "1,234.5 km" is read as one number, not a crash. */
    private val SUB_DIST_RE = Regex("(\\d[\\d\\s.,]*?)\\s*(km|mi|ft|m)(?![a-z])", RegexOption.IGNORE_CASE)
    private val ETA_RE = Regex("(\\d{1,2}:\\d{2})")

    /** "18:26" → (18, 26); null when absent/malformed. Note: ETA_RE captures the whole
     *  "HH:MM" in one group; this needs hour/minute split, hence its own pattern. */
    private val CLOCK_RE = Regex("(\\d{1,2}):(\\d{2})")

    fun parseEtaClock(raw: String?): Pair<Int, Int>? {
        val s = normalize(raw) ?: return null
        val hit = CLOCK_RE.find(s) ?: return null
        val h = hit.groupValues[1].toIntOrNull() ?: return null
        val m = hit.groupValues[2].toIntOrNull() ?: return null
        return h to m
    }

    private fun unitOf(u: String): DistUnit = when (u.lowercase()) {
        "km" -> DistUnit.KM; "mi" -> DistUnit.MI; "ft" -> DistUnit.FT; else -> DistUnit.M
    }

    private fun parseTextPart(raw: String?): TextPart {
        var t = normalize(raw) ?: return TextPart(false, null, null)
        // A16 merged titles carry "<distance> · <instruction|street>": strip the distance
        // prefix so it neither breaks phrase matching nor leaks into `street`. Anchored
        // ("A1 40 km" is not a distance prefix), and harmless for A12 text/street fields.
        // Groups: 1 = number, 2 = unit, 3 = remainder after the optional "·".
        TITLE_PREFIX_RE.find(t)?.let { t = it.groupValues[3].trim() }
        if (t.isEmpty()) return TextPart(false, null, null)
        if (DirectionWords.isRecalc(t)) return TextPart(true, null, null)
        val hit = DirectionWords.match(t)
        return if (hit != null) TextPart(false, hit, null) else TextPart(false, null, t)
    }

    /**
     * Merge one record into the state. Returns the new state (null when navigation ended).
     * Identical re-posts produce a content-equal state so callers can skip the HUD push.
     */
    fun ingest(record: NavDumpRecord): NavState? {
        if (record.removed) {
            state.value = null
            return null
        }
        val now = record.timeMs
        val prev = state.value
        // Android redacts confidential notifications while the phone is locked: the
        // dumper receives "Sensitive notification content hidden" (PL: "Treść poufnego
        // powiadomienia została ukryta") instead of the maneuver. 2026-12-15 A16 drive:
        // three minutes of those held a stale 50 m on the VFD for ~2 km of road while
        // the parser read the sentence as a street name and pushed STRAIGHT. Ignore
        // them entirely — hold the last real arrow, drop the now-stale distance.
        if (isRedacted(record)) {
            _redactedCount.update { it + 1 }
            val held = (prev ?: NavState()).copy(distanceM = null, updatedAtMs = now)
            state.value = held
            return held
        }
        val distM = parseTitle(record.title)
        val (min, dist, eta) = parseSub(record.subText)
        // Android 16 swapped the fields: text is null and the maneuver word lives in
        // the title; Android 12 had maneuver in text and distance in the title. Parse
        // BOTH fields: A16 can also post a title arrival phrase with a street in text
        // ("Jesteś na miejscu:" + "Przykładowa"), which the old text-only pick turned into
        // STRAIGHT + stale 50 m.
        val titlePart = parseTextPart(record.title)
        val textPart = parseTextPart(record.text)

        if (titlePart.recalc || textPart.recalc) {
            val held = (prev ?: NavState()).copy(
                recalc = true, updatedAtMs = now,
                rawTitle = record.title, rawText = record.text, rawSub = record.subText,
            )
            state.value = held
            return held
        }

        // Arrival wins over everything else, including the street fallback. `text` still
        // has priority for ordinary maneuver phrases (A12 shape), title is the fallback
        // (A16 shape); the arrival scan checks both.
        val arrivalHit = titlePart.hit?.takeIf { it.kind == ManeuverKind.ARRIVE }
            ?: textPart.hit?.takeIf { it.kind == ManeuverKind.ARRIVE }
        val hit = textPart.hit ?: titlePart.hit
        val street = textPart.street ?: titlePart.street

        var s = prev ?: NavState()
        if (distM != null) s = s.copy(distanceM = distM)
        when {
            arrivalHit != null -> {
                // Explicit arrival wording: show the endpoint marker and drop the
                // distance (the 2026-12-15 A16 arrival record kept a stale 50 m).
                s = s.copy(
                    angle = arrivalHit.angle, type = arrivalHit.type, rbExit = arrivalHit.rbExit,
                    kind = ManeuverKind.ARRIVE, street = street, distanceM = null,
                )
            }
            hit != null -> {
                val h = hit
                s = s.copy(angle = h.angle, type = h.type, rbExit = h.rbExit, kind = h.kind, street = null)
            }
            record.iconResName?.let { DirectionWords.isDestinationIcon(it) } == true -> {
                // Destination approach (2026-12-15 drives: "1,5 km · Testowo" and
                // "50 m · Przykładowa" carried destination icons but no maneuver phrase, so
                // they fell through to the street branch and painted STRAIGHT all the way
                // in). Maps 26.49 uses `arrive_left`/`arrive_right` (IoU 0.91) for this,
                // not only `maneuver_destination_*`; accept either family. §5.3 arrival =
                // ±90° + RightFlag; take the side from the glyph name (arrive_left ->
                // LEFT, arrive_right -> RIGHT). Older builds hardcoded RIGHT, so a
                // left-side destination approach showed a right flag (2026-12-20
                // export: maneuver_destination_left sent 01 40 04 00). The distance
                // keeps counting down alongside the flag.
                s = s.copy(
                    angle = destinationFlagAngle(record.iconResName), type = HudOutType.RIGHT_FLAG,
                    rbExit = HudAngle.AS_DIRECTION, kind = ManeuverKind.ARRIVE,
                    street = street,
                )
            }
            street != null -> {
                // bare street name = "continue on this road"
                s = s.copy(angle = HudAngle.STRAIGHT, type = HudOutType.LANE, kind = ManeuverKind.CONTINUE, street = street)
            }
        }
        if (min != null) s = s.copy(remainMin = min)
        if (dist != null) s = s.copy(remainDist = dist.first, remainDistUnit = dist.second)
        else if (record.progressMaxM != null && record.progressM != null &&
            record.progressMaxM > record.progressM
        ) {
            // Android 16: subText is ETA-only; remaining distance = progress bar.
            s = s.copy(
                remainDist = (record.progressMaxM - record.progressM).toDouble(),
                remainDistUnit = DistUnit.M,
            )
        }
        if (eta != null) s = s.copy(etaClock = eta)

        // Icon cross-check: the maneuver_* resource name is Maps' own ground truth.
        // OFF stays text-only: an icon match must never clear the arrow mid-route
        // (arrive/depart glyphs are excluded at the matcher, and this is the belt).
        record.iconResName?.let { n ->
            DirectionWords.fromIconName(n)?.let { h ->
                if (h.type != HudOutType.OFF) {
                    // Maps' `roundabout_exit_ccw` / `_cw` glyphs have no side token
                    // (all captured exit icons are byte-identical) and fromIconName
                    // defaults them to LEFT. The side was already announced by the
                    // preceding `roundabout_enter_and_exit_*_{straight,slight_left,...}`
                    // record, so inherit that angle instead of forcing LEFT. Field
                    // 2026-12-26: a straight-through exit was shown as roundabout-left
                    // (08 40 40 instead of 08 10 10) and a slight-left exit as LEFT
                    // instead of EASY_LEFT.
                    val exitOnly = isSideAgnosticRoundaboutExit(n)
                    val inherited = prev?.takeIf { it.kind == ManeuverKind.ROUNDABOUT }?.angle
                    val angle = if (exitOnly && inherited != null) inherited else h.angle
                    s = s.copy(
                        angle = angle,
                        type = h.type,
                        rbExit = if (exitOnly && inherited != null) angle else h.rbExit,
                        kind = h.kind,
                    )
                }
            }
        }

        s = s.copy(
            recalc = false, updatedAtMs = now,
            rawTitle = record.title, rawText = record.text, rawSub = record.subText,
        )
        state.value = s
        return s
    }

    fun onRemoved() { state.value = null }

    /** True for `maneuver_roundabout_exit_ccw/cw`-style generic exit glyphs that do
     *  not say whether the exit is straight, slight, normal or sharp; the direction
     *  must be inherited from the approach state. */
    private fun isSideAgnosticRoundaboutExit(iconName: String): Boolean {
        val n = iconName.lowercase()
        if (!n.contains("roundabout") || !n.contains("exit")) return false
        return listOf("left", "right", "straight", "u_turn").none { n.contains(it) }
    }

    /** Arrival flag side from the Maps destination/arrive glyph name; RIGHT stays the
     *  default for side-agnostic/straight destination glyphs (field-verified default). */
    private fun destinationFlagAngle(iconName: String?): HudAngle {
        val n = iconName?.lowercase() ?: return HudAngle.RIGHT
        return when {
            n.contains("left") -> HudAngle.LEFT
            n.contains("right") -> HudAngle.RIGHT
            else -> HudAngle.RIGHT
        }
    }

    /** Hidden/faded word of the localized "sensitive notification content hidden"
     *  message: EN hidden, PL ukryta/ukryte/ukryty, DE ausgeblendet/verborgen, FR
     *  masquée/cachée, ES/IT/PT oculto/nascosto, NL verstopt … */
    private val REDACTED_HIDDEN_RE = Regex(
        "(?<![a-z0-9])(?:hidden|ukryt[ae]?|ukryty|ausgeblendet|verborgen|verdeckt|verh(?:ü|u)llt|" +
            "masqu[eé]e?|cach[eé]e?|nascost[ao]|ascosta|ocult[ao]|verstopt)(?![a-z0-9])",
    )

    /** Content/notification noun that must accompany the hidden word in the same field.
     *  This is what keeps a street such as "Hidden Valley Road" from being treated as a
     *  redacted notification (field notes redaction false positive). */
    private val REDACTED_CONTENT_RE = Regex(
        "(?<![a-z0-9])(?:notification\\w*|benachrichtigung\\w*|powiadomieni\\w*|notifica\\w*|notificaci[oó]n|" +
            "notifica[cç][aã]o|melding\\w*|notificatie\\w*|content\\w*|contenu|contenido|" +
            "conte[uú]do|contenuto|inhalt|inhoud|tre[sś][cć])(?![a-z0-9])",
    )

    /** True when Maps' notification arrived redacted ("sensitive content hidden" —
     *  the lock-screen privacy feature; see the field report in ingest()).
     *  Matches the full localized phrase (hidden word + notification/content word in the
     *  same field), never a bare "hidden"/"ukryta": a street named "Hidden Valley Road"
     *  must stay a street. Supported field wordings: EN "Sensitive notification content
     *  hidden", PL "Treść poufnego powiadomienia została ukryta", DE "Inhalt der
     *  vertraulichen Benachrichtigung ausgeblendet", plus FR/ES/IT/PT/NL variants. */
    private fun isRedacted(r: NavDumpRecord): Boolean =
        looksRedacted(r.title) || looksRedacted(r.text)

    private fun looksRedacted(raw: String?): Boolean {
        val s = DirectionWords.normalizeSpaces(raw ?: return false).lowercase()
        if (s.isEmpty()) return false
        return REDACTED_HIDDEN_RE.containsMatchIn(s) && REDACTED_CONTENT_RE.containsMatchIn(s)
    }
}
