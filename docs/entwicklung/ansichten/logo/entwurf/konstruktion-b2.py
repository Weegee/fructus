#!/usr/bin/env python3
"""Construction of logo B2: writes logo-b2.svg and konstruktion-b2.svg (guides) next to this file.

Everything derives from the frame stroke s and the frame inner size I with the golden ratio PHI.
Usage: konstruktion-b2.py [I]   (default 29)
Needs rsvg-convert, numpy and PIL for the optical-centre measurement.
"""
import io, math, os, subprocess, sys
import numpy as np
from PIL import Image

PHI = (1 + 5 ** 0.5) / 2
HERE = os.path.dirname(os.path.abspath(__file__))
INK = "#1C1B1F"

s = 5.0                                  # frame stroke = module
I = float(sys.argv[1]) if len(sys.argv) > 1 else 29.0   # frame inner size
O = I + 2 * s                            # frame outer size
c = (I + s) / 2                          # half size of the stroke centre line
rx = s                                   # centre-line corner radius (outer 1.5 s, inner 0.5 s)

hb = I / PHI                             # apple body height: frame inner size : body = phi : 1
prot = hb / PHI ** 4                     # stem protrusion above the lobes
H = hb + prot                            # apple height incl. stem
wb = 0.94 * hb                          # body width (optical, apples are slightly narrower than tall)
a = wb / 2
sw = s / PHI ** 2                        # stem width

P = I                                    # pencil length = frame inner size
w = P / PHI ** 3                         # pencil width
t = w * PHI                              # tip length
r = s / 2                                # pencil end radius = inner frame radius
gap = s / PHI                            # knock-out gap around the pencil
yK = P / 2 - t                           # frame corner lies where the tip cone starts

def apple(dx=0.0, dy=0.0):
    f = lambda v: f"{v:.2f}"
    # classic silhouette: soft shoulders, shallow dimple, widest at 0.42 hb, tapering to a flatter base
    d = (f"M0,{f(.09*hb)} C{f(.10*a)},{f(.01*hb)} {f(.30*a)},0 {f(.52*a)},{f(.02*hb)} "
         f"C{f(.85*a)},{f(.04*hb)} {f(a)},{f(.22*hb)} {f(a)},{f(.42*hb)} "
         f"C{f(a)},{f(.70*hb)} {f(.80*a)},{f(.93*hb)} {f(.45*a)},{f(.985*hb)} "
         f"C{f(.28*a)},{f(hb)} {f(.10*a)},{f(.985*hb)} 0,{f(.965*hb)} "
         f"C{f(-.10*a)},{f(.985*hb)} {f(-.28*a)},{f(hb)} {f(-.45*a)},{f(.985*hb)} "
         f"C{f(-.80*a)},{f(.93*hb)} {f(-a)},{f(.70*hb)} {f(-a)},{f(.42*hb)} "
         f"C{f(-a)},{f(.22*hb)} {f(-.85*a)},{f(.04*hb)} {f(-.52*a)},{f(.02*hb)} "
         f"C{f(-.30*a)},0 {f(-.10*a)},{f(.01*hb)} 0,{f(.09*hb)} Z")
    stem = f"M0,{f(.12*hb)} V{f(-(prot - sw/2))}"
    return d, stem

def pencil_path():
    f = lambda v: f"{v:.2f}"
    top = -P / 2
    return (f"M{f(-w/2)},{f(top+r)} A{f(r)} {f(r)} 0 0 1 {f(-w/2+r)},{f(top)} H{f(w/2-r)} "
            f"A{f(r)} {f(r)} 0 0 1 {f(w/2)},{f(top+r)} V{f(yK)} L0,{f(P/2)} L{f(-w/2)},{f(yK)} Z")

def render(svg, px=10):
    png = subprocess.run(["rsvg-convert", "-w", str(108 * px), "-h", str(108 * px), "-"],
                         input=svg.encode(), capture_output=True, check=True).stdout
    return np.array(Image.open(io.BytesIO(png)).convert("RGBA"))[:, :, 3] / 255.0

def doc(body, defs="", title=""):
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" width="108" height="108">\n'
            f'  <title>{title}</title>\n{defs}{body}</svg>\n')

# apple: place its mass centre at the frame centre
d, stem = apple()
probe = doc(f'<g transform="translate(54 54)" fill="{INK}" stroke="{INK}" stroke-linecap="round">'
            f'<path d="{d}" stroke="none"/><path d="{stem}" fill="none" stroke-width="{sw:.2f}"/></g>')
m = render(probe); ys, xs = np.nonzero(m)
abox = (xs.min() / 10 - 54, ys.min() / 10 - 54, (xs.max() + 1) / 10 - 54, (ys.max() + 1) / 10 - 54)
ay = (ys * m[ys, xs]).sum() / m[ys, xs].sum() / 10 - 54
ax = (xs * m[ys, xs]).sum() / m[ys, xs].sum() / 10 - 54
apple_t = f"translate({-ax:.2f} {-ay:.2f})"

defs = (f'  <defs>\n    <mask id="cut" maskUnits="userSpaceOnUse" x="-108" y="-108" width="324" height="324">\n'
        f'      <rect x="-108" y="-108" width="324" height="324" fill="#fff"/>\n'
        f'      <g transform="translate({c:.2f} {c:.2f}) rotate(45) translate(0 {-yK:.2f})" fill="#000" stroke="#000" '
        f'stroke-width="{2*gap:.2f}" stroke-linejoin="round">\n        <path d="{pencil_path()}"/>\n      </g>\n'
        f'    </mask>\n  </defs>\n')

