#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Builds the photo set for the Auto measurement series (stage 1) and its zip.

The owner taps Auto on each photo in the Photos app of an iPhone and sends the pairs back
(original, edited, AAE); the regression behind the Auto button learns from them. The photos are
real, freely licensed pictures from Wikimedia Commons (CC0 or public domain), pinned by file
title below, so every run loads the same selection. Nothing is stored in the repository: the
script downloads them into OUTDIR. See docs/development/auto-measurements.md.

With --own, --free or --source it builds a series from local pictures instead, for the blind comparison.
Those can be private: their file names appear in no output and in no manifest, only in OUTDIR/unmatched.txt.

The script is one file on purpose: it runs as `python3 -I`, which cannot import siblings.
"""

from __future__ import annotations

import hashlib
import io
import json
import re
import shutil
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from html import unescape
from pathlib import Path

PROG = "autoimages.py"
VERSION = 1
STAGE = 1
LOCAL_STAGE = 2
LOCAL_FORMATS = (".jpg", ".jpeg", ".png")
MATCH_EDGE = 32  # pictures are compared as grey images of this edge
MATCH_MIN, MATCH_GAP = 0.9, 0.05  # least agreement with a picture, and least lead over the second best
MATCH_ASPECT = 0.02  # aspect ratios may differ by this share
API = "https://commons.wikimedia.org/w/api.php"
USER_AGENT = "fructus-autoimages/1 (open-source photo editor measurement series)"
ALLOWED_LICENSES = {"CC0", "CC0 1.0", "Public domain"}
MAX_LONG_SIDE = 5200  # long side limit of a thumbnail
KEEP_ORIGINAL = {"hdr"}  # a thumbnail drops the gain map; it keeps the ICC profile
# Commons serves thumbnails only at these widths and answers other widths with 429.
THUMB_WIDTHS = (250, 330, 500, 960, 1280, 1920, 3840)
ZIP_ROOT = f"fructus-auto-{STAGE}"
GUIDE = Path(__file__).with_name("auto-anleitung.de.md")

HELP = f"""Usage: {PROG} OUTDIR [--zip FILE]
       {PROG} OUTDIR [--own DIR] [--free DIR] [--source FILE] [--results DIR]
       {PROG} --check FILE
       {PROG} --list

Downloads the pinned photos of stage {STAGE} into OUTDIR, writes manifest.json there and
builds the zip for the iPhone (images, hand-edit images and ANLEITUNG.md). Files already in
OUTDIR with an entry in manifest.json are kept, so an interrupted run resumes.
With local pictures it builds a test series from them and matches the results by content.

Examples:
  Build the stage 1 zip into Peergos Temp:
    python3 -I bench/measurements/autoimages.py ~/Bilder/fructus-auto-1 \\
      --zip ~/Sync/Peergos/Temp/fructus-auto-{STAGE}.zip
  Check a zip (readable, image count, no duplicates):
    python3 -I bench/measurements/autoimages.py --check fructus-auto-{STAGE}.zip
  Print the selection without downloading:
    python3 -I bench/measurements/autoimages.py --list
  Build a test series from local pictures and their iPhone results:
    python3 -I bench/measurements/autoimages.py OUTDIR --own OWN --free FREE --results RESULTS

Options:
  --zip FILE    also build the zip (stored, JPEG does not compress)
  --check FILE  verify a zip built by this script and exit
  --list        print the selection and exit
  --own DIR     take the JPEG and PNG files in DIR as own pictures
  --free DIR    take the JPEG and PNG files in DIR as freely licensed pictures
  --source FILE take the pictures listed in a source.json (file, origin, motif)
  --results DIR match the edited pictures in DIR to them
  -h, --help    show this help

