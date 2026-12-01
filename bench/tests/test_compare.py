# SPDX-License-Identifier: GPL-3.0-or-later
"""The comparison tool of the slider measurements, on synthetic images with a known edit."""

from __future__ import annotations

import subprocess
import sys
import unittest
from pathlib import Path

import numpy as np

import fructus_render as fr
from measurements import analysis as aw
from measurements import compare
from measurements import testimages as tb

SCRIPT = Path(compare.__file__).resolve()


def edited(arr: np.ndarray, gain: float) -> np.ndarray:
    """What an editor that multiplies linear light and clips to the Display P3 range returns."""
    lin = aw.clip_p3(aw.SRGB_LUT[arr].astype(np.float64) * gain)
    enc = np.where(lin <= 0.0031308, lin * 12.92, 1.055 * np.power(np.maximum(lin, 1e-12), 1 / 2.4) - 0.055)
    return np.rint(np.clip(enc, 0, 1) * 255).astype(np.uint8)


class CompareEditTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        master, feats = tb.build_master()
        spec = tb.LAYOUTS["master"]
        cls.layout = {"size": [master.shape[1], master.shape[0]], "background": tb.BG, "features": feats,
                      "id_label": spec["label"], "id_code": {**spec["code"], "bits": tb.CODE_BITS}}
        cls.master = master
        cls.renderer = fr.Renderer()

    def measured(self, arr: np.ndarray) -> dict:
        features, _ = aw.measure_pic(aw.Pic(arr, "sRGB"), self.layout, None)
        return {name: {"out": features[name]} for name in compare.MEASURED}

    def rgba(self) -> np.ndarray:
        return np.dstack([self.master, np.full(self.master.shape[:2], 255, np.uint8)])

    def test_the_chain_matches_a_known_exposure_within_a_step(self):
        errors = compare.compare_edit(self.renderer, fr, self.layout, self.rgba(),
                                      self.measured(edited(self.master, 2.0)), {"exposure": 50})
        self.assertLessEqual(errors["grey_max"], 1.5)
        self.assertLessEqual(errors["colour_median"], 1.0)  # the mean is dominated by 8-bit rounding of dark channels

    def test_a_wrong_edit_shows_as_error(self):
        errors = compare.compare_edit(self.renderer, fr, self.layout, self.rgba(),
                                      self.measured(edited(self.master, 2.0)), {"exposure": 0})
        self.assertGreater(errors["grey_max"], 20)

    def test_every_judged_slider_has_a_target_with_a_known_metric(self):
        for (code, sign), targets in compare.TARGETS.items():
            self.assertIn(code, compare.KEYS)
            for metric, limit in targets:
                self.assertIn(metric, ("grey_max", "colour_max", "colour_median", "colour_mean"))
                self.assertGreater(limit, 0)


class CommandLineTest(unittest.TestCase):
    def run_tool(self, *args: str) -> subprocess.CompletedProcess:
        return subprocess.run([sys.executable, str(SCRIPT), *args], capture_output=True, text=True, timeout=120)

    def test_help_goes_to_stdout_with_exit_0(self):
        done = self.run_tool("--help")
        self.assertEqual((done.returncode, done.stderr), (0, ""))
        self.assertIn("usage: compare.py", done.stdout)

    def test_missing_arguments_are_a_usage_error(self):
        done = self.run_tool()
        self.assertEqual(done.returncode, 2)
        self.assertEqual(done.stdout, "")

    def test_unknown_slider_codes_are_a_usage_error(self):
        done = self.run_tool("--manifest", "a", "--measurements", "b", "--only", "XYZ")
        self.assertEqual(done.returncode, 2)
        self.assertIn("XYZ", done.stderr)

    def test_a_missing_file_is_an_error_with_exit_1(self):
        done = self.run_tool("--manifest", "/nonexistent/m.json", "--measurements", "/nonexistent/w.json")
        self.assertEqual(done.returncode, 1)
        self.assertIn("compare.py: error:", done.stderr)


if __name__ == "__main__":
    unittest.main()
