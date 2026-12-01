#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Filter looks and the gym filter (milestone M8, bench only): steps `list`, `fit`, `render`, `sheet` and `time`."""

from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

os.environ.setdefault("PYOPENGL_PLATFORM", "egl")

PROG = "filter_ab.py"
HERE = Path(__file__).resolve().parent
LOOKS = HERE.parent / "core" / "render" / "src" / "main" / "assets" / "shader" / "looks"
HELP = f"""Usage: {PROG} COMMAND [OPTIONS]

Runs the filter looks (bench/filter/look.frag) and the gym filter "Gym" with Mesa, fits looks to
their targets and writes example sheets for the visual pick.

Commands:
  list    show the looks with their fit error
  fit     fit the looks to the measured tables and the CSS recipes; writes bench/filter/looks/
  render  render one photo with one look or with the gym filter
  sheet   write the sheets per photo: all looks at 100 with Gym at 50 and 100, and Gym at 25 to 100 with 200 % crops
  time    GPU time per look and for the gym filter on a 12 MP picture

Examples:
  Show the looks and their error:
    python3 bench/{PROG} list
  Write the sheets for the pick (photos stay outside the repository):
    python3 bench/{PROG} sheet --photos ~/Bilder/fructus-filter/bilder --out ~/Bilder/fructus-filter/blaetter
  Render one look at strength 70:
    python3 bench/{PROG} render photo.jpg --look 5 --strength 70 --out result.png
  Time every look on 12 MP:
    python3 bench/{PROG} time

Options:
  -h, --help   show this help; `COMMAND --help` shows the options of a command
Exit status: 0 done, 1 error, 2 usage error.
Docs: docs/entwicklung/entscheidungen/filters.md
"""


def parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog=PROG, add_help=False)
    sub = p.add_subparsers(dest="command")
    ls = sub.add_parser("list", add_help=True, help="show the looks with their fit error")
    ls.add_argument("--looks", type=Path, default=LOOKS, help="folder of look files (default: core/render/.../shader/looks)")
    fit = sub.add_parser("fit", add_help=True, help="fit the looks to their targets")
    fit.add_argument("--tables", type=Path, help="folder with the measured tables D01_*.npy ... (local only); "
                     "without it only the looks that start from a CSS recipe are fitted")
    fit.add_argument("--out", type=Path, default=LOOKS, help="folder for the look files (default: core/render/.../shader/looks)")
    fit.add_argument("--only", default="", help="comma list of look ids (default: all)")
    render = sub.add_parser("render", add_help=True, help="render one photo")
    render.add_argument("photo", type=Path)
    which = render.add_mutually_exclusive_group(required=True)
    which.add_argument("--look", help="look id or number")
    which.add_argument("--gym", action="store_true", help="the gym filter instead of a look")
    render.add_argument("--strength", type=float, default=100.0, help="0 to 100 (default: 100)")
    render.add_argument("--out", type=Path, required=True, help="result file, .png or .jpg")
    render.add_argument("--looks", type=Path, default=LOOKS, help="folder of look files")
    render.add_argument("--edge", type=int, default=0, help="scale the photo to this long edge first (default: keep)")
    sheet = sub.add_parser("sheet", add_help=True, help="write the example sheets")
    sheet.add_argument("--photos", type=Path, required=True, help="folder with the photos (.jpg)")
    sheet.add_argument("--out", type=Path, required=True, help="folder for the sheets (created)")
    sheet.add_argument("--looks", type=Path, default=LOOKS, help="folder of look files")
    sheet.add_argument("--gym", default="gym-,portrait-,privat", help="photos whose name starts with one of these get "
                       "the Gym sheets: whole picture at 25 to 100 and crops at 200 %% (comma list; default: gym-,portrait-,privat)")
    sheet.add_argument("--gym-only", action="store_true", help="write only the Gym sheets, no look sheets")
    tm = sub.add_parser("time", add_help=True, help="GPU time per look on a 12 MP picture")
    tm.add_argument("--looks", type=Path, default=LOOKS, help="folder of look files")
    tm.add_argument("--size", default="4000x3000", help="picture size WxH (default: 4000x3000, 12 MP)")
    tm.add_argument("--runs", type=int, default=9, help="runs per look; the median counts (default: 9)")
    return p


def error(message: str, code: int = 1) -> int:
    print(f"{PROG}: error: {message}", file=sys.stderr)
    return code


def info(message: str) -> None:
    print(message, file=sys.stderr)


# -- output ---------------------------------------------------------------------------------------------

def styled() -> bool:
    return sys.stdout.isatty() and "NO_COLOR" not in os.environ and os.environ.get("TERM") != "dumb"


def bold(text: str) -> str:
    return f"\033[1m{text}\033[0m" if styled() else text


def dim(text: str) -> str:
    return f"\033[2m{text}\033[0m" if styled() else text


def table(headers: list[str], rows: list[list[str]], right: set[int]) -> str:
    widths = [max(len(h), *(len(r[i]) for r in rows)) for i, h in enumerate(headers)]

    def line(cells: list[str]) -> str:
        return "  ".join(c.rjust(widths[i]) if i in right else c.ljust(widths[i]) for i, c in enumerate(cells)).rstrip()
    return "\n".join([bold(line(headers))] + [line(r) for r in rows])


def load_looks(folder: Path):
    from filter.model import load_looks as load
    folder = folder.expanduser()
    if not folder.is_dir():
        raise FileNotFoundError(f"{folder} is not a folder")
    looks = load(folder)
    if not looks:
        raise FileNotFoundError(f"no look files in {folder}; run `{PROG} fit` first")
    return looks


# -- commands -------------------------------------------------------------------------------------------

