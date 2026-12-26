# Verification

Status for **HUD Link 1.4.5**. Field exports and device identifiers are private and are not
in this repository; the numbers below are copied from the local verification runs.

## Build and automated checks

| Check | Result |
|---|---|
| `testDebugUnitTest` | **115 / 115** passing (JVM) |
| `lintDebug` | **0 errors**, 33 warnings, 1 hint (KTX suggestions, dependency-update notices, debug-only fields) |
| `assembleDebug` | debug APK builds |
| `assembleRelease` | signed release APK, 1,432,962 bytes, v2-signed, 16 KB-aligned |
| Permissions | release has no `ACCESS_MOCK_LOCATION`; no `INTERNET` permission |
| Localization | 168 string keys each in `values`, `values-pl`, `values-de` |
| Manifest/package | `com.meow.garminhudlink`, version 1.4.5 (versionCode 18), minSdk 24, targetSdk 37 |
| Build environment | Windows 11, JDK 25 (Gradle daemon toolchain), Android SDK platform 37.0 |
| GitHub Actions | Android CI green on `92172cd`, `b72daa7` and the 1.4.2 release; Release APK workflow green on tags (see Releases) |

The 1.4.2/1.4.3 release APKs were installed and launched on an Android 12 phone; Home and
the status notification rendered normally and the app was force-stopped after each desk
check. During the 1.4.4 and 1.4.5 checks **no phone was connected over adb**; the HUD was
also unreachable at the desk. The HUD-side items below remain pending and are not claimed as
hardware-verified.

## 1.4.5 roundabout-exit side + destination flag — field evidence

The 2026-12-26 export showed two classes of wrong last directions:

- **Generic roundabout exit glyphs.** `maneuver_roundabout_exit_ccw` has no side token and
  all captured copies are byte-identical (MD5 `DAAC45F4…`). `fromIconName` defaulted to
  LEFT. After a **straight-through** approach (`ccw_straight`), the HUD got `08 40 40`
  at `14:45:35` (roundabout-left) instead of `08 10 10` (roundabout-straight). After a
  **slight-left** approach it got `08 40 40` at `13:25:54` instead of `08 20 20`
  (EASY_LEFT). After a normal-left approach the default LEFT was already right.
  **Fix:** the exit-only glyph inherits the preceding roundabout state's angle
  (`NavParser`); normal-left stays LEFT and straight/slight/right inherit their own angle.
  Unit coverage: `genericRoundaboutExitInheritsStraightApproach` and
  `genericRoundaboutExitInheritsSlightLeftApproach`.
- **Destination approach side.** `maneuver_destination_left` appeared 23 times on the
  2026-12-20 session and was hardcoded to `RIGHT + RIGHT_FLAG` (`01 40 04 00` at
  `18:46:59`) although the glyph and approach were left. **Fix:** `arrive_left` /
  `destination_left` now use LEFT (`01 40 40 00`); `_right` stays RIGHT; straight/plain
  destination glyphs keep the field-tested RIGHT default. Covered by the extended
  `arriveIconFamilyShowsDestinationFlag`.

The trailing `maneuver_merge` at `14:46:21` remains a straight arrow: Maps'
`maneuver_merge`, `maneuver_merge_left` and `maneuver_merge_right` templates are
byte-identical (MD5 `17D0D0A5…`), so no side can be read from the icon.

## 1.4.4 roundabout cw/ccw fix — field evidence

The 2026-12-22 field export showed left exits rendered clockwise (“English way”). The
captured normal-left roundabout icon (`icon_1797947256707_1.png`) scored:

| Match | Binary IoU | Soft cosine |
|---|---|---|
| `maneuver_roundabout_enter_and_exit_cw_normal_left` | **0.918** | 0.93 |
| `maneuver_roundabout_enter_and_exit_ccw_normal_left` | 0.911 | **0.99** |

The binary mask cannot see the gray/semi-transparent arc that carries circulation, so it
picked cw by 0.007 and the HUD received `01 04 40 40` (clockwise) at 14:47:36 instead of
`01 08 40 40`. Slight-left exits already matched ccw (`01 08 20 20`) because their binary
margin was larger (0.938 vs 0.865); right exits also matched ccw (`01 08 08 08`). Sharp-left
uses the same cw/ccw siblings and the same soft ranking, so it is covered by the fix rather
than by a separate rule.

`IconMatcher` now stores soft ink weights (alpha for transparent captures, darkness for
rendered templates), and re-ranks roundabout candidates by soft cosine when the binary
winner is a roundabout. Replaying the real icon through the Kotlin matcher selects
`maneuver_roundabout_enter_and_exit_ccw_normal_left`; a genuinely clockwise capture still
selects cw. Covered by:

- `IconMatcherTest.soft weights pick correct roundabout circulation over binary winner`
- `IconMatcherTest.semi-transparent roundabout ring is included in ink mask` (also asserts
  ring ~0.5 / arrow ~1.0 soft weights)

## 1.4.3 quiet Maps fix — field evidence

The 2026-12-20 field export (a driving session with slow Maps updates) showed **41 gaps
over 10 s** between navigation posts and **16 stale-cutoff clears**. The keep-alive treated
10 s of silence as end-of-route, cleared the HUD and (Cat mode ON) started the cat cycle:

| Gap | Last nav update | Next nav update | Clear / cat started |
|---|---|---|---|
| 24 s (red light) | 09:40:18 | 09:40:42 | clear 09:40:28, cat 09:40:31 |
| 51 s (steady road speed) | 09:55:11 | 09:56:02 | clear 09:55:24, cat 09:55:27 |
| 77.7 s (longest gap) | 09:42:58 | 09:44:16 | stale cutoff |

Decoding was not slow: the notification simply stopped being re-posted. 1.4.3 checks
`NotificationListenerService.activeNotifications` after 10 s of quiet; while the Maps
navigation notification is still posted, the last state is held and the HUD keeps
refreshing. A real removal still clears immediately; a notification that has disappeared
(or a listener that is no longer bound) clears after the check. Covered by
`NavNotificationFilterTest.trackedNotificationMatchesOnlyItsTrackedKey` and
`untrackedNotificationMatchesAnyNavPackageInNavGroup`.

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
  frames over 22 s). 1.4.0–1.4.2 applied a **10 s stale-nav cutoff**, treated
  arrival/clear-only states as ended, and sent a **cleared-face refresh every 4 s** while
  connected, with no route and no MEOW/MRRR cycle. That keeps the HUD awake without stale
  maneuver data.
  *(1.4.3: the 10 s cutoff now triggers a notification-liveness check instead of clearing;
  see the quiet-Maps section above.)*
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
- [ ] Left roundabout exits (normal and sharp) render counter-clockwise
      (`01 08 40 40` / `01 08 80 80`), not clockwise (`01 04 ...`).
- [ ] Side-agnostic roundabout exits inherit the approach: straight exit shows
      `01 08 10 10`, slight-left exit shows `01 08 20 20`, normal-left stays `01 08 40 40`.
- [ ] Left destination approach renders the left arrival flag (`01 40 40 00`), right
      approach `01 40 04 00`.
- [ ] With Cat mode OFF and no navigation, clear frames are sent every 4 s and the HUD does
      not fall back to “____”.
- [ ] With speed ON and no navigation, a steady speed stays visible beyond 7 s (4 s
      refresh) and disappears only when speed is turned off.
- [ ] Quiet Maps periods (red light / steady motorway speed) keep the last maneuver on the
      HUD and do not start the cat cycle while the navigation notification is still posted.
- [ ] Arrival / end-of-route clears the HUD; a missed notification removal clears it once
      the notification is gone (10 s liveness check).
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
