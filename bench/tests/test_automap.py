# SPDX-License-Identifier: GPL-3.0-or-later
"""Methods A and C of Auto on synthetic scenes: the pitfalls of the brief, idempotence and the Shadows table."""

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
        return automap.compute(measure_of(lin, primaries), current or {}, primaries, bias, gain_map, cfg or self.cfg, "a")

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


class MethodCTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.cfg = automap.load()
        cls.w = cls.cfg["c"]["sliders"]

    def compute(self, lin, current=None, primaries="srgb"):
        return automap.compute(measure_of(lin, primaries), current or {}, primaries, 0.0, False, self.cfg, "c")

    def assert_in_range(self, values: dict):
        self.assertEqual(list(values), self.w)
        for key, value in values.items():
            self.assertIsInstance(value, int)
            lo, hi = automap.RANGES[key]
            self.assertTrue(lo <= value <= hi, (key, value))

    def test_the_values_are_whole_and_in_range(self):
        self.assert_in_range(self.compute(everyday()))
        self.assert_in_range(self.compute(everyday(), primaries="p3"))

    def test_exposure_is_always_zero(self):
        self.assertEqual(self.compute(everyday())["exposure"], 0)
        self.assertEqual(self.compute(everyday(), {"exposure": -50}), self.compute(everyday()))

    def test_a_dark_scene_gets_at_least_the_brightness_of_the_plain_one(self):
        self.assertGreaterEqual(self.compute(everyday(0.25))["brightness"], self.compute(everyday())["brightness"])

    def test_a_second_auto_changes_nothing(self):
        img = everyday(0.6)
        first = self.compute(img, {"vignette": 20, "exposure": 30})
        self.assertNotIn("vignette", first)
        self.assertEqual(self.compute(img, {**first, "vignette": 20}), first)

    def test_only_a_result_brighter_than_the_bright_original_shrinks(self):
        def flat(level: float):
            """The start has level 0.955, above p99Limit; every image with values has `level`."""
            return lambda sliders: np.full((8, 8, 4), level if sliders else 0.955, np.float32)
        cfg = {**self.cfg, "c": {**self.cfg["c"], "protect": {**self.cfg["c"]["protect"], "maxClipIncrease": 1.0}}}
        raw = automap._rules_c(flat(0.955)({}), "srgb", cfg)
        want = {k: automap.rnd(raw.get(k, 0.0)) for k in self.w}
        self.assertTrue(any(want.values()))
        self.assertEqual(automap.compute(flat(0.95), {}, "srgb", 0.0, False, cfg, "c"), want)
        shrunk = automap.compute(flat(0.97), {}, "srgb", 0.0, False, cfg, "c")
        self.assertLess(sum(map(abs, shrunk.values())), sum(map(abs, want.values())))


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


class ProtectClippingTest(unittest.TestCase):
    """The limit for the brightest percent as method C applies it, on a `measure` that gives flat images."""

    PROTECT = {"clipCode": 250, "maxClipIncrease": 1.0, "p99Limit": 0.9}

    def protect(self, start: float, per_step: float) -> dict:
        def measure(sliders):
            return np.full((4, 4, 4), start + per_step * sliders.get("brightness", 0), np.float32)
        return automap._protect_clipping(measure, {}, {"brightness": 20.0}, ["brightness"], self.PROTECT, "srgb",
                                         against_start=True)

    def test_a_result_no_brighter_than_the_start_stays(self):
        self.assertEqual(self.protect(0.95, -0.001), {"brightness": 20.0})

    def test_a_brighter_result_above_the_limit_shrinks(self):
        self.assertLess(self.protect(0.89, 0.002)["brightness"], 20.0)

    def test_light_shrinks_before_colour_when_the_block_says_so(self):
        def values(protect: dict, enough: int) -> dict:
            def measure(sliders):
                return np.full((4, 4, 4), 0.95 if sliders.get("exposure", 0) > enough else 0.85, np.float32)
            raw = automap._protect_clipping(measure, {}, {"exposure": 40.0, "warmth": 20.0}, ["exposure", "warmth"],
                                            protect, "srgb", against_start=True)
            return {k: automap.rnd(v) for k, v in raw.items()}
        light_first = {**self.PROTECT, "lightFirst": 4}
        self.assertEqual(values(self.PROTECT, 25), {"exposure": 20, "warmth": 10})
        self.assertEqual(values(light_first, 25), {"exposure": 20, "warmth": 20})
        self.assertEqual(values(light_first, 8)["warmth"], 14, "the colour follows in round 5")


