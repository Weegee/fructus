# SPDX-License-Identifier: GPL-3.0-or-later
"""Fits method C of Auto from the training pairs: one recipe of slider values and the two linear models that scale its
light and its colour part per picture. The honest number is a 5-fold cross-validation: recipe, strengths and models
come from four parts, the fifth is rendered with the predicted strengths."""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Callable

import numpy as np

import automap

FIXED_KEYS = ("warmth", "tint")
KEYS = automap.LIGHT_KEYS + automap.COLOUR_KEYS + FIXED_KEYS
FIT_EDGE, SCORE_EDGE = 256, 512  # the search renders small, the scores at the size of the measure image
FOLDS, FOLD_SEED = 5, 20261222
MAX_STRENGTH = 4.0
KEEP_GAIN = 0.01  # a slider stays only if the cross-validation without it is worse by more than this
RIDGE = 1.0
LIGHT_FEATURES, COLOUR_FEATURES = ("L25", "L50", "L75"), ("L50", "chroma")

Strengths = dict[str, tuple[float, float]]  # picture id -> light, colour
Score = Callable[..., list[float]]  # score([(id, slider values)], edge) -> distances


def values(recipe: dict, light: float = 1.0, colour: float = 1.0) -> dict[str, int]:
    """The whole slider values of the recipe at these strengths, zeros left out."""
    out = {}
    for key, v in recipe.items():
        factor = light if key in automap.LIGHT_KEYS else colour if key in automap.COLOUR_KEYS else 1.0
        n = automap.rnd(automap.clamp(v * factor, *automap.RANGES[key]))
        if n:
            out[key] = n
    return out


# -- rendering, side by side -------------------------------------------------------------------------

_WORKER: dict = {}


def prepare(task: tuple) -> tuple[str, str]:
    """Writes source and target of one pair at both sizes to `folder`; the workers map these files and share them."""
    from auto import data
    from auto_fit import to_lab_p3
    pid, original, result, primaries, folder = task
    (source, _), (ios, ios_primaries) = data.load_rgba(original), data.load_rgba(result)
    for edge in (FIT_EDGE, SCORE_EDGE):
        lin = data.downscale(data.SRGB_LUT[source[..., :3]], edge)
        target = data.downscale(data.SRGB_LUT[ios[..., :3]], edge)
        if lin.shape != target.shape:
            raise ValueError(f"{pid}: original and result differ in size")
        np.save(folder / f"{pid}-{edge}-source.npy", np.dstack([lin, np.ones(lin.shape[:2], np.float32)]).astype(np.float32))
        np.save(folder / f"{pid}-{edge}-target.npy", to_lab_p3(target, ios_primaries or "srgb"))
    return pid, primaries


def start_worker(folder: Path, primaries: dict[str, str]) -> None:
    import fructus_render as fr
    _WORKER.update(fr=fr, renderer=fr.Renderer(), primaries=primaries, images={
        (pid, edge): tuple(np.load(folder / f"{pid}-{edge}-{kind}.npy", mmap_mode="r") for kind in ("source", "target"))
        for pid in primaries for edge in (FIT_EDGE, SCORE_EDGE)})


def distance(task: tuple) -> float:
    """Mean CIEDE2000 between the render with these sliders and the iPhone result."""
    from auto.colour import delta_e2000
    from auto_fit import to_lab_p3
    pid, sliders, edge = task
    source, target = _WORKER["images"][pid, edge]
    primaries = _WORKER["primaries"][pid]
    params = _WORKER["fr"].Params(sliders=dict(sliders), primaries=primaries, transfer=1, dither=0.0)
    out = _WORKER["renderer"].render(source, params)[0]
    if edge == FIT_EDGE:  # the search reads every second pixel per direction, the scores read all
        out, target = out[::2, ::2], target[::2, ::2]
    return float(delta_e2000(to_lab_p3(out, primaries), target).mean())


def measure(pid: str, sliders: dict) -> np.ndarray:
    params = _WORKER["fr"].Params(sliders=dict(sliders), primaries=_WORKER["primaries"][pid], transfer=1)
    return _WORKER["renderer"].measure(_WORKER["images"][pid, SCORE_EDGE][0], params)


