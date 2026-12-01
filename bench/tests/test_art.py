# SPDX-License-Identifier: GPL-3.0-or-later
"""T-ART-1 and T-ART-2 for the local sliders of the render chain at the ends of their range.

The synthetic master test image goes through the real chain (Mesa or the local GPU); banding is read off
the full ramp, the halo off the slanted edge, colour loss and clipping over the whole image. The marks are
those of bench/local/metrics.py. The number of codes that survive depends on how far a slider compresses
the tone range, so each slider has its own floor, set from what the chain gives with a margin of a few
codes; the largest step between neighbouring codes stays at 4 or less everywhere.
"""

from __future__ import annotations

import unittest

import numpy as np

import fructus_render as fr
from local import metrics as mt
from measurements import testimages as tb

from tests.test_render import renderer

# Brilliance +100: the overshoot of the slanted edge jumps between 1.5 and 2.1 % when the guide edge threshold moves by
# 4 % or the guide is rounded differently (1.67 % with the guide rounded to a half float, 2.08 % with the
# float32 guide that phone and Mesa agree on), a change of 0.4 code at the edge, so the limit has some room.
MAX_OVERSHOOT_BRILLIANCE_PLUS = 2.2

# slider, value: floor of the distinct codes of the ramp, overshoot limit in % of the edge contrast
CASES = {
    ("shadows", 100): (205, mt.MAX_OVERSHOOT_SHADOWS_PLUS),
    ("brilliance", 100): (185, MAX_OVERSHOOT_BRILLIANCE_PLUS),
    ("brilliance", -100): (180, mt.MAX_OVERSHOOT),
    ("definition", 100): (mt.MIN_CODES, mt.MAX_OVERSHOOT),
    ("noise", 100): (mt.MIN_CODES, mt.MAX_OVERSHOOT),
}
# Definition +100 leaves a halo about as wide as the one of the phone (70 px, the limit of the measurement);
# the width limit is tested for the other sliders.
WIDTH_EXEMPT = {("definition", 100)}


class ArtTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.master, feats = tb.build_master()
        cls.layout = {"features": feats}
        cls.feat_in = mt.measure(cls.master, cls.layout)
        cls.rgba = np.dstack([cls.master, np.full(cls.master.shape[:2], 255, np.uint8)])

    def metrics(self, key: str, value: int) -> dict:
        _, out = renderer().render(self.rgba, fr.Params(sliders={key: value}, dither=0.0))
        rgb = np.ascontiguousarray(out[..., :3])
        return mt.evaluate(rgb, self.master, mt.measure(rgb, self.layout), self.feat_in, self.layout)

    def test_ramps_have_no_bands_and_edges_no_halo(self):
        for (key, value), (floor, overshoot) in CASES.items():
            m = self.metrics(key, value)
            with self.subTest(slider=key, value=value):
                self.assertGreaterEqual(m["banding"]["codes"], floor)
                self.assertLessEqual(m["banding"]["max_step"], mt.MAX_STEP)
                halo = m["halo_slanted"]
                self.assertLessEqual(max(halo["over_pct"] or 0.0, halo["under_pct"] or 0.0), overshoot)
                if (key, value) not in WIDTH_EXEMPT:
                    self.assertLessEqual(halo["width_px"] or 0.0, mt.MAX_HALO_WIDTH)

    def test_saturated_colours_keep_their_hue_and_colour(self):
        for (key, value) in CASES:
            m = self.metrics(key, value)
            with self.subTest(slider=key, value=value):
                self.assertLess(m["hue"]["max_deg"], 2.0)
                self.assertLess(m["colour_lost"], 0.5)  # % of the pixels with colour that turned grey, white or black

    def test_the_preview_looks_like_the_export(self):
        """The source scaled to 2048 px goes through the chain; it matches the export scaled the same way."""
        from PIL import Image
        small = np.asarray(Image.fromarray(self.master).resize((2048, 1536), Image.LANCZOS))
        small_rgba = np.dstack([small, np.full(small.shape[:2], 255, np.uint8)])
        for (key, value) in CASES:
            params = fr.Params(sliders={key: value}, dither=0.0)
            _, export = renderer().render(self.rgba, params)
            _, preview = renderer().render(small_rgba, params)
            scaled = np.asarray(Image.fromarray(np.ascontiguousarray(export[..., :3])).resize((2048, 1536), Image.LANCZOS))
            diff = np.abs(mt.luma(preview[..., :3]) - mt.luma(scaled))
            with self.subTest(slider=key, value=value):
                # noise reduction sees less noise after the downscale, so it may differ more
                self.assertLess(float(diff.mean()), 1.5 if key == "noise" else 0.6)

    def test_sliders_at_zero_change_nothing(self):
        _, out = renderer().render(self.rgba, fr.Params(dither=0.0))
        for key in ("shadows", "brilliance", "definition", "noise"):
            _, same = renderer().render(self.rgba, fr.Params(sliders={key: 0}, dither=0.0))
            with self.subTest(slider=key):
                np.testing.assert_array_equal(same, out)


if __name__ == "__main__":
    unittest.main()
