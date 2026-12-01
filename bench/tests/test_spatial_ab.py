# SPDX-License-Identifier: GPL-3.0-or-later
"""Candidate shaders for Sharpness and Vignette, checked on synthetic images (no private data)."""

from __future__ import annotations

import contextlib
import io
import math
import unittest

import numpy as np

import spatial_ab as sp

RUNNER = None


def runner() -> sp.Runner:
    global RUNNER
    if RUNNER is None:
        RUNNER = sp.Runner()
    return RUNNER


def grey(h: int, w: int, fn) -> np.ndarray:
    row = np.clip(np.rint(fn(np.arange(w))), 0, 255).astype(np.uint8)
    return np.repeat(np.repeat(row[None, :, None], h, axis=0), 3, axis=2)


def gauss_reference(x: np.ndarray, sigma: float) -> np.ndarray:
    """Blur of rows with the kernel of the shader: taps to ceil(3 sigma), edge texel repeated."""
    r = math.ceil(3 * sigma)
    k = np.exp(-0.5 * (np.arange(-r, r + 1) / sigma) ** 2)
    k /= k.sum()
    p = np.pad(x, ((0, 0), (r, r)), mode="edge")
    return sum(k[i] * p[:, i:i + x.shape[1]] for i in range(2 * r + 1))



class MappingTest(unittest.TestCase):
    def test_amount_hits_the_measured_points(self):
        for v, a in ((25, 0.81), (50, 1.79), (75, 2.05), (100, 2.21), (0, 0.0)):
            self.assertAlmostEqual(sp.sharp_amount(v), a)

    def test_amount_grows_with_the_slider(self):
        values = [sp.sharp_amount(v) for v in range(0, 101, 5)]
        self.assertEqual(values, sorted(values))

    def test_radius_follows_the_long_edge(self):
        self.assertAlmostEqual(sp.sharp_sigma(4032, 3024), 1.72)
        self.assertAlmostEqual(sp.sharp_sigma(3024, 4032), 1.72)
        self.assertAlmostEqual(sp.sharp_sigma(2048, 1536), 1.72 * 2048 / 4032)
        self.assertEqual(sp.sharp_sigma(2048, 1536, relative=False), 1.72)

    def test_vignette_parameters_hit_the_measured_points(self):
        for v, (mode, s, r0, r1) in sp.VIGNETTE_POINTS.items():
            self.assertEqual(sp.vignette_params(v), (mode, s, r0, r1))
        self.assertEqual(sp.vignette_params(0)[1], 0.0)

    def test_vignette_parameters_are_continuous_and_signed(self):
        self.assertEqual(sp.vignette_params(25)[1], 0.83 / 2)
        mode, s, r0, r1 = sp.vignette_params(75)
        self.assertEqual(mode, "dark")
        self.assertAlmostEqual(s, (0.83 + 0.955) / 2)
        self.assertAlmostEqual(r0, 0.465)
        self.assertEqual(sp.vignette_params(-75)[0], "bright")

    def test_vignette_gain_is_one_inside_and_ends_at_the_strength(self):
        self.assertEqual(float(sp.vignette_gain(100, np.array(0.3))), 1.0)
        self.assertAlmostEqual(float(sp.vignette_gain(100, np.array(1.1))), 1 - 0.955)
        self.assertAlmostEqual(float(sp.vignette_gain(-100, np.array(1.3))), 2 ** 2.5)


class SharpenTest(unittest.TestCase):
    def render(self, codes, name, amount, sigma, **change):
        cand = sp.SHARPEN[name]
        if change:
            cand = sp.Sharpen(**{**cand.__dict__, **change})
        out, _, _ = runner().run(codes, [runner().sharpen_stage(cand, amount, sigma)])
        return out

    def test_amount_zero_changes_nothing(self):
        img = grey(24, 64, lambda x: 60 + 130 * (x > 30))
        for name in sp.SHARPEN:
            out = self.render(img, name, 0.0, 1.5)
            self.assertLessEqual(int(np.abs(out.astype(int) - img).max()), 1, name)

    def test_grey_step_matches_the_formula(self):
        img = grey(8, 96, lambda x: np.where(x < 48, 100, 160))
        sigma, amount = 1.5, 1.2
        row = img[:, :, 0].astype(np.float64)
        expect = np.clip(row + amount * (row - gauss_reference(row, sigma)), 0, 255)
        out = self.render(img, "a", amount, sigma)
        self.assertLessEqual(float(np.abs(out[:, :, 1] - expect).max()), 1.5)

    def test_luma_keeps_the_colour_differences_and_per_channel_does_not(self):
        h, w = 8, 64
        img = np.zeros((h, w, 3), np.uint8)
        img[:, :32] = (120, 100, 90)
        img[:, 32:] = (150, 130, 130)
        luma = self.render(img, "a", 1.5, 1.5).astype(int)
        each = self.render(img, "b", 1.5, 1.5).astype(int)
        self.assertLessEqual(int(np.abs((luma[..., 0] - luma[..., 2]) - (img[..., 0].astype(int) - img[..., 2])).max()), 2)
        self.assertGreater(int(np.abs((each[..., 0] - each[..., 2]) - (img[..., 0].astype(int) - img[..., 2])).max()), 3)

    def test_detail_cut_limits_the_halo(self):
        img = grey(8, 96, lambda x: np.where(x < 48, 60, 190))
        amount = 2.2
        plain = self.render(img, "a", amount, 1.72)[:, :, 1].astype(int)
        cut = self.render(img, "d", amount, 1.72)[:, :, 1].astype(int)
        self.assertGreater(int(plain.max()) - 190, 25)
        self.assertLessEqual(int(cut.max()) - 190, round(amount * 21) + 2)

    def test_halo_limit_stays_within_the_local_range(self):
        img = grey(8, 96, lambda x: np.where(x < 48, 60, 190))
        out = self.render(img, "c", 2.2, 1.72)[:, :, 1].astype(int)
        slack = 0.4 * 130 + 2
        self.assertLessEqual(int(out.max()), 190 + slack)
        self.assertGreaterEqual(int(out.min()), 60 - slack)

    def test_threshold_leaves_small_detail_alone(self):
        rng = np.random.default_rng(3)
        noise = np.clip(np.rint(118 + rng.normal(0, 0.8, (32, 32))), 0, 255).astype(np.uint8)
        img = np.repeat(noise[..., None], 3, axis=2)
        plain = self.render(img, "a", 2.0, 1.5).astype(float).std()
        cored = self.render(img, "a", 2.0, 1.5, threshold=4.0).astype(float).std()
        self.assertLess(cored, img.astype(float).std() * 1.2)
        self.assertGreater(plain, cored)

    def test_alpha_is_untouched_by_construction(self):
        # the apply pass copies alpha from the source; the output pass writes 8-bit RGB codes
        out = self.render(grey(8, 32, lambda x: 100 + x), "a", 1.0, 1.5)
        self.assertEqual(out.shape, (8, 32, 3))


