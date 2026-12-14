# Changelog

All notable changes to Mira. Release notes on GitHub are taken from the section matching the tag.

## [0.3.3-rc1] - 2026-12-14
- The application ID is now `com.lucacraft89.mira` (it was `io.github.lucacraft89.mira`), so that Mira can be published on Google Play under that name. Android treats this as a different app: an install of an earlier version does not update to this one, and the two can be installed side by side. History is not carried over (it is encrypted on the device and tied to the app). Export it from the old app and import it in the new one if you want to keep it.
- No other changes.

## [0.3.2] - 2026-12-10
- Scanner: links written without `http://` or `https://` (for example `example.com`, `www.example.com/page`, `t.me/name`) are now recognised as links instead of plain text, with the usual link checks. Email addresses, file names and version numbers stay text.

## [0.3.1] - 2026-12-04
- History: "Show as QR" showed an empty bottom bar. It now has Save PNG, Share (with the full export options) and Edit style, like text shared into Mira. Save PNG takes the place of Save because the code is already in history.

## [0.3.0] - 2026-12-03
- Fix a black camera preview after the first screen rotation.
- Scanner tracking rewritten. The analysis stream is now actually capped at the chosen height (a phone was serving 3264x2448, which made decodes ~110 ms and the image ~300 ms old). Labels no longer run ahead of the image while moving. Each code is tracked on its own when it moves differently from the background, the gyroscope is learned from what the camera sees instead of from assumed axes, and outlines keep moving when the image washes out. New simulator-based tests cover pans, shakes, parallax, moved codes, blur and vision dropouts.
- Tracking: the gyroscope is now used on real phones (it was never trusted: hand movement the gyro cannot sense kept its fit below the bar); what it cannot explain is carried over from the camera. Faster frame preparation for 1080p.
- Debug report: new lines for the tracking resolution, what moved each frame (vision / gyro / coast), preview vs analysis timing, the gyro fit, why vision missed frames, and re-sync split between 2D and 1D codes; the display-latency setting is gone (measured instead).

## [0.2.0] - 2026-12-02
- Batch mode: a Single / Batch switch on the scanner. In batch mode every code that stays in view for a moment is added to a list (a single misread frame never is), with a tray showing the count and the last code. The list can be copied, shared or saved as CSV, and can optionally count repeats. Batch codes are also saved to the encrypted history.
- Create: location, calendar event, SEPA payment (GiroCode, with IBAN check) and crypto (Bitcoin, Litecoin, Bitcoin Cash, Dogecoin, Ethereum) QR codes.
- History: export as CSV for spreadsheets (unencrypted, behind the same warning as the plain JSON export; cells that a spreadsheet could run as formulas are neutralised).
- Accessibility: a newly docked code is announced by screen readers, the batch tray announces each new code, and a picked image has a description.
- Fix the camera-overlay crash that 0.1.1 did not actually cover (`updateTexImage` failing inside SurfaceTexture's own handler): the overlay thread now survives it and falls back to the standard outlines.
- Camera: ask for the 30 fps frame-rate range explicitly. Phones whose default range is 15-30 fps dropped to about 15 fps in dim light.
- CI: a release smoke test that installs the minified release APK on an emulator, plus the history store's instrumented tests.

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
