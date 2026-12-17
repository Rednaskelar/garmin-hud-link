# Contributing to HUD Link

Thanks for helping! HUD Link is an unofficial interoperability project: it mirrors Google
Maps navigation notifications to a Garmin HUD / HUD+ over Bluetooth. Bug reports with
sanitized diagnostics, parser updates for new Maps wording and small focused pull requests
are all welcome.

## Ground rules

- **Do not attach personal data.** Diagnostics exports, packet logs, `nav-dumps.jsonl`,
  icon screenshots and raw Maps notifications contain real routes, destinations and device
  details. Redact or trim them before posting; never commit `logs/`, `maps/` or an export
  zip.
- **Do not contribute Google Maps assets.** No APKs, extracted resources, templates or
  icon artwork from Google Maps. The app renders templates at runtime from the user's own
  installed Maps package for on-device interoperability; that is deliberate (see
  [NOTICE.md](NOTICE.md)).
- **Do not contribute keystores or passwords.** `*.jks`, `keystore.properties` and
  `local.properties` are git-ignored. Use your own key.
- **Cat audio** is CC0 from the credited source; do not replace it with clips of unknown
  provenance. See [NOTICE.md](NOTICE.md).

## Development setup

Requirements: JDK 25 (the pinned Gradle daemon toolchain; the wrapper auto-provisions it
via foojay if missing), Android SDK platform 37 (`platforms;android-37.0`), build-tools
36.0.0. Gradle 9.6.0 and AGP 9.5.3 are pinned by the wrapper/catalog.

```powershell
.\gradlew.bat --no-daemon testDebugUnitTest lintDebug assembleDebug --console=plain
```

- Debug builds expose **About → Development mode** with the recon toolkit and mock GPS.
- Release builds omit mock-location permission and the heavy recon UI; they still include
  Diagnostics (packet log, dumps, export, clear).
- A release build needs signing configured; see the README. `assembleRelease` without
  signing produces an unsigned APK.

## What to include in a bug report

Use the bug-report template. Especially useful:

1. App version (About), Android version, phone model, Google Maps version.
2. HUD model (plain HUD / HUD+), whether it connected, and the exact displayed fields vs
   expected.
3. Steps to reproduce and whether the phone was locked (Maps redacts notifications on the
   lock screen).
4. A **redacted** excerpt from Diagnostics → Export diagnostics zip: the relevant
   `nav-dumps.jsonl` rows (title, text, subText, iconResName) and the matching packet-log
   lines. Keep street names/addresses out unless they are essential to the bug.

## Pull requests

- Keep changes focused; add a JVM test for parser/matcher/wire changes where possible.
- `testDebugUnitTest` and `lintDebug` must pass (0 lint errors).
- Update [CHANGELOG.md](CHANGELOG.md) for user-visible changes.
- If you change parser tables, include the Maps wording you are targeting (and unit tests),
  not just "it works for me".
- Do not reformat unrelated code or bump dependencies without a reason.
- By contributing, you agree that your code is licensed under the project's MIT License
  (see [LICENSE](LICENSE)); third-party materials must keep their own license notice.

## Project layout

- `app/src/main/java/com/meow/garminhudlink/` — app, HUD link, nav parser, icon matcher,
  services, Compose UI.
- `app/src/test/` — JVM tests for wire commands, parser, wording, icon matching, filter and
  retention.
- `tools/` — generic offline helpers for your own diagnostics export; never commit the
  data they analyse.
- `docs/`, `VERIFICATION.md`, `CHANGELOG.md` — public docs and verification status.

## Security and privacy

Report vulnerabilities or privacy issues privately per [SECURITY.md](SECURITY.md). For
normal bugs, open an issue with redacted data. Be kind; see
[CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).
