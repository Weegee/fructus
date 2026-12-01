# SPDX-License-Identifier: GPL-3.0-or-later
"""Filter looks and the gym filter: parameter files, colour maths, the shader against its own maths, the fit,
the CSS recipes, the gym filter's skin rule and the command line. Synthetic data only; the shader tests
run with Mesa like test_render.py does.
"""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import numpy as np

import filter_ab
from filter import css, fit, model, sheet
from filter.gym import GymJob, GymParams

GPU = None


def gpu() -> model.FilterGpu:
    global GPU
    if GPU is None:
        GPU = model.FilterGpu()
    return GPU


def tearDownModule():
    """Leave no current context behind, so that the render tests make their own."""
    if GPU is not None:
        from OpenGL import EGL
        EGL.eglMakeCurrent(GPU.display, EGL.EGL_NO_SURFACE, EGL.EGL_NO_SURFACE, EGL.EGL_NO_CONTEXT)


def flat(code: tuple[int, int, int], size: int = 64) -> np.ndarray:
    return model.rgba8(np.full((size, size, 3), code, np.uint8))


class ColourMaths(unittest.TestCase):
    def test_oklab_round_trip(self):
        rgb = np.random.default_rng(1).uniform(0, 1, (50, 3))
        np.testing.assert_allclose(model.from_oklab(model.oklab(rgb)), rgb, atol=1e-6)

    def test_white_is_lightness_one(self):
        np.testing.assert_allclose(model.oklab(np.ones(3)), [1, 0, 0], atol=1e-4)

    def test_srgb_curve_round_trip(self):
        c = np.linspace(0, 1, 40)
        np.testing.assert_allclose(model.linear_to_srgb(model.srgb_to_linear(c)), c, atol=1e-9)

    def test_delta_e_of_equal_colours_is_zero(self):
        self.assertEqual(float(model.delta_e_ok(np.array([0.2, 0.3, 0.4]), np.array([0.2, 0.3, 0.4]))), 0.0)


class LookFiles(unittest.TestCase):
    def test_shipped_looks_load_with_the_right_shapes(self):
        looks = model.load_looks()
        self.assertGreaterEqual(len(looks), 12)
        self.assertEqual(len({lk.id for lk in looks}), len(looks))
        self.assertEqual([lk.number for lk in looks], sorted(lk.number for lk in looks))
        for lk in looks:
            self.assertTrue(lk.label and lk.origin, lk.id)
            self.assertEqual(lk.tone.shape, (model.TONE_NODES,))
            self.assertTrue(np.all(np.diff(lk.tone) > -0.02), f"{lk.id}: tone curve falls")
            self.assertIn("mean", lk.fit)

    def test_json_round_trip(self):
        look = model.Look(id="t", number=3, label="Probe", grain=0.01, vignette=0.3)
        look.sector_chroma = np.linspace(0.5, 1.5, model.SECTORS)
        back = model.Look.from_json(json.loads(json.dumps(look.to_json())))
        np.testing.assert_allclose(back.sector_chroma, look.sector_chroma, atol=1e-5)
        self.assertEqual((back.id, back.number, back.label, back.grain), ("t", 3, "Probe", 0.01))

    def test_wrong_shape_is_refused(self):
        with self.assertRaises(ValueError):
            model.Look.from_json({"id": "t", "tone": [0.0, 1.0]})


class CssRecipes(unittest.TestCase):
    def test_empty_recipe_is_identity(self):
        c = np.random.default_rng(2).uniform(0, 1, (30, 3))
        np.testing.assert_allclose(css.apply_recipe(c, {}), c)

    def test_filter_functions(self):
        white, grey = np.ones(3), np.full(3, 0.5)
        np.testing.assert_allclose(css.grayscale(np.array([1.0, 0, 0]), 1)[0], 0.2126, atol=1e-6)
        np.testing.assert_allclose(css.contrast(grey, 1.5), grey)          # mid grey is the pivot
        np.testing.assert_allclose(css.brightness(grey, 2), white)
        np.testing.assert_allclose(css.saturate(np.array([0.3, 0.6, 0.9]), 1), [0.3, 0.6, 0.9], atol=1e-9)
        np.testing.assert_allclose(css.hue_rotate(np.array([0.3, 0.6, 0.9]), 0), [0.3, 0.6, 0.9], atol=1e-9)

    def test_blend_modes(self):
        cb, cs = np.array([0.25]), np.array([0.5])
        self.assertAlmostEqual(float(css.BLEND["multiply"](cb, cs)[0]), 0.125)
        self.assertAlmostEqual(float(css.BLEND["screen"](cb, cs)[0]), 0.625)
        self.assertAlmostEqual(float(css.BLEND["soft-light"](cb, np.array([0.5]))[0]), 0.25)  # grey changes nothing
        self.assertEqual(float(css.BLEND["color-dodge"](np.array([0.0]), np.array([0.9]))[0]), 0.0)

    def test_layer_alpha(self):
        out = css.apply_recipe(np.array([[0.2, 0.2, 0.2]]), {"layers": [{"color": [255, 255, 255], "alpha": 0.5, "blend": "lighten"}]})
        np.testing.assert_allclose(out, 0.6)

    def test_every_recipe_look_has_a_recipe(self):
        recipes = css.load_recipes()
        self.assertTrue({"matte", "airy", "film-warm"} <= set(recipes))
        for r in recipes.values():
            self.assertEqual(css.css_target(r).shape, (33, 33, 33, 3))


