# Security policy

HUD Link is a local Android app with **no `INTERNET` permission**, no analytics and no
network SDK. It reads Google Maps navigation notifications and writes to a paired Bluetooth
HUD; diagnostics stay on the phone until the user exports or clears them.

## Reporting a vulnerability or privacy issue

Please **do not open a public issue** for a vulnerability or a privacy leak. Use GitHub's
private vulnerability reporting for this repository:

**Security → Report a vulnerability** —
<https://github.com/Rednaskelar/garmin-hud-link/security/advisories/new>

Include the app version, Android version, a description of the impact and minimal
reproduction steps. Do not include real route data, exported diagnostics, device
identifiers, keystores or personal data. If the issue involves a diagnostics file, redact
or replace it with a synthetic example.

## In scope

- Notification-listener data being sent anywhere other than the paired HUD.
- Permission or foreground-service bypasses; unexpected location usage.
- Release APK issues: missing/incorrect signing, debuggable release, unexpected permissions,
  exposed secrets.
- Bluetooth link handling that could leak data or crash the app.
- Export/clear logic leaving copies of diagnostics behind unexpectedly.

## Out of scope

- Google Maps or Garmin firmware/HUD vulnerabilities (report those to their vendors).
- Physical access to an unlocked phone or a paired HUD.
- The privacy of diagnostics the user deliberately exports and shares; treat those files as
  personal data.
- Older releases; supported version is the latest tagged release.

## Secrets and repository hygiene

The repository contains no keystore, signing password, token or `local.properties`. Release
signing is configured locally through git-ignored `keystore.properties` or through CI
secrets. `logs/`, `maps/`, raw cat packs and field exports are git-ignored; PRs must not add
them. If you accidentally commit a secret, rotate it and open a private report.

## Supported versions

| Version | Supported |
|---|---|
| 1.4.x | Yes |
| ≤ 1.3 | No (update to the latest release) |
