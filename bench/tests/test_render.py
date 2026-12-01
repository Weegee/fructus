# SPDX-License-Identifier: GPL-3.0-or-later
"""Image maths on Mesa: references, T-COL-1, T-RES-1 and tiled export."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import numpy as np

import fructus_render as fr
import referenz

RENDERER = None


def renderer() -> fr.Renderer:
    global RENDERER
    if RENDERER is None:
        RENDERER = fr.Renderer()
    return RENDERER


class ChainTest(unittest.TestCase):
    def test_passes_are_steps_1_4_8_12_15_in_order(self):
        chain = json.loads((fr.SHADER_DIR / "chain.json").read_text(encoding="utf-8"))
        self.assertEqual([p["step"] for p in chain["passes"]], [1, 4, 8, 12, 15])


class ReferenceTest(unittest.TestCase):
    def test_every_render_matches_its_reference(self):
        for result in referenz.compare(renderer()):
            with self.subTest(image=result["image"], case=result["case"]):
                self.assertTrue(result["ok"], result)

    def test_references_come_from_the_current_test_images(self):
        for name, pixels in referenz.test_images().items():
            stored = referenz.read_png(referenz.REF_DIR / "input" / f"{name}.png")
            np.testing.assert_array_equal(stored, pixels)


class ColourTest(unittest.TestCase):
    """T-COL-1: without sliders and crop the lossless export is at most 1 level off per channel."""

    def test_identity_png_round_trip_keeps_every_level(self):
        with tempfile.TemporaryDirectory() as tmp:
            for name, source in referenz.test_images().items():
                _, out = renderer().render(source, fr.Params())
                path = Path(tmp) / f"{name}.png"
                referenz.write_png(path, out)
                back = referenz.read_png(path)
                with self.subTest(image=name):
                    self.assertEqual(back.shape, source.shape)
                    self.assertLessEqual(int(np.abs(back.astype(int) - source.astype(int)).max()), 1)
                    np.testing.assert_array_equal(back[..., 3], source[..., 3])

    def test_levels_image_holds_all_256_levels_per_channel(self):
        levels = referenz.test_images()["levels"]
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
        source = referenz.test_images()["gradient"]
        geo = fr.Geometry(3, True, (4, 6, 44, 30), -6.5)
        params = fr.Params(sliders={"exposure": 10}, geometry=geo)
        linear, out = renderer().render(source, params)
        tiled_linear, tiled_out = renderer().render(source, params, tile=7)
        np.testing.assert_array_equal(tiled_out, out)
        np.testing.assert_array_equal(tiled_linear, linear)


class TileTest(unittest.TestCase):
    def test_tiled_export_equals_single_pass(self):
        source = referenz.test_images()["gradient"]
        for case in referenz.load_cases()["cases"]:
            params = fr.Params.from_json(case)
            linear, out = renderer().render(source, params)
            tiled_linear, tiled_out = renderer().render(source, params, tile=16)
            with self.subTest(case=case["name"]):
                np.testing.assert_array_equal(tiled_out, out)
                np.testing.assert_array_equal(tiled_linear, linear)


if __name__ == "__main__":
    unittest.main()
