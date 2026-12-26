package com.meow.garminhudlink

import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.hud.HudOutType
import com.meow.garminhudlink.nav.DistUnit
import com.meow.garminhudlink.nav.DirectionWords
import com.meow.garminhudlink.nav.ManeuverKind
import com.meow.garminhudlink.nav.NavDumpRecord
import com.meow.garminhudlink.nav.NavParser
import com.meow.garminhudlink.nav.NavState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * M2 parser golden tests — the fixtures are the REAL 2026-12-13 drive strings
 * (field notes): PL vocabulary, Spannable-style titles, "·"-separated subText.
 */
class NavParserTest {

    @Before
    fun reset() {
        NavParser.state.value = null
    }

    private fun rec(
        timeMs: Long = 1000,
        title: String? = null,
        text: String? = null,
        sub: String? = null,
        removed: Boolean = false,
        iconResName: String? = null,
        progressM: Long? = null,
        progressMaxM: Long? = null,
    ) = NavDumpRecord(
        timeMs = timeMs,
        removed = removed,
        pkg = "com.google.android.apps.maps",
        key = "k",
        id = 1,
        tag = null,
        group = null,
        isOngoing = true,
        title = title,
        text = text,
        subText = sub,
        bigText = null,
        extraKeys = emptyList(),
        extraStrings = emptyMap(),
        extraDump = emptyMap(),
        iconFile = null,
        iconW = 0,
        iconH = 0,
        iconDiag = null,
        iconResName = iconResName,
        progressM = progressM,
        progressMaxM = progressMaxM,
    )

    // ---------- title → distance ----------

    @Test
    fun titleDistanceMetricAndImperial() {
        assertEquals(450, NavParser.parseTitle("450 m"))
        assertEquals(1000, NavParser.parseTitle("1,0 km"))
        assertEquals(0, NavParser.parseTitle("0 m"))
        assertEquals(1500, NavParser.parseTitle("1,5 km"))
        assertEquals(12000, NavParser.parseTitle("12 km"))
        assertEquals(804, NavParser.parseTitle("0.5 mi"))
        assertEquals(137, NavParser.parseTitle("450 ft"))
    }

    @Test
    fun titleNonDistancesAreNull() {
        assertNull(NavParser.parseTitle(null))
        assertNull(NavParser.parseTitle(""))
        assertNull(NavParser.parseTitle("Uruchamiam nawigację…"))
    }

    @Test
    fun titleGroupingAndAnchoring() {
        // field notes: grouped thousands + decimal marks, and route labels must not parse.
        assertEquals(1234500, NavParser.parseTitle("1,234.5 km"))
        assertEquals(1234500, NavParser.parseTitle("1.234,5 km"))
        assertEquals(1234000, NavParser.parseTitle("1 234 km"))
        assertEquals(1234000, NavParser.parseTitle("1.234 km"))
        assertEquals(1234, NavParser.parseTitle("1 234 m"))
        // Start-anchored: "A1 40 km" is a route/road label, not a 40 km distance banner.
        assertNull(NavParser.parseTitle("A1 40 km"))
        assertNull(NavParser.parseTitle("B180 40 km"))
        // A merged A16 title still parses its distance prefix, including grouping.
        assertEquals(1234500, NavParser.parseTitle("1,234.5 km · Skręć w lewo"))
    }

    @Test
    fun nbspAndThinSpacesAreNormalizedAtTheBoundary() {
        // Real dumps: "0\u00A0m", "900\u00A0m · Skręć w lewo", "1,3\u00A0km" — JVM \s does
        // not match U+00A0, so the parser must normalize before matching.
        val nbsp = '\u00A0'
        val narrow = '\u202F'
        val thin = '\u2009'
        assertEquals(0, NavParser.parseTitle("0${nbsp}m"))
        assertEquals(900, NavParser.parseTitle("900${nbsp}m · Skręć w lewo"))
        assertEquals(1500, NavParser.parseTitle("1,5${nbsp}km"))
        assertEquals(1234000, NavParser.parseTitle("1${nbsp}234${nbsp}km"))
        assertEquals(1234000, NavParser.parseTitle("1${narrow}234${nbsp}km"))
        assertEquals(1234, NavParser.parseTitle("1${thin}234${nbsp}m"))

        // Literal NBSP A16 ETA-only subText: "Dotrzesz o\u00A012:43"
        val (min, dist, eta) = NavParser.parseSub("Dotrzesz o${nbsp}12:43")
        assertNull(min)
        assertNull(dist)
        assertEquals("12:43", eta)

        // Literal NBSP A12 subText: "3 min · 1,3\u00A0km · Będziesz o 14:29"
        val (min2, dist2, eta2) = NavParser.parseSub("3 min · 1,3${nbsp}km · Będziesz o 14:29")
        assertEquals(3, min2)
        assertEquals(1.3, dist2!!.first, 0.0001)
        assertEquals(DistUnit.KM, dist2.second)
        assertEquals("14:29", eta2)
        assertEquals(18 to 26, NavParser.parseEtaClock("Ankunft um${nbsp}18:26"))

        // Direction text gets the same boundary normalization (NBSP inside the phrase).
        assertEquals(HudAngle.RIGHT, DirectionWords.match("Skręć${nbsp}w${nbsp}prawo")?.angle)
        assertEquals(HudAngle.EASY_RIGHT, DirectionWords.match("Turn${nbsp}slightly${nbsp}right")?.angle)

        // Real A16 row 9 shape: merged NBSP title + NBSP ETA-only subText + progress bar.
        val s = NavParser.ingest(
            rec(
                title = "900${nbsp}m · Skręć${nbsp}w${nbsp}lewo",
                sub = "Dotrzesz o${nbsp}12:43",
                progressM = 5,
                progressMaxM = 468939,
            ),
        )!!
        assertEquals(900, s.distanceM)
        assertEquals(HudAngle.LEFT, s.angle)
        assertNull(s.remainMin)
        assertEquals("12:43", s.etaClock)
        assertEquals(468934.0, s.remainDist!!, 0.0)
        assertEquals(DistUnit.M, s.remainDistUnit)
    }

