# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for the clip and recheck commands of tools/probe.sh, with a fake adb."""

import os
import subprocess
import tempfile
import unittest
from pathlib import Path

PROBE_SH = Path(__file__).resolve().parent.parent / "probe.sh"

FAKE_ADB = """#!/usr/bin/env bash
# Fake adb: FAKE_DIR/results is the phone's results file; FAKE_WRITE is the line a started task appends.
case "$1" in
  devices) printf 'List of devices attached\\nSERIAL\\tdevice\\n' ;;
  exec-out) cat "$FAKE_DIR/results" 2>/dev/null ;;
  shell)
    if [ "$2" = am ] && [ -n "${FAKE_WRITE:-}" ]; then printf '%s\\n' "$FAKE_WRITE" >> "$FAKE_DIR/results"; fi ;;
esac
exit 0
"""


def result(point, outcome):
    return '{"point":"%s","outcome":"%s","time":"t","detail":{},"note":null}' % (point, outcome)


class ProbeShTest(unittest.TestCase):
    def run_probe(self, command, existing=(), write=""):
        with tempfile.TemporaryDirectory() as tmp:
            adb = Path(tmp, "adb")
            adb.write_text(FAKE_ADB)
            adb.chmod(0o755)
            Path(tmp, "results").write_text("".join(line + "\n" for line in existing))
            env = dict(os.environ, ADB=str(adb), FAKE_DIR=tmp, FAKE_WRITE=write, PROBE_WAIT="2")
            return subprocess.run([str(PROBE_SH), command], env=env, capture_output=True, text=True, check=False)

    def test_clip_succeeds_with_new_line(self):
        old = result("P14-clip-set", "VERIFIED")
        done = self.run_probe("clip", [old], write=old)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("test image is on the clipboard", done.stdout)

    def test_clip_fails_without_new_line(self):
        done = self.run_probe("clip", [result("P14-clip-set", "VERIFIED")])
        self.assertEqual(done.returncode, 1)
        self.assertNotIn("on the clipboard", done.stdout)
        self.assertIn("no new P14-clip-set line", done.stderr)

    def test_clip_fails_when_probe_reports_refuted(self):
        done = self.run_probe("clip", write=result("P14-clip-set", "REFUTED"))
        self.assertEqual(done.returncode, 1)
        self.assertIn("REFUTED", done.stderr)

    def test_recheck_reports_outcome(self):
        done = self.run_probe("recheck", write=result("P09-recheck", "BLOCKED"))
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("P09-recheck: BLOCKED", done.stdout)

    def test_recheck_fails_without_new_line(self):
        done = self.run_probe("recheck")
        self.assertEqual(done.returncode, 1)
        self.assertIn("no new P09-recheck line", done.stderr)


if __name__ == "__main__":
    unittest.main()
