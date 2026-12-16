#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Render the launcher icons of Fructus and Fructus Dev under circle and rounded-square masks,
on a light and a dark wallpaper, from the B3 foreground and the two colour pairs.

Usage: render-colours.py FOREGROUND_SVG OUTPUT_PNG
"""
import io
import subprocess
import sys

from PIL import Image, ImageDraw, ImageFont

PAIRS = [("Fructus", "#1C1B1F", "#FF91AF"), ("Fructus Dev", "#FF91AF", "#1C1B1F")]
WALLS = [("light", "#EDEBF0"), ("dark", "#121114")]
ICON = 160  # px for the visible 72 dp
SS = 4      # supersampling


def layer(svg_text: str, ink: str, size: int) -> Image.Image:
    svg = svg_text.replace("#1C1B1F", ink).encode()
    png = subprocess.run(["rsvg-convert", "-w", str(size), "-h", str(size)], input=svg,
                         capture_output=True, check=True).stdout
    return Image.open(io.BytesIO(png)).convert("RGBA")


def icon(svg_text: str, bg: str, ink: str, shape: str) -> Image.Image:
    full = round(ICON * 108 / 72) * SS
    img = Image.new("RGBA", (full, full), bg)
    img.alpha_composite(layer(svg_text, ink, full))
    cut = (full - ICON * SS) // 2
    img = img.crop((cut, cut, cut + ICON * SS, cut + ICON * SS))
    mask = Image.new("L", img.size, 0)
    d = ImageDraw.Draw(mask)
    if shape == "round":
        d.ellipse((0, 0, img.width - 1, img.height - 1), fill=255)
    else:
        d.rounded_rectangle((0, 0, img.width - 1, img.height - 1), radius=img.width * 0.28, fill=255)
    img.putalpha(mask)
    return img.resize((ICON, ICON), Image.LANCZOS)


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__.strip().splitlines()[-1], file=sys.stderr)
        return 2
    svg_text = open(sys.argv[1], encoding="utf-8").read()
    font = ImageFont.load_default(size=22)
    cell, gap = ICON + 40, 24
    cols = [(n, b, i, s) for n, b, i in PAIRS for s in ("round", "square")]
    width = gap + len(cols) * (cell + gap)
    sheet = Image.new("RGB", (width, len(WALLS) * (cell + 70)), "#FFFFFF")
    for r, (wall_name, wall) in enumerate(WALLS):
        y0 = r * (cell + 70)
        ImageDraw.Draw(sheet).rectangle((0, y0, width, y0 + cell + 70), fill=wall)
        text = "#1C1B1F" if wall_name == "light" else "#EDEBF0"
        for c, (name, bg, ink, shape) in enumerate(cols):
            x = gap + c * (cell + gap) + 20
            sheet.paste(icon(svg_text, bg, ink, shape), (x, y0 + 20), icon(svg_text, bg, ink, shape))
            d = ImageDraw.Draw(sheet)
            label = f"{name} ({shape})"
            w = d.textlength(label, font=font)
            d.text((x + (ICON - w) / 2, y0 + ICON + 30), label, fill=text, font=font)
    sheet.save(sys.argv[2], optimize=True)
    print(f"render-colours: {sys.argv[2]} ({sheet.width} x {sheet.height} px)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