    // ---------- subText → remaining + ETA ----------

    @Test
    fun subTextPolishDriveSample() {
        val (min, dist, eta) = NavParser.parseSub("39 min · 35 km · Będziesz o 16:26")
        assertEquals(39, min)
        assertEquals(35.0, dist!!.first, 0.0001)
        assertEquals(DistUnit.KM, dist.second)
        assertEquals("16:26", eta)
    }

    @Test
    fun subTextEnglishAndGermanComma() {
        val (minA, distA, etaA) = NavParser.parseSub("13 min · 4.6 mi · 11:55 ETA")
        assertEquals(13, minA)
        assertEquals(4.6, distA!!.first, 0.0001)
        assertEquals(DistUnit.MI, distA.second)
        assertEquals("11:55", etaA)
        val (minB, distB, _) = NavParser.parseSub("39 Min · 35 km · 16:26")
        assertEquals(39, minB)
        assertEquals(35.0, distB!!.first, 0.0001)
    }

    @Test
    fun subTextGermanHourAware() {
        // "3 Std 40 Min" must collapse to 220 total minutes — the first bare number is
        // the HOUR count, not minutes (2026-12-13 drive report: "3 on far right").
        val (min, dist, eta) = NavParser.parseSub("3 Std 40 Min · 120 km · Ankunft um 18:26")
        assertEquals(220, min)
        assertEquals(120.0, dist!!.first, 0.0001)
        assertEquals(DistUnit.KM, dist.second)
        assertEquals("18:26", eta)
        val (minHrs, _, _) = NavParser.parseSub("8 Std 5 Min · 300 km · Ankunft um 20:00")
        assertEquals(485, minHrs)
        val (minPl, _, _) = NavParser.parseSub("2 godz 15 min · 40 km · przyjazd o 17:00")
        assertEquals(135, minPl)
    }

    @Test
    fun subTextMissingParts() {
        val (min, dist, eta) = NavParser.parseSub(null)
        assertNull(min); assertNull(dist); assertNull(eta)
        val (min2, dist2, eta2) = NavParser.parseSub("5 min")
        assertEquals(5, min2); assertNull(dist2); assertNull(eta2)
    }

    @Test
    fun subTextGroupedThousandsDoNotCrash() {
        // field notes: "1,234.5" became "1.234.5" → NumberFormatException; "1.234,5" too.
        val (min, dist, eta) = NavParser.parseSub("39 min · 1,234.5 km · 16:26")
        assertEquals(39, min)
        assertEquals(1234.5, dist!!.first, 0.0001)
        assertEquals(DistUnit.KM, dist.second)
        assertEquals("16:26", eta)

        val (min2, dist2, eta2) = NavParser.parseSub("39 min · 1.234,5 km · 16:26")
        assertEquals(39, min2)
        assertEquals(1234.5, dist2!!.first, 0.0001)
        assertEquals(DistUnit.KM, dist2.second)
        assertEquals("16:26", eta2)

        val (min3, dist3, _) = NavParser.parseSub("39 min · 1 234 km · 16:26")
        assertEquals(39, min3)
        assertEquals(1234.0, dist3!!.first, 0.0001)

        // Distance alone (no duration segment) must not turn into remaining minutes.
        val (min4, dist4, eta4) = NavParser.parseSub("1.234,5 km")
        assertNull(min4)
        assertEquals(1234.5, dist4!!.first, 0.0001)
        assertNull(eta4)
        val (min5, dist5, _) = NavParser.parseSub("1,234.5 km")
        assertNull(min5)
        assertEquals(1234.5, dist5!!.first, 0.0001)

        // Extra/empty separators and reversed segment order are tolerated.
        val (min6, dist6, eta6) = NavParser.parseSub("35 km · · 39 min · 16:26")
        assertEquals(39, min6)
        assertEquals(35.0, dist6!!.first, 0.0001)
        assertEquals("16:26", eta6)
    }

    @Test
    fun android16EtaOnlySubTextDoesNotBecomeRemainingMinutes() {
        // field notes: subText "Dotrzesz o 12:43" was read as a bare "12" → remainMin=12
        // → HUD "0:12" while ~5 h remained.
        assertEquals(Triple(null, null, "12:43"), NavParser.parseSub("Dotrzesz o 12:43"))
        assertEquals(Triple(null, null, "17:05"), NavParser.parseSub("Dotrzesz o 17:05"))
        assertNull(NavParser.parseSub("Dotrzesz o 12:43").first)

        val s = NavParser.ingest(
            rec(
                title = "Kieruj się Przykładowa na północ",
                sub = "Dotrzesz o\u00A012:43",
                iconResName = "maneuver_depart",
                progressM = 0,
                progressMaxM = 8994,
            ),
        )!!
        assertNull(s.remainMin)
        assertEquals("12:43", s.etaClock)
        assertEquals(8994.0, s.remainDist!!, 0.0)

        // ETA-only records preserve the previous remainMin instead of deriving one from
        // the ETA hour.
        NavParser.ingest(rec(title = "450 m", text = "Skręć w lewo", sub = "39 min · 35 km · 16:26"))
        val etaOnly = NavParser.ingest(
            rec(timeMs = 2000, title = "Skręć w lewo", sub = "Dotrzesz o 12:43", progressM = 0, progressMaxM = 8994),
        )!!
        assertEquals(39, etaOnly.remainMin)
        assertEquals("12:43", etaOnly.etaClock)
    }

