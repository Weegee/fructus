# SPDX-License-Identifier: GPL-3.0-or-later
"""A/B benchmark of the local sliders: metrics, calibration, labels and the candidate shaders on synthetic images.

No private data is needed. The shader tests run the candidates with Mesa like test_render.py does.
"""

from __future__ import annotations

import unittest

import numpy as np
from PIL import Image

from local import metrics as mt
from local import pipelines as pl
from local import runner, sheet

GPU = None


def gpu():
    global GPU
    if GPU is None:
        from local.gpu import Gpu
        GPU = Gpu()
    return GPU


def tearDownModule():
    """Leave no current context behind, so that the render tests make their own."""
    if GPU is not None:
        from OpenGL import EGL
        EGL.eglMakeCurrent(GPU.display, EGL.EGL_NO_SURFACE, EGL.EGL_NO_SURFACE, EGL.EGL_NO_CONTEXT)


def scene(width: int, height: int, noise: float = 0.0, seed: int = 1) -> np.ndarray:
    """A dark-to-bright gradient with a bright disc and a dark bar: smooth areas and edges, sRGB codes."""
    y, x = np.mgrid[0:height, 0:width].astype(np.float32)
    code = 30 + 140 * x / width
    code = np.where((x - 0.7 * width) ** 2 + (y - 0.4 * height) ** 2 < (0.15 * width) ** 2, 235, code)
    code = np.where((x > 0.1 * width) & (x < 0.2 * width) & (y > 0.5 * height), 12, code)
    if noise:
        code = code + np.random.default_rng(seed).normal(0, noise, code.shape)
    return np.repeat(np.clip(np.rint(code), 0, 255).astype(np.uint8)[..., None], 3, axis=2)


def rgba(rgb: np.ndarray) -> np.ndarray:
    return runner.rgba(rgb)


def luma_mean(rgba_img: np.ndarray) -> float:
    return float(mt.luma(rgba_img[..., :3]).mean())


