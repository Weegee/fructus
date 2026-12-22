#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Write the device probe report from the JSON lines that tools/probe.sh fetched."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

PROG = "probe_report.py"

# (key, claim, sources, kind, stage)
POINTS = [
    ("M0b-START", "The empty app starts on the phone", ["APP-START"], "auto", "M0b"),
    ("M0b-NATIVE", "The NDK library is packaged and loads", ["P00"], "auto", "M0b"),
    ("M1-HEIC", "HEIC decodes with ImageDecoder and BitmapRegionDecoder", ["P01"], "auto", "M1"),
    ("M1-EXIF", "JPEG decoding applies EXIF orientations 1 to 8", ["P02"], "auto", "M1"),
    ("M1-GAINMAP", "ImageDecoder exposes the gainmap of a camera Ultra HDR JPEG", ["P03"], "auto", "M1"),
    ("10.4-1a", "Bitmap.compress(JPEG) writes the gainmap", ["P04"], "auto", "M1"),
    ("M1-CROP", "Cropping and scaling keep the gainmap", ["P05"], "auto", "M1"),
    ("10.4-1b", "libultrahdr: license text, state and NDK build", [], "doc:hdr-gainmap.md", "M4b"),
    ("10.4-2", "GL_MAX_TEXTURE_SIZE is known and RGBA16F rendering works on the Mali driver", ["P06"], "auto", "M1"),
    ("10.4-3", "Platform encoders embed the ICC profile in JPEG, PNG and WebP", ["P07"], "auto", "M1"),
    ("M1-CLIP", "The app can put an image URI on the clipboard and read it back", ["P08"], "auto", "M1"),
    ("M1-RECV", "VIEW, EDIT and SEND from Aves, Ente and the screenshot preview reach the probe", ["RECV"], "user", "M1"),
    ("10.4-4", "What Ente hands over for Live Photos", ["RECV"], "left-out", "M1"),
    ("10.4-5", "A temporary read grant survives the end of the process", ["P09-received", "P09-recheck"], "auto", "M1"),
    ("10.4-6", "The screenshot write grant allows replace and trash without a prompt", ["P12-write", "P12-trash"], "user", "M1"),
    ("M1-REPLACE", "Replacing an Aves image works after one system prompt", ["P13"], "user", "M1"),
    ("10.4-7", "Which apps accept an image from the clipboard", ["P14-clip-set"], "user", "M1"),
    ("10.4-8", "Photo picker and SAF work with Storage Scopes", ["P15-picker", "P15-saf"], "user", "M1"),
    ("10.4-9", "jpegli builds with the NDK; encode times on ARM", [], "doc:decisions/encoder.md", "M4"),
    ("10.4-10", "Curves, order and working space of the iOS sliders", [], "doc:measurements-results.md", "M3"),
    ("10.4-11", "The same GLSL files give the same images on Mesa and Mali", ["P16"], "auto", "M2"),
    ("10.4-12", "Legal assessment of the binary analysis", [], "doc:legal-assessment.md", "M3b"),
]


class InputError(Exception):
    pass


def read_lines(paths: list[str]) -> list[tuple[dict, str]]:
    """Returns (parsed line, raw text) pairs sorted by time."""
    lines = []
    for name in paths:
        path = Path(name)
        if not path.is_file():
            raise InputError(f"{name} not found", "Fetch the results first: tools/probe.sh pull")
        for number, text in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
            if not text.strip():
                continue
            try:
                line = json.loads(text)
            except json.JSONDecodeError:
                raise InputError(f"{name}:{number} is not JSON", "Fetch the results again: tools/probe.sh pull") from None
            if not isinstance(line, dict):
                raise InputError(f"{name}:{number} is not a JSON object", "Fetch the results again: tools/probe.sh pull")
            lines.append((line, text.strip()))
    lines.sort(key=lambda pair: str(pair[0].get("time", "")))
    return lines


def unique(pairs: list[tuple[dict, str]]) -> list[tuple[dict, str]]:
    """Drops repeated lines, so the evidence file can be read in again with new results."""
    seen = set()
    kept = []
    for line, raw in pairs:
        key = json.dumps(line, sort_keys=True)
        if key not in seen:
            seen.add(key)
            kept.append((line, raw))
    return kept


def is_live_photo(line: dict) -> bool:
    markers = (line.get("detail") or {}).get("xmp_markers") or []
    return any("MotionPhoto" in m or "MicroVideo" in m for m in markers)


def relevant(key: str, source: str, lines: list[dict]) -> list[dict]:
    found = [line for line in lines if line.get("point") == source]
    if key == "10.4-4":
        found = [line for line in found if is_live_photo(line)]
    return found


