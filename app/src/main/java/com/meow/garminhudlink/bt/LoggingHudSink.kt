package com.meow.garminhudlink.bt

import android.content.Context
import android.util.Log
import com.meow.garminhudlink.Retention
import com.meow.garminhudlink.hud.HudProtocol
import com.meow.garminhudlink.hud.HudSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LogEntry(val timeMs: Long, val desc: String, val hex: String, val size: Int)

/**
 * Packet recorder: every packet goes to the on-screen log, and is also appended to
 * `filesDir/hud-packets.log` (included in the Diagnostics export zip) in every build.
 * Release field logs are the main debugging tool; retention caps keep the file bounded.
 *
 * Retention: the log is capped at ~2 MB; before a write that would cross the cap it
 * rotates to `hud-packets.log.1` (one backup, the older `.1` is replaced). Clear deletes
 * both files; the in-memory list feeds the log card.
 */
class LoggingHudSink(context: Context, override val label: String = "LOG") : HudSink {
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val logFile = File(context.filesDir, "hud-packets.log")
    private val backupFile = File(context.filesDir, "hud-packets.log.1")

    /** Serialises rotation + append (record() runs on the link's IO and the UI threads). */
    private val fileLock = Any()

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    override suspend fun write(packet: ByteArray): Boolean {
        record("(sink)", packet, null)
        return true
    }

    /** Log a packet with a human description and the wire profile used (null = pre-framed). */
    fun record(desc: String, packet: ByteArray, profileLabel: String?) {
        val hex = HudProtocol.toHex(packet)
        val line = buildString {
            append(timeFmt.format(Date()))
            append("  [").append(desc).append("]")
            if (profileLabel != null) append(" (").append(profileLabel).append(")")
            append("  ").append(hex)
            append("  (").append(packet.size).append(" B)")
        }
        _entries.update {
            (listOf(LogEntry(System.currentTimeMillis(), desc + (profileLabel?.let { " · $it" } ?: ""), hex, packet.size)) + it)
                .take(300)
        }
        // Diagnostics are written in every build (release field logs are the main
        // debugging tool); retention caps and Clear keep the file bounded.
        // Failures are harmless.
        runCatching { appendLine((line + "\n").toByteArray()) }
            .onFailure { Log.w(TAG, "packet log write failed", it) }
    }

    /** Log a status line without a packet (connection events, write results…). */
    fun status(desc: String) {
        _entries.update { (listOf(LogEntry(System.currentTimeMillis(), desc, "", 0)) + it).take(300) }
    }

    private fun appendLine(bytes: ByteArray) {
        synchronized(fileLock) {
            if (Retention.shouldRotate(logFile.length(), bytes.size, Retention.PACKET_LOG_CAP_BYTES)) {
                // Keep exactly one backup: drop the previous .1, then move the live log
                // aside. If the rename is unavailable, truncate instead of growing
                // without bound; the caller's runCatching keeps any failure harmless.
                runCatching {
                    if (backupFile.exists()) backupFile.delete()
                    if (!logFile.renameTo(backupFile)) logFile.delete()
                }.onFailure {
                    runCatching { logFile.delete() }
                    Log.w(TAG, "packet log rotation failed", it)
                }
            }
            FileOutputStream(logFile, true).use { it.write(bytes) }
        }
    }

    fun clear() {
        _entries.value = emptyList()
        // field notes: clearing used to reset only the in-memory list, so the next export
        // still shipped the old hud-packets.log. Delete the live log AND its rotated .1
        // backup; the next record() recreates the log. A failed delete is harmless
        // (entries are still cleared).
        synchronized(fileLock) {
            runCatching {
                if (logFile.exists()) logFile.delete()
                if (backupFile.exists()) backupFile.delete()
            }.onFailure { Log.w(TAG, "packet log clear failed", it) }
        }
    }

    private companion object {
        const val TAG = "LoggingHudSink"
    }
}
