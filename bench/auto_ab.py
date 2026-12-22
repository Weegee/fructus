#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Measures the Auto methods A and C against the iPhone results, sets the highlight limit of A, writes blind sheets of
the test pictures with a form for the owner's pick and scores the filled-in form. Candidate B was dropped after the blind check of 2026-12-16
(docs/development/decisions/auto.md); the run of that check is kept with the data."""

from __future__ import annotations

import argparse
import json
import math
import os
import random
import re
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np

os.environ.setdefault("PYOPENGL_PLATFORM", "egl")
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

PROG = "auto_ab.py"
RENDER_EDGE = 2048
MEASURE_EDGE = 512  # long edge of the measure image (analysis image of the chain)
CELL_EDGE = 1400  # long edge of one version on a sheet
OVERVIEW_BYTES = 1 << 20
LABELS = ("W", "X", "Y", "Z")
CANDIDATES = ("a", "c")
VERSIONS = ("original", "ios", *CANDIDATES)
FORM = "antworten.txt"  # German like the sheets: only the owner fills it in
NONE = "keines"
# The rule of the blind check, set on 2026-12-22 before any result (docs/development/decisions/auto.md).
RULE_SHEETS = 24
RULE_WINS = 7  # C is a favourite on at least this many sheets, and at least as often as the iPhone
RULE_TOO_BRIGHT = 2  # at most this many results of C are too bright
# The iPhone results the owner called too bright (claude-post e1d-2wv, 2026-12-16), as named in results/pairs.json.
TOO_BRIGHT = ("IMG_3985.jpg", "IMG_3979.jpg", "IMG_3946.jpg", "IMG_3949.jpg")
EPILOG = f"""examples:
  Measure methods A and C on every pair:
    python3 bench/{PROG} run --data ~/Bilder/fructus-auto-1 --out ~/Bilder/fructus-auto-1/analysis/ab
  Set the highlight limit of A from that run and write it to auto.json:
    python3 bench/{PROG} limit --data ~/Bilder/fructus-auto-1 --run ~/Bilder/fructus-auto-1/analysis/ab --write
  Write the blind sheets, the key into another folder:
    python3 bench/{PROG} sheet --data ~/Bilder/fructus-auto-1 --run ~/Bilder/fructus-auto-1/analysis/ab \\
        --out ~/Bilder/fructus-auto-1/blind --key-dir ~/Bilder/fructus-auto-1/blind-key
  Score the filled-in form of the sheets:
    python3 bench/{PROG} score --form ~/Bilder/fructus-auto-1/blind/antworten.txt --key-dir ~/Bilder/fructus-auto-1/blind-key
  Check the highlight limit of the picked method:
    python3 bench/{PROG} check --data ~/Bilder/fructus-auto-1 --run ~/Bilder/fructus-auto-1/analysis/ab --method c

