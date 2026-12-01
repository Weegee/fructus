# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for tools/probe_report.py."""

import contextlib
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import probe_report  # noqa: E402


def line(point, outcome, time, detail=None, note=None):
    return json.dumps({"point": point, "outcome": outcome, "time": time, "detail": detail or {}, "note": note})


class ProbeReportTest(unittest.TestCase):
    def run_main(self, argv):
        with contextlib.redirect_stderr(io.StringIO()):
            return probe_report.main(argv)

    def test_report(self):
        with tempfile.TemporaryDirectory() as tmp:
            results = Path(tmp, "results.jsonl")
            results.write_text("\n".join([
                line("P00", "VERIFIED", "2026-11-30T10:00:00+01:00",
                     {"version": "fructus-native 1", "model": "Pixel 8 Pro", "sdk": 37, "build_id": "TEST.1"}),
                line("P06", "REFUTED", "2026-11-30T10:01:00+01:00", {"fbo_complete": False}),
                line("P03", "BLOCKED", "2026-11-30T10:02:00+01:00", note="no camera image on the phone"),
                line("P09-received", "VERIFIED", "2026-11-30T10:03:00+01:00"),
                "",
                line("P09-recheck", "VERIFIED", "2026-11-30T10:04:00+01:00", {"bytes": 16}),
            ]) + "\n")
            out = Path(tmp, "report.md")
            evidence = Path(tmp, "evidence.jsonl")
            code = self.run_main([str(results), "--out", str(out), "--evidence", str(evidence)])
            self.assertEqual(code, 0)
            text = out.read_text()
            rows = {r.split("|")[1].strip(): r for r in text.splitlines() if r.startswith("| ") and "---" not in r}
            self.assertIn("REFUTED", rows["10.4-2"])
            self.assertIn("UNVERIFIED (BLOCKED:", rows["M1-GAINMAP"])
            self.assertIn("| VERIFIED |", rows["10.4-5"])
            self.assertIn("VERIFIED (measured in M3: see measurements-results.md)", rows["10.4-10"])
            self.assertIn("VERIFIED (measured in M3b: see legal-assessment.md)", rows["10.4-12"])
            self.assertIn("Result: 4 of 22 points verified, 1 refuted, 17 open.", text)
            self.assertIn("Measured on Pixel 8 Pro, API 37, build TEST.1, 2026-11-30.", text)
            self.assertEqual(len(rows) - 1, 22)
            self.assertEqual(len(evidence.read_text().splitlines()), 5)

    def test_keeps_evidence_lines_without_doubling(self):
        with tempfile.TemporaryDirectory() as tmp:
            evidence = Path(tmp, "evidence.jsonl")
            render = line("P16", "VERIFIED", "2026-11-30T09:00:00+01:00")
            evidence.write_text(render + "\n")
            results = Path(tmp, "results.jsonl")
            results.write_text(line("P06", "REFUTED", "2026-11-30T10:01:00+01:00") + "\n")
            out = Path(tmp, "report.md")
            for inputs in ([results], [evidence, results]):
                argv = [*map(str, inputs), "--out", str(out), "--evidence", str(evidence)]
                self.assertEqual(self.run_main(argv), 0)
                kept = evidence.read_text().splitlines()
                self.assertEqual(len(kept), 2)
                self.assertEqual(kept[0], render)

    def test_keeps_acceptance_section(self):
        with tempfile.TemporaryDirectory() as tmp:
            results = Path(tmp, "results.jsonl")
            results.write_text(line("P14-clip-set", "VERIFIED", "2026-11-30T10:00:00+01:00") + "\n")
            out = Path(tmp, "report.md")
            out.write_text("# Old\n\n## Acceptance test\n\nWhatsApp: works.\n\n## Open points\n\n- old\n")
            argv = [str(results), "--out", str(out), "--evidence", str(Path(tmp, "e.jsonl"))]
            self.assertEqual(self.run_main(argv), 0)
            self.assertEqual(self.run_main(argv), 0)
            text = out.read_text()
            self.assertEqual(text.count("## Acceptance test\n\nWhatsApp: works.\n\n## Open points"), 1)
            self.assertNotIn("- old", text)
            self.assertIn("| VERIFIED (per app: see Acceptance test) |", text)
            self.assertIn("10.4-4: SKIP: left out in the acceptance test", text)
            self.assertIn("Result: 3 of 22 points verified", text)

    def test_left_out_point_measured_by_hand(self):
        with tempfile.TemporaryDirectory() as tmp:
            results = Path(tmp, "results.jsonl")
            results.write_text(line("P14-clip-set", "VERIFIED", "2026-11-30T10:00:00+01:00") + "\n")
            out = Path(tmp, "report.md")
            out.write_text("# Old\n\n## Acceptance test\n\n- 10.4-4: Ente hands over a still JPEG.\n\n## Open points\n")
            argv = [str(results), "--out", str(out), "--evidence", str(Path(tmp, "e.jsonl"))]
            self.assertEqual(self.run_main(argv), 0)
            text = out.read_text()
            self.assertIn("| VERIFIED (by hand: see Acceptance test) |", text)
            self.assertNotIn("10.4-4: SKIP", text)

    def test_broken_line(self):
        with tempfile.TemporaryDirectory() as tmp:
            results = Path(tmp, "results.jsonl")
            results.write_text(line("P00", "VERIFIED", "2026-11-30T10:00:00+01:00") + "\n{broken\n")
            code = self.run_main([str(results), "--out", str(Path(tmp, "r.md")), "--evidence", str(Path(tmp, "e.jsonl"))])
            self.assertEqual(code, 1)

    def test_missing_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            code = self.run_main([str(Path(tmp, "none.jsonl")), "--out", str(Path(tmp, "r.md")),
                                  "--evidence", str(Path(tmp, "e.jsonl"))])
            self.assertEqual(code, 1)


if __name__ == "__main__":
    unittest.main()
