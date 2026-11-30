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
        brighter, _ = renderer().render(grey, fr.Params(exposure_ev=1.0, dither=0.0))
        np.testing.assert_allclose(brighter[..., :3], base[..., :3] * 2, rtol=2e-3)

    def test_contrast_keeps_the_pivot_grey(self):
        pivot = round(255 * (1.055 * 0.1845 ** (1 / 2.4) - 0.055))
        grey = np.full((2, 2, 4), 255, np.uint8)
        grey[..., :3] = pivot
        _, flat = renderer().render(grey, fr.Params(dither=0.0))
        _, steep = renderer().render(grey, fr.Params(contrast=1.5, dither=0.0))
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
