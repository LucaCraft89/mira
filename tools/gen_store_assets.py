#!/usr/bin/env python3
"""Generates the store icon and feature graphic from the same glyph as the launcher icon
(app/src/main/res/drawable/ic_launcher_foreground.xml). Usage: gen_store_assets.py"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
BLUE = (0x3D, 0x5A, 0xFE)
WHITE = (255, 255, 255)

# Glyph geometry in the 108-unit adaptive-icon viewport (must match ic_launcher_foreground.xml).
FINDERS = [(30, 30), (60, 30), (30, 60)]
MODULES = [(60, 60), (72, 60), (66, 66), (60, 72), (72, 72)]


def draw_glyph(d: ImageDraw.ImageDraw, ox: float, oy: float, unit: float, color=WHITE, bg=BLUE) -> None:
    def rect(x, y, w, h, c):
        d.rectangle([ox + x * unit, oy + y * unit, ox + (x + w) * unit - 1, oy + (y + h) * unit - 1], fill=c)
    for (x, y) in FINDERS:
        rect(x, y, 18, 18, color)
        rect(x + 3, y + 3, 12, 12, bg)
        rect(x + 6, y + 6, 6, 6, color)
    for (x, y) in MODULES:
        rect(x, y, 5, 5, color)


def icon(size: int = 512) -> Image.Image:
    img = Image.new("RGB", (size, size), BLUE)
    d = ImageDraw.Draw(img)
    unit = size / 108 * 1.0
    draw_glyph(d, 0, 0, unit)
    # Round the corners like a store tile.
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, size - 1, size - 1], radius=size // 5, fill=255)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


def feature(w: int = 1024, h: int = 500) -> Image.Image:
    img = Image.new("RGB", (w, h), BLUE)
    d = ImageDraw.Draw(img)
    for y in range(h):  # soft vertical gradient
        t = y / h
        d.line([(0, y), (w, y)], fill=(int(0x3D * (1 - 0.35 * t)), int(0x5A * (1 - 0.35 * t)), int(0xFE * (1 - 0.25 * t))))
    unit = 5.6
    draw_glyph(d, 70 - 30 * unit, (h - 48 * unit) / 2 - 30 * unit, unit, WHITE, (0x33, 0x4A, 0xD6))
    bold = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
    reg = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
    d.text((380, 150), "Mira", font=ImageFont.truetype(bold, 120), fill=WHITE)
    d.text((386, 290), "QR & Barcode Scanner", font=ImageFont.truetype(reg, 44), fill=(225, 232, 255))
    d.text((386, 350), "Private. Offline. Open source.", font=ImageFont.truetype(reg, 30), fill=(190, 205, 255))
    return img


def wide(w: int, h: int, glyph_unit: float, title_size: int, tag_size: int, small_size: int) -> Image.Image:
    """README banner / social preview: glyph left, name and tagline right, same palette as the store graphic."""
    img = Image.new("RGB", (w, h), BLUE)
    d = ImageDraw.Draw(img)
    for y in range(h):
        t = y / h
        d.line([(0, y), (w, y)], fill=(int(0x3D * (1 - 0.35 * t)), int(0x5A * (1 - 0.35 * t)), int(0xFE * (1 - 0.25 * t))))
    gx = w * 0.08 - 30 * glyph_unit
    gy = (h - 48 * glyph_unit) / 2 - 30 * glyph_unit
    draw_glyph(d, gx, gy, glyph_unit, WHITE, (0x33, 0x4A, 0xD6))
    bold = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
    reg = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
    x = w * 0.08 + 48 * glyph_unit + w * 0.05
    d.text((x, h * 0.20), "Mira", font=ImageFont.truetype(bold, title_size), fill=WHITE)
    d.text((x + 6, h * 0.20 + title_size * 1.25), "QR & Barcode Scanner", font=ImageFont.truetype(reg, tag_size), fill=(225, 232, 255))
    d.text((x + 6, h * 0.20 + title_size * 1.25 + tag_size * 1.5), "Private. Offline. Open source.", font=ImageFont.truetype(reg, small_size), fill=(190, 205, 255))
    return img


def main() -> None:
    docs = ROOT / "docs" / "images"
    docs.mkdir(parents=True, exist_ok=True)
    wide(1280, 360, 5.2, 112, 40, 28).save(docs / "banner.png")
    wide(1280, 640, 8.6, 150, 52, 36).save(docs / "social-preview.png")
    for loc in ("en-US", "it-IT"):
        images = ROOT / "fastlane" / "metadata" / "android" / loc / "images"
        images.mkdir(parents=True, exist_ok=True)
        icon().save(images / "icon.png")
        feature().save(images / "featureGraphic.png")
    print("wrote store assets")


if __name__ == "__main__":
    main()
