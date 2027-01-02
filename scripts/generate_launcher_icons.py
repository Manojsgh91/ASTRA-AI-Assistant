#!/usr/bin/env python3
"""Generate ASTRA-only Android launcher icons from ASTRA's portrait asset."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageOps

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets"
RES = ROOT / "app/src/main/res"

# Use the same single ASTRA portrait used by the in-app avatar. Do not extract
# from Manoj.mp4: that older video may contain outdated/combined artwork.
astra_frame = ASSETS / "file_00000000a34481f4a20ef9d94b73a098.png"
if not astra_frame.exists():
    raise FileNotFoundError("ASTRA portrait asset is missing")

def cover(im, size):
    w, h = size
    scale = max(w / im.width, h / im.height)
    im = im.resize((round(im.width * scale), round(im.height * scale)), Image.Resampling.LANCZOS)
    x, y = (im.width - w) // 2, (im.height - h) // 2
    return im.crop((x, y, x + w, y + h))

def build_icon(size):
    base = Image.new("RGBA", (size, size), (5, 12, 30, 255))
    px = base.load()
    cx = cy = size / 2
    for y in range(size):
        for x in range(size):
            d = ((x-cx)**2 + (y-cy)**2)**0.5 / (size*0.72)
            glow = max(0.0, 1.0-d)
            px[x, y] = (int(5+4*glow), int(12+35*glow), int(30+55*glow), 255)

    ring_layer = Image.new("RGBA", (size, size), (0,0,0,0))
    rd = ImageDraw.Draw(ring_layer)
    margin = int(size*0.105)
    rd.ellipse((margin, margin, size-margin, size-margin),
               outline=(35,201,255,230), width=max(2,int(size*0.018)))
    ring_layer = ring_layer.filter(ImageFilter.GaussianBlur(max(2,int(size*0.025))))
    base.alpha_composite(ring_layer)

    portrait_size = int(size*0.72)
    portrait = ImageOps.exif_transpose(Image.open(astra_frame)).convert("RGB")
    portrait = cover(portrait, (portrait_size, portrait_size)).convert("RGBA")
    mask = Image.new("L", (portrait_size, portrait_size), 0)
    ImageDraw.Draw(mask).ellipse((1,1,portrait_size-2,portrait_size-2), fill=255)
    portrait.putalpha(mask)
    offset = ((size-portrait_size)//2, int(size*0.105))
    base.alpha_composite(portrait, offset)
    draw = ImageDraw.Draw(base)
    x0,y0=offset
    draw.ellipse((x0,y0,x0+portrait_size-1,y0+portrait_size-1),
                 outline=(92,220,255,255), width=max(2,int(size*0.012)))

    try:
        from PIL import ImageFont
        font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", int(size*0.105))
        label = "ASTRA"
        box = draw.textbbox((0,0), label, font=font, stroke_width=0)
        tw, th = box[2]-box[0], box[3]-box[1]
        draw.text(((size-tw)//2, int(size*0.84)-th//2), label, font=font,
                  fill=(245,250,255,255), stroke_width=max(0,int(size*0.001)),
                  stroke_fill=(5,20,40,255))
    except OSError:
        pass
    return base

master = build_icon(1024)
master.convert("RGB").save(ASSETS / "astra_launcher_icon.jpg", quality=95, optimize=True)

def make_icon(size, adaptive=False):
    if adaptive:
        canvas = Image.new("RGBA", (size, size), (8, 13, 42, 255))
        inner = master.resize((round(size*0.88), round(size*0.88)), Image.Resampling.LANCZOS)
        canvas.alpha_composite(inner, ((size-inner.width)//2, (size-inner.height)//2))
        return canvas
    return master.resize((size, size), Image.Resampling.LANCZOS)

for density, px in [("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)]:
    folder = RES / f"mipmap-{density}"
    folder.mkdir(parents=True, exist_ok=True)
    icon = make_icon(px)
    icon.save(folder / "ic_launcher.png", optimize=True)
    icon.save(folder / "ic_launcher_round.png", optimize=True)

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
(values / "ic_launcher_colors.xml").write_text(
    '<resources>\n    <color name="ic_launcher_background">#080D2A</color>\n</resources>\n',
    encoding="utf-8")
print("Generated ASTRA-only launcher icons for all Android densities.")
