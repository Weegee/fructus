# SPDX-License-Identifier: GPL-3.0-or-later
"""Slider values to shader numbers: the Python twin of SliderMapping.kt and its check file."""

from __future__ import annotations

import json
import unittest

import numpy as np

import referenz
import slidermap


class MappingTest(unittest.TestCase):
    def test_untouched_sliders_set_nothing(self):
        u = slidermap.uniforms({})
        self.assertEqual(u["u_stages"], 0)
        self.assertEqual((u["u_blackPoint"], u["u_ev"]), (0.0, 0.0))
        self.assertEqual((u["u_saturation"], u["u_contrast"], u["u_brightness"]), (1.0, 0.0, 0.0))

    def test_the_scales_of_the_closed_formulas(self):
        u = slidermap.uniforms({"exposure": 50, "black_point": -100, "contrast": 100, "saturation": -50})
        self.assertAlmostEqual(u["u_ev"], 1.0)  # gain 2^(v/50)
        self.assertAlmostEqual(u["u_blackPoint"], -0.05)  # b = v/2000
        self.assertAlmostEqual(u["u_contrast"], 1.7)
        self.assertAlmostEqual(u["u_saturation"], 0.5)  # 1 + v/100

    def test_values_between_measured_ones_interpolate(self):
        s50 = slidermap.uniforms({"brightness": 50})["u_brightness"]
        s100 = slidermap.uniforms({"brightness": 100})["u_brightness"]
        self.assertAlmostEqual(slidermap.uniforms({"brightness": 75})["u_brightness"], (s50 + s100) / 2)
        self.assertAlmostEqual(slidermap.uniforms({"brightness": 25})["u_brightness"], s50 / 2)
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
            slidermap.uniforms({"sharpness": 10})
        with self.assertRaises(ValueError):
            slidermap.uniforms({}, "rec2020")

    def test_the_stage_bits_are_those_of_the_shader(self):
        shader = (slidermap.SLIDERS_PATH.parent / "tone.frag").read_text(encoding="utf-8")
        names = {"highlights": "HIGHLIGHTS", "shadows": "SHADOWS", "brightnessUp": "BRIGHTNESS_UP",
                 "brightnessDown": "BRIGHTNESS_DOWN", "contrast": "CONTRAST", "warmthTint": "WARMTH_TINT",
                 "saturation": "SATURATION", "vibrance": "VIBRANCE"}
        for key, bit in slidermap.load()["stages"].items():
            self.assertIn(f"const int {names[key]} = {bit};", shader)

    def test_the_knot_counts_are_those_of_the_shader(self):
        shader = (slidermap.SLIDERS_PATH.parent / "tone.frag").read_text(encoding="utf-8")
        knots = slidermap.load()["knots"]
        self.assertIn(f"u_curve[{knots['curve']}]", shader)
        self.assertIn(f"u_chroma[{knots['chroma']}]", shader)


class CheckFileTest(unittest.TestCase):
    def test_the_check_file_matches_the_mapping(self):
        """SliderMappingTest.kt reads the same file, so both mappings agree within float rounding."""
        stored = json.loads((referenz.REF_DIR / "mapping-check.json").read_text(encoding="utf-8"))
        self.assertEqual(stored, json.loads(json.dumps(slidermap.check_file())),
                         "run `LIBGL_ALWAYS_SOFTWARE=1 python3 bench/referenz.py generate`")


if __name__ == "__main__":
    unittest.main()
