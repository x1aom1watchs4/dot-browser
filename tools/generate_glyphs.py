#!/usr/bin/env python3
"""Generate compact dot-matrix glyph PNGs for the watch and Android UI."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
import shutil

ROOT = Path(__file__).resolve().parents[1]
WATCH = ROOT / "watch/src/common/glyphs"
ANDROID = ROOT / "android/app/src/main/assets/glyphs"
CHARS = (
    "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ"
    "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    "0123456789"
    " .,!?;:()[]{}<>+-=*/\\_@#$%&'\"№:…—–"
)
FONT_CANDIDATES = [
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
    "/usr/share/fonts/truetype/liberation2/LiberationSans-Regular.ttf",
]
font_path = next((p for p in FONT_CANDIDATES if Path(p).exists()), None)
if not font_path:
    raise SystemExit("No Cyrillic-capable TTF font found")
font = ImageFont.truetype(font_path, 15)

for folder in (WATCH, ANDROID):
    folder.mkdir(parents=True, exist_ok=True)

def glyph_name(ch):
    return f"{ord(ch):04X}.png"

def render(ch):
    if ch == " ":
        return Image.new("RGBA", (32, 40), (0, 0, 0, 0))
    src = Image.new("L", (32, 40), 0)
    d = ImageDraw.Draw(src)
    bbox = d.textbbox((0, 0), ch, font=font, stroke_width=0)
    w, h = bbox[2] - bbox[0], bbox[3] - bbox[1]
    d.text(((32 - w) / 2 - bbox[0], (40 - h) / 2 - bbox[1]), ch, fill=255, font=font)
    # Sample into a 7x9 grid and render each lit cell as an isolated dot.
    small = src.resize((7, 9), Image.Resampling.LANCZOS)
    out = Image.new("RGBA", (32, 40), (0, 0, 0, 0))
    od = ImageDraw.Draw(out)
    for y in range(9):
        for x in range(7):
            if small.getpixel((x, y)) >= 70:
                cx, cy = 4 + x * 4, 4 + y * 4
                od.ellipse((cx-1.25, cy-1.25, cx+1.25, cy+1.25), fill=(255,255,255,255))
    return out

unique = set(CHARS) | {"?"}
for ch in unique:
    image = render(ch)
    name = glyph_name(ch)
    image.save(WATCH / name, optimize=True)
    image.save(ANDROID / name, optimize=True)

# Unknown Unicode code points are mapped to the question-mark glyph at runtime.
print(f"Generated {len(unique)} dot glyphs in {WATCH} and {ANDROID}")
