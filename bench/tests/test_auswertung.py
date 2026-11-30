# SPDX-License-Identifier: GPL-3.0-or-later
"""Measure step of the analysis tool, checked on synthetic images with known transforms."""

from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image

from messreihe import auswertung as aw
from messreihe import testbilder as tb

SCRIPT = Path(aw.__file__).resolve()


def to_linear(arr: np.ndarray) -> np.ndarray:
    return aw.SRGB_LUT[arr]


def to_code(lin: np.ndarray) -> np.ndarray:
    lin = np.clip(lin, 0.0, 1.0)
    enc = np.where(lin <= 0.0031308, lin * 12.92, 1.055 * np.power(lin, 1 / 2.4) - 0.055)
    return np.rint(enc * 255).astype(np.uint8)


def gain(arr: np.ndarray, factor: float) -> np.ndarray:
    return to_code(to_linear(arr) * np.float32(factor))


def save_jpeg(path: Path, arr: np.ndarray, profile: str, subsampling: int, quality: int) -> None:
    Image.fromarray(arr, "RGB").save(path, "JPEG", quality=quality, subsampling=subsampling,
                                     icc_profile=tb.icc_profile(profile))


def run(*args: str) -> subprocess.CompletedProcess:
    return subprocess.run([sys.executable, "-I", str(SCRIPT), *args], capture_output=True,
                          text=True, timeout=300)


class ColourTest(unittest.TestCase):
    def test_profile_names_are_detected(self):
        self.assertEqual(aw.detect_profile(tb.icc_profile("Display P3")), "Display P3")
        self.assertEqual(aw.detect_profile(tb.icc_profile("sRGB")), "sRGB")
        self.assertEqual(aw.detect_profile(None), "sRGB")
        self.assertEqual(aw.detect_profile(b"garbage"), "sRGB")

    def test_p3_red_is_outside_srgb(self):
        red = aw.P3_TO_SRGB @ np.array([1.0, 0.0, 0.0], np.float32)
        np.testing.assert_allclose(red, [1.2249, -0.0420, -0.0197], atol=2e-3)
        np.testing.assert_allclose(aw.P3_TO_SRGB @ np.ones(3, np.float32), np.ones(3), atol=1e-4)

    def test_oklab_of_white_and_black(self):
        np.testing.assert_allclose(aw.oklab(np.ones(3)), [1, 0, 0], atol=1e-3)
        np.testing.assert_allclose(aw.oklab(np.zeros(3)), [0, 0, 0], atol=1e-9)


class SeriesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        root = Path(cls.tmp.name)
        (root / "images").mkdir()
        (root / "results").mkdir()
        master, mfeats = tb.build_master()
        hald, hfeats = tb.build_hald12()
        cls.mlayout = tb.LAYOUTS["master"]
        layouts = {}
        for name, arr, feats in (("master", master, mfeats), ("hald12", hald, hfeats)):
            spec = tb.LAYOUTS[name]
            layouts[name] = {"size": [arr.shape[1], arr.shape[0]], "background": tb.BG,
                             "features": feats, "id_label": spec["label"],
                             "id_code": {**spec["code"], "bits": tb.CODE_BITS,
                                         "prefix": list(tb.CODE_PREFIX), "black_is_one": True}}
        cls.layouts = layouts

        def stamped(arr, name, index):
            img = arr.copy()
            tb.stamp_id(img, tb.LAYOUTS[name], f"T{index}", index)
            return img

        orig_master = stamped(master, "master", 1)
        orig_hald = stamped(hald, "hald12", 3)
        save_jpeg(root / "images/m.jpg", orig_master, "sRGB", 0, 100)
        save_jpeg(root / "images/h.jpg", orig_hald, "sRGB", 0, 100)
        cls.orig_master = orig_master
        images = []
        for index, (cid, block, layout, orig) in enumerate(
                [("A01", "A", "master", "m"), ("C01", "C", "master", "m"),
                 ("D01", "D", "hald12", "h")], 1):
            images.append({"index": index, "id": cid, "block": block, "layout": layout,
                           "profile": "sRGB", "edits": [], "file": cid,
                           "files": [{"file": f"images/{orig}.jpg", "format": "jpeg"}]})
        (root / "manifest.json").write_text(json.dumps(
            {"manifest_version": 1, "layouts": layouts, "base": [], "images": images}))

        # results: A01 = gain x2 in linear light, 4:2:0; C01 = same numbers tagged P3; D01 = hald
        save_jpeg(root / "results/gain2.jpg", gain(orig_master, 2.0), "sRGB", 2, 95)
        save_jpeg(root / "results/p3.jpg", stamped(master, "master", 2), "Display P3", 2, 95)
        (root / "results/deep").mkdir()
        save_jpeg(root / "results/deep/hald.jpg", orig_hald, "sRGB", 0, 100)
        save_jpeg(root / "results/flat.jpg", np.full((3024, 4032, 3), 118, np.uint8), "sRGB", 2, 90)
        save_jpeg(root / "results/small.jpg", np.zeros((64, 64, 3), np.uint8), "sRGB", 2, 90)
        (root / "results/notes.txt").write_text("not an image")
        cls.root = root
        cls.proc = run("measure", "--manifest", str(root / "manifest.json"), "--out",
                       str(root / "out"), "--jobs", "2", str(root / "results"))
        out = root / "out/messwerte.json"
        cls.doc = json.loads(out.read_text()) if out.exists() else {}

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def feature(self, name):
        return next(f for f in self.layouts["master"]["features"] if f["name"] == name)

    def test_run_succeeds_and_names_unreadable_files_only_as_skipped(self):
        self.assertEqual(self.proc.returncode, 0, self.proc.stderr)
        skipped = [line for line in self.proc.stderr.splitlines() if line.startswith("skipped:")]
        self.assertEqual(sorted(Path(s.split(": ", 1)[1]).name for s in skipped),
                         ["flat.jpg", "small.jpg"])
        self.assertNotIn("notes.txt", self.proc.stderr)

    def test_summary_goes_to_stdout_with_one_line_per_block(self):
        lines = self.proc.stdout.splitlines()
        for block in "ACD":
            self.assertTrue(any(l.startswith(f"Block {block}") and "1 of 1" in l for l in lines))
        self.assertTrue(any(l.startswith("Total") and "3 of 3" in l for l in lines))
        self.assertEqual(self.doc["schema_version"], 1)
        self.assertEqual(sorted(self.doc["images"]), ["A01", "C01", "D01"])
        self.assertEqual(self.doc["missing"], [])

    def test_record_fields(self):
        rec = self.doc["images"]["A01"]
        self.assertEqual((rec["block"], rec["layout"], rec["size"]), ("A", "master", [4032, 3024]))
        self.assertEqual((rec["profile_in"], rec["profile_out"]), ("sRGB", "sRGB"))
        self.assertTrue(rec["file"].endswith("gain2.jpg"))
        self.assertEqual(len(rec["features"]), len(self.layouts["master"]["features"]) + 1)
        for name, both in rec["features"].items():
            self.assertEqual(sorted(both), ["in", "out"], name)

    def test_wedge_gain_of_two_is_recovered(self):
        wedge = self.doc["images"]["A01"]["features"]["wedge21"]
        codes = [i["value"] for i in self.feature("wedge21")["items"]]
        checked = 0
        for code, y_in, y_out in zip(codes, wedge["in"]["y"], wedge["out"]["y"]):
            if 90 <= code <= 170:
                self.assertAlmostEqual(y_out / y_in, 2.0, delta=0.04, msg=f"code {code}")
                checked += 1
        self.assertGreaterEqual(checked, 5)

    def test_originals_measure_as_built(self):
        wedge = self.doc["images"]["A01"]["features"]["wedge64"]["in"]
        step = self.feature("wedge64")["items"][40]
        self.assertAlmostEqual(wedge["y"][40], float(aw.SRGB_LUT[step["value"]]), delta=1e-3)
        ramp = self.doc["images"]["A01"]["features"]["ramp_full"]["in"]
        self.assertEqual(ramp["green_codes"], 256)
        self.assertEqual(ramp["max_code_gap"], 1)

    def test_p3_tagged_copy_has_larger_chroma(self):
        rec = self.doc["images"]["C01"]
        self.assertEqual((rec["profile_in"], rec["profile_out"]), ("sRGB", "Display P3"))
        gamut = rec["features"]["gamut18"]
        chroma_in = np.array([c for _, c, _ in gamut["in"]["lch"]])
        chroma_out = np.array([c for _, c, _ in gamut["out"]["lch"]])
        self.assertTrue(np.all(chroma_out > chroma_in * 1.02))  # blue gains the least
        self.assertGreater(float(np.mean(chroma_out / chroma_in)), 1.1)
        # P3 primaries lie outside sRGB: a negative linear channel must survive
        self.assertLess(np.min(gamut["out"]["rgb"]), 0.0)
        grey = rec["features"]["wedge21"]
        np.testing.assert_allclose(grey["out"]["mean"][10], grey["in"]["mean"][10], atol=2e-3)

    def test_hald12_table_and_diagonal(self):
        lut = np.load(self.root / "out/lut/D01_out.npy")
        self.assertEqual((lut.shape, lut.dtype), ((144, 144, 144, 3), np.float16))
        node = np.load(self.root / "out/lut/D01_in.npy")
        self.assertEqual(tuple(node[5, 6, 7]), tuple(tb.hald_identity(12).reshape(-1, 3)[
            5 * 144 * 144 + 6 * 144 + 7]))
        self.assertLessEqual(np.abs(lut.astype(int) - node.astype(int)).max(), 4)
        diag = self.doc["images"]["D01"]["features"]["hald12"]["out"]["diag_raw"]
        self.assertEqual(len(diag), 144)
        self.assertAlmostEqual(diag[100][0], round(100 * 255 / 143), delta=3)

    def test_master_writes_its_hald8_table(self):
        self.assertTrue((self.root / "out/lut/A01_in.npy").exists())
        self.assertEqual(np.load(self.root / "out/lut/A01_out.npy").shape, (64, 64, 64, 3))

    def test_vignette_of_flat_background(self):
        bg = self.doc["images"]["A01"]["features"]["background"]
        self.assertGreater(bg["out"]["pixels"], 500000)
        self.assertEqual(bg["in"]["pixels"], bg["out"]["pixels"])
        ys = [v for v in bg["in"]["y"] if v is not None]
        self.assertAlmostEqual(min(ys), max(ys), delta=1e-4)
        ratio = [o / i for o, i in zip(bg["out"]["y"], bg["in"]["y"]) if o and i]
        self.assertAlmostEqual(float(np.median(ratio)), 2.0, delta=0.04)

    def test_id_is_read_under_strong_gain(self):
        code = self.layouts["master"]["id_code"]
        for factor in (0.25, 4.0, 1.0):
            self.assertEqual(aw.read_code(gain(self.orig_master, factor), code), 1, factor)

    def test_image_without_code_gives_none(self):
        code = self.layouts["master"]["id_code"]
        self.assertIsNone(aw.read_code(np.full((3024, 4032, 3), 128, np.uint8), code))


