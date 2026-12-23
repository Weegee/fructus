# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests of bench/auto_ab.py on made-up runs: the highlight limit, the blind duels and the limit check."""

from __future__ import annotations

import contextlib
import io
import json
import random
import sys
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image

HERE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(HERE))

import auto_ab  # noqa: E402


def measures(p99=0.5, clip=0.0):
    return {"de_mean": 1.0, "de_p95": 2.0, "clip_before": 0.0, "clip_after": clip, "clip_increase": clip,
            "p99": p99, "ssimulacra2": None}


def fake_run(folder: Path, n_test: int = 16) -> dict:
    pairs = {}
    for i in range(n_test):
        pid = f"test{i:02d}_normal_x"
        render = folder / "render" / pid
        render.mkdir(parents=True)
        for k, name in enumerate(auto_ab.VERSIONS):
            Image.fromarray(np.full((48, 64, 3), 40 * k + 20, np.uint8)).save(render / f"{name}.png")
        pairs[pid] = {"id": pid, "split": "test", "group": "normal", "origin": "own" if i < 11 else "free",
                      "values": {"a": {"exposure": 10}, "c": {"exposure": 0}},
                      "measures": {name: measures() for name in auto_ab.VERSIONS}}
    (folder / "metrics.json").write_text(json.dumps({"pairs": pairs}), encoding="utf-8")
    return pairs


class LimitTest(unittest.TestCase):
    def test_separable_values_give_the_middle_of_the_gap(self):
        limit, errors = auto_ab.choose_limit([0.95, 0.97, 0.99], [0.6, 0.7, 0.85])
        self.assertAlmostEqual(limit, 0.9)
        self.assertEqual(errors, 0)

    def test_overlapping_values_give_the_fewest_errors(self):
        limit, errors = auto_ab.choose_limit([0.8, 0.95, 0.97], [0.6, 0.7, 0.9])
        self.assertEqual(errors, 1)
        self.assertTrue(0.7 < limit < 0.95)

    def test_a_tie_takes_the_lower_cut(self):
        limit, errors = auto_ab.choose_limit([0.6], [0.8])
        self.assertEqual(errors, 1)
        self.assertLess(limit, 0.6)

    def test_clip_limit(self):
        self.assertEqual(auto_ab.choose_clip([0.0, 0.01]), 0.005)
        self.assertAlmostEqual(auto_ab.choose_clip([0.002, 0.03, -0.01]), 0.001)


