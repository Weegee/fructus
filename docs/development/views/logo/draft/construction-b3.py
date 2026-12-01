#!/usr/bin/env python3
"""Construction of logo B3 (B2 composition, new apple with leaf and highlight).

Writes logo-b3.svg and construction-b3.svg (guides) next to this file and the Android drafts into ../b3/.
Usage: construction-b3.py [I]   (frame inner size, default 32)
Needs rsvg-convert, numpy and PIL for the optical-centre measurement.
"""
import io, math, os, subprocess, sys
import numpy as np
from PIL import Image

PHI = (1 + 5 ** 0.5) / 2
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(os.path.dirname(HERE), "b3")
os.makedirs(OUT, exist_ok=True)
INK = "#1C1B1F"

s = 5.0                                  # frame stroke = module (>= 4.5 units)
I = float(sys.argv[1]) if len(sys.argv) > 1 else 32.0
O = I + 2 * s
c = (I + s) / 2                          # half size of the stroke centre line
rx = s                                   # centre-line corner radius: outer 1.5 s, inner 0.5 s
gap = s / PHI                            # minimum gap and minimum detail width (3.09)
sw = gap                                 # stem width
P = I                                    # pencil length = frame inner size
w = P / PHI ** 3                         # pencil width
t = w * PHI                              # tip length
r = s / 2                                # pencil end radius
yK = P / 2 - t                           # frame corner sits where the tip cone starts
AP_H = I - 2 * gap                       # target height of apple incl. stem and leaf: clearance = one gap

f2 = lambda v: f"{v:.2f}"

def apple_parts(hb):
    wb = 0.98 * hb; a = wb / 2
    f = lambda v: f2(v)
    crescent = (f"M{f(-.26*a)},{f(.15*hb)} C{f(-.64*a)},{f(.11*hb)} {f(-.76*a)},{f(.36*hb)} {f(-.52*a)},{f(.58*hb)} "
                f"C{f(-.42*a)},{f(.44*hb)} {f(-.24*a)},{f(.27*hb)} {f(-.26*a)},{f(.15*hb)} Z")
    body = (f"M0,{f(.08*hb)} C{f(.10*a)},{f(.0*hb)} {f(.30*a)},{f(-.01*hb)} {f(.52*a)},{f(.02*hb)} "
            f"C{f(.85*a)},{f(.04*hb)} {f(a)},{f(.22*hb)} {f(a)},{f(.44*hb)} "
            f"C{f(a)},{f(.72*hb)} {f(.78*a)},{f(.94*hb)} {f(.44*a)},{f(.985*hb)} "
            f"C{f(.30*a)},{f(hb)} {f(.12*a)},{f(.985*hb)} 0,{f(.945*hb)} "
            f"C{f(-.12*a)},{f(.985*hb)} {f(-.30*a)},{f(hb)} {f(-.44*a)},{f(.985*hb)} "
            f"C{f(-.78*a)},{f(.94*hb)} {f(-a)},{f(.72*hb)} {f(-a)},{f(.44*hb)} "
            f"C{f(-a)},{f(.22*hb)} {f(-.85*a)},{f(.04*hb)} {f(-.52*a)},{f(.02*hb)} "
            f"C{f(-.30*a)},{f(-.01*hb)} {f(-.10*a)},{f(0)} 0,{f(.08*hb)} Z " + crescent)
    prot = hb / PHI ** 3
    y0 = .10 * hb; y1 = -(prot - sw / 2); x1 = 0.27 * (y0 - y1)          # stem leaning right (about 15 degrees)
    stem = f"M0,{f(y0)} L{f(x1)},{f(y1)}"
    tt = 0.45; px, py = x1 * tt, y0 + (y1 - y0) * tt                       # leaf base on the stem
    Ll = 0.5 * hb; Wl = Ll / PHI ** 2
    leaf = (f"M0,0 C{f(Ll*.25)},{f(-Wl*.9)} {f(Ll*.7)},{f(-Wl*.75)} {f(Ll)},0 "
            f"C{f(Ll*.7)},{f(Wl*.75)} {f(Ll*.25)},{f(Wl*.9)} 0,0 Z")
    leaf_t = f"translate({f(px)} {f(py)}) rotate(208)"
    return body, stem, leaf, leaf_t