def features(pid: str) -> dict[str, float]:
    return automap.lab_statistics(np.asarray(measure(pid, {})[..., :3], np.float64), _WORKER["primaries"][pid])


def protected(task: tuple) -> tuple[dict[str, int], bool]:
    """The values after the highlight protection of method C, and whether it shrank any."""
    pid, raw, protect = task
    kept = automap._protect_clipping(automap._cached(lambda s: measure(pid, s)), {}, raw, list(raw), protect,
                                     _WORKER["primaries"][pid], against_start=True)
    out = values(kept)
    return out, out != values(raw)


class Scorer:
    """Distances over a process pool; every render is made once."""

    def __init__(self, pool):
        self.pool, self.cache = pool, {}

    def __call__(self, tasks: list[tuple[str, dict]], edge: int = FIT_EDGE) -> list[float]:
        keys = [(pid, tuple(sorted(s.items())), edge) for pid, s in tasks]
        new = [k for k in dict.fromkeys(keys) if k not in self.cache]
        self.cache.update(zip(new, self.pool.map(distance, new, chunksize=8)))
        return [self.cache[k] for k in keys]


# -- the fit -------------------------------------------------------------------------------------------

def fit_recipe(score: Score, ids: list[str], st: Strengths, keys: tuple[str, ...], start: dict | None = None,
               steps: tuple[int, ...] = (16, 8, 4, 2, 1), rounds: int = 4) -> dict[str, float]:
    """Coordinate descent on the mean distance: slider by slider, going on in a direction while it helps."""
    def mean(recipe: dict) -> float:
        return float(np.mean(score([(i, values(recipe, *st[i])) for i in ids])))

    current = {k: (start or {}).get(k, 0) for k in keys}
    best = mean(current)
    for _ in range(rounds):
        before = best
        for step in steps:
            moved = True
            while moved:
                moved = False
                for key in keys:
                    for sign in (1, -1):
                        gained = False
                        while True:
                            trial = {**current, key: automap.clamp(current[key] + sign * step, -100, 100)}
                            d = mean(trial)
                            if d >= best - 1e-4:
                                break
                            current, best, gained, moved = trial, d, True, True
                        if gained:
                            break
        if before - best < 0.005:
            break
    return current


def fit_strengths(score: Score, ids: list[str], recipe: dict, start: Strengths | None = None,
                  steps: tuple[float, ...] = (0.5, 0.25, 0.1, 0.05)) -> Strengths:
    """The best light and colour strength of every picture for this recipe."""
    st = {i: (start or {}).get(i, (1.0, 1.0)) for i in ids}
    best = dict(zip(ids, score([(i, values(recipe, *st[i])) for i in ids])))
    for step in steps:
        for _ in range(6):
            moved = False
            for which in (0, 1):
                trials = []
                for i in ids:
                    for sign in (1, -1):
                        t = list(st[i])
                        t[which] = automap.clamp(round(t[which] + sign * step, 4), 0.0, MAX_STRENGTH)
                        trials.append((i, (t[0], t[1])))
                for (i, t), d in zip(trials, score([(i, values(recipe, *t)) for i, t in trials])):
                    if d < best[i] - 1e-4:
                        best[i], st[i], moved = d, t, True
            if not moved:
                break
    return st


def ridge(x: np.ndarray, y: np.ndarray) -> dict:
    """Ridge regression with intercept on standardised columns, as auto.json holds it."""
    mean, std = x.mean(0), x.std(0) + 1e-9
    z = (x - mean) / std
    w = np.linalg.solve(z.T @ z + RIDGE * np.eye(z.shape[1]), z.T @ (y - y.mean()))
    return {"mean": mean.tolist(), "std": std.tolist(), "weights": w.tolist(), "intercept": float(y.mean())}


def fit_models(feats: dict[str, dict], st: Strengths) -> tuple[dict, dict]:
    ids = list(st)
    return tuple(ridge(np.array([[feats[i][k] for k in names] for i in ids]), np.array([st[i][j] for i in ids]))
                 for j, names in enumerate((LIGHT_FEATURES, COLOUR_FEATURES)))


