<p align="center">
  <img src="docs/images/banner.png" alt="Mira – QR & Barcode Scanner" width="100%">
</p>

<p align="center">
  <b>A fast, private QR and barcode scanner for Android with an AR overlay that stays glued to the code while you move.</b>
</p>

<p align="center">
  <a href="../../releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/LucaCraft89/mira?include_prereleases&label=release&color=3D5AFE"></a>
  <a href="https://github.com/LucaCraft89/mira/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/LucaCraft89/mira/actions/workflows/ci.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License: GPL-3.0-or-later" src="https://img.shields.io/badge/license-GPL--3.0--or--later-3D5AFE"></a>
  <img alt="Android 11+" src="https://img.shields.io/badge/Android-11%2B-3DDC84">
  <img alt="No internet permission" src="https://img.shields.io/badge/internet%20permission-none-success">
</p>

---

## Why Mira

* **It cannot phone home.** The app declares no `INTERNET` permission at all, and CI fails the build if one ever appears. No analytics, no ads, no Google Play Services.
* **It scans what other scanners miss.** Small, tilted, inverted, blurry or damaged codes, with automatic zoom for tiny ones.
* **It feels like AR.** The outline is drawn into the camera frame itself and follows the code with vision *and* gyroscope tracking, so it stays attached when you move fast.
* **It does one job well:** scan, read, act. No image-search fallback, no shopping results.

## Features

**Scan**
* Live overlay with a crosshair: aim at one of several codes, or tap it
* QR, Micro QR, Data Matrix, Aztec, PDF417, EAN/UPC, Code 39/93/128, ITF, Codabar and more
* **Batch mode**: collect many codes in one go, review them as a list, then copy, share or export as CSV
* Scan from a photo: pick an image and tap any code in it (or share an image to Mira)
* Flash, camera switch, pinch to zoom, tap to focus, auto-zoom for small codes

**Act safely**
* Links open in the app that handles them (or a Custom Tab). Look-alike domains, raw IP addresses, URL shorteners, `http://` and `user@host` tricks are flagged. `intent:`, `file:`, `content:` and similar schemes are never launched
* Wi-Fi (connect), contacts, calendar events, phone, SMS, email, maps, payments (SEPA / crypto)
* One-time-password (`otpauth://`) and passkey (`FIDO:/`) codes are handed off and **never stored**

**History, kept private**
* Encrypted on the device, behind your fingerprint, face or screen lock; the key lives in the Android Keystore
* Search, pin, rename, notes; password-protected export and import, or a plain CSV for spreadsheets

**Create**
* QR codes for links, text, Wi-Fi, contacts, email, SMS, phone numbers, locations, calendar events, SEPA payments (GiroCode) and crypto addresses
* Style editor (colours, gradients, dot and eye shapes, centre logo) with a **scannability check** that tells you if the result will not scan reliably
* Export PNG or SVG; share any text to Mira to show it as a full-screen QR code

**Android integration:** share-in (text and images), Quick Settings tile, launcher shortcuts, themed icon, English and Italian.

## Install

<p align="center">
  <a href="https://zapstore.dev/apps/io.github.lucacraft89.mira"><img alt="Get it on Zap Store" height="70" src="docs/images/badges/zapstore.svg"></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.github.lucacraft89.mira%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FLucaCraft89%2Fmira%22%2C%22author%22%3A%22LucaCraft89%22%2C%22name%22%3A%22Mira%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Afalse%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22%5Emira-.%2A%5C%5C%5C%5C.apk%24%5C%22%2C%5C%22autoApkFilterByArch%5C%22%3Afalse%2C%5C%22appName%5C%22%3A%5C%22Mira%5C%22%7D%22%7D"><img alt="Get it on Obtainium" height="70" src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png"></a>
  <a href="../../releases/latest"><img alt="Get it on GitHub" height="70" src="https://github.com/machiav3lli/oandbackupx/raw/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png"></a>
  <a href="https://lucacraft89.github.io/mira/"><img alt="Get it on F-Droid (Mira's own repository)" height="70" src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png"></a>
</p>

<p align="center"><sub>The F-Droid badge opens Mira's <b>own</b> F-Droid repository (not f-droid.org); see <a href="#f-droid-repository">how to add it</a>.</sub></p>

