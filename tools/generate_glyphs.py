#!/usr/bin/env python3
"""Generate crisp, solid PNG character glyphs for the round watch UI."""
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
    " .,!?;:()[]{}<>+-=*/\\_@#$%&'\"№…—–⌫‹›"
)
FONT_CANDIDATES = [
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
    "/usr/share/fonts/truetype/liberation2/LiberationSans-Regular.ttf",
]
font_path = next((p for p in FONT_CANDIDATES if Path(p).exists()), None)
if not font_path:
    raise SystemExit("No Cyrillic-capable TTF font found")
for folder in (WATCH, ANDROID):
    folder.mkdir(parents=True, exist_ok=True)

def render(ch):
    # Render at 4x, then downsample once for clean small watch glyphs.
    width, height, scale = 48, 56, 4
    image = Image.new("RGBA", (width * scale, height * scale), (0, 0, 0, 0))
    if ch == " ":
        return image.resize((width, height), Image.Resampling.LANCZOS)
    draw = ImageDraw.Draw(image)
    size = 48 * scale
    font = ImageFont.truetype(font_path, size)
    box = draw.textbbox((0, 0), ch, font=font)
    while (box[2] - box[0] > 44 * scale or box[3] - box[1] > 50 * scale) and size > 20 * scale:
        size -= scale
        font = ImageFont.truetype(font_path, size)
        box = draw.textbbox((0, 0), ch, font=font)
    x = ((width * scale - (box[2] - box[0])) // 2) - box[0]
    y = ((height * scale - (box[3] - box[1])) // 2) - box[1]
    draw.text((x, y), ch, font=font, fill=(255, 255, 255, 255))
    return image.resize((width, height), Image.Resampling.LANCZOS)

chars = set(CHARS) | {"?"}
for ch in chars:
    name = f"{ord(ch):04X}.png"
    image = render(ch)
    image.save(WATCH / name, optimize=True)
    image.save(ANDROID / name, optimize=True)
print(f"Generated {len(chars)} solid PNG glyphs.")
