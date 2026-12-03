# Tracking pipeline (how the outline sticks to a code)

Goal: the outline must look glued to the code while the phone moves, like an AR overlay. Camera frames reach the app
some time after capture, and a decode takes tens of ms, so "draw where the last decode found it" trails behind. The
pipeline below tracks every frame and uses timestamps to draw each quad where the code is *in the frame being shown*.

## Data flow

```
camera (analysis stream capped to the "max analysis height", 16:9 preferred; preview at its own size)
 ├─ analysis thread, every frame
 │    copy the view-port crop once (it also becomes the decode buffer; no second copy)
 │    box-downsample in sensor orientation, then rotate → upright tracking image, short edge ≈ 320 px
 │    TrackingEngine.onFrame
 │      1. apply decodes that finished since the last frame (re-anchor them, see below)
 │      2. global motion: pyramidal Lucas-Kanade on ~48 cells → RANSAC similarity (seeded by gyro or velocity)
 │      3. per-code refinement: a 4x4 grid inside each quad measures its motion *relative* to the global one;
 │         codes that keep deviating (parallax, moved by hand) switch to their own motion, with hysteresis
 │      4. fallback when vision fails: gyro model → coast (decaying velocity) → hold
 │      5. learn the gyro model from confident vision frames
 │    → ScannerTracker (dock, events, per-code expiry) and a MotionHint for the Compose layer
 └─ decode thread, whenever idle
      zxing-cpp on the crop of frame N → queued; the engine re-anchors the result on the current frame by replaying
      each track's per-frame steps recorded since frame N (64-frame history)
                                            ↓
 preview frame (CameraX OverlayEffect): engine.quadsAt(preview timestamp) — exact frame, interpolated between two
 analysed frames, or extrapolated ≤ 100 ms — then upright → analysis buffer → sensor → preview buffer
```

* **Resolution cap** (`decode/AnalysisSizes`, `CameraScannerController.analysisResolution`): CameraX treats a target
  size as a preference and its default 4:3 strategy served 3264x2448 on a Xiaomi 22101316UG, making each decode
  ~110 ms and the frame age > 300 ms. The selector now prefers 16:9 and *filters* candidates to the cap.
* **Vision** (`track/LucasKanade`, `track/MotionEstimators`, `track/SimilarityFit`): inverse-compositional LK on a
  2x2 box pyramid, best-of-3x3 corner per cell (Shi-Tomasi), deterministic pair-RANSAC + least squares. Retried
  without a prior when a seeded attempt fails.
* **Gyro model** (`inertial/GyroMotionModel`): no hand-derived axis mapping or focal length. It learns a 3x3 matrix
  from integrated angular velocity to image motion `(dx/(W·zoom), dy/(W·zoom), dθ)` by forgetting least squares,
  one fit per candidate lag (-40..80 ms, 10 ms steps); the lag with the lowest out-of-sample error wins (switching
  needs a 20% improvement). Trusted at R² ≥ 0.75 on ≥ 15 samples, dropped below 0.5. Reset on display rotation.
  Signs, axis swaps and a mirrored camera are learned rather than assumed; the front camera still runs without it.
* **Compose layer** (`ArOverlay`, `debug/Prediction`): labels and the fallback outline extrapolate to the *preview
  frame on screen* (`now - validAt - displayAge + lead`, clamped to 0..150 ms), not to "now". The old code predicted
  to "now", i.e. ~300 ms ahead of the image on the report above.
* **Coasting** (`ScannerTracker`): while motion is trusted an outline survives up to 1.2 s without a decode; the dock
  content is never affected by this.

## Testing

`core/scanner/src/test/.../sim` renders a textured scene with QR-like codes into a padded sensor-orientation luma
plane (real crop + rotation), with start-of-exposure timestamps, motion blur, noise, a 90 ms fake decoder that fails
on fast motion, and a synthetic 400 Hz gyro with a hidden axis mapping and a 20 ms lag. `TrackingScenariosTest` runs
static, slow/fast pan, shake, rotate+zoom, parallax, a code moved by hand, a blurred swing, a 0.5 s vision washout
and two codes, and asserts mean/max corner error both on analysed frames and at preview timestamps. Unit tests cover
each stage (`track/*`, `inertial/*`, `decode/AnalysisSizesTest`, `debug/*`).

```bash
./gradlew :core:scanner:testDebugUnitTest
```

## Debug overlay (Settings → Developer → Tracking debug overlay)

Colours: **red** = last raw decode, **yellow** = tracked now, **green** = drawn in-frame, primary = Compose.
Chips: Motion, Prediction, Inertial, In-frame outline. Steppers: lead, spring stiffness, max analysis height, target
fps. *Copy report* puts everything on the clipboard.

| Line | Healthy | Meaning when off |
|---|---|---|
| analysis resolution | ≤ the max analysis height | larger = the cap did not apply; decode and frame age will suffer |
| analysis fps | ≈ target fps | well below = the camera lowered its rate (dim light) or the analyzer is too slow |
| analysis ms / prep / tracking | < 8 / < 2 / < 5 | CPU pressure |
| frame age | ~100 ms, "known" | the camera pipeline delay; 60 fps halves it where offered |
| decode ms, decode latency | < 40, < 150 | slow decodes = large analysis frames or a slow phone |
| moved by | vision high | gyro share = vision failing (blur, flat scene); coast = neither worked |
| own-motion codes | 0 unless a code really moves | stuck above 0 on a static scene = refinement noise |
| preview vs analysis | about 0 to -40 ms | how far the shown frame trails the newest analysed one |
| gyro | `active` after a few moves | `learning`: not yet trusted (needs motion); `off (front camera)` is expected |
| gyro fit R² | ≥ 0.75 | low = the gyro does not explain image motion (e.g. moving scene) |
| gyro lag | 0–40 ms | learned camera-vs-gyro timestamp offset |
| re-sync error | avg < 5 px | tracking drift found by each fresh decode |

## Known limits / open items

* Not yet validated on a device after the rewrite; every number above comes from the simulator.
* The gyro model restarts every launch (not persisted).
* Codes that leave the tracking image keep the last motion only through coasting.
