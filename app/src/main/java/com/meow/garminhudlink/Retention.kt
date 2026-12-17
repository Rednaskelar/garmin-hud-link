package com.meow.garminhudlink

/**
 * Pure retention policy for the diagnostics stores (field notes,
 * field notes). Kept free of Android APIs so the arithmetic is JVM-testable:
 * callers do the file I/O ([com.meow.garminhudlink.bt.LoggingHudSink],
 * [com.meow.garminhudlink.nav.NavDumper]) and this object only decides *what* to
 * rotate or delete.
 *
 * Every store keeps one rotated backup ("×2" in the product plan):
 *  - `filesDir/hud-packets.log` → `hud-packets.log.1` at ~2 MB;
 *  - `filesDir/nav-dumps/dumps.jsonl` → `dumps.1.jsonl` at ~8 MB;
 *  - captured `filesDir/nav-dumps/icon_*.png` are pruned oldest-first beyond
 *    2000 files or 64 MB total. The template store lives elsewhere
 *    (`filesDir/templates/`) and is never touched by this policy.
 */
object Retention {
    /** Rotate the packet log once it would exceed ~2 MB (one `.1` backup kept). */
    const val PACKET_LOG_CAP_BYTES: Long = 2L * 1024 * 1024

    /** Rotate the dump JSONL once it would exceed ~8 MB (one `.1` backup kept). */
    const val DUMPS_CAP_BYTES: Long = 8L * 1024 * 1024

    /** Keep at most this many captured icon PNGs (oldest pruned first). */
    const val ICON_MAX_FILES: Int = 2000

    /** Keep the captured icon PNGs under this total size (oldest pruned first). */
    const val ICON_MAX_BYTES: Long = 64L * 1024 * 1024

    /**
     * True when appending [incomingBytes] to an existing [currentBytes] file would push
     * it over [capBytes], i.e. the caller should roll the current file to its `.1`
     * backup before writing. An empty file is never rotated: one oversized record is
     * allowed into a fresh file so a cap smaller than a single line can never loop.
     */
    fun shouldRotate(currentBytes: Long, incomingBytes: Int, capBytes: Long): Boolean =
        currentBytes > 0 && currentBytes + incomingBytes > capBytes

    /**
     * Names to delete so the surviving files fit within both [maxFiles] and [maxBytes].
     * [oldestFirst] is ordered oldest → newest and only entries from the front are
     * returned, so the newest captures survive. Deletion stops as soon as both limits
     * are satisfied; a list already within limits returns empty. An empty list or
     * non-positive limits are handled without special cases (the caller only passes
     * lists of real files, and would delete the oversized entries).
     */
    fun oldestToPrune(
        oldestFirst: List<Pair<String, Long>>,
        maxFiles: Int = ICON_MAX_FILES,
        maxBytes: Long = ICON_MAX_BYTES,
    ): List<String> {
        var count = oldestFirst.size
        var bytes = oldestFirst.sumOf { it.second }
        val prune = ArrayList<String>()
        for ((name, size) in oldestFirst) {
            if (count <= maxFiles && bytes <= maxBytes) break
            prune += name
            count--
            bytes -= size
        }
        return prune
    }
}
