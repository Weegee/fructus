# SPDX-License-Identifier: GPL-3.0-or-later
"""The fit of the iPhone Auto slider values: the search finds known sliders, and the command line."""

from __future__ import annotations

import io
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

import numpy as np

import auto_fit
import automap
import fructus_render as fr
from auto import recipe
from auto.data import Pair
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
        self.assertEqual(out.count("python3 bench/auto_fit.py"), 4)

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
        code, out, err = self.run_main(["recipe", "--data", "/nonexistent", "--out", "/nonexistent/out"])
        self.assertEqual((code, out), (1, ""))
        self.assertEqual(err.count("\n"), 1, err)

    def test_summary_finds_w(self):
        pairs = {f"p{i}": {"id": f"p{i}", "split": "train" if i < 6 else "test", "group": "normal", "hand_edit": None,
                           "sliders": {k: (10 if k == "exposure" else 5 if k == "warmth" and i < 2 else 0)
                                       for k in auto_fit.SLIDERS}, "de_mean": 1.0}
                 for i in range(8)}
        s = auto_fit.summarise({"pairs": pairs, "skipped": {}})
        self.assertEqual(s["W"], ["exposure"])
        self.assertEqual(s["sliders"]["warmth"]["all"]["moved"], 0.25)


class RecipeTest(unittest.TestCase):
    """The fit of method C on invented pictures, without rendering."""

    TRUTH = {"brightness": 20, "contrast": 8, "saturation": 10, "warmth": 3}

    def test_the_fit_finds_a_known_recipe(self):
        rng = np.random.default_rng(5)
        feats, groups, wanted = {}, {}, {}
        for n in range(20):
            pid = f"p{n:02}"
            l50 = float(rng.uniform(20, 70))
            f = {"L25": l50 - float(rng.uniform(5, 15)), "L50": l50, "L75": l50 + float(rng.uniform(5, 15)),
                 "chroma": float(rng.uniform(5, 40))}
            feats[pid], groups[pid] = f, "ab"[n % 2]
            wanted[pid] = recipe.values(self.TRUTH, 1.6 - l50 / 75, 0.4 + f["chroma"] / 40)

        def score(tasks, edge=recipe.FIT_EDGE):
            return [sum((s.get(k, 0) - wanted[pid].get(k, 0)) ** 2 for k in recipe.KEYS) ** 0.5 / 10 for pid, s in tasks]

        result = recipe.fit(score, feats, groups, lambda text: None)
        self.assertLess(result["cv"]["c"], result["cv"]["fixed"])
        self.assertEqual(set(result["dropped"]), set(recipe.KEYS) - set(self.TRUTH))
        ids = list(feats)
        light = np.mean([1.6 - feats[i]["L50"] / 75 for i in ids])
        colour = np.mean([0.4 + feats[i]["chroma"] / 40 for i in ids])
        factor = {"brightness": light, "contrast": light, "saturation": colour}
        for key, v in self.TRUTH.items():
            self.assertAlmostEqual(result["c"]["recipe"][key], v * factor.get(key, 1.0), delta=2, msg=key)

    def test_values_are_whole_in_range_and_without_zeros(self):
        self.assertEqual(recipe.values({"brightness": 60, "saturation": -40, "warmth": 2.5, "tint": 0.4}, 3.0, 4.0),
                         {"brightness": 100, "saturation": -100, "warmth": 3})

    def test_the_strength_is_held_to_its_range(self):
        model = {"mean": [50.0], "std": [10.0], "weights": [1.0], "intercept": 1.0}
        self.assertEqual([automap.strength(model, [x], 4.0) for x in (0.0, 55.0, 200.0)], [0.0, 1.5, 4.0])

    def test_every_id_is_in_one_fold(self):
        groups = {f"p{n}": "abc"[n % 3] for n in range(13)}
        folds = recipe.make_folds(groups)
        self.assertEqual(len(folds), 5)
        self.assertEqual(sorted(i for f in folds for i in f), sorted(groups))

    def test_only_training_pairs_with_a_target_are_fitted(self):
        def pair(n, split="train", hand=None):
            return Pair(f"p{n:02}", "normal", split, hand, Path("o.jpg"), Path("r.jpg"), "srgb", 0.0, False)
        pairs = [pair(n) for n in range(12)] + [pair(12, "test"), pair(13, hand={"slider": "Wärme", "value": 50})]
        self.assertEqual([p.id for p in auto_fit.recipe_pairs(pairs, None)], [f"p{n:02}" for n in range(12)])
        with tempfile.TemporaryDirectory() as tmp:
            for n in range(2, 14):
                (Path(tmp) / f"p{n:02}.jpg").touch()
            chosen = auto_fit.recipe_pairs(pairs, Path(tmp))
            self.assertEqual([p.result.name for p in chosen], [f"p{n:02}.jpg" for n in range(2, 12)])
            (Path(tmp) / "p02.jpg").unlink()
            with self.assertRaises(auto_fit.DataError):
                auto_fit.recipe_pairs(pairs, Path(tmp))


if __name__ == "__main__":
    unittest.main()
