"""The repository's social preview (1280×640): the logo, the name and the app on a TV.

Usage: python tools/make_social.py   (after tools/make_icons.py, which fetches the fonts into tools/.cache)
Writes docs/assets/social-preview.png; upload it in the repository's Settings → Social preview.
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / "tools" / ".cache"
W, H = 1280, 640
BG = (11, 12, 16)
ICE = [(125, 211, 252), (139, 92, 246), (196, 181, 253)]


def glow(img, xy, radius, color, alpha):
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    x, y = xy
    ImageDraw.Draw(layer).ellipse((x - radius, y - radius, x + radius, y + radius), fill=color + (alpha,))
    img.alpha_composite(layer.filter(ImageFilter.GaussianBlur(radius * 0.55)))


def main():
    img = Image.new("RGBA", (W, H), BG + (255,))
    glow(img, (180, 560), 300, ICE[0], 90)
    glow(img, (1180, 120), 340, ICE[1], 120)
    glow(img, (900, 640), 260, ICE[2], 60)

    # The app on the TV: the device from the first screenshot, with a soft shadow.
    shot = Image.open(ROOT / "docs/screenshots/1-tv-led.webp").convert("RGBA").crop((344, 304, 1576, 915))
    shot = shot.resize((620, round(620 * shot.height / shot.width)), Image.LANCZOS)
    mask = Image.new("L", shot.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, shot.width - 1, shot.height - 1), 18, fill=255)
    sx, sy = W - shot.width - 56, (H - shot.height) // 2
    shadow = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle((sx, sy + 14, sx + shot.width, sy + shot.height + 14), 18, fill=(0, 0, 0, 170))
    img.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(22)))
    img.paste(shot, (sx, sy), mask)

    d = ImageDraw.Draw(img)
    icon = Image.open(ROOT / "docs/assets/icon-512.png").convert("RGBA").resize((112, 112), Image.LANCZOS)
    img.alpha_composite(icon, (64, 150))
    title = ImageFont.truetype(str(CACHE / "SpaceGrotesk-Bold.ttf"), 84)
    text = ImageFont.truetype(str(CACHE / "Inter-Semibold.ttf"), 30)
    small = ImageFont.truetype(str(CACHE / "Inter-Regular.ttf"), 24)
    d.text((64, 280), "TV LED", font=title, fill=(236, 238, 243))
    d.text((66, 392), "Yandex smart lights follow", font=text, fill=(236, 238, 243))
    d.text((66, 432), "the colors on your TV screen", font=text, fill=(236, 238, 243))
    d.text((66, 500), "Android TV · open source · MIT", font=small, fill=(154, 160, 173))

    out = ROOT / "docs/assets/social-preview.png"
    img.convert("RGB").save(out, optimize=True)
    print(out)


if __name__ == "__main__":
    main()
