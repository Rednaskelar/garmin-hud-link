package com.meow.garminhudlink

/**
 * Stable, user-facing phases derived from [com.meow.garminhudlink.bt.HudLink.connection].
 * The raw connection text still carries retry counters/cadence for logs and debugging, but
 * the UI and status notification show only these localized, non-jumping phrases (1.3.6).
 */
enum class LinkPhase {
    CONNECTED,
    CONNECTING,
    UNREACHABLE,
    BLUETOOTH_OFF,
    BT_PERMISSION,
    DISCONNECTED,
}

fun linkPhase(raw: String): LinkPhase = when {
    raw.startsWith("connected") -> LinkPhase.CONNECTED
    raw.startsWith("connecting") -> LinkPhase.CONNECTING
    raw == "disconnected" -> LinkPhase.DISCONNECTED
    raw.startsWith("Bluetooth off") -> LinkPhase.BLUETOOTH_OFF
    raw.startsWith("missing Bluetooth permission") -> LinkPhase.BT_PERMISSION
    // "HUD not found", "HUD not reachable", "still no HUD", "link lost", "reconnect gave up"
    else -> LinkPhase.UNREACHABLE
}
