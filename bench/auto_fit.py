#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fits the slider values iOS Auto set from the iPhone photo pairs.

iOS hands back only the rendered result, no slider values. For every pair this script searches the whole
slider values that bring the fructus render of the original closest to the iOS result (mean CIEDE2000 at
512 px), then summarises which sliders Auto moves. `recipe` fits method C of Auto (auto/recipe.py) to the pairs.
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import tempfile
import time
from concurrent.futures import ProcessPoolExecutor
from dataclasses import replace
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

PROG = "auto_fit.py"
SLIDERS = ("exposure", "brilliance", "highlights", "shadows", "contrast", "brightness", "black_point",
           "saturation", "vibrance", "warmth", "tint")
STEPS = (32, 16, 8, 4, 2, 1)
MAX_ROUNDS = 8
MIN_GAIN = 0.01  # a round that lowers the distance by less ends the search
ADD_GAIN = 0.05  # a slider joins the fit only when it alone lowers the mean ΔE2000 by this much
MOVED = 3  # a slider counts as moved by Auto from this many steps
W_SHARE = 0.30  # a slider belongs to W when Auto moves it in at least this share of the pairs
MIN_PAIRS = 10  # fewer pairs carry no 5-fold cross-validation of a recipe
HAND_SLIDERS = {"Belichtung": "exposure", "Wärme": "warmth", "Kontrast": "contrast", "Sättigung": "saturation"}

EPILOG = f"""examples:
  Fit every pair (a few minutes, four renderers side by side):
    python3 bench/{PROG} fit --data ~/Bilder/fructus-auto-1 --out ~/Bilder/fructus-auto-1/analysis/fit --jobs 4
  Fit two pairs only:
    python3 bench/{PROG} fit --data ~/Bilder/fructus-auto-1 --out ~/Temp/fit --only ID,ID
  Show which sliders Auto moves:
    python3 bench/{PROG} summary --fit ~/Bilder/fructus-auto-1/analysis/fit
  Fit method C of Auto (about 25 minutes):
    python3 bench/{PROG} recipe --data ~/Bilder/fructus-auto-1 --out ~/Bilder/fructus-auto-1/analysis/recipe

exit status: 0 done, 1 data missing or unreadable, 2 wrong call"""


class DataError(Exception):
    pass


# -- the distance ------------------------------------------------------------------------------------

def to_lab_p3(lin: np.ndarray, primaries: str) -> np.ndarray:
    """Linear RGB in `primaries` to CIELAB, clipped to the Display P3 range first as the phone shows it."""
    from auto.colour import MATRICES, lin_to_xyz, xyz_to_lab
    p3 = lin_to_xyz(lin[..., :3], primaries) @ np.linalg.inv(MATRICES["p3"]).T
    return xyz_to_lab(lin_to_xyz(np.clip(p3, 0.0, 1.0), "p3"))


class Fitter:
    """Searches the slider values for one pair; caches every render it made."""

    def __init__(self, renderer, original: np.ndarray, primaries: str, target_lab: np.ndarray):
        import fructus_render as fr
        self.fr, self.renderer, self.primaries = fr, renderer, primaries
        h, w = original.shape[:2]
        self.source = np.dstack([original[..., :3], np.ones((h, w), np.float32)]).astype(np.float32)
        self.target = target_lab
        self.cache: dict[tuple, tuple[float, np.ndarray]] = {}

    def render(self, sliders: dict[str, int]) -> np.ndarray:
        params = self.fr.Params(sliders={k: v for k, v in sliders.items() if v}, primaries=self.primaries,
                                transfer=1, dither=0.0)
        return self.renderer.render(self.source, params)[0]

    def distance(self, sliders: dict[str, int]) -> float:
        key = tuple(sliders[k] for k in SLIDERS)
        if key not in self.cache:
            from auto.colour import delta_e2000
            d = delta_e2000(to_lab_p3(self.render(sliders), self.primaries), self.target)
            self.cache[key] = (float(d.mean()), d)
        return self.cache[key][0]

    def _climb(self, current: dict[str, int], best: float, keys: tuple[str, ...]) -> tuple[dict[str, int], float]:
        """Pattern search over `keys` with steps 32 down to 1: at each step the best move of any key in either
        direction is taken until none helps, then the next smaller step; the ladder repeats until a pass gains
        less than MIN_GAIN, at most MAX_ROUNDS times."""
        for _ in range(MAX_ROUNDS):
            before = best
            for step in STEPS:
                while True:
                    trials = []
                    for key in keys:
                        for sign in (1, -1):
                            value = max(-100, min(100, current[key] + sign * step))
                            if value != current[key]:
                                trial = {**current, key: value}
                                trials.append((self.distance(trial), trial))
                    if not trials:
                        break
                    d, trial = min(trials, key=lambda t: t[0])
                    if d >= best - 1e-9:
                        break
                    current, best = trial, d
            if before - best < MIN_GAIN:
                break
        return current, best

    def search(self, start: dict[str, int]) -> tuple[dict[str, int], float]:
        """Forward selection: starting from `start`, the slider that alone lowers the distance most joins the set,
        then all sliders of the set are refined together; this repeats until no slider gains ADD_GAIN.

        Several sliders have similar effects; adding them one at a time keeps every slider at 0 that the
        result does not need, so the values say which sliders iOS moved."""
        current = {k: int(start.get(k, 0)) for k in SLIDERS}
        best = self.distance(current)
        chosen = tuple(k for k in SLIDERS if current[k])
        if chosen:
            current, best = self._climb(current, best, chosen)
        while True:
            options = [(self._climb(current, best, (key,)), key) for key in SLIDERS if key not in chosen]
            if not options:
                break
            (trial, d), key = min(options, key=lambda o: o[0][1])
            if best - d < ADD_GAIN:
                break
            chosen += (key,)
            current, best = self._climb(trial, d, chosen)
        return current, best


