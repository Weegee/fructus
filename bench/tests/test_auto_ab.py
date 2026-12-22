# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests of bench/auto_ab.py on made-up runs: the highlight limit, the blind sheets and the limit check."""

from __future__ import annotations

import contextlib
import io
import json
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
    def test_sheets_and_key_lie_apart(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            fake_run(tmp / "run")
            argv = ["sheet", "--data", str(tmp), "--run", str(tmp / "run"), "--out", str(tmp / "blind"),
                    "--key-dir", str(tmp / "key"), "--seed", "3"]
            self.assertEqual(auto_ab.main(argv), 0)
            sheets = sorted(p.name for p in (tmp / "blind").iterdir())
            self.assertEqual(len([s for s in sheets if s.startswith("bild-")]), 16)
            self.assertIn("uebersicht.jpg", sheets)
            form = (tmp / "blind" / "antworten.txt").read_text(encoding="utf-8")
            self.assertEqual(len(auto_ab.read_form(form)), 32)
            self.assertEqual(form.count("[ ] keines"), 32)
            self.assertEqual(auto_ab.main(argv), 1)  # never over a form that may hold answers
            self.assertFalse(any("key" in s or s.endswith(".json") for s in sheets))
            self.assertLessEqual((tmp / "blind" / "uebersicht.jpg").stat().st_size, auto_ab.OVERVIEW_BYTES)
            key = json.loads((tmp / "key" / "key.json").read_text(encoding="utf-8"))
            for entry in key["sheets"].values():
                self.assertEqual(sorted(entry["labels"]), list(auto_ab.LABELS[:len(auto_ab.VERSIONS)]))
                self.assertEqual(sorted(entry["labels"].values()), sorted(auto_ab.VERSIONS))
                self.assertIn(entry["origin"], ("own", "free"))
            self.assertEqual(auto_ab.main(argv[:-4] + ["--key-dir", str(tmp / "blind")]), 1)

    def test_too_few_test_pictures(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            fake_run(tmp / "run", n_test=10)
            argv = ["sheet", "--data", str(tmp), "--run", str(tmp / "run"), "--out", str(tmp / "blind"),
                    "--key-dir", str(tmp / "key")]
            self.assertEqual(auto_ab.main(argv), 1)


class ScoreTest(unittest.TestCase):
    LABELS = {"W": "a", "X": "c", "Y": "original", "Z": "ios"}

    def score(self, favourites: list[str], bright: list[str]) -> tuple[int, str, str]:
        """One sheet per entry, each a version, "none", "" (open) or a mark in the words of the form."""
        letters = {name: lab for lab, name in self.LABELS.items()} | {"none": "keines"}
        text = auto_ab.form_text(len(favourites))
        head, *questions = text.split("### ")
        wanted = [m for pair in zip(favourites, bright) for m in pair]
        for i, names in enumerate(wanted):
            for name in names.split():
                questions[i] = questions[i].replace(f"[ ] {letters[name]}", f"[x] {letters[name]}")
        with tempfile.TemporaryDirectory() as tmp:
            form = Path(tmp) / "antworten.txt"
            form.write_text("### ".join([head, *questions]), encoding="utf-8")
            sheets = {str(n): {"id": f"t{n}", "origin": "own" if n <= 11 else "free", "labels": self.LABELS}
                      for n in range(1, len(favourites) + 1)}
            (Path(tmp) / "key.json").write_text(json.dumps({"seed": 1, "sheets": sheets}), encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                code = auto_ab.main(["score", "--form", str(form), "--key-dir", tmp])
        return code, out.getvalue(), err.getvalue()

    def test_the_three_verdicts(self):
        dim = ["none"] * 24
        for favourites, bright, want in (
                (["c"] * 7 + ["ios"] * 7 + ["none"] * 10, ["c"] * 2 + ["none"] * 22, "C wins"),
                (["c ios"] * 7 + ["none"] * 17, dim, "C wins"),
                (["c"] * 7 + ["ios"] * 8 + ["none"] * 9, dim, "C beats A but not the iPhone; the owner decides"),
                (["c"] * 6 + ["none"] * 18, dim, "C does not win; no release"),
                (["c"] * 20 + ["none"] * 4, ["c"] * 3 + ["none"] * 21, "C does not win; no release")):
            code, out, err = self.score(favourites, bright)
            self.assertEqual((code, out.splitlines()[-1], err), (0, want, ""))

    def test_the_counts_are_split_by_origin(self):
        _, out, _ = self.score(["c"] * 12 + ["none"] * 12, ["ios"] * 10 + ["none"] * 14)
        rows = {line.split()[0]: line.split()[1:] for line in out.splitlines() if line and line[0] != " "}
        self.assertEqual(rows["c"], ["12", "0", "11", "0", "1", "0"])
        self.assertEqual(rows["ios"], ["0", "10", "0", "10", "0", "0"])
        self.assertEqual(rows["no"], ["favourite", "12", "0", "12"])

    def test_an_open_question_gives_no_verdict(self):
        code, out, err = self.score(["c"] * 22 + ["", "c none"], [""] + ["none"] * 23)
        self.assertEqual((code, out), (1, ""))
        self.assertIn("3 questions are open: 1 (too bright), 23, 24", err)

    def test_another_number_of_sheets_gives_the_table_only(self):
        code, out, err = self.score(["c"] * 16, ["none"] * 16)
        self.assertEqual(code, 1)
        self.assertNotIn("C wins", out)
        self.assertIn("the rule needs 24 sheets, this form has 16", err)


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
        for argv in ([], ["--bogus"], ["check", "--method", "b"]):
            with self.assertRaises(SystemExit) as cm:
                auto_ab.main(argv)
            self.assertEqual(cm.exception.code, 2)

    def test_missing_series_exits_1(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(auto_ab.main(["run", "--data", tmp, "--out", tmp]), 1)


if __name__ == "__main__":
    unittest.main()
