# SPDX-License-Identifier: GPL-3.0-or-later
"""The Auto bench basics: the measure image, CIEDE2000, the pair loader and the highlight measures."""

from __future__ import annotations

import json
import struct
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image

import fructus_render as fr
from auto import colour, data, metrics
from measurements.analysis import SRGB_LUT

RENDERER = None


def renderer() -> fr.Renderer:
    global RENDERER
    if RENDERER is None:
        RENDERER = fr.Renderer()
    return RENDERER


def synthetic(width: int = 1200, height: int = 900) -> np.ndarray:
    """RGBA codes: a grey ramp across, a colour ramp down, and four flat colour patches."""
    x = np.linspace(0, 1, width)[None, :]
    y = np.linspace(0, 1, height)[:, None]
    rgb = np.stack([np.broadcast_to(x, (height, width)), 0.5 * x + 0.5 * y, np.broadcast_to(y, (height, width))], -1)
    img = np.round(rgb * 255).astype(np.uint8)
    for i, c in enumerate([(200, 40, 30), (30, 160, 60), (40, 60, 210), (240, 230, 200)]):
        img[100:300, 100 + 260 * i:300 + 260 * i] = c
    return np.dstack([img, np.full((height, width), 255, np.uint8)])


def icc_with_description(text: str) -> bytes:
    """A minimal ICC v2 profile that only carries a description tag (enough for the loader)."""
    ascii_ = text.encode("ascii") + b"\0"
    desc = b"desc" + b"\0" * 4 + struct.pack(">I", len(ascii_)) + ascii_ + b"\0" * 79
    header = bytearray(128)
    header[36:40] = b"acsp"
    table = struct.pack(">I", 1) + struct.pack(">4sII", b"desc", 144, len(desc))
    body = bytes(header) + table + desc
    return struct.pack(">I", len(body)) + body[4:]


class DeltaE2000Test(unittest.TestCase):
    def test_sharma_test_data(self):
        # Sharma, Wu and Dalal (2005), table 1, rows 1, 7, 17 and 25
        cases = [((50, 2.6772, -79.7751), (50, 0, -82.7485), 2.0425),
                 ((50, 0, 0), (50, -1, 2), 2.3669),
                 ((50, 2.5, 0), (73, 25, -18), 27.1492),
                 ((60.2574, -34.0099, 36.2677), (60.4626, -34.1751, 39.4387), 1.2644)]
        got = colour.delta_e2000(np.array([c[0] for c in cases]), np.array([c[1] for c in cases]))
        np.testing.assert_allclose(got, [c[2] for c in cases], atol=1e-4)

    def test_white_is_l_100(self):
        lab = colour.xyz_to_lab(colour.lin_to_xyz(np.ones(3), "p3"))
        np.testing.assert_allclose(lab, [100, 0, 0], atol=1e-6)


class MeasureTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = synthetic()
        cls.plain = renderer().measure(cls.source, fr.Params())

    def test_without_sliders_it_is_the_area_mean_of_the_linear_source(self):
        expected = data.downscale(SRGB_LUT[self.source[..., :3]], 512)
        self.assertEqual(self.plain.shape, (384, 512, 4))
        self.assertEqual(self.plain.dtype, np.float32)
        np.testing.assert_allclose(self.plain[..., :3], expected, atol=2e-3)

    def test_row_0_is_the_top_row(self):
        self.assertLess(self.plain[0, :, 2].mean(), self.plain[-1, :, 2].mean())

    def test_exposure_plus_50_doubles_the_light(self):
        brighter = renderer().measure(self.source, fr.Params(sliders={"exposure": 50}))
        lin = SRGB_LUT[self.source[..., :3]]
        # blocks where no channel of any source texel reaches 0.5: the clip to the gamut (all channels) stays idle
        unclipped = data.downscale((lin.max(axis=-1, keepdims=True) >= 0.5).astype(np.float32), 512) == 0
        dark = unclipped & (self.plain[..., :3] < 0.4)
        self.assertGreater(int(dark.sum()), 100000)
        np.testing.assert_allclose(brighter[..., :3][dark], 2 * self.plain[..., :3][dark], atol=2e-3)

    def test_shadows_run_the_local_stage(self):
        lifted = renderer().measure(self.source, fr.Params(sliders={"shadows": 60}))
        self.assertGreater(float(np.abs(lifted[..., :3] - self.plain[..., :3]).max()), 0.01)

    def test_a_tiny_image(self):
        tiny = renderer().measure(synthetic(16, 12), fr.Params())
        self.assertEqual(tiny.shape, (12, 16, 4))


class PairsTest(unittest.TestCase):
    def test_pairs_in_other_primaries_are_skipped(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "images").mkdir()
            (root / "results" / "auto").mkdir(parents=True)
            pixels = Image.fromarray(synthetic(32, 24)[..., :3])
            pixels.save(root / "images" / "a.jpg")
            pixels.save(root / "images" / "b.jpg", icc_profile=icc_with_description("ProPhoto RGB"))
            pixels.save(root / "images" / "c.jpg")
            images = [{"id": k, "group": "normal", "split": "train", "hand_edit": None, "file": f"images/{k}.jpg",
                       "icc": icc, "gain_map": False} for k, icc in (("a", ""), ("b", ""), ("c", "Adobe RGB (1998)"))]
            (root / "manifest.json").write_text(json.dumps({"images": images}))
            (root / "results" / "pairs.json").write_text(json.dumps({f"R{k}.jpg": {"kind": "auto", "id": k} for k in "abc"}))
            for k in "abc":
                pixels.save(root / "results" / "auto" / f"R{k}.jpg")
            pairs = data.load_pairs(root)
        self.assertEqual([p.id for p in pairs], ["a"])
        self.assertEqual(pairs[0].primaries, "srgb")
        self.assertEqual(pairs[0].exposure_bias_ev, 0.0)
        self.assertEqual(sorted(pairs.skipped), ["b", "c"])
        self.assertIn("ProPhoto", pairs.skipped["b"])

    def test_profile_names(self):
        self.assertEqual(data.primaries_of("Display P3 Gamut with sRGB Transfer"), "p3")
        self.assertEqual(data.primaries_of("c2"), "srgb")
        self.assertEqual(data.primaries_of(""), "srgb")
        self.assertIsNone(data.primaries_of("Adobe RGB (1998)"))
        self.assertEqual(data.profile_text(icc_with_description("ProPhoto RGB")), "ProPhoto RGB")


class HighlightMeasuresTest(unittest.TestCase):
    def test_clipped_share(self):
        lin = np.zeros((10, 10, 3))
        lin[0, :, 0] = 1.0  # code 255 in red
        lin[1, :, 1] = SRGB_LUT[250] + 1e-6  # code 250
        lin[2, :, 2] = SRGB_LUT[249]  # code 249: not clipped
        self.assertAlmostEqual(metrics.clipped_share(lin, "srgb"), 0.2)

    def test_p99_luminance(self):
        lin = np.repeat(np.linspace(0, 1, 101)[:, None, None], 3, axis=2)
        self.assertAlmostEqual(metrics.p99_luminance(lin, "srgb"), 0.99, places=6)

    def test_delta_e_of_equal_images_is_zero(self):
        lin = SRGB_LUT[synthetic(20, 10)[..., :3]]
        self.assertEqual(metrics.delta_e(lin, "srgb", lin, "srgb"), {"mean": 0.0, "p95": 0.0})


if __name__ == "__main__":
    unittest.main()