def cmd_list(args: argparse.Namespace) -> int:
    looks = load_looks(args.looks)
    rows = [[str(lk.number), lk.id, lk.label, str(lk.fit.get("mean", "")), str(lk.fit.get("p95", "")),
             str(lk.fit.get("max", "")), str(lk.fit.get("target", "")), f"{lk.grain:g}", f"{lk.vignette:g}"]
            for lk in looks]
    print(table(["no", "id", "working name", "mean", "p95", "max", "target", "grain", "vignette"], rows, {0, 3, 4, 5, 7, 8}))
    print(dim("dE_ok x 100 error over the 33 x 33 x 33 nodes of the target"))
    return 0


def cmd_fit(args: argparse.Namespace) -> int:
    from filter import catalog
    only = {v for v in args.only.split(",") if v} or None
    unknown = (only or set()) - {e.id for e in catalog.CATALOG}
    if unknown:
        return error(f"unknown look {', '.join(sorted(unknown))}; see `{PROG} list`", 2)
    tables = args.tables.expanduser() if args.tables else None
    if tables is not None and not tables.is_dir():
        return error(f"{tables} is not a folder")
    out = args.out.expanduser()
    looks = catalog.build_all(out, tables, only, log=info)
    rows = [[str(lk.number), lk.id, str(lk.fit["mean"]), str(lk.fit["p95"]), str(lk.fit["max"]), str(lk.fit["target"])]
            for lk in looks]
    print(table(["no", "id", "mean", "p95", "max", "target"], rows, {0, 2, 3, 4}))
    info(f"Wrote {len(looks)} look files to {out}")
    return 0


def pick(looks, ref: str):
    for lk in looks:
        if ref == lk.id or ref == str(lk.number):
            return lk
    raise KeyError(f"no look {ref}; use an id or a number from `{PROG} list`")


def cmd_render(args: argparse.Namespace) -> int:
    from PIL import Image
    from filter import model, sheet
    from filter.gym import GymJob
    if not 0 <= args.strength <= 100:
        return error("--strength takes a value from 0 to 100", 2)
    photo = args.photo.expanduser()
    if not photo.is_file():
        return error(f"{photo} not found")
    img = sheet.load_photo(photo, args.edge or None)
    gpu = model.FilterGpu()
    if args.gym:
        job = GymJob(gpu, model.rgba8(img))
        rendered = job.render_gym(args.strength)
    else:
        look = pick(load_looks(args.looks), args.look)
        job = model.LookJob(gpu, model.rgba8(img))
        rendered = job.render(look, args.strength)
    job.close()
    out = args.out.expanduser()
    out.parent.mkdir(parents=True, exist_ok=True)
    Image.fromarray(rendered.rgba[..., :3]).save(out, quality=95)
    info(f"Wrote {out} ({img.shape[1]} x {img.shape[0]} px, {rendered.ms:.1f} ms on the GPU)")
    return 0


def cmd_sheet(args: argparse.Namespace) -> int:
    from filter import model, sheet
    photos = sorted(p for p in args.photos.expanduser().iterdir() if p.suffix.lower() in (".jpg", ".jpeg", ".png"))
    if not photos:
        return error(f"no photos in {args.photos}")
    looks = load_looks(args.looks)
    out = args.out.expanduser()
    out.mkdir(parents=True, exist_ok=True)
    gpu = model.FilterGpu()
    prefixes = tuple(v for v in args.gym.split(",") if v)
    for n, photo in enumerate(photos, 1):
        info(f"[{n}/{len(photos)}] {photo.name}")
        written = [] if args.gym_only else [sheet.write_look_sheet(gpu, photo, looks, out, photo.stem)]
        if prefixes and photo.stem.startswith(prefixes):
            written.append(sheet.write_gym_sheet(gpu, photo, out, photo.stem))
            written.append(sheet.write_detail_sheet(gpu, photo, out, photo.stem))
        for path in written:
            print(path)
    return 0


def cmd_time(args: argparse.Namespace) -> int:
    from filter import model, sheet
    try:
        width, height = (int(v) for v in args.size.lower().split("x"))
    except ValueError:
        return error("--size takes WIDTHxHEIGHT, for example 4000x3000", 2)
    looks = load_looks(args.looks)
    gpu = model.FilterGpu()
    times = sheet.time_gpu(gpu, looks, width, height, args.runs)
    rows = [[str(lk.number), lk.id, f"{times[lk.id]:.1f}"] for lk in looks]
    rows += [["", key, f"{times[key]:.1f}"] for key in times if key.startswith("gym")]
    print(table(["no", "id", "GPU ms"], rows, {0, 2}))
    info(f"{width} x {height} px ({width * height / 1e6:.1f} MP), median of {args.runs} runs, {gpu.renderer_name}; "
         "look and output pass, without the shared linearize pass; gym-* rows are single stages")
    return 0


def main(argv: list[str]) -> int:
    if not argv:
        print(HELP, end="", file=sys.stderr)
        return 2
    if argv[0] in ("-h", "--help"):
        print(HELP, end="")
        return 0
    try:
        args = parser().parse_args(argv)
    except SystemExit as e:
        return 0 if e.code in (0, None) else 2
    if args.command is None:
        return error("a command is required: list, fit, render, sheet or time", 2)
    sys.path.insert(0, str(HERE))
    try:
        return {"list": cmd_list, "fit": cmd_fit, "render": cmd_render, "sheet": cmd_sheet, "time": cmd_time}[args.command](args)
    except KeyboardInterrupt:
        return error("interrupted")
    except (OSError, KeyError, ValueError) as e:
        return error(str(e).strip("'\""))
    except Exception as e:  # a GPU problem: one line, no trace
        if os.environ.get("FILTER_AB_TRACE"):
            raise
        return error(f"{type(e).__name__}: {e}")


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
