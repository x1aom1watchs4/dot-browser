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
    " .,!?;:()[]{}<>+-=*/\\_@#$%&'\"№…—–⌫"
)
FONT_CANDIDATES = [
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
    "/usr/share/fonts/truetype/liberation2/LiberationSans-Bold.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
]
font_path = next((p for p in FONT_CANDIDATES if Path(p).exists()), None)
if not font_path:
    raise SystemExit("No Cyrillic-capable TTF font found")
for folder in (WATCH, ANDROID):
    folder.mkdir(parents=True, exist_ok=True)

def render(ch):
    image = Image.new("RGBA", (40, 48), (0, 0, 0, 0))
    if ch == " ":
        return image
    draw = ImageDraw.Draw(image)
    size = 42
    font = ImageFont.truetype(font_path, size)
    box = draw.textbbox((0, 0), ch, font=font, stroke_width=0)
    while (box[2] - box[0] > 36 or box[3] - box[1] > 44) and size > 12:
        size -= 1
        font = ImageFont.truetype(font_path, size)
        box = draw.textbbox((0, 0), ch, font=font, stroke_width=0)
    x = (40 - (box[2] - box[0])) // 2 - box[0]
    y = (48 - (box[3] - box[1])) // 2 - box[1]
    draw.text((x, y), ch, font=font, fill=(255, 255, 255, 255))
    return image

chars = set(CHARS) | {"?"}
for ch in chars:
    name = f"{ord(ch):04X}.png"
    image = render(ch)
    image.save(WATCH / name, optimize=True)
    image.save(ANDROID / name, optimize=True)
print(f"Generated {len(chars)} solid PNG glyphs.")