class PureTest(unittest.TestCase):
    def test_analysis_size_is_the_same_for_preview_and_export(self):
        self.assertEqual(pl.analysis_size(4032, 3024), (512, 384))
        self.assertEqual(pl.analysis_size(2048, 1536), (512, 384))

    def test_model_tables_scale_from_the_identity(self):
        a, k = pl.model_tables("SHA", +1, 0.0)
        self.assertTrue(np.all(a == 0) and np.all(k == 1))
        a, k = pl.model_tables("SHA", +1, 1.0)
        self.assertAlmostEqual(float(a[2]), 53.7 / 255, places=5)
        self.assertAlmostEqual(float(k[0]), 1.94, places=5)

    def test_shuffled_labels_are_a_permutation_and_repeatable(self):
        names = ["te", "llf", "mod", "phone"]
        first = sheet.shuffled_labels(names, 7)
        self.assertEqual(sorted(first), ["A", "B", "C", "D"])
        self.assertEqual(sorted(first.values()), sorted(names))
        self.assertEqual(first, sheet.shuffled_labels(names, 7))
        self.assertNotEqual({sheet.shuffled_labels(names, s)["A"] for s in range(20)}, {first["A"]})

    def test_phone_path_applies_the_tables_of_the_export(self):
        import io

        from measurements import analysis as aw
        rng = np.random.default_rng(3)
        img = np.clip(scene(96, 64) + rng.normal(0, 6, (64, 96, 3)), 0, 255).astype(np.uint8)
        # A stand-in for an export: coarse tables, 4:2:0, a P3 profile
        from PIL import ImageCms
        icc = ImageCms.ImageCmsProfile(ImageCms.createProfile("sRGB")).tobytes()
        tables = {0: [12] * 64, 1: [20] * 64}
        buf = io.BytesIO()
        Image.fromarray(img).save(buf, "JPEG", qtables=tables, subsampling=2, icc_profile=icc)
        buf.seek(0)
        with Image.open(buf) as export:
            qtables = export.quantization
            self.assertEqual(qtables[0], tables[0])
        out = sheet.phone_path(img, qtables, icc)
        self.assertEqual(out.shape, img.shape)
        self.assertEqual(out.dtype, np.uint8)
        self.assertFalse(np.array_equal(out, img))
        self.assertLess(float(np.abs(out.astype(int) - img).mean()), 12.0)
        # The path is the phone's: P3 profile, tables and 4:2:0 are in the intermediate file
        lin = aw.SRGB_LUT[img] @ np.linalg.inv(aw.P3_TO_SRGB).T
        buf = io.BytesIO()
        Image.fromarray(mt.encode_srgb(lin)).save(buf, "JPEG", qtables=qtables, subsampling=2)
        buf.seek(0)
        with Image.open(buf) as im:
            self.assertEqual(im.layer[0][1:3], (2, 2))
            self.assertEqual(im.quantization[1], tables[1])

    def test_phone_path_keeps_a_flat_image(self):
        flat = np.full((32, 32, 3), 128, np.uint8)
        out = sheet.phone_path(flat, {0: [2] * 64, 1: [2] * 64}, None)
        self.assertLessEqual(int(np.abs(out.astype(int) - 128).max()), 1)

    def test_header_names_the_setting_in_full(self):
        first, second = sheet.header_lines("SHA", 100, 3)
        self.assertEqual(first, "Schatten +100 (Shadows, Regler ganz nach rechts) · "
                                "Fotos-App: Bearbeiten › Anpassen › Schatten")
        self.assertIn("A bis D: drei Kandidaten und das iPhone", second)
        self.assertIn("Regler ganz nach links", sheet.header_lines("BRL", -100, 3)[0])
        self.assertIn("Brillanz −100", sheet.header_lines("BRL", -100, 3)[0])
        self.assertIn("Störungen reduzieren +100", sheet.header_lines("NRD", 100, 2)[0])

    def test_confirmation_header_names_the_setting_and_three_results(self):
        first, second = sheet.confirm_header("BRL", -100)
        self.assertIn("Brillanz −100 (Brilliance, Regler ganz nach links)", first)
        self.assertIn("A bis C: drei Ergebnisse", second)

    def test_colour_lost_counts_colours_that_turned_grey(self):
        src = np.zeros((300, 4, 3), np.uint8)
        src[:] = (200, 60, 40)
        out = src.copy()
        out[:, :2] = (150, 150, 150)
        self.assertAlmostEqual(mt.colour_lost(out, src), 0.5, places=2)

    def test_edge_halo_measures_height_and_width(self):
        pos = np.arange(-100, 100) + 0.5
        esf = np.where(pos < 0, 0.2, 0.8)
        esf = esf + np.where((pos > 0) & (pos < 12), 0.03, 0.0)  # 5 % of the step 0.6 over 12 px
        edge = {"pos0": float(pos[0]), "dpos": 1.0, "esf": esf.tolist(), "low": 0.2, "high": 0.8, "step": 0.6,
                "overshoot_pct": 5.0, "undershoot_pct": 0.0}
        halo = mt.edge_halo(edge)
        self.assertEqual(halo["over_pct"], 5.0)
        self.assertAlmostEqual(halo["width_px"], 11.5)

    def test_acceptance_limits_follow_the_slider(self):
        m = {"halo_slanted": {"over_pct": 4.0, "under_pct": 0.0, "width_px": 20.0},
             "banding": {"codes": 230, "max_step": 3}}
        self.assertTrue(mt.passes(m, "SHA", +1)["T-ART-2"])
        self.assertFalse(mt.passes(m, "BRL", +1)["T-ART-2"])
        m["banding"]["codes"] = 200
        self.assertFalse(mt.passes(m, "SHA", +1)["T-ART-1"])

    def test_distinct_codes_and_step_come_from_the_ramp(self):
        feat = {"ramp_full": {"green_codes": 240, "max_code_gap": 4}}
        self.assertEqual(mt.banding(feat), {"codes": 240, "max_step": 4})

    def test_calibration_finds_rising_and_falling_targets(self):
        s, got, ok = runner.calibrate(lambda s: s, lambda v: v * 2, 3.0, 4.0)
        self.assertTrue(ok)
        self.assertAlmostEqual(s, 1.5, places=2)
        s, got, ok = runner.calibrate(lambda s: s, lambda v: 1 / (1 + v), 0.25, 8.0)
        self.assertTrue(ok)
        self.assertAlmostEqual(s, 3.0, places=2)

    def test_calibration_reports_a_target_out_of_reach(self):
        s, got, ok = runner.calibrate(lambda s: s, lambda v: v, 10.0, 4.0)
        self.assertFalse(ok)
        self.assertEqual(s, 4.0)


