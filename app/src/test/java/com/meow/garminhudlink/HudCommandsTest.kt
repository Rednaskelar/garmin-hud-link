package com.meow.garminhudlink

import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.hud.HudCommands
import com.meow.garminhudlink.hud.HudOutType
import com.meow.garminhudlink.hud.HudUnits
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Golden-byte tests for every command payload, hand-computed from Garminuino's
 * `GarminHUD.set*()` methods and gabonator's gist.
 */
class HudCommandsTest {

    // ---------- 0x01 direction ----------

    @Test
    fun directionSimpleMatchesGist() {
        // gist SetDirection: {0x01, 0x01, 0x00, angle}; HUDAdapter default type = Lane
        assertArrayEquals(byteArrayOf(0x01, 0x01, 0x00, 0x04), HudCommands.direction(HudAngle.RIGHT))
        assertArrayEquals(byteArrayOf(0x01, 0x01, 0x00, 0x10), HudCommands.direction(HudAngle.STRAIGHT))
        assertArrayEquals(byteArrayOf(0x01, 0x01, 0x00, 0x00), HudCommands.direction(HudAngle.AS_DIRECTION))
    }

    @Test
    fun roundaboutFrameCarriesTypeAndRepeatedExitAngle() {
        // Garmin §5.3: CCW exit → RightRoundabout type; byte2 repeats the exit angle.
        assertArrayEquals(
            byteArrayOf(0x01, 0x08, 0x40, 0x40),
            HudCommands.direction(HudAngle.LEFT, HudOutType.RIGHT_ROUNDABOUT, HudAngle.LEFT),
        )
        // U-turn at a roundabout: Down angle in both bytes.
        assertArrayEquals(
            byteArrayOf(0x01, 0x04, 0x01, 0x01),
            HudCommands.direction(HudAngle.DOWN, HudOutType.LEFT_ROUNDABOUT, HudAngle.DOWN),
        )
    }

    @Test
    fun directionDownIsSpecialCasedIntoByte1() {
        // LeftDown -> byte1 = 0x10, byte3 = 0; RightDown -> byte1 = 0x20, byte3 = 0
        assertArrayEquals(byteArrayOf(0x01, 0x10, 0x00, 0x00), HudCommands.direction(HudAngle.LEFT_DOWN))
        assertArrayEquals(byteArrayOf(0x01, 0x20, 0x00, 0x00), HudCommands.direction(HudAngle.RIGHT_DOWN))
    }

    @Test
    fun directionRoundaboutAndFlag() {
        // setDirection(LEFT, LEFT_ROUNDABOUT, LEFT) -> 01 <type=04> <rbOut=40> <angle=40>
        assertArrayEquals(
            byteArrayOf(0x01, 0x04, 0x40, 0x40),
            HudCommands.direction(HudAngle.LEFT, HudOutType.LEFT_ROUNDABOUT, HudAngle.LEFT),
        )
        // arrival: setDirection(STRAIGHT, RIGHT_FLAG, AS_DIRECTION) -> 01 40 00 10
        assertArrayEquals(
            byteArrayOf(0x01, 0x40, 0x00, 0x10),
            HudCommands.direction(HudAngle.STRAIGHT, HudOutType.RIGHT_FLAG, HudAngle.AS_DIRECTION),
        )
        // explicit roundabout exit: (LEFT, LEFT_ROUNDABOUT, EASY_LEFT) -> 01 04 20 40
        assertArrayEquals(
            byteArrayOf(0x01, 0x04, 0x20, 0x40),
            HudCommands.direction(HudAngle.LEFT, HudOutType.LEFT_ROUNDABOUT, HudAngle.EASY_LEFT),
        )
    }

    // ---------- 0x02 lanes ----------

    @Test
    fun lanesAreOutlineFirstThenArrow() {
        assertArrayEquals(byteArrayOf(0x02, 0x15, 0x2A), HudCommands.lanes(arrowMask = 0x2A, outlineMask = 0x15))
    }

