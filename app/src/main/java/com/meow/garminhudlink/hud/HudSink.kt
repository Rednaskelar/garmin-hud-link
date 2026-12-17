package com.meow.garminhudlink.hud

/** A destination for wire packets (real BT link, log-only, …). */
interface HudSink {
    val label: String

    suspend fun write(packet: ByteArray): Boolean

    fun close() {}
}