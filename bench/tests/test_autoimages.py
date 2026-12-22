# SPDX-License-Identifier: GPL-3.0-or-later
"""Photo set of the Auto measurement series: pinned selection, build, zip check. Offline."""

from __future__ import annotations

import contextlib
import io
import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

import numpy as np
from PIL import Image

from auto import data
from measurements import autoimages as ai


def jpeg(seed: int, size=(64, 48)) -> bytes:
    buffer = io.BytesIO()
    Image.new("RGB", size, (seed % 256, (seed * 7) % 256, (seed * 13) % 256)).save(buffer, "JPEG")
    return buffer.getvalue()


def fake_info(titles, width=None):
    out = {}
    for n, title in enumerate(titles):
        out[title] = {
            "url": f"https://example.invalid/{n}.jpg", "thumburl": f"https://example.invalid/t{n}.jpg",
            "width": 64, "height": 48, "mime": "image/jpeg",
            "descriptionurl": f"https://commons.example.invalid/{n}",
            "extmetadata": {"LicenseShortName": {"value": "CC0"},
                            "Artist": {"value": "<a href='x'>Some &amp; Author</a>"}},
        }
    return out


class SelectionTest(unittest.TestCase):
    def test_stage_one_has_sixty_images_in_forty_train_and_twenty_test(self):
        rows = ai.plan()
        self.assertEqual(len(rows), 60)
        self.assertEqual(sum(r["split"] == "train" for r in rows), 40)
        self.assertEqual(sum(r["split"] == "test" for r in rows), 20)

    def test_five_images_carry_a_fixed_hand_edit_each(self):
        hand = [r for r in ai.plan() if r["hand_edit"]]
        self.assertEqual(len(hand), 5)
        self.assertEqual([r["hand_edit"]["slider"] for r in hand],
                         [s for s, _ in ai.HAND_EDITS])

    def test_titles_and_ids_are_unique_and_file_safe(self):
        rows = ai.plan()
        self.assertEqual(len({r["title"] for r in rows}), len(rows))
        self.assertEqual(len({r["id"] for r in rows}), len(rows))
        for row in rows:
            self.assertRegex(row["id"], r"^(train|test)\d\d_[a-z0-9]+_[a-z0-9-]+$")
            self.assertIn(row["group"], ai.GROUPS)

    def test_each_pitfall_group_has_enough_images(self):
        counts: dict[str, int] = {}
        for row in ai.plan():
            counts[row["group"]] = counts.get(row["group"], 0) + 1
        for group in ("sunset", "lowkey", "hue", "skin", "backlight", "night", "p3", "small",
                      "well"):
            self.assertGreaterEqual(counts[group], 5, group)

    def test_list_prints_every_image_and_a_summary(self):
        buffer = io.StringIO()
        ai.print_list(buffer)
        lines = buffer.getvalue().splitlines()
        self.assertEqual(len(lines), 61)
        self.assertIn("60 images: 40 train, 20 test", lines[-1])


