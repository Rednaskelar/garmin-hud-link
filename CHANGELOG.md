# Changelog

All notable changes to HUD Link. Field exports, device identifiers and route details are
kept private; entries below describe the behaviour changes only.

## 1.4.5 — 2026-12-26

- **Roundabout exits without a side token now inherit the approach direction.** Maps'
  `maneuver_roundabout_exit_ccw` / `_cw` glyphs carry no left/right/straight token, and all
  captured copies are byte-identical; `fromIconName` defaulted them to LEFT. The 2026-12-26
  export shows the result: after a **straight-through** roundabout approach
  (`ccw_straight`, 14:45:35) the exit frame was `08 40 40` (roundabout-left) instead of
  `08 10 10` (roundabout-straight); after a **slight-left** approach (13:25:54) it was
  `08 40 40` instead of `08 20 20` (EASY_LEFT). The parser now keeps the previous
  roundabout angle for these generic exit records; normal-left exits stay LEFT, and
  straight/slight/right approaches inherit their own angle. (`maneuver_roundabout_exit_right`
  and other side-bearing exit names are unchanged.)
- **Destination approach flag side follows the glyph.** `arrive_left` / `maneuver_destination_left`
  were hardcoded to `RIGHT + RIGHT_FLAG`; the 2026-12-20 export showed a left-side
  destination approach as `01 40 04 00` (right flag). The side now comes from the glyph:
  left → LEFT (`01 40 40 00`), right → RIGHT, straight/side-agnostic keeps the field-tested
  RIGHT default.
- **Generic merge stays straight.** `maneuver_merge` is a Y-shaped glyph; Maps'
  `maneuver_merge`, `_left` and `_right` templates are byte-identical (MD5 `17D0…1D7B`),
  so no side exists to read. The HUD keeps the conservative straight arrow; this was not
  changed.
- Tests: +2 roundabout-exit inheritance tests and destination-side assertions → **115 tests**.
- Version 1.4.5 (versionCode 18).

## 1.4.4 — 2026-12-22

- **Fixed left roundabout exits showing clockwise (“English way”) instead of
  counter-clockwise.** The 2026-12-22 field export shows the normal-left exit matched
  `maneuver_roundabout_enter_and_exit_cw_normal_left` by **0.918 vs 0.911** binary IoU,
  producing `01 04 40 40` (`LEFT_ROUNDABOUT`, clockwise) instead of `01 08 40 40`
  (`RIGHT_ROUNDABOUT`, CCW). Slight-left and right exits already matched ccw
  (`01 08 20 20` / `01 08 08 08`) because their margins were larger.
- **Cause:** cw/ccw sibling glyphs are ~94% identical as binary masks; the circulation is
  encoded in the **gray/semi-transparent arc**. `IconMatcher` binarised the icon and lost
  that distinction. On the same capture, soft (intensity) cosine scores were **ccw 0.99 vs
  cw 0.93**.
- **Fix:** `maskOf` now keeps soft ink weights (alpha for transparent captures; darkness
  for rendered templates), `TemplateBank` stores them, and when the binary winner is a
  roundabout the roundabout family is re-ranked by soft cosine. The returned score and
  threshold remain binary IoU. No right-hand-traffic assumption is hardcoded: a genuinely
  clockwise capture still wins cw; both cw and ccw left/sharp/slight siblings are
  distinguished. Replayed the real captured icon through the Kotlin matcher: it now picks
  `maneuver_roundabout_enter_and_exit_ccw_normal_left`; sharp-left uses the same soft
  ranking.
- Tests: soft-weight assertions on the semi-transparent ring + synthetic cw/ccw rerank
  (captured ccw, real cw, and no-weight fallback) → **113 tests**.
- Version 1.4.4 (versionCode 17).

## 1.4.3 — 2026-12-20