Exit status: 0 done, 1 error, 2 usage error.
Docs: docs/development/auto-measurements.md
"""

# --- Selection ---------------------------------------------------------------------------------

# code, English name, what the group probes
GROUPS = {
    "sunset": ("Sunset", "warm cast and bright sun, the case Auto may over-correct"),
    "lowkey": ("Low key", "mostly dark by intent, Auto should not lift it flat"),
    "hue": ("Dominant hue", "one colour fills the frame, Auto must not neutralise it"),
    "skin": ("Skin", "faces and skin tones"),
    "backlight": ("Backlight", "bright sky or sun behind a dark subject"),
    "night": ("Night", "dark scenes with light sources"),
    "hdr": ("Ultra HDR", "JPEG with an embedded gain map"),
    "p3": ("Display P3", "iPhone originals with a Display P3 profile"),
    "small": ("Small", "small images, scaled down from larger photos"),
    "well": ("Well exposed", "already good, Auto should change little"),
    "normal": ("Everyday", "ordinary snapshots"),
    "hand": ("Hand edit first", "a fixed manual edit before Auto"),
}

# German slider names as on the iPhone (same labels as testimages.py)
HAND_EDITS = [
    ("Belichtung", -50),
    ("Belichtung", 50),
    ("Wärme", 50),
    ("Kontrast", 50),
    ("Sättigung", -50),
]

# (group, split, Commons file title, long side to scale to or None, hand edit index or None)
# `split` is "train" or "test". The hand group takes HAND_EDITS in order.
ITEMS: list[tuple[str, str, str, int | None, int | None]] = [
    ("sunset", "train", "File:Golden Hour on UZ Campus.jpg", None, None),
    ("sunset", "train", "File:Golden Hour on the River of Life.jpg", None, None),
    ("sunset", "train", "File:Sunrise, Outer Banks.jpg", None, None),
    ("sunset", "test", "File:Cloud front over Fiskebäcksvik at golden hour 4.jpg", None, None),
    ("sunset", "test", "File:Mountain village during golden hour (Unsplash).jpg", None, None),
    ("lowkey", "train", "File:Ratchaburi candle house - 2017-04-16 (011).jpg", None, None),
    ("lowkey", "train", "File:Candle-.jpg", None, None),
    ("lowkey", "train", "File:Light, sep 6 2026.jpg", None, None),
    ("lowkey", "train", "File:ProvedSize.jpg", None, None),
    ("lowkey", "test", "File:One flame,One heart.One promise.jpg", None, None),
    ("hue", "train", "File:Peach Blossom, Tulpa, foto3.JPG", None, None),
    ("hue", "train", "File:View of a poppy field in Sardashte Camp for Ezidi IDPs in May of 2019, atop Shingal mountain 04.jpg", None, None),
    ("hue", "train", "File:Poppy field, Brighton 2025-06-20.jpg", None, None),
    ("hue", "train", "File:Ehrenbach from rapeseed field with one poppy.jpg", None, None),
    ("hue", "test", "File:Pink Azalea Blossom (48839366597).jpg", None, None),
    ("skin", "train", "File:Peter Tatchell - Red Wall - 8by10 - 2016-10-15.jpg", None, None),
    ("skin", "train", "File:Leandra Diaz.jpg", None, None),
    ("skin", "train", "File:Boy Face from Venezuela.jpg", None, None),
    ("skin", "test", "File:Fishmonger smiling.jpg", None, None),
    ("skin", "test", "File:Girl of Margarita island, San Juan Bautista 3.jpg", None, None),
    ("backlight", "train", "File:Sun's rays in a dense forest (Unsplash).jpg", None, None),
    ("backlight", "train", "File:View of a setting sun from a ledge (Unsplash).jpg", None, None),
    ("backlight", "train", "File:Sunset at the Jericho Mountains in Palestine.jpg", None, None),
    ("backlight", "train", "File:Sunrise breaking into the forest (Unsplash).jpg", None, None),
    ("backlight", "test", "File:Silhouette surfer at sunset (Unsplash).jpg", None, None),
    ("night", "train", "File:Hanukiah drawn by lights on Tel Aviv-Yafo City Hall 29 December 2016.jpg", None, None),
    ("night", "train", "File:Night at Urgup, Nevsehir.jpg", None, None),
    ("night", "train", "File:Aarhus City Hall illuminated by green lights in 2021.jpg", None, None),
    ("night", "test", "File:Bloemfontein at night.jpg", None, None),
    ("night", "test", "File:Basilica Sancti Petri blue hour.jpg", None, None),
    ("hdr", "train", "File:2024-12-08 Prague tram light trails.jpg", None, None),
    ("hdr", "test", "File:Invalidovna Metro Station.jpg", None, None),
    ("p3", "train", "File:Alcatraz Federal Penitentiary - July 2025 - Sarah Stierch 17.jpg", None, None),
    ("p3", "train", "File:Looking out over the water.jpg", None, None),
    ("p3", "train", "File:Izumotaishamae-station-building2024.jpg", None, None),
    ("p3", "test", "File:Purple truck - July 2025 - Sarah Stierch.jpg", None, None),
    ("p3", "test", "File:2026 Warszawa Park Fosa, Wierzbowa Świątynia, 3.jpg", None, None),
    ("small", "train", "File:Andersons Bay inlet Marne Street, 17 May 2026.jpg", 500, None),
    ("small", "train", "File:Sky Clouds and Atmosphere.jpg", 960, None),
    ("small", "train", "File:Ban Nanuea Soi 1 (street) 03.jpg", 500, None),
    ("small", "test", "File:Bridge game tin, photo 2.JPG", 1280, None),
    ("small", "test", "File:Staked Fluted Pumpkin Trellis.jpg", 960, None),
    ("well", "train", "File:Aschaffenburger Schloss, edit.jpg", None, None),
    ("well", "train", "File:Pavillon de Flore from the Tuileries Garden, Paris 5 November 2019.jpg", None, None),
    ("well", "train", "File:Vermont Mountain Forest.jpg", None, None),
    ("well", "test", "File:Darley Mountain, S aspect.jpg", None, None),
    ("well", "test", "File:Mountain in sual.jpg", None, None),
    ("normal", "train", "File:Picography-dog-looking-out-window-1.jpg", None, None),
    ("normal", "train", "File:Boxer dog in iran.jpg", None, None),
    ("normal", "train", "File:Pūriri flower 20250702 130801.jpg", None, None),
    ("normal", "train", "File:West maitland street, Edinburgh.jpg", None, None),
    ("normal", "train", "File:Black-eyed Susan in a flower pot.jpg", None, None),
    ("normal", "test", "File:Mimosa pudica flower 3.jpg", None, None),
    ("normal", "test", "File:COURMAYEUR STREET.רחוב בקורמאיור.jpg", None, None),
    ("normal", "test", "File:Mixed-breed dogs in Serles.jpg", None, None),
    ("hand", "train", "File:Mansfield Street York Oct24.jpg", None, 0),
    ("hand", "train", "File:Carleton Street off Leeman Road York Jul25.jpg", None, 1),
    ("hand", "train", "File:Tagetes2.jpg", None, 2),
    ("hand", "train", "File:Common Jezebel Delias eucharis by kadavoor 3.jpg", None, 3),
    ("hand", "test", "File:Iowa Bridge.jpg", None, 4),
]


def image_id(position: int, split: str, group: str, title: str) -> str:
    """File stem, for example `train07_sunset_golden-hour-on-uz-campus`."""
    nth = sum(1 for _ in range(position) if ITEMS[_][1] == split) + 1
    stem = re.sub(r"\.\w+$", "", title.removeprefix("File:"))
    slug = re.sub(r"[^a-z0-9]+", "-", stem.lower()).strip("-")[:32].strip("-")
    return f"{split}{nth:02d}_{group}_{slug}"


def plan() -> list[dict]:
    rows = []
    for pos, (group, split, title, side, hand) in enumerate(ITEMS):
        rows.append({
            "id": image_id(pos, split, group, title), "group": group, "split": split,
            "title": title, "scale_to": side,
            "hand_edit": None if hand is None else
            {"slider": HAND_EDITS[hand][0], "value": HAND_EDITS[hand][1]},
        })
    return rows


# --- Commons -----------------------------------------------------------------------------------

def http_get(url: str, tries: int = 8) -> bytes:
    """GET with a polite retry: Commons answers a burst with 429, so wait and ask again."""
    for attempt in range(tries):
        wait = 10 * (attempt + 1)
        try:
            request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(request, timeout=120) as response:
                return response.read()
        except urllib.error.HTTPError as error:
            retry_after = error.headers.get("Retry-After", "")
            wait = int(retry_after) if retry_after.isdigit() else 30 * (attempt + 1)
            problem = error
        except (urllib.error.URLError, TimeoutError) as error:
            problem = error
        if attempt == tries - 1:
            raise OSError(f"{url}: {problem}") from problem
        time.sleep(min(wait, 120))
    raise OSError(url)


def commons_info(titles: list[str], width: int | None = None) -> dict:
    """File info for titles; with `width` also a thumbnail URL of that width."""
    params = {"action": "query", "format": "json", "prop": "imageinfo", "titles": "|".join(titles),
              "iiprop": "url|size|mime|sha1|extmetadata",
              "iiextmetadatafilter": "LicenseShortName|Artist|Credit"}
    if width:
        params["iiurlwidth"] = str(width)
    data = json.loads(http_get(f"{API}?{urllib.parse.urlencode(params)}"))
    out = {}
    for page in data["query"]["pages"].values():
        if "imageinfo" not in page:
            raise OSError(f"{page['title']}: not found on Commons (renamed or deleted)")
        out[page["title"]] = page["imageinfo"][0]
    return out


def plain(html: str) -> str:
    return " ".join(unescape(re.sub(r"<[^>]+>", " ", html)).split())


def icc_name(data: bytes) -> str:
    from PIL import Image, ImageCms
    icc = Image.open(io.BytesIO(data)).info.get("icc_profile")
    if not icc:
        return ""
    try:
        return ImageCms.getProfileDescription(ImageCms.ImageCmsProfile(io.BytesIO(icc))).strip()
    except Exception:  # an unreadable profile is only a missing note
        return "unreadable"


def describe(data: bytes) -> dict:
    from PIL import Image
    image = Image.open(io.BytesIO(data))
    exif = image.getexif()
    return {"width": image.width, "height": image.height, "bytes": len(data),
            "sha256": hashlib.sha256(data).hexdigest(), "icc": icc_name(data),
            "camera": str(exif.get(0x0110, "")).strip(),
            "gain_map": b"hdrgm" in data[:200_000]}


def fetch(row: dict, info: dict) -> tuple[bytes, dict]:
    """The original for Ultra HDR files, else a Commons thumbnail.

    Commons limits downloads of originals to a trickle, so the other groups come as the largest
    standard thumbnail within the long side limit (or the row's own `scale_to`).
    """
    if row["group"] in KEEP_ORIGINAL:
        return http_get(info["url"]), info
    long_side = max(info["width"], info["height"])
    target = row["scale_to"] or MAX_LONG_SIDE
    fitting = [w for w in THUMB_WIDTHS if w <= info["width"] and w * long_side / info["width"] <= target]
    if not fitting:
        return http_get(info["url"]), info
    thumb = commons_info([row["title"]], max(fitting))[row["title"]]
    return http_get(thumb["thumburl"]), thumb


# --- Build -------------------------------------------------------------------------------------

def generate(out: Path, say) -> dict:
    rows = plan()
    info = {}
    for start in range(0, len(rows), 20):
        info.update(commons_info([r["title"] for r in rows[start:start + 20]]))
        time.sleep(1)
    manifest = {"tool": PROG, "manifest_version": VERSION, "stage": STAGE, "images": []}
    old = out / "manifest.json"
    done = {r["file"]: r for r in json.loads(old.read_text(encoding="utf-8"))["images"]} \
        if old.is_file() else {}
    for number, row in enumerate(rows, 1):
        meta = info[row["title"]]
        license_name = meta["extmetadata"].get("LicenseShortName", {}).get("value", "")
        if license_name not in ALLOWED_LICENSES:
            raise OSError(f"{row['title']}: licence '{license_name}' is not CC0 or public domain")
        if meta["mime"] != "image/jpeg":
            raise OSError(f"{row['title']}: {meta['mime']} is not a JPEG")
        folder = out / ("images-hand" if row["hand_edit"] else "images")
        folder.mkdir(parents=True, exist_ok=True)
        path = folder / f"{row['id']}.jpg"
        reused = path.is_file() and f"{folder.name}/{path.name}" in done
        if reused:
            data, used = path.read_bytes(), done[f"{folder.name}/{path.name}"].get("scaled")
        else:
            data, used = fetch(row, meta)
            path.write_bytes(data)
        record = dict(row)
        record.update({
            "file": f"{folder.name}/{path.name}",
            "source": meta["descriptionurl"] if "descriptionurl" in meta else
            "https://commons.wikimedia.org/wiki/" + urllib.parse.quote(row["title"].replace(" ", "_")),
            "license": license_name,
            "author": plain(meta["extmetadata"].get("Artist", {}).get("value", "")),
            "scaled": used if reused else used is not meta,
        })
        record.update(describe(data))
        manifest["images"].append(record)
        say(f"{number:2d}/{len(rows)}  {path.name}  {record['width']}x{record['height']}"
            + ("  (kept)" if reused else ""), flush=True)
        if not reused:
            time.sleep(1)
    wanted = {out / r["file"] for r in manifest["images"]}
    for folder in ("images", "images-hand"):
        for stale in sorted((out / folder).glob("*.jpg")) if (out / folder).is_dir() else []:
            if stale not in wanted:
                stale.unlink()
                say(f"removed {folder}/{stale.name} (no longer in the selection)")
    (out / "manifest.json").write_text(
        json.dumps(manifest, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    return manifest


def guide_text(manifest: dict) -> str:
    text = GUIDE.read_text(encoding="utf-8")
    hand = [r for r in manifest["images"] if r["hand_edit"]]
    def signed(value: int) -> str:
        return f"{value:+d}".replace("-", "\u2212")  # typographic minus, as on the iPhone dial

    table = "| Datei | Vor Auto einstellen |\n| --- | --- |\n" + "\n".join(
        f"| `{Path(r['file']).name}` | **{r['hand_edit']['slider']}** auf "
        f"{signed(r['hand_edit']['value'])} |" for r in hand)
    count = len(manifest["images"])
    return (text.replace("@HAND_TABLE@", table).replace("@COUNT@", str(count))
            .replace("@COUNT_PLAIN@", str(count - len(hand))).replace("@COUNT_HAND@", str(len(hand)))
            .replace("@ZIP@", f"fructus-auto-{STAGE}.zip").replace("@ROOT@", ZIP_ROOT))


def build_zip(out: Path, manifest: dict, target: Path) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(target, "w", zipfile.ZIP_STORED) as zf:
        zf.writestr(f"{ZIP_ROOT}/ANLEITUNG.md", guide_text(manifest))
        for record in manifest["images"]:
            zf.write(out / record["file"], f"{ZIP_ROOT}/{record['file']}")


def check_zip(path: Path) -> list[str]:
    """Problems found in a zip built by this script; an empty list means it is fine."""
    problems = []
    expected = len(ITEMS)
    with zipfile.ZipFile(path) as zf:
        bad = zf.testzip()
        if bad:
            problems.append(f"damaged entry {bad}")
        names = zf.namelist()
        images = [n for n in names if n.lower().endswith(".jpg")]
        if len(images) != expected:
            problems.append(f"{len(images)} images, expected {expected}")
        if f"{ZIP_ROOT}/ANLEITUNG.md" not in names:
            problems.append("ANLEITUNG.md is missing")
        digests = set()
        from PIL import Image
        for name in images:
            data = zf.read(name)
            digests.add(hashlib.sha256(data).hexdigest())
            try:
                Image.open(io.BytesIO(data)).verify()
            except Exception as error:
                problems.append(f"{name}: not a readable image ({error})")
        if len(digests) != len(images):
            problems.append("duplicate images")
        hand = sum(1 for n in images if "/images-hand/" in n)
        if hand != len(HAND_EDITS):
            problems.append(f"{hand} hand-edit images, expected {len(HAND_EDITS)}")
    return problems


def print_list(stream) -> None:
    rows = plan()
    for row in rows:
        hand = "" if not row["hand_edit"] else f"  [{row['hand_edit']['slider']} {row['hand_edit']['value']:+d}]"
        print(f"{row['id']:<56} {row['title'][5:]}{hand}", file=stream)
    train = sum(1 for r in rows if r["split"] == "train")
    print(f"{len(rows)} images: {train} train, {len(rows) - train} test", file=stream)


# --- Local pictures ----------------------------------------------------------------------------

def local_files(folder: Path, option: str) -> list[Path]:
    """The pictures in `folder` by name; other image formats are an error, other files are ignored."""
    files = sorted(f for f in folder.iterdir() if f.is_file() and not f.name.startswith("."))
    other = [f for f in files if f.suffix.lower() in (".heic", ".heif", ".avif", ".webp", ".tif", ".tiff", ".dng", ".gif", ".bmp")]
    if other:
        raise OSError(f"{len(other)} files in {option} are no JPEG or PNG; convert them first")
    return [f for f in files if f.suffix.lower() in LOCAL_FORMATS]


def listed_files(source: Path) -> list[tuple[Path, str, str]]:
    """Path, origin and motif of every picture in a source.json; the files lie beside it or in its folder `send`."""
    try:
        data = json.loads(source.read_text(encoding="utf-8"))
        rows = data["images"] if isinstance(data, dict) else data
        found = [(row["file"], row["origin"], row.get("motif") or "") for row in rows]
    except (ValueError, KeyError, TypeError, AttributeError):
        raise OSError("--source holds no list of pictures with file and origin") from None
    out = []
    for number, (name, origin, motif) in enumerate(found, 1):
        if origin not in ("own", "free"):
            raise OSError(f"picture {number} in --source has another origin than own or free")
        path = next((p for p in (source.parent / name, source.parent / "send" / name) if p.is_file()), None)
        if path is None or path.suffix.lower() not in LOCAL_FORMATS:
            raise OSError(f"picture {number} in --source is missing or no JPEG or PNG")
        out.append((path, origin, motif))
    return sorted(out, key=lambda row: row[1] != "own")


def signature(path: Path):
    """The upright picture as a grey 32 x 32 vector of mean 0 and length 1, and its aspect ratio."""
    import numpy as np
    from PIL import Image, ImageOps
    try:
        with Image.open(path) as image:
            upright = ImageOps.exif_transpose(image).convert("L")
    except (OSError, ValueError, Image.DecompressionBombError):
        raise OSError("a picture cannot be read; check that every file opens") from None
    grey = np.asarray(upright.resize((MATCH_EDGE, MATCH_EDGE), Image.Resampling.BOX), np.float64).ravel()
    grey -= grey.mean()
    return grey / (np.linalg.norm(grey) or 1.0), upright.width / upright.height


def match_results(pictures: dict, results: list[Path]) -> tuple[dict, dict]:
    """By content: picture id -> (result, agreement, second best), and result name -> why it fits none."""
    matched, unmatched, claims = {}, {}, {}
    for path in results:
        try:
            vector, aspect = signature(path)
        except OSError:
            unmatched[path.name] = "cannot be read"
            continue
        scores = sorted(((float(vector @ v), pid) for pid, (v, a) in pictures.items()
                         if abs(aspect / a - 1) <= MATCH_ASPECT), reverse=True)
        best, pid = scores[0] if scores else (0.0, "")
        second = scores[1][0] if len(scores) > 1 else 0.0
        if best < MATCH_MIN:
            unmatched[path.name] = f"no picture agrees, best {best:.2f}"
        elif best - second < MATCH_GAP:
            unmatched[path.name] = f"two pictures agree, {best:.2f} and {second:.2f}"
        else:
            claims.setdefault(pid, []).append((path, best, second))
    for pid, rows in claims.items():
        if len(rows) == 1:
            matched[pid] = rows[0]
        else:
            unmatched.update({path.name: f"{len(rows)} results fit {pid}" for path, _, _ in rows})
    return matched, unmatched


def build_local(out: Path, own: Path | None, free: Path | None, source: Path | None, results: Path | None) -> str:
    """Writes images/, manifest.json and, with results, results/ as bench/auto/data.py reads them; the summary."""
    manifest_path = out / "manifest.json"
    if manifest_path.is_file() and json.loads(manifest_path.read_text(encoding="utf-8")).get("stage") != LOCAL_STAGE:
        raise OSError(f"{out} holds another measurement series; choose another output directory")
    files = listed_files(source) if source else []
    for folder, origin in ((own, "own"), (free, "free")):
        if folder:
            files += [(f, origin, f.name.split("-")[0]) for f in local_files(folder, f"--{origin}")]
    if not files:
        raise OSError("no JPEG or PNG found; check the folders")
    edited = local_files(results, "--results") if results else []
    images = out / "images"
    for path in [f for f, _, _ in files] + edited:
        if path.resolve().parent in (images.resolve(), (out / "results" / "auto").resolve()):
            raise OSError("the pictures lie in the output directory itself; choose another one")
    images.mkdir(parents=True, exist_ok=True)
    rows, signatures, keep = [], {}, set()
    for number, (path, origin, motif) in enumerate(files, 1):
        pid = f"test{number:02d}_{origin}"
        target = images / f"{pid}{'.png' if path.suffix.lower() == '.png' else '.jpg'}"
        signatures[pid] = signature(path)
        shutil.copyfile(path, target)
        keep.add(target.name)
        rows.append({"id": pid, "origin": origin, "group": motif if motif in GROUPS else "", "split": "test",
                     "hand_edit": None, "file": f"images/{target.name}", **describe(target.read_bytes())})
    for old in images.glob("test*_*"):
        if old.name not in keep:
            old.unlink()
    manifest_path.write_text(json.dumps({"tool": PROG, "manifest_version": VERSION, "stage": LOCAL_STAGE, "images": rows},
                                        indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    count = {o: sum(r["origin"] == o for r in rows) for o in ("own", "free")}
    summary = f"Wrote {len(rows)} images ({count['own']} own, {count['free']} free)"
    pairs_path, log = out / "results" / "pairs.json", out / "unmatched.txt"
    pairs_path.unlink(missing_ok=True)  # pairs of an earlier run may belong to other pictures
    log.unlink(missing_ok=True)
    if not results:
        return f"{summary} to {out}"
    matched, unmatched = match_results(signatures, edited)
    if unmatched:
        log.write_text("".join(f"{name}: {why}\n" for name, why in sorted(unmatched.items())), encoding="utf-8")
        raise OSError(f"{len(unmatched)} of {len(edited)} results fit no picture; see {log}")
    folder = out / "results" / "auto"
    folder.mkdir(parents=True, exist_ok=True)
    for old in folder.glob("test*_*"):
        old.unlink()
    pairs = {}
    for pid, (path, best, second) in sorted(matched.items()):
        name = f"{pid}{'.png' if path.suffix.lower() == '.png' else '.jpg'}"
        shutil.copyfile(path, folder / name)
        pairs[name] = {"kind": "auto", "id": pid, "corr": round(best, 3), "second": round(second, 3)}
    pairs_path.write_text(json.dumps(pairs, indent=1) + "\n", encoding="utf-8")
    missing = [r["id"] for r in rows if r["id"] not in matched]
    if missing:
        raise OSError(f"{len(missing)} of {len(rows)} pictures have no result: {', '.join(missing)}")
    return f"{summary}, {len(pairs)} results matched, to {out}"


def main(argv: list[str]) -> int:
    if any(a in ("-h", "--help") for a in argv):
        print(HELP, end="")
        return 0
    out: Path | None = None
    zip_path = check = None
    list_only = False
    local: dict[str, Path] = {}
    args = list(argv)
    try:
        while args:
            a = args.pop(0)
            if a == "--zip":
                zip_path = Path(args.pop(0)).expanduser()
            elif a == "--check":
                check = Path(args.pop(0)).expanduser()
            elif a in ("--own", "--free", "--source", "--results"):
                local[a[2:]] = Path(args.pop(0)).expanduser()
            elif a == "--list":
                list_only = True
            elif a.startswith("-"):
                raise ValueError(f"unknown option '{a}'")
            elif out is None:
                out = Path(a).expanduser()
            else:
                raise ValueError("only one output directory is allowed")
        if not (list_only or check or out):
            raise ValueError("an output directory is required")
        if local:
            if zip_path or check or list_only:
                raise ValueError("local pictures go without --zip, --check and --list")
            if not {"own", "free", "source"} & local.keys():
                raise ValueError("--results needs the pictures: --own, --free or --source")
            if "source" in local and {"own", "free"} & local.keys():
                raise ValueError("--source goes without --own and --free")
    except (ValueError, IndexError) as error:
        print(f"{PROG}: error: {error if isinstance(error, ValueError) else 'missing value'}",
              file=sys.stderr)
        print(f"Try '{PROG} --help'.", file=sys.stderr)
        return 2
    if list_only:
        print_list(sys.stdout)
        return 0
    try:
        if check:
            problems = check_zip(check)
            for problem in problems:
                print(f"{PROG}: error: {problem}", file=sys.stderr)
            if not problems:
                print(f"{check}: ok, {len(ITEMS)} images")
            return 1 if problems else 0
        assert out is not None
        if local:
            for name, path in local.items():
                if not (path.is_file() if name == "source" else path.is_dir()):
                    raise OSError(f"--{name} {path} does not exist")
            print(build_local(out, local.get("own"), local.get("free"), local.get("source"), local.get("results")))
            return 0
        out.mkdir(parents=True, exist_ok=True)
        manifest = generate(out, lambda line, **kw: print(line, **kw))
        if zip_path:
            build_zip(out, manifest, zip_path)
            problems = check_zip(zip_path)
            for problem in problems:
                print(f"{PROG}: error: {problem}", file=sys.stderr)
            if problems:
                return 1
            print(f"Wrote {zip_path} ({zip_path.stat().st_size / 1e6:.0f} MB)")
    except (OSError, zipfile.BadZipFile) as error:
        print(f"{PROG}: error: {error}", file=sys.stderr)
        return 1
    total = sum(r["bytes"] for r in manifest["images"])
    print(f"Wrote {len(manifest['images'])} images ({total / 1e6:.0f} MB) and manifest.json to {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