class LookShader(unittest.TestCase):
    def test_identity_look_returns_the_input(self):
        ev = model.NodeEvaluator(gpu())
        out = ev(model.Look(id="identity"))
        np.testing.assert_allclose(out, model.node_linear(), atol=2e-4, rtol=1e-3)
        ev.close()

    def test_shader_follows_the_numpy_maths_for_a_tone_curve_and_chroma_gain(self):
        look = model.Look(id="t")
        look.tone = np.linspace(0, 1, model.TONE_NODES) ** 1.3
        look.chroma_by_lightness = np.array([1.2, 1.4, 1.0])
        ev = model.NodeEvaluator(gpu())
        out = ev(look)
        lin = model.node_linear()
        lab = model.oklab(lin)
        x = np.clip(lab[..., 0], 0, 1) * 32
        expect_l = np.interp(x, np.arange(33), look.tone)
        cg = np.interp(lab[..., 0], [0, 0.5, 1], look.chroma_by_lightness)
        expect = model.from_oklab(np.stack([expect_l, lab[..., 1] * cg, lab[..., 2] * cg], -1))
        self.assertLess(float(model.delta_e_ok(out, expect).max()), 0.05)
        ev.close()

    def test_strength_zero_is_the_original_and_fifty_is_the_middle(self):
        look = next(lk for lk in model.load_looks() if lk.id == "strong")
        ev = model.NodeEvaluator(gpu())
        base, full, half = model.node_linear(), ev(look, 100), ev(look, 50)
        np.testing.assert_allclose(ev(look, 0), base, atol=1e-6, rtol=5e-4)  # half-float rounding of the output
        np.testing.assert_allclose(half, (base + full) / 2, atol=2e-4, rtol=1e-3)
        ev.close()

    def test_black_and_white_look_has_no_chroma(self):
        look = next(lk for lk in model.load_looks() if lk.id == "dark")
        ev = model.NodeEvaluator(gpu())
        out = ev(look)
        self.assertLess(float(np.abs(model.oklab(out)[..., 1:]).max()), 2e-3)
        ev.close()

    def test_render_at_strength_zero_returns_the_photo(self):
        look = next(lk for lk in model.load_looks() if lk.id == "airy")
        rgb = np.random.default_rng(4).integers(0, 256, (40, 56, 3)).astype(np.uint8)
        job = model.LookJob(gpu(), model.rgba8(rgb))
        got = job.render(look, 0).rgba[..., :3].astype(int)
        job.close()
        self.assertLessEqual(int(np.abs(got - rgb).max()), 1)

    def test_render_at_full_strength_changes_the_photo(self):
        look = next(lk for lk in model.load_looks() if lk.id == "strong")
        rgb = np.full((20, 20, 3), (120, 100, 80), np.uint8)
        job = model.LookJob(gpu(), model.rgba8(rgb))
        got = job.render(look, 100).rgba[..., :3].astype(int)
        job.close()
        self.assertGreater(int(np.abs(got - rgb).max()), 10)

    def test_grain_and_vignette_change_the_picture_only_where_asked(self):
        look = model.Look(id="t", vignette=0.5, vignette_r0=0.3, vignette_r1=1.0)
        img = np.full((60, 80, 3), 128, np.uint8)
        job = model.LookJob(gpu(), model.rgba8(img))
        out = job.render(look, 100).rgba[..., :3].astype(int)
        job.close()
        self.assertEqual(int(out[30, 40, 0]), 128)           # the centre stays
        self.assertLess(int(out[0, 0, 0]), 100)               # the corner is darker