- **Fixed navigation being dropped when Maps is quiet — red lights and steady motorway
  speed.** 1.4.0–1.4.2 treated **10 s without a navigation update** as end-of-route: the
  keep-alive cleared the HUD and (with Cat mode on) started the MEOW/MRRR cycle. The
  2026-12-20 field export shows why that was wrong: **41 gaps over 10 s** between Maps
  posts, with **16 stale-cutoff clears**; Maps simply does not re-post while stationary or
  at a steady speed. Examples: last update `09:40:18`, next `09:40:42` (24 s gap) — clear
  at `09:40:28`; last update `09:55:11`, next `09:56:02` (51 s gap) — clear at `09:55:24`;
  gaps up to 77.7 s. Decoding was not slow; the notification was quiet.
- **Fix:** after 10 s of quiet, the keep-alive now asks the notification listener whether
  the Maps navigation notification is **still active**. If it is, the last valid state is
  held and the HUD keeps refreshing (no clear, no cat). The route ends only when the
  notification is actually gone/unbound, or on a real removal/arrival — the original
  2026-12-17 stale-keep-alive case stays fixed. New pure
  `NavNotificationFilter.isTrackedNavNotification` + listener liveness check; 2 new tests
  → **112 tests**.
- **Unchanged:** 4 s cleared-face idle refresh when no route is live, 4 s steady-speed
  refresh, 10 s before checking notification liveness (not a route timeout anymore).
- Version 1.4.3 (versionCode 16).

## 1.4.2 — 2026-12-17

- **Roundabout icons now match: the semi-transparent ring was being dropped.** Several
  roundabout exits in the field export arrived as proper Maps roundabout icons (ring +
  exit arrow), but the ring is drawn at **alpha 127** while the arrow is alpha 255.
  `IconMatcher.maskOf` required alpha `> 128` for ink, so it discarded the whole ring and
  matched only the arrow: best candidate was `maneuver_on_ramp_normal_right` at IoU
  **0.56** (below the 0.70 threshold) → no icon hit → the street text won as STRAIGHT.
  Lowering the ink alpha gate to **48** keeps the ring: in an offline replay of the day's
  **599 unique icons**, **213** roundabout icons now match
  `maneuver_roundabout_enter_and_exit_ccw_normal_right` at IoU **0.95**, while the rest are
  unchanged (169 straight, 119 right, 98 left). The parser maps that to `RIGHT_ROUNDABOUT`
  + right exit, so the HUD receives `01 08 04 04` instead of `01 01 00 10`.
- **Removed the 1.4.0/1.4.1 `w kierunku` roundabout heuristic.** It was built on the wrong
  diagnosis and misclassified ordinary turns as roundabouts. Roundabouts now come from
  Maps' own roundabout icon; if Maps ever posts only a plain turn icon, it stays a plain
  turn.
- **Kept from 1.4.1:** the 4 s cleared-face idle refresh (no nav / no MEOW-MRRR cycle), the
  4 s steady-speed refresh and the 10 s stale-nav cutoff. No stale nav is re-sent.
- Tests: new synthetic **semi-transparent roundabout ring** mask test and a parser test for
  a roundabout icon on a street instruction; the 4 obsolete heuristic tests were removed →
  **110 tests**. Version 1.4.2 (versionCode 15).

## 1.4.1 — 2026-12-17

- **Idle HUD keep-awake (correction to 1.4.0).** With Cat mode OFF and no navigation there
  must still be a 4 s injection, otherwise the HUD drops to its “____” idle screen. 1.4.0
  removed the stale nav keep-alive; 1.4.1 adds a deliberate **cleared-face refresh every
  4 s** when the HUD is connected, no route is live and no MEOW/MRRR cycle is running
  (Cat mode OFF, or Cat mode ON with the MEOW/MRRR switch OFF). It sends direction-OFF +
  clear-distance + clear-time (no stale maneuver, no cat text), is skipped while
  nav/cat/greeting/test-probe/font-sweep owns the display, and runs alongside the speed
  refresh when Speed from GPS is on. Result: a blank HUD instead of “____”, with no stale
  nav content.
- **Roundabout wording inference (superseded in 1.4.2).** An attempt to infer roundabout
  exits from `w kierunku: X` wording was added; it turned out to misclassify ordinary
  turns and was replaced by the alpha-threshold icon fix in 1.4.2.
