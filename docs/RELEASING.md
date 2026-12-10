# Releasing Mira

Releases are built and published by `.github/workflows/release.yml` when a version tag is pushed. The workflow
**refuses to publish an unsigned APK**. You need to do the one-time key setup yourself: the project never generates
or stores your signing key.

## One key for every build

Android only installs an APK over an installed copy if both are signed with the **same key**. So Mira uses a single
key for *everything*: official releases and the CI test builds (debug APKs). Any build then updates over any other,
and nobody has to uninstall (which would wipe the history) to try a newer build. (Before the key exists, or in fork
pull requests, CI falls back to a throwaway debug key and its builds cannot update over each other.)

Test builds report themselves as `<version>-dev.<commit>` (for example `0.1.0-dev.1a2b3c4`) in About and in the debug
report; releases report plain `0.1.0`. Builds share `versionCode` until the version is bumped, which Android accepts
as an update.

### One-time setup (you do this; nobody else ever sees the key)

```bash
tools/setup-signing.sh            # creates ./signing/mira-release.jks and uploads the 4 secrets with `gh`
```
It needs `keytool` (a JDK) and the GitHub CLI logged in (`gh auth login`). It generates a 4096-bit RSA key valid for
100 years with a random password, stores `MIRA_KEYSTORE_BASE64`, `MIRA_KEYSTORE_PASSWORD`, `MIRA_KEY_ALIAS` and
`MIRA_KEY_PASSWORD` as repository secrets, and prints the certificate's SHA-256. It refuses to overwrite an existing
key. Use `--no-upload` to only create the files, `--repo owner/name` for another repository.

**Back up `signing/mira-release.jks` and `signing/mira-release-secrets.txt` immediately** (password manager and an
offline copy). They are git-ignored. **If they are lost, no update can ever install over existing copies.**

Manual alternative: create a PKCS12 keystore with `keytool -genkeypair -keystore mira-release.jks -alias mira
-keyalg RSA -keysize 4096 -validity 36500`, then set the four secrets yourself
(`base64 -w0 mira-release.jks` for `MIRA_KEYSTORE_BASE64`).

### After the first run with the key

* The first CI build signed with the new key will **not** install over a copy signed with an older throwaway key:
  export your history (History → Export), uninstall once, install the new build, import. After that every build
  updates in place.
* In each CI run's summary, "Signing certificate of this build" shows the SHA-256. All builds should show the same one.
* Publish that SHA-256 (README or release notes) so users and Obtainium can pin it.

### Security notes

* The secrets are available to workflows on branches of this repository, not to pull requests from forks. Anyone who
  can push workflow changes to the repository could read them, so only give write access to people you trust.
* The workflow writes the keystore to the runner's temp directory and deletes it at the end of every run.
* Rotating the key later is possible (builds are signed with APK Signature Scheme v3), but needs a proper rotation
  with the old key. Do not just generate a new one.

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
   Or, without a terminal: GitHub → Actions → **Release** → *Run workflow*, pick the branch, enter the version
   (e.g. `0.1.0`). The workflow creates the tag `v0.1.0` on that branch's current commit.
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
  `fastlane/metadata/android/<locale>/images/phoneScreenshots/` (take them on a device), then open an inclusion request
  at <https://gitlab.com/IzzyOnDroid/repo> pointing at this repository. Izzy serves the APK from the GitHub release, so
  it is signed with your key. They check for no proprietary dependencies and no trackers.
* **Google Play:** every release run also builds `app-release.aab`, kept as the workflow artifact
  `mira-<version>-play-bundle` (Actions → the run → Artifacts, 30 days). Upload that file by hand in the Play Console.
  One-time setup:
  1. Create a developer account (one-off fee). A new personal account must first run a closed test with 12 testers for
     14 days before it can publish to production.
  2. Create the app, enrol in **Play App Signing**, and choose to **upload the existing key** (the Console gives you the
     PEPK tool; feed it `signing/mira-release.jks`). Then Play re-signs with the *same* key as GitHub and IzzyOnDroid, so
     a copy from any source updates over any other. If you let Google generate a new key instead, Play installs can never
     be updated from GitHub/Izzy builds (and vice versa).
  3. Listing: title/descriptions come from `fastlane/metadata/android/<locale>/` (title max 30, short max 80, full max
     4000 characters); add at least 2 phone screenshots, the 512 px icon and the feature graphic from the same folder.
  4. Privacy policy URL: <https://github.com/LucaCraft89/mira/blob/main/PRIVACY.md>. Data safety form: no data collected,
     none shared. Content rating questionnaire, target audience (not for children) and the "ads: none" declaration are
     also required.
  5. The camera permission is declared; the app needs no "sensitive permission" declaration.
* F-Droid repository (our own, automatic after each release): [FDROID_REPO.md](FDROID_REPO.md). Zapstore: [ZAPSTORE.md](ZAPSTORE.md).
* F-Droid.org: see [FDROID.md](FDROID.md) (recipe in `fdroid/`). IzzyOnDroid declined Mira over the amount of LLM assistance,
  so F-Droid's own build server and review are the route to a community store.

## Regenerating store graphics

`python3 tools/gen_store_assets.py` redraws the store icon and feature graphic from the launcher glyph (needs Pillow).