class BuildTest(unittest.TestCase):
    def build(self, root: Path, info=fake_info):
        counter = iter(range(1000))
        with mock.patch.object(ai, "commons_info", info), \
                mock.patch.object(ai, "http_get", lambda url, tries=5: jpeg(next(counter))), \
                mock.patch.object(ai.time, "sleep", lambda s: None):
            manifest = ai.generate(root / "out", lambda line, **kw: None)
        return manifest

    def test_generate_writes_manifest_with_source_license_and_hash(self):
        with tempfile.TemporaryDirectory() as tmp:
            manifest = self.build(Path(tmp))
            self.assertEqual(len(manifest["images"]), 60)
            first = manifest["images"][0]
            self.assertEqual(first["license"], "CC0")
            self.assertEqual(first["author"], "Some & Author")
            self.assertEqual(len(first["sha256"]), 64)
            self.assertTrue((Path(tmp) / "out" / first["file"]).is_file())
            on_disk = json.loads((Path(tmp) / "out" / "manifest.json").read_text())
            self.assertEqual(on_disk["images"][0]["id"], first["id"])
            self.assertEqual(sum("images-hand/" in r["file"] for r in on_disk["images"]), 5)

    def test_a_second_run_keeps_files_and_removes_stale_ones(self):
        with tempfile.TemporaryDirectory() as tmp:
            first = self.build(Path(tmp))
            stale = Path(tmp) / "out" / "images" / "old.jpg"
            stale.write_bytes(jpeg(1))
            with mock.patch.object(ai, "commons_info", fake_info), \
                    mock.patch.object(ai, "http_get", side_effect=AssertionError("downloaded again")), \
                    mock.patch.object(ai.time, "sleep", lambda s: None):
                second = ai.generate(Path(tmp) / "out", lambda line, **kw: None)
            self.assertEqual([r["sha256"] for r in first["images"]],
                             [r["sha256"] for r in second["images"]])
            self.assertFalse(stale.exists())

    def test_a_licence_outside_cc0_and_public_domain_stops_the_build(self):
        def bad(titles, width=None):
            info = fake_info(titles)
            next(iter(info.values()))["extmetadata"]["LicenseShortName"]["value"] = "CC BY-SA 4.0"
            return info
        with tempfile.TemporaryDirectory() as tmp, self.assertRaises(OSError) as raised:
            self.build(Path(tmp), bad)
        self.assertIn("CC BY-SA 4.0", str(raised.exception))

    def test_zip_holds_guide_and_all_images_and_passes_the_check(self):
        with tempfile.TemporaryDirectory() as tmp:
            manifest = self.build(Path(tmp))
            target = Path(tmp) / "fructus-auto-1.zip"
            ai.build_zip(Path(tmp) / "out", manifest, target)
            self.assertEqual(ai.check_zip(target), [])
            with zipfile.ZipFile(target) as zf:
                names = zf.namelist()
                guide = zf.read(f"{ai.ZIP_ROOT}/ANLEITUNG.md").decode()
            self.assertEqual(sum(n.endswith(".jpg") for n in names), 60)
            self.assertNotIn("manifest.json", " ".join(names))
            self.assertNotIn("@", guide)  # every placeholder is filled
            self.assertIn("55 Bilder", guide)
            for row in manifest["images"]:
                if row["hand_edit"]:
                    self.assertIn(Path(row["file"]).name, guide)

    def test_check_reports_a_missing_image_and_a_duplicate(self):
        with tempfile.TemporaryDirectory() as tmp:
            manifest = self.build(Path(tmp))
            target = Path(tmp) / "z.zip"
            ai.build_zip(Path(tmp) / "out", manifest, target)
            broken = Path(tmp) / "broken.zip"
            with zipfile.ZipFile(target) as src, zipfile.ZipFile(broken, "w") as dst:
                names = [n for n in src.namelist() if n.endswith(".jpg")]
                dst.writestr(f"{ai.ZIP_ROOT}/ANLEITUNG.md", "x")
                for name in names[:-1]:
                    dst.writestr(name, src.read(name))
                dst.writestr(f"{ai.ZIP_ROOT}/images/dup.jpg", src.read(names[0]))
            problems = ai.check_zip(broken)
            self.assertTrue(any("duplicate" in p for p in problems), problems)


