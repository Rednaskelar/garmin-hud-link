# HUD Link

**GarminHudLink** — mirror Google Maps turn-by-turn navigation onto a **Garmin HUD / HUD+**
windshield display over Bluetooth SPP. The app listens for the Maps navigation notification,
turns it into an arrow + distance + time, and drives the HUD. Optional extras: GPS speed,
ETA clock, a 4 s idle keep-awake and a cat-themed MEOW/MRRR screen saver.

[![Android CI](https://github.com/Rednaskelar/garmin-hud-link/actions/workflows/android.yml/badge.svg)](https://github.com/Rednaskelar/garmin-hud-link/actions/workflows/android.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/Rednaskelar/garmin-hud-link?sort=semver)](https://github.com/Rednaskelar/garmin-hud-link/releases/latest)
![Platform](https://img.shields.io/badge/platform-Android%207%2B-3ddc84)

<img src="docs/icon-vfd-cat.png" alt="HUD Link cat-head arrow icon" width="120" align="right">

> **Unofficial project.** Not affiliated with, endorsed by, or supported by Garmin or
> Google. “Garmin”, “Garmin HUD”, “HUD+”, “Google Maps” and “Maps GO” are trademarks of
> their respective owners.

**Current release: 1.4.5** — see [CHANGELOG.md](CHANGELOG.md) and
[VERIFICATION.md](VERIFICATION.md).

## What it does

- **Live navigation mirroring** — turns, slight/sharp, keep/merge/fork, ramps, roundabouts,
  U-turns and arrival markers; distance to the next maneuver; remaining time or an ETA
  clock.
- **Bluetooth HUD link** — scan/pair in system Bluetooth settings, connect, auto-reconnect,
  boot grace, manual disconnect and a 4 s keep-alive while a route is live.
- **Android 16 / Maps 26.x support** — merged title parsing, progress-bar distance
  fallback and ETA-only subText handling.
- **GPS speed** — Doppler speed from `LocationManager` through an optional foreground
  service. It is re-sent every 4 s while steady so the HUD's ~7 s timeout cannot blank it.
- **Idle keep-awake** — with Cat mode OFF (or the MEOW/MRRR cycle OFF) and no route live,
  the app sends a cleared face every 4 s so the HUD does not fall into its “____” idle
  screen. No stale maneuver is re-sent. A live route is held through quiet Maps periods
  (red lights, steady motorway speed) while the navigation notification is still posted;
  it ends when the notification is removed or no longer present (with a 10 s grace check
  for a missed removal).
- **Cat mode (master switch)** — OFF = plain HUD: no MEOW/MRRR, no greeting, no 9:99 clock
  and no connect meow. ON enables the Cat corner switches: MEOW/MRRR cycle (pauses during
  navigation, resumes after), optional fake 9:99 clock, nav-start greeting, connect meow,
  no-M font variant and the Meow test.
- **In-app language** — System default / English / Polski / Deutsch for the normal UI,
  Home/Setup/wizard connection state and the status notification. Raw retry logs, debug
  cards and the export-success line stay English.
- **Localized voice tables** — EN / PL / DE maneuver wording; Maps unit detection
  (m/km/mi/ft).
- **Offline-only** — no `INTERNET` permission, no analytics, no network SDK. Normal
  operation writes only to the paired HUD over Bluetooth.
- **Diagnostics** — on-device packet log, navigation dump counter, Export diagnostics zip,
  Clear log/dumps; capped and rotated. Logs stay local and contain real route data.
- **Debug-only toolkit** — wire-profile matrix, raw hex sender, notification dumps,
  mock-GPS drive, template renderer and cat-sound diagnostics behind About → Development
  mode in debug builds.

<p align="center">
  <img src="docs/screenshots/home.png" width="300" alt="HUD Link Home screen in English (HUD offline at the desk)">
  <img src="docs/screenshots/cat-corner.png" width="300" alt="Cat corner switches in English">
</p>

<p align="center"><em>Home (shown with the HUD offline at the desk) and Cat corner — English UI.</em></p>

## Requirements

- **Phone:** Android 7.0+ (`minSdk 24`); tested on Android 12 and 16. Google Maps or Maps GO
  must be installed.
- **HUD:** a Garmin HUD or HUD+ paired in system Bluetooth settings. Both are supported.
- **Build:** JDK **25** (the Gradle daemon toolchain pinned in
  `gradle/gradle-daemon-jvm.properties`; the wrapper can also auto-provision it via
  foojay), Android SDK platform **37** (`platforms;android-37.0`) and build-tools
  **36.0.0**. Gradle **9.6.0** and AGP **9.5.3** are pinned by the wrapper and version
  catalog.

## Install

Download the latest signed APK from the
[GitHub Releases page](https://github.com/Rednaskelar/garmin-hud-link/releases/latest)
(currently **v1.4.5**). Install it, then grant Notification access and Bluetooth/Nearby
devices permission in the setup wizard. Android 13+ also needs notifications for the
foreground status/Stop notification; precise location is optional and only used for GPS
speed. Debug builds include extra developer tools and a mock-location permission that is
absent from release builds.

> Only install APKs from a source you trust. The release keystore is **not** in this
> repository; build your own signed APK from source if you prefer.

## Build

```powershell
# JVM unit tests + Android lint
.\gradlew.bat --no-daemon testDebugUnitTest lintDebug --console=plain

# Debug APK (includes Development mode tools)
.\gradlew.bat assembleDebug

# Release APK
.\gradlew.bat assembleRelease
```

Outputs:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk` when signing is configured, otherwise
  `app-release-unsigned.apk`.

On Linux/macOS use `./gradlew` instead of `.\gradlew.bat`. A clean clone needs only the
Android SDK and a JDK; no Google Maps APK, field logs or other local data are required.
Maps templates are rendered at runtime from the **user's** installed Maps package into
app-private storage; no Maps artwork is bundled or redistributed.

### Release signing

The repository contains **no keystore and no passwords**. Release signing is configured
locally or through CI secrets:

1. Create a keystore outside version control, for example:

   ```powershell
   keytool -genkeypair -v -keystore hudlink-release.jks -alias hudlink `
     -keyalg RSA -keysize 2048 -validity 10000
   ```

2. Copy `keystore.properties.example` to `keystore.properties` (git-ignored) and fill in
   `storeFile`, `storePassword`, `keyAlias` and `keyPassword`.

Environment variables override the file and are what CI uses:
`HUDLINK_KEYSTORE`, `HUDLINK_STORE_PASSWORD`, `HUDLINK_KEY_ALIAS`,
`HUDLINK_KEY_PASSWORD`. Without any of these, `assembleRelease` builds an unsigned APK.

For signed GitHub releases, add repository secrets `ANDROID_KEYSTORE_BASE64` (base64 of
the `.jks`), `HUDLINK_STORE_PASSWORD`, `HUDLINK_KEY_PASSWORD` and optionally
`HUDLINK_KEY_ALIAS`; pushing a tag `v*` runs the release workflow and attaches the APK to
a GitHub Release. The maintainer first-push and secret-setup checklist is in
[PUBLISHING.md](PUBLISHING.md).

## Using the app

On a fresh install the **setup wizard** runs once:

1. **Welcome / privacy** — what the app does; no network permission, local diagnostics.
2. **Permissions** — Notification access and Bluetooth/Nearby devices; notifications on
   Android 13+; optional precise location for GPS speed; guidance if Maps content is
   redacted on the lock screen.
3. **Pair & connect** — pair the HUD in system Bluetooth settings, pick it here and
   connect (or continue without a HUD).
4. **Ready** — summary, optional **Send test arrow**, then **Go to Home**.

**Home** shows connection, navigation and speed status; Connect HUD / Stop; the Live nav
card (Cat corner, GPS speed, ETA clock); Diagnostics (release); and About. **Setup** holds
permissions, Bluetooth, the language picker and the test arrow. Existing installs with a
saved HUD skip the wizard; **Run setup wizard** replays it from About or Setup.

**Stop** on Home disconnects and leaves the app open. The app auto-connects to the last HUD
on launch and auto-shuts down after 10 minutes without a HUD. The notification's **Stop**
action exits the app.

**Cat corner** — tap Cat mode. OFF means no cat output. ON enables the MEOW/MRRR cycle
(own switch; disabled while Cat mode is off), the optional 9:99 clock (only with the
cycle), greeting, connect meow, no-M font variant and Meow test. Sub-switch values are
kept while Cat mode is off. The About card includes the short cat-sound credit and links
to the original source.

**Diagnostics** (release and debug) shows the packet log, navigation-dump count, Export
diagnostics zip, Clear log and Clear dumps. Debug builds add the recon toolkit behind
About → Development mode. Mock-location permission exists only in debug.

## How it works

1. A `NotificationListenerService` filters for the Maps navigation notification group and
   captures title, text, subText, extras and the large icon bitmap. Other Maps
   notifications and removals are ignored unless they match the tracked navigation key.
2. `NavParser` merges the notification fields into a live state (arrow, distance, time,
   ETA/destination) using EN/PL/DE wording tables and Maps' icon resource name when
   present. `IconMatcher` compares the large icon with templates rendered at runtime from
   the installed Maps package for devices that expose no resource name.
3. `HudLink` encodes frames with the Garminuino wire format and writes them to the HUD's
   Bluetooth SPP socket, with keep-alives, greeting/cat scheduling and reconnect handling.
4. `SpeedSource` reads GPS Doppler speed when the user enables it; `HudService` runs the
   foreground notification/Stop action.

No screen capture, accessibility scraping or network access is used.

## Privacy & data

- **No network permission.** No analytics, crash reporting or network SDKs. Normal
  operation writes only to the paired HUD over Bluetooth.
- **Diagnostics are real route data.** Maps notification content (title, text, subText,
  extras) and icon PNGs are stored in app-private storage in both build types:
  `filesDir/nav-dumps/dumps.jsonl`, icon PNGs and `filesDir/hud-packets.log`. The export
  zip in Downloads contains the same data. Treat exports as personal data; do not paste
  raw logs into public issues.
- Android Auto Backup is disabled; Android 12+ device-to-device transfer is excluded.
  Logs are capped/rotated; Clear log/dumps deletes them.
- **No field logs, Maps APKs, raw cat pack or signing keys are in this repository.** They
  are git-ignored. `tools/` only contains generic helpers that operate on an export you
  supply locally.

## Known limitations

- **Android 7–9** is guarded in code but not field-tested; the tested baseline is
  Android 12/16. Automated coverage is JVM-only; there is no instrumentation/UI suite yet.
- **HUD display** can show arrows + numbers, not street names. Lane guidance, speed-camera
  warnings and speed limits are not available from the notification.
- **Maps changes break parsers.** Notification layout/wording changes may need table
  updates. Android 16 / Maps 26.x often sends only an ETA (`Dotrzesz o 12:43`), not
  remaining minutes; enable **Time field shows ETA clock** to show the arrival clock.
- **Maps GO** is accepted, but template extraction from its APK is best-effort; main Maps
  is the tested path.
- **Roundabouts** use Maps' own roundabout icon (`maneuver_roundabout_*`). 1.4.2 fixed the
  matcher dropping the semi-transparent ring (alpha 127); 1.4.4 keeps the ring's **soft
  intensity** so clockwise and counter-clockwise siblings are separated (left exits had
  matched the cw glyph by 0.007 binary IoU and rendered the “English way”); 1.4.5 makes
  side-agnostic roundabout-exit glyphs inherit the approach direction (straight/slight-left
  exits no longer render as full left). If Maps ever sends only a plain turn arrow, the HUD
  shows a plain turn arrow. There is no street-name heuristic.
- **Merge glyphs** (`maneuver_merge`) are Y-shaped and Maps' merge/left/right templates are
  byte-identical, so the HUD shows a straight arrow rather than guessing a side.
- **Cat audio** is CC0, not MIT — see [NOTICE.md](NOTICE.md) and
  [docs/CAT_SOUNDS.md](docs/CAT_SOUNDS.md). The app ships the converted MP3s in
  `app/src/main/assets/cat-sounds/`; the raw `KittyCatMeowMeow` WAV/Unity pack stays
  local and is not redistributed.
- **Mock GPS** support is debug-only and best-effort on OEMs that require selecting the
  mock-location app in Developer options.
- **Hardware checks** — the roundabout, idle, speed and quiet-Maps fixes were validated by
  unit tests and field-log analysis; real-HUD verification is tracked in
  [VERIFICATION.md](VERIFICATION.md). The HUD checks in that file are pending as of
  release 1.4.5.

## Testing & verification

```powershell
.\gradlew.bat --no-daemon testDebugUnitTest --console=plain
.\gradlew.bat --no-daemon lintDebug --console=plain
.\gradlew.bat --no-daemon assembleDebug assembleRelease --console=plain
```

- **115 JVM tests** cover HUD framing/commands (golden bytes), `NavParser`, wording tables,
  icon matching (including soft cw/ccw separation), the notification filter/liveness rules
  and retention caps.
- **0 lint errors** (33 warnings, 1 hint at the time of writing; mostly KTX suggestions,
  dependency update notices and debug-only fields).
- The offline icon replays (roundabout alpha and cw/ccw), the 1.4.3 quiet-Maps field
  evidence and the pending real-HUD checks are summarized in
  [VERIFICATION.md](VERIFICATION.md). Field exports are private and not committed.

## Repository layout

| Path | Purpose |
|---|---|
| `app/` | Android app (Kotlin, Compose, foreground service, nav parser, HUD link) |
| `gradle/`, `gradlew*` | Gradle wrapper and version catalog |
| `tools/` | Generic offline helpers for diagnostics exports and icon-mask research |
| `docs/` | Branding/screenshots and public notes |
| `.github/` | CI (tests, lint, debug APK) and release workflow |
| `LICENSE`, `NOTICE.md` | MIT license and third-party notices |
| `CHANGELOG.md`, `VERIFICATION.md` | Release notes and verification status |

Ignored locally: `logs/`, `maps/`, `artifacts/`, `KittyCatMeowMeow/`, `keystore.properties`,
`*.jks`, `local.properties`, build outputs and internal field notes.

## Contributing

Bug reports, parser tables for new Maps wording and fixes are welcome — see
[CONTRIBUTING.md](CONTRIBUTING.md). For security or privacy issues, follow
[SECURITY.md](SECURITY.md). Please do not attach raw diagnostics exports, Maps APKs or
keystores to issues or pull requests.

## Credits & license

- Protocol/parser inspiration: [skyforcetw/Garminuino](https://github.com/skyforcetw/Garminuino)
  (MIT © 2019 skyforce Shen) and
  [gabonator's Garmin HUD gist](https://gist.github.com/gabonator/7150910/). The Garminuino
  MIT notice is reproduced in [NOTICE.md](NOTICE.md).
- Cat sounds: original **AnnoyedCatMeowsGruntsVowels.wav by sweet_niche** on Freesound,
  **CC0 1.0** — <https://freesound.org/people/sweet_niche/sounds/541264/> — found through
  **OrendCross's `KittyCatMeowMeow`** pack and the Pixabay page published by
  **freesound_community** — <https://pixabay.com/sound-effects/nature-annoyedcatmeowsgruntsvowels-63845/>.
  The cat clips are **not** covered by the project's MIT license. See [NOTICE.md](NOTICE.md).
- Google Maps icons/templates are rendered at runtime from the user's own installed app
  for on-device interoperability only; no Maps artwork is bundled or redistributed.
- HUD Link source is licensed under the **MIT License** — see [LICENSE](LICENSE). Garmin,
  Garmin HUD, HUD+, Google Maps and Maps GO are trademarks of their respective owners.
  This is an unofficial interoperability project.
