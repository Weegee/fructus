# SPDX-License-Identifier: GPL-3.0-or-later
"""Result tables of the A/B benchmark: plain text for the terminal and Markdown for the evidence file."""

from __future__ import annotations

from .pipelines import NAMES

PHONE = "phone"


def _num(value, fmt: str = ".1f") -> str:
    return "-" if value is None else format(value, fmt)


def _halo(m: dict) -> str:
    h = m["halo_slanted"]
    return f"{_num(h['over_pct'])}/{_num(h['under_pct'])}"


def _ok(passes: dict) -> str:
    return " ".join(f"{k[-1]}{'+' if v else '-'}" for k, v in passes.items())


# (header, getter(row)) where row = {"cand", "strength", "m" (metrics), "dist", "ms", "passes", "reached"}
COMMON = [
    ("strength", lambda r: "-" if r["strength"] is None else f"{r['strength']:.2f}" + ("" if r["reached"] else "!")),
]
COLUMNS = {
    "SHA": COMMON + [
        ("mean change", lambda r: f"{r['m']['mean_change']:+.1f}"),
        ("halo o/u %", lambda r: _halo(r["m"])),
        ("width px", lambda r: _num(r['m']['halo_slanted']['width_px'], ".0f")),
        ("codes/step", lambda r: f"{r['m']['banding']['codes']}/{r['m']['banding']['max_step']}"),
        ("noise x", lambda r: f"{r['m']['noise_gain']['noise_luma10']:.2f}"),
        ("hue max", lambda r: f"{r['m']['hue']['max_deg']:.1f}"),
        ("clip %", lambda r: f"{r['m']['clipped'] * 100:.2f}"),
        ("colour lost %", lambda r: f"{r['m'].get('colour_lost', 0) * 100:.2f}"),
        ("dist mean/max", lambda r: "-" if r["dist"] is None else f"{r['dist']['mean']:.1f}/{r['dist']['max']:.0f}"),
        ("ms", lambda r: "-" if r["ms"] is None else f"{r['ms']:.0f}"),
        ("T1/T2", lambda r: _ok(r["passes"])),
    ],
    "DEF": COMMON + [
        ("abs change", lambda r: f"{r['m']['detail_change']:.2f}"),
        ("star x", lambda r: f"{r['m']['star']:.2f}"),
        ("halo o/u %", lambda r: _halo(r["m"])),
        ("width px", lambda r: _num(r['m']['halo_slanted']['width_px'], ".0f")),
        ("codes/step", lambda r: f"{r['m']['banding']['codes']}/{r['m']['banding']['max_step']}"),
        ("noise x", lambda r: f"{r['m']['noise_gain']['noise_luma10']:.2f}"),
        ("hue max", lambda r: f"{r['m']['hue']['max_deg']:.1f}"),
        ("clip %", lambda r: f"{r['m']['clipped'] * 100:.2f}"),
        ("colour lost %", lambda r: f"{r['m'].get('colour_lost', 0) * 100:.2f}"),
        ("dist mean/max", lambda r: "-" if r["dist"] is None else f"{r['dist']['mean']:.1f}/{r['dist']['max']:.0f}"),
        ("ms", lambda r: "-" if r["ms"] is None else f"{r['ms']:.0f}"),
        ("T1/T2", lambda r: _ok(r["passes"])),
    ],
    "NRD": COMMON + [
        ("luma s4", lambda r: f"{r['m']['noise_gain']['noise_luma4']:.2f}"),
        ("luma s10", lambda r: f"{r['m']['noise_gain']['noise_luma10']:.2f}"),
        ("dark s6", lambda r: f"{r['m']['noise_gain']['noise_dark6']:.2f}"),
        ("rgb8 luma", lambda r: f"{r['m']['noise_gain']['noise_rgb8']:.2f}"),
        ("rgb8 chroma", lambda r: f"{r['m']['chroma_gain']:.2f}"),
        ("star x", lambda r: f"{r['m']['star']:.2f}"),
        ("halo o/u %", lambda r: _halo(r["m"])),
        ("dist mean/max", lambda r: "-" if r["dist"] is None else f"{r['dist']['mean']:.1f}/{r['dist']['max']:.0f}"),
        ("ms", lambda r: "-" if r["ms"] is None else f"{r['ms']:.0f}"),
    ],
}
COLUMNS["BRL"] = COLUMNS["SHA"]
TITLES = {"SHA": "Shadows", "BRL": "Brilliance", "DEF": "Definition", "NRD": "Noise Reduction"}


def rows_of(entry: dict) -> list[dict]:
    rows = [{"cand": PHONE, "strength": None, "m": entry["phone"]["metrics"], "dist": None, "ms": None,
             "passes": entry["phone"]["passes"], "reached": True}]
    for cand, c in entry["candidates"].items():
        rows.append({"cand": cand, "strength": c["strength"], "m": c["metrics"], "dist": c["distance_phone"],
                     "ms": c["gpu_ms"], "passes": c["passes"], "reached": c["reached"]})
    return rows


def table(doc: dict, slider: str, value: int, markdown: bool = False) -> str:
    entry = next((e for e in doc["records"].values() if e["slider"] == slider and e["value"] == value), None)
    if entry is None:
        return ""
    cols = COLUMNS[slider]
    head = ["candidate"] + [c[0] for c in cols]
    body = [[r["cand"]] + [get(r) for _, get in cols] for r in rows_of(entry)]
    title = f"{TITLES[slider]} {value:+d}" if slider != "NRD" and slider != "DEF" else f"{TITLES[slider]} {value}"
    if markdown:
        lines = [f"### {title}", "", "| " + " | ".join(head) + " |", "|" + " --- |" * len(head)]
        lines += ["| " + " | ".join(row) + " |" for row in body]
        return "\n".join(lines) + "\n"
    widths = [max(len(row[i]) for row in [head] + body) for i in range(len(head))]
    line = lambda row: "  ".join(cell.ljust(widths[i]) for i, cell in enumerate(row)).rstrip()
    return "\n".join([title, line(head)] + [line(r) for r in body]) + "\n"


def all_tables(doc: dict, markdown: bool = False, sliders: tuple[str, ...] = ("SHA", "BRL", "DEF", "NRD")) -> str:
    seen = sorted({(e["slider"], e["value"]) for e in doc["records"].values()},
                  key=lambda t: (sliders.index(t[0]) if t[0] in sliders else 9, t[1]))
    return "\n".join(table(doc, s, v, markdown) for s, v in seen if s in sliders)


def legend() -> str:
    names = "; ".join(f"{k} {v}" for k, v in NAMES.items())
    return ("Candidates: " + names + ". strength: the calibrated parameter, '!' when the target was not reached. "
            "halo o/u %: overshoot/undershoot at the slanted 60/190 edge in % of its contrast; width px: farthest "
            "distance with at least 1 % deviation. codes/step: distinct codes and largest step on the full ramp. "
            "noise x: luminance noise after/before on the sigma 10 patch. hue max: largest Oklab hue change on "
            "the colour patches in degrees. clip %: pixels newly at 0 or 255 in a channel (flat black or white areas count). colour lost %: colourful pixels whose chroma fell below 30 % of the input's. dist: luminance code difference to "
            "the phone result below the top strip. ms: GPU time for 12 MP on this machine. T1/T2: T-ART-1 and "
            "T-ART-2 passed (+) or not (-).")