    // ---------- 0x03 distance ----------

    @Test
    fun distance300Metres() {
        // 300 m: td(0)=0A -> blanked, 3, td(30)=0A (interior, kept), td(300)=0A
        assertArrayEquals(
            byteArrayOf(0x03, 0x00, 0x03, 0x0A, 0x00, 0x0A, 0x01),
            HudCommands.distance(300f, HudUnits.METRES),
        )
    }

    @Test
    fun distance1050Metres() {
        // 1050 m: 1, td(10)=0A, 5, td(1050)=0A — no leading blanking (first digit nonzero)
        assertArrayEquals(
            byteArrayOf(0x03, 0x01, 0x0A, 0x05, 0x00, 0x0A, 0x01),
            HudCommands.distance(1050f, HudUnits.METRES),
        )
    }

    @Test
    fun distanceKmMilesTenthsTrick() {
        // 1.5 km < 10 -> tenths=15, dec=0xFF: 03 00 00 01 FF 05 03
        assertArrayEquals(
            byteArrayOf(0x03, 0x00, 0x00, 0x01, 0xFF.toByte(), 0x05, 0x03),
            HudCommands.distance(1.5f, HudUnits.KILOMETRES),
        )
        // 0.5 km -> tenths=5: leading zeros blank, tenths digit forced to 0A ("0.5")
        assertArrayEquals(
            byteArrayOf(0x03, 0x00, 0x00, 0x0A, 0xFF.toByte(), 0x05, 0x03),
            HudCommands.distance(0.5f, HudUnits.KILOMETRES),
        )
        // 12.3 km >= 10 -> no decimal, fraction truncated (faithful to original)
        assertArrayEquals(
            byteArrayOf(0x03, 0x00, 0x00, 0x01, 0x00, 0x02, 0x03),
            HudCommands.distance(12.3f, HudUnits.KILOMETRES),
        )
        // 0.5 mi uses the same tenths trick with unit 5
        assertArrayEquals(
            byteArrayOf(0x03, 0x00, 0x00, 0x0A, 0xFF.toByte(), 0x05, 0x05),
            HudCommands.distance(0.5f, HudUnits.MILES),
        )
    }

    @Test
    fun clearSpeedKeepIconIsTheWorkingClear() {
        // M0 round 2: all-blank digits + icon FF clears the speed display (icon remains);
        // the Garminuino all-zero clear (icon 00) is ignored by the HUD entirely.
        assertArrayEquals(
            byteArrayOf(0x06, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF.toByte()),
            HudCommands.clearSpeedKeepIcon(),
        )
    }

    @Test
    fun clearDistanceIsAllZeros() {
        assertArrayEquals(byteArrayOf(0x03, 0, 0, 0, 0, 0, 0), HudCommands.clearDistance())
    }

    // ---------- 0x05 time ----------

    @Test
    fun currentTimeByteOrder() {
        // setTime(9,5,false,false,true,false): 05 00 0A 09 FF 0A 05 00 00
        assertArrayEquals(
            byteArrayOf(0x05, 0x00, 0x0A, 0x09, 0xFF.toByte(), 0x0A, 0x05, 0x00, 0x00),
            HudCommands.currentTime(9, 5),
        )
    }

    @Test
    fun remainTimeShowsFullHour() {
        // remainTime(1,23,false): 05 00 0A 01 FF 02 03 00 FF
        assertArrayEquals(
            byteArrayOf(0x05, 0x00, 0x0A, 0x01, 0xFF.toByte(), 0x02, 0x03, 0x00, 0xFF.toByte()),
            HudCommands.remainTime(1, 23, false),
        )
        // remainTime(0,5,false) → "0:05": real zero digits + colon, no Garminuino blanking.
        assertArrayEquals(
            byteArrayOf(0x05, 0x00, 0x0A, 0x0A, 0xFF.toByte(), 0x0A, 0x05, 0x00, 0xFF.toByte()),
            HudCommands.remainTime(0, 5, false),
        )
        // remainTime(3,40,false) → "3:40"
        assertArrayEquals(
            byteArrayOf(0x05, 0x00, 0x0A, 0x03, 0xFF.toByte(), 0x04, 0x0A, 0x00, 0xFF.toByte()),
            HudCommands.remainTime(3, 40, false),
        )
    }

