package com.meow.garminhudlink.hud

/**
 * Command payload builders — faithful ports of Garminuino's `GarminHUD.set*()` methods
 * (cross-checked against gabonator's gist). Payloads go through [HudProtocol.buildPacket].
 *
 * Port note: every `set*` in Garminuino funnels into `sendToHud(char[])`; the two
 * brightness functions build complete frames instead (headers 0x7B / 0x0F) and are
 * exposed here as full-frame builders.
 */
object HudCommands {

    /** Garminuino's `toDigit`: n % 10, with 0 -> 0x0A. */
    private fun td(n: Int): Int {
        val d = n % 10
        return if (d == 0) 0x0A else d
    }

    private fun IntArray.toByteArray(): ByteArray = ByteArray(size) { this[it].toByte() }

    // ---------- 0x01 direction ----------

    /**
     * Port of `setDirection(nDir, nType, nRoundaboutOut)` — one 4-byte form:
     *   byte0 = 0x01
     *   byte1 = type value; LeftDown -> 0x10, RightDown -> 0x20 (special-cased into this byte)
     *   byte2 = roundabout exit angle when the type is a roundabout (nDir when AsDirection),
     *           else 0x00
     *   byte3 = angle; 0x00 for LeftDown/RightDown (they live in byte1)
     *
     * The 1-arg convenience form matches HUDAdapter: type = Lane, rbOut = AsDirection,
     * i.e. the gist's `{0x01, 0x01, 0x00, angle}`.
     */
    fun direction(
        dir: HudAngle,
        type: HudOutType = HudOutType.LANE,
        rbOut: HudAngle = HudAngle.AS_DIRECTION,
    ): ByteArray {
        val b1 = when (dir) {
            HudAngle.LEFT_DOWN -> 0x10
            HudAngle.RIGHT_DOWN -> 0x20
            else -> type.v
        }
        val b2 = if (type == HudOutType.LEFT_ROUNDABOUT || type == HudOutType.RIGHT_ROUNDABOUT) {
            if (rbOut == HudAngle.AS_DIRECTION) dir.v else rbOut.v
        } else {
            0
        }
        val b3 = if (dir == HudAngle.LEFT_DOWN || dir == HudAngle.RIGHT_DOWN) 0 else dir.v
        return byteArrayOf(0x01, b1.toByte(), b2.toByte(), b3.toByte())
    }

    // ---------- 0x02 lanes ----------

    /**
     * Wire order: outline byte FIRST, arrow byte second — hardware-confirmed on HUD+
     * (2026-12-13): `{02, 2A, 15}` painted outline,green,outline,green,outline,… exactly.
     *
     * Bit mapping (also hardware-confirmed): segment position p (1 = leftmost) ↔ bit (6−p)
     * of each mask — leftmost segment = bit 5 (0x20), rightmost = bit 0 (0x01). Arrow-mask
     * bits paint FILLED (green) segments; outline-mask bits paint HOLLOW segments.
     */
    fun lanes(arrowMask: Int, outlineMask: Int): ByteArray =
        byteArrayOf(0x02, outlineMask.toByte(), arrowMask.toByte())

    // ---------- 0x03 distance ----------

    /**
     * Port of `setDistance(float, eUnits)`:
     * - km/mi below 10 -> tenths trick: send value*10 with the decimal flag 0xFF;
     * - digits use toDigit (0 -> 0x0A); consecutive LEADING 0x0A digits are blanked to 0x00;
     * - with a decimal and value < 1.0 the tenths digit is forced to 0x0A (renders "0.x");
     * - km/mi >= 10 truncate the fraction (12.3 -> "12") — faithful to the original.
     */
    fun distance(value: Float, unit: HudUnits): ByteArray {
        val hasDecimal = (unit == HudUnits.KILOMETRES || unit == HudUnits.MILES) && value < 10f
        var d = value.toInt()
        if (hasDecimal) d = (value * 10f).toInt()
        val arr = intArrayOf(
            0x03,
            td(d / 1000), td(d / 100), td(d / 10),
            if (hasDecimal) 0xFF else 0x00,
            td(d),
            unit.v,
        )
        blankLeadingZeros(arr)
        if (hasDecimal && d / 10 == 0) arr[3] = 0x0A
        return arr.toByteArray()
    }

