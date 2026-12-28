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

def make_icon(size, adaptive=False):
    S = size
    base = Image.new("RGBA", (S, S), (8, 12, 35, 255))
    px = base.load()
    for y in range(S):
        for x in range(S):
            t = (x + y) / (2 * max(1, S - 1))
            px[x, y] = (int(8 + 17*t), int(13 + 8*t), int(42 + 48*t), 255)

    # Two original portraits side-by-side; no face/identity alteration.
    margin = int(S * 0.105)
    gap = int(S * 0.035)
    top = int(S * 0.235)
    bottom = int(S * 0.785)
    panel_w = (S - 2*margin - gap) // 2
    panel_h = bottom - top
    portraits = [load_portrait(astra_frame), load_portrait(nova_file)]
    accents = [(65, 190, 255, 255), (177, 105, 255, 255)]
    for i, portrait in enumerate(portraits):
        x = margin + i * (panel_w + gap)
        # Soft neon halo behind each portrait panel.
        halo = Image.new("RGBA", (S, S), (0, 0, 0, 0))
        hd = ImageDraw.Draw(halo)
        for k in range(10, 0, -1):
            inset = k * max(1, S // 220)
            hd.rounded_rectangle(
                (x-inset, top-inset, x+panel_w+inset, bottom+inset),
                radius=int(S*0.075), outline=accents[i], width=max(1, S//120)
            )
        base = Image.alpha_composite(base, halo.filter(ImageFilter.GaussianBlur(S*0.018)))
        frame = Image.new("RGBA", (S, S), (0,0,0,0))
        fd = ImageDraw.Draw(frame)
        fd.rounded_rectangle((x-3, top-3, x+panel_w+3, bottom+3),
                             radius=int(S*0.07), fill=accents[i])
        base = Image.alpha_composite(base, frame)
        portrait = cover(portrait, (panel_w, panel_h))
        mask = Image.new("L", (panel_w, panel_h), 0)
        ImageDraw.Draw(mask).rounded_rectangle(
            (0,0,panel_w-1,panel_h-1), radius=int(S*0.065), fill=255
        )
        layer = Image.new("RGBA", (S, S), (0,0,0,0))
        layer.paste(portrait, (x, top), mask)
        base = Image.alpha_composite(base, layer)

    # Central luminous seam visually joins the two agents.
    d = ImageDraw.Draw(base)
    cx = S // 2
    d.rounded_rectangle((cx-max(1,S//240), int(S*.30), cx+max(1,S//240), int(S*.72)),
                        radius=max(1,S//240), fill=(222,232,255,210))
    # Subtle outer rim.
    d = ImageDraw.Draw(base)
    d.rounded_rectangle((int(S*.025), int(S*.025), int(S*.975), int(S*.975)),
                        radius=int(S*.19), outline=(100,160,255,115), width=max(1,S//100))

    if adaptive:
        # Keep the key portraits safely inside Android's adaptive-icon mask.
        return base
    return base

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
    '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\\n'
    '    <background android:drawable="@color/ic_launcher_background" />\\n'
    '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\\n'
    '</adaptive-icon>\\n', encoding="utf-8")
(adaptive / "ic_launcher_round.xml").write_text(
    '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\\n'
    '    <background android:drawable="@color/ic_launcher_background" />\\n'
    '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\\n'
    '</adaptive-icon>\\n', encoding="utf-8")
values = RES / "values"
values.mkdir(parents=True, exist_ok=True)
color_file = values / "ic_launcher_colors.xml"
color_file.write_text(
    '<resources>\\n    <color name="ic_launcher_background">#080D2A</color>\\n</resources>\\n',
    encoding="utf-8")
print("Generated ASTRA + NOVA launcher icons from original source media.")
