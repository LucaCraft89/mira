# Mira – QR & Barcode Scanner

A fast, private QR and barcode scanner for Android with an AR-style overlay that stays glued to the code while you move.
Free and open source (GPL-3.0-or-later). **No internet permission, no Google Play Services, no analytics.**

<img src="fastlane/metadata/android/en-US/images/icon.png" width="96" alt="Mira icon">

## Features
* Live scanning with a tracking overlay (vision + gyroscope), crosshair/tap selection when several codes are in view, auto-zoom for small codes, and scanning from a picked photo.
* Link-safety warnings (look-alike domains, raw IPs, shorteners, `http://`, user-info tricks); dangerous schemes are never launched.
* Wi-Fi, contacts, calendar, phone/SMS/email, maps, payments; one-time-password and passkey codes are never stored.
* Encrypted history behind biometrics, with search, pins, notes and password-protected export/import.
* QR creator with a style editor, scannability check, PNG/SVG export; share any text to Mira for an instant full-screen QR.
* Share-in, Quick Settings tile, launcher shortcuts. English and Italian.

## Install
* **GitHub Releases:** download the signed APK from the [Releases](../../releases) page. Verify it against `SHA256SUMS.txt`.
* **Obtainium:** add this repository's URL as a source; it follows the GitHub releases.
* Every build, including the CI test builds, is signed with the same key, so any build updates over any other.
* Requires Android 11 (API 30) or newer.

## Build
```bash
./gradlew :app:assembleDebug     # debug APK in app/build/outputs/apk/debug
./gradlew test                   # unit tests
```
JDK 21 and the Android SDK (platform 37.2) are required. Releases are built by CI; see [docs/RELEASING.md](docs/RELEASING.md).

## Documentation
* [SPEC.md](SPEC.md): product and technical specification
* [docs/TRACKING.md](docs/TRACKING.md): how the outline tracking works and how to read the debug overlay
* [docs/DECODING_BASELINE.md](docs/DECODING_BASELINE.md): decoder measurements behind the scanning defaults
* [docs/VERIFY_ON_DEVICE.md](docs/VERIFY_ON_DEVICE.md): checks that need a real device
* [PRIVACY.md](PRIVACY.md), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), [CHANGELOG.md](CHANGELOG.md)

## License
GPL-3.0-or-later, see [LICENSE](LICENSE). Third-party components are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
