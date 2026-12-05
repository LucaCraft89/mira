# Publishing Mira on F-Droid

F-Droid builds the app from source on its own servers, so submitting means sending a small metadata file to their
`fdroiddata` repository. Everything F-Droid needs from *this* repository is already here: a GPL-3.0 licence, no
INTERNET permission, no Play Services or tracking, a Gradle wrapper, `v*` git tags and Fastlane metadata
(`fastlane/metadata/android/`, which F-Droid reads for the title, descriptions, screenshots and changelogs).

The recipe is in [`fdroid/io.github.lucacraft89.mira.yml`](../fdroid/io.github.lucacraft89.mira.yml).

## Status of the checks

| Check | State |
|---|---|
| Licence is OSI-approved (GPL-3.0-or-later) | done |
| Source is public, builds with `./gradlew :app:assembleRelease` | done (unsigned release builds without any secret) |
| No proprietary dependencies, no Google Play Services/Firebase | done (Izzy's APK scan found no offending libraries) |
| Dependencies only from Google Maven + Maven Central | done (`settings.gradle.kts`) |
| `dependenciesInfo` blob removed from the APK | done |
| Fastlane metadata, icon, feature graphic, screenshots, changelog per versionCode | done |
| Release tags `vX.Y.Z` match `versionName` | done |
| **Build on F-Droid's server** (JDK 21, Android SDK platform 37.2, AGP 9.5) | **not verified** |
| **Reproducible build** (`tools/check-reproducible.sh`) | **not verified** |

The two unverified rows need a machine with the Android SDK; they were not run when this was prepared. Run both
before opening the merge request (below).

## Known questions a reviewer may ask

* **Prebuilt native libraries.** `io.github.zxing-cpp:android` and `net.zetetic:sqlcipher-android` (which bundles
  OpenSSL) ship compiled `.so` files inside their AARs from Maven Central. SQLCipher is already used by other apps in
  the F-Droid repo. If the reviewers want zxing-cpp built from source too, that is a larger change (build it with the
  NDK from the upstream tag); ask in the merge request rather than doing it speculatively.
* **Very new toolchain.** The project uses AGP 9.5.3, Kotlin 2.4.21, compileSdk 37.2 and JDK 21. If the build server
  lacks that SDK platform, the merge request will say so; the options are to wait for it to be installed, or to
  lower `compileSdk` to a platform they have (check `app/build.gradle.kts` and `core/*/build.gradle.kts`).
* **AI-assisted code.** Be upfront; see the text below.

## One-time submission

1. **Test the recipe locally** (needs Docker and the F-Droid build server image, or a Linux box with
   [fdroidserver](https://f-droid.org/docs/Build_Metadata_Reference/) installed):
   ```bash
   git clone https://gitlab.com/fdroid/fdroiddata.git && cd fdroiddata
   cp /path/to/mira/fdroid/io.github.lucacraft89.mira.yml metadata/
   fdroid readmeta
   fdroid rewritemeta io.github.lucacraft89.mira      # normalises formatting
   fdroid checkupdates --allow-dirty io.github.lucacraft89.mira
   fdroid lint io.github.lucacraft89.mira
   fdroid build -v -l io.github.lucacraft89.mira
   ```
   (F-Droid's [Quick Start Guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/) has the current
   steps; follow it if they differ.)
2. **Fork** `https://gitlab.com/fdroid/fdroiddata`, create a branch `io.github.lucacraft89.mira`, add the metadata
   file, push and open a merge request. Tick their checklist and use the description below.
3. Answer reviewer comments; the first review usually takes a while (volunteers).

### Merge request description (copy, adjust)

> Adds **Mira**, an offline QR and barcode scanner with a camera overlay (GPL-3.0-or-later, no INTERNET permission,
> no Play Services, no analytics; CI fails the build if an INTERNET permission is ever added).
>
> **AI disclosure:** most of the code was written with Claude Code (agentic coding) under my direction. I reviewed the
> output, I run the app on a device, and the repository has a unit/simulation test suite and CI. Disclosure is
> included because a previous store (IzzyOnDroid) declines this assistance level; F-Droid's interim position
> (admin issue 699) neither endorses nor prohibits AI-assisted development. The app itself contains no AI/ML models
> and makes no network calls.
>
> Dependencies: AndroidX, Kotlin/kotlinx, zxing-cpp and ZXing (Apache-2.0), SQLCipher (BSD-style; bundles OpenSSL
> 3), all from Google Maven or Maven Central. See `THIRD_PARTY_NOTICES.md`. zxing-cpp and SQLCipher ship prebuilt
> `.so` files in their AARs; happy to adjust if you prefer a different approach.

## Keeping the same signing key (reproducible builds, optional but recommended)

By default F-Droid signs its own build with the F-Droid key. A user who installed Mira from GitHub (or Obtainium) can
then not update to the F-Droid build, and the other way round, without uninstalling (which would delete the on-device
history). If the build is **reproducible**, F-Droid can instead verify it against the APK on the GitHub release and
publish *your* signed APK.

1. On a clean machine with JDK 21 and the Android SDK: `tools/check-reproducible.sh v0.3.1` (or the newest tag). It
   builds twice from separate clones and diffs the contents. If it prints `OK`, continue; if it lists differing files,
   fix those first (typical causes: embedded timestamps or absolute paths).
2. Add the two lines described in the comment at the bottom of the recipe (`Binaries:` and `AllowedAPKSigningKeys:`).
   The SHA-256 there is the release certificate fingerprint, also shown in each CI run summary.
3. Check with `fdroid build` that F-Droid reports the build as verified.

## After it is merged

* F-Droid watches the tags, but because `versionCode` is computed in `app/build.gradle.kts`, its updater cannot read
  it. Until that is solved, each release needs a tiny merge request that adds a `Builds:` entry
  (`versionName`, `versionCode`, `commit: vX.Y.Z`) and bumps `CurrentVersion`/`CurrentVersionCode`.
  To get automatic updates, keep a literal `versionCode` in a file the updater can parse and set `AutoUpdateMode:
  Version` plus `UpdateCheckData:`; ask the reviewers which form they prefer before changing the build.
* Each release must have a Fastlane changelog named after its versionCode
  (`fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`); the release checklist already does this.
* Do not move or re-tag a release: F-Droid builds a specific tag.
