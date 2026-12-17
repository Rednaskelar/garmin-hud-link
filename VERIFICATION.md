# Verification

Status for **HUD Link 1.4.2**. Field exports and device identifiers are private and are not
in this repository; the numbers below are copied from the local verification runs.

## Build and automated checks

| Check | Result |
|---|---|
| `testDebugUnitTest` | **110 / 110** passing (JVM) |
| `lintDebug` | **0 errors**, 32 warnings, 1 hint (KTX suggestions, dependency-update notices, debug-only fields) |
| `assembleDebug` | debug APK builds |
| `assembleRelease` | signed release APK, 1,432,962 bytes, v2-signed, 16 KB-aligned |
| Permissions | release has no `ACCESS_MOCK_LOCATION`; no `INTERNET` permission |
| Localization | 168 string keys each in `values`, `values-pl`, `values-de` |
| Manifest/package | `com.meow.garminhudlink`, version 1.4.2 (versionCode 15), minSdk 24, targetSdk 37 |
| Build environment | Windows 11, JDK 25 (Gradle daemon toolchain), Android SDK platform 37.0 |
| GitHub Actions | Android CI green on `92172cd` and `b72daa7`; Release APK workflow green on tag `v1.4.2`; [release v1.4.2](https://github.com/Rednaskelar/garmin-hud-link/releases/tag/v1.4.2) published with the signed APK (signature and version 1.4.2/15 re-verified after download) |

The release APK was installed and launched on an Android 12 phone; Home and the status
notification rendered normally. The app was force-stopped after the desk check. The HUD was
**unreachable at the desk** during the 1.4.2 check, so the HUD-side items below remain
pending; they are not claimed as hardware-verified.

## 1.4.2 roundabout fix — offline icon replay

A field export from 2026-12-17 contained **599 unique captured notification icons**. Before
the fix, **213** of them produced no icon match:

- best wrong candidate: `maneuver_on_ramp_normal_right`, IoU **0.56** (threshold 0.70);
- these 213 were roundabout icons whose ring is drawn at **alpha 127** (the arrow is
  alpha 255). `IconMatcher.maskOf` required alpha > 128, so the ring was dropped and only
  the arrow remained.

After lowering the ink alpha gate to **48** and replaying the same icons against the
rendered templates:

| Family | Count | IoU |
|---|---|---|
| `maneuver_roundabout_enter_and_exit_ccw_normal_right` | **213** | **0.95** |
| `maneuver_straight` | 169 | unchanged |
| `maneuver_turn_normal_right` | 119 | unchanged |
| `maneuver_turn_normal_left` | 98 | unchanged |

`DirectionWords.fromIconName("maneuver_roundabout_enter_and_exit_ccw_normal_right")` now
yields `RIGHT_ROUNDABOUT` + right exit + `rbExit = RIGHT`; `HudCommands.direction` encodes
`01 08 04 04` (previously the street text parsed as STRAIGHT, `01 01 00 10`).

Covered by:
- `IconMatcherTest.semi-transparent roundabout ring is included in ink mask`
- `NavParserTest.roundaboutExitIconMakesStreetInstructionRoundabout`

## 1.4.1 / 1.4.2 idle and speed behaviour — log evidence

- **Idle:** a field log showed the last navigation update with no removal reaching the app,
  after which the nav keep-alive re-sent the stale arrow/distance/time every 4 s (six
  frames over 22 s). The app now applies a **10 s stale-nav cutoff**, treats
  arrival/clear-only states as ended, and sends a **cleared-face refresh every 4 s** while
  connected, with no route and no MEOW/MRRR cycle. That keeps the HUD awake without stale
  maneuver data.
- **Steady speed:** the same log showed GPS speed frames while speed was changing
  (5→3→1→0 km/h) and then none; the HUD clears the field after ~7 s. The foreground service
  now re-sends the current speed every 4 s while Speed from GPS is on and the HUD is
  connected. With speed OFF, no speed frames are sent.
- These behaviours are covered by code review and the existing unit tests for parser /
  command encoding; there is no JVM test that opens a Bluetooth socket.

## Pending real-HUD checks

To be confirmed on the next drive with a reachable HUD (and in the next exported packet
log):

- [ ] Roundabout icons display as rings at roundabout exits (`01 08 04 04` / matching
      left-exit frames) and plain turns stay plain (`01 01 00 40` / `04`).
- [ ] With Cat mode OFF and no navigation, clear frames are sent every 4 s and the HUD does
      not fall back to “____”.
- [ ] With speed ON and no navigation, a steady speed stays visible beyond 7 s (4 s
      refresh) and disappears only when speed is turned off.
- [ ] Arrival / end-of-route clears the HUD; a missed notification removal clears it within
      the 10 s stale cutoff.
- [ ] Test arrow clears itself after ~5 s.
- [ ] Destination-approach flag renders correctly.
- [ ] Cat cycle OFF stops word output while the master switch stays ON.
- [ ] 10-minute no-HUD auto-shutdown and notification Stop behaviour.

## Previously verified on hardware

Earlier builds were exercised on Android 12 and Android 16 phones with a HUD+ and a plain
HUD. Roundabout wire semantics (`RIGHT_ROUNDABOUT` for CCW exits, repeated exit angle in
byte 2) and the straight-through roundabout case were proven on the plain HUD; cat audio
and the Meow test path were proven on-device. See the local field notes for the full
history; they are intentionally not published because they contain route and device data.