- Version 1.4.1 (versionCode 14).

## 1.4.0 — 2026-12-17

Field fixes from a drive-day diagnostics export:

- **Roundabout wording inference (superseded in 1.4.2).** A first attempt treated a
  `w kierunku: X` name change followed by a turn/ramp onto the same street as a roundabout
  exit. The real cause was the icon mask dropping the semi-transparent ring; the heuristic
  was removed in 1.4.2.
- **4 s keep-alive after navigation ends.** The last nav update arrived without a removal
  reaching the app, and the keep-alive then re-sent the stale arrow/distance/time every
  4 s. Added a **10 s stale-nav cutoff** (no nav updates for 10 s → clear HUD, stop
  keep-alive, resume the cat screen only if Cat mode is on) and treat arrival/clear-only
  states as ended so a blank direction frame is not re-sent every 4 s.
- **Steady GPS speed no longer disappears after ~7 s.** `SpeedSource` only pushes when the
  speed changes by ≥1 km/h, so a constant speed let the HUD's ~7 s timeout blank the speed
  field. The status service now re-sends the current speed every 4 s while Speed from GPS
  is on and the HUD is connected.
- Version 1.4.0 (versionCode 13).

## 1.3.6 — 2026-12-16

- **No more raw retry text on Home/Setup/onboarding.** HudLink's verbose English strings
  (“HUD not reachable — retry 3/28 (every 20 s)…”, “link lost — retry…”, “still no HUD
  after 28 tries…”) are mapped to stable, short phases: **Connecting… / HUD not reachable /
  Bluetooth is off / Bluetooth permission missing / Not connected**, localized EN/PL/DE.
  The Home hint is a fixed localized line (“Check that the HUD is on and in range, and
  Bluetooth is on.”) shown only for the unreachable phase — no counters, no cadence, no
  reflow every 20 s. Raw retry details remain in logs/debug output only.
- **Status notification localized + de-noised:** title, status, navigation summary, speed
  and the **Stop** action are localized EN/PL/DE; retry counters no longer trigger a
  notification re-post every tick; it follows the in-app language immediately (language
  change re-posts it). Navigation summary now reads “Nawigacja · 350 m · 5 min do końca”
  / “Navigation · 350 m · noch 5 Min.” instead of English fragments.
- Version 1.3.6 (versionCode 12).

## 1.3.5 — 2026-12-16

- Cat corner: all cat sub-switches now grey out while **Cat mode** is OFF — MEOW/MRRR,
  9:99, No-M font, **cat sounds when connected** and **work message**. Their values are
  kept and come back when Cat mode is turned on again. (Meow test remains an explicit
  audio test.)
- Version 1.3.5 (versionCode 11).

## 1.3.4 — 2026-12-16

- Cat corner: removed the misleading parenthetical from the **Cat mode** master switch
  label — it is now just “Cat mode 🐱” / “Tryb kotka 🐱” / “Katzenmodus 🐱”. The separate
  MEOW/MRRR cycle switch still says when it runs.
- Version 1.3.4 (versionCode 10).

## 1.3.3 — 2026-12-16

- **Cat corner: MEOW/MRRR now has its own switch.** Cat mode remains the master switch
  that enables all cat features; the new **MEOW/MRRR cycle when not navigating** switch
  controls the word cycle (and its optional 9:99 clock) separately. With Cat mode ON and
  the cycle switch OFF, the HUD stays plain while the greeting, no-M font and connect-meow
  switches still work; turning the cycle back on resumes MEOW/MRRR. The cycle switch is
  disabled while Cat mode is OFF, and its value persists.
- **In-app cat-sound credit is now a plain notice** — "Cat sounds by sweet_niche
  (Freesound)." — like the Garminuino/Garmin/Google notices, with no link buttons. The
  full source links and OrendCross/freesound_community provenance stay in README, NOTICE
  and README/NOTICE.
- Version 1.3.3 (versionCode 9).