# -- fitting the pairs -------------------------------------------------------------------------------

_RENDERER = None


def _renderer():
    global _RENDERER
    if _RENDERER is None:
        import fructus_render as fr
        _RENDERER = fr.Renderer()
    return _RENDERER


def hand_start(hand_edit: dict | None) -> dict[str, int]:
    if not hand_edit:
        return {}
    key = HAND_SLIDERS.get(hand_edit.get("slider", ""))
    return {key: int(hand_edit["value"])} if key else {}


def fit_pair(pair) -> dict:
    from auto import data, metrics
    original, _ = data.load_linear(pair.original, 512)
    result, prim_ios = data.load_linear(pair.result, 512)
    if original.shape != result.shape:
        raise DataError(f"{pair.id}: original {original.shape[:2]} and result {result.shape[:2]} differ in size")
    fitter = Fitter(_renderer(), original, pair.primaries, to_lab_p3(result, prim_ios or "srgb"))
    sliders, mean = fitter.search(hand_start(pair.hand_edit))
    d = fitter.cache[tuple(sliders[k] for k in SLIDERS)][1]
    fitted = fitter.render(sliders)
    return {
        "id": pair.id, "split": pair.split, "group": pair.group, "hand_edit": pair.hand_edit,
        "sliders": sliders, "de_mean": round(mean, 4), "de_p95": round(float(np.percentile(d, 95)), 4),
        "clip_orig": round(metrics.clipped_share(original, pair.primaries), 5),
        "clip_ios": round(metrics.clipped_share(result, prim_ios or "srgb"), 5),
        "clip_fit": round(metrics.clipped_share(fitted, pair.primaries), 5),
        "p99_orig": round(metrics.p99_luminance(original, pair.primaries), 5),
        "p99_ios": round(metrics.p99_luminance(result, prim_ios or "srgb"), 5),
        "renders": len(fitter.cache),
    }


def default_jobs() -> int:
    try:
        out = subprocess.run(["claude-jobs", "--profile", "gpu"], capture_output=True, text=True, timeout=30,
                             stdin=subprocess.DEVNULL)
        return max(1, min(4, int(out.stdout.strip())))
    except (OSError, ValueError, subprocess.SubprocessError):
        return 2


def load_series(folder: Path):
    from auto import data
    if not (folder / "manifest.json").is_file() or not (folder / "results" / "pairs.json").is_file():
        raise DataError(f"{folder} holds no manifest.json and results/pairs.json; "
                        "give the folder of the measurement series with --data")
    return data.load_pairs(folder)