exit status: 0 done, 1 error or a limit broken (check), 2 wrong call"""


class DataError(Exception):
    pass


# -- run -----------------------------------------------------------------------------------------------

_RENDERER = None


def _renderer():
    global _RENDERER
    if _RENDERER is None:
        import fructus_render as fr
        _RENDERER = fr.Renderer()
    return _RENDERER


def to_png_codes(lin: np.ndarray, primaries: str) -> np.ndarray:
    """Linear RGB in `primaries` to 8-bit sRGB codes; colours outside sRGB are clipped."""
    import automap
    return np.rint(automap.srgb_encode(np.clip(automap.to_srgb(lin[..., :3], primaries), 0.0, 1.0)) * 255).astype(np.uint8)


def from_png_codes(codes: np.ndarray) -> np.ndarray:
    import automap
    return automap.srgb_decode(codes[..., :3].astype(np.float64) / 255.0).astype(np.float32)


def run_pair(pair, cfg: dict) -> dict:
    """Methods A and C for one pair: values, renders at RENDER_EDGE and measures against the iPhone result."""
    import automap
    import fructus_render as fr
    from PIL import Image
    from auto import data, metrics
    from auto_fit import hand_start
    renderer = _renderer()
    rgba, _ = data.load_rgba(pair.original)
    current = hand_start(pair.hand_edit)

    def measure(sliders):
        return renderer.measure(rgba, fr.Params(sliders={k: v for k, v in sliders.items() if v}, primaries=pair.primaries))

    values = {m: automap.compute(measure, current, pair.primaries, pair.exposure_bias_ev, pair.gain_map, cfg, m)
              for m in CANDIDATES}
    lin = data.downscale(data.SRGB_LUT[rgba[..., :3]], RENDER_EDGE)
    h, w = lin.shape[:2]
    source = np.dstack([lin, np.ones((h, w), np.float32)]).astype(np.float32)
    # Auto replaces the values of W, so only the manual values outside W stay; every method has its own W.
    def kept(w_set):
        return {k: v for k, v in current.items() if k not in w_set}
    sliders = {"original": kept(cfg["sliders"]),
               **{m: {**kept(automap.method_settings(cfg, m)[0]), **values[m]} for m in CANDIDATES}}
    ios_rgba, ios_prim = data.load_rgba(pair.result)
    ios_lin = data.downscale(data.SRGB_LUT[ios_rgba[..., :3]], RENDER_EDGE)
    if ios_lin.shape[:2] != (h, w):
        ios_lin = from_png_codes(np.asarray(Image.fromarray(to_png_codes(ios_lin, ios_prim or "srgb")).resize((w, h), Image.Resampling.LANCZOS)))
        ios_prim = "srgb"
    folder = OUT / "render" / pair.id
    folder.mkdir(parents=True, exist_ok=True)
    # Measures in the primaries of each image, as the phone shows it; the PNGs for the sheets are sRGB.
    lins = {"ios": (ios_lin, ios_prim or "srgb")}
    for name, s in sliders.items():
        out = renderer.render(source, fr.Params(sliders={k: v for k, v in s.items() if v}, primaries=pair.primaries,
                                                transfer=1, dither=0.0))[0]
        lins[name] = (out[..., :3], pair.primaries)
    for name, (lin_img, prim) in lins.items():
        Image.fromarray(to_png_codes(lin_img, prim)).save(folder / f"{name}.png")
    # Clipping and P99 at the size of the measure image, where Auto keeps its limits; also at full size for the log.
    small = {name: (data.downscale(img, MEASURE_EDGE), prim) for name, (img, prim) in lins.items()}
    clip_orig = metrics.clipped_share(*small["original"])
    clip_orig_full = metrics.clipped_share(*lins["original"])
    result = {"id": pair.id, "split": pair.split, "group": pair.group, "origin": pair.origin, "values": values,
              "measures": {}}
    for name in ("original", *CANDIDATES, "ios"):
        de = metrics.delta_e(*lins[name], *lins["ios"])
        clip = metrics.clipped_share(*small[name])
        result["measures"][name] = {
            "de_mean": round(de["mean"], 4), "de_p95": round(de["p95"], 4),
            "clip_before": round(clip_orig, 5), "clip_after": round(clip, 5),
            "clip_increase": round(clip - clip_orig, 5),
            "clip_increase_full": round(metrics.clipped_share(*lins[name]) - clip_orig_full, 5),
            "p99": round(metrics.p99_luminance(*small[name]), 5),
            "p99_full": round(metrics.p99_luminance(*lins[name]), 5),
            "ssimulacra2": metrics.ssimulacra2(folder / "ios.png", folder / f"{name}.png"),
        }
    return result


OUT = Path()


def _init(out: Path):
    global OUT
    OUT = out


def table(results: dict) -> str:
    rows = ["split  version   ΔE mean  ΔE p95  clip +   P99    SSIMULACRA2"]
    for split in ("train", "test"):
        part = [r for r in results.values() if r["split"] == split]
        if not part:
            continue
        for name in ("ios", "original", *CANDIDATES):
            if name not in part[0]["measures"]:
                continue
            m = [r["measures"][name] for r in part]
            s2 = [x["ssimulacra2"] for x in m if x["ssimulacra2"] is not None]
            s2_text = f"{np.mean(s2):.1f}" if s2 else "-"
            rows.append(f"{split:<6} {name:<9} {np.mean([x['de_mean'] for x in m]):7.2f}"
                        f" {np.mean([x['de_p95'] for x in m]):7.2f} {np.mean([x['clip_increase'] for x in m]):7.4f}"
                        f" {np.mean([x['p99'] for x in m]):6.3f}   {s2_text}")
    return "\n".join(rows)


def need_series(data: Path):
    if not (data / "manifest.json").is_file() or not (data / "results" / "pairs.json").is_file():
        raise DataError(f"{data} holds no manifest.json and results/pairs.json; give the measurement series with --data")


def load_run(run: Path) -> dict:
    path = run / "metrics.json"
    if not path.is_file():
        raise DataError(f"{path} is missing; run `{PROG} run` first")
    return json.loads(path.read_text(encoding="utf-8"))


def cmd_run(args) -> int:
    import automap
    from auto import data
    from auto_fit import default_jobs
    need_series(args.data)
    cfg = automap.load()
    pairs = data.load_pairs(args.data)
    args.out.mkdir(parents=True, exist_ok=True)
    jobs = args.jobs or default_jobs()
    results, tty = {}, sys.stderr.isatty()
    with ProcessPoolExecutor(max_workers=min(jobs, max(1, len(pairs))), initializer=_init, initargs=(args.out,)) as pool:
        for i, res in enumerate(pool.map(run_pair, pairs, [cfg] * len(pairs)), 1):
            results[res["id"]] = res
            if tty:
                print(f"\r{i}/{len(pairs)} pairs measured", end="", file=sys.stderr, flush=True)
    if tty:
        print(file=sys.stderr)
    (args.out / "metrics.json").write_text(json.dumps(
        {"protect": cfg["protect"], "protect_c": automap.method_settings(cfg, "c")[1], "pairs": results}, indent=1) + "\n",
        encoding="utf-8")
    (args.out / "values.json").write_text(json.dumps({k: r["values"] for k, r in results.items()}, indent=1) + "\n",
                                          encoding="utf-8")
    print(table(results))
    print(f"{len(results)} pairs measured; wrote {args.out / 'metrics.json'} and the renders", file=sys.stderr)
    return 0


# -- limit ---------------------------------------------------------------------------------------------

def choose_limit(above: list[float], below: list[float]) -> tuple[float, int]:
    """The P99 limit between the values that must lie above it and those that must lie below, and the number of
    values on the wrong side. Separable: the middle of the gap; else the cut with the fewest errors, the lower
    one on a tie."""
    if above and below and max(below) < min(above):
        return (max(below) + min(above)) / 2.0, 0
    cuts = sorted(set(above) | set(below))
    candidates = [cuts[0] - 1e-3] + [(c + n) / 2.0 for c, n in zip(cuts, cuts[1:])] + [cuts[-1] + 1e-3]
    best = None
    for mid in candidates:
        errors = sum(v < mid for v in above) + sum(v > mid for v in below)
        if best is None or errors < best[1]:
            best = (mid, errors)
    assert best is not None
    return best


def choose_clip(increases: list[float], default: float = 0.005) -> float:
    positive = [x for x in increases if x > 0]
    return min(positive) / 2.0 if positive and min(positive) < default else default


def cmd_limit(args) -> int:
    import automap
    need_series(args.data)
    run = load_run(args.run)["pairs"]
    names = json.loads((args.data / "results" / "pairs.json").read_text(encoding="utf-8"))
    bright = {names[n]["id"] for n in TOO_BRIGHT if n in names}
    fit_path = args.data / "analysis" / "fit" / "fit.json"
    if not fit_path.is_file():
        raise DataError(f"{fit_path} is missing; run `auto_fit.py fit` first")
    fits = json.loads(fit_path.read_text(encoding="utf-8"))["pairs"]
    above, below, rows = [], [], []
    for pid, r in sorted(run.items()):
        p99 = r["measures"]["ios"]["p99"]
        if pid in bright:
            above.append(p99)
            rows.append((pid, p99, "too bright"))
        elif fits.get(pid, {}).get("sliders", {}).get("exposure", 0) > 0:
            below.append(p99)
            rows.append((pid, p99, "raised"))
    if not above or not below:
        raise DataError("no too bright or no raised pairs in this run; check --data and --run")
    limit, errors = choose_limit(above, below)
    clip = choose_clip([run[pid]["measures"]["ios"]["clip_increase"] for pid in bright if pid in run])
    width = max(len(pid) for pid, _, _ in rows)
    for pid, p99, kind in rows:
        side = "above" if p99 > limit else "below"
        wrong = (kind == "too bright") != (side == "above")
        print(f"{'✗' if wrong else ' '} {pid:<{width}} {kind:<10} P99 {p99:.4f} {side}")
    print(f"p99Limit {limit:.4f} ({errors} on the wrong side), maxClipIncrease {clip:.4f}")
    if args.write:
        d = automap.load()
        d["protect"]["p99Limit"] = round(limit, 4)
        d["protect"]["maxClipIncrease"] = round(clip, 5)
        automap.AUTO_PATH.write_text(automap.dump(d), encoding="utf-8")
        print(f"wrote protect to {automap.AUTO_PATH}")
    return 0


# -- sheet ---------------------------------------------------------------------------------------------

def shuffled(seed: int) -> dict[str, str]:
    order = list(VERSIONS)
    random.Random(seed).shuffle(order)
    return dict(zip(LABELS, order))


def build_sheet(number: int, cells: dict):
    from PIL import Image, ImageDraw
    from local.sheet import BACKGROUND, TEXT, font
    first = next(iter(cells.values()))
    scale = CELL_EDGE / max(first.size)
    cw, ch = round(first.width * scale), round(first.height * scale)
    gap, header, label = 16, 70, 52
    sheet = Image.new("RGB", (2 * cw + 3 * gap, header + 2 * (label + ch) + 3 * gap), BACKGROUND)
    draw = ImageDraw.Draw(sheet)
    draw.text((gap, 14), f"Bild {number}", fill=TEXT, font=font(36))
    for i, (lab, img) in enumerate(cells.items()):
        x = gap + (i % 2) * (cw + gap)
        y = header + (i // 2) * (label + ch + gap)
        draw.text((x, y + 6), lab, fill=TEXT, font=font(36))
        sheet.paste(img.convert("RGB").resize((cw, ch), Image.Resampling.LANCZOS), (x, y + label))
    return sheet


def overview(sheets: list, path: Path) -> None:
    from PIL import Image
    cols = math.ceil(math.sqrt(len(sheets)))
    rows = math.ceil(len(sheets) / cols)
    tw = 600
    th = max(round(s.height * tw / s.width) for s in sheets)
    grid = Image.new("RGB", (cols * tw, rows * th), (24, 24, 24))
    for i, s in enumerate(sheets):
        grid.paste(s.resize((tw, round(s.height * tw / s.width)), Image.Resampling.LANCZOS), ((i % cols) * tw, (i // cols) * th))
    for quality in (85, 75, 65, 55, 45, 35):
        grid.save(path, quality=quality)
        if path.stat().st_size <= OVERVIEW_BYTES:
            return
    grid.resize((grid.width // 2, grid.height // 2), Image.Resampling.LANCZOS).save(path, quality=60)


def form_text(count: int) -> str:
    """The questions of all sheets for claude-form: the favourites and the versions that are too bright."""
    boxes = "\n".join(f"[ ] {name}" for name in (*LABELS[:len(VERSIONS)], NONE))
    parts = [f"# Auto im Blindvergleich\n\n{count} Bögen, je Bogen zwei Fragen."]
    for n in range(1, count + 1):
        parts.append(f"### Bild {n}\n! bild-{n:02d}.jpg\nWelches Bild gefällt dir am besten? Bei Gleichstand mehrere.\n{boxes}")
        parts.append(f"### Bild {n}: zu hell\nWelche Bilder sind dir zu hell?\n{boxes}")
    return "\n\n".join(parts) + "\n"


def cmd_sheet(args) -> int:
    from PIL import Image
    run = load_run(args.run)["pairs"]
    tests = sorted(pid for pid, r in run.items() if r["split"] == "test")
    if len(tests) < 15:
        raise DataError(f"only {len(tests)} test pictures in the run; the blind check needs at least 15")
    if args.out.resolve() == args.key_dir.resolve():
        raise DataError("--out and --key-dir must differ: the key never lies next to the sheets")
    form = args.out / FORM
    if form.exists():
        raise DataError(f"{form} exists and may hold answers; rename it first")
    args.out.mkdir(parents=True, exist_ok=True)
    args.key_dir.mkdir(parents=True, exist_ok=True)
    seed = args.seed if args.seed is not None else random.SystemRandom().randrange(1 << 30)
    key, sheets = {"seed": seed, "sheets": {}}, []
    for number, pid in enumerate(tests, 1):
        labels = shuffled(seed + number)
        cells = {lab: Image.open(args.run / "render" / pid / f"{name}.png") for lab, name in labels.items()}
        sheet = build_sheet(number, cells)
        sheet.save(args.out / f"bild-{number:02d}.jpg", quality=90)
        sheets.append(sheet)
        key["sheets"][str(number)] = {"id": pid, "origin": run[pid].get("origin", ""), "labels": labels}
    overview(sheets, args.out / "uebersicht.jpg")
    (args.key_dir / "key.json").write_text(json.dumps(key, indent=1) + "\n", encoding="utf-8")
    form.write_text(form_text(len(tests)), encoding="utf-8")
    print(f"wrote {len(tests)} sheets, uebersicht.jpg and {FORM} to {args.out}; key in {args.key_dir / 'key.json'}")
    return 0


# -- score ---------------------------------------------------------------------------------------------

def read_form(text: str) -> dict[tuple[str, bool], set[str]]:
    """The crosses of every question: (sheet number, whether it asks for too bright) -> the crossed names."""
    answers, current = {}, None
    for line in text.splitlines():
        if line.startswith("#"):
            head = re.fullmatch(r"### Bild (\d+)(: zu hell)?", line.strip())
            current = answers.setdefault((head[1], bool(head[2])), set()) if head else None
        elif current is not None and (box := re.fullmatch(r"\[[xX]\] (\S+)", line.strip())):
            current.add(box[1])
    return answers


def verdict(favourites: dict[str, int], bright: dict[str, int]) -> str:
    if favourites["c"] >= RULE_WINS and bright["c"] <= RULE_TOO_BRIGHT:
        return "C wins" if favourites["c"] >= favourites["ios"] else "C beats A but not the iPhone; the owner decides"
    return "C does not win; no release"


def cmd_score(args) -> int:
    path = args.key_dir / "key.json"
    if not path.is_file():
        raise DataError(f"{path} is missing; give the key folder of `{PROG} sheet` with --key-dir")
    sheets = json.loads(path.read_text(encoding="utf-8"))["sheets"]
    answers = read_form(args.form.read_text(encoding="utf-8"))
    if {n for n, _ in answers} != set(sheets):
        raise DataError(f"{args.form} and {path} hold different sheets; give the form that belongs to the key")
    parts = ["all"] + [o for o in ("own", "free") if any(s.get("origin") == o for s in sheets.values())]
    names = (*VERSIONS, "none")
    count = {(part, bright, name): 0 for part in parts for bright in (False, True) for name in names}
    still_open = []
    for number, sheet in sheets.items():
        for bright in (False, True):
            marks = answers.get((number, bright), set())
            if not marks or (NONE in marks and len(marks) > 1) or not marks <= {*sheet["labels"], NONE}:
                still_open.append(number + (" (too bright)" if bright else ""))
                continue
            for mark in marks:
                name = "none" if mark == NONE else sheet["labels"][mark]
                for part in {"all", sheet.get("origin", "")} & set(parts):
                    count[part, bright, name] += 1
    if still_open:
        raise DataError(f"{len(still_open)} questions are open: {', '.join(still_open)}")
    print(f"{'':<14}" + "".join(f"{part + ' favourite':>16}{'too bright':>12}" for part in parts))
    for name in names:
        label = "no favourite" if name == "none" else name
        cells = (f"{count[part, False, name]:>16}{'' if name == 'none' else count[part, True, name]:>12}" for part in parts)
        print(f"{label:<14}{''.join(cells)}".rstrip())
    if len(sheets) != RULE_SHEETS:
        raise DataError(f"the rule needs {RULE_SHEETS} sheets, this form has {len(sheets)}")
    print()
    print(verdict(*({name: count["all", bright, name] for name in names} for bright in (False, True))))
    return 0


# -- check ---------------------------------------------------------------------------------------------

def broken_limits(run: dict, protect: dict, method: str) -> list[str]:
    found = []
    for pid, r in sorted(run.items()):
        if r["split"] != "test":
            continue
        m = r["measures"][method]
        if m["clip_increase"] > protect["maxClipIncrease"] + 0.0001:
            found.append(f"{pid}: clipped share grows by {m['clip_increase']:.4f}, limit {protect['maxClipIncrease']:.4f}")
        if method == "c":  # the limit holds whatever the exposure, but only for a result brighter than the original
            if m["p99"] > protect["p99Limit"] + 0.01 and m["p99"] > r["measures"]["original"]["p99"] + 0.001:
                found.append(f"{pid}: P99 {m['p99']:.4f} above the original, limit {protect['p99Limit']:.4f}")
        elif r["values"][method].get("exposure", 0) > 0 and m["p99"] > protect["p99Limit"] + 0.01:
            found.append(f"{pid}: P99 {m['p99']:.4f} after a raised exposure, limit {protect['p99Limit']:.4f}")
    return found


def cmd_check(args) -> int:
    import automap
    need_series(args.data)
    run = load_run(args.run)["pairs"]
    cfg = automap.load()
    method = args.method or cfg["method"]
    found = broken_limits(run, automap.method_settings(cfg, method)[1], method)
    for line in found:
        print(line)
    tests = sum(r["split"] == "test" for r in run.values())
    if found:
        print(f"{PROG}: error: method {method} breaks the highlight limit on {len(found)} of {tests} test pictures",
              file=sys.stderr)
        return 1
    print(f"method {method} keeps the highlight limit on all {tests} test pictures")
    return 0


def parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog=PROG, description=__doc__, epilog=EPILOG,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="command", required=True, metavar="COMMAND")
    r = sub.add_parser("run", help="measure methods A and C on every pair; writes metrics.json and the renders")
    r.add_argument("--data", type=Path, required=True, help="folder of the measurement series")
    r.add_argument("--out", type=Path, required=True, help="folder for metrics.json, values.json and render/")
    r.add_argument("--jobs", type=int, help="parallel GPU processes (default: claude-jobs, at most 4)")
    li = sub.add_parser("limit", help="set the highlight limit of A from a run")
    li.add_argument("--data", type=Path, required=True, help="folder of the measurement series")
    li.add_argument("--run", type=Path, required=True, help="folder of a run")
    li.add_argument("--write", action="store_true", help="write the limit to auto.json")
    s = sub.add_parser("sheet", help="write the blind sheets of the test pictures and their form")
    s.add_argument("--data", type=Path, required=True, help="folder of the measurement series")
    s.add_argument("--run", type=Path, required=True, help="folder of a run")
    s.add_argument("--out", type=Path, required=True, help="folder for the sheets")
    s.add_argument("--key-dir", type=Path, required=True, help="folder for key.json, not the sheet folder")
    s.add_argument("--seed", type=int, help="seed of the shuffled order (default: random)")
    o = sub.add_parser("score", help="count the answers of a filled-in form and apply the rule of the blind check")
    o.add_argument("--form", type=Path, required=True, help=f"the filled-in {FORM}")
    o.add_argument("--key-dir", type=Path, required=True, help="folder of key.json")
    c = sub.add_parser("check", help="check the highlight limit of a method on the test pictures")
    c.add_argument("--data", type=Path, required=True, help="folder of the measurement series")
    c.add_argument("--run", type=Path, required=True, help="folder of a run")
    c.add_argument("--method", choices=CANDIDATES, help="method to check (default: that of auto.json)")
    return p


def main(argv: list[str] | None = None) -> int:
    args = parser().parse_args(argv)
    for name in ("data", "out", "run", "key_dir", "form"):
        if getattr(args, name, None) is not None:
            setattr(args, name, getattr(args, name).expanduser())
    try:
        return {"run": cmd_run, "limit": cmd_limit, "sheet": cmd_sheet, "score": cmd_score, "check": cmd_check}[args.command](args)
    except (DataError, OSError) as e:
        print(f"{PROG}: error: {e}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print(f"{PROG}: error: interrupted", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
