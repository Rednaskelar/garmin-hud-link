# Publishing to GitHub

The repository is already initialised on branch `main` with remote
`origin = https://github.com/Rednaskelar/garmin-hud-link.git`. This file is the maintainer
checklist for the first push and the first signed release.

## 1. Create the empty repository

Create **Rednaskelar/garmin-hud-link** on GitHub. Do **not** add a README, .gitignore or
license during creation — this repository already has them. Public or private both work;
the examples below assume public.

If you have the GitHub CLI authenticated, create the empty repository, then push the
existing `main` branch (the `origin` remote is already configured):

```powershell
gh repo create Rednaskelar/garmin-hud-link --public
git push -u origin main
```

Otherwise create it in the browser and push:

```powershell
git push -u origin main
```

Suggested description: *Unofficial Android app that mirrors Google Maps navigation onto a
Garmin HUD / HUD+ over Bluetooth.* Suggested topics: `garmin-hud`, `google-maps`,
`android`, `kotlin`, `bluetooth`, `navigation`, `jetpack-compose`.

## 2. Check what is published

Before pushing, confirm the tracked set is clean:

```powershell
git ls-files
git status --short
```

The repository must **not** contain `hudlink-release.jks`, `keystore.properties`,
`local.properties`, `logs/`, `maps/`, `KittyCatMeowMeow/`, `AUDIT_REPORT.md`,
`PORT_REPORT.md`, `PLAN.md`, `FRIEND_DEVICE_CHECKLIST.md` or `PRODUCT_PLAN.md`; all are
git-ignored and stay local. `keystore.properties.example` is safe to publish. The app's
converted cat MP3s and `docs/CAT_SOUNDS.md` are tracked; keep their attribution intact.

## 3. Configure release signing secrets

The `Release APK` workflow needs repository secrets under
**Settings → Secrets and variables → Actions**:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64 of your `hudlink-release.jks` |
| `HUDLINK_STORE_PASSWORD` | Keystore password |
| `HUDLINK_KEY_PASSWORD` | Key password |
| `HUDLINK_KEY_ALIAS` | Optional; defaults to `hudlink` |

Generate the base64 value without printing it:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("hudlink-release.jks")) |
  Set-Clipboard
```

Paste it into the secret field. Never commit the `.jks` or the passwords; if a key leaks,
rotate it and update the secrets. A fresh clone can still build debug APKs and unsigned
release APKs without any secrets.

## 4. Let CI run

Push `main`; `.github/workflows/android.yml` runs unit tests, lint, debug APK and an
unsigned release build on every push/PR. Fix anything red before tagging.

## 5. Tag the release

```powershell
git tag -a v1.4.2 -m "HUD Link 1.4.2"
git push origin v1.4.2
```

The `Release APK` workflow decodes the keystore, runs tests, builds and verifies the signed
APK, uploads it as an artifact and creates a GitHub Release with the APK attached and
auto-generated notes. If the workflow fails before any release exists, the tag can be
deleted and re-pushed after the fix:

```powershell
git push origin :refs/tags/v1.4.2
git tag -d v1.4.2
```

## 6. After publishing

- Add the repository description and topics (above).
- Optional: enable branch protection for `main` and require the Android CI check.
- Optional: enable private vulnerability reporting (Security → Settings) so the
  `SECURITY.md` link works.
- Check the README rendering, badges and screenshots on GitHub.
- The first release is a good place to mention that HUD-side hardware checks for the latest
  build are tracked in `VERIFICATION.md`.

## Notes

- `keystore.properties` is local-only; the maintainer's `hudlink-release.jks` and its
  passwords are not in git. Do not add them to the repository or to issue attachments.
- Screenshots in `docs/screenshots/` are of the app's UI only; no routes, notifications or
  personal data are visible. Replace them if you prefer a driving screenshot.
- Field exports (zips) and `maps/` data are personal/proprietary; keep them out of the
  repository and any public issue.