def pencil_path():
    top = -P / 2
    return (f"M{f2(-w/2)},{f2(top+r)} A{f2(r)} {f2(r)} 0 0 1 {f2(-w/2+r)},{f2(top)} H{f2(w/2-r)} "
            f"A{f2(r)} {f2(r)} 0 0 1 {f2(w/2)},{f2(top+r)} V{f2(yK)} L0,{f2(P/2)} L{f2(-w/2)},{f2(yK)} Z")

def render(svg, px=10):
    png = subprocess.run(["rsvg-convert", "-w", str(108 * px), "-h", str(108 * px), "-"],
                         input=svg.encode(), capture_output=True, check=True).stdout
    return np.array(Image.open(io.BytesIO(png)).convert("RGBA"))[:, :, 3] / 255.0

def doc(body, defs="", title=""):
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" width="108" height="108">\n'
            f'  <title>{title}</title>\n{defs}{body}</svg>\n')

def stats(m):
    ys, xs = np.nonzero(m > 0.02); wgt = m[ys, xs]
    mass = ((xs * wgt).sum() / wgt.sum() / 10 - 54, (ys * wgt).sum() / wgt.sum() / 10 - 54)
    box = (xs.min() / 10 - 54, ys.min() / 10 - 54, (xs.max() + 1) / 10 - 54, (ys.max() + 1) / 10 - 54)
    return mass, box

def apple_group(hb, ink, tx=54, ty=54):
    body, stem, leaf, leaf_t = apple_parts(hb)
    return (f'<g transform="translate({tx:.2f} {ty:.2f})" fill="{ink}" stroke="none">'
            f'<path d="{body}" fill-rule="evenodd"/>'
            f'<path d="{stem}" fill="none" stroke="{ink}" stroke-width="{sw:.2f}" stroke-linecap="round"/>'
            f'<path d="{leaf}" transform="{leaf_t}"/></g>')

# 1. scale the apple so its bounding box height (stem and leaf included) is AP_H
hb = 20.0
for _ in range(3):
    (mass, box) = stats(render(doc(apple_group(hb, INK))))
    hb *= AP_H / (box[3] - box[1])
(amass, abox) = stats(render(doc(apple_group(hb, INK))))
# 2. centre the apple in the frame: mean of its mass centre and its bounding box centre
aox = (amass[0] + (abox[0] + abox[2]) / 2) / 2; aoy = (amass[1] + (abox[1] + abox[3]) / 2) / 2
body, stem, leaf, leaf_t = apple_parts(hb)
wb = 0.98 * hb

def mark(ink, tx, ty, with_mask=True):
    mask = ' mask="url(#cut)"' if with_mask else ''
    return (f'  <g transform="translate({tx:.2f} {ty:.2f})" fill="{ink}" stroke="none">\n'
            f'    <g{mask}>\n'
            f'      <rect x="{-c:.2f}" y="{-c:.2f}" width="{2*c:.2f}" height="{2*c:.2f}" rx="{rx:.2f}" fill="none" stroke="{ink}" stroke-width="{s:.2f}"/>\n'
            f'      <g transform="translate({-aox:.2f} {-aoy:.2f})">\n'
            f'        <path d="{body}" fill-rule="evenodd"/>\n'
            f'        <path d="{stem}" fill="none" stroke="{ink}" stroke-width="{sw:.2f}" stroke-linecap="round"/>\n'
            f'        <path d="{leaf}" transform="{leaf_t}"/>\n      </g>\n    </g>\n'
            f'    <g transform="translate({c:.2f} {c:.2f}) rotate(45) translate(0 {-yK:.2f})">\n'
            f'      <path d="{pencil_path()}"/>\n    </g>\n  </g>\n')

defs = (f'  <defs>\n    <mask id="cut" maskUnits="userSpaceOnUse" x="-108" y="-108" width="324" height="324">\n'
        f'      <rect x="-108" y="-108" width="324" height="324" fill="#fff"/>\n'
        f'      <g transform="translate({c:.2f} {c:.2f}) rotate(45) translate(0 {-yK:.2f})" fill="#000" stroke="#000" '
        f'stroke-width="{2*gap:.2f}" stroke-linejoin="round">\n        <path d="{pencil_path()}"/>\n      </g>\n'
        f'    </mask>\n  </defs>\n')

