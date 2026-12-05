#!/usr/bin/env python3
"""Draws TV LED's icons: the adaptive launcher icon, the Android TV banner, the notification icon,
and the logo files for the README (docs/assets).

The logo is "Halo": a dark screen in the glow of an LED strip, in the "Ice" colors.
The banner's "TV LED" is Space Grotesk Bold, and the Russian banner's "Подсветка ТВ" is Inter Bold
(Space Grotesk has no Cyrillic); both SIL OFL 1.1. The text is turned into outlines so the banners
stay vector drawables. The fonts are downloaded once into tools/.cache/.

    python3 -m venv .venv && .venv/bin/pip install fonttools pillow
    .venv/bin/python tools/make_icons.py
"""
import math
import urllib.request
from pathlib import Path

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
DOCS = ROOT / "docs/assets"
FONTS = {
    "SpaceGrotesk-Bold.ttf": "https://fonts.gstatic.com/s/spacegrotesk/v22/V8mQoQDjQSkFtoMM3T6r8E7mF71Q-gOoraIAEj4PVksj.ttf",
    "Inter-Bold.ttf": "https://fonts.gstatic.com/s/inter/v20/UcCO3FwrK3iLTeHuS_nVMrMxCp50SjIw2boKoduKmMEVuFuYMZg.ttf",
}

GROUND = "0B0C10"
SCREEN = "06070A"
LEFT = "7DD3FC"    # ice blue
RIGHT = "8B5CF6"   # violet
BOTTOM = "C4B5FD"  # lavender
# (text, font, res folder, docs file): the English banner, and the Russian one for TVs in Russian.
BANNERS = [
    ("TV LED", "SpaceGrotesk-Bold.ttf", "drawable", "banner.svg"),
    ("Подсветка ТВ", "Inter-Bold.ttf", "drawable-ru", "banner-ru.svg"),
]

VECTOR = '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    xmlns:aapt="http://schemas.android.com/aapt"\n'


def glow(path, cx, cy, r, color, alpha):
    """A path filled with a radial glow that fades to transparent."""
    a = f"{round(alpha * 255):02X}"
    return f'''    <path android:pathData="{path}">
        <aapt:attr name="android:fillColor">
            <gradient android:type="radial" android:centerX="{cx}" android:centerY="{cy}" android:gradientRadius="{r}"
                android:startColor="#{a}{color}" android:endColor="#00{color}" />
        </aapt:attr>
    </path>
'''


def launcher():
    bg = "M0,0h108v108h-108z"
    background = VECTOR + '''    android:width="108dp" android:height="108dp"
    android:viewportWidth="108" android:viewportHeight="108">
    <path android:pathData="M0,0h108v108h-108z" android:fillColor="#FF''' + GROUND + '''" />
''' + glow(bg, 30, 54, 60, LEFT, 0.95) + glow(bg, 78, 54, 60, RIGHT, 0.95) + glow(bg, 54, 86, 44, BOTTOM, 0.7) + "</vector>\n"
    foreground = '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp"
    android:viewportWidth="108" android:viewportHeight="108">
    <path android:pathData="M31,36h46a5,5 0,0 1,5 5v26a5,5 0,0 1,-5 5h-46a5,5 0,0 1,-5 -5v-26a5,5 0,0 1,5 -5z"
        android:fillColor="#FF''' + SCREEN + '''" android:strokeColor="#66FFFFFF" android:strokeWidth="1.5" />
    <path android:pathData="M45,79h18" android:strokeColor="#73FFFFFF" android:strokeWidth="2.5"
        android:strokeLineCap="round" />
</vector>
'''
    adaptive = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
'''
    write(RES / "drawable/ic_launcher_background.xml", background)
    write(RES / "drawable/ic_launcher_foreground.xml", foreground)
    write(RES / "mipmap-anydpi-v26/ic_launcher.xml", adaptive)


