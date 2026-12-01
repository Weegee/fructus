# SPDX-License-Identifier: GPL-3.0-or-later
"""Slider values to shader numbers: the Python twin of SliderMapping.kt and its check file."""

from __future__ import annotations

import json
import math
import unittest

import numpy as np

import reference
import slidermap


class MappingTest(unittest.TestCase):
    def test_untouched_sliders_set_nothing(self):
        u = slidermap.uniforms({})
        self.assertEqual(u["u_stages"], 0)
        self.assertEqual((u["u_blackPoint"], u["u_ev"]), (0.0, 0.0))
        self.assertEqual((u["u_saturation"], u["u_contrast"], u["u_brightness"]), (1.0, 0.0, 0.0))

    def test_the_scales_of_the_closed_formulas(self):
        u = slidermap.uniforms({"exposure": 50, "black_point": -100, "contrast": 100, "saturation": -50, "brightness": -50,
                                "vibrance": 50})
        self.assertAlmostEqual(u["u_ev"], 1.0)  # gain 2^(v/50)
        self.assertAlmostEqual(u["u_blackPoint"], -0.05)  # b = v/2000
        self.assertAlmostEqual(u["u_contrast"], 3.4)
        self.assertAlmostEqual(u["u_saturation"], 0.5)  # 1 + v/100
        self.assertAlmostEqual(u["u_brightness"], -0.5)
        self.assertAlmostEqual(u["u_vibrance"][0], 0.5)
        self.assertAlmostEqual(slidermap.uniforms({"saturation": 50})["u_saturation"], 2.5)  # 1 + 3 v/100
        self.assertEqual(slidermap.uniforms({"exposure": 1})["u_stages"], slidermap.load()["stages"]["clip"])

    def test_warmth_and_tint_shift_the_chroma_plane(self):
        warm = slidermap.uniforms({"warmth": 100})["u_wbGain"]
        tint = slidermap.uniforms({"tint": 100})["u_wbGain"]
        both = slidermap.uniforms({"warmth": 100, "tint": 100})["u_wbGain"]
        np.testing.assert_allclose(warm[:2], [0.25 * 0.9615 * 0.5, -0.25 * 0.1923 * 0.5])
        np.testing.assert_allclose(tint[:2], [0.25 * 0.0385, 0.25 * 0.1923])
        np.testing.assert_allclose(both, warm + tint)

    def test_values_between_measured_ones_interpolate(self):
        h50 = slidermap.uniforms({"highlights": 50})["u_curve"][:, 0]
        h100 = slidermap.uniforms({"highlights": 100})["u_curve"][:, 0]
        np.testing.assert_allclose(slidermap.uniforms({"highlights": 75})["u_curve"][:, 0], (h50 + h100) / 2)

    def test_curves_start_at_the_identity_and_end_below_white_for_highlights(self):
        u = slidermap.uniforms({"highlights": 100})
        self.assertEqual(u["u_curve"][0, 0], 0.0)
        self.assertLess(u["u_curve"][-1, 0], 0.93)  # +100 pulls white down to code 231 or so
        self.assertEqual(float(u["u_chroma"][0, 0]) > 0.5, True)

    def test_shadows_plus_is_local_and_sets_nothing(self):
        self.assertEqual(slidermap.uniforms({"shadows": 100})["u_stages"], 0)
        self.assertNotEqual(slidermap.uniforms({"shadows": -100})["u_stages"], 0)

    def test_p3_sources_clip_in_their_own_primaries(self):
        np.testing.assert_array_equal(slidermap.uniforms({}, "p3")["u_clipTo"], np.eye(3))
        self.assertFalse(np.array_equal(slidermap.uniforms({}, "srgb")["u_clipTo"], np.eye(3)))
        np.testing.assert_allclose(slidermap.uniforms({}, "srgb")["u_clipFrom"] @ slidermap.uniforms({}, "srgb")["u_clipTo"],
                                   np.eye(3), atol=1e-6)

    def test_unknown_names_are_refused(self):
        with self.assertRaises(KeyError):
            slidermap.uniforms({"clarity": 10})
        with self.assertRaises(ValueError):
            slidermap.uniforms({}, "rec2020")

    def test_the_stage_bits_are_those_of_the_shader(self):
        shader = (slidermap.SLIDERS_PATH.parent / "tone.frag").read_text(encoding="utf-8")
        names = {"highlights": "HIGHLIGHTS", "shadows": "SHADOWS", "brightnessUp": "BRIGHTNESS_UP",
                 "brightnessDown": "BRIGHTNESS_DOWN", "contrast": "CONTRAST", "warmthTint": "WARMTH_TINT",
                 "saturation": "SATURATION", "vibrance": "VIBRANCE", "clip": "CLIP"}
        for key, bit in slidermap.load()["stages"].items():
            self.assertIn(f"const int {names[key]} = {bit};", shader)

    def test_the_knot_counts_are_those_of_the_shader(self):
        shader = (slidermap.SLIDERS_PATH.parent / "tone.frag").read_text(encoding="utf-8")
        knots = slidermap.load()["knots"]
        self.assertIn(f"u_curve[{knots['curve']}]", shader)
        self.assertIn(f"u_chroma[{knots['chroma']}]", shader)