class CheckFileTest(unittest.TestCase):
    """bench/reference/auto-check.json, replayed without rendering: the same requests, the same values."""

    def test_the_recorded_cases_give_the_same_values(self):
        import json
        data = json.loads(automap.CHECK_PATH.read_text(encoding="utf-8"))
        cfg = automap.load()
        self.assertEqual(data["method"], cfg["method"])
        self.assertEqual([case["method"] for case in data["cases"]], ["a"] * 8 + ["c"] * 8 + ["rich"] * 8)
        for case in data["cases"]:
            calls = iter(case["calls"])
            name = f"{case['method']}: {case['name']}"

            def measure(sliders, calls=calls, name=name):
                call = next(calls)
                self.assertEqual(dict(sliders), call["sliders"], name)
                return np.array(call["rgba"], np.float32).reshape(call["height"], call["width"], 4)

            values, raw = automap.compute_raw(measure, case["current"], case["primaries"], case["exposureBiasEv"],
                                              case["gainMap"], cfg, case["method"])
            self.assertIsNone(next(calls, None), name)
            self.assertEqual(values, case["values"], name)
            for key, v in case["raw"].items():
                self.assertAlmostEqual(raw[key], v, delta=1e-9, msg=f"{name}: {key}")


class FilterCheckFileTest(unittest.TestCase):
    """bench/reference/KEY-check.json, replayed without rendering: the sliders the filter computes and their
    sum with the person's."""

    def test_the_recorded_cases_give_the_same_values(self):
        import json

        import filtermap
        computed = [key for key in filtermap.keys() if filtermap.model(key)]
        self.assertEqual(computed, ["athletic", "bright"])
        for key in computed:
            with self.subTest(key):
                self.replay(json.loads(automap.filter_check_path(key).read_text(encoding="utf-8")))

    def replay(self, data):
        import filtermap
        model = filtermap.model(data["filter"])
        self.assertEqual(len(data["cases"]), 8)
        for case in data["cases"]:
            calls = iter(case["calls"])

            def measure(sliders, calls=calls, name=case["name"]):
                call = next(calls)
                self.assertEqual(dict(sliders), call["sliders"], name)
                return np.array(call["rgba"], np.float32).reshape(call["height"], call["width"], 4)

            values, raw = automap.filter_values(measure, case["primaries"], model)
            self.assertIsNone(next(calls, None), case["name"])
            self.assertEqual(values, case["values"], case["name"])
            self.assertEqual(list(values), model["sliders"])
            for key, v in case["raw"].items():
                self.assertAlmostEqual(raw[key], v, delta=1e-9, msg=f"{case['name']}: {key}")
        values = data["cases"][0]["values"]
        for case in data["effective"]:
            self.assertEqual(filtermap.effective(case["current"], values, case["strength"], case["auto"]), case["sliders"])

    def test_bright_is_the_block_c_of_auto(self):
        import filtermap
        model = dict(filtermap.model("bright"))
        self.assertEqual(model.pop("method"), "c")
        self.assertEqual(model, automap.load()["c"])

    def test_the_filter_takes_the_place_of_auto(self):
        import filtermap
        auto, values = {"exposure": 18, "shadows": -30}, {"exposure": 40}
        self.assertEqual(filtermap.effective({"exposure": 5}, values, 100, auto), {"exposure": 45})
        self.assertEqual(filtermap.effective({"exposure": 5}, values, 50, auto), {"exposure": 34, "shadows": -15})
        self.assertEqual(filtermap.effective({"exposure": 5}, values, 0, auto), {"exposure": 23, "shadows": -30})

    def test_the_sum_scales_with_the_strength_and_holds_the_ranges(self):
        import filtermap
        current = {"exposure": 90, "sharpness": 30}
        self.assertEqual(filtermap.effective(current, {"exposure": 40, "black_point": -5}, 50),
                         {"exposure": 100, "sharpness": 30, "black_point": -2})
        self.assertEqual(filtermap.effective(current, {"exposure": 40}, 0), current)
        self.assertEqual(current, {"exposure": 90, "sharpness": 30})
        self.assertIsNone(filtermap.model("sunny"))


if __name__ == "__main__":
    unittest.main()
