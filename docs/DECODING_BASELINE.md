# Decoding baseline (desktop zxing-cpp, 78 synthetic hard fixtures)

Reproduce: `python3 tools/gen_fixtures.py OUT && python3 tools/eval_fixtures.py OUT`
(needs `pip install qrcode pillow numpy opencv-python-headless zxing-cpp`).
Same C++ core as the Android build; timings are desktop, expect roughly 3–5× slower on a phone.
This is the *floor* we must not regress below. The M1 gate itself (comparison with Lens) needs a device.

| Options (1080p frame) | Hit rate | ms/frame |
|---|---|---|
| zxing-cpp defaults | 71.8% | 12.6 |
| plain + downscale | 75.6% | 14.9 |
| + try-invert | **85.9%** | 20.3 |
| + try-rotate (no invert) | 75.6% | 32.2 |
| invert + rotate (everything) | 85.9% | 40.2 |

| Resolution (invert on) | Hit rate | tiny codes (3.5 / 5 / 7.5 % of short edge) |
|---|---|---|
| 1080p | 85.9% | 1/5, 4/5, 4/5 |
| 720p | 83.3% | 0/5, 0/5, 5/5 |

## Conclusions that shaped the code
- **720p was the wrong default**: a 5%-size code decodes 4/5 at 1080p and 0/5 at 720p.
- **try-invert** is the single biggest win (inverted: 0/5 → 5/5) for about +30% time.
- **try-rotate does nothing for QR** (rotated codes 12/12 without it) and doubles the time; it only matters for 1D codes, so it runs on every 4th frame.
- zxing-cpp returns **no result at all** for QR symbols it can find but not decode, so "detected but undecodable" cannot drive auto-zoom. Auto-zoom keys off small *decoded* codes instead.
- Remaining failures are dense payloads (vCard) at ≤ 3.5% size and the harshest blur/noise combos: candidates for a higher-resolution analysis pass or zoom, to be judged against Lens on a device.