def text_path(text, font_file, size, max_width, cx, baseline):
    """Outlines of text in the viewport's units, centered on cx, shrunk to fit max_width."""
    path = ROOT / "tools/.cache" / font_file
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        urllib.request.urlretrieve(FONTS[font_file], path)
    font = TTFont(path)
    glyphs = font.getGlyphSet()
    cmap = font.getBestCmap()
    names = [cmap[ord(c)] for c in text]
    units = sum(glyphs[n].width for n in names)
    size = min(size, max_width * font["head"].unitsPerEm / units)
    baseline -= (40 - size) * 0.35  # keep a smaller line centered on the screen
    scale = size / font["head"].unitsPerEm
    width = units * scale
    x = cx - width / 2
    parts = []
    for n in names:
        pen = SVGPathPen(glyphs)
        glyphs[n].draw(TransformPen(pen, (scale, 0, 0, -scale, x, baseline)))
        parts.append(pen.getCommands())
        x += glyphs[n].width * scale
    return " ".join(p for p in parts if p)


def banner(text, font_file, folder, svg_name):
    whole = "M0,0h320v180h-320z"
    name = text_path(text, font_file, 40, 156, 160, 104)
    xml = VECTOR + '''    android:width="320dp" android:height="180dp"
    android:viewportWidth="320" android:viewportHeight="180">
    <path android:pathData="M0,0h320v180h-320z" android:fillColor="#FF''' + GROUND + '''" />
''' + glow(whole, 40, 90, 190, LEFT, 0.85) + glow(whole, 280, 90, 190, RIGHT, 0.85) + glow(whole, 160, 190, 110, BOTTOM, 0.6) + '''    <path android:pathData="M78,40h164a8,8 0,0 1,8 8v84a8,8 0,0 1,-8 8h-164a8,8 0,0 1,-8 -8v-84a8,8 0,0 1,8 -8z"
        android:fillColor="#FF''' + SCREEN + '''" android:strokeColor="#4DFFFFFF" android:strokeWidth="2" />
    <path android:fillColor="#FFFFFFFF" android:pathData="''' + name + '''" />
</vector>
'''
    write(RES / folder / "banner.xml", xml)
    write(DOCS / svg_name, f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 320 180" width="640" height="360">
  <defs>
    <radialGradient id="l" cx="40" cy="90" r="190" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#{LEFT}" stop-opacity="0.85"/><stop offset="1" stop-color="#{LEFT}" stop-opacity="0"/></radialGradient>
    <radialGradient id="r" cx="280" cy="90" r="190" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#{RIGHT}" stop-opacity="0.85"/><stop offset="1" stop-color="#{RIGHT}" stop-opacity="0"/></radialGradient>
    <radialGradient id="b" cx="160" cy="190" r="110" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#{BOTTOM}" stop-opacity="0.6"/><stop offset="1" stop-color="#{BOTTOM}" stop-opacity="0"/></radialGradient>
  </defs>
  <rect width="320" height="180" fill="#{GROUND}"/>
  <rect width="320" height="180" fill="url(#l)"/><rect width="320" height="180" fill="url(#r)"/><rect width="320" height="180" fill="url(#b)"/>
  <rect x="70" y="40" width="180" height="100" rx="8" fill="#{SCREEN}" stroke="#fff" stroke-opacity="0.3" stroke-width="2"/>
  <path fill="#fff" d="{name}"/>
</svg>
''')


def notification():
    write(RES / "drawable/ic_notification.xml", '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:fillColor="#FFFFFFFF"
        android:pathData="M6,7h12a1.5,1.5 0,0 1,1.5 1.5v7a1.5,1.5 0,0 1,-1.5 1.5h-12a1.5,1.5 0,0 1,-1.5 -1.5v-7a1.5,1.5 0,0 1,1.5 -1.5zM6.5,9v6h11v-6z" />
    <path android:fillColor="#FFFFFFFF"
        android:pathData="M1.75,7.5a0.75,0.75 0,0 1,1.5 0v9a0.75,0.75 0,0 1,-1.5 0zM20.75,7.5a0.75,0.75 0,0 1,1.5 0v9a0.75,0.75 0,0 1,-1.5 0zM9,19.25h6a0.75,0.75 0,0 1,0 1.5h-6a0.75,0.75 0,0 1,0 -1.5z" />
</vector>
''')


