#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compares the shader chain with the iPhone measurements, slider by slider (milestone M3).

Renders each original test image of the measurement series through the shader chain of
core/render (on Mesa, as bench/fructus_render.py does) at the slider values of the matching
edit, measures the result like `auswertung.py measure` measures the exports, and prints the
difference in 8-bit sRGB code steps. The measured side is the `messwerte.json` of
`auswertung.py measure`. See docs/entwicklung/entscheidungen/ for what the numbers mean.
"""

from __future__ import annotations

import importlib.util
import json
import sys
from pathlib import Path

import numpy as np
from PIL import Image

PROG = "compare.py"
HERE = Path(__file__).resolve().parent
BENCH = HERE.parent
KEYS = {"EXP": "exposure", "BLK": "black_point", "BRT": "brightness", "CON": "contrast",
        "HIG": "highlights", "SHA": "shadows", "SAT": "saturation", "VIB": "vibrance",
        "WRM": "warmth", "TNT": "tint"}
MEASURED = ("wedge64", "chart24", "gamut18")  # grey: wedge64 luminance; colour: chart24 and gamut18 patches
# Targets per slider and sign: the model error of messreihe-ergebnis.md plus one code step, as pairs of
# (metric, limit); all must hold. The sliders whose colours follow a formula from the analysis notes
# (Brightness, Contrast, Warmth, Tint, Saturation and Vibrance) also have a limit on the mean colour error.
# No entry means local: reported, not judged.
TARGETS = {
    ("EXP", 0): (("grey_max", 2.0),), ("BLK", 0): (("grey_max", 1.5),),
    ("CON", 0): (("grey_max", 1.6), ("colour_mean", 1.5)),
    ("BRT", 0): (("grey_max", 1.5), ("colour_mean", 1.5)),
    ("HIG", 0): (("grey_max", 1.5),), ("SHA", -1): (("grey_max", 1.5),),
    ("SAT", -1): (("colour_max", 2.9),), ("SAT", 1): (("colour_mean", 1.5),),
    ("VIB", 0): (("colour_median", 3.0), ("colour_mean", 1.5)),
    ("WRM", 0): (("grey_max", 1.5), ("colour_mean", 1.5)), ("TNT", 0): (("grey_max", 1.5), ("colour_mean", 1.5)),
}
PROVISIONAL = {("SHA", 1): "Shadows +: local, other builder"}

HELP = f"""usage: {PROG} --manifest FILE --measurements FILE [options]

Renders the originals of the measurement series through the shader chain and compares the
result with the iPhone exports, in 8-bit sRGB code steps.

Example:
  Compare all point sliders (about 3 minutes on the software renderer):
    LIBGL_ALWAYS_SOFTWARE=1 python3 bench/messreihe/{PROG} \\
        --manifest ~/Bilder/fructus-messreihe/manifest.json \\
        --measurements ~/Bilder/fructus-messreihe/auswertung/messwerte/messwerte.json

Options:
  --only CODES  comma-separated slider codes, for example EXP,CON (default: all point sliders)
  --details     one line per edit as well
  --check       exit 1 when a judged slider is above its target
  --json        print the result as JSON
  -h, --help    show this help
