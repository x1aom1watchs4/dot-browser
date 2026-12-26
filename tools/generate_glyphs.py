#!/usr/bin/env python3
"""Generate baseline-aligned, tightly cropped PNG glyphs for the round watch UI."""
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
    " .,!?;:()[]{}<>+-=*/\\_@#$%&'\\"№…—–⌫‹›"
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
    scale = 4
    height = 56
    font = ImageFont.truetype(font_path, 48 * scale)
    if ch == " ":
        return Image.new("RGBA", (18, height, scale * 4), (0, 0, 0, 0))
    probe = Image.new("RGBA", (256, height * scale), (0, 0, 0, 0))
    draw = ImageDraw.Draw(probe)
    box = draw.textbbox((0, 0), ch, font=font, anchor="ls")
    advance = max(1, int(round(font.getlength(ch))))
    pad = 3 * scale
    width = advance + pad * 2
    image = Image.new("RGBA", (width, height * scale), (0, 0, 0, 0))
    x = pad - box[0]
    baseline = 44 * scale
    y = baseline - box[1]
    ImageDraw.Draw(image).text((x, y), ch, font=font, fill=(255, 255, 255, 255), anchor="ls")
    return image.resize((max(1, round(width / scale)), height), Image.Resampling.LANCZOS)

chars = set(CHARS) | {"?"}
for ch in chars:
    name = f"{ord(ch):04X}.png"
    image = render(ch)
    image.save(WATCH / name, optimize=True)
    image.save(ANDROID / name, optimize=True)
print(f"Generated {len(chars)} baseline-aligned proportional glyphs.")
