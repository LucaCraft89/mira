#!/usr/bin/env python3
"""Generate the hard-QR fixture set used for the M1 decoding gate.

Each fixture simulates one 1920x1080 camera analysis frame containing a QR code under a specific
degradation. Output: <out>/<name>.png plus <out>/manifest.json with the expected text.
Deterministic (seeded). Usage: gen_fixtures.py OUT_DIR
"""
import json, math, random, sys
from pathlib import Path
import cv2, numpy as np, qrcode
from qrcode.constants import ERROR_CORRECT_L, ERROR_CORRECT_M, ERROR_CORRECT_Q, ERROR_CORRECT_H

W, H = 1920, 1080
PAYLOADS = {
    "url": "https://example.com/p/xyz",
    "longurl": "https://www.instagram.com/p/CxYzAbC123/?utm_source=ig_web_copy_link&igsh=MzRlODBiNWFlZA==",
    "wifi": "WIFI:T:WPA;S:Mira Guest;P:correct horse battery staple;;",
    "text": "Mira scans everything, even Ünïcödé — 日本語 ✓",
    "vcard": "BEGIN:VCARD\nVERSION:3.0\nN:Rossi;Luca;;;\nFN:Luca Rossi\nTEL:+390212345678\nEMAIL:luca@example.com\nORG:Mira\nEND:VCARD",
}

def make_qr(text, ec=ERROR_CORRECT_M, border=4):
    qr = qrcode.QRCode(error_correction=ec, border=border, box_size=10)
    qr.add_data(text); qr.make(fit=True)
    img = np.array(qr.make_image(fill_color="black", back_color="white").convert("L"))
    return img