    @Test
    fun etaClockParsed() {
        assertEquals(18 to 26, NavParser.parseEtaClock("Ankunft um 18:26"))
        assertEquals(9 to 5, NavParser.parseEtaClock("9:05"))
        assertNull(NavParser.parseEtaClock("39 min · 35 km"))
        assertNull(NavParser.parseEtaClock(null))
    }

    // ---------- direction words (drive corpus + EN/DE) ----------

    @Test
    fun polishDriveCorpus() {
        assertEquals(HudAngle.LEFT, DirectionWords.match("Skręć w lewo")?.angle)
        assertEquals(HudAngle.RIGHT, DirectionWords.match("Skręć w prawo")?.angle)
        assertEquals(HudAngle.EASY_RIGHT, DirectionWords.match("Lekko w prawo")?.angle)
        assertEquals(HudAngle.EASY_LEFT, DirectionWords.match("Lekko w lewo")?.angle)
        assertEquals(ManeuverKind.UTURN, DirectionWords.match("Zawróć")?.kind)
        assertEquals(HudAngle.LEFT_DOWN, DirectionWords.match("Zawróć")?.angle)
        assertEquals(HudAngle.STRAIGHT, DirectionWords.match("jedź dalej")?.angle)
        assertEquals(ManeuverKind.CONTINUE, DirectionWords.match("jedź dalej")?.kind)
    }

    @Test
    fun streetNamesHaveNoHit() {
        assertNull(DirectionWords.match("w kierunku: Przykładowa"))
        assertNull(DirectionWords.match("DW000"))
        assertNull(DirectionWords.match("Szlak Czerwony"))
    }

    @Test
    fun streetNamesAreNotDirections() {
        // field notes negative corpus: direction words glued inside street names.
        assertNull(DirectionWords.match("Brighton Road"))
        assertNull(DirectionWords.match("Wright Street"))
        assertNull(DirectionWords.match("A180"))
        assertNull(DirectionWords.match("B180"))
        assertNull(DirectionWords.match("Wendenstraße"))
        assertNull(DirectionWords.match("Rondo Przykładowe"))
        assertNull(DirectionWords.match("Destination Drive"))
        assertNull(DirectionWords.match("Prostokątna"))
        // …and real corpus street names still yield no hit.
        assertNull(DirectionWords.match("Pozostań na: DW000"))
        assertNull(DirectionWords.match("w kierunku: Przykładowa"))
        // Genuine instructions still match when they mention a street.
        assertEquals(HudAngle.RIGHT, DirectionWords.match("Turn right onto Wright Street")?.angle)
        assertEquals(HudAngle.RIGHT, DirectionWords.match("Skręć w prawo w Przykładowa")?.angle)
        assertEquals(HudAngle.EASY_RIGHT, DirectionWords.match("Keep right onto Brighton Road")?.angle)
    }

    @Test
    fun uturnWordsAreWordBounded() {
        // Corpus text "Wenden" is a real U-turn; "Wendenstraße" is a street.
        assertEquals(ManeuverKind.UTURN, DirectionWords.match("Wenden")?.kind)
        assertEquals(ManeuverKind.UTURN, DirectionWords.match("Bitte wenden")?.kind)
        assertEquals(HudAngle.LEFT_DOWN, DirectionWords.match("Zawróć")?.angle)
        assertNull(DirectionWords.match("Wendenstraße"))
        assertNull(DirectionWords.match("A180"))
        assertNull(DirectionWords.match("B180"))
    }

    @Test
    fun englishWords() {
        assertEquals(HudAngle.RIGHT, DirectionWords.match("Turn right")?.angle)
        assertEquals(HudAngle.EASY_LEFT, DirectionWords.match("Bear left")?.angle)
        assertEquals(HudAngle.SHARP_RIGHT, DirectionWords.match("Sharp right")?.angle)
        assertEquals(ManeuverKind.KEEP, DirectionWords.match("Keep left")?.kind)
        assertEquals(HudAngle.EASY_LEFT, DirectionWords.match("Keep left")?.angle)
        assertEquals(ManeuverKind.MERGE, DirectionWords.match("Merge left")?.kind)
        assertEquals(ManeuverKind.ARRIVE, DirectionWords.match("You have arrived at your destination")?.kind)
    }

    @Test
    fun germanWords() {
        assertEquals(HudAngle.RIGHT, DirectionWords.match("Bieg rechts")?.angle)
        assertEquals(HudAngle.LEFT, DirectionWords.match("Bieg links")?.angle)
        assertEquals(ManeuverKind.CONTINUE, DirectionWords.match("Geradeaus weiter")?.kind)
        assertEquals(ManeuverKind.ROUNDABOUT, DirectionWords.match("Im Kreisverkehr")?.kind)
        assertEquals(ManeuverKind.ARRIVE, DirectionWords.match("Sie haben Ihr Ziel erreicht")?.kind)
        // German gap-fill round (2026-12-13, German-version phone):
        assertEquals(ManeuverKind.KEEP, DirectionWords.match("Bleiben Sie links")?.kind)
        assertEquals(HudAngle.EASY_LEFT, DirectionWords.match("Bleiben Sie links")?.angle)
        assertEquals(ManeuverKind.FORK, DirectionWords.match("Die Straße teilt sich")?.kind)
        assertEquals(ManeuverKind.FORK, DirectionWords.match("Gabelung rechts")?.kind)
        assertEquals(ManeuverKind.ARRIVE, DirectionWords.match("Sie sind angekommen")?.kind)
    }

