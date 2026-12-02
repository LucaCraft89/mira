#!/usr/bin/env python3
"""Stages the 'camera view' backdrops used for the store screenshots (the real app UI is rendered over them on the JVM,
see StoreScreenshots.kt). Each scene has real, decodable QR codes on cards; the exact corner coordinates of every code
are written to scenes.json so the tracking outline lands on the code. Deterministic. Needs: pip install qrcode pillow numpy."""
import json, math, random
from pathlib import Path
import numpy as np, qrcode
from qrcode.constants import ERROR_CORRECT_M
from PIL import Image, ImageDraw, ImageFilter

W, H = 1080, 2400
OUT = Path(__file__).resolve().parent.parent / "app/src/test/resources/screenshots"


def backdrop(seed: int, tint) -> Image.Image:
    rnd = random.Random(seed)
    y = np.linspace(0, 1, H)[:, None]
    base = np.zeros((H, W, 3), np.float32)
    for c in range(3):
        base[:, :, c] = (tint[0][c] * (1 - y) + tint[1][c] * y)
    img = Image.fromarray(base.astype(np.uint8))
    d = ImageDraw.Draw(img, "RGBA")
    for _ in range(26):  # soft out-of-focus shapes
        r = rnd.randint(60, 220)
        x, yy = rnd.randint(0, W), rnd.randint(0, H)
        col = tuple(min(255, int(v * rnd.uniform(0.7, 1.5))) for v in tint[0]) + (rnd.randint(18, 46),)
        d.ellipse([x - r, yy - r, x + r, yy + r], fill=col)
    img = img.filter(ImageFilter.GaussianBlur(38))
    noise = np.random.default_rng(seed).normal(0, 4.5, (H, W, 1))
    arr = np.clip(np.asarray(img).astype(np.float32) + noise, 0, 255).astype(np.uint8)
    # vignette
    yy, xx = np.mgrid[0:H, 0:W]
    v = 1 - 0.28 * (((xx - W / 2) / (W / 2)) ** 2 + ((yy - H / 2) / (H / 2)) ** 2)
    return Image.fromarray((arr * np.clip(v, 0.6, 1)[:, :, None]).astype(np.uint8))


def card(img: Image.Image, text: str, centre, module_px: float, angle_deg: float, quiet=4):
    """Pastes a white card with a QR; returns the 4 corners (TL, TR, BR, BL) of the code's module area in image px."""
    qr = qrcode.QRCode(error_correction=ERROR_CORRECT_M, border=0, box_size=1)
    qr.add_data(text); qr.make(fit=True)
    n = len(qr.get_matrix())
    size = int(round(n * module_px))
    code = qr.make_image(fill_color="#101418", back_color="white").convert("RGB").resize((size, size), Image.NEAREST)
    pad = int(round(quiet * module_px))
    cw = size + 2 * pad
    c = Image.new("RGBA", (cw, cw), (250, 250, 247, 255))
    c.paste(code, (pad, pad))
    shadow = Image.new("RGBA", (cw + 80, cw + 80), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle([40, 52, cw + 40, cw + 52], 18, fill=(0, 0, 0, 120))
    shadow = shadow.filter(ImageFilter.GaussianBlur(18))
    both = Image.new("RGBA", shadow.size, (0, 0, 0, 0))
    both.alpha_composite(shadow)
    both.alpha_composite(c, (40, 40))
    rot = both.rotate(-angle_deg, resample=Image.BICUBIC, expand=True)
    x0 = int(centre[0] - rot.width / 2); y0 = int(centre[1] - rot.height / 2)
    img.paste(rot, (x0, y0), rot)
    # Corner math: code module area inside `both` is [40+pad, 40+pad+size]; rotate about the centre of `both`.
    bx, by = both.width / 2, both.height / 2
    a = math.radians(angle_deg)
    pts = []
    for (px, py) in [(40 + pad, 40 + pad), (40 + pad + size, 40 + pad), (40 + pad + size, 40 + pad + size), (40 + pad, 40 + pad + size)]:
        dx, dy = px - bx, py - by
        rx = dx * math.cos(a) - dy * math.sin(a)
        ry = dx * math.sin(a) + dy * math.cos(a)
        pts.append([round(x0 + rot.width / 2 + rx, 1), round(y0 + rot.height / 2 + ry, 1)])
    return pts


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    scenes = {}
    # 1: one code, dark desk
    img = backdrop(1, ((38, 52, 70), (22, 28, 38)))
    pts = card(img, "https://github.com/LucaCraft89/mira", (540, 1010), 17.0, 5)
    img.convert("RGB").save(OUT / "scene_url.jpg", quality=88)
    scenes["scene_url"] = {"codes": [{"text": "https://github.com/LucaCraft89/mira", "format": "QRCode", "corners": pts}]}
    # 2: two codes, warm cafe table
    img = backdrop(2, ((74, 54, 44), (36, 26, 24)))
    p1 = card(img, "WIFI:T:WPA;S:Cafe Mira;P:mira-guest-2026;;", (400, 1030), 12.5, -6)
    p2 = card(img, "https://example.com/menu", (800, 1530), 9.0, 8)
    img.convert("RGB").save(OUT / "scene_multi.jpg", quality=88)
    scenes["scene_multi"] = {"codes": [
        {"text": "WIFI:T:WPA;S:Cafe Mira;P:mira-guest-2026;;", "format": "QRCode", "corners": p1},
        {"text": "https://example.com/menu", "format": "QRCode", "corners": p2},
    ]}
    # 3: a deceptive link on a poster-like green backdrop (shows the link-safety warnings)
    bad = "http://mybank.com@verify-login.example.net/secure"
    img = backdrop(3, ((30, 62, 52), (18, 34, 30)))
    p3 = card(img, bad, (540, 1010), 15.0, -4)
    img.convert("RGB").save(OUT / "scene_phish.jpg", quality=88)
    scenes["scene_phish"] = {"codes": [{"text": bad, "format": "QRCode", "corners": p3}]}
    (OUT / "scenes.json").write_text(json.dumps(scenes, indent=1))
    print("wrote", sorted(p.name for p in OUT.iterdir()))


if __name__ == "__main__":
    main()
