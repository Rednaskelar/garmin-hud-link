package com.meow.garminhudlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure retention arithmetic behind the debug-only diagnostics caps (field notes). */
class RetentionTest {

    @Test
    fun `rotation triggers only when appending would exceed the cap`() {
        val cap = Retention.PACKET_LOG_CAP_BYTES
        assertFalse(Retention.shouldRotate(0, 100, cap))
        assertFalse(Retention.shouldRotate(cap - 100, 100, cap))
        assertTrue(Retention.shouldRotate(cap - 99, 100, cap))
        assertTrue(Retention.shouldRotate(cap, 1, cap))
    }

    @Test
    fun `an empty file is never rotated - a single oversized record may be written`() {
        assertFalse(Retention.shouldRotate(0, 10_000, 1024))
        assertTrue(Retention.shouldRotate(1, 10_000, 1024))
    }

    @Test
    fun `caps match the documented product limits`() {
        assertEquals(2L * 1024 * 1024, Retention.PACKET_LOG_CAP_BYTES)
        assertEquals(8L * 1024 * 1024, Retention.DUMPS_CAP_BYTES)
        assertEquals(2000, Retention.ICON_MAX_FILES)
        assertEquals(64L * 1024 * 1024, Retention.ICON_MAX_BYTES)
    }

    @Test
    fun `icons within both limits are kept`() {
        val icons = listOf("icon_1.png" to 10L, "icon_2.png" to 10L, "icon_3.png" to 10L)
        assertTrue(Retention.oldestToPrune(icons, maxFiles = 3, maxBytes = 30).isEmpty())
        assertTrue(Retention.oldestToPrune(emptyList(), maxFiles = 1, maxBytes = 1).isEmpty())
    }

    @Test
    fun `file count cap prunes the oldest icons only`() {
        val icons = listOf("icon_1.png" to 1L, "icon_2.png" to 1L, "icon_3.png" to 1L, "icon_4.png" to 1L)
        assertEquals(
            listOf("icon_1.png", "icon_2.png"),
            Retention.oldestToPrune(icons, maxFiles = 2, maxBytes = 1_000),
        )
    }

    @Test
    fun `byte cap prunes oldest icons until the total fits`() {
        val icons = listOf(
            "icon_1.png" to 40L,
            "icon_2.png" to 40L,
            "icon_3.png" to 10L,
            "icon_4.png" to 10L,
        )
        assertEquals(
            listOf("icon_1.png", "icon_2.png"),
            Retention.oldestToPrune(icons, maxFiles = 100, maxBytes = 30),
        )
    }

    @Test
    fun `both caps apply together and newest icons survive`() {
        val icons = (1..10).map { "icon_$it.png" to 10L } // 100 bytes total
        val pruned = Retention.oldestToPrune(icons, maxFiles = 5, maxBytes = 40)
        // 10 files -> maxFiles 5 removes 5; 50 remaining bytes > 40 removes one more.
        assertEquals((1..6).map { "icon_$it.png" }, pruned)
        assertEquals(40L, icons.drop(pruned.size).sumOf { it.second })
        assertTrue(pruned.none { it == "icon_10.png" })
    }

    @Test
    fun `a single icon larger than the byte cap is pruned rather than kept forever`() {
        val icons = listOf("icon_1.png" to 100L, "icon_2.png" to 1L)
        assertEquals(
            listOf("icon_1.png"),
            Retention.oldestToPrune(icons, maxFiles = 10, maxBytes = 50),
        )
    }
}
