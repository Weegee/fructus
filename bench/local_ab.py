#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""A/B benchmark of the local slider candidates (milestone M3): steps `run`, `tables` and `sheet`."""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path

os.environ.setdefault("PYOPENGL_PLATFORM", "egl")

PROG = "local_ab.py"
HELP = f"""Usage: {PROG} COMMAND [OPTIONS]

Runs the candidate shaders of bench/candidates/ for Shadows, Brilliance, Definition and Noise Reduction
with Mesa, calibrates each to the phone result, measures them and writes blind contact sheets.

Commands:
  run     calibrate and measure all candidates; writes results.json and the renders
  tables  print the result tables of a run, as text or Markdown
  sheet   write the blind contact sheets, the label key separately
  confirm write the second-round sheets: render chain, old candidate and phone result

Examples:
  Measure all four sliders:
    python3 bench/{PROG} run --data ~/Bilder/fructus-measurements --out ~/Bilder/fructus-measurements/local-ab
  Show the tables of that run:
    python3 bench/{PROG} tables ~/Bilder/fructus-measurements/local-ab/results.json
  Write the sheets for the visual check:
    python3 bench/{PROG} sheet --data ~/Bilder/fructus-measurements --run ~/Bilder/fructus-measurements/local-ab \\
        --out ~/Bilder/fructus-measurements/visual-check --key-dir ~/Bilder/fructus-measurements/key

  Confirm the colour fix of the chain (the key goes to another folder):
    python3 bench/{PROG} confirm --data ~/Bilder/fructus-measurements --run ~/Bilder/fructus-measurements/local-ab \\
        --out ~/Bilder/fructus-measurements/visual-check-2 --key-dir ~/Temp/key-2

Options:
  -h, --help   show this help; `COMMAND --help` shows the options of a command
Exit status: 0 done, 1 error, 2 usage error.
Docs: docs/development/rendering.md
"""
SLIDERS = ("SHA", "BRL", "DEF", "NRD")


def parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog=PROG, add_help=False)
    sub = p.add_subparsers(dest="command")
    run = sub.add_parser("run", add_help=True, help="calibrate and measure the candidates")
    run.add_argument("--data", required=True, type=Path, help="folder with manifest.json and images/ of the series")
    run.add_argument("--out", required=True, type=Path, help="folder for results.json and render/ (created)")
    run.add_argument("--measured", type=Path, help="measured.json of bench/measurements/analysis.py "
                     "(default: DATA/analysis/measured/measured.json)")
    run.add_argument("--sliders", default=",".join(SLIDERS), help="comma list of SHA, BRL, DEF, NRD (default: all)")
    tables = sub.add_parser("tables", add_help=True, help="print the tables of a run")
    tables.add_argument("results", type=Path, help="results.json of a run")
    tables.add_argument("--markdown", action="store_true", help="Markdown instead of aligned text")
    confirm = sub.add_parser("confirm", add_help=True, help="write the second-round sheets of the render chain")
    confirm.add_argument("--data", required=True, type=Path, help="folder with manifest.json and images/ of the series")
    confirm.add_argument("--run", required=True, type=Path, help="folder of the first run (results.json, render/): the old candidates")
    confirm.add_argument("--out", required=True, type=Path, help="folder for the sheets (created)")
    confirm.add_argument("--key-dir", required=True, type=Path,
                         help="folder for the label key (created); must not be the folder of the sheets")
    confirm.add_argument("--seed", type=int, default=None, help="seed of the label shuffle (default: random)")
    confirm.add_argument("--values", default="BRL:-100,DEF:100", help="comma list of SLIDER:VALUE, one sheet each")
    sheet = sub.add_parser("sheet", add_help=True, help="write the blind contact sheets")
    sheet.add_argument("--data", required=True, type=Path, help="folder with manifest.json and images/ of the series")
    sheet.add_argument("--run", required=True, type=Path, help="folder of a run (results.json, render/)")
    sheet.add_argument("--out", required=True, type=Path, help="folder for the sheets (created)")
    sheet.add_argument("--key-dir", required=True, type=Path,
                       help="folder for the label key (created); must not be the folder of the sheets")
    sheet.add_argument("--seed", type=int, default=None, help="seed of the label shuffle (default: random)")
    sheet.add_argument("--values", default="SHA:100,BRL:100,BRL:-100,DEF:100,NRD:100",
                       help="comma list of SLIDER:VALUE, one sheet each")
    return p


def error(message: str, code: int = 1) -> int:
    print(f"{PROG}: error: {message}", file=sys.stderr)
    return code


def cmd_run(args: argparse.Namespace) -> int:
    from local import runner
    sliders = [s for s in args.sliders.split(",") if s]
    unknown = [s for s in sliders if s not in SLIDERS]
    if unknown:
        return error(f"unknown slider {', '.join(unknown)}; use SHA, BRL, DEF or NRD", 2)
    data = args.data.expanduser()
    measured = (args.measured or data / "analysis" / "measured" / "measured.json").expanduser()
    for path in (data / "manifest.json", measured):
        if not path.is_file():
            return error(f"{path} not found")
    out = args.out.expanduser()
    doc = runner.run(data, measured, out, sliders)
    from local import report
    print(report.all_tables(doc))
    print(f"Wrote {out / 'results.json'} and {len(list((out / 'render').glob('*.png')))} renders", file=sys.stderr)
    return 0


def cmd_tables(args: argparse.Namespace) -> int:
    from local import report
    try:
        doc = json.loads(args.results.expanduser().read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        return error(str(e))
    print(report.all_tables(doc, args.markdown))
    if args.markdown:
        print(report.legend())
    return 0


def cmd_sheet(args: argparse.Namespace) -> int:
    from local import sheet
    try:
        values = [(v.split(":")[0], int(v.split(":")[1])) for v in args.values.split(",") if v]
    except (IndexError, ValueError):
        return error("--values takes SLIDER:VALUE pairs, for example SHA:100", 2)
    return sheet.write_sheets(args.data.expanduser(), args.run.expanduser(), args.out.expanduser(),
                              args.key_dir.expanduser(), values, args.seed)


def cmd_confirm(args: argparse.Namespace) -> int:
    from local import sheet
    try:
        values = [(v.split(":")[0], int(v.split(":")[1])) for v in args.values.split(",") if v]
    except (IndexError, ValueError):
        return error("--values takes SLIDER:VALUE pairs, for example BRL:-100", 2)
    return sheet.write_confirmation_sheets(args.data.expanduser(), args.run.expanduser(), args.out.expanduser(),
                                           args.key_dir.expanduser(), values, args.seed)


def main(argv: list[str]) -> int:
    if not argv or argv[0] in ("-h", "--help"):
        print(HELP, end="")
        return 0
    try:
        args = parser().parse_args(argv)
    except SystemExit as e:
        return 0 if e.code in (0, None) else 2
    if args.command is None:
        return error("a command is required: run, tables, sheet or confirm", 2)
    try:
        return {"run": cmd_run, "tables": cmd_tables, "sheet": cmd_sheet, "confirm": cmd_confirm}[args.command](args)
    except KeyboardInterrupt:
        return error("interrupted")
    except Exception as e:  # a GPU or file problem: one line, no trace
        if os.environ.get("LOCAL_AB_TRACE"):
            raise
        return error(f"{type(e).__name__}: {e}")


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
