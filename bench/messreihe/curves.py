#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes the curve tables of the point sliders from the measurements into sliders.json.

Reads `messwerte.json` (the output of `auswertung.py measure`) and replaces the "tables" key of
core/render/src/main/assets/shader/sliders.json; every other key stays as it is. The tables are
the model of Highlights, Shadows (negative) and Brightness (negative) in the shader chain:

- curve: output code over the input code on the grey ramp, 129 knots over the coded input;
- chroma: gain s of the colour patches in out - m' = s * (in - m) with m the plain mean of
  linear R, G, B, as a polynomial of the coded mean fitted to the patches, 33 knots.
"""

from __future__ import annotations

import importlib.util
import json
import sys
from pathlib import Path

import numpy as np

PROG = "curves.py"
HERE = Path(__file__).resolve().parent
DEFAULT_OUT = HERE.parent.parent / "core" / "render" / "src" / "main" / "assets" / "shader" / "sliders.json"
CURVE_KNOTS = 129
CHROMA_KNOTS = 33
SOURCES = {  # table name: (series code, measured values)
    "highlights": ("HIG", (-100, -50, 50, 100)),
    "shadows": ("SHA", (-100, -50)),
    "brightnessDown": ("BRT", (-100, -50)),
}
CHROMA_DEGREE = 3
MIN_CHROMA = 0.12  # patches closer to grey say little about the chroma gain
MAX_DIRECTION_ERROR = 0.03  # patches whose chroma direction changed (clipped) are left out

HELP = f"""usage: {PROG} MESSWERTE_JSON [--out FILE]

Fits the curve tables of Highlights, Shadows and Brightness from the measurements and writes
them into sliders.json.

Example:
  Write the tables into the file the app and bench/ read:
    python3 -I bench/messreihe/{PROG} ~/Bilder/fructus-messreihe/auswertung/messwerte/messwerte.json

Options:
  --out FILE   sliders.json to update (default: the one in core/render/src/main/assets/shader)
  -h, --help   show this help
"""


def load_auswertung():
    spec = importlib.util.spec_from_file_location("auswertung", HERE / "auswertung.py")
    module = importlib.util.module_from_spec(spec)
    sys.modules["auswertung"] = module
    spec.loader.exec_module(module)
    return module


def encode(y: np.ndarray) -> np.ndarray:
    y = np.maximum(y, 0.0)
    return np.where(y <= 0.0031308, y * 12.92, 1.055 * np.maximum(y, 1e-12) ** (1 / 2.4) - 0.055)


def curve_knots(series, code: str, value: int) -> list[float]:
    """Output code (0 to 255) at the knots over the coded input, from the full grey ramp."""
    ramp = series.get(code, value)["features"]["ramp_full"]
    coded_in = encode(np.array(ramp["in"]["bin_y"]))
    coded_out = encode(np.clip(np.array(ramp["out"]["bin_y"]), 0.0, 1.2))
    knots = np.interp(np.arange(CURVE_KNOTS) / (CURVE_KNOTS - 1), coded_in, coded_out)
    knots[0] = 0.0
    return [round(float(v) * 255.0, 2) for v in np.clip(knots, 0.0, 1.0)]


def chroma_knots(series, code: str, value: int) -> list[float]:
    rec = series.get(code, value)
    colours_in, colours_out = series.colours(rec, "in"), series.colours(rec, "out")
    m_in, m_out = colours_in.mean(axis=1), colours_out.mean(axis=1)
    d_in, d_out = colours_in - m_in[:, None], colours_out - m_out[:, None]
    norm = (d_in * d_in).sum(axis=1)
    gain = (d_in * d_out).sum(axis=1) / np.maximum(norm, 1e-12)
    direction_error = np.abs(d_out - gain[:, None] * d_in).max(axis=1)
    use = (np.sqrt(norm) > MIN_CHROMA) & (direction_error < MAX_DIRECTION_ERROR)
    coded = encode(m_in)
    poly = np.polyfit(coded[use], gain[use], CHROMA_DEGREE)
    lo, hi = float(coded[use].min()), float(coded[use].max())
    at = np.clip(np.arange(CHROMA_KNOTS) / (CHROMA_KNOTS - 1), lo, hi)
    return [round(float(v), 4) for v in np.polyval(poly, at)]


def dump(value, indent: int = 0) -> str:
    """JSON with objects spread over lines and lists of numbers on one line."""
    pad = " " * (indent + 1)
    if isinstance(value, dict):
        items = [f'{pad}{json.dumps(k)}: {dump(v, indent + 1)}' for k, v in value.items()]
        return "{\n" + ",\n".join(items) + "\n" + " " * indent + "}"
    if isinstance(value, list) and value and isinstance(value[0], list):
        return "[\n" + ",\n".join(pad + dump(v, indent + 1) for v in value) + "\n" + " " * indent + "]"
    return json.dumps(value, separators=(",", ":")).replace(",", ", ") if isinstance(value, list) else json.dumps(value)


def build_tables(doc: dict) -> dict:
    series = load_auswertung().Series(doc)
    tables = {}
    for name, (code, values) in SOURCES.items():
        entry = {"values": list(values), "curve": [curve_knots(series, code, v) for v in values]}
        if name != "brightnessDown":
            entry["chroma"] = [chroma_knots(series, code, v) for v in values]
        tables[name] = entry
    return tables


def main(argv: list[str]) -> int:
    if argv and argv[0] in ("-h", "--help"):
        print(HELP, end="")
        return 0
    out, source = DEFAULT_OUT, None
    args = iter(argv)
    for arg in args:
        if arg == "--out":
            out = Path(next(args, ""))
        elif arg.startswith("-") or source is not None:
            print(HELP, end="", file=sys.stderr)
            return 2
        else:
            source = Path(arg)
    if source is None:
        print(HELP, end="", file=sys.stderr)
        return 2
    try:
        doc = json.loads(source.read_text(encoding="utf-8"))
        target = json.loads(out.read_text(encoding="utf-8"))
        target["tables"] = build_tables(doc)
        out.write_text(dump(target) + "\n", encoding="utf-8")
    except (OSError, ValueError, KeyError) as error:
        print(f"{PROG}: error: {type(error).__name__}: {error}", file=sys.stderr)
        return 1
    print(f"Wrote the tables of {', '.join(SOURCES)} to {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
