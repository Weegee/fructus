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

    def test_no_command_is_a_usage_error(self):
        done = subprocess.run([str(PROBE_SH)], env=dict(os.environ, ADB="/bin/false"),
                              capture_output=True, text=True, check=False)
        self.assertEqual(done.returncode, 2)
        self.assertEqual(done.stdout, "")
        self.assertIn("no command given", done.stderr)



FAKE_RENDER_ADB = """#!/usr/bin/env bash
# Fake adb for probe-render.sh: the phone's clock and one result line in the log.
case "$*" in
  "shell date +%s") echo 1000 ;;
  logcat*) printf '%s\\n' "$FAKE_LINE" ;;
esac
exit 0
"""


class ProbeRenderTest(unittest.TestCase):
    def run_render(self, gradle_exit):
        with tempfile.TemporaryDirectory() as tmp:
            sdk = Path(tmp, "sdk", "platform-tools")
            sdk.mkdir(parents=True)
            adb = sdk / "adb"
            adb.write_text(FAKE_RENDER_ADB)
            adb.chmod(0o755)
            gradlew = Path(tmp, "gradlew")
            gradlew.write_text("#!/bin/sh\nexit %d\n" % gradle_exit)
            gradlew.chmod(0o755)
            tools = Path(tmp, "tools")
            tools.mkdir()
            (tools / "probe_report.py").write_text((PROBE_SH.parent / "probe_report.py").read_text())
            Path(tmp, "docs", "development").mkdir(parents=True)
            env = dict(os.environ, ANDROID_HOME=str(Path(tmp, "sdk")),
                       FAKE_LINE=result("P16", "VERIFIED"))
            done = subprocess.run([str(PROBE_SH.parent / "probe-render.sh")], cwd=tmp, env=env,
                                  capture_output=True, text=True, check=False)
            wrote = Path(tmp, "docs", "development", "device-probe.md").is_file()
            return done, wrote

    def test_succeeds_when_gradle_passes(self):
        done, wrote = self.run_render(0)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertTrue(wrote)

    def test_fails_when_gradle_fails_but_still_writes_report(self):
        done, wrote = self.run_render(1)
        self.assertEqual(done.returncode, 1)
        self.assertTrue(wrote)
        self.assertIn("device tests failed", done.stderr)

if __name__ == "__main__":
    unittest.main()