## 1.3.2 — 2026-12-15

- **Corrected cat-sound attribution.** 1.3.1 credited OrendCross/Pixabay as the source;
  after user feedback and checking both pages, the original recording is
  **AnnoyedCatMeowsGruntsVowels.wav by sweet_niche on Freesound (CC0 1.0)** —
  <https://freesound.org/people/sweet_niche/sounds/541264/>. The app's clips came from
  **OrendCross's `KittyCatMeowMeow` pack**, found via the Pixabay page published by
  **freesound_community**:
  <https://pixabay.com/sound-effects/nature-annoyedcatmeowsgruntsvowels-63845/>.
  About now credits sweet_niche first and has two source buttons (Freesound original +
  KittyCatMeowMeow on Pixabay); README/NOTICE updated. The original is CC0 (no attribution
  required); the credit is a courtesy and the audio remains outside the project's MIT
  license.
- Version 1.3.2 (versionCode 8).

## 1.3.1 — 2026-12-15

- **Cat-sound credit:** the About card now credits **KittyCatMeowMeow by OrendCross**
  (Pixabay Content License, not MIT) and includes a **Cat sounds source (Pixabay)** button
  opening
  <https://pixabay.com/sound-effects/nature-annoyedcatmeowsgruntsvowels-63845/>.
  README and NOTICE now carry the full source URL and title; `the pack manifest`
  already had it. No behavior change.
- Version 1.3.1 (versionCode 7).

## 1.3 — 2026-12-15

Tester feedback + feature request:

- **Cat mode is now the real master switch (and persists).** OFF means no MEOW/MRRR, no
  greeting and no 9:99 on the HUD; the old separate "idle cat" cycle no longer keeps
  meowing while Cat mode is off. ON shows the cat screen when no route is live; it pauses
  during navigation and resumes when the route ends. The old idle-cat toggle is gone;
  existing installs migrate Cat mode from the old idle-cat preference.
- **9:99 is now opt-in.** The fake clock was always sent in Cat mode and the a tester
  flagged it; it is now a Cat-corner switch (`Fake 9:99 clock`), **off by default**, so
  Cat mode shows MEOW/MRRR only. Turning it off mid-cycle clears the time field; turning
  Cat mode on clears any leftover probe arrow/distance/time before the cat words start.
  Turn it on if you miss the joke.
- Greeting and connect-meow audio are gated by Cat mode too (their switches keep their
  values); Cat corner content is scrollable now.
- **In-app language picker:** System default / English / Polski / Deutsch, on Setup and
  the onboarding Welcome step. It persists, applies immediately and works on every
  supported API (base-context locale wrap, no AppCompat/LocaleManager dependency); App
  Bundle language splits are disabled so an AAB keeps all three languages. HUD-link/status
  and debug strings remain English.
- Version 1.3 (versionCode 6).

## 1.2.2 — 2026-12-15

Field fix after a destination approach drive (phone logs 17:30):

- **Destination flag on Maps 26.49.** The approach banner (`260 m`, text empty) now matches
  `arrive_left`/`arrive_right` (IoU 0.91), not a `maneuver_destination_*` name. `bestMatch`
  excludes arrival glyphs, so `iconResName` stayed null and the parser kept the previous
  arrow — a straight arrow counting down to the destination. `NavDumper` now recovers the
  `arrive*` family (alongside `destination*`), and `NavParser` turns it into the HUD's
  arrival flag (`RIGHT + RIGHT_FLAG`) with the distance still counting down. Also stops
  the template-health re-render loop that was triggered by the missing icon name.
- Added `DirectionWords.isDestinationIcon()` + parser tests for `arrive_left`,
  `arrive_right`, `ic_arrive_left`, `maneuver_destination_left` and `maneuver_depart`.
- Version 1.2.2 (versionCode 5).

## 1.2.1 — 2026-12-15

Quick field-fix release after first HUD connect:

- **Test arrow now clears itself.** The Setup/onboarding probe shows a right arrow + 300 m
  for ~5 s, then explicitly sends the arrow/distance/time clear frames (and resumes the
  idle cat). Previously it relied on the HUD's own timeout and could sit there
  indefinitely. A live route starting during the probe cancels the clear.
- **Circular cat face.** The VFD Cat icon's head was an oval; it is now a circle across the
  adaptive foreground, monochrome/status-bar icon and legacy launcher icons. The launcher
  mask still controls the outer icon shape (circle/squircle per launcher setting).
- Test-arrow strings in EN/PL/DE now say it clears after about 5 seconds.
- Version 1.2.1 (versionCode 4).

## 1.2 — 2026-12-15

Productization follow-up (see `README/NOTICE.md` for the approved branding, onboarding and
Home/Setup design).

### Changed

- **No bundled Google Maps artwork.** The 64 `assets/maneuvers/*.png` files were removed
  from the app. Maneuver templates are now rendered at runtime from the user's installed
  Google Maps (main Maps, then Maps GO best-effort) into app-private storage; when that is
  unavailable, parsing falls back to text-only. The `maps/` research folder is local-only.
- **Heavy dev/recon tools are debug-only.** Release builds hide the development-mode switch
  and the M0 matrix, raw sender, detailed dump card, template renderer and mock GPS.
  `ACCESS_MOCK_LOCATION` is declared only in the debug manifest.
- **Diagnostics stay in release.** Field logs are the main debugging tool, so both build
  types capture the packet log, nav dumps and captured icon PNGs with retention caps:
  packet log 2 MB + one rotation, dumps JSONL 8 MB + one rotation, at most 2000 icon PNGs /
  64 MB; Clear log/dumps deletes both current and rotated files. Release exposes them in
  the Home **Diagnostics** card (log list, dump count, export zip, clear).
- Device-to-device transfer is excluded in addition to Auto Backup (no prefs/diagnostics
  carried to another phone).
- **Localization (normal UI):** EN / PL / DE string resources, plus Android 13+ per-app
  language via `localeConfig`. Connection/status strings from the HUD link, the status
  notification and debug-only cards remain English; there is no in-app language picker.
- **VFD Cat branding (concept B):** new cat-head arrow launcher icon (adaptive +
  monochrome + legacy webp), monochrome status-bar icon, custom dark/light VFD palette,
  cream/void window + Android 12 splash themes.
- **First-run onboarding + Home/Setup split:** four-step wizard (welcome/privacy,
  permissions with inline actions, pair & connect, ready + test arrow), Home status header
  with Connect/Stop, Setup page with Permissions/Bluetooth/test arrow, and a replay action
  in About/Setup. Existing installs with a saved HUD skip the wizard. Auto-connect on launch
  still defaults on; Stop keeps the app open; the 10-minute no-HUD auto-shutdown and
  notification Stop behavior are unchanged for now.
- "Show all BT devices" is available in release (not dev-only), so unnamed/plain HUD units
  can be selected; plain **Garmin HUD** is supported alongside HUD+.
- Version bumped to **1.2** (versionCode 3).

### Added

- `README/NOTICE.md` with the "VFD Cat" branding concept, onboarding wizard, Start/Stop and
  service/notification model, dev-tool policy and rollout plan; visual concept at
  `docs/branding-concept.png`.
- Release **Diagnostics** card (packet log, dump count, Export diagnostics zip, Clear
  log/dumps); logs/dumps are accessible without a debug build.
- 62 onboarding/Home/Setup strings added in all three locales (152 keys total).
- Retention policy helper + 8 tests (`Retention.kt`, `RetentionTest.kt`); exporter includes
  rotated `.1` log/dump files.
- HUD/HUD+ neutral copy: the app and docs now say "Garmin HUD / HUD+" rather than HUD+ only
  (the default framing was verified on both).

### Not changed (user decisions)

- 12-hour AM/PM ETA and imperial-unit display were explicitly skipped.
- Start/Stop internals and the 10-minute auto-stop are unchanged for now; final dev-tool
  pruning and the "unify notification Stop with stop-mirroring" change are deferred.