class Fit(unittest.TestCase):
    def test_fit_recovers_a_known_look(self):
        truth = model.Look(id="truth")
        truth.tone = np.linspace(0, 1, model.TONE_NODES) ** 1.25
        truth.chroma_by_lightness = np.array([1.1, 1.35, 1.2])
        truth.white_balance = np.array([0.01, -0.006])
        ev = model.NodeEvaluator(gpu())
        target = ev(truth)
        result = fit.fit_look(ev, model.Look(id="start"), target, iterations=12)
        err = fit.errors(ev, result.look, target)
        ev.close()
        self.assertLess(float(err.mean()), 0.5)
        self.assertLess(result.stage_means[-1], 0.5)

    def test_initial_tone_follows_the_grey_diagonal(self):
        target = model.node_linear() ** 1.4
        tone = fit.initial_tone(target)
        self.assertEqual(tone.shape, (model.TONE_NODES,))
        self.assertAlmostEqual(float(tone[0]), 0.0, places=3)
        self.assertAlmostEqual(float(tone[-1]), 1.0, places=3)
        self.assertTrue(np.all(np.diff(tone) > 0))

    def test_pack_and_unpack_agree(self):
        look = model.Look(id="t")
        look.sector_hue = np.arange(12, dtype=float)
        groups = ("tone", "sector_h", "tints", "mixer")
        again = fit.unpack(look, groups, fit.pack(look, groups))
        np.testing.assert_allclose(again.sector_hue, look.sector_hue)
        np.testing.assert_allclose(again.mixer, look.mixer)

    def test_summary_keys(self):
        self.assertEqual(set(fit.summary(np.ones((3, 3, 3)))), {"mean", "p95", "max"})


