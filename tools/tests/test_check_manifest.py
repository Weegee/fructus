# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for tools/check-manifest.sh, with a fake aapt2."""

import os
import subprocess
import tempfile
import unittest
from pathlib import Path

CHECK_MANIFEST = Path(__file__).resolve().parent.parent / "check-manifest.sh"

FAKE_AAPT2 = """#!/usr/bin/env bash
# Fake aapt2: FAKE_AAPT2 picks what "dump permissions" does.
case "$FAKE_AAPT2" in
  fail) exit 1 ;;
  internet) printf "uses-permission: name='android.permission.INTERNET'\\n" ;;
  clean) printf 'package: de.wg.fructus\\n' ;;
esac
exit 0
"""


class CheckManifestTest(unittest.TestCase):
    def run_check(self, *args, aapt2="clean"):
        with tempfile.TemporaryDirectory() as tmp:
            tools = Path(tmp, "build-tools", "99.0.0")
            tools.mkdir(parents=True)
            fake = tools / "aapt2"
            fake.write_text(FAKE_AAPT2)
            fake.chmod(0o755)
            apk = Path(tmp, "app.apk")
            apk.write_bytes(b"")
            argv = [str(CHECK_MANIFEST)] + [str(apk) if a == "APK" else a for a in args]
            env = dict(os.environ, ANDROID_HOME=tmp, FAKE_AAPT2=aapt2)
            return subprocess.run(argv, env=env, capture_output=True, text=True, check=False)

    def test_fails_when_aapt2_fails(self):
        done = self.run_check("APK", aapt2="fail")
        self.assertEqual(done.returncode, 1)
        self.assertIn("error", done.stderr)
        self.assertNotIn("no network or storage permission", done.stdout)

    def test_fails_on_a_network_permission(self):
        done = self.run_check("APK", aapt2="internet")
        self.assertEqual(done.returncode, 1)
        self.assertIn("INTERNET", done.stderr)

    def test_passes_without_forbidden_permissions(self):
        done = self.run_check("APK")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("no network or storage permission", done.stdout)

    def test_no_argument_is_a_usage_error(self):
        done = self.run_check()
        self.assertEqual(done.returncode, 2)
        self.assertIn("Usage:", done.stderr)
        self.assertEqual(done.stdout, "")

    def test_help_goes_to_stdout(self):
        done = self.run_check("--help")
        self.assertEqual(done.returncode, 0)
        self.assertIn("Usage:", done.stdout)


if __name__ == "__main__":
    unittest.main()
