# SPDX-License-Identifier: GPL-3.0-or-later
"""The point sliders in the shader chain on Mesa: banding (T-ART-1), neutral edits and the closed forms."""

from __future__ import annotations

import unittest

import numpy as np

import fructus_render as fr
import slidermap

RENDERER = None
RAMP_WIDTH = 2048  # 8 px per code; the output keeps the dither of the app


def renderer() -> fr.Renderer:
    global RENDERER
    if RENDERER is None:
        RENDERER = fr.Renderer()
    return RENDERER


def ramp() -> np.ndarray:
    """A smooth 8-bit grey ramp, 0 to 255 over RAMP_WIDTH pixels."""
    img = np.full((4, RAMP_WIDTH, 4), 255, np.uint8)
    img[..., :3] = (np.arange(RAMP_WIDTH) * 256 // RAMP_WIDTH).astype(np.uint8)[None, :, None]
    return img


def render(source: np.ndarray, **params):
    return renderer().render(source, fr.Params(**params))


# Where even the reference phone cannot reach 224 codes with a step of 4: these sliders move the
# whole ramp into a smaller range or stretch it, so the floors are what it reaches (distinct codes,
# largest gap between neighbouring codes; measured on its ramp, measurements-results.md).
IPHONE_FLOOR = {("exposure", -100): (138, 1), ("exposure", 100): (211, 7), ("black_point", -100): (194, 1),
                ("contrast", -100): (213, 8)}


class BandingTest(unittest.TestCase):
    def test_point_sliders_at_the_ends_keep_the_ramp_smooth(self):  # T-ART-1
        source = ramp()
        for key in slidermap.KEYS:
            for value in (-100, 100):
                with self.subTest(slider=key, value=value):
                    _, out = render(source, sliders={key: value})
                    codes = np.unique(out[1, :, 1].astype(int))
                    gap = int(np.diff(codes).max())
                    floor, widest = IPHONE_FLOOR.get((key, value), (224, 4))
                    self.assertGreaterEqual(len(codes), floor, f"{len(codes)} distinct codes")
                    self.assertLessEqual(gap, widest, f"largest step {gap}")

    def test_the_exposure_floors_are_the_range_the_ramp_can_reach(self):
        _, out = render(ramp(), sliders={"exposure": -100})
        self.assertEqual(len(np.unique(out[1, :, 1])), 138)  # the codes of 0 to 255 / 4 cannot be more


def srgb_codes(linear: np.ndarray) -> np.ndarray:
    c = np.clip(linear, 0.0, 1.0)
    return 255 * np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)


class VignetteBandingTest(unittest.TestCase):
    """T-ART-1 for the vignette: on a flat grey the strongest gains must not leave visible bands."""

    SIZE = (1536, 2048)  # height, width

    def flat(self, code: int) -> np.ndarray:
        img = np.full((*self.SIZE, 4), 255, np.uint8)
        img[..., :3] = code
        return img

    def test_the_dither_removes_the_contours_of_the_ramp(self):
        h, w = self.SIZE
        for code in (40, 118, 200):
            for value in (-100, 100):
                source = self.flat(code)
                with self.subTest(grey=code, vignette=value):
                    linear, out = render(source, sliders={"vignette": value}, dither=1.0)
                    _, bare = render(source, sliders={"vignette": value}, dither=0.0)
                    ideal = srgb_codes(linear[..., 1].astype(np.float64))

                    def averaged(img: np.ndarray) -> float:
                        err = img[..., 1].astype(np.float64) - ideal
                        return float(np.sqrt(np.mean(err.reshape(h // 8, 8, w // 8, 8).mean(axis=(1, 3)) ** 2)))
                    self.assertLess(averaged(out), 0.06)  # the quantisation pattern is gone
                    self.assertLessEqual(averaged(out), averaged(bare) + 0.005)
                    self.assertLessEqual(int(np.abs(np.diff(out[h // 2, :, 1].astype(int))).max()), 2)

    def test_the_gain_is_smooth_between_neighbours(self):
        linear, _ = render(self.flat(118), sliders={"vignette": 100})
        steps = np.abs(np.diff(linear[..., 1].astype(np.float64), axis=1))
        self.assertLess(float(steps.max()), 0.004)


class ChainTest(unittest.TestCase):
    def test_an_edit_without_effect_equals_no_edit(self):
        source = ramp()
        plain, _ = render(source)
        local, _ = render(source, sliders={"shadows": 0, "brilliance": 0, "definition": 0, "noise": 0})  # local sliders at 0
        np.testing.assert_array_equal(plain, local)

    def test_exposure_is_a_gain_with_a_hard_clip(self):
        source = np.full((2, 2, 4), 255, np.uint8)
        source[0, 0, :3] = 120
        lin, _ = render(source, sliders={"exposure": 50})
        grey = ((120 / 255 + 0.055) / 1.055) ** 2.4
        self.assertAlmostEqual(float(lin[0, 0, 0]), min(2 * grey, 1.0), places=3)
        self.assertAlmostEqual(float(lin[1, 1, 0]), 1.0, places=3)  # white stays at the range

    def test_black_point_follows_c_minus_b_over_one_minus_b(self):
        source = np.full((2, 2, 4), 255, np.uint8)
        source[0, 0, :3] = 120
        lin, _ = render(source, sliders={"black_point": 100})  # b = 0.05
        grey = ((120 / 255 + 0.055) / 1.055) ** 2.4
        self.assertAlmostEqual(float(lin[0, 0, 1]), (grey - 0.05) / 0.95, places=3)

    def test_saturation_minus_100_gives_the_plain_mean(self):
        source = np.full((2, 2, 4), 255, np.uint8)
        source[0, 0, :3] = (200, 60, 20)
        lin, _ = render(source, sliders={"saturation": -100})
        decoded = ((np.array([200, 60, 20]) / 255 + 0.055) / 1.055) ** 2.4
        np.testing.assert_allclose(lin[0, 0, :3], np.full(3, decoded.mean()), atol=2e-3)

    def test_warmth_and_tint_move_greys_by_at_most_four_code_steps(self):
        """The phone moves greys too, by up to 3.5 codes at +100 (the primaries of the model are not neutral)."""
        source = ramp()
        plain, _ = render(source)

        def codes(lin: np.ndarray) -> np.ndarray:
            c = np.clip(lin[..., :3], 0.0, 1.0)
            return 255.0 * np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)

        for key in ("warmth", "tint"):
            lin, _ = render(source, sliders={key: 100})
            self.assertLessEqual(float(np.abs(codes(lin) - codes(plain)).max()), 4.0, key)


if __name__ == "__main__":
    unittest.main()
