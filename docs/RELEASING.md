# Releasing Mira

Releases are built and published by `.github/workflows/release.yml` when a version tag is pushed. The workflow
**refuses to publish an unsigned APK**. You need to do the one-time key setup yourself: the project never generates
or stores your signing key.

## One-time setup: signing key

1. Create a keystore (keep it somewhere safe and **back it up: if you lose it you can never publish an update that
   installs over existing copies**):
   ```bash
   keytool -genkeypair -v -keystore mira-release.jks -alias mira -keyalg RSA -keysize 4096 -validity 36500
   ```
2. Encode it and store the four values as repository secrets (Settings → Secrets and variables → Actions):
   | Secret | Value |
   |---|---|
   | `MIRA_KEYSTORE_BASE64` | `base64 -w0 mira-release.jks` |
   | `MIRA_KEYSTORE_PASSWORD` | the keystore password |
   | `MIRA_KEY_ALIAS` | `mira` (the alias used above) |
   | `MIRA_KEY_PASSWORD` | the key password |
3. Note the certificate fingerprint for users who want to verify downloads:
   ```bash
   keytool -list -v -keystore mira-release.jks -alias mira | grep SHA256
   ```
   Publishing it (for example in the README) lets Obtainium users pin the signature.

## Cutting a release

1. Update `CHANGELOG.md`: rename the section to the version and date, e.g. `## [0.1.0] - 2026-12-15`. The workflow
   uses that section as the release notes. Add `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`
   for the store listing (`versionCode` = major\*10000 + minor\*100 + patch, so 0.1.0 → `100`).
2. Commit, then tag and push:
   ```bash
   git tag v0.1.0
   git push origin v0.1.0
   ```
   Tags containing a hyphen (`v0.2.0-rc1`) are published as pre-releases.
3. The workflow runs tests and lint, builds with R8, signs, verifies the signature and the absence of the
   `INTERNET` permission, then attaches `mira-<version>.apk` and `SHA256SUMS.txt` to the GitHub release.

## Local signed build (optional)

```bash
MIRA_KEYSTORE=/path/mira-release.jks MIRA_KEYSTORE_PASSWORD=... MIRA_KEY_ALIAS=mira MIRA_KEY_PASSWORD=... \
  ./gradlew :app:assembleRelease -PversionName=0.1.0
```
Without those variables the release build is unsigned (useful only for local checks).

## Distribution channels

* **GitHub Releases / Obtainium:** automatic with the steps above.
* **IzzyOnDroid:** the repository already carries fastlane-style metadata under `fastlane/metadata/android/` (titles,
  descriptions, icon, feature graphic, changelogs). Add phone screenshots under
  `fastlane/metadata/android/<locale>/images/phoneScreenshots/` (take them on a device) and follow IzzyOnDroid's
  inclusion instructions at <https://gitlab.com/IzzyOnDroid/repo>. The app has no proprietary dependencies and no
  trackers, which is what they check.
* F-Droid is not a target: some dependencies ship prebuilt native libraries.

## Regenerating store graphics

`python3 tools/gen_store_assets.py` redraws the store icon and feature graphic from the launcher glyph (needs Pillow).
