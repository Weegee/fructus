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

from PIL import Image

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