class SheetTest(unittest.TestCase):
    def test_duels_and_key_lie_apart(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            fake_run(tmp / "run")
            argv = ["sheet", "--data", str(tmp), "--run", str(tmp / "run"), "--out", str(tmp / "blind"),
                    "--key-dir", str(tmp / "key"), "--seed", "3"]
            self.assertEqual(auto_ab.main(argv), 0)
            sheets = sorted(p.name for p in (tmp / "blind").iterdir())
            self.assertEqual(len([s for s in sheets if s.startswith("duell-")]), 32)
            self.assertFalse(any("key" in s or s.endswith(".json") for s in sheets))
            form = (tmp / "blind" / "antworten.txt").read_text(encoding="utf-8")
            self.assertEqual(len(auto_ab.read_form(form)), 32)
            self.assertEqual(form.count("( ) "), 96)
            self.assertFalse(any(name in form for name in auto_ab.VERSIONS[:2]))
            self.assertEqual(auto_ab.main(argv), 1)  # never over a form that may hold answers
            duels = json.loads((tmp / "key" / "key.json").read_text(encoding="utf-8"))["duels"]
            self.assertEqual(len({(d["id"], *d["duel"]) for d in duels.values()}), 32)
            for number, d in duels.items():
                self.assertEqual(sorted(d["labels"]), ["A", "B"])
                self.assertEqual(sorted(d["labels"].values()), sorted(d["duel"]))
                with Image.open(tmp / "blind" / f"duell-{int(number):02d}.jpg") as sheet:
                    for i, name in enumerate(d["labels"].values()):  # A is on the left
                        x = sheet.width * (1 + 2 * i) // 4
                        want = 40 * auto_ab.VERSIONS.index(name) + 20
                        self.assertAlmostEqual(sheet.getpixel((x, sheet.height // 2))[0], want, delta=2)
            self.assertEqual(auto_ab.main(argv[:-4] + ["--key-dir", str(tmp / "blind")]), 1)

    def test_a_picture_never_comes_twice_in_a_row(self):
        pids = [f"t{i}" for i in range(4)]
        duels = [("n", "o"), ("n", "p"), ("o", "p")]
        for seed in range(50):
            order = auto_ab.duel_order(pids, duels, random.Random(seed))
            self.assertEqual(sorted(order), sorted((p, d) for p in pids for d in duels))
            self.assertTrue(all(a[0] != b[0] for a, b in zip(order, order[1:])))

    def test_too_few_test_pictures(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            fake_run(tmp / "run", n_test=10)
            argv = ["sheet", "--data", str(tmp), "--run", str(tmp / "run"), "--out", str(tmp / "blind"),
                    "--key-dir", str(tmp / "key")]
            self.assertEqual(auto_ab.main(argv), 1)


class ScoreTest(unittest.TestCase):
    def score(self, answers: list[str], form_count: int | None = None) -> tuple[int, str, str]:
        """One duel per answer ("A", "B", "=" or "" for open): c is A in odd duels and B in even ones; the first half
        is c against the original, the rest c against the iPhone."""
        head, *questions = auto_ab.form_text(form_count or len(answers), "T").split("### ")
        duels = {}
        for i, answer in enumerate(answers):
            for mark in answer:
                name = auto_ab.TIE if mark == "=" else mark
                questions[i] = questions[i].replace(f"( ) {name}", f"(x) {name}")
            old = "original" if i < len(answers) // 2 else "ios"
            duels[str(i + 1)] = {"id": f"t{i}", "duel": ["c", old], "labels": dict(zip("AB", (old, "c") if i % 2 else ("c", old)))}
        with tempfile.TemporaryDirectory() as tmp:
            form = Path(tmp) / "antworten.txt"
            form.write_text("### ".join([head, *questions]), encoding="utf-8")
            (Path(tmp) / "key.json").write_text(json.dumps({"seed": 1, "duels": duels}), encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                code = auto_ab.main(["score", "--form", str(form), "--key-dir", tmp])
        return code, out.getvalue(), err.getvalue()

    def test_wins_follow_the_version_not_the_letter(self):
        code, out, err = self.score(["A", "B", "A", "A", "=", "B"] + ["B", "A", "B", "=", "=", "="])
        self.assertEqual((code, err), (0, ""))
        rows = {tuple(line.split()[:3]): line.split()[3:] for line in out.splitlines()[1:]}
        self.assertEqual(rows["c", ":", "original"], ["4", "1", "1", "0.188"])
        self.assertEqual(rows["c", ":", "ios"], ["0", "3", "3", "1.000"])

    def test_an_open_duel_gives_no_count(self):
        code, out, err = self.score(["A", "", "AB", "B"])
        self.assertEqual((code, out), (1, ""))
        self.assertIn("2 duels are open: 2, 3", err)

    def test_another_form_is_refused(self):
        code, out, err = self.score(["A", "B"], form_count=3)
        self.assertEqual((code, out), (1, ""))
        self.assertIn("different duels", err)

    def test_sign_test(self):
        self.assertEqual(auto_ab.sign_test(0, 0), 1.0)
        self.assertAlmostEqual(auto_ab.sign_test(14, 5), 0.0318, places=4)


class CheckTest(unittest.TestCase):
    PROTECT = {"clipCode": 250, "maxClipIncrease": 0.005, "p99Limit": 0.9}

    def test_limits_kept_and_broken(self):
        with tempfile.TemporaryDirectory() as tmp:
            run = fake_run(Path(tmp))
            self.assertEqual(auto_ab.broken_limits(run, self.PROTECT, "a"), [])
            first = sorted(run)[0]
            run[first]["measures"]["a"]["p99"] = 0.95
            run[sorted(run)[1]]["measures"]["a"]["clip_increase"] = 0.02
            third = run[sorted(run)[2]]
            third["values"]["a"]["exposure"] = 0
            third["measures"]["a"]["p99"] = 0.95  # exposure not raised: no limit
            self.assertEqual(len(auto_ab.broken_limits(run, self.PROTECT, "a")), 2)

    def test_the_p99_limit_of_c_compares_with_the_original(self):
        with tempfile.TemporaryDirectory() as tmp:
            run = fake_run(Path(tmp))
            first, second = (run[pid]["measures"] for pid in sorted(run)[:2])
            first["c"]["p99"] = 0.95  # brighter than the original, above the limit
            second["c"]["p99"] = second["original"]["p99"] = 0.95  # was as bright before
            self.assertEqual(len(auto_ab.broken_limits(run, self.PROTECT, "c")), 1)

    def test_check_exit_status(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            run = fake_run(tmp / "run")
            run[sorted(run)[0]]["measures"]["a"]["clip_increase"] = 0.5
            (tmp / "run" / "metrics.json").write_text(json.dumps({"pairs": run}), encoding="utf-8")
            (tmp / "results").mkdir()
            (tmp / "manifest.json").write_text("{}", encoding="utf-8")
            (tmp / "results" / "pairs.json").write_text("{}", encoding="utf-8")
            base = ["check", "--data", str(tmp), "--run", str(tmp / "run"), "--method"]
            self.assertEqual(auto_ab.main(base + ["a"]), 1)
            run[sorted(run)[0]]["measures"]["a"]["clip_increase"] = 0.0
            (tmp / "run" / "metrics.json").write_text(json.dumps({"pairs": run}), encoding="utf-8")
            self.assertEqual(auto_ab.main(base + ["a"]), 0)


class CliTest(unittest.TestCase):
    def test_usage_errors_exit_2(self):
        for argv in ([], ["--bogus"], ["check", "--method", "b"],
                     ["sheet", "--duel", "c"], ["sheet", "--duel", "c:c"]):
            with self.assertRaises(SystemExit) as cm:
                auto_ab.main(argv)
            self.assertEqual(cm.exception.code, 2)

    def test_missing_series_exits_1(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(auto_ab.main(["run", "--data", tmp, "--out", tmp]), 1)


if __name__ == "__main__":
    unittest.main()