class ShaderTest(unittest.TestCase):
    def render(self, img: np.ndarray, cand: str, slider: str, sign: int, s: float) -> np.ndarray:
        job = pl.Job(gpu(), rgba(img))
        try:
            return job.render(cand, slider, sign, s).rgba
        finally:
            job.close()

    def test_zero_strength_leaves_the_image_within_one_code(self):
        img = scene(192, 128, noise=3.0)
        for slider, cands in pl.CANDIDATES.items():
            for cand in cands:
                with self.subTest(slider=slider, candidate=cand):
                    out = self.render(img, cand, slider, 1, 0.0)
                    self.assertLessEqual(int(np.abs(out[..., :3].astype(int) - img).max()), 1)

    def test_shadow_candidates_lift_the_dark_bar_more_than_the_disc(self):
        img = scene(256, 192)
        bar, disc = (slice(110, 180), slice(30, 45)), (slice(70, 90), slice(168, 190))
        for cand in ("te", "llf", "mod"):
            with self.subTest(candidate=cand):
                out = self.render(img, cand, "SHA", 1, 0.8)[..., :3].astype(int)
                self.assertGreater(out[bar].mean() - img[bar].mean(), 3.0)
                self.assertLess(abs(out[disc].mean() - img[disc].mean()), 2.0)

    def test_definition_candidates_raise_the_local_contrast(self):
        img = scene(256, 192)
        for cand in ("det", "llf"):
            with self.subTest(candidate=cand):
                out = self.render(img, cand, "DEF", 1, 0.6)
                self.assertGreater(float(mt.luma(out[..., :3]).std()), float(mt.luma(img).std()) * 0.99)

    def test_noise_candidates_remove_noise_and_keep_the_bar(self):
        clean, img = scene(192, 128), scene(192, 128, noise=6.0)
        flat = (slice(5, 40), slice(40, 95))
        for cand, s in (("wav", 2.0), ("nlm", 1.0)):
            with self.subTest(candidate=cand):
                out = self.render(img, cand, "NRD", 1, s)[..., :3]
                left = float(mt.luma(out[flat].astype(int) - clean[flat]).std())
                self.assertLess(left, 0.5 * float(mt.luma(img[flat].astype(int) - clean[flat]).std()))
                self.assertLess(out[80:120, 22:34].astype(int).mean() + 20, out[80:120, 45:60].astype(int).mean())

    def test_the_guide_gives_a_preview_and_an_export_that_look_the_same(self):
        full = scene(1024, 768)
        small = np.asarray(Image.fromarray(full).resize((512, 384), Image.BOX))
        for cand in ("mod", "te", "det"):
            with self.subTest(candidate=cand):
                slider = "DEF" if cand == "det" else "SHA"
                a = self.render(full, cand, slider, 1, 0.8 if cand != "det" else 0.5)[..., :3]
                b = self.render(small, cand, slider, 1, 0.8 if cand != "det" else 0.5)[..., :3]
                a_small = np.asarray(Image.fromarray(np.ascontiguousarray(a)).resize((512, 384), Image.BOX))
                self.assertLess(float(np.abs(a_small.astype(float) - b.astype(float)).mean()), 1.5)


if __name__ == "__main__":
    unittest.main()