# 3. centre the composition: mean of ink mass centre and bounding box centre on the canvas centre
m = render(doc(mark(INK, 54, 54), defs)); (gm, gb) = stats(m)
ox = (gm[0] + (gb[0] + gb[2]) / 2) / 2; oy = (gm[1] + (gb[1] + gb[3]) / 2) / 2
tx, ty = 54 - ox, 54 - oy
m = render(doc(mark(INK, tx, ty), defs)); (fm, fb) = stats(m)
ys, xs = np.nonzero(m > 0.02)
rmax = np.sqrt(((xs + .5) / 10 - 54) ** 2 + ((ys + .5) / 10 - 54) ** 2).max()
info = dict(I=I, O=O, s=s, gap=round(gap, 2), hb=round(hb, 2), wb=round(wb, 2), apple_total=round(abox[3] - abox[1], 2),
            P=P, w=round(w, 2), t=round(t, 2), mass=tuple(round(v, 2) for v in gm), bbox_c=(round((gb[0]+gb[2])/2, 2), round((gb[1]+gb[3])/2, 2)),
            shift=(round(tx - 54, 2), round(ty - 54, 2)), rmax=round(rmax, 2),
            final_mass=(round(54 + fm[0], 2), round(54 + fm[1], 2)), final_box_c=(round(54 + (fb[0]+fb[2])/2, 2), round(54 + (fb[1]+fb[3])/2, 2)))
print(info)
TITLE = "Fructus logo B3: heavy rounded frame, solid apple with leaf and highlight, solid pencil cutting the corner"
open(os.path.join(HERE, "logo-b3.svg"), "w").write(doc(mark(INK, tx, ty), defs, TITLE))
for name, ink in (("foreground", INK), ("monochrome", "#000000")):
    open(os.path.join(OUT, name + ".svg"), "w").write(doc(mark(ink, tx, ty), defs, TITLE + " (" + name + ")"))
for name, col in (("pink", "#FF91AF"),):
    open(os.path.join(OUT, f"background-{name}.svg"), "w").write(
        doc(f'  <rect width="108" height="108" fill="{col}"/>\n', "", f"Fructus background {name}"))

# construction guides in final canvas coordinates
g = []
L = lambda x1, y1, x2, y2, col, dash="": f'<line x1="{x1:.2f}" y1="{y1:.2f}" x2="{x2:.2f}" y2="{y2:.2f}" stroke="{col}" stroke-width="0.3" {dash}/>'
g.append('<circle cx="54" cy="54" r="33" fill="none" stroke="#C0392B" stroke-width="0.35"/>')
g.append('<circle cx="54" cy="54" r="24" fill="none" stroke="#C0392B" stroke-width="0.25" stroke-dasharray="1 1"/>')
g.append(L(54, 4, 54, 104, "#2E86C1")); g.append(L(4, 54, 104, 54, "#2E86C1"))
fx, fy = tx, ty
g.append(f'<rect x="{fx-I/2:.2f}" y="{fy-I/2:.2f}" width="{I:.2f}" height="{I:.2f}" fill="none" stroke="#27AE60" stroke-width="0.3"/>')
ax0 = fx - aox + abox[0]; ay0 = fy - aoy + abox[1]
g.append(f'<rect x="{ax0:.2f}" y="{ay0:.2f}" width="{abox[2]-abox[0]:.2f}" height="{abox[3]-abox[1]:.2f}" fill="none" stroke="#E67E22" stroke-width="0.3"/>')
Kx, Ky = fx + c, fy + c
g.append(L(Kx - 24, Ky + 24, Kx + 24, Ky - 24, "#8E44AD"))
g.append(L(fx - 24, fy - 24, Kx + 6, Ky + 6, "#8E44AD", 'stroke-dasharray="1 0.8"'))
g.append(f'<circle cx="{Kx:.2f}" cy="{Ky:.2f}" r="0.9" fill="#8E44AD"/>')
x0, x1, y0, y1 = 54 + fb[0], 54 + fb[2], 54 + fb[1], 54 + fb[3]
g.append(f'<rect x="{x0:.2f}" y="{y0:.2f}" width="{x1-x0:.2f}" height="{y1-y0:.2f}" fill="none" stroke="#555" stroke-width="0.25" stroke-dasharray="0.8 0.8"/>')
g.append(f'<circle cx="{54+fm[0]:.2f}" cy="{54+fm[1]:.2f}" r="1.1" fill="none" stroke="#000" stroke-width="0.4"/>')
g.append(f'<circle cx="{(x0+x1)/2:.2f}" cy="{(y0+y1)/2:.2f}" r="0.8" fill="#555"/>')
open(os.path.join(HERE, "construction-b3.svg"), "w").write(doc("  " + "\n  ".join(g) + "\n", "", "B3 construction guides"))
