package com.meow.garminhudlink

import com.meow.garminhudlink.hud.HudAngle
import com.meow.garminhudlink.hud.HudCommands
import com.meow.garminhudlink.hud.HudOutType
import com.meow.garminhudlink.hud.HudProfile
import com.meow.garminhudlink.hud.HudProtocol
import com.meow.garminhudlink.hud.StuffingMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Golden-byte tests for the wire framing. Values hand-computed from the packet layout
 * and cross-checked against Garminuino's `sendToHud()` and gabonator's gist.
 */
class HudProtocolTest {

    /**
     * Hand-computed golden: SetDirection(RIGHT, Lane) — payload 01 01 00 04, header 0x7B,
     * no stuffing. CRC = -(7B+0A+04+00+00+00+55+15+01+01+00+04) & 0xFF = -(249) & 0xFF = 0x07.
     */
    @Test
    fun goldenDirectionRightPlain7B() {
        val packet = HudProtocol.buildPacket(byteArrayOf(0x01, 0x01, 0x00, 0x04), HudProfile.P7B_NONE)
        assertArrayEquals(
            byteArrayOf(
                0x10, 0x7B, 0x0A, 0x04, 0x00, 0x00, 0x00, 0x55, 0x15,
                0x01, 0x01, 0x00, 0x04, 0x07, 0x10, 0x03,
            ),
            packet,
        )
    }

    /** Same payload with the 0x47 control header: CRC = -(197) & 0xFF = 0x3B. */
    @Test
    fun goldenDirectionRightPlain47() {
        val packet = HudProtocol.buildPacket(byteArrayOf(0x01, 0x01, 0x00, 0x04), HudProfile.P47_NONE)
        assertArrayEquals(
            byteArrayOf(
                0x10, 0x47, 0x0A, 0x04, 0x00, 0x00, 0x00, 0x55, 0x15,
                0x01, 0x01, 0x00, 0x04, 0x3B, 0x10, 0x03,
            ),
            packet,
        )
    }

    /** STUFF_0x10 doubles the interior 0x10 (direction LEFT_DOWN payload 01 10 00 00). */
    @Test
    fun stuff0x10DoublesInteriorPayloadByte() {
        val payload = HudCommands.direction(HudAngle.LEFT_DOWN)
        assertArrayEquals(byteArrayOf(0x01, 0x10, 0x00, 0x00), payload)

        val packet = HudProtocol.buildPacket(payload, HudProfile.GARMINUINO)
        // raw (16 B): 10 7B 0A 04 00 00 00 55 15 01 [10] 00 00 FC 10 03
        // stuffed (17 B): the payload 0x10 at raw index 10 is doubled; leading 0x10 and
        // trailing 10 03 are untouched.
        assertEquals(17, packet.size)
        assertEquals(0x10, packet[0].toInt() and 0xFF)
        assertEquals(0x7B, packet[1].toInt() and 0xFF)
        assertEquals(0x01, packet[9].toInt() and 0xFF)
        assertEquals(0x10, packet[10].toInt() and 0xFF)
        assertEquals(0x10, packet[11].toInt() and 0xFF) // the stuffed copy
        assertEquals(0x00, packet[12].toInt() and 0xFF)
        assertEquals(0xFC, packet[14].toInt() and 0xFF) // CRC over UNSTUFFED bytes
        assertEquals(0x10, packet[15].toInt() and 0xFF)
        assertEquals(0x03, packet[16].toInt() and 0xFF)
    }

    /** 10-byte payload -> length byte (len+6) == 0x10 -> itself stuffed (Garminuino special case). */
    @Test
    fun lengthByteStuffedForTenBytePayload() {
        val payload = HudCommands.setSpeedWarning(72, 60, speeding = false, icon = true, slash = false)
        assertEquals(10, payload.size)

        val raw = HudProtocol.buildPacket(payload, HudProfile.P7B_NONE) // 22 bytes, reference
        val packet = HudProtocol.buildPacket(payload, HudProfile.GARMINUINO) // 23 bytes

        assertEquals(23, packet.size)
        assertEquals(0x10, packet[2].toInt() and 0xFF)
        assertEquals(0x10, packet[3].toInt() and 0xFF) // duplicated length byte
        assertEquals(0x0A, packet[4].toInt() and 0xFF) // data_len byte, never stuffed
        // CRC byte sits at index 20 after stuffing; must equal the unstuffed CRC.
        val expectedCrc = HudProtocol.crc(raw, 1, raw.size - 3)
        assertEquals(expectedCrc, packet[20].toInt() and 0xFF)
        assertEquals(0x10, packet[21].toInt() and 0xFF)
        assertEquals(0x03, packet[22].toInt() and 0xFF)
    }