"""


def load_module(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


def auswertung():
    return sys.modules.get("auswertung") or load_module("auswertung", HERE / "auswertung.py")


def render_module():
    if str(BENCH) not in sys.path:
        sys.path.insert(0, str(BENCH))
    return load_module("fructus_render", BENCH / "fructus_render.py")


def float_pic(lin: np.ndarray, codes: np.ndarray):
    """A Pic whose crops come from the linear float result, so the 8-bit output adds no noise."""
    aw = auswertung()

    class FloatPic(aw.Pic):
        def rgb(self, x: int, y: int, w: int, h: int) -> np.ndarray:
            return lin[y:y + h, x:x + w]

    return FloatPic(codes, "sRGB")


def stat_errors(pred: np.ndarray, out: np.ndarray) -> tuple[float, float, float]:
    """Largest, mean and median absolute difference in code steps."""
    aw = auswertung()
    e = np.abs(aw.enc8(pred) - aw.enc8(out))
    return float(e.max()), float(e.mean()), float(np.median(e))


def compare_edit(renderer, fr, layout: dict, original: np.ndarray, measured: dict,
                 sliders: dict[str, int]) -> dict:
    """Errors of one edit. `measured` is the "features" dict of the record in messwerte.json."""
    aw = auswertung()
    linear, out8 = renderer.render(original, fr.Params(sliders=sliders))
    pic = float_pic(linear[..., :3], out8[..., :3])
    wanted = {f["name"]: f for f in layout["features"] if f["name"] in MEASURED}
    pred = {name: aw.MEASURES[f["kind"]](pic, f, None) for name, f in wanted.items()}
    grey = stat_errors(np.array(pred["wedge64"]["y"]), np.array(measured["wedge64"]["out"]["y"]))
    p_all = np.concatenate([np.array(pred["chart24"]["rgb"]), np.array(pred["gamut18"]["rgb"])])
    m_all = np.concatenate([np.array(measured["chart24"]["out"]["rgb"]),
                            np.array(measured["gamut18"]["out"]["rgb"])])
    colour = stat_errors(p_all, m_all)
    return {"grey_max": grey[0], "grey_mean": grey[1], "colour_max": colour[0],
            "colour_mean": colour[1], "colour_median": colour[2]}


def judge(code: str, sign: int, worst: dict) -> tuple[str, list[tuple[str, float]]]:
    """(verdict, targets) for the worst errors of one slider and sign."""
    targets = TARGETS.get((code, sign)) or TARGETS.get((code, 0))
    if targets is None:
        return ("provisional" if (code, sign) in PROVISIONAL or (code, 0) in PROVISIONAL else "not judged"), []
    return ("ok" if all(worst[metric] <= limit for metric, limit in targets) else "ABOVE TARGET"), list(targets)


def collect(doc: dict, only: set[str]) -> list[dict]:
    """Single-slider edits of block A and the combinations of block B, in series order.

    Block C (Display P3 sources) is left out: the renderer has no P3 source path yet."""
    edits = []
    for rec in sorted(doc["images"].values(), key=lambda r: r["index"]):
        sl = [e for e in rec["edits"] if e.get("kind") == "slider"]
        if rec["block"] not in ("A", "B") or not sl or len(sl) != len(rec["edits"]) or any(e["code"] not in KEYS for e in sl):
            continue
        if only and not all(e["code"] in only for e in sl):
            continue
        edits.append({"id": rec["id"], "block": rec["block"], "rec": rec,
                      "sliders": {KEYS[e["code"]]: e["value"] for e in sl},
                      "label": " + ".join(f"{e['code']} {e['value']:+d}" for e in sl)})
    return edits


def run(manifest_path: Path, doc: dict, only: set[str], say=lambda _m: None) -> list[dict]:
    fr = render_module()
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    renderer = fr.Renderer()
    results, cache = [], {}
    for edit in collect(doc, only):
        rec = edit["rec"]
        layout = manifest["layouts"][rec["layout"]]
        if rec["original"] not in cache:
            cache.clear()
            with Image.open(manifest_path.parent / rec["original"]) as im:
                rgba = np.dstack([np.asarray(im.convert("RGB")), np.full((im.height, im.width), 255, np.uint8)])
            cache[rec["original"]] = rgba
        say(f"{edit['id']} {edit['label']}")
        errors = compare_edit(renderer, fr, layout, cache[rec["original"]], rec["features"], edit["sliders"])
        results.append({"id": edit["id"], "block": edit["block"], "label": edit["label"],
                        "sliders": edit["sliders"], **errors})
    return results


def summarise(results: list[dict]) -> list[dict]:
    """Worst errors per single slider and sign (block A), with the verdict."""
    groups: dict[tuple[str, int], list[dict]] = {}
    for r in results:
        if r["block"] != "A" or len(r["sliders"]) != 1:
            continue
        key, value = next(iter(r["sliders"].items()))
        code = next(c for c, k in KEYS.items() if k == key)
        groups.setdefault((code, 1 if value > 0 else -1), []).append(r)
    rows = []
    for (code, sign), items in groups.items():
        worst = {k: max(i[k] for i in items) for k in
                 ("grey_max", "grey_mean", "colour_max", "colour_mean", "colour_median")}
        verdict, targets = judge(code, sign, worst)
        rows.append({"slider": code, "sign": sign, **worst, "verdict": verdict, "targets": targets,
                     "note": PROVISIONAL.get((code, sign)) or PROVISIONAL.get((code, 0), "")})
    order = list(KEYS)
    return sorted(rows, key=lambda r: (order.index(r["slider"]), -r["sign"]))


def table(rows: list[dict]) -> str:
    head = f"{'slider':<8}{'grey max':>9}{'grey mean':>10}{'colour max':>11}{'colour mean':>12}{'target':>36}  verdict"
    lines = [head]
    for r in rows:
        target = ", ".join(f"{m} {limit:.1f}" for m, limit in r["targets"]) or "-"
        name = f"{r['slider']}{'+' if r['sign'] > 0 else '-'}"
        verdict = r["verdict"] + (f" ({r['note']})" if r["note"] else "")
        lines.append(f"{name:<8}{r['grey_max']:>9.2f}{r['grey_mean']:>10.2f}{r['colour_max']:>11.2f}"
                     f"{r['colour_mean']:>12.2f}{target:>36}  {verdict}")
    return "\n".join(lines)


def detail_table(results: list[dict]) -> str:
    lines = [f"{'edit':<6}{'sliders':<24}{'grey max':>9}{'grey mean':>10}{'colour max':>11}{'colour mean':>12}"]
    for r in results:
        lines.append(f"{r['id']:<6}{r['label']:<24}{r['grey_max']:>9.2f}{r['grey_mean']:>10.2f}"
                     f"{r['colour_max']:>11.2f}{r['colour_mean']:>12.2f}")
    return "\n".join(lines)


def main(argv: list[str]) -> int:
    if any(a in ("-h", "--help") for a in argv):
        print(HELP, end="")
        return 0
    opts = {"--manifest": None, "--measurements": None, "--only": ""}
    flags = {"--details": False, "--check": False, "--json": False}
    it = iter(argv)
    for arg in it:
        if arg in flags:
            flags[arg] = True
        elif arg in opts:
            opts[arg] = next(it, None)
        else:
            print(f"{PROG}: error: unknown argument {arg}\n{HELP}", end="", file=sys.stderr)
            return 2
    if not opts["--manifest"] or not opts["--measurements"]:
        print(HELP, end="", file=sys.stderr)
        return 2
    only = {c for c in opts["--only"].split(",") if c}
    if only - set(KEYS):
        print(f"{PROG}: error: unknown slider codes {sorted(only - set(KEYS))}; known: {', '.join(KEYS)}",
              file=sys.stderr)
        return 2
    try:
        doc = json.loads(Path(opts["--measurements"]).read_text(encoding="utf-8"))
        results = run(Path(opts["--manifest"]), doc, only, lambda m: print(f"rendering {m}", file=sys.stderr))
    except (OSError, ValueError, KeyError) as error:
        print(f"{PROG}: error: {type(error).__name__}: {error}", file=sys.stderr)
        return 1
    rows = summarise(results)
    judged = [r for r in rows if r["targets"]]
    bad = [r for r in judged if r["verdict"] != "ok"]
    if flags["--json"]:
        print(json.dumps({"summary": rows, "edits": results}, indent=1))
    else:
        print(f"{len(judged) - len(bad)} of {len(judged)} judged sliders within target, "
              f"{len(results)} edits rendered")
        print(table(rows))
        if flags["--details"]:
            print()
            print(detail_table(results))
    return 1 if (flags["--check"] and bad) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