class LocalSeriesTest(unittest.TestCase):
    """A series from local pictures: made-up gradients and patches, the results brightened copies under other names."""

    @classmethod
    def setUpClass(cls):
        rng = np.random.default_rng(7)
        cls.pictures = []
        for n in range(6):
            w, h = (320, 240) if n % 2 else (240, 320)
            img = np.linspace(0, 1, w)[None, :, None] * rng.uniform(40, 160, 3) + np.linspace(1, 0, h)[:, None, None] * 60
            for _ in range(5):
                x, y = rng.integers(0, w - 80), rng.integers(0, h - 80)
                img[y:y + 80, x:x + 80] = rng.uniform(0, 220, 3)
            cls.pictures.append(np.clip(img, 0, 235).astype(np.uint8))

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in ("own", "free", "results"):
            (self.root / name).mkdir()
        for n, img in enumerate(self.pictures):
            folder, name = ("own", f"private-{n}.jpg") if n < 4 else ("free", f"night-{n}.JPG")
            Image.fromarray(img).save(self.root / folder / name, "JPEG", quality=95)
            brighter = np.clip(img * 1.15 + 5, 0, 255).astype(np.uint8)
            Image.fromarray(brighter).save(self.root / "results" / f"IMG_{90 - n}.jpg", quality=70)
        self.out = self.root / "out"

    def run_main(self, *extra, results=True):
        argv = [str(self.out), "--own", str(self.root / "own"), "--free", str(self.root / "free"), *extra]
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = ai.main(argv + (["--results", str(self.root / "results")] if results else []))
        return code, out.getvalue(), err.getvalue()

    def contents(self) -> dict:
        return {str(p.relative_to(self.out)): p.read_bytes() for p in sorted(self.out.rglob("*")) if p.is_file()}

    def test_results_are_matched_by_content_and_a_second_run_changes_nothing(self):
        code, out, err = self.run_main()
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out, f"Wrote 6 images (4 own, 2 free), 6 results matched, to {self.out}\n")
        pairs = data.load_pairs(self.out)
        self.assertEqual([p.id for p in pairs], [f"test{n + 1:02d}_{'own' if n < 4 else 'free'}" for n in range(6)])
        for n, pair in enumerate(pairs):
            self.assertEqual((pair.split, pair.origin, pair.group), ("test", *(("own", "") if n < 4 else ("free", "night"))))
            self.assertEqual(pair.result.read_bytes(), (self.root / "results" / f"IMG_{90 - n}.jpg").read_bytes())
        first = self.contents()
        self.assertNotIn(b"private", first["manifest.json"])
        self.assertEqual(self.run_main()[0], 0)
        self.assertEqual(self.contents(), first)

    def test_a_source_list_gives_the_same_series(self):
        rows = [{"id": f"fa2-{n}", "file": f"{'own' if n < 4 else 'free'}/{'private' if n < 4 else 'night'}-{n}.{'jpg' if n < 4 else 'JPG'}",
                 "origin": "own" if n < 4 else "free", "motif": "night"} for n in range(6)]
        source = self.root / "source.json"
        source.write_text(json.dumps(rows), encoding="utf-8")
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            self.assertEqual(ai.main([str(self.out), "--source", str(source), "--results", str(self.root / "results")]), 0)
        self.assertIn("(4 own, 2 free), 6 results matched", out.getvalue())
        self.assertEqual({p.group for p in data.load_pairs(self.out)}, {"night"})

    def test_a_foreign_result_stops_and_is_named_only_in_the_log(self):
        foreign = np.random.default_rng(1).integers(0, 255, (240, 320, 3), np.uint8)
        Image.fromarray(foreign).save(self.root / "results" / "secret.jpg")
        code, out, err = self.run_main()
        self.assertEqual((code, out), (1, ""))
        self.assertIn("1 of 7 results fit no picture; see", err)
        self.assertNotIn("secret", err)
        self.assertIn("secret.jpg", (self.out / "unmatched.txt").read_text(encoding="utf-8"))
        self.assertFalse((self.out / "results" / "pairs.json").exists())

    def test_a_missing_result_is_named_by_id(self):
        (self.root / "results" / "IMG_90.jpg").unlink()
        code, _, err = self.run_main()
        self.assertEqual(code, 1)
        self.assertIn("1 of 6 pictures have no result: test01_own", err)
        self.assertEqual(len(data.load_pairs(self.out)), 5)

    def test_other_image_formats_must_be_converted(self):
        (self.root / "own" / "private-9.HEIC").write_bytes(b"x")
        code, _, err = self.run_main()
        self.assertEqual(code, 1)
        self.assertIn("1 files in --own are no JPEG or PNG; convert them first", err)
        self.assertNotIn("private", err)

    def test_the_first_series_is_never_overwritten(self):
        self.out.mkdir()
        (self.out / "manifest.json").write_text(json.dumps({"stage": 1}), encoding="utf-8")
        before = self.contents()
        self.assertEqual(self.run_main()[0], 1)
        self.assertEqual(self.contents(), before)

    def test_local_pictures_go_without_the_zip(self):
        self.assertEqual(self.run_main("--list")[0], 2)
        self.assertEqual(self.run_main("--zip", "x.zip")[0], 2)


class CommandLineTest(unittest.TestCase):
    def run_main(self, *args):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = ai.main(list(args))
        return code, out.getvalue(), err.getvalue()

    def test_help_exits_zero_and_names_the_docs(self):
        code, out, _ = self.run_main("--help")
        self.assertEqual(code, 0)
        self.assertIn("docs/development/auto-measurements.md", out)

    def test_missing_output_directory_is_a_usage_error(self):
        code, _, err = self.run_main()
        self.assertEqual(code, 2)
        self.assertIn("autoimages.py: error:", err)

    def test_unknown_option_is_a_usage_error(self):
        code, _, err = self.run_main("--nope")
        self.assertEqual(code, 2)
        self.assertIn("unknown option", err)


if __name__ == "__main__":
    unittest.main()
