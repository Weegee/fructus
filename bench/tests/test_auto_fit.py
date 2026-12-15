# SPDX-License-Identifier: GPL-3.0-or-later
"""The fit of the iPhone Auto slider values: the search finds known sliders, and the command line."""

from __future__ import annotations

import io
import unittest
from contextlib import redirect_stderr, redirect_stdout

import numpy as np

import auto_fit
import fructus_render as fr
from measurements.analysis import SRGB_LUT

RENDERER = None


def renderer() -> fr.Renderer:
    global RENDERER
    if RENDERER is None:
        RENDERER = fr.Renderer()
    return RENDERER


def scene(width: int = 640, height: int = 480) -> np.ndarray:
    """Linear RGB: a sky ramp on top, grass below, a grey card, a red patch and a skin tone patch."""
    codes = np.zeros((height, width, 3), np.uint8)
    t = np.linspace(0, 1, height // 2)[:, None, None]
    codes[:height // 2] = np.round((1 - t) * np.array([90, 140, 220]) + t * np.array([200, 220, 240])).astype(np.uint8)
    codes[height // 2:] = (60, 110, 40)
    codes[300:400, 40:160] = (128, 128, 128)
    codes[300:400, 240:360] = (180, 40, 40)
    codes[300:400, 440:560] = (224, 172, 140)
    codes[260:290, :] = (20, 20, 25)
    return SRGB_LUT[codes]


class SearchTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.original = scene()
        cls.truth = {"exposure": 20, "contrast": -10, "vibrance": 15}
        probe = auto_fit.Fitter(renderer(), cls.original, "srgb", np.zeros((480, 640, 3)))
        cls.target = auto_fit.to_lab_p3(probe.render({k: cls.truth.get(k, 0) for k in auto_fit.SLIDERS}), "srgb")

    def check(self, found: dict, remaining: float):
        for key in auto_fit.SLIDERS:
            with self.subTest(slider=key):
                self.assertLessEqual(abs(found[key] - self.truth.get(key, 0)), 4, found)
        self.assertLess(remaining, 0.5)

    def test_finds_the_sliders_from_zero(self):
        self.check(*auto_fit.Fitter(renderer(), self.original, "srgb", self.target).search({}))

    def test_finds_the_sliders_from_a_hand_start(self):
        start = auto_fit.hand_start({"slider": "Belichtung", "value": -50})
        self.assertEqual(start, {"exposure": -50})
        self.check(*auto_fit.Fitter(renderer(), self.original, "srgb", self.target).search(start))


class CommandLineTest(unittest.TestCase):
    def run_main(self, argv: list[str]) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            try:
                code = auto_fit.main(argv)
            except SystemExit as exit_:
                code = exit_.code
        return code, out.getvalue(), err.getvalue()

    def test_help(self):
        code, out, _ = self.run_main(["--help"])
        self.assertEqual(code, 0)
        self.assertIn("examples:", out)
        self.assertEqual(out.count("python3 bench/auto_fit.py"), 3)

    def test_wrong_call_exits_2(self):
        self.assertEqual(self.run_main(["--bogus"])[0], 2)
        self.assertEqual(self.run_main([])[0], 2)

    def test_missing_data_exits_1(self):
        code, out, err = self.run_main(["summary", "--fit", "/nonexistent/fit"])
        self.assertEqual(code, 1)
        self.assertEqual(out, "")
        self.assertTrue(err.startswith("auto_fit.py: error: "), err)
        code, _, err = self.run_main(["fit", "--data", "/nonexistent", "--out", "/nonexistent/out"])
        self.assertEqual(code, 1)
        self.assertIn("--data", err)

    def test_summary_finds_w(self):
        pairs = {f"p{i}": {"id": f"p{i}", "split": "train" if i < 6 else "test", "group": "normal", "hand_edit": None,
                           "sliders": {k: (10 if k == "exposure" else 5 if k == "warmth" and i < 2 else 0)
                                       for k in auto_fit.SLIDERS}, "de_mean": 1.0}
                 for i in range(8)}
        s = auto_fit.summarise({"pairs": pairs, "skipped": {}})
        self.assertEqual(s["W"], ["exposure"])
        self.assertEqual(s["sliders"]["warmth"]["all"]["moved"], 0.25)


if __name__ == "__main__":
    unittest.main()
