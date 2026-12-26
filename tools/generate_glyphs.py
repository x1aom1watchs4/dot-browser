#!/usr/bin/env python3
"""Generate readable 9x13 dot-matrix glyph PNGs for watch and Android."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
WATCH = ROOT / "watch/src/common/glyphs"
ANDROID = ROOT / "android/app/src/main/assets/glyphs"

CHARS = (
    "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ"
    "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    "0123456789"
    " .,!?;:()[]{}<>+-=*/\\_@#$%&'\"№…—–"
)

FONT_CANDIDATES = [
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
    "/usr/share/fonts/truetype/liberation2/LiberationSans-Bold.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
]
font_path = next((p for p in FONT_CANDIDATES if Path(p).exists()), None)
if not font_path:
    raise SystemExit("No Cyrillic-capable TTF font found")

# A 9x13 matrix gives letters enough structure to remain recognizable.
COLS, ROWS = 9, 13
# Wider cell spacing and smaller round pixels keep adjacent dots distinct.
CELL_W, CELL_H = 4.0, 3.5
OUT_W, OUT_H = 40, 48
SUPERSAMPLE = 12
font = ImageFont.truetype(font_path, 120)

for folder in (WATCH, ANDROID):
    folder.mkdir(parents=True, exist_ok=True)

def glyph_name(ch):
    return f"{ord(ch):04X}.png"

def render(ch):
    out = Image.new("RGBA", (OUT_W, OUT_H), (0, 0, 0, 0))
    if ch == " ":
        return out

    mask = Image.new("L", (COLS * SUPERSAMPLE, ROWS * SUPERSAMPLE), 0)
    draw = ImageDraw.Draw(mask)
    bbox = draw.textbbox((0, 0), ch, font=font, stroke_width=0)
    text_w, text_h = bbox[2] - bbox[0], bbox[3] - bbox[1]
    scale = min(
        (COLS * SUPERSAMPLE - 2 * SUPERSAMPLE) / max(1, text_w),
        (ROWS * SUPERSAMPLE - 2 * SUPERSAMPLE) / max(1, text_h),
    )
    scaled_font = ImageFont.truetype(font_path, max(1, int(120 * scale)))
    bbox = draw.textbbox((0, 0), ch, font=scaled_font, stroke_width=0)
    text_w, text_h = bbox[2] - bbox[0], bbox[3] - bbox[1]
    x = (mask.width - text_w) // 2 - bbox[0]
    y = (mask.height - text_h) // 2 - bbox[1]
    draw.text((x, y), ch, fill=255, font=scaled_font)

    sampled = mask.resize((COLS, ROWS), Image.Resampling.LANCZOS)
    pixels = ImageDraw.Draw(out)
    for row in range(ROWS):
        for col in range(COLS):
            if sampled.getpixel((col, row)) >= 72:
                cx = 2.0 + col * CELL_W
                cy = 2.0 + row * CELL_H
                radius = 1.05
                pixels.ellipse(
                    (cx - radius, cy - radius, cx + radius, cy + radius),
                    fill=(255, 255, 255, 255),
                )
    return out

# Include '?' as the mandatory replacement for unsupported characters.
for ch in set(CHARS) | {"?"}:
    image = render(ch)
    name = glyph_name(ch)
    image.save(WATCH / name, optimize=True)
    image.save(ANDROID / name, optimize=True)

print(f"Generated {len(set(CHARS) | {'?'})} readable 9x13 dot-matrix glyphs.")