def judge(key: str, sources: list[str], kind: str, stage: str, lines: list[dict],
          accepted: bool = False) -> tuple[str, dict[str, dict]]:
    """Returns the result text and the latest line of each source that has lines."""
    by_source = {s: relevant(key, s, lines) for s in sources}
    latest = {s: found[-1] for s, found in by_source.items() if found}
    found_all = [line for found in by_source.values() for line in found]
    if key == "10.4-7":
        if accepted and any(line.get("outcome") == "VERIFIED" for line in found_all):
            return "VERIFIED (per app: see Acceptance test)", latest
        return "UNVERIFIED (result per app in the acceptance test)", latest
    if not found_all:
        if kind == "left-out" and accepted:
            return "VERIFIED (by hand: see Acceptance test)", latest
        if kind == "left-out":
            return "UNVERIFIED (SKIP: left out in the acceptance test)", latest
        if kind == "skip":
            return f"UNVERIFIED (SKIP: measured in {stage})", latest
        if kind.startswith("doc:"):
            return f"VERIFIED (measured in {stage}: see {kind[4:]})", latest
        if kind == "auto":
            return "UNVERIFIED (BLOCKED: no measurement in the results)", latest
        return "UNVERIFIED (waits for the acceptance test)", latest
    if key == "10.4-5":
        recheck = latest.get("P09-recheck")
        received = latest.get("P09-received")
        if recheck and recheck.get("outcome") == "REFUTED":
            return "REFUTED", latest
        if recheck and received and recheck.get("outcome") == "VERIFIED" and received.get("outcome") == "VERIFIED":
            return "VERIFIED", latest
    elif key == "M1-RECV":
        if any(line.get("outcome") == "VERIFIED" for line in found_all):
            return "VERIFIED", latest
    if any(line.get("outcome") == "REFUTED" for line in latest.values()):
        return "REFUTED", latest
    if len(latest) == len(sources) and all(line.get("outcome") == "VERIFIED" for line in latest.values()):
        return "VERIFIED", latest
    notes = [str(line.get("note")) for line in latest.values() if line.get("outcome") != "VERIFIED" and line.get("note")]
    reason = notes[0] if notes else "not all sources measured"
    return f"UNVERIFIED (BLOCKED: {reason})", latest


def value_text(value) -> str:
    if isinstance(value, bool):
        text = "true" if value else "false"
    elif value is None:
        text = "null"
    elif isinstance(value, list):
        text = "+".join(str(v) for v in value)
    else:
        text = str(value)
    return text.replace("|", "/")


def evidence(latest: dict[str, dict]) -> str:
    pairs = []
    for line in latest.values():
        for key, value in (line.get("detail") or {}).items():
            pairs.append(f"{key}={value_text(value)}")
    text = " ".join(pairs)
    if len(text) > 120:
        text = text[:117].rstrip() + "..."
    return text


def device_line(lines: list[dict]) -> str:
    p00 = [line for line in lines if line.get("point") == "P00"]
    date = str(lines[-1].get("time", ""))[:10] if lines else "unknown date"
    if not p00:
        return f"Measured on unknown device, {date}."
    d = p00[-1].get("detail") or {}
    return f"Measured on {d.get('model', 'unknown')}, API {d.get('sdk', 'unknown')}, build {d.get('build_id', 'unknown')}, {date}."


ACCEPTANCE = "## Acceptance test"


def kept_acceptance(path: Path) -> str:
    """Returns the hand-written acceptance section of an existing report, or an empty string."""
    try:
        text = path.read_text(encoding="utf-8")
    except FileNotFoundError:
        return ""
    start = text.find("\n" + ACCEPTANCE + "\n")
    if start < 0:
        return ""
    end = text.find("\n## ", start + 1)
    return text[start + 1:end if end >= 0 else len(text)].rstrip("\n")


def report(lines: list[dict], acceptance: str = "") -> str:
    rows = []
    open_points = []
    counts = {"VERIFIED": 0, "REFUTED": 0, "OPEN": 0}
    for key, claim, sources, kind, stage in POINTS:
        # A left-out point counts as measured once the acceptance section has a line "- <key>: ...".
        accepted = f"\n- {key}:" in "\n" + acceptance if kind == "left-out" else bool(acceptance)
        result, latest = judge(key, sources, kind, stage, lines, accepted=accepted)
        word = result.split()[0]
        if word in ("VERIFIED", "REFUTED"):
            counts[word] += 1
        else:
            counts["OPEN"] += 1
            open_points.append(f"- {key}: {result[len('UNVERIFIED ('):-1]}")
        rows.append(f"| {key} | {claim} | {result} | {evidence(latest)} |")
    out = [
        "# Device probe results",
        "",
        f"Result: {counts['VERIFIED']} of {len(POINTS)} points verified, {counts['REFUTED']} refuted, "
        f"{counts['OPEN']} open. {device_line(lines)}",
        "",
        "| Point | Claim | Result | Evidence |",
        "| --- | --- | --- | --- |",
        *rows,
        "",
        *([acceptance, ""] if acceptance else []),
        "## Open points",
        "",
        *(open_points or ["None."]),
        "",
        "## Repeat",
        "",
        "Run `make probe`, then `tools/probe.sh report`. Raw lines: "
        "[device-probe-evidence.jsonl](device-probe-evidence.jsonl).",
        "",
    ]
    return "\n".join(out)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog=PROG, description="Write the device probe report from result lines.")
    parser.add_argument("results", nargs="+", metavar="RESULTS", help="JSON lines files from build/probe/")
    parser.add_argument("--out", required=True, metavar="MD", help="report to write")
    parser.add_argument("--evidence", required=True, metavar="JSONL", help="file for all raw lines; lines already in it are kept")
    args = parser.parse_args(argv)
    evidence_path = Path(args.evidence)
    inputs = list(args.results)
    if evidence_path.is_file():
        inputs.insert(0, str(evidence_path))
    try:
        pairs = unique(read_lines(inputs))
    except InputError as e:
        print(f"{PROG}: error: {e.args[0]}", file=sys.stderr)
        print(e.args[1], file=sys.stderr)
        return 1
    lines = [line for line, _ in pairs]
    evidence_path.write_text("".join(raw + "\n" for _, raw in pairs), encoding="utf-8")
    out = Path(args.out)
    out.write_text(report(lines, kept_acceptance(out)), encoding="utf-8")
    print(f"Wrote {args.out} ({len(POINTS)} points) and {args.evidence} ({len(lines)} lines)", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