    @Test
    fun clearTimeFullIsNineBytes() {
        // M0 round 3: the 8-byte verbatim clear omits the flag byte (icon toggle), so the
        // remaining-time icon survives it; the 9-byte clear with flag=0 should erase all.
        assertArrayEquals(
            byteArrayOf(0x05, 0, 0, 0, 0, 0, 0, 0, 0),
            HudCommands.clearTimeFull(),
        )
    }

    @Test
    fun clearTimeIsEightBytes() {
        assertArrayEquals(byteArrayOf(0x05, 0, 0, 0, 0, 0, 0, 0), HudCommands.clearTime())
    }

    // ---------- 0x06 speed ----------

    @Test
    fun setSpeedPutsDigitsInSecondTriple() {
        // setSpeed(72,true): first triple zeroed, speed in second triple, icon on
        assertArrayEquals(
            byteArrayOf(0x06, 0, 0, 0, 0, 0, 0x07, 0x02, 0, 0xFF.toByte()),
            HudCommands.setSpeed(72, true),
        )
        // setSpeed(5,true): <10 -> hundreds/tens blank, ones = td(5) = 5
        assertArrayEquals(
            byteArrayOf(0x06, 0, 0, 0, 0, 0, 0, 0x05, 0, 0xFF.toByte()),
            HudCommands.setSpeed(5, true),
        )
    }

    @Test
    fun speedWarningLayout() {
        // setSpeedWarning(72,60,false,false,false): 06 00 07 02 00 00 06 0A 00 00
        assertArrayEquals(
            byteArrayOf(0x06, 0x00, 0x07, 0x02, 0x00, 0x00, 0x06, 0x0A, 0x00, 0x00),
            HudCommands.setSpeedWarning(72, 60, false, false, false),
        )
        assertArrayEquals(ByteArray(10), HudCommands.clearSpeedAndWarning())
    }

    // ---------- icons, alphabet, brightness ----------

    @Test
    fun iconsAlphabetBrightness() {
        assertArrayEquals(byteArrayOf(0x04, 0x01), HudCommands.cameraIcon(true))
        assertArrayEquals(byteArrayOf(0x07, 0x01), HudCommands.gpsLabel(true))
        // alphabet('A','B','C','D') -> 0x03 packet with raw char codes: 03 41 42 43 00 44 00
        assertArrayEquals(
            byteArrayOf(0x03, 0x41, 0x42, 0x43, 0x00, 0x44, 0x00),
            HudCommands.alphabet('A', 'B', 'C', 'D'),
        )
        // setBrightness(50): 10 0F 02 32 00 <crc> 10 03; crc = -(0F+02+32+00)&0xFF = 0xBD
        assertArrayEquals(
            byteArrayOf(0x10, 0x0F, 0x02, 0x32, 0x00, 0xBD.toByte(), 0x10, 0x03),
            HudCommands.brightnessFrame(50),
        )
        // auto-brightness: verbatim 20-byte frame, header 0x7B, own CRC 0x02
        val frame = HudCommands.AUTO_BRIGHTNESS_FRAME
        assertEquals(20, frame.size)
        assertEquals(0x10, frame[0].toInt() and 0xFF)
        assertEquals(0x7B, frame[1].toInt() and 0xFF)
        assertEquals(0x02, frame[17].toInt() and 0xFF)
        assertEquals(0x10, frame[18].toInt() and 0xFF)
        assertEquals(0x03, frame[19].toInt() and 0xFF)
    }
}