| | |
|---|---|
| **GitHub Releases** | Download the signed APK from [Releases](../../releases/latest) |
| **Obtainium** | [Add Mira to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.github.lucacraft89.mira%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FLucaCraft89%2Fmira%22%2C%22author%22%3A%22LucaCraft89%22%2C%22name%22%3A%22Mira%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Afalse%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22%5Emira-.%2A%5C%5C%5C%5C.apk%24%5C%22%2C%5C%22autoApkFilterByArch%5C%22%3Afalse%2C%5C%22appName%5C%22%3A%5C%22Mira%5C%22%7D%22%7D) (preconfigured: stable releases only; updates straight from the releases) |
| **F-Droid repository** | Add `https://lucacraft89.github.io/mira/fdroid/repo` to F-Droid, Droid-ify or Neo Store ([how](#f-droid-repository)) |
| **Zapstore** | [Mira on Zapstore](https://zapstore.dev/apps/io.github.lucacraft89.mira) (signed with the same key; see [docs/ZAPSTORE.md](docs/ZAPSTORE.md)) |

Requires Android 11 (API 30) or newer. Every build, test builds included, is signed with the same key, so any build updates over any other.

### F-Droid repository

Mira is not on F-Droid.org or IzzyOnDroid, but it has its **own F-Droid repository**, updated automatically after every
release. The APK in it is the same file as the GitHub release, signed with the same key, so you can switch between
GitHub, Obtainium and this repository without uninstalling.

1. Open **F-Droid** → **Settings** → **Repositories** → **+** (Droid-ify and Neo Store: **Repositories** → **+**).
2. Enter the address (or scan the QR code on <https://lucacraft89.github.io/mira/>):
   ```
   https://lucacraft89.github.io/mira/fdroid/repo
   ```
3. If asked for the **fingerprint**, enter the one shown on <https://lucacraft89.github.io/mira/> and compare it with the
   value below, then add the repository. Never accept a repository whose fingerprint does not match.
4. Pull to refresh, search for **Mira** and install. Updates arrive like any other app.

Repository fingerprint (SHA-256), not the app's signing certificate:

```
4F:AC:4F:1B:A6:3C:4C:85:72:A1:4A:48:9E:84:AA:80:BF:CD:10:16:8C:7A:3F:82:5A:63:D6:CC:6D:0D:A6:3E
```

The app itself is verified by Android against the signing certificate listed below, whatever store delivered it.

<details>
<summary><b>Verify your download</b></summary>

Each release ships `SHA256SUMS.txt`:

```bash
sha256sum -c SHA256SUMS.txt
```

The signing certificate's SHA-256 fingerprint is:

```
19:F0:64:38:CF:03:DC:61:39:42:B4:F4:0E:20:63:37:44:6A:31:B4:85:8F:EA:19:E9:65:62:0E:B3:64:57:3E
```

Check it on a downloaded APK with `apksigner verify --print-certs mira-<version>.apk`.
</details>

## Privacy at a glance

| | |
|---|---|
| Network | No internet permission; nothing can leave the phone |
| Camera | Only while the scanner is open; picked photos go through the system photo picker |
| History | Encrypted at rest, locked by default, one-time-password and passkey codes never saved |
| Crashes | Shown on the next launch with a *Copy* button; never uploaded |

Details in [PRIVACY.md](PRIVACY.md).

## Build from source

You need JDK 21 and the Android SDK (platform 37.2).

```bash
./gradlew :app:assembleDebug   # APK in app/build/outputs/apk/debug
./gradlew test                 # unit tests (500+)
```

Releases are built and signed by CI; see [docs/RELEASING.md](docs/RELEASING.md).

<details>
<summary><b>How it is built</b></summary>

Kotlin, Jetpack Compose with Material 3 Expressive, Navigation 3, CameraX, [zxing-cpp](https://github.com/zxing-cpp/zxing-cpp) for decoding, Room on SQLCipher for history. No dependency injection framework.

```
app/             screens (scan, history, create, settings), navigation, entry points
core/scanner/    CameraX pipeline, decoding, motion and gyro tracking, tracker state machine
core/parser/     content-type parsers and link-safety checks (pure Kotlin)
core/data/       encrypted history, keystore, export/import crypto
core/qrgen/      QR encoder, styled renderers (PNG/SVG), scannability check (pure Kotlin)
```

Design notes: [SPEC.md](SPEC.md) · how the outline tracking works: [docs/TRACKING.md](docs/TRACKING.md) · decoder measurements: [docs/DECODING_BASELINE.md](docs/DECODING_BASELINE.md) · what is verified on real devices: [docs/VERIFY_ON_DEVICE.md](docs/VERIFY_ON_DEVICE.md)
</details>

## Status

Mira is at version 0.1.1 (early releases). See the [changelog](CHANGELOG.md) and the list of [things still to verify on devices](docs/VERIFY_ON_DEVICE.md). Bug reports with the debug overlay's *Copy report* output (Settings → Developer) are especially useful.

## License

GPL-3.0-or-later, see [LICENSE](LICENSE). Third-party components are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
