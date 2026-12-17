package com.meow.garminhudlink.hud

/**
 * Wire-stuffing scheme.
 *
 * All three verified code sources agree on [STUFF_0x10]:
 *  - gabonator's 2013 gist (garmin_hud_2.cpp): doubles 0x10 at serialization time,
 *  - gabonator's 2016 gist update: same,
 *  - Garminuino's hardware-verified `GarminHUD.sendToHud()`: same (+ special case for
 *    a 10-byte payload whose length byte becomes 0x10).
 *
 * [NONE] and [DOUBLE_ALL] exist only as M0 control experiments.
 */
enum class StuffingMode { NONE, STUFF_0x10, DOUBLE_ALL }

/**
 * A selectable wire profile for the M0 verification matrix:
 * header byte {0x47, 0x7B} × stuffing {NONE, STUFF_0x10, DOUBLE_ALL}.
 *
 * Evidence for the default (0x7B + 0x10 stuffing):
 *  - Garminuino (hardware-verified, 2018-2020) uses exactly this,
 *  - gabonator's gist (2013/2016) uses exactly this.
 * The older "PacketDesc.txt" note claimed 0x47; that claim could not be re-verified
 * in this session, so 0x47 stays in the matrix as a control.
 */
data class HudProfile(
    val id: String,
    val label: String,
    val headerByte: Int,
    val stuffing: StuffingMode,
) {
    companion object {
        val GARMINUINO = HudProfile(
            "7b-s10", "0x7B + 0x10 stuffing — CONFIRMED on HUD+ (2026-12-13)", 0x7B, StuffingMode.STUFF_0x10
        )
        val P7B_NONE = HudProfile("7b-plain", "0x7B, no stuffing (control)", 0x7B, StuffingMode.NONE)
        val P7B_DBL = HudProfile("7b-dbl", "0x7B, every byte doubled (control ✗)", 0x7B, StuffingMode.DOUBLE_ALL)
        val P47_S10 = HudProfile("47-s10", "0x47 + 0x10 stuffing (control — ✗ on HUD+, untested on plain HUD)", 0x47, StuffingMode.STUFF_0x10)
        val P47_NONE = HudProfile("47-plain", "0x47, no stuffing (control — ✗ on HUD+, untested on plain HUD)", 0x47, StuffingMode.NONE)
        val P47_DBL = HudProfile("47-dbl", "0x47, every byte doubled (control — ✗ on HUD+, untested on plain HUD)", 0x47, StuffingMode.DOUBLE_ALL)

        val ALL = listOf(GARMINUINO, P7B_NONE, P7B_DBL, P47_S10, P47_NONE, P47_DBL)
        val DEFAULT = GARMINUINO
    }
}