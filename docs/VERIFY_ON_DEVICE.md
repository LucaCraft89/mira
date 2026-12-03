# Device verification status

Things that cannot be proven by unit tests, and what is known. Device used so far: Xiaomi 23013PC75G, Android 15 (API 35).

## Verified on a device
* **Camera, decoding and overlay alignment** (portrait): the outline sits on the code; corner positions are in the
  cropped, rotated-upright space as assumed (`PositionMapper`).
* **Luma decode path**: the 8-bit luma bitmap path works natively (`path A8 luma` in the debug report), so the RGBA
  fallback is not in use. A start-up self-test guards it.
* **Latency and tracking** (see `TRACKING.md`): frame age ~100 ms, per-frame motion tracking, gyro calibration reaches
  `active`, in-frame outline drawing is aligned, fast swings are tracked far better than the decode-only baseline.
  *Verified on the previous tracking pipeline; the rewrite (see `TRACKING.md`) still needs a device pass.*
* **Haptics**, picked-image viewer, swipe-to-dismiss, crosshair selection, debug overlay and report.
* **Unified signing key**: CI builds carry the release certificate (SHA-256 `19:F0:64:38:...:57:3E`).

## Not yet verified on a device (please test and report)
* **The minified release APK** (R8): only debug builds have been run. R8 reports no missing rules and the zxing-cpp
  and SQLCipher keep rules are in place, but the first run of a release build is the real test: scan a code, open
  History, create and export a QR.
* **History**: first biometric unlock (Keystore + RSA-OAEP key wrapping), scans saved while locked appearing after
  unlock (the pending log needs the biometric prompt to also authorise the time-bound log key), search, pin,
  encrypted export/import round trip, behaviour after removing the screen lock.
* **Create**: style editor, the scannability check against real zxing-cpp decoding of Mira's own renders, PNG/SVG
  export and share (FileProvider), full-screen brightness.
* **Wi-Fi connect** (`ACTION_WIFI_ADD_NETWORKS`) on different OEMs; contact/calendar/phone/map intents.
* **Share-in** (text and image), Quick Settings tile, launcher shortcuts.
* **Landscape and large screens**, the front camera (no inertial support there), 60 fps (not offered on the test phone).
* **Batch mode** (new): the Single/Batch switch, the tray, the review list, CSV export through the file picker, leaving
  batch mode with a non-empty list, and how it behaves with several codes in view and with a still phone.
* **New Create types** (new): location, event (date and time pickers), SEPA payment and crypto. Scan each result with
  Mira itself and with a banking / wallet / maps / calendar app.
* **History CSV export** (new): open the file in a spreadsheet app.
* **TalkBack** (new): a docked code is announced; the batch tray announces each new code.
* Italian strings: reviewed by the developer.