    /** Verbatim `clearDistance()`: {03, 0, 0, 0, 00, 0, 0} — unit None, all blanks. */
    fun clearDistance(): ByteArray = byteArrayOf(0x03, 0, 0, 0, 0, 0, 0)

    private fun blankLeadingZeros(arr: IntArray) {
        if (arr[1] == 0x0A) {
            arr[1] = 0
            if (arr[2] == 0x0A) {
                arr[2] = 0
                if (arr[3] == 0x0A) arr[3] = 0
            }
        }
    }

    // ---------- 0x05 time ----------

    /**
     * Port of `setTime(h, m, flag, traffic, colon, h24)`.
     * Byte order: 05 | traffic | h10 | h1 | colon | m10 | m1 | h24suffix | flag.
     * NOTE: the 2013 gist put a flag-like byte at index 7 (inverted polarity) and 0x00 at
     * index 8 — Garminuino (hardware-verified, newer) is authoritative here, but M0 tests
     * both interpretations on real hardware.
     */
    fun setTime(h: Int, m: Int, flag: Boolean, traffic: Boolean, colon: Boolean, h24: Boolean): ByteArray = byteArrayOf(
        0x05,
        if (traffic) 0xFF.toByte() else 0,
        td(h / 10).toByte(),
        td(h).toByte(),
        if (colon) 0xFF.toByte() else 0,
        td(m / 10).toByte(),
        td(m).toByte(),
        if (h24) 0xFF.toByte() else 0,
        if (flag) 0xFF.toByte() else 0,
    )

    /** Port of `setRemainTime`, minus Garminuino's hour-blanking aesthetic: the user wants
     *  the hour visible ("0:10" for ten minutes), so h==0 sends real zero digits + colon.
     *  Same wire layout as setTime with the remaining-time flag on. */
    fun remainTime(h: Int, m: Int, traffic: Boolean): ByteArray =
        setTime(h, m, flag = true, traffic = traffic, colon = true, h24 = false)

    /**
     * Verbatim `clearTime()` — note: only 8 bytes (the original omits the flag byte).
     * ⚠ M0 round 3: because the flag byte is absent, the HUD keeps whatever icon state the
     * last FULL 0x05 command set — after remainTime (flag FF) the remaining-time icon
     * survives the clear. See [clearTimeFull].
     */
    fun clearTime(): ByteArray = byteArrayOf(0x05, 0, 0, 0, 0, 0, 0, 0)

    /**
     * M0 round-3 decode — the full clear: 9 bytes with flag = 0. The flag byte is the
     * remaining-time icon toggle (remainTime always sends FF → icon on; currentTime sends
     * 00 → icon off), so an explicit flag=0 clears the icon too. Probe pending: whether
     * flag=0 after remainTime erases the icon the 8-byte clear leaves behind.
     */
    fun clearTimeFull(): ByteArray = byteArrayOf(0x05, 0, 0, 0, 0, 0, 0, 0, 0)

    /** HUDAdapter.setCurrentTime(h, m) = setTime(h, m, false, false, true, false). */
    fun currentTime(h: Int, m: Int): ByteArray =
        setTime(h, m, flag = false, traffic = false, colon = true, h24 = false)

    // ---------- 0x06 speed ----------

    /**
     * Port of `setSpeed(nSpeed, bIcon)`. Note the original's oddity: the FIRST digit triple
     * is zeroed and the speed digits go into the SECOND triple. Kept verbatim — M0 will
     * reveal which field the VFD actually renders.
     */
    fun setSpeed(speed: Int, icon: Boolean): ByteArray {
        val hundreds: Int
        val tens: Int
        if (speed < 10) {
            hundreds = 0
            tens = 0
        } else {
            hundreds = (speed / 100) % 10
            tens = td(speed / 10)
        }
        val ones = td(speed)
        return byteArrayOf(
            0x06, 0, 0, 0,
            0, // bSlash = false
            hundreds.toByte(), tens.toByte(), ones.toByte(),
            0, // bSpeeding = false
            if (icon) 0xFF.toByte() else 0,
        )
    }

