# SPDX-License-Identifier: GPL-3.0-or-later
"""Test images of the measurement series: identity HaldCLUT, manifest, ID marks, profiles."""

from __future__ import annotations

import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image, ImageCms

from measurements import testimages as tb


class HaldTest(unittest.TestCase):
    def test_identity_reproduces_images_within_one_level(self):
        rng = np.random.default_rng(1)
        img = rng.integers(0, 256, (200, 300, 3), dtype=np.uint8)
        ramp = np.repeat(np.arange(256, dtype=np.uint8)[None, :, None], 3, 2)
        for level in (tb.HALD_LEVEL, tb.HALD12_LEVEL):
            hald = tb.hald_identity(level)
            for source in (img, ramp):
                out = tb.hald_apply(source, hald, level)
                diff = np.abs(out.astype(int) - source.astype(int)).max()
                self.assertLessEqual(diff, 1, f"level {level}")

    def test_node_order_is_red_fastest(self):
        hald = tb.hald_identity(8)
        self.assertEqual(hald.shape, (512, 512, 3))
        self.assertEqual(tuple(hald[0, 0]), (0, 0, 0))
        self.assertEqual(tuple(hald[0, 63]), (255, 0, 0))
        self.assertEqual(tuple(hald[0, 64]), (0, 4, 0))  # green steps after a full red run
        self.assertEqual(tuple(hald[511, 511]), (255, 255, 255))
        self.assertEqual(tuple(hald[8, 0]), (0, 0, 4))  # 64 * 64 nodes per blue step

    def test_master_contains_the_identity_hald(self):
        img, feats = tb.build_master()
        hald = next(f for f in feats if f["name"] == "hald8")
        x, y, w, h = hald["rect"]
        self.assertTrue(np.array_equal(img[y:y + h, x:x + w], tb.hald_identity(tb.HALD_LEVEL)))


class SeriesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.out = Path(cls.tmp.name)
        cls.manifest = tb.generate(cls.out, "jpeg", set("ABCD"), False, lambda _: None)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def test_counts_per_block(self):
        counts = {}
        for r in self.manifest["images"]:
            counts[r["block"]] = counts.get(r["block"], 0) + 1
        self.assertEqual(counts, {"A": 60, "B": 8, "C": 3, "D": 9})

    def test_ids_indices_and_files_are_unique(self):
        records = self.manifest["images"]
        for key in ("id", "index", "file"):
            values = [r[key] for r in records]
            self.assertEqual(len(values), len(set(values)), key)
        self.assertEqual([r["index"] for r in records], list(range(1, len(records) + 1)))

    def test_ids_have_one_letter_and_two_digits_and_are_printed_first(self):
        for r in self.manifest["images"]:
            self.assertRegex(r["id"], r"^[A-D]\d\d$")
            self.assertTrue(r["label"].startswith(r["id"] + "  "), r["id"])
            self.assertTrue(r["file"].startswith(r["id"] + "_"), r["id"])

    def test_values_are_inside_the_slider_ranges(self):
        for r in self.manifest["images"]:
            for e in r["edits"]:
                if e["kind"] != "slider":
                    continue
                lo, hi = (0, 100) if e["code"] in ("SHP", "DEF", "NRD") else (-100, 100)
                self.assertTrue(lo <= e["value"] <= hi, r["id"])
                self.assertIn(e["value"], tb.SLIDER[e["code"]][3] + (50,), r["id"])

    def test_every_slider_has_four_values_in_block_a(self):
        for code, _, _, values in tb.SLIDERS:
            got = [e["value"] for r in self.manifest["images"] if r["block"] == "A"
                   for e in r["edits"] if e["code"] == code]
            self.assertEqual(got, list(values), code)

    def test_files_exist_and_hashes_match(self):
        for r in self.manifest["images"]:
            for f in r["files"]:
                path = self.out / f["file"]
                self.assertEqual(path.stat().st_size, f["bytes"])
                self.assertEqual(tb.sha256(path), f["sha256"])
        for f in self.manifest["base"]:
            self.assertEqual(tb.sha256(self.out / f["file"]), f["sha256"])

    def test_manifest_on_disk_equals_the_returned_one(self):
        on_disk = json.loads((self.out / "manifest.json").read_text(encoding="utf-8"))
        self.assertEqual(on_disk, json.loads(json.dumps(self.manifest)))

    def test_features_lie_inside_the_canvas_and_do_not_overlap(self):
        for name, layout in self.manifest["layouts"].items():
            w, h = layout["size"]
            rects = [(f["name"], f["rect"]) for f in layout["features"]]
            label = layout["id_label"]["rect"]
            code = layout["id_code"]["plate"]
            rects += [("id_label", label), ("id_code", code)]
            for n, (x, y, rw, rh) in rects:
                self.assertTrue(x >= 0 and y >= 0 and x + rw <= w and y + rh <= h, f"{name} {n}")
            for i, (n1, a) in enumerate(rects):
                for n2, b in rects[i + 1:]:
                    apart = (a[0] + a[2] <= b[0] or b[0] + b[2] <= a[0]
                             or a[1] + a[3] <= b[1] or b[1] + b[3] <= a[1])
                    self.assertTrue(apart, f"{name}: {n1} overlaps {n2}")

    def test_item_values_match_the_decoded_jpeg(self):
        path = self.out / self.manifest["images"][0]["files"][0]["file"]
        img = np.asarray(Image.open(path).convert("RGB")).astype(int)
        self.assertEqual(img.shape, (3024, 4032, 3))
        feats = {f["name"]: f for f in self.manifest["layouts"]["master"]["features"]}
        for item in feats["wedge21"]["items"] + feats["wedge64"]["items"]:
            x, y, w, h = item["rect"]
            patch = img[y + h // 4:y + 3 * h // 4, x + w // 4:x + 3 * w // 4]
            self.assertLessEqual(abs(patch.mean() - item["value"]), 1.0, item)
        for item in feats["chart24"]["items"]:
            x, y, w, h = item["rect"]
            patch = img[y + 20:y + h - 20, x + 20:x + w - 20].reshape(-1, 3).mean(axis=0)
            self.assertLessEqual(np.abs(patch - item["rgb"]).max(), 1.5, item["name"])

    def test_wedge_steps_are_distinct_and_rising(self):
        feats = {f["name"]: f for f in self.manifest["layouts"]["master"]["features"]}
        for name, count in (("wedge21", 21), ("wedge64", 64)):
            values = [i["value"] for i in feats[name]["items"]]
            self.assertEqual(len(values), count)
            self.assertEqual(values, sorted(set(values)))
            self.assertEqual((values[0], values[-1]), (0, 255))

    def test_id_mark_reads_back_from_every_jpeg(self):
        for r in self.manifest["images"]:
            img = np.asarray(Image.open(self.out / r["files"][0]["file"]).convert("RGB"))
            self.assertEqual(tb.read_id(img, tb.LAYOUTS[r["layout"]]), r["index"], r["id"])

    def test_id_mark_survives_a_strong_edit(self):
        r = self.manifest["images"][5]
        img = np.asarray(Image.open(self.out / r["files"][0]["file"]).convert("RGB"))
        dim = (img.astype(np.float64) * 0.6 + 20).astype(np.uint8)  # darker, less contrast
        self.assertEqual(tb.read_id(dim, tb.LAYOUTS["master"]), r["index"])

    def test_noise_patches_have_the_stated_sigma(self):
        img, feats = tb.build_master()
        for f in (f for f in feats if f["kind"] == "noise"):
            x, y, w, h = f["rect"]
            patch = img[y:y + h, x:x + w].astype(np.float64)
            self.assertAlmostEqual(patch.mean(), f["mean"], delta=0.5)
            self.assertAlmostEqual(patch.std(), f["sigma"], delta=0.3)

    def test_series_is_deterministic(self):
        a, _ = tb.build_master()
        b, _ = tb.build_master()
        self.assertTrue(np.array_equal(a, b))


class ProfileTest(unittest.TestCase):
    @staticmethod
    def to_srgb(rgb, name):
        src = ImageCms.ImageCmsProfile(io.BytesIO(tb.icc_profile(name)))
        dst = ImageCms.createProfile("sRGB")
        img = Image.new("RGB", (1, 1), tuple(rgb))
        out = ImageCms.profileToProfile(img, src, dst, renderingIntent=1)
        return out.getpixel((0, 0))

    def test_own_srgb_profile_matches_the_library_profile(self):
        for rgb in ((255, 255, 255), (118, 118, 118), (200, 30, 90), (10, 240, 20)):
            got = self.to_srgb(rgb, "sRGB")
            self.assertLessEqual(max(abs(a - b) for a, b in zip(got, rgb)), 2, rgb)

    def test_display_p3_is_wider_than_srgb(self):
        red = self.to_srgb((255, 0, 0), "Display P3")
        self.assertEqual(red[0], 255)  # clipped at the sRGB edge
        green = self.to_srgb((0, 255, 0), "Display P3")
        self.assertEqual(green[1], 255)
        grey = self.to_srgb((118, 118, 118), "Display P3")
        self.assertLessEqual(max(abs(g - 118) for g in grey), 2)
        pink = self.to_srgb((255, 128, 128), "Display P3")
        self.assertLess(pink[1], 125)  # the same numbers are more saturated in P3

    def test_profiles_are_embedded_in_the_jpegs(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)
            tb.generate(out, "jpeg", set("C"), False, lambda _: None)
            name = next((out / "images").glob("C01_*.jpg"))
            with Image.open(name) as image:
                icc = image.info["icc_profile"]
            self.assertEqual(icc, tb.icc_profile("Display P3"))


class CliTest(unittest.TestCase):
    def run_main(self, *args):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = tb.main(list(args))
        return code, out.getvalue(), err.getvalue()

    def test_help_is_short_and_exits_zero(self):
        code, out, err = self.run_main("--help")
        self.assertEqual(code, 0)
        self.assertLessEqual(len(out.splitlines()), 40)
        self.assertEqual(err, "")

    def test_usage_errors_exit_two_on_stderr(self):
        for args in ((), ("--bogus",), ("out", "--format", "gif"), ("out", "--only", "Z"),
                     ("a", "b")):
            code, out, err = self.run_main(*args)
            self.assertEqual(code, 2, args)
            self.assertEqual(out, "")
            self.assertIn("testimages.py: error:", err)

    def test_unwritable_directory_exits_one(self):
        code, _, err = self.run_main("/proc/nope/out", "--base-only")
        self.assertEqual(code, 1)
        self.assertIn("error:", err)

    def test_list_prints_one_line_per_image(self):
        code, out, _ = self.run_main("--list")
        self.assertEqual(code, 0)
        self.assertEqual(len(out.splitlines()), 80)
        self.assertIn("Brilliance (Brillanz) -50", out)


if __name__ == "__main__":
    unittest.main()
