package com.meow.garminhudlink.ui

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Bundles the diagnostics the app produces (packet log, dump JSONL, arrow PNGs,
 * template store) into one zip and publishes it to Downloads. The diagnostic stores
 * are rotated with one backup each, so the rotated `.1` packet log / dump JSONL are
 * included too when present (`hud-packets.log.1`, `nav-dumps.1.jsonl`).
 *
 * The zip is built in the app's cache directory and deleted after publishing
 * (field notes): a failed or abandoned export must not leave multi-MB copies behind in
 * filesDir. Every failure propagates as an exception — the ViewModel shows it as an
 * error instead of claiming "Exported"; a null MediaStore output stream falls back to
 * app-specific external storage instead of being reported as success.
 */
object Exporter {

    private const val TAG = "Exporter"
    private const val ZIP_PREFIX = "garminhud-recon-"

    suspend fun zipAndPublish(context: Context): String = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val cacheDir = context.cacheDir
        // Drop zips left behind by an earlier crash/kill so the cache cannot grow forever.
        cacheDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(ZIP_PREFIX) && it.extension.equals("zip", ignoreCase = true) }
            ?.forEach { stale ->
                try {
                    stale.delete()
                } catch (e: SecurityException) {
                    Log.w(TAG, "could not delete stale export ${stale.name}", e)
                }
            }
        val zipFile = File(cacheDir, "$ZIP_PREFIX$stamp.zip")
        try {
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                addFile(zos, "hud-packets.log", File(context.filesDir, "hud-packets.log"))
                // Rotated backups (debug retention: one .1 per store) are part of the
                // diagnostic history when they exist.
                addFile(zos, "hud-packets.log.1", File(context.filesDir, "hud-packets.log.1"))
                addFile(zos, "nav-dumps.jsonl", File(context.filesDir, "nav-dumps/dumps.jsonl"))
                addFile(zos, "nav-dumps.1.jsonl", File(context.filesDir, "nav-dumps/dumps.1.jsonl"))
                File(context.filesDir, "nav-dumps").listFiles()
                    ?.filter { it.isFile && it.extension.equals("png", ignoreCase = true) }
                    ?.forEach { addFile(zos, "nav-dumps/${it.name}", it) }
                // The template store the matcher actually used on THIS device (M4:
                // re-rendered from the installed Maps on version change).
                addFile(zos, "templates/stamp.txt", File(context.filesDir, "templates/stamp.txt"))
                File(context.filesDir, "templates").listFiles { it.isDirectory }
                    ?.forEach { stampDir ->
                        stampDir.listFiles()
                            ?.filter { it.isFile && it.extension.equals("png", ignoreCase = true) }
                            ?.forEach { addFile(zos, "templates/${stampDir.name}/${it.name}", it) }
                    }
                zos.putNextEntry(ZipEntry("README.txt"))
                zos.write(README.toByteArray())
                zos.closeEntry()
            }
            publish(context, zipFile)
        } finally {
            // The cache copy is only a staging file; Downloads / app external storage keeps
            // the delivered copy.
            try {
                zipFile.delete()
            } catch (e: SecurityException) {
                Log.w(TAG, "could not delete staging zip ${zipFile.name}", e)
            }
        }
    }

    private fun addFile(zos: ZipOutputStream, name: String, file: File) {
        if (!file.isFile) return
        zos.putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(zos) }
        zos.closeEntry()
    }

    private fun publish(context: Context, zipFile: File): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, zipFile.name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                }
                context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            }.getOrNull()
            if (uri != null) {
                val copied = runCatching {
                    // openOutputStream may legally return null: never report that as
                    // "Exported" (field notes).
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: error("MediaStore returned no output stream")
                    out.use { target ->
                        zipFile.inputStream().use { it.copyTo(target) }
                    }
                }
                if (copied.isSuccess) return "Exported to Downloads: ${zipFile.name}"
                // Remove the empty/partial Downloads row, then fall back to app storage.
                try {
                    context.contentResolver.delete(uri, null, null)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "could not remove partial Downloads entry", e)
                }
            }
        }
        return fallback(context, zipFile)
    }

    private fun fallback(context: Context, zipFile: File): String {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.exists()) dir.mkdirs()
        val dest = File(dir, zipFile.name)
        zipFile.inputStream().use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        }
        return "Exported to ${dest.absolutePath} (adb pull)"
    }

    private val README = """HUD Link diagnostic export
==========================
hud-packets.log   every packet this app sent (hex + description + wire profile)
hud-packets.log.1 previous packet log, rotated at ~2 MB (one backup kept)
nav-dumps.jsonl   captured Google Maps notifications (one JSON object per line)
nav-dumps.1.jsonl previous dump JSONL, rotated at ~8 MB (one backup kept)
nav-dumps/*.png   largeIcon bitmaps captured from those notifications
                  (these are the turn-arrow images for template matching)
nav-dumps/maneuver_*.png
                  Maps' own maneuver_* vector family rendered on-device (M0 r8) from
                  the installed Maps package — the full arrow set straight from YOUR
                  Maps APK (aapt2-verified), written by the dev "Render maneuvers" button
templates/<stamp>/ the template store the matcher used on THIS device: the family
                  re-rendered on-device from the installed Maps at its current version
                  stamp (templates/stamp.txt names it). NO artwork is bundled in the
                  APK: templates exist only after the device has rendered them from the
                  installed Maps package, and matching falls back to text-only when
                  that store is absent.

On-disk diagnostics (packet log, nav dumps, captured icon PNGs) are kept in every
build because release field logs are the main debugging tool; the release Diagnostics
card exposes the log, export and clear actions. Debug builds add the heavy recon tools
(M0 matrix, raw sender, template renderer, mock GPS, per-notification dump card).
Retention caps: packet log ~2 MB ×2, dump JSONL ~8 MB ×2, captured icon PNGs 2000 files /
64 MB total, oldest pruned first. Clear log/dumps deletes the files. The template store is
not user data and is kept in both builds because icon matching needs it.

This archive contains real route data (street names, arrival times, notification
extras) and captured Google Maps artwork — keep it private and delete it when no
longer needed.

Recon procedure (debug build): run the framing matrix + command matrix against the
HUD+, note which combinations make it respond, drive with Maps in EN/PL/DE, then
send this zip back. See field notes.md section 9 for the test matrix.
""".trimIndent()
}