- Signing key rotation / purge of `logs/`/`maps/` and Compose BOM 2026.12 remain open.

## 1.1 — 2026-12-15

Follow-up release. Field-tested behavior is preserved; most changes are correctness and
release-hygiene fixes.

### Fixed

- **Android 16 ETA-only notifications**: `"Dotrzesz o 12:43"` no longer sets the remaining
  time to 12 minutes; remaining time is left unset (or preserved) when the notification has
  no duration segment.
- **Navigation notification filtering**: only `navigation_status_notification_group`
  notifications are processed; unrelated Google Maps notifications can no longer clear or
  hijack the HUD. Removals only clear the active navigation notification.
- **Arrival**: `"Jesteś na miejscu:"` + street text now enters the arrival state and clears
  the distance instead of painting STRAIGHT + a stale 50 m.
- **Parser safety**: thousands/decimal distances (`1,234.5 km`, `1.234,5 km`) no longer
  throw; grouping spaces and NBSP are normalized; `parseTitle` no longer treats
  `"A1 40 km"` as a distance; parser exceptions are contained at the listener boundary.
- **Direction words**: off-ramp sharp/slight modifiers are preserved; English
  "Turn slightly left/right", German "Biegen Sie rechts/links ab", exit/ramp wording and
  roundabout straight are recognized; generic words no longer match inside street names
  (`Brighton Road`, `A180`, `Wendenstraße`); full redaction phrases replace bare
  `"hidden"`/`"ukryta"` matching.
- **Icon matching**: the identical `merge*` family no longer resolves to EASY_RIGHT;
  template health refresh is wired; real icon tests added.
- **Location**: both `ACCESS_FINE_LOCATION` and `ACCESS_COARSE_LOCATION` are declared and
  requested; approximate-only grants are explained and keep GPS speed off. Permission rows
  refresh when returning from system settings.
- **Foreground service**: Android 7–9 compatibility guards (API 26 channel, 2-arg
  `startForeground` below API 29); background start failures are caught; `START_STICKY`
  ghost restarts removed; tapping the status notification opens the app.
- **Runtime robustness**: manual disconnect no longer auto-reconnects from an in-flight
  write failure; stale greeting pushes and repeated null states are avoided; retry loops
  align with the 10-minute no-link watchdog; `BtHudSink` closes failed sockets; `BtScanner`
  unregisters discovery receivers; `SpeedSource` handles permission/provider errors;
  mock GPS uses the API 31+ provider builder and valid legacy constants; cancelled writes
  no longer look like link loss, and "Send to HUD" now gates every frame (cat/greeting/
  speed/clear), not only navigation pushes.
- **Data management**: Auto Backup disabled; "Clear" truncates the packet log; dumps can be
  cleared; export is guarded, uses a temporary zip and reports errors.
- **Accessibility/UX**: switch rows are label-clickable and merge semantics; fake status
  chips replaced with labels; IME padding; About/top-bar cleanup; version + unofficial
  disclaimer; "Send to HUD" persists; `speedOn` no longer stays on after a denied grant.

### Changed

- Dependency upgrades: core-ktx 1.19.1, lifecycle 2.11.1 (+ lifecycle-runtime-compose),
  activity-compose 1.13.0, coroutines 1.11.0, Kotlin 2.5.0, test-ext 1.3.0, espresso 3.7.0.
  Compose BOM remains 2026.02.01 pending compileSdk 37.1 and the `menuAnchor` migration.
- Added README, LICENSE, NOTICE, CHANGELOG, `.gitignore` hardening and CI workflow; internal
  planning notes are kept local.
- Version bumped to 1.1 (versionCode 2).

### Not done in this pass

- Signing key rotation and purging `logs/`/`maps/` from the working tree (deliberately left
  to the user before any git/publish step).
- Compose BOM 2026.12.00 upgrade (needs Android SDK platform 37.1+).
- Full UI localization, custom launcher/branding, removal of dev tools from release builds,
  and public-distribution legal sign-off (Google artwork / cat audio).
