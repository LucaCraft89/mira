# Things that cannot be verified without a device

1. **Corner position space.** `PositionMapper` assumes zxing-cpp returns corner positions in the *cropped, rotated-upright* image. Check: point the camera at a QR in portrait and landscape; the outline must hug the code. If it is rotated/mirrored, change only `PositionMapper.toViewCorners`.
2. **ViewPort alignment.** Preview and analysis share one `ViewPort` (FILL_CENTER). The outline must stay aligned when the window is resized (split-screen, rotation).
3. **Auto-zoom feel.** Thresholds in `AutoZoomConfig`: confirm it does not fight the user or oscillate.
4. **Frame rate per pass.** Log `analyze()` time on a mid-range phone; if plain frames exceed ~60 ms drop to 720p for the invert/rotate passes only.
5. **Lens comparison.** Run the printed fixture set (or `tools/gen_fixtures.py` output shown on a second screen) against Lens and against Mira; record the two hit rates here.
6. **R8**: the release build must still decode (zxing-cpp JNI uses reflection on `Options`/`Result`).