def synthetic_doc() -> dict:
    """A measurement file whose wedge64 outputs follow the exact slider formulas."""
    codes = np.rint(np.arange(64) * 255 / 63).astype(int)
    yi = aw.SRGB_LUT[codes].astype(np.float64)
    rng = np.random.default_rng(3)
    chart = rng.uniform(0.02, 0.6, (24, 3))
    gamut = rng.uniform(0.0, 0.9, (18, 3))

    def exp(y, v):
        return y * 2 ** (v / 50)

    def blk(y, v):
        b = v / 2000
        return (y - b) / (1 - b)

    def con(y, v):
        x = np.sqrt(y)
        return np.clip(x + 1.70 * v / 100 * x * (1 - x) * (2 * x - 1), 0, 1) ** 2

    def brt(y, v):
        x = y ** (1 / 2.6)
        return np.clip(x + 0.2 * x * (1 - x) * (1 + 2.6 * x), 0, 1) ** 2.6

    def side(y):
        grey = np.repeat(y[:, None], 3, 1)
        return {"wedge64": {"y": y.tolist(), "mean": grey.tolist()},
                "chart24": {"rgb": chart.tolist()}, "gamut18": {"rgb": gamut.tolist()}}

    images = {}
    n = 0
    for code, fn, values in (("EXP", exp, (-100, -50, 50, 100)), ("BLK", blk, (-100, -50, 50, 100)),
                             ("CON", con, (-100, -50, 50, 100)), ("BRT", brt, (100,))):
        for v in values:
            n += 1
            cid = f"A{n:02d}"
            yo = np.clip(fn(yi, v), 0, 1)
            feats = {name: {"in": side(yi)[name], "out": side(yo)[name]} for name in side(yi)}
            images[cid] = {"id": cid, "index": n, "block": "A", "layout": "master",
                           "edits": [{"kind": "slider", "code": code, "value": v}],
                           "features": feats}
    return {"schema_version": 1, "images": images}


class FitTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.doc = synthetic_doc()
        cls.fit = aw.run_fit(cls.doc)
        cls.rows = {r["label"]: r for r in cls.fit.rows}

    def test_exposure_recovers_the_ev(self):
        for v in (-100, -50, 50, 100):
            self.assertAlmostEqual(self.rows[f"EXP {v:+d}"]["params"]["ev"], v / 50, delta=0.01 * abs(v / 50))

    def test_black_point_recovers_b_per_v(self):
        for v in (-100, -50, 50, 100):
            self.assertAlmostEqual(self.rows[f"BLK {v:+d}"]["params"]["b_per_v"], 0.0005, delta=5e-6)

    def test_contrast_recovers_k_and_pivot(self):
        for v in (-100, -50, 50, 100):
            p = self.rows[f"CON {v:+d}"]["params"]
            self.assertAlmostEqual(p["k"], 1.70, delta=0.017)
            self.assertAlmostEqual(p["pivot_x"], 0.5, delta=0.005)
        self.assertAlmostEqual(self.rows["CON common"]["params"]["k"], 1.70, delta=0.017)

    def test_positive_brightness_recovers_the_scale(self):
        self.assertAlmostEqual(self.rows["BRT +100"]["params"]["s"], 0.2, delta=0.002)

    def test_models_reproduce_their_own_data(self):
        for label, r in self.rows.items():
            if r["max"] is not None and label.split()[0] in ("EXP", "BLK", "CON", "BRT") \
                    and "colour" not in label and "common" not in label:
                self.assertLess(r["max"], 0.8, label)
                self.assertLess(r["mean"], 0.3, label)

    def test_p3_clip_and_code_error_helpers(self):
        np.testing.assert_allclose(aw.clip_p3(np.array([0.2, 0.3, 0.4])), [0.2, 0.3, 0.4], atol=1e-9)
        self.assertLessEqual(aw.clip_p3(np.array([3.0, 0.0, 0.0])).max(), 1.2250)
        self.assertAlmostEqual(float(aw.enc8(0.2158605)), 128.0, delta=0.01)
        self.assertAlmostEqual(float(aw.enc8(-0.2158605)), -128.0, delta=0.01)

    def test_command_writes_table_json_and_three_plots(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "messwerte.json"
            src.write_text(json.dumps(self.doc))
            proc = run("fit", str(src), "--out", f"{tmp}/k/kennlinien.json", "--plots", f"{tmp}/p")
            self.assertEqual(proc.returncode, 0, proc.stderr)
            self.assertIn("EXP +50", proc.stdout)
            self.assertIn("CON common", proc.stdout)
            data = json.loads(Path(f"{tmp}/k/kennlinien.json").read_text())
            self.assertEqual(data["schema_version"], 1)
            self.assertTrue(any(r["label"] == "BRT +100" for r in data["rows"]))
            for name in ("tone", "colour", "warmth"):
                self.assertGreater(Path(f"{tmp}/p/{name}.png").stat().st_size, 2000)

    def test_usage_errors_and_bad_input(self):
        for args in (["fit"], ["fit", "--bogus", "x.json"], ["fit", "a.json", "b.json"],
                     ["fit", "a.json", "--out"]):
            proc = run(*args)
            self.assertEqual(proc.returncode, 2, args)
            self.assertIn("auswertung.py: error:", proc.stderr)
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(run("fit", f"{tmp}/none.json").returncode, 1)
            bad = Path(tmp) / "bad.json"
            bad.write_text(json.dumps({"schema_version": 2, "images": {}}))
            self.assertEqual(run("fit", str(bad)).returncode, 1)


class CommandLineTest(unittest.TestCase):
    def test_usage_errors_exit_2(self):
        for args in ([], ["measure"], ["measure", "--manifest", "m.json", "--out", "o"],
                     ["measure", "--bogus"], ["frobnicate"],
                     ["measure", "--manifest", "m", "--out", "o", "--jobs", "0", "x"]):
            proc = run(*args)
            self.assertEqual(proc.returncode, 2, args)
            self.assertEqual(proc.stdout, "")
            self.assertIn("auswertung.py: error:", proc.stderr)

    def test_help_exits_0_on_stdout(self):
        proc = run("--help")
        self.assertEqual(proc.returncode, 0)
        self.assertIn("Usage: auswertung.py measure", proc.stdout)
        self.assertEqual(proc.stderr, "")
        self.assertEqual(run("-h").stdout, proc.stdout)
        self.assertGreater(len(run("--help", "all").stdout), len(proc.stdout))

    def test_missing_manifest_exits_1(self):
        with tempfile.TemporaryDirectory() as tmp:
            proc = run("measure", "--manifest", f"{tmp}/none.json", "--out", f"{tmp}/o", tmp)
            self.assertEqual(proc.returncode, 1)
            self.assertIn("error", proc.stderr)


if __name__ == "__main__":
    unittest.main()