def predict(models: tuple[dict, dict], f: dict) -> tuple[float, float]:
    return tuple(automap.strength(m, [f[k] for k in names], MAX_STRENGTH)
                 for m, names in zip(models, (LIGHT_FEATURES, COLOUR_FEATURES)))


@dataclass
class Fold:
    test: list[str]
    train: list[str]
    recipe: dict
    strengths: Strengths


def make_folds(groups: dict[str, str]) -> list[list[str]]:
    """The ids in FOLDS parts, each group spread over them."""
    rng = np.random.default_rng(FOLD_SEED)
    order = sorted(sorted(groups), key=lambda i: (groups[i], rng.random()))
    return [order[k::FOLDS] for k in range(FOLDS)]


def refine(score: Score, feats: dict, folds: list[Fold], keys: tuple[str, ...]) -> tuple[dict[str, float], list[Fold]]:
    """Every fold once more on `keys` from where it stands; the distances of the held-out pictures."""
    result, new = {}, []
    for f in folds:
        recipe = fit_recipe(score, f.train, f.strengths, keys, f.recipe, steps=(4, 2, 1), rounds=2)
        st = fit_strengths(score, f.train, recipe, f.strengths, steps=(0.1, 0.05))
        models = fit_models(feats, st)
        result.update(zip(f.test, score([(i, values(recipe, *predict(models, feats[i]))) for i in f.test], SCORE_EDGE)))
        new.append(Fold(f.test, f.train, recipe, st))
    return result, new


def fit(score: Score, feats: dict, groups: dict[str, str], say: Callable[[str], None]) -> dict:
    """Cross-validation, sliders left out one at a time, then recipe and models from all pictures."""
    ids = sorted(groups)
    one = {i: (1.0, 1.0) for i in ids}
    mean = lambda d: float(np.mean(list(d.values())))  # noqa: E731
    fixed, folds = {}, []
    for n, test in enumerate(make_folds(groups), 1):
        train = [i for i in ids if i not in test]
        first = fit_recipe(score, train, one, KEYS)
        fixed.update(zip(test, score([(i, values(first)) for i in test], SCORE_EDGE)))
        st = fit_strengths(score, train, first)
        recipe = fit_recipe(score, train, st, KEYS, first)
        folds.append(Fold(test, train, recipe, fit_strengths(score, train, recipe, st)))
        say(f"fold {n} of {FOLDS} fitted")
    keys, dropped = KEYS, []
    cv, folds = refine(score, feats, folds, keys)
    cv_all = mean(cv)
    while len(keys) > 1:
        trials = {k: refine(score, feats, folds, tuple(q for q in keys if q != k)) for k in keys}
        loss = {k: mean(t[0]) - mean(cv) for k, t in trials.items()}
        weakest = min(loss, key=loss.get)
        say("loss without " + ", ".join(f"{k} {v:+.3f}" for k, v in loss.items()))
        if loss[weakest] > KEEP_GAIN:
            break
        cv, folds = trials[weakest]
        keys = tuple(k for k in keys if k != weakest)
        dropped.append(weakest)
    recipe = fit_recipe(score, ids, one, keys)
    st = fit_strengths(score, ids, recipe)
    for _ in range(2):
        recipe = fit_recipe(score, ids, st, keys, recipe)
        st = fit_strengths(score, ids, recipe, st)
    # Mean strength 1, so that the recipe reads as the typical edit.
    light, colour = (float(np.mean([st[i][j] for i in ids])) or 1.0 for j in (0, 1))
    recipe = {k: round(v * (light if k in automap.LIGHT_KEYS else colour if k in automap.COLOUR_KEYS else 1.0), 2)
              for k, v in recipe.items()}
    models = fit_models(feats, {i: (a / light, c / colour) for i, (a, c) in st.items()})
    return {"c": {"recipe": recipe, "maxStrength": MAX_STRENGTH, "light": models[0], "colour": models[1]},
            "cv": {"fixed": mean(fixed), "c_all_sliders": cv_all, "c": mean(cv), "per_pair": cv}, "dropped": dropped}