class SpatialMappingTest(unittest.TestCase):
    def test_sliders_at_zero_run_no_pass(self):
        u = slidermap.spatial({}, (4032, 3024))
        self.assertEqual((u["sharpness"], u["vignette"], u["margin"]), (False, False, 0))
        u = slidermap.spatial({"sharpness": 0, "vignette": 0}, (2048, 1536))
        self.assertEqual((u["sharpness"], u["vignette"]), (False, False))

    def test_sharpness_hits_the_measured_points_and_falls_linearly_to_zero(self):
        for v, amount in ((25, 0.81), (50, 1.79), (75, 2.05), (100, 2.21)):
            self.assertAlmostEqual(slidermap.spatial({"sharpness": v}, (4032, 3024))["u_amount"], amount)
        self.assertAlmostEqual(slidermap.spatial({"sharpness": 10}, (4032, 3024))["u_amount"], 0.81 * 10 / 25)
        self.assertAlmostEqual(slidermap.spatial({"sharpness": 100}, (4032, 3024))["u_limit"], 21 / 255)

    def test_the_radius_follows_the_long_edge_of_the_output(self):
        def sigma(size):
            return slidermap.spatial({"sharpness": 50}, size)["u_sigma"]
        self.assertAlmostEqual(sigma((4032, 3024)), 1.72)
        self.assertAlmostEqual(sigma((3024, 4032)), 1.72)
        self.assertAlmostEqual(sigma((2048, 1536)), 1.72 * 2048 / 4032)
        self.assertAlmostEqual(sigma((8160, 6120)), 1.72 * 8160 / 4032)

    def test_the_margin_holds_the_taps_of_the_blur(self):
        for edge in (512, 2048, 4032, 8160):
            u = slidermap.spatial({"sharpness": 100}, (edge, edge * 3 // 4))
            self.assertGreaterEqual(u["margin"], math.ceil(3 * u["u_sigma"]))

    def test_vignette_hits_the_measured_points(self):
        for v, mode, s, r0, r1 in ((50, 0, 0.83, 0.47, 1.06), (100, 0, 0.955, 0.46, 1.00),
                                   (-50, 1, 2.2, 0.63, 1.16), (-100, 1, 2.5, 0.62, 1.12)):
            u = slidermap.spatial({"vignette": v}, (4000, 3000))
            self.assertEqual((u["u_mode"], u["u_strength"], u["u_r0"], u["u_r1"]), (mode, s, r0, r1))
            self.assertTrue(u["vignette"])

    def test_vignette_strength_falls_to_zero_and_the_ramp_stays(self):
        u = slidermap.spatial({"vignette": 25}, (4000, 3000))
        self.assertAlmostEqual(u["u_strength"], 0.83 / 2)
        self.assertEqual((u["u_r0"], u["u_r1"]), (0.47, 1.06))
        u = slidermap.spatial({"vignette": -75}, (4000, 3000))
        self.assertAlmostEqual(u["u_strength"], (2.2 + 2.5) / 2)
        self.assertAlmostEqual(u["u_r0"], (0.63 + 0.62) / 2)


class CheckFileTest(unittest.TestCase):
    def test_the_check_file_matches_the_mapping(self):
        """SliderMappingTest.kt reads the same file, so both mappings agree within float rounding."""
        stored = json.loads((reference.REF_DIR / "mapping-check.json").read_text(encoding="utf-8"))
        self.assertEqual(stored, json.loads(json.dumps(slidermap.check_file())),
                         "run `LIBGL_ALWAYS_SOFTWARE=1 python3 bench/reference.py generate`")


if __name__ == "__main__":
    unittest.main()