class GymFilter(unittest.TestCase):
    def render(self, img: np.ndarray, s: float, params: GymParams | None = None) -> np.ndarray:
        job = GymJob(gpu(), model.rgba8(img))
        out = job.render_gym(s, params).rgba[..., :3]
        job.close()
        return out

    def test_slider_zero_changes_nothing(self):
        rng = np.random.default_rng(5)
        img = rng.integers(0, 256, (48, 64, 3)).astype(np.uint8)
        out = self.render(img, 0)
        self.assertLessEqual(int(np.abs(out.astype(int) - img).max()), 1)

    def test_skin_keeps_its_hue_and_gets_a_little_lighter(self):
        skin = np.full((64, 64, 3), (205, 150, 120), np.uint8)
        out = self.render(skin, 100)
        before = model.oklab(model.srgb_to_linear(skin[0, 0] / 255.0))
        after = model.oklab(model.srgb_to_linear(out[32, 32] / 255.0))
        hue = lambda lab: np.degrees(np.arctan2(lab[2], lab[1]))  # noqa: E731
        self.assertLess(abs(hue(after) - hue(before)), 1.5)
        self.assertGreater(after[0], before[0])
        self.assertLess(after[0], before[0] + 0.05)

    def test_lit_skin_gains_more_chroma_than_dark_hair_and_beard(self):
        chroma = lambda rgb: float(np.hypot(*model.oklab(model.srgb_to_linear(np.asarray(rgb) / 255.0))[1:]))  # noqa: E731
        ratios = []
        for rgb in ((205, 150, 120), (110, 66, 44)):                 # lit skin, dark warm hair
            img = np.full((64, 64, 3), rgb, np.uint8)
            out = self.render(img, 100, GymParams(stages=(5,)))
            ratios.append(chroma(out[32, 32]) / chroma(img[0, 0]))
        self.assertGreater(ratios[0], 1.25)
        self.assertLess(ratios[1], 1.2)

    @staticmethod
    def hue(rgb):
        lab = model.oklab(model.srgb_to_linear(np.asarray(rgb) / 255.0))
        return float(np.degrees(np.arctan2(lab[2], lab[1])))

    def test_pale_skin_is_pulled_warmer_by_at_most_the_set_amount(self):
        pale = np.full((64, 64, 3), (210, 165, 172), np.uint8)    # pale, cool pink skin: hue well below the line
        before = self.hue(pale[0, 0])
        self.assertLess(before, 20)
        warm = GymParams(stages=(5,)).skin_warm
        out = self.render(pale, 100, GymParams(stages=(5,)))
        shift = self.hue(out[32, 32]) - before
        self.assertGreater(shift, 0.5 * warm)
        self.assertLess(shift, warm + 1.0)
        half = self.hue(self.render(pale, 50, GymParams(stages=(5,)))[32, 32]) - before
        self.assertAlmostEqual(half, shift / 2, delta=1.0)           # linear in s

    def test_warm_pull_stops_at_the_hue_limit(self):
        pale = np.full((64, 64, 3), (210, 165, 172), np.uint8)
        params = GymParams(stages=(5,), skin_warm=40.0, skin_hue_max=24.0)
        out = self.render(pale, 100, params)
        self.assertLess(self.hue(out[32, 32]), 24.0 + 1.0)
        self.assertGreater(self.hue(out[32, 32]), self.hue(pale[0, 0]) + 5)

    def test_warm_pull_leaves_hue_at_or_above_the_target_alone(self):
        for rgb in ((205, 150, 120), (176, 96, 52)):                 # tanned skin, warm brown hair
            img = np.full((64, 64, 3), rgb, np.uint8)
            out = self.render(img, 100, GymParams(stages=(5,)))
            self.assertLess(abs(self.hue(out[32, 32]) - self.hue(img[0, 0])), 1.5)

    def test_cool_shadow_tint_stays_off_skin(self):
        dark_skin = np.full((64, 64, 3), (84, 58, 52), np.uint8)
        blue = np.full((64, 64, 3), (40, 50, 70), np.uint8)
        tint = GymParams(stages=(6,), highlight_tint=(0.0, 0.0))
        chroma = lambda a: float(np.hypot(*model.oklab(model.srgb_to_linear(a[32, 32] / 255.0))[1:]))  # noqa: E731
        c0 = chroma(dark_skin)
        self.assertAlmostEqual(chroma(self.render(dark_skin, 100, tint)), c0, delta=0.004)
        self.assertGreater(abs(chroma(self.render(blue, 100, tint)) - chroma(blue)), 0.004)

    def test_shadows_get_deeper_and_highlights_stay(self):
        y, x = np.mgrid[0:64, 0:256]
        ramp = np.repeat(np.clip(x, 0, 255).astype(np.uint8)[..., None], 3, axis=2)
        out = self.render(ramp, 100, GymParams(stages=(2, 3)))
        self.assertLess(int(out[32, 70, 1]), 70 - 3)           # lower mids lose some codes
        self.assertLessEqual(abs(int(out[32, 250, 1]) - 250), 1)  # near white nothing changes

    def test_stage_switch_leaves_the_rest(self):
        img = np.full((32, 32, 3), (120, 90, 70), np.uint8)
        out = self.render(img, 100, GymParams(stages=()))
        self.assertLessEqual(int(np.abs(out.astype(int) - img).max()), 1)

    @staticmethod
    def texture(base, amplitude=10):
        yy, xx = np.mgrid[0:64, 0:64]
        wave = (((xx // 2 + yy // 2) % 2) * 2 - 1) * amplitude   # a fine texture on a flat colour
        return np.clip(np.array(base) + wave[..., None], 0, 255).astype(np.uint8)

    def test_skin_keep_takes_the_detail_back_on_skin(self):
        skin = self.texture((200, 145, 115))
        spread = lambda a: float(a[16:48, 16:48, 1].astype(float).std())  # noqa: E731
        free = self.render(skin, 100, GymParams(stages=(3, 4), skin_keep=0.0, flush_keep=0.0))
        kept = self.render(skin, 100, GymParams(stages=(3, 4), skin_keep=1.0, flush_keep=0.0, local_share=1.0))
        self.assertLess(spread(kept), spread(free) - 0.5)
        self.assertAlmostEqual(spread(kept), spread(skin), delta=0.6)

    def test_local_share_keeps_the_definition_on_skin(self):
        skin = self.texture((200, 145, 115), 14)
        spread = lambda a: float(a[16:48, 16:48, 1].astype(float).std())  # noqa: E731
        full = self.render(skin, 100, GymParams(stages=(3,), skin_keep=1.0, flush_keep=0.0, local_share=1.0))
        some = self.render(skin, 100, GymParams(stages=(3,), skin_keep=1.0, flush_keep=0.0, local_share=0.2))
        free = self.render(skin, 100, GymParams(stages=(3,), skin_keep=0.0, flush_keep=0.0))
        self.assertAlmostEqual(spread(full), spread(skin), delta=0.6)   # share 1 takes all of it back
        self.assertGreater(spread(some), spread(full) + 0.3)            # a small share leaves most of it
        self.assertLessEqual(spread(some), spread(free) + 0.3)

    def test_skin_keep_leaves_other_colours_alone(self):
        yy, xx = np.mgrid[0:64, 0:64]
        wave = (((xx // 2 + yy // 2) % 2) * 2 - 1) * 10
        blue = np.clip(np.array([90, 110, 190]) + wave[..., None], 0, 255).astype(np.uint8)
        a = self.render(blue, 100, GymParams(stages=(3, 4), skin_keep=0.0, flush_keep=0.0))
        b = self.render(blue, 100, GymParams(stages=(3, 4), skin_keep=1.0, flush_keep=0.0))
        self.assertLessEqual(int(np.abs(a.astype(int) - b.astype(int)).max()), 1)

    def test_scaled_tables_are_neutral_at_zero(self):
        from filter.gym import scaled_tables
        a, k = scaled_tables(GymParams(), 0.0)
        self.assertTrue(np.all(a == 0) and np.all(k == 1))


class Sheets(unittest.TestCase):
    def test_grid_has_one_cell_per_label_and_a_header(self):
        photo = sheet.synthetic_photo(320, 240)
        img = sheet.grid([(f"cell {i}", photo) for i in range(8)], "title", "subtitle", columns=4, box=(160, 120))
        self.assertGreater(img.height, 2 * 120)
        self.assertGreater(img.width, 4 * 160)

    def test_look_sheet_for_a_synthetic_photo(self):
        from PIL import Image
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "probe.jpg"
            Image.fromarray(sheet.synthetic_photo(400, 300)).save(src)
            looks = model.load_looks()[:3]
            path = sheet.write_look_sheet(gpu(), src, looks, Path(tmp), "probe")
            self.assertTrue(path.is_file() and path.stat().st_size > 5000)
            detail = sheet.write_detail_sheet(gpu(), src, Path(tmp), "probe")
            self.assertTrue(detail.is_file())

    def test_gym_sheet_names_and_files(self):
        from PIL import Image
        self.assertEqual(sheet.gym_name("gym-3"), "gym-3")
        self.assertEqual(sheet.gym_name("portrait-dark"), "gym-portrait-dark")
        self.assertEqual(sheet.gym_name("privat"), "gym-privat")
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "probe.jpg"
            Image.fromarray(sheet.synthetic_photo(400, 300)).save(src)
            whole = sheet.write_gym_sheet(gpu(), src, Path(tmp), "probe")
            self.assertEqual(whole.name, "gym-probe.jpg")
            img = Image.open(whole)
            self.assertGreater(img.width, 5 * 300)       # original plus four strengths in a row
            (Path(tmp) / "crops.json").write_text(json.dumps({"probe": [["Mitte", 0.5, 0.5], ["Ecke", 0.1, 0.1]]}))
            detail = sheet.write_detail_sheet(gpu(), src, Path(tmp), "probe")
            self.assertEqual(detail.name, "gym-probe-detail.jpg")
            self.assertGreater(Image.open(detail).height, 2 * 2 * 240)   # two crops, shown at 200 %

    def test_crops_come_from_the_file_or_from_the_picture(self):
        photo = sheet.synthetic_photo(400, 300)
        with tempfile.TemporaryDirectory() as tmp:
            auto = sheet.read_crops(Path(tmp), "probe", photo)
            self.assertEqual({c[0] for c in auto}, {"Haut", "Kante", "Hintergrund"})
            self.assertTrue(all(0 < x < 1 and 0 < y < 1 for _, x, y in auto))
            (Path(tmp) / "crops.json").write_text(json.dumps({"probe": [["Gesicht", 0.4, 0.2]]}))
            self.assertEqual(sheet.read_crops(Path(tmp), "probe", photo), [("Gesicht", 0.4, 0.2)])
            self.assertEqual({c[0] for c in sheet.read_crops(Path(tmp), "other", photo)}, {"Haut", "Kante", "Hintergrund"})

    def test_timing_covers_every_look_and_the_gym_filter(self):
        looks = model.load_looks()[:2]
        times = sheet.time_gpu(gpu(), looks, 256, 192, runs=3)
        self.assertTrue({looks[0].id, looks[1].id, "gym"} <= set(times))
        self.assertTrue(all(v > 0 for v in times.values()))


class CommandLine(unittest.TestCase):
    def test_help_and_usage(self):
        self.assertEqual(filter_ab.main(["--help"]), 0)
        self.assertEqual(filter_ab.main(["bogus"]), 2)
        self.assertEqual(filter_ab.main([]), 2)

    def test_list_reads_the_shipped_looks(self):
        self.assertEqual(filter_ab.main(["list"]), 0)

    def test_list_without_looks_says_so(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(filter_ab.main(["list", "--looks", tmp]), 1)

    def test_fit_refuses_an_unknown_look(self):
        self.assertEqual(filter_ab.main(["fit", "--only", "nope"]), 2)

    def test_render_refuses_a_strength_out_of_range(self):
        self.assertEqual(filter_ab.main(["render", "x.jpg", "--look", "1", "--strength", "150", "--out", "y.png"]), 2)


if __name__ == "__main__":
    unittest.main()
