# Mira — Project Spec
Store title: **Mira - QR** · Package: `io.github.lucacraft89.mira` · Repo: `LucaCraft89/mira`

Open-source Android QR/barcode scanner. Lens-like robust scanning and an AR-style overlay, Material 3 Expressive UI, no bloat, no image-search fallback, private history.

---

## 0. Principles
- **One job done well:** scan → read → act. Never fall back to image search or "visual results".
- **Zero proprietary deps:** no Google Play Services, no ML Kit, no Firebase, no analytics. Open-source Maven dependencies (including prebuilt native libs) are fine. F-Droid is **not** a target.
- **Offline:** no `INTERNET` permission. Generated QR codes, history and link checks are all local.
- **Sensitive by default:** secrets never touch disk unless needed, and are masked when they do.

---

## 1. Tech stack
| Area | Choice |
|---|---|
| Language | Kotlin 2.2+ |
| UI | Jetpack Compose, BOM `2026.11.01`, Material 3 `1.5.0` (Expressive theme, `MotionScheme.expressive()`, dynamic color) |
| Shapes / morph | `androidx.graphics:graphics-shapes` |
| Camera | CameraX 1.5+ (`camera-camera2`, `camera-lifecycle`, `camera-compose` viewfinder) |
| Decoder | `io.github.zxing-cpp:android:3.1.1` (also used to verify generated QRs) |
| QR generation | zxing encoder → custom Compose/Canvas renderer (needed for the full style editor and for SVG export) |
| Persistence | Room + SQLCipher (`net.zetetic:sqlcipher-android`), key wrapped by an **auth-bound** Android Keystore key (see §4) |
| Preferences | DataStore (Preferences) |
| Biometrics | `androidx.biometric` |
| Navigation | Navigation 3 |
| Browser | `androidx.browser` (Custom Tabs, optional mode) |
| DI | Manual `AppContainer`. No Koin, no Hilt. |
| Build | AGP latest stable, version catalog, R8 full mode. Deterministic where free; bit-for-bit reproducibility is nice-to-have, not a gate |

**minSdk 30 (Android 11) · targetSdk 37 · compileSdk 37.2 (Compose 1.13 requires 37.1+) · Portrait-first, but landscape and resizable windows fully supported** (targetSdk 36+ ignores orientation locks on large screens anyway). Layouts adapt: in landscape the dock moves to a side rail, the toolbar stays on top, and overlay coordinates follow rotation via the CameraX coordinate transformer.

Permissions: `CAMERA`, `VIBRATE`, `USE_BIOMETRIC`. Wi-Fi connect goes through system intents, so no Wi-Fi permissions. No storage permission (use the Photo Picker and SAF).

---

## 2. Scanner (home screen)

### Layout (portrait)
```
┌───────────────────────────────┐
│ [ History | Create | ⚙ ]      │ ← floating toolbar at the top (M3 Expressive)
│                               │
│        ┌─────────┐            │
│        │  QR     │ ← morphing outline + small domain label (AR)
│        └─────────┘            │
│                    [⚡][⟲][🖼] │ ← flash, camera switch, gallery
│  ───────●───────  zoom        │ ← expressive zoom slider (+ pinch on preview)
│ ┌───────────────────────────┐ │
│ │ instagram.com             │ │ ← bottom dock, sticky
│ │ /p/xyz…  (full, smaller)  │ │
│ │ [ OPEN ]  ⧉  ⤴  ✕         │ │ ← Open (big), Copy, Share, Dismiss
│ └───────────────────────────┘ │   long-press dock = More menu
└───────────────────────────────┘
```

### Overlay state machine
| State | Behaviour |
|---|---|
| `Idle` | Only the viewfinder. Dock hidden. |
| `Tracking(code)` | Outline + label follow the code's corner points (zxing-cpp `position`), with spring smoothing. Dock shows this code. |
| `Lost` | No detection for ~300 ms: outline fades out, **the dock stays** with the last result. |
| `NewCode` | Detected text ≠ dock text: dock swaps content with a shape-morph animation and a **haptic tick**, and the scan is saved to history. |
| `SameCode` | The same code reappears: outline snaps back, no haptic, no new history entry. |
| `Multiple` | Each code gets its own outline + label. **The code closest to the frame centre** goes to the dock. Tapping another label moves it to the dock. |
| `Dismissed` | ✕ clears the dock. The same code only shows again after it has left the frame. |

