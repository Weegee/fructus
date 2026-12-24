# SPDX-License-Identifier: GPL-3.0-or-later
"""The looks of milestone M8: working names, where each one starts, and the build that fits them.

The names are the owner's final choice (one English adjective each, the same in every language); the number is the place in the strip (1 is the body filter Athletic, 2 is Bright, which has no look).
A look starts from one of two sources:
  table   a measured 33 x 33 x 33 table of the iPhone series (local only, never in the repo); the
          look is fitted to it and only the fitted parameters are kept (measurements-evidence.md, Filters)
  recipe  a CSS recipe from css_recipes.json (CSSgram values, MIT, or own values)
"""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

import numpy as np

from . import css, fit
from .model import LOOKS_DIR, FilterGpu, Look, NodeEvaluator


@dataclass(frozen=True)
class Entry:
    order: int
    id: str
    label: str              # German working name on the sheets
    table: str = ""         # id of the measured table (D01 ...), empty for a recipe
    mono: tuple[float, ...] = ()  # channel mix of a black-and-white look in linear light (start of the fit)
    optional: bool = False
    recipe: str = ""        # id in css_recipes.json when it differs from the key (the recipes keep their old names)

    @property
    def file(self) -> str:
        return f"{self.id}.json"


CATALOG = (
    Entry(3, "strong", "Strong", table="D01"),
    Entry(4, "sunny", "Sunny", table="D02"),
    Entry(5, "cold", "Cold", table="D03"),
    Entry(6, "moody", "Moody", table="D04"),
    Entry(7, "analog", "Analog", recipe="film-warm"),
    Entry(8, "matte", "Matte"),
    Entry(9, "airy", "Airy"),
    Entry(12, "nostalgic", "Nostalgic", recipe="split-retro"),
    Entry(10, "rosy", "Rosy", recipe="rose"),
    Entry(11, "gritty", "Gritty", recipe="rough"),
    Entry(14, "classic", "Classic", table="D07", mono=(0.222, 0.707, 0.071)),
    Entry(15, "dark", "Dark", table="D09", mono=(0.25, 0.80, -0.05)),
    Entry(13, "retro", "Retro", recipe="compact-cam", optional=True),
)


def find_table(directory: Path, table_id: str) -> np.ndarray:
    """The table file D01_*.npy of the local series folder, float64, indexed [b, g, r]."""
    files = sorted(Path(directory).glob(f"{table_id}_*.npy"))
    if not files:
        raise FileNotFoundError(f"no table {table_id}_*.npy in {directory}")
    return np.load(files[0]).astype(np.float64)


def build(entry: Entry, evaluator: NodeEvaluator, tables: Path | None, log=None) -> Look:
    """Fits one look and returns it with origin and fit error."""
    recipes = css.load_recipes()
    start = Look(id=entry.id, number=entry.order, label=entry.label)
    if entry.table:
        if tables is None:
            raise ValueError(f"look {entry.id} needs the measured tables: pass --tables")
        target = find_table(tables, entry.table)
        start.origin = (f"fitted to the measured table {entry.table} of the iPhone series; starting recipe in "
                        f"docs/development/measurements-evidence.md (Filters)")
        if entry.mono:
            start.mixer = np.tile(np.array(entry.mono), (3, 1))
        extras = {}
    else:
        recipe = recipes[entry.recipe or entry.id]
        target = css.css_target(recipe)
        if entry.recipe == "compact-cam":
            start.origin = "own recipe in css_recipes.json, fitted to its node table"
        else:
            start.origin = ("fitted to the CSS recipe in css_recipes.json (CSSgram values, MIT licence, "
                            "bench/filter/CSSGRAM-LICENSE.md)")
        extras = recipe
    result = fit.fit_look(evaluator, start, target, mono=bool(entry.mono), log=log)
    look = result.look
    err = fit.errors(evaluator, look, target)
    look.fit = {"target": entry.table or "recipe", **fit.summary(err), "stages": result.stage_means}
    if "vignette" in extras:
        look.vignette, look.vignette_r0, look.vignette_r1 = extras["vignette"]
    if "grain" in extras:
        look.grain, look.grain_size = extras["grain"]
    return look


def build_all(out: Path, tables: Path | None, only: set[str] | None = None, log=None) -> list[Look]:
    gpu = FilterGpu()
    evaluator = NodeEvaluator(gpu)
    looks = []
    out.mkdir(parents=True, exist_ok=True)
    for entry in CATALOG:
        if only and entry.id not in only:
            continue
        if entry.table and tables is None:
            if log:
                log(f"{entry.id}: skipped, needs --tables")
            continue
        if log:
            log(f"{entry.id}: fitting")
        look = build(entry, evaluator, tables, log)
        look.save(out / entry.file)
        looks.append(look)
        if log:
            log(f"{entry.id}: dE_ok x 100 mean {look.fit['mean']}, p95 {look.fit['p95']}, max {look.fit['max']}")
    return looks
