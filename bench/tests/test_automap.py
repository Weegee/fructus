# SPDX-License-Identifier: GPL-3.0-or-later
"""Candidate A of Auto on synthetic scenes: the pitfalls of the brief, idempotence and the Shadows table."""

from __future__ import annotations

import unittest

import numpy as np

import automap
import fructus_render as fr

RENDERER = None


def renderer() -> fr.Renderer:
    global RENDERER
    if RENDERER is None:
        RENDERER = fr.Renderer()
    return RENDERER


def rgba(lin: np.ndarray) -> np.ndarray:
    h, w = lin.shape[:2]
    return np.dstack([lin, np.ones((h, w))]).astype(np.float32)


def everyday(scale: float = 1.0) -> np.ndarray:
    """A plain scene: sky ramp, grass, grey card, red and blue patches, a dark band; linear sRGB."""
    h, w = 240, 320
    img = np.zeros((h, w, 3))
    t = np.linspace(0, 1, h // 2)[:, None, None]
    img[:h // 2] = (1 - t) * np.array([0.10, 0.25, 0.70]) + t * np.array([0.55, 0.65, 0.85])
    img[h // 2:] = (0.05, 0.15, 0.03)
    img[150:200, 20:80] = 0.2
    img[150:200, 120:180] = (0.45, 0.03, 0.03)
    img[150:200, 220:280] = (0.03, 0.05, 0.40)
    img[130:140] = 0.004
    return img * scale


def measure_of(lin: np.ndarray, primaries: str = "srgb"):
    src = rgba(lin)
    return lambda sliders: renderer().measure(src, fr.Params(sliders=sliders, primaries=primaries, transfer=1))


class CandidateATest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.cfg = automap.load()
        cls.w = cls.cfg["sliders"]

    def compute(self, lin, current=None, primaries="srgb", bias=0.0, gain_map=False, cfg=None):
        return automap.compute(measure_of(lin, primaries), current or {}, primaries, bias, gain_map, cfg or self.cfg)

    def assert_in_range(self, values: dict):
        self.assertEqual(set(values), set(self.w))
        for key, value in values.items():
            self.assertIsInstance(value, int)
            lo, hi = automap.RANGES[key]
            self.assertTrue(lo <= value <= hi, (key, value))

    def with_white_balance(self) -> dict:
        return {**self.cfg, "sliders": sorted(set(self.w) | {"warmth", "tint"})}

    def test_a_sunset_keeps_warmth_and_tint(self):
        y = np.linspace(0, 1, 240)[:, None, None]
        img = (1 - y) * np.array([0.90, 0.35, 0.05]) + y * np.array([0.30, 0.08, 0.02])
        img = np.broadcast_to(img, (240, 320, 3)).copy()
        values = self.compute(img, {"warmth": 12, "tint": -3}, cfg=self.with_white_balance())
        self.assertEqual((values["warmth"], values["tint"]), (12, -3))

    def test_low_key_keeps_its_highlights(self):
        img = np.full((240, 320, 3), 0.01)
        img[:24, :] = 0.8  # 10 % bright
        m = measure_of(img)({})
        values = self.compute(img)
        protect = self.cfg["protect"]
        ev = values["exposure"] / 50.0
        y = m[..., :3].astype(np.float64) @ np.array(automap.LUMA["srgb"])
        self.assertLessEqual(np.percentile(y * 2 ** ev, 99), protect["p99Limit"] + 0.01)
        rgb = m[..., :3].astype(np.float64)
        grow = automap.clipped_share(rgb * 2 ** ev, protect["clipCode"]) - automap.clipped_share(rgb, protect["clipCode"])
        self.assertLessEqual(grow, protect["maxClipIncrease"])

    def test_a_dominant_hue_keeps_warmth_and_tint(self):
        rng = np.random.default_rng(3)
        img = np.clip(np.array([0.05, 0.40, 0.04]) * rng.uniform(0.5, 1.5, (240, 320, 1)), 0, 1)
        values = self.compute(img, {"warmth": -8, "tint": 5}, cfg=self.with_white_balance())
        self.assertEqual((values["warmth"], values["tint"]), (-8, 5))

    def test_skin_is_no_exception(self):
        img = everyday()
        img[40:220, 60:260] = (0.55, 0.32, 0.22)
        self.assert_in_range(self.compute(img))

    def test_an_underexposed_scene_is_brightened(self):
        self.assertGreater(self.compute(everyday(0.25))["exposure"], 0)

    def test_exif_compensation_is_intent(self):
        img = everyday(1.4)
        plain, minus = self.compute(img)["exposure"], self.compute(img, bias=-1.0)["exposure"]
        self.assertLess(plain, 0)  # no highlight limit in the way
        self.assertAlmostEqual(plain - minus, 50 * self.cfg["a"]["biasWeight"], delta=3)

    def test_a_gain_map_base_image_keeps_its_highlights(self):
        if "highlights" not in self.w:
            self.skipTest("Auto does not set Highlights")
        img = everyday(0.6)
        img[:24] = 0.97  # a bright tenth, as the base image of an Ultra HDR photo has
        self.assertLess(self.compute(img)["highlights"], 0)
        self.assertEqual(self.compute(img, gain_map=True)["highlights"], 0)

    def test_display_p3(self):
        self.assert_in_range(self.compute(everyday(), primaries="p3"))

    def test_a_second_auto_changes_nothing(self):
        img = everyday(0.6)
        first = self.compute(img, {"vignette": 20, "warmth": 7})
        self.assertNotIn("vignette", first)
        second = self.compute(img, {**first, "vignette": 20, "warmth": 7})
        self.assertEqual(first, second)
        cfg = self.with_white_balance()
        first = self.compute(img, {"vignette": 20}, cfg=cfg)
        self.assertEqual(self.compute(img, {**first, "vignette": 20}, cfg=cfg), first)

    def test_a_hand_value_inside_w_is_replaced(self):
        img = everyday(0.6)
        self.assertEqual(self.compute(img, {"exposure": -50}), self.compute(img))

    def test_a_tiny_image(self):
        self.assert_in_range(self.compute(everyday()[::20, ::20]))

    def test_never_sets_the_spatial_sliders(self):
        self.assertFalse(set(self.w) & set(automap.NEVER))


class ShadowsTableTest(unittest.TestCase):
    def test_the_table_in_auto_json_is_current(self):
        stored = automap.load()["a"]["shadowsTable"]
        fresh = automap.calibrate(renderer())
        self.assertEqual([v for _, v in stored], [v for _, v in fresh])
        np.testing.assert_allclose([g for g, _ in stored], [g for g, _ in fresh], atol=0.01)
        self.assertEqual([g for g, _ in stored], sorted(g for g, _ in stored))


class RulesTest(unittest.TestCase):
    def test_rounding_is_floor_of_x_plus_half(self):
        self.assertEqual([automap.rnd(x) for x in (-2.5, -0.5, 0.5, 1.5, 2.4999)], [-2, 0, 1, 2, 2])

    def test_block_mean_averages_only_existing_pixels(self):
        img = np.arange(5 * 3, dtype=float).reshape(3, 5)
        out = automap.block_mean(img, 2)  # f = 3
        self.assertEqual(out.shape, (1, 2))
        np.testing.assert_allclose(out, [[img[:, :3].mean(), img[:, 3:].mean()]])


if __name__ == "__main__":
    unittest.main()


def train_on_scenes(w_set: list[str]) -> dict:
    """Section b trained on a small set of synthetic scenes with made-up targets (no photo data)."""
    rng = np.random.default_rng(7)
    samples = {k: [] for k in w_set}
    for i in range(24):
        img = everyday(float(rng.uniform(0.2, 1.6)))
        img = np.clip(img * rng.uniform(0.8, 1.2, 3), 0, 1)
        m = measure_of(img)({})
        f = automap.features(m, "srgb")
        mid = 2 ** f[automap.FEATURES.index("log2 P50")]
        targets = {"exposure": 50 * np.log2(0.18 / mid), "tint": -400 * f[automap.FEATURES.index("cast Q")],
                   "warmth": -400 * f[automap.FEATURES.index("cast I")], "vibrance": 10.0, "saturation": 5.0}
        for key in w_set:
            samples[key].append((f, float(targets.get(key, rng.normal(0, 3)))))
    return automap.train_b(samples)


class CandidateBTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cfg = automap.load()
        cls.w = sorted(set(cfg["sliders"]) | {"warmth", "tint"})
        cls.cfg = {**cfg, "method": "b", "sliders": cls.w, "b": train_on_scenes(cls.w)}

    def compute(self, lin, current=None, measure=None):
        return automap.compute(measure or measure_of(lin), current or {}, "srgb", 0.0, False, self.cfg)

    def test_at_most_five_measures_with_the_values_of_earlier_stages(self):
        calls = []
        inner = measure_of(everyday(0.4))

        def counting(sliders):
            calls.append(dict(sliders))
            return inner(sliders)

        values = self.compute(None, {"vignette": 10}, measure=counting)
        self.assertLessEqual(len(calls), 5)
        self.assertEqual(calls[0], {"vignette": 10})
        for before, after in zip(calls, calls[1:]):
            self.assertLessEqual(set(before), set(after))
        self.assertEqual(calls[1].get("exposure", 0), values["exposure"])

    def test_skin_is_left_out_of_the_chroma_and_damps_white_balance(self):
        img = everyday()
        img[:, :] = (0.55, 0.32, 0.22)
        skin = automap.skin_mask(img, "srgb")
        self.assertGreater(skin.mean(), 0.99)
        self.assertEqual(automap.chroma_without_skin(img, "srgb", skin), 0.0)
        cast = everyday() * np.array([1.0, 0.9, 0.7])
        with_skin = cast.copy()
        with_skin[:144] = np.array([0.55, 0.32, 0.22]) * np.array([1.0, 0.9, 0.7])  # 60 % skin under the same cast
        f_cast = automap.features(measure_of(cast)({}), "srgb")
        f_skin = automap.features(measure_of(with_skin)({}), "srgb")
        self.assertGreater(f_skin[automap.FEATURES.index("skin")], 0.5)
        self.assertLess(f_cast[automap.FEATURES.index("skin")], 0.1)
        # the same features with and without the skin share: the skin share alone damps Warmth
        cfg = {**self.cfg, "sliders": ["warmth"]}
        bare = f_skin.copy()
        bare[automap.FEATURES.index("skin")] = 0.0
        warmth = {}
        for name, f in (("skin", f_skin), ("bare", bare)):
            orig = automap.features
            automap.features = lambda *a, f=f, **k: f
            try:
                warmth[name] = automap.compute(measure_of(with_skin), {}, "srgb", 0.0, False, cfg)["warmth"]
            finally:
                automap.features = orig
        self.assertNotEqual(warmth["bare"], 0)
        self.assertLess(abs(warmth["skin"]), abs(warmth["bare"]))

    def test_ranges_keys_and_idempotence(self):
        img = everyday(0.5)
        first = self.compute(img, {"vignette": 20})
        self.assertEqual(set(first), set(self.w))
        for key, value in first.items():
            self.assertTrue(-100 <= value <= 100)
        self.assertEqual(self.compute(img, {**first, "vignette": 20}), first)

    def test_low_key_keeps_its_highlights(self):
        img = np.full((240, 320, 3), 0.01)
        img[:24, :] = 0.8
        m = measure_of(img)({})
        ev = self.compute(img)["exposure"] / 50.0
        y = m[..., :3].astype(np.float64) @ np.array(automap.LUMA["srgb"])
        self.assertLessEqual(np.percentile(y * 2 ** ev, 99), self.cfg["protect"]["p99Limit"] + 0.01)

    def test_a_tiny_image(self):
        values = self.compute(everyday()[::20, ::20])
        self.assertEqual(set(values), set(self.w))

    def test_features_are_finite_for_black_and_white(self):
        for level in (0.0, 1.0):
            img = np.full((12, 16, 4), level, np.float32)
            self.assertTrue(np.all(np.isfinite(automap.features(img, "srgb"))))

    def test_ridge_finds_a_linear_rule(self):
        rng = np.random.default_rng(1)
        x = rng.normal(size=(40, 3))
        fit = automap.fit_ridge(x, 2 * x[:, 0] - x[:, 2] + 5)
        b = {k: {"v": fit[k]} for k in ("mean", "std", "ridge")}
        self.assertAlmostEqual(automap.predict(b, "v", np.array([1.0, 0.0, 1.0])), 6.0, delta=0.1)
