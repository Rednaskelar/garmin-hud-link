package com.meow.garminhudlink.hud

/** Turn-arrow angle values for cmd 0x01 (eOutAngle in Garminuino). */
enum class HudAngle(val v: Int) {
    DOWN(0x01),
    SHARP_RIGHT(0x02),
    RIGHT(0x04),
    EASY_RIGHT(0x08),
    STRAIGHT(0x10),
    EASY_LEFT(0x20),
    LEFT(0x40),
    SHARP_LEFT(0x80),
    LEFT_DOWN(0x81),
    RIGHT_DOWN(0x82),
    /** "No direction yet" / clear — used as roundaboutOut and as the nav-end arrow. */
    AS_DIRECTION(0x00);

    companion object {
        fun of(v: Int): HudAngle? = entries.firstOrNull { it.v == v }
    }
}

/** Arrow type / decoration values (eOutType in Garminuino). */
enum class HudOutType(val v: Int) {
    OFF(0x00),
    LANE(0x01),
    LONGER_LANE(0x02),
    LEFT_ROUNDABOUT(0x04),
    RIGHT_ROUNDABOUT(0x08),
    RIGHT_FLAG(0x40),
    ARROW_ONLY(0x80),
}

/** Distance units (eUnits in Garminuino). */
enum class HudUnits(val v: Int) {
    NONE(0),
    METRES(1),
    KILOMETRES(3),
    MILES(5),
    FOOT(8),
}