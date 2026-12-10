"""Makes TV LED's presentation slides from screenshots of the TV and the phone.

    python3 promo/make_promo.py <screenshots dir> <output dir>

The screenshots dir holds 1_home.png, 2_settings.png, 3_key.png, 4_lamps.png (1920×1080, from
`adb exec-out screencap -p`) and phone_page.png (the key page, 1170 px wide). FONT is a variable font
with Regular, Semibold and Bold instances (macOS's system font), unless Inter is in tools/.cache (see INTER).
"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

SHOTS = Path(sys.argv[1])
OUT = Path(sys.argv[2])
OUT.mkdir(parents=True, exist_ok=True)
W, H = 1920, 1080
BG = (7, 8, 11)
FONT = "/System/Library/Fonts/SFNS.ttf"
# Static Inter files (Inter-Regular.ttf, Inter-Semibold.ttf, Inter-Bold.ttf), when present, win over FONT:
# Inter is SIL OFL, so the slides can be published. tools/make_icons.py's cache is a good place for them.
INTER = Path(__file__).resolve().parent.parent / "tools/.cache"


def font(size, weight="Bold"):
    static = INTER / f"Inter-{weight}.ttf"
    if static.exists():
        return ImageFont.truetype(str(static), size)
    f = ImageFont.truetype(FONT, size)
    try:
        names = [n.decode() if isinstance(n, bytes) else n for n in f.get_variation_names()]
        if weight in names:
            f.set_variation_by_name(weight)
    except Exception:
        pass
    return f


def hexc(h, a=255):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4)) + (a,)


def rounded(im, r):
    mask = Image.new("L", im.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, im.width - 1, im.height - 1), r, fill=255)
    out = Image.new("RGBA", im.size, (0, 0, 0, 0))
    out.paste(im, (0, 0), mask)
    return out


def glow(canvas, box, colors, spread=1.0):
    """A glow around the box in the colors (left, right, top, bottom)."""
    x0, y0, x1, y1 = box
    w, h = x1 - x0, y1 - y0
    layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    left, right, top, bottom = colors
    rx, ry = int(w * 0.32 * spread), int(h * 0.55 * spread)
    d.ellipse((x0 - rx, y0 + h / 2 - ry, x0 + rx * 0.6, y0 + h / 2 + ry), fill=hexc(left, 210))
    d.ellipse((x1 - rx * 0.6, y0 + h / 2 - ry, x1 + rx, y0 + h / 2 + ry), fill=hexc(right, 210))
    tx, ty = int(w * 0.45 * spread), int(h * 0.28 * spread)
    d.ellipse((x0 + w / 2 - tx, y0 - ty, x0 + w / 2 + tx, y0 + ty * 0.5), fill=hexc(top, 170))
    d.ellipse((x0 + w / 2 - tx, y1 - ty * 0.5, x0 + w / 2 + tx, y1 + ty), fill=hexc(bottom, 150))
    layer = layer.filter(ImageFilter.GaussianBlur(110))
    canvas.alpha_composite(layer)


def background(colors):
    c = Image.new("RGBA", (W, H), BG + (255,))
    # Faint color patches in the corners, so the background isn't flat.
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.ellipse((-500, -500, 700, 500), fill=hexc(colors[2], 40))
    d.ellipse((W - 700, H - 500, W + 500, H + 500), fill=hexc(colors[1], 40))
    c.alpha_composite(layer.filter(ImageFilter.GaussianBlur(200)))
    return c


def tv(canvas, shot, x, y, width, colors):
    """A TV: a thin frame, the screenshot as its screen, a stand, a glow behind."""
    bezel = 12
    sw = width - 2 * bezel
    sh = round(sw * 9 / 16)
    box = (x, y, x + width, y + sh + 2 * bezel)
    glow(canvas, box, colors)
    d = ImageDraw.Draw(canvas)
    d.rounded_rectangle(box, 18, fill=(14, 15, 18, 255), outline=(48, 52, 60, 255), width=2)
    screen = Image.open(shot).convert("RGB").resize((sw, sh), Image.LANCZOS)
    canvas.alpha_composite(rounded(screen.convert("RGBA"), 8), (x + bezel, y + bezel))
    cx = x + width // 2
    d.rounded_rectangle((cx - 90, box[3] + 10, cx + 90, box[3] + 16), 3, fill=(40, 43, 50, 255))
    return box


PHONE_CSS_H = 960   # how many CSS pixels of the page to show
STATUS_CSS = 40     # a dark band under the notch


def phone(canvas, shot, x, y, sw):
    sh = round(sw * PHONE_CSS_H / 390)
    bezel = 12
    w, h = sw + 2 * bezel, sh + 2 * bezel
    shadow = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle((x + 10, y + 30, x + w + 10, y + h + 30), 56, fill=(0, 0, 0, 200))
    canvas.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(40)))
    d = ImageDraw.Draw(canvas)
    d.rounded_rectangle((x, y, x + w, y + h), 56, fill=(10, 10, 12, 255), outline=(70, 74, 84, 255), width=3)
    src = Image.open(shot).convert("RGB")
    k = src.width / 390
    body = src.crop((0, 0, src.width, round(k * (PHONE_CSS_H - STATUS_CSS))))
    page = Image.new("RGB", (src.width, round(k * PHONE_CSS_H)), (11, 12, 16))
    page.paste(body, (0, round(k * STATUS_CSS)))
    page = page.resize((sw, sh), Image.LANCZOS)
    canvas.alpha_composite(rounded(page.convert("RGBA"), 44), (x + bezel, y + bezel))
    # the notch
    d.rounded_rectangle((x + w / 2 - 55, y + bezel + 12, x + w / 2 + 55, y + bezel + 44), 16, fill=(0, 0, 0, 255))


def heading(canvas, title, subtitle, y=60, center=True, x=None):
    d = ImageDraw.Draw(canvas)
    tf, sf = font(78, "Bold"), font(34, "Regular")
    if center:
        tw = d.textlength(title, font=tf)
        sw = d.textlength(subtitle, font=sf)
        d.text(((W - tw) / 2, y), title, font=tf, fill=(240, 242, 247))
        d.text(((W - sw) / 2, y + 100), subtitle, font=sf, fill=(160, 166, 180))
    else:
        d.text((x, y), title, font=tf, fill=(240, 242, 247))
        d.text((x, y + 100), subtitle, font=sf, fill=(160, 166, 180))


def chips(canvas, labels, y, palette):
    d = ImageDraw.Draw(canvas)
    f = font(24, "Semibold")
    pad, gap = 22, 14
    widths = [d.textlength(t, font=f) + 2 * pad + 22 for t in labels]
    x = (W - (sum(widths) + gap * (len(labels) - 1))) / 2
    for t, w, col in zip(labels, widths, palette):
        d.rounded_rectangle((x, y, x + w, y + 46), 23, fill=(22, 24, 30, 255), outline=(44, 48, 58, 255), width=1)
        d.ellipse((x + pad, y + 17, x + pad + 12, y + 29), fill=hexc(col))
        d.text((x + pad + 22, y + 9), t, font=f, fill=(225, 228, 235))
        x += w + gap


def wrap(d, text, f, width):
    lines, line = [], ""
    for word in text.replace(" — ", "\u00a0— ").split(" "):
        t = (line + " " + word).strip()
        if d.textlength(t, font=f) <= width:
            line = t
        else:
            lines.append(line)
            line = word
    return lines + [line]


def cards(canvas, x, y, width, items):
    d = ImageDraw.Draw(canvas)
    tf, bf = font(32, "Semibold"), font(24, "Regular")
    for col, title, body in items:
        lines = wrap(d, body, bf, width - 64)
        h = 40 + 44 + len(lines) * 34 + 28
        d.rounded_rectangle((x, y, x + width, y + h), 22, fill=(18, 20, 26, 235), outline=(44, 48, 58, 255), width=1)
        d.ellipse((x + 30, y + 46, x + 46, y + 62), fill=hexc(col))
        d.text((x + 60, y + 36), title, font=tf, fill=(240, 242, 247))
        for i, ln in enumerate(lines):
            d.text((x + 30, y + 92 + i * 34), ln, font=bf, fill=(165, 171, 185))
        y += h + 22


def save(c, name):
    path = OUT / name
    c.convert("RGB").save(path, optimize=True)
    print(path)


# 1. Cover
cols = ("#FF7A2F", "#6C4DFF", "#FF3D7F", "#2FC3FF")
c = background(cols)
tv(c, SHOTS / "1_home.png", (W - 1240) // 2, 300, 1240, cols)
heading(c, "TV LED", "Your smart lights follow the screen's colors, live", y=52)
chips(c, ["Android TV", "Yandex Smart Home", "Matter", "Dark scenes", "Screen zones"], 214, cols + ("#4CD68A",))
save(c, "1-tv-led.png")

# 2. Settings
cols = ("#2FC3FF", "#4CD68A", "#6C4DFF", "#2FC3FF")
c = background(cols)
tv(c, SHOTS / "2_settings.png", (W - 1300) // 2, 255, 1300, cols)
heading(c, "Make it yours", "Colors, reaction speed and scenes for HDMI, sleep and protected video, with the remote's arrows")
save(c, "2-settings.png")

# 3. The key from a phone
cols = ("#FF9B42", "#FFD166", "#FF7A2F", "#4CD68A")
c = background(cols)
tv(c, SHOTS / "3_key.png", 110, 280, 1240, cols)
phone(c, SHOTS / "phone_page.png", 1452, 236, 296)
heading(c, "Connected in a minute", "Point your phone at the QR code and send the Yandex key straight to the TV")
save(c, "3-connect.png")

# 4. The lights
cols = ("#FF3D7F", "#6C4DFF", "#FF7A2F", "#2FC3FF")
c = background(cols)
tv(c, SHOTS / "4_lamps.png", 90, 290, 1150, cols)
heading(c, "Any color light", "Strips and bulbs from Yandex Smart Home and Matter, each with its own part of the screen")
cards(c, 1300, 290, 530, [
    ("#FF3D7F", "Screen zones", "The strip behind the TV takes the whole screen, a lamp on the left the left edge."),
    ("#6C4DFF", "Over Matter", "Colors go straight to the light on your home network: faster, and without the internet."),
    ("#2FC3FF", "Sleeps with the TV", "The TV goes to standby and the strip switches to the scene you picked."),
])
save(c, "4-lights.png")