- Keep the screen awake while the scanner is open.
- Haptic: `HapticFeedbackConstants.CONFIRM` on new codes only.
- Analysis (Lens-style robustness): `STRATEGY_KEEP_ONLY_LATEST`, **1080p default** YUV (measured: 720p decodes 0/5 small codes that 1080p decodes 4/5; see `docs/DECODING_BASELINE.md`), zxing-cpp with try-harder. try-invert runs on alternating frames, try-rotate (1D codes only) on every 4th. **Auto-zoom** (`CameraControl.setZoomRatio`) when a *decoded* code is small (< 8% of the short edge), backing off on user pinch (zxing-cpp returns nothing for undecodable QR symbols, so partial detections can't drive it). Map coordinates from the analysis frame to the viewfinder through a shared CameraX `ViewPort`.
- **Tracking:** outlines are tracked between decodes (per-frame vision + gyro, drawn inside the preview frame with CameraX `OverlayEffect`) so they stay glued to the code; see `docs/TRACKING.md`.
- Tracker thresholds: `Lost` after ~300 ms; a dismissed code re-arms only after it has been absent ≥ 1 s; in `Multiple`, the dock only switches when another code is ≥ 20% closer to the frame centre (hysteresis). A → B → A counts as a new scan (haptic + history bump).
- **`FIDO:/` codes skip the dock entirely:** fire `ACTION_VIEW` straight away and never store them. If no handler exists (no Play Services / passkey provider), show a one-line snackbar: "No passkey handler on this device".

### Controls
- Flash toggle, camera switch, gallery (Photo Picker → decode), zoom slider + pinch, tap-to-focus.

### Open action
- Default: `ACTION_VIEW` (App Links open Instagram/YouTube/etc. natively).
- Settings toggle: "Open links in Custom Tab".

---

## 3. Content types
Formats read: **all formats zxing-cpp supports** (QR, Micro QR, rMQR, Data Matrix, Aztec, PDF417, EAN/UPC, Code 39/93/128, ITF, Codabar, DataBar…). Barcodes show only the number: no product lookup.

| Type | Detection | Dock main button | Extras | History |
|---|---|---|---|---|
| URL | http/https (other schemes: warn; `intent:`, `file:`, `content:` blocked) | **Open** | social icon by host | ✅ |
| Wi-Fi | `WIFI:` | **Connect** (`Settings.ACTION_WIFI_ADD_NETWORKS`; WEP unsupported by the API → show "copy password" fallback) | SSID shown; password `••••` until tapped; copy password | ✅ password masked + encrypted |
| Contact | `BEGIN:VCARD`, `MECARD:` | **Add contact** | | ✅ |
| Calendar | `BEGIN:VEVENT` | **Add to calendar** | | ✅ |
| Phone / SMS / Email | `tel:`, `sms:`/`SMSTO:`, `mailto:`/`MATMSG:` | **Call / Message / Email** | | ✅ |
| Geo | `geo:` | **Open map** | | ✅ |
| Payment | EPC/SEPA GiroCode (`BCD`), `bitcoin:` / `ethereum:` etc. | **Pay with…** (hand off) | IBAN, beneficiary and amount shown clearly | ✅ |
| 2FA | `otpauth://` | **Add to authenticator** (message if no authenticator installed) | content masked in the dock | ❌ **never** |
| Passkey | `FIDO:/` | auto-handoff, no dock | | ❌ **never** |
| Plain text | anything else | **Copy** | expandable if long | ✅ |
| Barcode | 1D formats | **Copy** | format label | ✅ |

### Link safety: warn, never block (except `intent:`, `file:`, `content:`)
Never use `Intent.parseUri`. Look-alike/punycode detection uses the platform's ICU `SpoofChecker` + `IDNA` (no bundled confusables table).
Show the registrable domain (eTLD+1) large and the full URL small. Use warning colour + label for:
- punycode / mixed-script look-alike domains
- raw IP hosts
- `http://` (no TLS)
- known URL shorteners (bundled offline list)
- userinfo tricks (`https://google.com@evil.tld`)

The public suffix list is bundled offline and updated with app releases.

### Batch mode
A **Single | Batch** switch under the toolbar. In batch mode the dock is replaced by a tray (count, last code, "View list", "Exit") and every code that has been in view for 400 ms (no gap over 500 ms, so one misread frame is never taken) is added to an in-memory list in scan order. A code that stays in view is taken once; with "Count repeats" on, one that left for 1.5 s and returns is counted again. One-time-password and passkey codes are never listed. Each new code is also written to the encrypted history, which is the only place a batch survives the app being killed. The list screen offers copy, share, CSV (`content,type,format,count,first_scanned_utc`, same formula guard as the history CSV) and clear; leaving batch mode with a non-empty list asks first.

---

## 4. History
- **Saved:** every new code that reaches the dock, deduplicated (same content = timestamp bumped). Created codes too, tagged `Created`.
- **Never saved:** `FIDO:/`, `otpauth://`.
- **Storage:** Room on SQLCipher. The DB key is random, wrapped by an Android Keystore key that **requires user authentication** (biometric or device credential).
- **Access:** unlocking (BiometricPrompt + `CryptoObject`) unwraps the DB key into memory; it is zeroed and the DB closed when the app goes to background or the screen turns off ("until background"). The lock is on by default; turning it off re-wraps the key without auth-binding (requires a successful auth first).
- **Writes while locked:** new scans are encrypted with an RSA public key (no auth needed) and appended to a small *pending log*; the private key is auth-bound. The next unlock decrypts and merges the log into the DB, so nothing is lost if the process dies. Wi-Fi passwords and other sensitive fields are never indexed in FTS.
- **Wi-Fi passwords:** masked in the list and detail until tapped (the biometric lock already covers access).
- **Retention:** kept forever; swipe to delete, "Clear all" with confirmation.
- **Features:** full-text search (FTS4), pin/favourite (pinned on top), rename + notes, grouped by day.
- **Export/import:** JSON via SAF, **password-encrypted** (AES-GCM; key via PBKDF2-HMAC-SHA256, ≥ 600k iterations; random salt and nonce; versioned header). Plain export is offered only behind an explicit "unencrypted, contains Wi-Fi passwords" warning.
- **CSV export** for spreadsheets (UTF-8 with BOM, RFC 4180). Unencrypted, so it sits behind the same warning as the plain JSON export. Cells starting with `= + - @` are prefixed with an apostrophe so a spreadsheet never runs scanned text as a formula. Not importable.
- Detail view: content, type, date, actions (same as dock), "Show as QR".

---

## 5. Create
Types: URL, text, Wi-Fi (SSID / password / WPA2-WPA3-WEP-none / hidden), contact (vCard), email, SMS, phone, location
(`geo:`), calendar event (`VEVENT`, floating local time), SEPA payment (EPC / GiroCode v002, IBAN checksum checked) and
crypto (BIP21-style URI; Ethereum address only, because its amount unit is wei). Every payload is read back by the
scanner's own parser in the unit tests.

### Style editor (full)
- Foreground/background colour (Material You presets + custom picker), gradients
- Dot shape (square, rounded, circle, diamond…), eye frame and eye ball shapes, separately
- Center logo (pick an image via Photo Picker), with logo size and padding
- Quiet-zone margin, error-correction level (auto-raised to H when a logo is used)
- **Scannability guard:** after every edit, render → decode with zxing-cpp → show ✅ or ⚠ "won't scan reliably" (plus a contrast-ratio check)
- Save style presets

### Output
- Fullscreen display (brightness raised to max while shown)
- Export **PNG** (chosen resolution) and **SVG** via SAF / share sheet
- Saved to history as `Created`

---

## 6. Android integration
| Entry | Behaviour |
|---|---|
| Share text/URL (`ACTION_SEND text/plain`) | Opens a **fullscreen QR straight away** (brightness up) with Save / Share / Edit-style |
| Share image (`ACTION_SEND image/*`) | Decodes the QR(s) in the image → same dock UI over the image |
| Quick Settings tile | Opens the scanner |
| Launcher shortcuts | Scan · Create · History |
| Predictive back, edge-to-edge, themed icon | ✅ |

---

## 7. Settings (short)
- Open links: default handler / Custom Tab
- Haptics on/off
- History: biometric lock on/off · pause history · clear all · export/import
- Languages (per-app language picker; EN + IT at launch)
- About / licenses (OSS notices)

---

## 8. Project
- **License:** GPL-3.0-or-later
- **Distribution:** GitHub Releases (signed APK, Obtainium-friendly), IzzyOnDroid and Google Play (same signing key). F-Droid dropped.
- **Languages:** English + Italian; Weblate later
- **Name:** Mira (Italian for "aim/sight"). Display name "Mira", store title "Mira - QR"
- **CI:** GitHub Actions: lint, unit tests, build release, attach APK to tag

### Module layout
```
app/                → MainActivity, navigation, DI container, share/tile entry points
  └ packages: scan (screen, overlay, dock) · history · create · settings   (split into modules only if they grow)
core/scanner/       → CameraX pipeline, zxing-cpp wrapper, coordinate mapping, tracker/state machine
core/parser/        → content type parsers (Wi-Fi, vCard, VEVENT, EPC, otpauth, FIDO, URL safety)  [pure Kotlin/JVM]
core/data/          → Room + SQLCipher, keystore, pending log, export/import crypto
core/qrgen/         → encoder + styled renderer + SVG writer + scannability check  [logic is pure Kotlin/JVM]
```

### Testing
- Parser unit tests: a corpus of real-world payloads (Wi-Fi escapes, vCard 2.1/3.0/4.0, EPC v1/v2, malformed input)
- URL-safety tests: punycode, userinfo, IPs, shorteners
- Instrumented test: decode a fixture set of hard QR images (tiny, angled, inverted, damaged); compare the hit rate against Lens manually

---

## 9. Milestones
1. **Scanner core:** CameraX + zxing-cpp + overlay state machine + dock + Open. *Gate: decoding quality comparable to Lens on the test set.*
2. **Content types + link safety**
3. **History:** encrypted DB, auth-bound key + pending log, biometric lock, search/pin/rename, exclusions (`FIDO:/`, `otpauth://`)
4. **Create + style editor + scannability guard + PNG/SVG**
5. **Integration:** share-in (text + image), QS tile, shortcuts, gallery scan
6. **Release:** export/import, EN+IT, store metadata, signed-release workflow, GitHub Releases + IzzyOnDroid

---

## 10. Implementation status (v0.1.0)

All six milestones are implemented. Differences from the plan above, and what is still open:

* **Distribution:** GitHub Releases (Obtainium), IzzyOnDroid and Google Play; F-Droid dropped (see §8).
* **Scanner:** analysis is 1080p, not 720p (measured, `docs/DECODING_BASELINE.md`); outlines are tracked between decodes with vision + gyroscope and drawn inside the preview frame (`docs/TRACKING.md`). A debug overlay (Settings → Developer) exposes the pipeline.
* **Picked images:** open in their own viewer (camera paused) with the same highlighting and selection, instead of showing over the live camera.
* **Link safety:** look-alike detection uses a JVM script-mixing check; the platform ICU `SpoofChecker` is not in the public SDK stubs.
* **Languages:** the per-app language picker opens the system per-app language screen (Android 13+); on Android 11-12 the app follows the system language. EN and IT.
* **UI:** the zoom slider is a standard Material 3 slider; the dock content morphs but the dock container does not.
* **Front camera:** works, without inertial tracking.
* **Crash reporting:** no upload; the last crash is shown on next launch with a Copy button.
* **Verification:** see `docs/VERIFY_ON_DEVICE.md` for what has and has not been run on a real device.

