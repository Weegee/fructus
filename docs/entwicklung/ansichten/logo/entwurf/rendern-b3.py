#!/usr/bin/env python3
"""Renders the final B3 drafts: ../logo-b3-512.png, ../logo-b3-48.png, ../b3/play-512.png and the sheet ../b3-final.png.
Run konstruktion-b3.py first. Needs rsvg-convert, numpy and PIL."""
import io, os, re, subprocess
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__)); ROOT = os.path.dirname(HERE); B3 = os.path.join(ROOT, "b3")
FONT = "/usr/share/fonts/TTF/DejaVuSans.ttf"
INK = "#1C1B1F"
BG = "#FF91AF"   # Baker-Miller pink, ink #1C1B1F
LIGHT, DARK = "#E9E4DA", "#1F2024"

def font(n): return ImageFont.truetype(FONT, n)
def hexrgb(h): h = h.lstrip("#"); return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))
def lum(h):
    f = lambda c: c / 12.92 if c <= .03928 else ((c + .055) / 1.055) ** 2.4
    r, g, b = [f(v / 255) for v in hexrgb(h)]; return .2126 * r + .7152 * g + .0722 * b
def contrast(a, b):
    la, lb = sorted([lum(a), lum(b)], reverse=True); return (la + .05) / (lb + .05)

def svg(path, px, ink=None):
    data = open(path).read()
    if ink: data = re.sub(r"#(FFFFFF|1C1B1F|000000)", ink, data)
    png = subprocess.run(["rsvg-convert", "-w", str(px), "-h", str(px), "-"], input=data.encode(), capture_output=True, check=True).stdout
    return Image.open(io.BytesIO(png)).convert("RGBA")

def shape_mask(size, shape):
    k = 4; n = size * k
    if shape == "circle":
        m = Image.new("L", (n, n), 0); ImageDraw.Draw(m).ellipse((0, 0, n - 1, n - 1), fill=255)
    elif shape == "rounded":
        m = Image.new("L", (n, n), 0); ImageDraw.Draw(m).rounded_rectangle((0, 0, n - 1, n - 1), radius=int(n * .22), fill=255)
    else:  # squircle, superellipse with exponent 4
        t = (np.arange(n) + .5) / n * 2 - 1
        X, Y = np.meshgrid(t, t); m = Image.fromarray(((np.abs(X) ** 4 + np.abs(Y) ** 4) <= 1).astype(np.uint8) * 255)
    return m.resize((size, size), Image.LANCZOS)

def icon(fg, ink, bg, size, shape="circle"):
    """Adaptive icon as a launcher shows it: the central 72 of 108 units under the mask."""
    px = round(size * 1.5)
    layer = svg(fg, px, ink); base = Image.new("RGBA", (px, px), hexrgb(bg) + (255,)); base.alpha_composite(layer)
    o = (px - size) // 2; base = base.crop((o, o, o + size, o + size))
    base.putalpha(shape_mask(size, shape)); return base

def tile(w, h, bg): return Image.new("RGBA", (w, h), hexrgb(bg) + (255,))
def paste_c(dst, im, cx, cy): dst.alpha_composite(im, (round(cx - im.width / 2), round(cy - im.height / 2)))
def text(dst, xy, s, size=14, fill="#444"): ImageDraw.Draw(dst).text(xy, s, font=font(size), fill=fill)

def big(path, overlay=None, label=""):
    im = tile(512, 512, "#F3EFE6"); im.alpha_composite(svg(path, 512))
    if overlay: im.alpha_composite(svg(overlay, 512))
    return im

fg_svg = os.path.join(B3, "foreground.svg"); mono = os.path.join(B3, "monochrome.svg")
logo = os.path.join(HERE, "logo-b3.svg")

# deliverables
svg(logo, 512).save(os.path.join(ROOT, "logo-b3-512.png"))
s72 = svg(logo, 72); o = 12; s72.crop((o, o, o + 48, o + 48)).save(os.path.join(ROOT, "logo-b3-48.png"))
im = Image.new("RGBA", (512, 512), hexrgb(BG) + (255,)); im.alpha_composite(svg(fg_svg, 512, INK))
im.convert("RGB").save(os.path.join(B3, "play-512.png"))

# sheet
W = 1560
sheet = tile(W, 1400, "#FAFAFA"); y = 8
text(sheet, (10, y), "B3 final, 512 px clean", 15); text(sheet, (532, y), "Play icon 512 px, full square (Baker-Miller pink)", 15); y += 24
sheet.alpha_composite(big(logo), (0, y))
t = tile(512, 512, BG); t.alpha_composite(svg(fg_svg, 512, INK)); sheet.alpha_composite(t, (522, y))
x = 1044
text(sheet, (x, y - 24), "48 px (3x): sharp | blurred 1.5 px | grayscale", 15)
base = icon(fg_svg, INK, BG, 48)
for k, im in enumerate([base, base.filter(ImageFilter.GaussianBlur(1.5)), Image.merge("RGBA", (*(base.convert("L"),) * 3, base.getchannel("A")))]):
    t2 = tile(168, 168, LIGHT); paste_c(t2, im.resize((144, 144), Image.LANCZOS), 84, 84); sheet.alpha_composite(t2, (x, y + k * 172))
y += 512 + 14
text(sheet, (10, y), "Size ladder 16 / 24 / 32 / 48 / 96 px (launcher size)", 15); y += 22
x = 10
for sz in (16, 24, 32, 48, 96):
    t = tile(sz + 12, sz + 12, LIGHT); paste_c(t, icon(fg_svg, INK, BG, sz), t.width / 2, t.height / 2); sheet.alpha_composite(t, (x, y)); x += sz + 18
y += 120
text(sheet, (10, y), "Masks: circle | squircle | rounded square on light and dark wallpaper; themed icon light | dark", 15); y += 22
x = 10
for wall in (LIGHT, DARK):
    for shape in ("circle", "squircle", "rounded"):
        t = tile(168, 168, wall); paste_c(t, icon(fg_svg, INK, BG, 128, shape), 84, 84); sheet.alpha_composite(t, (x, y)); x += 176
for bgc, ink, wall in (("#DCE2F9", "#1B2B50", LIGHT), ("#3A4466", "#DCE2F9", DARK)):
    t = tile(168, 168, wall); paste_c(t, icon(mono, ink, bgc, 128, "circle"), 84, 84); sheet.alpha_composite(t, (x, y)); x += 176
y += 184
sheet.crop((0, 0, W, y)).convert("RGB").save(os.path.join(ROOT, "b3-final.png"))
