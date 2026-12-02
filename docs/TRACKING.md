# Tracking pipeline (how the outline sticks to a code)

Goal: the outline must look glued to the code while the phone moves, like an AR overlay. The camera delivers each
frame about **100 ms** after capture and decoding takes ~20 ms, so naive "draw where the last decode found it"
trails behind. Everything below exists to hide that delay.

## Data flow

```
camera frame (1080p, ~30 fps, ~100 ms old)
 ├─ analysis thread, every frame (~6 ms)
 │    downsample luma → estimate motion vs previous frame (vision)  ──┐
 │    gyro prediction for the same interval (seed + fallback)  ───────┤→ similarity → DeadReckoner moves every quad
 │    calibrate gyro against vision on sharp frames                    │
 └─ decode thread, whenever idle (~20 ms, ~25/s)
      zxing-cpp on a copied luma frame → result advanced through the motion that happened meanwhile
                                            ↓
                                     ScannerTracker (state machine: dock, events, per-code expiry, coasting)
                                            ↓
 preview frame (CameraX OverlayEffect) ← quads re-expressed in that frame's buffer, advanced from the analysis
                                          frame's capture time to the preview frame's capture time by the gyro
```

* **Vision** (`motion/MotionEstimator`): pyramidal Lucas-Kanade on an 8x6 patch grid, similarity fit with RANSAC.
  Fails on blur, flat scenes and displacements beyond ~40 px/frame unless seeded by a prior.
* **Gyro** (`inertial/*`): integrates angular velocity between any two timestamps and turns it into a pure-rotation
  homography. It cannot know translation or distance, so vision stays in charge; the gyro (a) seeds vision's search,
  (b) supplies the motion on frames where vision fails, and (c) bridges the small gap between the newest analysis
  frame and the preview frame being drawn.
* **Calibration** (`inertial/LagSearchCalibrator`): axis mapping and focal length are derived, but trusted only after
  they agree with vision. It learns the camera/gyro time offset (search -30..90 ms), per-axis signed gains and
  correlation. Calibrates on sharp frames only; promoted at |corr| ≥ 0.6, demoted after 10 clearly bad frames.
* **Coasting** (`ScannerTracker`): while motion is trusted an outline survives up to 1.2 s without a decode;
  the dock content is never affected by this.
* **In-frame drawing** (`overlay/*`, `CameraScannerController.drawOutlines`): the outline is painted into the preview
  buffer, so it cannot disagree with the image. Labels and the crosshair are still Compose and may trail slightly.

## Debug overlay (Settings → Developer → Tracking debug overlay)

Colours: **red** = last raw decode, **yellow** = after motion tracking, **green** = drawn in-frame, primary = Compose.
Chips: Motion, Prediction, Inertial, In-frame outline. Steppers: lead, display latency, spring stiffness, analysis
height, target fps. *Copy report* puts everything on the clipboard.

How to read a report:

| Line | Healthy | Meaning when off |
|---|---|---|
| analysis fps | ≈ target fps (30) | well below it (e.g. 15) = the camera lowered its frame rate, usually dim light; Mira now pins the 30 fps range, "fps range" in the report shows what was requested |
| frame age | ~100 ms, "known" | the camera pipeline delay; not fixable in software (60 fps is not offered by this phone) |
| analysis ms | < 15 | CPU pressure |
| motion ok / via gyro | high / small | high "via gyro" = vision failing (blur, flat scene) |
| inertial state | `active` | `unreliable`: gyro disagrees with vision; `calibrating`: not enough motion yet |
| gyro corr / raw gain | corr ≥ 0.6, gain 0.5–2 | a gain far from 1 or negative: model/sign/timing error (negative gains are learned, not rejected) |
| gyro lag | 0–30 ms | learned camera-vs-gyro timestamp offset |
| re-sync error | avg < 5 px | drift between dead reckoning and each fresh decode; large max values = a lost track recovered by a decode |

## Known limits / open items

* Gains consistently below 1 (field: x 0.8, y 0.55–0.6 during fast swings, ~1.0 when slow) suggest vision
  under-measures, or rolling shutter / blur bias, at speed. Using learned gains on fast frames may under-predict.
* Re-sync spikes of several hundred px still occur on violent swings that blur the code for > 1 s.
* The front camera has no inertial support (mirrored axes not modelled).
* Calibration restarts every launch (not persisted yet).