def svg_logo():
    """The same icon as SVG, for the README and anywhere else."""
    write(DOCS / "logo.svg", f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" width="512" height="512">
  <defs>
    <radialGradient id="l" cx="30" cy="54" r="60" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#{LEFT}" stop-opacity="0.95"/><stop offset="1" stop-color="#{LEFT}" stop-opacity="0"/></radialGradient>
    <radialGradient id="r" cx="78" cy="54" r="60" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#{RIGHT}" stop-opacity="0.95"/><stop offset="1" stop-color="#{RIGHT}" stop-opacity="0"/></radialGradient>
    <radialGradient id="b" cx="54" cy="86" r="44" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#{BOTTOM}" stop-opacity="0.7"/><stop offset="1" stop-color="#{BOTTOM}" stop-opacity="0"/></radialGradient>
    <clipPath id="c"><rect width="108" height="108" rx="24"/></clipPath>
  </defs>
  <g clip-path="url(#c)">
    <rect width="108" height="108" fill="#{GROUND}"/>
    <rect width="108" height="108" fill="url(#l)"/><rect width="108" height="108" fill="url(#r)"/><rect width="108" height="108" fill="url(#b)"/>
  </g>
  <rect x="26" y="36" width="56" height="36" rx="5" fill="#{SCREEN}" stroke="#fff" stroke-opacity="0.4" stroke-width="1.5"/>
  <path d="M45 79h18" stroke="#fff" stroke-opacity="0.45" stroke-width="2.5" stroke-linecap="round"/>
</svg>
''')


def rgb(h):
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def raster(size, glows, shapes, radius):
    """Draws the logo into a PNG: glows (cx, cy, r, color, alpha) in 108-unit space, then shapes."""
    s = size / 108
    img = Image.new("RGBA", (size, size), rgb(GROUND) + (255,))
    for cx, cy, r, color, alpha in glows:
        layer = Image.new("RGBA", (size, size), rgb(color) + (0,))
        px = layer.load()
        for y in range(size):
            for x in range(size):
                d = math.hypot(x / s - cx, y / s - cy) / r
                if d < 1:
                    px[x, y] = rgb(color) + (round(255 * alpha * (1 - d)),)
        img = Image.alpha_composite(img, layer)
    top = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    shapes(ImageDraw.Draw(top), s)
    img = Image.alpha_composite(img, top)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size - 1, size - 1), round(radius * s), fill=255)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


def png_icon():
    def shapes(d, s):
        d.rounded_rectangle((26 * s, 36 * s, 82 * s, 72 * s), round(5 * s), fill=rgb(SCREEN), outline=(255, 255, 255, 102), width=max(1, round(1.5 * s)))
        w = 2.5 * s
        d.rounded_rectangle((45 * s - w / 2, 79 * s - w / 2, 63 * s + w / 2, 79 * s + w / 2), w / 2, fill=(255, 255, 255, 115))
    glows = [(30, 54, 60, LEFT, 0.95), (78, 54, 60, RIGHT, 0.95), (54, 86, 44, BOTTOM, 0.7)]
    path = DOCS / "icon-512.png"
    path.parent.mkdir(parents=True, exist_ok=True)
    raster(512, glows, shapes, 24).save(path)
    print("wrote", path.relative_to(ROOT))


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)
    print("wrote", path.relative_to(ROOT))


if __name__ == "__main__":
    launcher()
    for b in BANNERS:
        banner(*b)
    notification()
    svg_logo()
    png_icon()
