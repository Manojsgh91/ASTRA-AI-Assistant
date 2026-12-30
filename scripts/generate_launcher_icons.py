#!/usr/bin/env python3
"""Generate ASTRA + NOVA Android launcher icons from the project's original media."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageOps
import subprocess

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets"
RES = ROOT / "app/src/main/res"
WORK = ROOT / ".icon-work"
WORK.mkdir(exist_ok=True)

# ASTRA's source portrait is extracted directly from the original supplied video.
astra_frame = WORK / "astra_source.png"
video = ASSETS / "Manoj.mp4"
if video.exists():
    subprocess.run([
        "ffmpeg", "-y", "-loglevel", "error", "-ss", "1",
        "-i", str(video), "-frames:v", "1", str(astra_frame)
    ], check=True)
else:
    fallback = ASSETS / "file_00000000a34481f4a20ef9d94b73a098.png"
    if not fallback.exists():
        raise FileNotFoundError("ASTRA source video/image is missing")
    astra_frame = fallback

nova_file = ASSETS / "nova_avatar.png"
if not nova_file.exists():
    raise FileNotFoundError("NOVA portrait missing: app/src/main/assets/nova_avatar.png")

def load_portrait(path):
    im = Image.open(path)
    im = ImageOps.exif_transpose(im).convert("RGB")
    return im

def cover(im, size):
    w, h = size
    scale = max(w / im.width, h / im.height)
    nw, nh = round(im.width * scale), round(im.height * scale)
    im = im.resize((nw, nh), Image.Resampling.LANCZOS)
    x, y = (nw - w) // 2, (nh - h) // 2
    return im.crop((x, y, x + w, y + h))

CUSTOM_ICON = ASSETS / "astra_launcher_icon.jpg"

def make_icon(size, adaptive=False):
    source = Image.open(CUSTOM_ICON).convert("RGBA")
    if adaptive:
        canvas = Image.new("RGBA", (size, size), (8, 13, 42, 255))
        inner = source.resize((round(size * 0.76), round(size * 0.76)), Image.Resampling.LANCZOS)
        canvas.alpha_composite(inner, ((size-inner.width)//2, (size-inner.height)//2))
        return canvas
    return source.resize((size, size), Image.Resampling.LANCZOS)

if not CUSTOM_ICON.exists():
    raise FileNotFoundError("Custom ASTRA launcher icon missing: app/src/main/assets/astra_launcher_icon.jpg")

# Standard density icons, both regular and round launcher variants.
for density, px in [("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)]:
    folder = RES / f"mipmap-{density}"
    folder.mkdir(parents=True, exist_ok=True)
    icon = make_icon(px)
    icon.save(folder / "ic_launcher.png", optimize=True)
    icon.save(folder / "ic_launcher_round.png", optimize=True)

# Adaptive icon foreground and background.
drawable = RES / "drawable"
drawable.mkdir(parents=True, exist_ok=True)
make_icon(432, adaptive=True).save(drawable / "ic_launcher_foreground.png", optimize=True)
adaptive = RES / "mipmap-anydpi-v26"
adaptive.mkdir(parents=True, exist_ok=True)
(adaptive / "ic_launcher.xml").write_text(
    '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
    '    <background android:drawable="@color/ic_launcher_background" />\n'
    '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
    '</adaptive-icon>\n', encoding="utf-8")
(adaptive / "ic_launcher_round.xml").write_text(
    '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
    '    <background android:drawable="@color/ic_launcher_background" />\n'
    '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
    '</adaptive-icon>\n', encoding="utf-8")
values = RES / "values"
values.mkdir(parents=True, exist_ok=True)
color_file = values / "ic_launcher_colors.xml"
color_file.write_text(
    '<resources>\n    <color name="ic_launcher_background">#080D2A</color>\n</resources>\n',
    encoding="utf-8")
print("Generated ASTRA + NOVA launcher icons from original source media.")
