# Changelog

All notable changes to Mira. Release notes on GitHub are taken from the section matching the tag.

## [0.1.1] - 2026-12-02
- Fix a crash in the in-frame outline overlay (`updateTexImage` failing while the camera preview was being rebound or closed). If it ever fails again, Mira now falls back to the standard outlines instead of closing.

## [0.1.0] - 2026-12-01
First release.
- Live scanner with an AR overlay that stays on the code while the phone moves (vision + gyroscope tracking, drawn inside the camera frame), crosshair and tap selection for several codes, auto-zoom for small codes.
- Reads QR, Micro QR, Data Matrix, Aztec, PDF417, EAN/UPC, Code 39/93/128, ITF, Codabar and more; inverted, tilted and damaged codes included.
- Content types: URL (with link-safety warnings), Wi-Fi, contact, calendar event, phone, SMS, email, map, payments, one-time-password and passkey codes (never stored).
- Scan from a picked photo with the same highlighting and selection.
- Encrypted history behind biometrics or device credential; search, pin, rename, notes; password-protected export and import.
- QR creator with a full style editor, a scannability check, and PNG and SVG export; show any shared text as a full-screen QR.
- Share-in, Quick Settings tile, launcher shortcuts; English and Italian.
- No internet permission, no Google Play Services, no analytics.