    /** data_len byte (idx 3) is never stuffed, even when it would be 0x10 (16-byte payload). */
    @Test
    fun dataLenByteNeverStuffed() {
        val payload = ByteArray(16) { 0x00 }
        val packet = HudProtocol.buildPacket(payload, HudProfile.GARMINUINO)
        // raw[3] == 0x10 (data_len LE low byte) — must NOT be doubled.
        assertEquals(0x10, packet[3].toInt() and 0xFF)
        assertEquals(0x00, packet[4].toInt() and 0xFF)
        // Only the payload zeros... none are 0x10, so size stays raw+0.
        assertEquals(28, packet.size)
    }

    @Test
    fun doubleAllDoublesEveryByte() {
        val packet = HudProtocol.buildPacket(byteArrayOf(0x01, 0x01, 0x00, 0x04), HudProfile.P7B_DBL)
        assertEquals(32, packet.size)
        for (i in 0 until 16) {
            assertEquals(packet[2 * i], packet[2 * i + 1])
        }
        assertEquals(0x10.toByte(), packet[0])
        assertEquals(0x03.toByte(), packet[31])
    }

    /** Property: every profile produces a well-framed packet whose CRC matches the unstuffed bytes. */
    @Test
    fun allProfilesAreWellFramed() {
        val payloads = listOf(
            ByteArray(0),
            byteArrayOf(0x00),
            byteArrayOf(0x01, 0x01, 0x00, 0x04),
            byteArrayOf(0x03, 0x00, 0x03, 0x0A, 0x00, 0x0A, 0x01),
            HudCommands.setSpeedWarning(72, 60, false, true, false),
            ByteArray(16),
        )
        for (profile in HudProfile.ALL) {
            for (payload in payloads) {
                val packet = HudProtocol.buildPacket(payload, profile)
                assertEquals("start", 0x10, packet[0].toInt() and 0xFF)
                assertEquals("end", 0x03, packet[packet.size - 1].toInt() and 0xFF)
                // DOUBLE_ALL doubles the leading 0x10 too, so the header sits at index 2 there.
                val headerIdx = if (profile.stuffing == StuffingMode.DOUBLE_ALL) 2 else 1
                assertEquals("header", profile.headerByte, packet[headerIdx].toInt() and 0xFF)
                // Reference must share the profile's header byte — only the stuffing differs.
                val raw = HudProtocol.buildPacket(payload, profile.copy(stuffing = StuffingMode.NONE))
                val expectedCrc = HudProtocol.crc(raw, 1, raw.size - 3)
                val crcIdx = when (profile.stuffing) {
                    StuffingMode.NONE -> payload.size + 9
                    StuffingMode.STUFF_0x10 -> payload.size + 9 +
                        countDoubles(payload, profile) // length byte + payload 0x10s
                    StuffingMode.DOUBLE_ALL -> (payload.size + 9) * 2
                }
                assertEquals("crc@${profile.id}/${payload.size}B", expectedCrc, packet[crcIdx].toInt() and 0xFF)
            }
        }
    }

    private fun countDoubles(payload: ByteArray, profile: HudProfile): Int {
        if (profile.stuffing != StuffingMode.STUFF_0x10) return 0
        var n = 0
        if (payload.size + 6 == 0x10) n++ // length byte becomes 0x10
        n += payload.count { it == 0x10.toByte() }
        return n
    }

    @Test
    fun hexRoundTrip() {
        val bytes = byteArrayOf(0x01, 0x01, 0x00, 0x04, 0x7B.toByte(), 0x00)
        assertEquals("01 01 00 04 7B 00", HudProtocol.toHex(bytes))
        assertArrayEquals(bytes, HudProtocol.fromHex("01 01 00 04 7B 00"))
        assertArrayEquals(bytes, HudProtocol.fromHex("010100047b00"))
        assertEquals(null, HudProtocol.fromHex("zz"))
    }
}