#!/usr/bin/env python3
"""Decode the fixture set with desktop zxing-cpp (same C++ core as the Android build) and report hit rates
per option set and per analysis resolution. Usage: eval_fixtures.py FIXTURE_DIR"""
import json, sys, time
from collections import defaultdict
from pathlib import Path
import cv2, zxingcpp

OPTS = {
    "default":            dict(try_rotate=False, try_invert=False, try_downscale=False),
    "harder(+rot,+inv)":  dict(try_rotate=True, try_invert=True, try_downscale=True),
    "pass0 plain":        dict(try_rotate=False, try_invert=False, try_downscale=True),
    "pass1 +invert":      dict(try_rotate=False, try_invert=True, try_downscale=True),
    "pass2 +rotate":      dict(try_rotate=True, try_invert=False, try_downscale=True),
}

def run(fixtures, d, opts, scale):
    ok = defaultdict(int); tot = defaultdict(int); ms = 0.0
    for f in fixtures:
        img = cv2.imread(str(d / f["file"]), cv2.IMREAD_GRAYSCALE)
        if scale != 1.0:
            img = cv2.resize(img, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
        t = time.perf_counter()
        res = zxingcpp.read_barcodes(img, **opts)
        ms += (time.perf_counter() - t) * 1000
        hit = any(r.text == f["text"] for r in res)
        ok[f["category"]] += hit; tot[f["category"]] += 1
    return ok, tot, ms / len(fixtures)

def main(d):
    d = Path(d); fixtures = json.loads((d / "manifest.json").read_text())
    cats = sorted({f["category"] for f in fixtures})
    print(f"{len(fixtures)} fixtures; categories: {', '.join(cats)}\n")
    for scale, label in ((1.0, "1080p (1920x1080)"), (2 / 3, "720p (1280x720)")):
        print(f"== {label}")
        for name, o in OPTS.items():
            ok, tot, ms = run(fixtures, d, o, scale)
            all_ok = sum(ok.values()); all_t = sum(tot.values())
            per = " ".join(f"{c}:{ok[c]}/{tot[c]}" for c in cats)
            print(f"{name:20s} {all_ok:3d}/{all_t} ({100*all_ok/all_t:4.1f}%)  {ms:5.1f} ms/frame | {per}")
        print()

if __name__ == "__main__":
    main(sys.argv[1])
