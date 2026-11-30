#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Encoder benchmark for core/codec: quality against size, SSIMULACRA2, the Optimal level,
the quality search for Smaller and the size estimate.

Usage: python3 -I bench/encoder_bench.py bench/encoder.toml [--out DIR] [--jobs N]

Results: DIR/results.csv (one row per image, encoder and quality) and DIR/summary.md.
"""

import argparse
import concurrent.futures as cf
import csv
import hashlib
import os
import random
import statistics
import subprocess
import sys
import time
import tomllib
import urllib.request
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

HERE = Path(__file__).resolve().parent
TOOLS = HERE / ".tools" / "bin"
PROG = "encoder_bench"


def say(message):
    print(f"{PROG}: {message}", file=sys.stderr)


def fail(message, hint=None):
    say(f"error: {message}")
    if hint:
        say(hint)
    sys.exit(1)


def run(argv):
    started = time.perf_counter()
    result = subprocess.run(argv, capture_output=True, text=True)
    elapsed = time.perf_counter() - started
    if result.returncode != 0:
        raise RuntimeError(f"{' '.join(argv)} failed: {result.stderr.strip()[:300]}")
    return result.stdout, elapsed


def fill(template, **values):
    return [part.format(tools=TOOLS, **values) for part in template]


# ---------- images ----------

def download(entry, cache):
    name = entry["url"].rsplit("/", 1)[1]
    target = cache / name
    if not target.exists():
        with urllib.request.urlopen(entry["url"], timeout=60) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != entry["sha256"]:
            fail(f"checksum of {entry['url']} does not match", "the file changed upstream; check the URL")
        target.write_bytes(data)
    elif hashlib.sha256(target.read_bytes()).hexdigest() != entry["sha256"]:
        fail(f"checksum of cached {target} does not match", f"delete {target} and run again")
    return target


def synthetic(spec, rng):
    w, h = spec["size"]
    kind = spec["kind"]
    if kind == "gradient":
        # Soft colour ramps with sensor-like noise: banding and smooth areas.
        img = Image.linear_gradient("L").resize((w, h))
        r = img
        g = img.transpose(Image.Transpose.ROTATE_90).resize((w, h))
        b = Image.radial_gradient("L").resize((w, h))
        img = Image.merge("RGB", (r, g, b))
        noise = Image.effect_noise((w, h), 6).convert("RGB")
        return Image.blend(img, noise, 0.04)
    if kind == "text":
        bg, fg = ((18, 18, 20), (230, 230, 230)) if spec.get("dark") else ((250, 250, 250), (25, 25, 25))
        img = Image.new("RGB", (w, h), bg)
        draw = ImageDraw.Draw(img)
        words = "fructus export quality size jpeg webp png metadata colour profile gradient".split()
        y = 40
        while y < h - 60:
            line = " ".join(rng.choice(words) for _ in range(rng.randint(3, 8)))
            draw.text((40, y), line, fill=fg, font_size=rng.choice([28, 34, 44]))
            if rng.random() < 0.15:
                draw.rectangle((40, y + 50, w - 40, y + 200), fill=(rng.randint(0, 255), 120, 200))
                y += 170
            y += 60
        return img
    if kind == "texture":
        # Fine detail: blurred noise at two scales, like foliage or fabric.
        coarse = Image.effect_noise((w // 8, h // 8), 64).resize((w, h), Image.Resampling.BICUBIC)
        fine = Image.effect_noise((w, h), 40).filter(ImageFilter.GaussianBlur(1))
        lum = Image.blend(coarse, fine, 0.5)
        return Image.merge("RGB", (lum, lum.point(lambda v: v * 0.8 + 30), lum.point(lambda v: 255 - v)))
    fail(f"unknown synthetic kind {kind}")


def prepare_images(config, work):
    cache = HERE / ".tools" / "images"
    cache.mkdir(parents=True, exist_ok=True)
    rng = random.Random(config["seed"])
    images = {}
    for spec in config.get("synthetic", []):
        path = work / "src" / f"{spec['name']}.ppm"
        if not path.exists():
            path.parent.mkdir(parents=True, exist_ok=True)
            synthetic(spec, rng).save(path)
        images[spec["name"]] = path
    for entry in config.get("download", []):
        png = download(entry, cache)
        path = work / "src" / f"{png.stem}.ppm"
        if not path.exists():
            Image.open(png).convert("RGB").save(path)
        images[png.stem] = path
    return images


# ---------- measuring ----------

def ssimulacra2(original, decoded):
    out, _ = run([str(TOOLS / "ssimulacra2"), str(original), str(decoded)])
    return float(out.split()[0])


def measure(encoder, image_name, src, q, work):
    stem = f"{image_name}.{encoder['name']}.q{q}"
    out = work / "enc" / f"{stem}.{encoder['format']}"
    dec = work / "dec" / f"{stem}.ppm"
    _, seconds = run(fill(encoder["encode"], src=src, out=out, dec=dec, q=q))
    run(fill(encoder["decode"], src=src, out=out, dec=dec, q=q))
    score = ssimulacra2(src, dec)
    size = out.stat().st_size
    w, h = Image.open(src).size
    dec.unlink()
    return {
        "image": image_name, "encoder": encoder["name"], "quality": q, "bytes": size,
        "bpp": round(size * 8 / (w * h), 4), "ssimulacra2": round(score, 3),
        "encode_s": round(seconds, 3),
    }


def regions(w, h, count, edge):
    """Mirror of SizeEstimate.sampleRegions in core/codec."""
    if w * h <= edge * edge * count:
        return [(0, 0, w, h)]
    rw, rh = min(edge, w), min(edge, h)
    cols = max(1, min(count, round(count * w / (w + h))))
    rows = max(1, (count + cols - 1) // cols)
    out = []
    for r in range(rows):
        for c in range(cols):
            if len(out) == count:
                break
            x = min(max(int((w - rw) * (c + 0.5) / cols), 0), w - rw)
            y = min(max(int((h - rh) * (r + 0.5) / rows), 0), h - rh)
            out.append((x, y, rw, rh))
    return out


def lowest_quality(target, attempts, score):
    """Mirror of QualitySearch.lowestQuality in core/codec (range 1..100)."""
    lo, hi, best, highest = 1, 100, None, None
    for _ in range(attempts):
        if lo > hi:
            break
        q = (lo + hi + 1) // 2
        s = score(q)
        if highest is None or q > highest[0]:
            highest = (q, s)
        if s >= target:
            best, hi = (q, s), q - 1
        else:
            lo = q + 1
    return best or highest


def crops(src, boxes, work, tag):
    img = Image.open(src)
    paths = []
    for i, (x, y, w, h) in enumerate(boxes):
        path = work / "crop" / f"{tag}.{i}.ppm"
        if not path.exists():
            img.crop((x, y, x + w, y + h)).save(path)
        paths.append(path)
    return paths


def encode_size(encoder, src, q, out):
    run(fill(encoder["encode"], src=src, out=out, dec=out, q=q))
    return out.stat().st_size


def search_and_estimate(config, encoder, name, src, target, work):
    """T-Q-2 and T-Q-3: quality suggestion on sample regions, then check on the full image."""
    w, h = Image.open(src).size
    boxes = regions(w, h, config["sample_count"], config["sample_edge"])
    parts = crops(src, boxes, work, f"{name}.t{target:g}")

    def region_score(q):
        scores = []
        for part in parts:
            m = measure(encoder, part.stem, part, q, work)
            scores.append(m["ssimulacra2"])
        return statistics.median(scores)

    q, region = lowest_quality(target, config["search_attempts"], region_score)
    full = measure(encoder, name, src, q, work)
    tiny = work / "crop" / "overhead.ppm"
    if not tiny.exists():
        Image.new("RGB", (8, 8), (128, 128, 128)).save(tiny)
    overhead = encode_size(encoder, tiny, q, work / "enc" / f"overhead.{name}.t{target:g}.{encoder['format']}")
    sample_bytes = [encode_size(encoder, p, q, work / "enc" / f"{p.stem}.size.{encoder['format']}") for p in parts]
    area = sum(bw * bh for _, _, bw, bh in boxes)
    payload = sum(max(0, b - overhead) for b in sample_bytes)
    estimate = overhead + round(payload / area * w * h)
    return {
        "image": name, "encoder": encoder["name"], "target": target, "quality": q,
        "region_score": round(region, 3), "full_score": full["ssimulacra2"],
        "estimate": estimate, "exact": full["bytes"],
        "estimate_error": round(abs(estimate - full["bytes"]) / full["bytes"], 4),
    }


# ---------- analysis ----------

def score_at_bpp(rows, bpp):
    """Linear interpolation of the score at a given bits per pixel on one curve."""
    pts = sorted((r["bpp"], r["ssimulacra2"]) for r in rows)
    if bpp <= pts[0][0]:
        return pts[0][1]
    for (b0, s0), (b1, s1) in zip(pts, pts[1:]):
        if b0 <= bpp <= b1:
            return s0 + (s1 - s0) * (bpp - b0) / (b1 - b0) if b1 > b0 else s1
    return pts[-1][1]


def summarize(config, rows, searches, images):
    by = {}
    for r in rows:
        by.setdefault((r["encoder"], r["image"]), []).append(r)
    lines = ["# Encoder benchmark", ""]
    target, share = config["optimal_target"], config["optimal_share"]

    lines += ["## Optimal level (JPEG, jpegli 4:4:4)", ""]
    enc = "jpegli-444"
    qualities = sorted({r["quality"] for r in rows if r["encoder"] == enc})
    optimal = None
    lines += ["| Quality | Images at or above target | Median SSIMULACRA2 | Median bpp |", "| --- | --- | --- | --- |"]
    for q in qualities:
        at = [r for r in rows if r["encoder"] == enc and r["quality"] == q]
        reached = sum(r["ssimulacra2"] >= target for r in at)
        lines.append(f"| {q} | {reached}/{len(at)} | {statistics.median(r['ssimulacra2'] for r in at):.2f} "
                     f"| {statistics.median(r['bpp'] for r in at):.3f} |")
        if optimal is None and reached >= share * len(at):
            optimal = q
    lines += ["", f"Optimal quality: **{optimal}** (lowest quality where at least {share:.0%} of the "
              f"images reach SSIMULACRA2 {target:g})", ""]

    lines += ["## jpegli against libjpeg-turbo at equal size", "",
              "Median SSIMULACRA2 difference of jpegli at the file sizes of libjpeg-turbo:", ""]
    for a_name, b_name in (("jpegli-444", "libjpeg-turbo-444"), ("jpegli-420", "libjpeg-turbo-420")):
        for band, keep in (("all qualities", lambda q: True), ("quality 88 and up", lambda q: q >= 88)):
            diffs = []
            for name in images:
                a, b = by.get((a_name, name)), by.get((b_name, name))
                if a and b:
                    diffs += [score_at_bpp(a, r["bpp"]) - r["ssimulacra2"] for r in b if keep(r["quality"])]
            if diffs:
                lines.append(f"- {a_name} against {b_name}, {band}: **{statistics.median(diffs):+.2f}** "
                             f"points ({len(diffs)} comparisons)")
    lines.append("")
    for enc in sorted({r["encoder"] for r in rows}):
        times = [r["encode_s"] / (Image.open(images[r["image"]]).size[0] *
                                  Image.open(images[r["image"]]).size[1] / 1e6)
                 for r in rows if r["encoder"] == enc]
        lines.append(f"- {enc}: median encode time {statistics.median(times) * 1000:.0f} ms per megapixel on this machine")
    lines.append("")

    sampled = [s for s in searches if s["estimate"] != s["exact"] or s["estimate_error"] > 0]
    if searches and sampled:
        lines += ["## Quality search and size estimate", "",
                  "| Image | Encoder | Target | Quality | Full score | Estimate error |",
                  "| --- | --- | --- | --- | --- | --- |"]
        for s in searches:
            lines.append(f"| {s['image']} | {s['encoder']} | {s['target']:g} | {s['quality']} | "
                         f"{s['full_score']:.2f} | {s['estimate_error']:.1%} |")
        within = sum(abs(s["full_score"] - s["target"]) <= 3 for s in searches)
        lines += ["", f"T-Q-2: {within}/{len(searches)} suggestions within ±3 points of the target "
                  f"(full image).",
                  "T-Q-3: median estimate error "
                  f"{statistics.median(s['estimate_error'] for s in sampled):.1%} over the {len(sampled)} "
                  "searches on images large enough for sample regions (limit 15 %); smaller images are "
                  "encoded whole, so their estimate is exact."]
    return "\n".join(lines) + "\n", optimal


def main():
    parser = argparse.ArgumentParser(description="Encoder benchmark for core/codec.")
    parser.add_argument("config", type=Path)
    parser.add_argument("--out", type=Path, default=HERE / "out")
    parser.add_argument("--jobs", type=int, default=int(os.environ.get("JOBS", os.cpu_count() or 1)))
    args = parser.parse_args()

    for tool in ("cjpegli", "ssimulacra2"):
        if not (TOOLS / tool).exists():
            fail(f"{TOOLS / tool} is missing", "build it with: bench/build-tools.sh")
    config = tomllib.loads(args.config.read_text())
    work = args.out
    for sub in ("src", "enc", "dec", "crop"):
        (work / sub).mkdir(parents=True, exist_ok=True)
    images = prepare_images(config, work)
    say(f"{len(images)} images, {len(config['encoder'])} encoders, {args.jobs} jobs")

    tasks = [(e, n, p, q) for e in config["encoder"] for n, p in images.items() for q in e["qualities"]]
    rows = []
    with cf.ThreadPoolExecutor(args.jobs) as pool:
        for row in pool.map(lambda t: measure(t[0], t[1], t[2], t[3], work), tasks):
            rows.append(row)
    rows.sort(key=lambda r: (r["encoder"], r["image"], r["quality"]))
    with open(work / "results.csv", "w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)

    search_encoder = {"jpegli-420": None}
    for e in config["encoder"]:
        if e["name"] in search_encoder:
            search_encoder[e["name"]] = e
    searches = []
    enc = search_encoder["jpegli-420"]
    if enc:
        jobs = [(n, p, t) for n, p in images.items() for t in config["smaller_targets"]]
        with cf.ThreadPoolExecutor(args.jobs) as pool:
            searches = list(pool.map(lambda j: search_and_estimate(config, enc, j[0], j[1], j[2], work), jobs))
        with open(work / "search.csv", "w", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=list(searches[0]))
            writer.writeheader()
            writer.writerows(searches)

    summary, _ = summarize(config, rows, searches, images)
    (work / "summary.md").write_text(summary)
    print(summary, end="")
    say(f"wrote {len(rows)} measurements to {work / 'results.csv'} and the summary to {work / 'summary.md'}")


if __name__ == "__main__":
    main()