def background(rng, kind="plain"):
    if kind == "plain":
        return np.full((H, W), 150, np.uint8)
    base = rng.integers(60, 200, (H // 40, W // 40), dtype=np.uint8)
    return cv2.resize(base, (W, H), interpolation=cv2.INTER_CUBIC)

def place(code, size_px, bg, angle=0.0, perspective=0.0, center=(W // 2, H // 2)):
    code = cv2.resize(code, (size_px, size_px), interpolation=cv2.INTER_AREA)
    s = size_px
    src = np.float32([[0, 0], [s, 0], [s, s], [0, s]])
    d = s * perspective
    dst = np.float32([[d, d * .4], [s - d * .2, 0], [s, s], [0, s - d * .3]])
    M = cv2.getPerspectiveTransform(src, dst)
    pad = int(s * 0.6)
    canvas = cv2.copyMakeBorder(code, pad, pad, pad, pad, cv2.BORDER_CONSTANT, value=255)
    M2 = M.copy()
    M2[:2, 2] += pad * 0.0
    warped = cv2.warpPerspective(canvas, np.eye(3), (canvas.shape[1], canvas.shape[0]))
    if perspective:
        big = cv2.copyMakeBorder(code, pad, pad, pad, pad, cv2.BORDER_CONSTANT, value=255)
        src2 = src + pad
        dst2 = dst + pad
        warped = cv2.warpPerspective(big, cv2.getPerspectiveTransform(src2, dst2), (big.shape[1], big.shape[0]), borderValue=255)
    if angle:
        R = cv2.getRotationMatrix2D((warped.shape[1] / 2, warped.shape[0] / 2), angle, 1.0)
        warped = cv2.warpAffine(warped, R, (warped.shape[1], warped.shape[0]), borderValue=255)
    out = bg.copy()
    h, w = warped.shape
    x0, y0 = center[0] - w // 2, center[1] - h // 2
    xs, ys = max(0, x0), max(0, y0)
    xe, ye = min(W, x0 + w), min(H, y0 + h)
    out[ys:ye, xs:xe] = warped[ys - y0:ye - y0, xs - x0:xe - x0]
    return out

def blur(img, sigma): return cv2.GaussianBlur(img, (0, 0), sigma)
def motion(img, k):
    kern = np.zeros((k, k), np.float32); kern[k // 2, :] = 1.0 / k
    return cv2.filter2D(img, -1, kern)
def noise(img, rng, sigma):
    n = rng.normal(0, sigma, img.shape)
    return np.clip(img.astype(np.float32) + n, 0, 255).astype(np.uint8)
def lowlight(img, gain): return (img.astype(np.float32) * gain).astype(np.uint8)
def lowcontrast(img): return (img.astype(np.float32) * 0.28 + 110).astype(np.uint8)
def glare(img, rng):
    yy, xx = np.mgrid[0:H, 0:W]
    cx, cy = W // 2 + rng.integers(-60, 60), H // 2 + rng.integers(-40, 40)
    g = np.exp(-(((xx - cx) ** 2 + (yy - cy) ** 2) / (2 * 120.0 ** 2))) * 255
    return np.clip(img.astype(np.float32) + g, 0, 255).astype(np.uint8)
def damage(code, rng, fraction):
    out = code.copy(); h, w = out.shape
    side = int(math.sqrt(fraction) * (h - 80))
    x = rng.integers(40, w - 40 - side); y = rng.integers(40, h - 40 - side)
    out[y:y + side, x:x + side] = 128
    return out

def main(out_dir):
    out = Path(out_dir); out.mkdir(parents=True, exist_ok=True)
    rng = np.random.default_rng(1234)
    manifest = []
    def emit(name, img, text, cat):
        cv2.imwrite(str(out / f"{name}.png"), img)
        manifest.append({"file": f"{name}.png", "text": text, "category": cat})

    codes = {k: make_qr(v) for k, v in PAYLOADS.items()}
    codes_h = {k: make_qr(v, ERROR_CORRECT_H) for k, v in PAYLOADS.items()}
    bg = background(rng)
    keys = list(PAYLOADS)

    for k in keys:  # baseline sanity
        emit(f"base_{k}", place(codes[k], 500, bg), PAYLOADS[k], "baseline")
    for k in keys:  # tiny: 3.5%..9% of short edge
        for frac in (0.035, 0.05, 0.075):
            emit(f"tiny_{k}_{int(frac*1000)}", place(codes[k], int(H * frac / 0.8), bg), PAYLOADS[k], "tiny")
    for k in keys[:3]:  # angled
        for persp in (0.12, 0.22, 0.32):
            emit(f"angled_{k}_{int(persp*100)}", place(codes[k], 360, bg, perspective=persp), PAYLOADS[k], "angled")
    for k in keys[:3]:  # rotated
        for ang in (15, 45, 90, 135):
            emit(f"rot_{k}_{ang}", place(codes[k], 400, bg, angle=ang), PAYLOADS[k], "rotated")
    for k in keys:  # inverted
        emit(f"inv_{k}", 255 - place(codes[k], 420, bg), PAYLOADS[k], "inverted")
    for k in keys:  # damaged (needs H)
        d = damage(codes_h[k], rng, 0.12)
        emit(f"dmg_{k}", place(d, 420, bg), PAYLOADS[k], "damaged")
    for k in keys[:3]:  # blur
        for s in (2.0, 3.5):
            emit(f"blur_{k}_{int(s*10)}", blur(place(codes[k], 380, bg), s), PAYLOADS[k], "blur")
        emit(f"motion_{k}", motion(place(codes[k], 380, bg), 15), PAYLOADS[k], "blur")
    for k in keys[:3]:  # noise / low light / low contrast / glare / busy bg
        emit(f"noise_{k}", noise(lowlight(place(codes[k], 380, bg), 0.45), rng, 14), PAYLOADS[k], "lowlight")
        emit(f"lowcon_{k}", lowcontrast(place(codes[k], 380, bg)), PAYLOADS[k], "lowcontrast")
        emit(f"glare_{k}", glare(place(codes[k], 380, bg), rng), PAYLOADS[k], "glare")
        emit(f"busy_{k}", place(codes[k], 380, background(rng, "busy")), PAYLOADS[k], "busy")
    for k in keys[:3]:  # worst case combos
        img = noise(blur(place(codes[k], 220, bg, angle=25, perspective=0.18), 1.6), rng, 9)
        emit(f"combo_{k}", img, PAYLOADS[k], "combo")
        img = 255 - noise(blur(place(codes[k], 260, bg, angle=70), 1.4), rng, 8)
        emit(f"combo_inv_{k}", img, PAYLOADS[k], "combo")
    (out / "manifest.json").write_text(json.dumps(manifest, indent=1, ensure_ascii=False))
    print(f"wrote {len(manifest)} fixtures to {out}")

if __name__ == "__main__":
    main(sys.argv[1])