    @Test
    fun roundaboutTextKeepsRhtDecorationAndExitAngle() {
        // Text never carries circulation → right-hand-traffic decoration; the exit
        // word becomes the arrow and the repeated byte-2 exit angle.
        val left = DirectionWords.match("Na rondzie skręć w lewo")
        assertEquals(HudAngle.LEFT, left?.angle)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, left?.type)
        assertEquals(HudAngle.LEFT, left?.rbExit)
        assertEquals(ManeuverKind.ROUNDABOUT, left?.kind)
        val right = DirectionWords.match("Take the roundabout, right side")
        assertEquals(HudAngle.RIGHT, right?.angle)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, right?.type)
    }

    @Test
    fun turnModifiersAndRoundaboutStraight() {
        // EN slight turns must not flatten to plain LEFT/RIGHT (field notes).
        assertEquals(HudAngle.EASY_LEFT, DirectionWords.match("Turn slightly left")?.angle)
        assertEquals(HudAngle.EASY_RIGHT, DirectionWords.match("Turn slightly right")?.angle)
        assertEquals(HudAngle.EASY_LEFT, DirectionWords.match("Slightly left")?.angle)
        // DE "Biegen Sie rechts/links ab" + modifiers (medium confidence: no DE turn corpus).
        assertEquals(HudAngle.RIGHT, DirectionWords.match("Biegen Sie rechts ab")?.angle)
        assertEquals(HudAngle.LEFT, DirectionWords.match("Biegen Sie links ab")?.angle)
        assertEquals(HudAngle.EASY_RIGHT, DirectionWords.match("Biegen Sie leicht rechts ab")?.angle)
        assertEquals(HudAngle.SHARP_LEFT, DirectionWords.match("Biegen Sie scharf links ab")?.angle)
        assertEquals(ManeuverKind.TURN, DirectionWords.match("Biegen Sie rechts ab")?.kind)
        // Roundabout straight-through exit (was defaulting to LEFT).
        val straight = DirectionWords.match("Na rondzie jedź prosto")!!
        assertEquals(HudAngle.STRAIGHT, straight.angle)
        assertEquals(HudAngle.STRAIGHT, straight.rbExit)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, straight.type)
        assertEquals(ManeuverKind.ROUNDABOUT, straight.kind)
        assertEquals(HudAngle.STRAIGHT, DirectionWords.match("At the roundabout, go straight")?.angle)
        // A roundabout still beats the generic "exit" wording.
        assertEquals(ManeuverKind.ROUNDABOUT, DirectionWords.match("Take exit 2 at the roundabout")?.kind)
    }

    @Test
    fun exitAndRampWordingMapsToFork() {
        val exit = DirectionWords.match("Exit onto A4")!!
        assertEquals(ManeuverKind.FORK, exit.kind)
        assertEquals(HudAngle.EASY_RIGHT, exit.angle)
        val takeExit = DirectionWords.match("Take exit 42")!!
        assertEquals(ManeuverKind.FORK, takeExit.kind)
        assertEquals(HudAngle.EASY_RIGHT, takeExit.angle)
        assertEquals(HudAngle.EASY_LEFT, DirectionWords.match("Take the left exit")?.angle)
        // Real tester-drive text (German), no side token → right-hand default.
        val de = DirectionWords.match("Ausfahrt 56a Hermsdorfer Kreuz A9  / Berlin / Halle (Saale) / Leipzig")!!
        assertEquals(ManeuverKind.FORK, de.kind)
        assertEquals(HudAngle.EASY_RIGHT, de.angle)
        // On-ramp wording stays a merge.
        assertEquals(ManeuverKind.MERGE, DirectionWords.match("Take the on ramp")?.kind)
    }

    @Test
    fun recalcDetection() {
        assertTrue(DirectionWords.isRecalc("Zmieniam trasę…"))
        assertTrue(DirectionWords.isRecalc("Recalculating…"))
        assertTrue(DirectionWords.isRecalc("Neue Route wird berechnet"))
        assertTrue(!DirectionWords.isRecalc("Skręć w lewo"))
        assertTrue(!DirectionWords.isRecalc(""))
    }

    @Test
    fun iconNamesMapToArrows() {
        assertEquals(
            HudAngle.RIGHT,
            DirectionWords.fromIconName("com.google.android.apps.maps:drawable/maneuver_turn_normal_right")?.angle,
        )
        assertEquals(
            HudAngle.LEFT_DOWN,
            DirectionWords.fromIconName("maneuver_u_turn_left")?.angle,
        )
        assertEquals(
            ManeuverKind.ROUNDABOUT,
            DirectionWords.fromIconName("maneuver_roundabout_enter_and_exit_cw_normal_right")?.kind,
        )
        assertEquals(
            HudAngle.STRAIGHT,
            DirectionWords.fromIconName("maneuver_straight")?.angle,
        )
        assertNull(DirectionWords.fromIconName("com.google.android.apps.maps:drawable/zzz_unknown"))
    }

    @Test
    fun mergeIconNamesMapPlainToStraightAndSidesToTheirSide() {
        // Plain merge is the safe straight mapping; side-bearing names still carry a side.
        assertEquals(HudAngle.STRAIGHT, DirectionWords.fromIconName("maneuver_merge")?.angle)
        assertEquals(ManeuverKind.MERGE, DirectionWords.fromIconName("maneuver_merge")?.kind)
        assertEquals(HudAngle.EASY_LEFT, DirectionWords.fromIconName("maneuver_merge_left")?.angle)
        assertEquals(HudAngle.EASY_RIGHT, DirectionWords.fromIconName("maneuver_merge_right")?.angle)
    }

    // ---------- state machine ----------

    @Test
    fun firstRecordBuildsFullState() {
        val s = NavParser.ingest(
            rec(
                title = "450 m",
                text = "Skręć w lewo",
                sub = "39 min · 35 km · Będziesz o 16:26",
            ),
        )
        assertNotNull(s)
        assertEquals(450, s!!.distanceM)
        assertEquals(HudAngle.LEFT, s.angle)
        assertEquals(ManeuverKind.TURN, s.kind)
        assertEquals(39, s.remainMin)
        assertEquals(35.0, s.remainDist!!, 0.0001)
        assertEquals(DistUnit.KM, s.remainDistUnit)
        assertEquals("16:26", s.etaClock)
    }

    @Test
    fun identicalRepostIsContentEqualForDedupe() {
        val a = NavParser.ingest(rec(timeMs = 1000, title = "450 m", text = "Skręć w lewo"))
        val b = NavParser.ingest(rec(timeMs = 2500, title = "450 m", text = "Skręć w lewo"))
        assertTrue(a!!.sameContent(b))
    }

    @Test
    fun recalcHoldsLastGoodState() {
        NavParser.ingest(rec(title = "450 m", text = "Skręć w lewo", sub = "39 min · 35 km"))
        val held = NavParser.ingest(rec(timeMs = 2000, title = "", text = "Zmieniam trasę…", sub = ""))
        assertNotNull(held)
        assertTrue(held!!.recalc)
        assertEquals(450, held.distanceM)
        assertEquals(HudAngle.LEFT, held.angle)
        assertEquals(39, held.remainMin)
    }

    @Test
    fun laterRecordsUpdateFields() {
        NavParser.ingest(rec(title = "450 m", text = "Skręć w lewo"))
        val s = NavParser.ingest(rec(timeMs = 3000, title = "0 m", text = "Skręć w prawo", sub = "5 min · 2 km · 16:30"))
        assertEquals(0, s!!.distanceM)
        assertEquals(HudAngle.RIGHT, s.angle)
        assertEquals(5, s.remainMin)
        assertEquals("16:30", s.etaClock)
        assertTrue(!s.recalc)
    }

    @Test
    fun streetNameStateIsStraightContinue() {
        val s = NavParser.ingest(rec(title = "800 m", text = "Szlak Czerwony"))
        assertEquals(HudAngle.STRAIGHT, s!!.angle)
        assertEquals(ManeuverKind.CONTINUE, s.kind)
        assertEquals("Szlak Czerwony", s.street)
    }

    @Test
    fun iconResourceNameOverridesTextAsGroundTruth() {
        val s = NavParser.ingest(
            rec(
                title = "100 m",
                text = "Skręć w lewo", // mismatching text on purpose
                iconResName = "com.google.android.apps.maps:drawable/maneuver_turn_sharp_right",
            ),
        )
        assertEquals(HudAngle.SHARP_RIGHT, s!!.angle)
    }

    @Test
    fun rampFamilyIconsMapToSides() {
        // on-ramp = merge, but the turn modifier survives (2026-12-15 drive: the old
        // flatten-to-EASY_* painted normal ramp turns as slight bends); off-ramp =
        // real turn; generic ramp/exit = fork.
        assertEquals(HudAngle.RIGHT, DirectionWords.fromIconName("maneuver_on_ramp_normal_right")!!.angle)
        assertEquals(HudAngle.LEFT, DirectionWords.fromIconName("maneuver_on_ramp_normal_left")!!.angle)
        assertEquals(HudAngle.EASY_RIGHT, DirectionWords.fromIconName("maneuver_on_ramp_slight_right")!!.angle)
        assertEquals(HudAngle.RIGHT, DirectionWords.fromIconName("maneuver_off_ramp_normal_right")!!.angle)
        assertEquals(HudAngle.LEFT, DirectionWords.fromIconName("maneuver_off_ramp_normal_left")!!.angle)
        assertEquals(HudAngle.EASY_LEFT, DirectionWords.fromIconName("maneuver_ramp_left")!!.angle)
        // roundabout exits stay roundabout, never generic exit
        assertEquals(HudAngle.RIGHT, DirectionWords.fromIconName("maneuver_roundabout_exit_right")!!.angle)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, DirectionWords.fromIconName("maneuver_roundabout_exit_right")!!.type)
        // and a ramp icon beats street text mid-route (the 14:04:36 regression)
        val s = NavParser.ingest(
            rec(title = "2,2 km", text = "DW000", iconResName = "maneuver_off_ramp_normal_right"),
        )
        assertEquals(HudAngle.RIGHT, s!!.angle)
    }

    @Test
    fun roundaboutNamesFollowGarminSemantics() {
        // CCW circulation → RightRoundabout decoration; CW → LeftRoundabout; byte 2
        // repeats the exit angle; a U-turn at the roundabout is Down (Garmin §5.3).
        val a = DirectionWords.fromIconName("maneuver_roundabout_enter_and_exit_ccw_normal_left")!!
        assertEquals(HudAngle.LEFT, a.angle)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, a.type)
        assertEquals(HudAngle.LEFT, a.rbExit)
        val b = DirectionWords.fromIconName("maneuver_roundabout_enter_and_exit_cw_normal_right")!!
        assertEquals(HudAngle.RIGHT, b.angle)
        assertEquals(HudOutType.LEFT_ROUNDABOUT, b.type)
        val c = DirectionWords.fromIconName("maneuver_roundabout_enter_and_exit_ccw_u_turn")!!
        assertEquals(HudAngle.DOWN, c.angle)
        assertEquals(HudAngle.DOWN, c.rbExit)
        val d = DirectionWords.fromIconName("maneuver_roundabout_enter_and_exit_ccw_straight")!!
        assertEquals(HudAngle.STRAIGHT, d.angle)
    }

    @Test
    fun android16NotificationShapeParses() {
        // Android 16 / Maps 26.49 (dumpsys 2026-12-15): title carries the maneuver,
        // text is null, subText ETA-only, distance lives in the progress bar.
        val s = NavParser.ingest(
            rec(
                title = "Skręć w lewo",
                sub = "Dotrzesz o 16:02",
                progressM = 120,
                progressMaxM = 469479,
            ),
        )!!
        assertEquals(HudAngle.LEFT, s.angle)
        assertEquals("16:02", s.etaClock)
        assertEquals(469359.0, s.remainDist!!, 0.0)
        assertEquals(DistUnit.M, s.remainDistUnit)
        // field notes: the ETA hour 16 must not leak into remaining minutes.
        assertNull(s.remainMin)
    }

    @Test
    fun removedRecordClearsState() {
        NavParser.ingest(rec(title = "450 m", text = "Skręć w lewo"))
        assertNull(NavParser.ingest(rec(timeMs = 9000, removed = true)))
        assertNull(NavParser.state.value)
    }

    @Test
    fun onRampIconKeepsItsModifier() {
        // 2026-12-15 drive: every on_ramp_* used to flatten to EASY_*, painting a
        // normal ramp turn as a slight bend ("right turns shown as slight ones").
        assertEquals(HudAngle.RIGHT, DirectionWords.fromIconName("maneuver_on_ramp_normal_right")!!.angle)
        assertEquals(HudAngle.LEFT, DirectionWords.fromIconName("maneuver_on_ramp_normal_left")!!.angle)
        assertEquals(HudAngle.EASY_RIGHT, DirectionWords.fromIconName("maneuver_on_ramp_slight_right")!!.angle)
        assertEquals(HudAngle.SHARP_RIGHT, DirectionWords.fromIconName("maneuver_on_ramp_sharp_right")!!.angle)
        // side-bearing u-turns are caught by the u-turn branch ahead of on_ramp:
        // a ramp u-turn is the side-tilted Down glyph, never a plain one.
        assertEquals(HudAngle.RIGHT_DOWN, DirectionWords.fromIconName("maneuver_on_ramp_u_turn_right")!!.angle)
        assertEquals(HudAngle.LEFT_DOWN, DirectionWords.fromIconName("maneuver_on_ramp_u_turn_left")!!.angle)
    }

    @Test
    fun offRampIconsKeepTheirModifier() {
        // field notes: off-ramp was not modifier-aware (sharp_left → LEFT, slight_right → RIGHT).
        val cases = listOf(
            "maneuver_off_ramp_sharp_left" to HudAngle.SHARP_LEFT,
            "maneuver_off_ramp_sharp_right" to HudAngle.SHARP_RIGHT,
            "maneuver_off_ramp_slight_left" to HudAngle.EASY_LEFT,
            "maneuver_off_ramp_slight_right" to HudAngle.EASY_RIGHT,
            "maneuver_off_ramp_normal_left" to HudAngle.LEFT,
            "maneuver_off_ramp_normal_right" to HudAngle.RIGHT,
        )
        for ((name, expected) in cases) {
            assertEquals(name, expected, DirectionWords.fromIconName(name)?.angle)
        }
        // Side-bearing u-turns are caught by the global u_turn branches; off-ramp stays TURN.
        assertEquals(HudAngle.LEFT_DOWN, DirectionWords.fromIconName("maneuver_off_ramp_u_turn_left")?.angle)
        assertEquals(HudAngle.RIGHT_DOWN, DirectionWords.fromIconName("maneuver_off_ramp_u_turn_right")?.angle)
        assertEquals(ManeuverKind.TURN, DirectionWords.fromIconName("maneuver_off_ramp_sharp_left")?.kind)
    }

    @Test
    fun destinationBannerShowsArrivalFlag() {
        // 2026-12-15 drives: the approach banner ("1,5 km · Testowo", A12 shape and
        // "50 m · Przykładowa", A16 merged shape) carried maneuver_destination_straight
        // but no maneuver phrase; it used to fall through to the street branch and
        // paint STRAIGHT. Now: arrival-R flag (RIGHT + RIGHT_FLAG, §5.3) with the
        // distance still counting down.
        val s = NavParser.ingest(
            rec(title = "1,5 km", text = "Testowo", iconResName = "maneuver_destination_straight"),
        )!!
        assertEquals(HudAngle.RIGHT, s.angle)
        assertEquals(HudOutType.RIGHT_FLAG, s.type)
        assertEquals(ManeuverKind.ARRIVE, s.kind)
        assertEquals(1500, s.distanceM)
        assertEquals("Testowo", s.street)
        val merged = NavParser.ingest(
            rec(timeMs = 2000, title = "50 m · Przykładowa", iconResName = "maneuver_destination_straight"),
        )!!
        assertEquals(HudAngle.RIGHT, merged.angle)
        assertEquals(50, merged.distanceM)
        // The merged title's distance prefix must not leak into the street.
        assertEquals("Przykładowa", merged.street)
    }

    @Test
    fun arriveIconFamilyShowsDestinationFlag() {
        assertTrue(DirectionWords.isDestinationIcon("arrive_left"))
        assertTrue(DirectionWords.isDestinationIcon("ic_arrive_right"))
        assertTrue(DirectionWords.isDestinationIcon("maneuver_destination_straight"))
        assertTrue(!DirectionWords.isDestinationIcon("maneuver_depart"))
        // 2026-12-15 17:30 field logs: Maps 26.49's destination approach ("260 m")
        // matched `arrive_left` at IoU 0.91 (not maneuver_destination_*). NavDumper now
        // recovers arrive* state glyphs; the parser must paint the arrival flag, not
        // fall through to STRAIGHT.
        for ((name, expectedAngle) in listOf(
            "arrive_left" to HudAngle.LEFT,
            "arrive_right" to HudAngle.RIGHT,
            "ic_arrive_left" to HudAngle.LEFT,
            "maneuver_destination_left" to HudAngle.LEFT,
            "maneuver_destination_right" to HudAngle.RIGHT,
            "maneuver_destination_straight" to HudAngle.RIGHT,
        )) {
            NavParser.state.value = null
            val s = NavParser.ingest(rec(title = "260 m", iconResName = name))!!
            assertEquals(expectedAngle, s.angle)
            assertEquals(HudOutType.RIGHT_FLAG, s.type)
            assertEquals(ManeuverKind.ARRIVE, s.kind)
            assertEquals(260, s.distanceM)
        }
        // Exact 17:30 field shape: title = distance, text = destination street, no maneuver
        // phrase; the destination branch must win over the street fallback.
        NavParser.state.value = null
        val field = NavParser.ingest(
            rec(title = "260 m", text = "Testowo 12  / 12", iconResName = "arrive_left"),
        )!!
        assertEquals(HudAngle.LEFT, field.angle)
        assertEquals(HudOutType.RIGHT_FLAG, field.type)
        assertEquals(ManeuverKind.ARRIVE, field.kind)
        assertEquals(260, field.distanceM)
        assertEquals("Testowo 12 / 12", field.street)
        // A depart glyph must not turn into the destination flag.
        NavParser.state.value = null
        val depart = NavParser.ingest(rec(title = "300 m", iconResName = "maneuver_depart"))!!
        assertTrue(depart.type != HudOutType.RIGHT_FLAG)
    }

    @Test
    fun android16MergedTitleKeepsDistanceAndManeuver() {
        // A16 merged titles: "900 m · Skręć w lewo" (distance prefix + maneuver in title).
        val s = NavParser.ingest(rec(title = "900 m · Skręć w lewo"))!!
        assertEquals(900, s.distanceM)
        assertEquals(HudAngle.LEFT, s.angle)
        assertEquals(ManeuverKind.TURN, s.kind)
        assertNull(s.street)
        val right = NavParser.ingest(rec(timeMs = 2000, title = "1,1 km · Skręć w prawo w Przykładowa"))!!
        assertEquals(1100, right.distanceM)
        assertEquals(HudAngle.RIGHT, right.angle)
        assertNull(right.street)
    }

    @Test
    fun arrivalTitleWithStreetTextClearsStaleDistance() {
        // field notes / A16 rows 620-621: title "Jesteś na miejscu:", text "Przykładowa".
        // The old text-only pick parsed "Przykładowa" as a street → STRAIGHT + stale 50 m.
        NavParser.ingest(rec(timeMs = 1000, title = "50 m", text = "Skręć w prawo"))
        val s = NavParser.ingest(rec(timeMs = 2000, title = "Jesteś na miejscu:", text = "Przykładowa"))!!
        assertEquals(ManeuverKind.ARRIVE, s.kind)
        assertNull(s.distanceM)
        assertTrue(s.angle != HudAngle.STRAIGHT)
        assertEquals("Przykładowa", s.street)

        // Title-only arrival (text null) also enters ARRIVE.
        val t = NavParser.ingest(rec(timeMs = 3000, title = "Jesteś na miejscu:"))!!
        assertEquals(ManeuverKind.ARRIVE, t.kind)
        assertNull(t.distanceM)

        // Distance on the arrival banner is cleared rather than kept as stale.
        val u = NavParser.ingest(rec(timeMs = 4000, title = "0 m · Jesteś na miejscu:", text = "Przykładowa"))!!
        assertEquals(ManeuverKind.ARRIVE, u.kind)
        assertNull(u.distanceM)
    }

    @Test
    fun arrivalTextClearsDistanceForEnglishAndGerman() {
        // A12 shape: title distance, text arrival phrase.
        NavParser.ingest(rec(title = "30 m", text = "Skręć w lewo"))
        val en = NavParser.ingest(rec(timeMs = 2000, title = "0 m", text = "You have arrived at your destination"))!!
        assertEquals(ManeuverKind.ARRIVE, en.kind)
        assertNull(en.distanceM)

        NavParser.ingest(rec(timeMs = 3000, title = "30 m", text = "Skręć w lewo"))
        val de = NavParser.ingest(rec(timeMs = 4000, title = "0 m", text = "Sie haben Ihr Ziel erreicht"))!!
        assertEquals(ManeuverKind.ARRIVE, de.kind)
        assertNull(de.distanceM)
    }

    @Test
    fun hiddenValleyRoadIsNotRedacted() {
        // field notes: bare "hidden" used to freeze the arrow and drop the distance.
        val before = NavParser.redactedCount.value
        val s = NavParser.ingest(rec(title = "450 m", text = "Hidden Valley Road"))!!
        assertEquals(450, s.distanceM)
        assertEquals("Hidden Valley Road", s.street)
        assertEquals(HudAngle.STRAIGHT, s.angle)
        assertEquals(ManeuverKind.CONTINUE, s.kind)
        assertEquals(before, NavParser.redactedCount.value)
    }

    @Test
    fun localizedRedactionPhrasesStillHoldTheArrow() {
        val base = NavParser.ingest(rec(title = "220 m", text = "Skręć w lewo"))!!
        assertEquals(HudAngle.LEFT, base.angle)
        // EN "Sensitive notification content hidden"
        val en = NavParser.ingest(rec(timeMs = 2000, title = "Maps", text = "Sensitive notification content hidden"))!!
        assertEquals(HudAngle.LEFT, en.angle)
        assertNull(en.distanceM)
        // DE "Inhalt der vertraulichen Benachrichtigung ausgeblendet"
        val de = NavParser.ingest(
            rec(timeMs = 3000, title = "Maps", text = "Inhalt der vertraulichen Benachrichtigung ausgeblendet"),
        )!!
        assertEquals(HudAngle.LEFT, de.angle)
        assertNull(de.distanceM)
        // A street that merely says "ukryta" is not a redaction phrase.
        val street = NavParser.ingest(rec(timeMs = 4000, title = "120 m", text = "Ukryta Droga"))!!
        assertEquals(120, street.distanceM)
        assertEquals("Ukryta Droga", street.street)
    }

    @Test
    fun redactedRecordHoldsArrowAndDropsStaleDistance() {
        // A16 drive: while the phone was locked, Maps' notification arrived redacted
        // ("Treść poufnego powiadomienia została ukryta"); the parser read the
        // sentence as a street name and held a stale 50 m on the VFD for ~2 km.
        val held = NavParser.ingest(rec(title = "220 m · Skręć w lewo"))!!
        assertEquals(HudAngle.LEFT, held.angle)
        assertEquals(220, held.distanceM)
        val after = NavParser.ingest(
            rec(timeMs = 2000, title = "Mapy", text = "Treść poufnego powiadomienia została ukryta"),
        )!!
        assertEquals(HudAngle.LEFT, after.angle)
        assertEquals(null, after.distanceM)
    }

    @Test
    fun roundaboutExitIconMakesStreetInstructionRoundabout() {
        // 2026-12-17 drive: two roundabout exits arrived with Maps'
        // roundabout icon (`maneuver_roundabout_enter_and_exit_ccw_normal_right`). Once
        // IconMatcher keeps the semi-transparent ring, the icon name reaches the parser
        // and the bare street text must not win as STRAIGHT.
        NavParser.state.value = null
        val roadExit = NavParser.ingest(
            rec(
                timeMs = 1000, title = "2,3 km", text = "DW000",
                iconResName = "maneuver_roundabout_enter_and_exit_ccw_normal_right",
            ),
        )!!
        assertEquals(2300, roadExit.distanceM)
        assertEquals(HudAngle.RIGHT, roadExit.angle)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, roadExit.type)
        assertEquals(HudAngle.RIGHT, roadExit.rbExit)
        assertEquals(ManeuverKind.ROUNDABOUT, roadExit.kind)

        val secondExit = NavParser.ingest(
            rec(
                timeMs = 2000, title = "4,9 km", text = "Przykładowa",
                iconResName = "maneuver_roundabout_enter_and_exit_ccw_normal_right",
            ),
        )!!
        assertEquals(4900, secondExit.distanceM)
        assertEquals(HudAngle.RIGHT, secondExit.angle)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, secondExit.type)
        assertEquals(HudAngle.RIGHT, secondExit.rbExit)
        assertEquals(ManeuverKind.ROUNDABOUT, secondExit.kind)
    }

    @Test
    fun genericRoundaboutExitInheritsStraightApproach() {
        // 2026-12-26: after a straight-through roundabout approach, the generic
        // `maneuver_roundabout_exit_ccw` glyph (no side token) was defaulted to LEFT.
        NavParser.state.value = null
        val approach = NavParser.ingest(
            rec(
                timeMs = 1000, title = "0 m", text = "Tucholska",
                iconResName = "maneuver_roundabout_enter_and_exit_ccw_straight",
            ),
        )!!
        assertEquals(HudAngle.STRAIGHT, approach.angle)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, approach.type)
        val exit = NavParser.ingest(
            rec(
                timeMs = 2000, title = "40 m", text = "Tucholska",
                iconResName = "maneuver_roundabout_exit_ccw",
            ),
        )!!
        assertEquals(HudAngle.STRAIGHT, exit.angle)
        assertEquals(HudAngle.STRAIGHT, exit.rbExit)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, exit.type)
        assertEquals(ManeuverKind.ROUNDABOUT, exit.kind)
    }

    @Test
    fun genericRoundaboutExitInheritsSlightLeftApproach() {
        // 2026-12-26: a slight-left exit was shown as a full LEFT instead of EASY_LEFT.
        NavParser.state.value = null
        NavParser.ingest(
            rec(
                timeMs = 1000, title = "0 m", text = "Przykładowa",
                iconResName = "maneuver_roundabout_enter_and_exit_ccw_slight_left",
            ),
        )
        val exit = NavParser.ingest(
            rec(
                timeMs = 2000, title = "40 m", text = "Przykładowa",
                iconResName = "maneuver_roundabout_exit_ccw",
            ),
        )!!
        assertEquals(HudAngle.EASY_LEFT, exit.angle)
        assertEquals(HudAngle.EASY_LEFT, exit.rbExit)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, exit.type)
        assertEquals(ManeuverKind.ROUNDABOUT, exit.kind)
        // A normal-left exit keeps the inherited LEFT; it must not flip to the
        // generic default either.
        NavParser.state.value = null
        NavParser.ingest(
            rec(
                timeMs = 3000, title = "0 m", text = "Przykładowa",
                iconResName = "maneuver_roundabout_enter_and_exit_ccw_normal_left",
            ),
        )
        val left = NavParser.ingest(
            rec(
                timeMs = 4000, title = "40 m", text = "Przykładowa",
                iconResName = "maneuver_roundabout_exit_ccw",
            ),
        )!!
        assertEquals(HudAngle.LEFT, left.angle)
        assertEquals(HudAngle.LEFT, left.rbExit)
        assertEquals(HudOutType.RIGHT_ROUNDABOUT, left.type)
    }

}
