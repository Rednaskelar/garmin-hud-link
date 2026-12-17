package com.meow.garminhudlink.nav

import org.json.JSONArray
import org.json.JSONObject

/**
 * One captured Maps navigation notification (posted or removed) — the M0 corpus that
 * becomes parser fixtures and arrow templates, regenerated from the user's actual
 * device and actual Google Maps version.
 */
data class NavDumpRecord(
    val timeMs: Long,
    val removed: Boolean,
    val pkg: String,
    val key: String,
    val id: Int,
    val tag: String?,
    val group: String?,
    val isOngoing: Boolean,
    val title: String?,
    val text: String?,
    val subText: String?,
    val bigText: String?,
    val extraKeys: List<String>,
    val extraStrings: Map<String, String>,
    val extraDump: Map<String, String> = emptyMap(),
    val iconFile: String?,
    val iconW: Int,
    val iconH: Int,
    val iconDiag: String?,
    val iconResName: String? = null,
    /** Android 16 / Maps 26.49: the progress bar — remaining distance = max − progress. */
    val progressM: Long? = null,
    val progressMaxM: Long? = null,
) {
    fun toJson(): String = JSONObject().apply {
        put("timeMs", timeMs)
        put("removed", removed)
        put("pkg", pkg)
        put("key", key)
        put("id", id)
        put("tag", tag)
        put("group", group)
        put("ongoing", isOngoing)
        put("title", title)
        put("text", text)
        put("subText", subText)
        put("bigText", bigText)
        put("extraKeys", JSONArray(extraKeys))
        val es = JSONObject()
        extraStrings.forEach { (k, v) -> es.put(k, v) }
        put("extraStrings", es)
        val ed = JSONObject()
        extraDump.forEach { (k, v) -> ed.put(k, v) }
        put("extraDump", ed)
        put("iconFile", iconFile)
        put("iconW", iconW)
        put("iconH", iconH)
        put("iconDiag", iconDiag)
        iconResName?.let { put("iconResName", it) }
        progressM?.let { put("progressM", it) }
        progressMaxM?.let { put("progressMaxM", it) }
    }.toString()
}