    /** Port of `setSpeedWarning(nSpeed, nLimit, bSpeeding, bIcon, bSlash)` — 10 payload bytes. */
    fun setSpeedWarning(speed: Int, limit: Int, speeding: Boolean, icon: Boolean, slash: Boolean): ByteArray = byteArrayOf(
        0x06,
        ((speed / 100) % 10).toByte(), td(speed / 10).toByte(), td(speed).toByte(),
        if (slash) 0xFF.toByte() else 0,
        ((limit / 100) % 10).toByte(), td(limit / 10).toByte(), td(limit).toByte(),
        if (speeding) 0xFF.toByte() else 0,
        if (icon) 0xFF.toByte() else 0,
    )

    /** Verbatim `clearSpeedAndWarning()`: ten zero bytes. ⚠ M0 round 2: the HUD IGNORES this
     *  (all-blank digit slots + icon=00 = "nothing to draw" → no-op). Kept for reference. */
    fun clearSpeedAndWarning(): ByteArray = ByteArray(10)

    /**
     * M0 round-2 decoded — the WORKING speed clear: `{06, digits all blank (0x00), icon FF}`.
     *
     * Decoded 0x06 layout: `{06, T1(3 digits), slash?, T2(3 digits), speeding?, icon?}` where
     * a 0x00 slot draws nothing, 0x0A draws "0", and leading zeros are blanked. With icon=FF
     * the digits are cleared but the icon stays. (An all-blank packet with icon=00 is ignored
     * by the HUD entirely — that's why the Garminuino-verbatim clear above does nothing.)
     */
    fun clearSpeedKeepIcon(): ByteArray = byteArrayOf(
        0x06, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0xFF.toByte(),
    )

    // ---------- 0x04 / 0x07 ----------

    fun cameraIcon(visible: Boolean): ByteArray = byteArrayOf(0x04, if (visible) 1 else 0)

    fun gpsLabel(visible: Boolean): ByteArray = byteArrayOf(0x07, if (visible) 1 else 0)

    // ---------- "alphabet" (0x03 with character slots) ----------

    /**
     * Port of `setAlphabet(a, b, c, d)` — NOT a separate command: it reuses the 0x03
     * distance packet with raw character codes in the digit slots (unit None). This is the
     * HUD's hidden "text" capability; M0 will reveal which glyphs the VFD font renders.
     */
    fun alphabet(a: Char, b: Char, c: Char, d: Char): ByteArray {
        val arr = intArrayOf(0x03, a.code, b.code, c.code, 0x00, d.code, 0x00)
        blankLeadingZeros(arr)
        return arr.toByteArray()
    }

    // ---------- brightness (complete frames, not payloads) ----------

    /**
     * Verbatim `setAutoBrightness()` — a complete hard-coded frame (header 0x7B, payload
     * `02` + seven zeros, i.e. a zeroed lanes command). Whether this really means "auto
     * brightness" on the HUD+ is an M0 question.
     */
    val AUTO_BRIGHTNESS_FRAME: ByteArray = byteArrayOf(
        0x10, 0x7B, 0x0E, 0x08, 0x00, 0x00, 0x00, 0x56, 0x15,
        0x02, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x02, 0x10, 0x03,
    )

    /**
     * Verbatim `setBrightness(int)` — its own 8-byte mini-frame with header 0x0F:
     * `10 0F 02 <brightness> 00 <crc> 10 03`. M0 will validate on the HUD+.
     */
    fun brightnessFrame(brightness: Int): ByteArray {
        val buf = ByteArray(8)
        buf[0] = 0x10
        buf[1] = 0x0F
        buf[2] = 0x02
        buf[3] = brightness.toByte()
        buf[4] = 0x00
        var sum = 0
        for (i in 1..4) sum += buf[i].toInt() and 0xFF
        buf[5] = ((-sum) and 0xFF).toByte()
        buf[6] = 0x10
        buf[7] = 0x03
        return buf
    }
}