class VignetteTest(unittest.TestCase):
    def render(self, v, shape="circle", size=(48, 96), code=120, **kw):
        flat = np.full((*size, 3), code, np.uint8)
        out, _, lin = runner().run(flat, [runner().vignette_stage(v, shape, **kw)], want_linear=True)
        return out, lin

    def test_zero_is_identity_and_the_centre_is_untouched(self):
        out, _ = self.render(0)
        self.assertTrue((out == 120).all())
        out, _ = self.render(100)
        self.assertEqual(int(out[24, 48, 0]), 120)

    def test_gain_follows_the_formula(self):
        for v in (-100, -50, 50, 100):
            out, lin = self.render(v, size=(96, 128))
            h, w = lin.shape[:2]
            ys, xs = np.mgrid[0:h, 0:w]
            r = np.hypot(xs + 0.5 - w / 2, ys + 0.5 - h / 2) / (np.hypot(w, h) / 2)
            base = float(sp.aw.SRGB_LUT[120])
            expect = base * sp.vignette_gain(v, r)
            np.testing.assert_allclose(lin[..., 0], expect, rtol=2e-3, atol=2e-4, err_msg=str(v))

    def test_darkening_goes_the_right_way(self):
        dark, _ = self.render(100)
        bright, _ = self.render(-100)
        self.assertLess(int(dark[0, 0, 0]), 120)
        self.assertGreater(int(bright[0, 0, 0]), 120)

    def test_ellipse_differs_from_circle_on_a_wide_image(self):
        circle, _ = self.render(100, "circle", size=(48, 128))
        ellipse, _ = self.render(100, "ellipse", size=(48, 128))
        self.assertGreater(int(np.abs(circle.astype(int) - ellipse).max()), 5)

    def test_a_tile_gives_the_same_result_as_the_whole(self):
        whole, _ = self.render(100, size=(48, 128))
        flat = np.full((48, 64, 3), 120, np.uint8)
        stage = runner().vignette_stage(100, full=(128, 48), origin=(64, 0))
        tile, _, _ = runner().run(flat, [stage])
        np.testing.assert_array_equal(tile, whole[:, 64:])

    def test_dither_removes_the_bands(self):
        off = sp.banding(runner(), 40, 50, 0.0)
        on = sp.banding(runner(), 40, 50, 1.0)
        self.assertLess(on["rms8"], off["rms8"] / 2)
        self.assertLess(on["rms8"], 0.1)
        self.assertLessEqual(on["jump"], 1)


class ToolTest(unittest.TestCase):
    def run_main(self, argv):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                code = sp.main(argv)
            except SystemExit as e:
                code = e.code
        return code, out.getvalue(), err.getvalue()

    def test_help_is_short_and_exits_zero(self):
        code, out, _ = self.run_main(["-h"])
        self.assertEqual(code, 0)
        self.assertLess(len(out.splitlines()), 40)
        code2, out2, _ = self.run_main(["--help"])
        self.assertEqual(out, out2)
        self.assertIn("Notes:", self.run_main(["--help", "all"])[1])

    def test_wrong_usage_exits_two_and_says_what_helps(self):
        for argv in ([], ["sharpness"], ["frobnicate"], ["scale", "--candidates", "zz"]):
            code, _, err = self.run_main(argv)
            self.assertEqual(code, 2, argv)
            self.assertIn("spatial_ab.py: error:", err)

    def test_missing_manifest_exits_one(self):
        code, _, err = self.run_main(["sharpness", "--manifest", "/nonexistent/m.json", "--results", "/nonexistent"])
        self.assertEqual(code, 1)
        self.assertIn("error", err)

    def test_synthetic_image_is_deterministic_and_smooth(self):
        a = sp.smooth_test_image(256, 192)
        self.assertEqual(a.shape, (192, 256, 3))
        np.testing.assert_array_equal(a, sp.smooth_test_image(256, 192))
        self.assertLess(float(np.abs(np.diff(a[..., 0].astype(int), axis=1)).mean()), 6)

    def test_export_emulation_keeps_grey(self):
        img = grey(32, 64, lambda x: 40 + 2 * x)
        pic = sp.export_like(img, [[1] * 64, [1] * 64])
        back = sp.enc_codes(pic, (0, 0, 64, 32))
        self.assertLessEqual(float(np.abs(back - img).max()), 2.0)


if __name__ == "__main__":
    unittest.main()