def body(tx, ty):
    return (f'  <g transform="translate({tx:.2f} {ty:.2f})" fill="{INK}" stroke="none">\n'
            f'    <g mask="url(#cut)">\n'
            f'      <rect x="{-c:.2f}" y="{-c:.2f}" width="{2*c:.2f}" height="{2*c:.2f}" rx="{rx:.2f}" fill="none" stroke="{INK}" stroke-width="{s:.2f}"/>\n'
            f'      <g transform="{apple_t}" stroke-linecap="round">\n'
            f'        <path d="{d}"/>\n        <path d="{stem}" fill="none" stroke="{INK}" stroke-width="{sw:.2f}"/>\n      </g>\n    </g>\n'
            f'    <g transform="translate({c:.2f} {c:.2f}) rotate(45) translate(0 {-yK:.2f})">\n'
            f'      <path d="{pencil_path()}"/>\n    </g>\n  </g>\n')

m = render(doc(body(54, 54), defs)); ys, xs = np.nonzero(m); wgt = m[ys, xs]
gx = (xs * wgt).sum() / wgt.sum() / 10 - 54; gy = (ys * wgt).sum() / wgt.sum() / 10 - 54      # mass centre
bx = (xs.min() + xs.max() + 1) / 20 - 54; by = (ys.min() + ys.max() + 1) / 20 - 54            # bbox centre
ox, oy = (gx + bx) / 2, (gy + by) / 2                                                          # optical centre
tx, ty = 54 - ox, 54 - oy
m = render(doc(body(tx, ty), defs)); ys, xs = np.nonzero(m)
rmax = np.sqrt(((xs + .5) / 10 - 54) ** 2 + ((ys + .5) / 10 - 54) ** 2).max()
info = dict(I=I, O=O, s=s, H=H, hb=hb, wb=wb, prot=prot, sw=sw, P=P, w=w, t=t, gap=gap,
            mass=(round(gx, 2), round(gy, 2)), bbox=(round(bx, 2), round(by, 2)), shift=(round(tx - 54, 2), round(ty - 54, 2)),
            rmax=round(rmax, 2))
print(info)
open(os.path.join(HERE, "logo-b2.svg"), "w").write(
    doc(body(tx, ty), defs, "Fructus logo B2: heavy rounded frame, solid apple, solid pencil cutting the corner"))

# construction guides in final canvas coordinates
cx, cy = 54 - (-0 if False else 0), 54
fx, fy = tx, ty                     # frame centre in canvas
g = []
L = lambda x1, y1, x2, y2, col="#C0392B", dash="": f'<line x1="{x1:.2f}" y1="{y1:.2f}" x2="{x2:.2f}" y2="{y2:.2f}" stroke="{col}" stroke-width="0.3" {dash}/>'
g.append(f'<circle cx="54" cy="54" r="33" fill="none" stroke="#C0392B" stroke-width="0.35"/>')
g.append(f'<circle cx="54" cy="54" r="31" fill="none" stroke="#C0392B" stroke-width="0.25" stroke-dasharray="1 1"/>')
g.append(L(54, 4, 54, 104, "#2E86C1")); g.append(L(4, 54, 104, 54, "#2E86C1"))
g.append(f'<rect x="{fx-I/2:.2f}" y="{fy-I/2:.2f}" width="{I:.2f}" height="{I:.2f}" fill="none" stroke="#27AE60" stroke-width="0.3"/>')
for k in (1 / PHI, 1 - 1 / PHI):
    g.append(L(fx - I/2 + k*I, fy - I/2, fx - I/2 + k*I, fy + I/2, "#27AE60", 'stroke-dasharray="1 0.8"'))
    g.append(L(fx - I/2, fy - I/2 + k*I, fx + I/2, fy - I/2 + k*I, "#27AE60", 'stroke-dasharray="1 0.8"'))
g.append(f'<rect x="{fx-ax+abox[0]:.2f}" y="{fy-ay+abox[1]:.2f}" width="{abox[2]-abox[0]:.2f}" height="{abox[3]-abox[1]:.2f}" fill="none" stroke="#E67E22" stroke-width="0.3"/>')
Kx, Ky = fx + c, fy + c
g.append(L(Kx - 24, Ky + 24, Kx + 24, Ky - 24, "#8E44AD"))     # pencil axis, 45 degrees
g.append(L(fx - 24, fy - 24, Kx + 6, Ky + 6, "#8E44AD", 'stroke-dasharray="1 0.8"'))  # frame diagonal, 45 degrees
g.append(f'<circle cx="{Kx:.2f}" cy="{Ky:.2f}" r="0.9" fill="#8E44AD"/>')
wf = m[ys, xs]
mx = (xs * wf).sum() / wf.sum() / 10; my = (ys * wf).sum() / wf.sum() / 10
x0, x1, y0, y1 = xs.min() / 10, (xs.max() + 1) / 10, ys.min() / 10, (ys.max() + 1) / 10
g.append(f'<rect x="{x0:.2f}" y="{y0:.2f}" width="{x1-x0:.2f}" height="{y1-y0:.2f}" fill="none" stroke="#555" stroke-width="0.25" stroke-dasharray="0.8 0.8"/>')
g.append(f'<circle cx="{mx:.2f}" cy="{my:.2f}" r="1.1" fill="none" stroke="#000" stroke-width="0.4"/>')
g.append(f'<circle cx="{(x0+x1)/2:.2f}" cy="{(y0+y1)/2:.2f}" r="0.8" fill="#555"/>')
print("final mass centre", round(mx, 2), round(my, 2), "bbox centre", round((x0 + x1) / 2, 2), round((y0 + y1) / 2, 2))
open(os.path.join(HERE, "konstruktion-b2.svg"), "w").write(doc("  " + "\n  ".join(g) + "\n", "", "B2 construction guides"))
