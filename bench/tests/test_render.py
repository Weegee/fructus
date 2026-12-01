# SPDX-License-Identifier: GPL-3.0-or-later
"""Image maths on Mesa: references, T-COL-1, T-RES-1 and tiled export."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import numpy as np

import fructus_render as fr
import reference

RENDERER = None


def renderer() -> fr.Renderer:
    global RENDERER
    if RENDERER is None:
        RENDERER = fr.Renderer()
    return RENDERER


class ChainTest(unittest.TestCase):
    def test_passes_are_steps_1_2_4_6_8_10_11_12_13_14_15_in_order(self):
        chain = json.loads((fr.SHADER_DIR / "chain.json").read_text(encoding="utf-8"))
        steps = [p["step"] for p in chain["passes"]]
        self.assertEqual(steps, sorted(steps))
        self.assertEqual(sorted(set(steps)), [1, 2, 4, 6, 8, 10, 11, 12, 13, 14, 15])
        self.assertEqual([p["name"] for p in chain["passes"] if p["step"] == 13],
                         ["sharpen_encode", "sharpen_blur_x", "sharpen_blur_y", "sharpen"])

    def test_the_spatial_passes_run_only_for_their_stage(self):
        chain = json.loads((fr.SHADER_DIR / "chain.json").read_text(encoding="utf-8"))
        stages = {p["name"]: p.get("when") for p in chain["passes"]}
        for name in ("sharpen_encode", "sharpen_blur_x", "sharpen_blur_y", "sharpen"):
            self.assertEqual(stages[name], "sharpness")
        self.assertEqual(stages["vignette"], "vignette")
        for name in ("linearize", "exposure", "tone", "geometry", "output"):
            self.assertIsNone(stages[name])
        self.assertEqual(stages["local"], "local")
        self.assertEqual(stages["definition"], "definition")
        self.assertTrue(all(stages[n] == "noise" for n in stages if n.startswith("noise_")))


class ReferenceTest(unittest.TestCase):
    def test_every_render_matches_its_reference(self):
        for result in reference.compare(renderer()):
            with self.subTest(image=result["image"], case=result["case"]):
                self.assertTrue(result["ok"], result)

    def test_references_come_from_the_current_test_images(self):
        for name, pixels in reference.test_images().items():
            stored = reference.read_png(reference.REF_DIR / "input" / f"{name}.png")
            np.testing.assert_array_equal(stored, pixels)


class ColourTest(unittest.TestCase):
    """T-COL-1: without sliders and crop the lossless export is at most 1 level off per channel."""

    def test_identity_png_round_trip_keeps_every_level(self):
        with tempfile.TemporaryDirectory() as tmp:
            for name, source in reference.test_images().items():
                _, out = renderer().render(source, fr.Params())
                path = Path(tmp) / f"{name}.png"
                reference.write_png(path, out)
                back = reference.read_png(path)
                with self.subTest(image=name):
                    self.assertEqual(back.shape, source.shape)
                    self.assertLessEqual(int(np.abs(back.astype(int) - source.astype(int)).max()), 1)
                    np.testing.assert_array_equal(back[..., 3], source[..., 3])

    def test_levels_image_holds_all_256_levels_per_channel(self):
        levels = reference.test_images()["levels"]
        quadrants = {0: levels[0:32, 32:64, 0], 1: levels[32:64, 0:32, 1], 2: levels[32:64, 32:64, 2]}
        for channel, quadrant in quadrants.items():
            with self.subTest(channel=channel):
                self.assertEqual(len(np.unique(quadrant)), 256)
        self.assertEqual(len(np.unique(levels[0:32, 0:32, :3])), 256)

    def test_exposure_plus_one_doubles_linear_light(self):
        grey = np.full((4, 4, 4), 255, np.uint8)
        grey[..., :3] = 100
        base, _ = renderer().render(grey, fr.Params(dither=0.0))
        brighter, _ = renderer().render(grey, fr.Params(sliders={"exposure": 50}, dither=0.0))
        np.testing.assert_allclose(brighter[..., :3], base[..., :3] * 2, rtol=2e-3)

    def test_contrast_keeps_the_pivot_grey(self):
        pivot = round(255 * (1.055 * 0.25 ** (1 / 2.4) - 0.055))  # Y = 0.25, x = 0.5
        grey = np.full((2, 2, 4), 255, np.uint8)
        grey[..., :3] = pivot
        _, flat = renderer().render(grey, fr.Params(dither=0.0))
        _, steep = renderer().render(grey, fr.Params(sliders={"contrast": 100}, dither=0.0))
        self.assertLessEqual(int(np.abs(flat.astype(int) - steep.astype(int)).max()), 1)


class SizeTest(unittest.TestCase):
    """T-RES-1: without crop the export has the upright size of the source, with crop the crop size."""

    def test_output_size_follows_turns_and_crop(self):
        for width, height in ((4000, 3000), (8160, 6120)):  # 12 MP and 50 MP
            for turns in range(4):
                upright = (height, width) if turns % 2 else (width, height)
                self.assertEqual(fr.Geometry(turns).output_size(width, height), upright)
                self.assertEqual(fr.Geometry(turns, True, (10, 20, 1234, 567)).output_size(width, height), (1234, 567))

    def test_tiles_cover_12_and_50_mp_exactly_once(self):
        for width, height in ((4000, 3000), (8160, 6120)):
            cover = np.zeros((height, width), np.uint8)
            for x, y, w, h in fr.tiles(width, height, 2048):
                self.assertLessEqual(max(w, h), 2048)
                cover[y:y + h, x:x + w] += 1
            self.assertTrue((cover == 1).all())

    def test_rendered_size_and_geometry_are_exact(self):
        rng = np.random.default_rng(7)
        source = rng.integers(0, 256, (37, 53, 4), dtype=np.uint8)
        for turns in range(4):
            for mirror in (False, True):
                for crop in (None, (2, 3, 11, 17)):
                    geo = fr.Geometry(turns, mirror, crop)
                    _, out = renderer().render(source, fr.Params(geometry=geo, dither=0.0))
                    w, h = geo.output_size(53, 37)
                    expected = np.array([[source[geo.source_texel(53, 37, x, y)[::-1]] for x in range(w)] for y in range(h)])
                    with self.subTest(turns=turns, mirror=mirror, crop=crop):
                        self.assertEqual(out.shape, (h, w, 4))
                        self.assertLessEqual(int(np.abs(out.astype(int) - expected.astype(int)).max()), 1)


def srgb_to_linear(c: np.ndarray) -> np.ndarray:
    c = c.astype(np.float64) / 255
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def lanczos3(x: np.ndarray) -> np.ndarray:
    x = np.abs(x)
    return np.where(x < 3, np.sinc(x) * np.sinc(x / 3), 0.0)


def reference_resample(source: np.ndarray, geo: fr.Geometry) -> np.ndarray:
    """Straightens in linear light with Lanczos-3, edge clamped, like geometry.frag; slow, for small images."""
    height, width = source.shape[:2]
    ow, oh = geo.output_size(width, height)
    linear = srgb_to_linear(source[..., :3])
    out = np.zeros((oh, ow, 3))
    for y in range(oh):
        for x in range(ow):
            px, py = geo.source_position(width, height, x, y)
            bx, by = int(np.floor(px)), int(np.floor(py))
            taps = np.arange(-fr.KERNEL_BEFORE, fr.KERNEL_AFTER + 1)
            wx = lanczos3(px - (bx + taps))
            wy = lanczos3(py - (by + taps))
            wx, wy = wx / wx.sum(), wy / wy.sum()
            xs = np.clip(bx + taps, 0, width - 1)
            ys = np.clip(by + taps, 0, height - 1)
            out[y, x] = np.einsum("j,i,jik->k", wy, wx, linear[np.ix_(ys, xs)])
    return np.maximum(out, 0.0)


class StraightenTest(unittest.TestCase):
    """Step 12 with an angle: one resample with Lanczos-3, the same geometry as Geometry.kt."""

    def test_output_size_is_the_crop_even_when_it_pokes_out(self):  # T-RES-1
        for width, height in ((4000, 3000), (8160, 6120)):
            for turns in range(4):
                geo = fr.Geometry(turns, True, (-1, 2, 1234, 567), 3.5)
                self.assertEqual(geo.output_size(width, height), (1234, 567))

    def test_source_region_holds_every_sample_and_its_kernel_taps(self):
        width, height = 53, 37
        for turns in range(4):
            for mirror in (False, True):
                for angle in (-45.0, -12.3, 0.1, 7.0, 45.0):
                    for crop in (None, (0, 0, 20, 30) if turns % 2 == 0 else (-1, 0, 38, 53)):
                        geo = fr.Geometry(turns, mirror, crop, angle)
                        ow, oh = geo.output_size(width, height)
                        for tile in ((0, 0, ow, oh), (ow // 3, oh // 4, max(1, ow // 3), max(1, oh // 2))):
                            x0, y0, w, h = geo.source_region(width, height, *tile)
                            self.assertTrue(0 <= x0 and 0 <= y0 and x0 + w <= width and y0 + h <= height)
                            for y in range(tile[1], tile[1] + tile[3]):
                                for x in range(tile[0], tile[0] + tile[2]):
                                    px, py = geo.source_position(width, height, x, y)
                                    lo_x = max(0, int(np.floor(px)) - fr.KERNEL_BEFORE)
                                    hi_x = min(width - 1, int(np.floor(px)) + fr.KERNEL_AFTER)
                                    lo_y = max(0, int(np.floor(py)) - fr.KERNEL_BEFORE)
                                    hi_y = min(height - 1, int(np.floor(py)) + fr.KERNEL_AFTER)
                                    self.assertTrue(x0 <= lo_x and hi_x < x0 + w and y0 <= lo_y and hi_y < y0 + h,
                                                    (geo, tile, x, y))

    def test_angle_zero_gives_the_exact_texels(self):
        geo = fr.Geometry(1, True, (3, 5, 11, 17))
        for x in range(11):
            for y in range(17):
                self.assertEqual(geo.source_position(53, 37, x, y), tuple(float(v) for v in geo.source_texel(53, 37, x, y)))

    def test_a_tiny_angle_equals_the_exact_path(self):
        rng = np.random.default_rng(11)
        source = rng.integers(0, 256, (37, 53, 4), dtype=np.uint8)
        source[..., 3] = 255
        for turns in range(4):
            for mirror in (False, True):
                for crop in (None, (2, 3, 11, 17)):
                    exact = renderer().render(source, fr.Params(geometry=fr.Geometry(turns, mirror, crop), dither=0.0))[1]
                    tiny = renderer().render(source, fr.Params(geometry=fr.Geometry(turns, mirror, crop, 1e-6), dither=0.0))[1]
                    with self.subTest(turns=turns, mirror=mirror, crop=crop):
                        self.assertLessEqual(int(np.abs(exact.astype(int) - tiny.astype(int)).max()), 1)

    def test_half_and_quarter_turns_by_angle_equal_the_exact_turn(self):
        rng = np.random.default_rng(12)
        source = rng.integers(0, 256, (37, 53, 4), dtype=np.uint8)
        source[..., 3] = 255
        square = source[:37, :37].copy()
        for image, angle, turns in ((source, 180.0, 2), (source, -180.0, 2), (square, 90.0, 1), (square, -90.0, 3)):
            exact = renderer().render(image, fr.Params(geometry=fr.Geometry(turns), dither=0.0))[1]
            by_angle = renderer().render(image, fr.Params(geometry=fr.Geometry(0, False, None, angle), dither=0.0))[1]
            with self.subTest(angle=angle):
                self.assertLessEqual(int(np.abs(exact.astype(int) - by_angle.astype(int)).max()), 1)

    def test_positive_angle_turns_the_picture_clockwise(self):
        source = np.zeros((41, 41, 4), np.uint8)
        source[..., 3] = 255
        source[3:6, 19:22, :3] = 255  # a spot above the centre
        _, out = renderer().render(source, fr.Params(geometry=fr.Geometry(angle=20.0), dither=0.0))
        ys, xs = np.nonzero(out[..., 0] > 128)
        self.assertGreater(xs.mean(), 20.5 + 3)  # moved to the right, still above the centre
        self.assertLess(ys.mean(), 20.5)

    def test_the_shader_matches_a_lanczos_reference(self):
        rng = np.random.default_rng(13)
        source = rng.integers(0, 256, (20, 26, 4), dtype=np.uint8)
        source[..., 3] = 255
        for geo in (fr.Geometry(0, False, None, 13.3), fr.Geometry(1, True, (-1, 2, 22, 21), -27.0),
                    fr.Geometry(2, False, (1, 1, 20, 12), 44.9)):
            linear, _ = renderer().render(source, fr.Params(geometry=geo, dither=0.0))
            expected = reference_resample(source, geo)
            with self.subTest(geometry=geo):
                self.assertLess(float(np.abs(linear[..., :3] - expected).max()), 2e-3)

    def test_edges_neither_dip_below_black_nor_change_a_flat_colour(self):
        edge = np.zeros((48, 64, 4), np.uint8)
        edge[..., 3] = 255
        edge[:, 20:40, :3] = 255
        flat = np.full((48, 64, 4), (200, 120, 40, 255), np.uint8)
        for angle in (-31.0, 8.0, 45.0):
            geo = fr.Geometry(0, False, None, angle)
            linear, _ = renderer().render(edge, fr.Params(geometry=geo, dither=0.0))
            self.assertGreaterEqual(float(linear.min()), 0.0)
            _, out = renderer().render(flat, fr.Params(geometry=geo, dither=0.0))
            self.assertLessEqual(int(np.abs(out.astype(int) - np.array((200, 120, 40, 255))).max()), 1)

    def test_tiled_export_equals_single_pass_with_an_angle(self):
        source = reference.test_images()["gradient"]
        geo = fr.Geometry(3, True, (4, 6, 44, 30), -6.5)
        params = fr.Params(sliders={"exposure": 10}, geometry=geo)
        linear, out = renderer().render(source, params)
        tiled_linear, tiled_out = renderer().render(source, params, tile=7)
        np.testing.assert_array_equal(tiled_out, out)
        np.testing.assert_array_equal(tiled_linear, linear)


class TileTest(unittest.TestCase):
    def test_tiled_export_equals_single_pass(self):
        source = reference.test_images()["gradient"]
        cases = reference.load_cases()
        for case in cases["cases"]:
            if "gradient" not in reference.case_images(cases, case):
                continue
            params = fr.Params.from_json(case)
            linear, out = renderer().render(source, params)
            tiled_linear, tiled_out = renderer().render(source, params, tile=16)
            with self.subTest(case=case["name"]):
                np.testing.assert_array_equal(tiled_out, out)
                np.testing.assert_array_equal(tiled_linear, linear)

    def test_tiled_export_equals_single_pass_for_the_spatial_sliders(self):
        """The sharpness passes read a margin around each tile, so tiles give the bytes of one pass."""
        source = reference.test_images()["detail"]
        cases = reference.load_cases()
        for case in cases["cases"]:
            if "detail" not in reference.case_images(cases, case):
                continue
            params = fr.Params.from_json(case)
            linear, out = renderer().render(source, params)
            for tile in (37, 100, 333):
                tiled_linear, tiled_out = renderer().render(source, params, tile=tile)
                with self.subTest(case=case["name"], tile=tile):
                    np.testing.assert_array_equal(tiled_out, out)
                    np.testing.assert_array_equal(tiled_linear, linear)


class SpatialTest(unittest.TestCase):
    """Steps 13 and 14: Sharpness and Vignette."""

    def test_sliders_at_zero_leave_the_image_exact(self):
        for name, source in reference.test_images().items():
            plain_linear, plain = renderer().render(source, fr.Params())
            for sliders in ({"sharpness": 0}, {"vignette": 0}, {"sharpness": 0, "vignette": 0}):
                linear, out = renderer().render(source, fr.Params(sliders=sliders))
                with self.subTest(image=name, sliders=sliders):
                    np.testing.assert_array_equal(linear, plain_linear)
                    np.testing.assert_array_equal(out, plain)

    def test_a_flat_image_stays_flat_under_sharpness(self):
        flat = np.full((48, 2048, 4), (200, 120, 40, 255), np.uint8)
        _, out = renderer().render(flat, fr.Params(sliders={"sharpness": 100}, dither=0.0))
        self.assertLessEqual(int(np.abs(out.astype(int) - np.array((200, 120, 40, 255))).max()), 1)

    def test_the_halo_at_a_large_edge_is_cut(self):
        """Candidate d: the detail is cut to 21 codes, so an edge overshoots by at most amount * 21 codes."""
        edge = np.full((48, 2048, 4), 255, np.uint8)
        edge[..., :3] = 60
        edge[:, 1024:, :3] = 190
        _, out = renderer().render(edge, fr.Params(sliders={"sharpness": 100}, dither=0.0))
        row = out[24, :, 1].astype(int)
        over, under = int(row.max()) - 190, 60 - int(row.min())
        self.assertGreater(over, 10)  # there is a halo
        self.assertLessEqual(over, 2.21 * 21 + 1)
        self.assertLessEqual(under, 2.21 * 21 + 1)

    def test_sharpness_keeps_alpha_and_a_grey_image_grey(self):
        source = reference.test_images()["detail"]
        _, out = renderer().render(source, fr.Params(sliders={"sharpness": 75}, dither=0.0))
        np.testing.assert_array_equal(out[..., 3], renderer().render(source, fr.Params(dither=0.0))[1][..., 3])
        grey = renderer().render(source[:, 768:1024].copy(), fr.Params(sliders={"sharpness": 75}, dither=0.0))[1]
        self.assertLessEqual(int(np.abs(grey[..., 0].astype(int) - grey[..., 1]).max()), 1)

    def test_sharpness_follows_a_numpy_model_of_the_unsharp_mask(self):
        """Y' + amount * clamp(Y' - blur, +-limit) on a luma step, with the kernel of the shader."""
        width = 2048
        sigma = 1.72 * width / 4032
        radius = int(np.ceil(3 * sigma))
        kernel = np.exp(-0.5 * (np.arange(-radius, radius + 1) / sigma) ** 2)
        kernel /= kernel.sum()
        row = np.where(np.arange(width) < 1000, 70.0, 150.0)
        source = np.full((48, width, 4), 255, np.uint8)
        source[..., :3] = row[None, :, None].astype(np.uint8)
        _, out = renderer().render(source, fr.Params(sliders={"sharpness": 50}, dither=0.0))
        y = row / 255
        blur = np.convolve(np.pad(y, radius, mode="edge"), kernel, mode="valid")
        expected = np.clip(y + 1.79 * np.clip(y - blur, -21 / 255, 21 / 255), 0, 1) * 255
        self.assertLess(float(np.abs(out[24, :, 1] - expected).max()), 1.5)

    def test_sharpness_radius_follows_the_output_size(self):
        """A crop is sharpened like an image of its own size: the radius comes from the output, not the source."""
        source = reference.test_images()["detail"]
        by_crop = renderer().render(source, fr.Params(sliders={"sharpness": 100}, geometry=fr.Geometry(crop=(256, 0, 1024, 48))))[0]
        alone = renderer().render(source[:, 256:1280].copy(), fr.Params(sliders={"sharpness": 100}))[0]
        np.testing.assert_array_equal(by_crop, alone)

    def test_vignette_matches_the_circle_with_the_cosine_ramp(self):
        import slidermap
        for value in (-100, -40, 30, 100):
            for width, height in ((200, 120), (97, 131)):
                grey = np.full((height, width, 4), 255, np.uint8)
                grey[..., :3] = 128
                linear, _ = renderer().render(grey, fr.Params(sliders={"vignette": value}))
                u = slidermap.spatial({"vignette": value}, (width, height))
                y, x = np.mgrid[0:height, 0:width]
                r = np.hypot(x + 0.5 - width / 2, y + 0.5 - height / 2) / (0.5 * np.hypot(width, height))
                t = np.clip((r - u["u_r0"]) / (u["u_r1"] - u["u_r0"]), 0, 1)
                w = (1 - np.cos(np.pi * t)) / 2
                gain = 1 - u["u_strength"] * w if u["u_mode"] == 0 else 2.0 ** (u["u_strength"] * w)
                base = renderer().render(grey, fr.Params())[0][..., 0]
                with self.subTest(value=value, size=(width, height)):
                    np.testing.assert_allclose(linear[..., 0], base * gain, rtol=2e-3, atol=2e-4)

    def test_vignette_darkens_the_corners_and_brightens_for_minus(self):
        grey = np.full((120, 200, 4), 255, np.uint8)
        grey[..., :3] = 100
        base = renderer().render(grey, fr.Params())[0]
        dark = renderer().render(grey, fr.Params(sliders={"vignette": 80}))[0]
        bright = renderer().render(grey, fr.Params(sliders={"vignette": -80}))[0]
        self.assertEqual(float(dark[60, 100, 0]), float(base[60, 100, 0]))  # the centre does not change
        self.assertLess(float(dark[0, 0, 0]), 0.5 * float(base[0, 0, 0]))
        self.assertGreater(float(bright[0, 0, 0]), 2 * float(base[0, 0, 0]))

    def test_vignette_centres_on_the_output_after_the_crop(self):
        grey = np.full((120, 200, 4), 255, np.uint8)
        grey[..., :3] = 100
        cropped = renderer().render(grey, fr.Params(sliders={"vignette": 100}, geometry=fr.Geometry(crop=(20, 10, 60, 40))))[0]
        direct = renderer().render(grey[10:50, 20:80].copy(), fr.Params(sliders={"vignette": 100}))[0]
        np.testing.assert_array_equal(cropped, direct)


if __name__ == "__main__":
    unittest.main()