def cmd_fit(args) -> int:
    pairs = load_series(args.data)
    if args.only:
        wanted = set(args.only.split(","))
        unknown = wanted - {p.id for p in pairs}
        if unknown:
            raise DataError(f"unknown or skipped ids: {', '.join(sorted(unknown))}; see manifest.json")
        pairs = [p for p in pairs if p.id in wanted]
    jobs = args.jobs or default_jobs()
    args.out.mkdir(parents=True, exist_ok=True)
    tty = sys.stderr.isatty()
    fits = {}
    with ProcessPoolExecutor(max_workers=min(jobs, max(1, len(pairs)))) as pool:
        for i, res in enumerate(pool.map(fit_pair, pairs), 1):
            fits[res["id"]] = res
            if tty:
                print(f"\r{i}/{len(pairs)} pairs fitted", end="", file=sys.stderr, flush=True)
    if tty:
        print(file=sys.stderr)
    skipped = getattr(pairs, "skipped", {}) if not args.only else {}
    out = args.out / "fit.json"
    out.write_text(json.dumps({"pairs": fits, "skipped": skipped}, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    mean = np.mean([f["de_mean"] for f in fits.values()]) if fits else float("nan")
    print(f"{len(fits)} pairs fitted, {len(skipped)} skipped, mean remaining ΔE2000 {mean:.2f}; wrote {out}")
    return 0


# -- the summary ---------------------------------------------------------------------------------------

def summarise(fit: dict) -> dict:
    pairs = list(fit["pairs"].values())
    rows = {}
    for key in SLIDERS:
        row = {}
        for split in ("all", "train", "test"):
            values = np.array([p["sliders"][key] for p in pairs if split == "all" or p["split"] == split], float)
            if len(values) == 0:
                row[split] = None
                continue
            row[split] = {"moved": round(float(np.mean(np.abs(values) >= MOVED)), 3),
                          "median": float(np.median(values)), "p10": float(np.percentile(values, 10)),
                          "p90": float(np.percentile(values, 90)), "n": len(values)}
        rows[key] = row
    w = [k for k in SLIDERS if rows[k]["all"] and rows[k]["all"]["moved"] >= W_SHARE]
    hand = []
    for p in pairs:
        start = hand_start(p.get("hand_edit"))
        for key, value in start.items():
            hand.append({"id": p["id"], "slider": key, "hand": value, "fitted": p["sliders"][key]})
    return {"sliders": rows, "W": w, "hand": hand, "pairs": len(pairs),
            "de_mean": round(float(np.mean([p["de_mean"] for p in pairs])), 3) if pairs else None,
            "skipped": fit.get("skipped", {})}


def cmd_summary(args) -> int:
    path = args.fit / "fit.json"
    if not path.is_file():
        raise DataError(f"{path} is missing; run `{PROG} fit --out {args.fit}` first")
    s = summarise(json.loads(path.read_text(encoding="utf-8")))
    if args.json:
        print(json.dumps(s, indent=1, ensure_ascii=False))
        return 0
    print(f"{s['pairs']} pairs, {len(s['skipped'])} skipped, mean remaining ΔE2000 {s['de_mean']}")
    print()
    print(f"{'slider':<12} {'moved all':>9} {'train':>6} {'test':>6} {'median':>7} {'p10':>6} {'p90':>6}")
    for key, row in s["sliders"].items():
        a = row["all"]
        tr = row["train"]["moved"] if row["train"] else float("nan")
        te = row["test"]["moved"] if row["test"] else float("nan")
        print(f"{key:<12} {a['moved']:>9.2f} {tr:>6.2f} {te:>6.2f} {a['median']:>7.1f} {a['p10']:>6.1f} {a['p90']:>6.1f}")
    print()
    print("W: " + (", ".join(s["W"]) or "(none)"))
    if s["hand"]:
        print()
        print("hand edits (value before Auto, fitted value after Auto):")
        for h in s["hand"]:
            print(f"  {h['id']}: {h['slider']} {h['hand']:+d} -> {h['fitted']:+d}")
    return 0


# -- method C ------------------------------------------------------------------------------------------

def recipe_pairs(pairs, targets: Path | None) -> list:
    """The training pairs without a hand edit; with `targets` those that have an image named ID.* there, as target."""
    chosen = [p for p in pairs if p.split == "train" and not p.hand_edit]
    if targets is not None:
        if not targets.is_dir():
            raise DataError(f"{targets} is no folder; give the folder of the target images with --targets")
        files = {f.stem: f for f in sorted(targets.iterdir()) if f.suffix.lower() in (".jpg", ".jpeg", ".png")}
        chosen = [replace(p, result=files[p.id]) for p in chosen if p.id in files]
    if len(chosen) < MIN_PAIRS:
        raise DataError(f"{len(chosen)} training pairs found, the fit needs at least {MIN_PAIRS}")
    return chosen


def cmd_recipe(args) -> int:
    import automap
    from auto import recipe
    pairs = recipe_pairs(load_series(args.data), args.targets)
    protect = automap.load()["c"]["protect"]
    jobs = args.jobs or default_jobs()
    args.out.mkdir(parents=True, exist_ok=True)
    began = time.monotonic()

    def say(text: str) -> None:
        print(f"{time.monotonic() - began:5.0f} s  {text}", file=sys.stderr, flush=True)

    with tempfile.TemporaryDirectory(prefix="auto-recipe-") as tmp:
        folder = Path(tmp)
        # Files instead of images in every process: those would take 1.6 GB each.
        with ProcessPoolExecutor(jobs, max_tasks_per_child=2) as pool:
            primaries = dict(pool.map(recipe.prepare, [(p.id, p.original, p.result, p.primaries, folder) for p in pairs]))
        say(f"{len(pairs)} pairs prepared, {jobs} renderers")
        with ProcessPoolExecutor(jobs, initializer=recipe.start_worker, initargs=(folder, primaries)) as pool:
            feats = dict(zip(primaries, pool.map(recipe.features, primaries)))
            score = recipe.Scorer(pool)
            result = recipe.fit(score, feats, {p.id: p.group for p in pairs}, say)
            c = result["c"]
            tasks = []
            for pid in primaries:
                light, colour = recipe.predict((c["light"], c["colour"]), feats[pid])
                factor = {**dict.fromkeys(automap.LIGHT_KEYS, light), **dict.fromkeys(automap.COLOUR_KEYS, colour)}
                raw = {k: automap.clamp(v * factor.get(k, 1.0), *automap.RANGES[k]) for k, v in c["recipe"].items()}
                tasks.append((pid, raw, protect))
            kept = list(pool.map(recipe.protected, tasks))
            distances = score([(pid, v) for pid, (v, _) in zip(primaries, kept)], recipe.SCORE_EDGE)
    result["protected"] = {"de_mean": float(np.mean(distances)), "shrunk": sum(shrunk for _, shrunk in kept)}
    result["pairs"] = len(pairs)
    out = args.out / "recipe.json"
    out.write_text(json.dumps(result, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    cv = result["cv"]
    print(f"{len(pairs)} pairs, mean ΔE2000 to the target")
    print(f"{'fixed recipe':<26} {cv['fixed']:>6.3f}  cross-validated")
    print(f"{'method C, all sliders':<26} {cv['c_all_sliders']:>6.3f}  cross-validated")
    print(f"{'method C':<26} {cv['c']:>6.3f}  cross-validated")
    print(f"{'after the highlight limit':<26} {result['protected']['de_mean']:>6.3f}  on the fitted pictures")
    print(f"{'shrunk pictures':<26} {result['protected']['shrunk']:>6d}")
    print()
    print("recipe: " + ", ".join(f"{k} {v:+g}" for k, v in c["recipe"].items()))
    print("left out: " + (", ".join(result["dropped"]) or "(none)"))
    print(f"wrote {out}")
    return 0


# -- the command line ----------------------------------------------------------------------------------

def parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog=PROG, description=(__doc__ or "").splitlines()[0], epilog=EPILOG,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="command", required=True, metavar="COMMAND")
    f = sub.add_parser("fit", help="fit the slider values of every pair, write OUT/fit.json")
    f.add_argument("--data", type=Path, required=True, help="folder of the measurement series (manifest.json, results/)")
    f.add_argument("--out", type=Path, required=True, help="folder for fit.json")
    f.add_argument("--jobs", type=int, default=0, help="renderers side by side (default: claude-jobs --profile gpu, at most 4)")
    f.add_argument("--only", help="comma-separated manifest ids")
    s = sub.add_parser("summary", help="show which sliders Auto moves, and the set W")
    s.add_argument("--fit", type=Path, required=True, help="folder holding fit.json")
    s.add_argument("--json", action="store_true", help="print the summary as JSON")
    r = sub.add_parser("recipe", help="fit method C of Auto to the training pairs, write OUT/recipe.json")
    r.add_argument("--data", type=Path, required=True, help="folder of the measurement series (manifest.json, results/)")
    r.add_argument("--out", type=Path, required=True, help="folder for recipe.json")
    r.add_argument("--targets", type=Path, help="folder of other target images, named ID.jpg (default: the iOS results)")
    r.add_argument("--jobs", type=int, default=0, help="renderers side by side (default: claude-jobs --profile gpu, at most 4)")
    return p


def main(argv: list[str] | None = None) -> int:
    args = parser().parse_args(argv)
    try:
        return {"fit": cmd_fit, "summary": cmd_summary, "recipe": cmd_recipe}[args.command](args)
    except (DataError, OSError, ValueError, KeyError) as error:
        print(f"{PROG}: error: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    os.environ.setdefault("PYOPENGL_PLATFORM", "egl")
    sys.exit(main())
