package com.meow.garminhudlink.hud

/**
 * Garmin HUD wire framing — faithful Kotlin port of Garminuino's `GarminHUD.sendToHud()`,
 * cross-checked against gabonator's 2013 gist (`garmin_hud_2.cpp`).
 *
 * Packet layout (before stuffing):
 *   10 | header | len+6 | len (4B LE) | 55 15 | payload | crc | 10 03
 *
 * CRC: two's complement of the sum of the UNSTUFFED bytes from the header byte
 * through the last payload byte (indices 1..len+8 of the raw packet).
 *
 * Stuffing (STUFF_0x10): every 0x10 in the body (header/length/magic/payload, indices
 * 1..len+8) is transmitted twice. The leading 0x10 (index 0), the CRC byte and the
 * trailing `10 03` are appended after stuffing and never doubled — matching Garminuino,
 * whose CRC loop runs over the stuffed buffer and then subtracts the stuffed duplicates.
 *
 * Special case (falls out automatically): when the payload length is exactly 0x0A, the
 * packet-length byte (len+6) equals 0x10 and gets stuffed — the same situation Garminuino
 * handles with its explicit `if (nLen == 0xa)` branch (10-byte payloads = speed commands).
 */
object HudProtocol {
    const val START = 0x10
    const val MAGIC0 = 0x55
    const val MAGIC1 = 0x15
    const val END_MARKER = 0x03

    /** Builds the full wire packet for [payload] under [profile]. Pure function. */
    fun buildPacket(payload: ByteArray, profile: HudProfile): ByteArray {
        val len = payload.size
        val raw = ByteArray(len + 12)
        raw[0] = START.toByte()
        raw[1] = profile.headerByte.toByte()
        raw[2] = (len + 6).toByte()
        raw[3] = (len and 0xFF).toByte()
        raw[4] = ((len ushr 8) and 0xFF).toByte()
        raw[5] = 0
        raw[6] = 0
        raw[7] = MAGIC0.toByte()
        raw[8] = MAGIC1.toByte()
        payload.copyInto(raw, destinationOffset = 9)
        raw[len + 9] = crc(raw, 1, len + 9).toByte()
        raw[len + 10] = START.toByte()
        raw[len + 11] = END_MARKER.toByte()
        return when (profile.stuffing) {
            StuffingMode.NONE -> raw
            StuffingMode.STUFF_0x10 -> stuff0x10(raw, len)
            StuffingMode.DOUBLE_ALL -> raw.flatMap { listOf(it, it) }.toByteArray()
        }
    }

    /** CRC = two's complement of the sum of raw[from until to] (to exclusive). */
    fun crc(raw: ByteArray, from: Int, to: Int): Int {
        var sum = 0
        for (i in from until to) sum += raw[i].toInt() and 0xFF
        return (-sum) and 0xFF
    }

    private fun stuff0x10(raw: ByteArray, len: Int): ByteArray {
        val out = ArrayList<Byte>(raw.size + 10)
        for (i in raw.indices) {
            out.add(raw[i])
            // Body = length byte (idx 2, only when it equals 0x10, i.e. 10-byte payloads)
            // + payload bytes (idx 9..len+8). Index 0, the data_len bytes (3..6), the CRC
            // and the trailer are never stuffed — faithful to Garminuino's sendToHud().
            if ((i == 2 || i in 9..len + 8) && raw[i] == START.toByte()) out.add(START.toByte())
        }
        return out.toByteArray()
    }

    fun toHex(b: ByteArray): String = b.joinToString(" ") { "%02X".format(it) }

    /** Parses "01 01 00 04" / "01010004" / "0x01,0x01,..." into bytes; null on bad input. */
    fun fromHex(hex: String): ByteArray? = runCatching {
        val clean = hex.lowercase().replace(Regex("[\\s:,-]|0x"), "")
        require(clean.length % 2 == 0 && clean.all { it in '0'..'9' || it in 'a'..'f' })
        ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }.getOrNull()
}