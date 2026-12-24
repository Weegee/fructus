# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for tools/check-release.sh, with a fake aapt2 and a fake apksigner."""

import os
import re
import shutil
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path

TOOLS = Path(__file__).resolve().parent.parent
CHECK_RELEASE = TOOLS / "check-release.sh"
CERT_FILE = TOOLS / "release-cert-sha256.txt"
ROOT = TOOLS.parent
VERSION = re.search(r"^fructus\.versionName=(\S+)", (ROOT / "gradle.properties").read_text(), re.M).group(1)


def code_of(version):
    major, minor, patch = (int(part) for part in version.split("."))
    return 2_030_000_000 + major * 1_000_000 + minor * 1_000 + patch


FINGERPRINT = CERT_FILE.read_text().split()[0]
OTHER = "00" * 32

FAKE_AAPT2 = """#!/usr/bin/env bash
case "$2" in
  badging) printf "package: name='de.wg.fructus' versionCode='%s' versionName='%s'\\n" "$FAKE_CODE" "$FAKE_VERSION" ;;
  permissions) printf 'package: de.wg.fructus\\n' ;;
esac
"""

FAKE_APKSIGNER = """#!/usr/bin/env bash
# FAKE_SIGNER: unsigned, debug, or a hex SHA-256 for the certificate.
case "$FAKE_SIGNER" in
  unsigned) exit 1 ;;
  debug) printf 'Signer #1 certificate DN: C=US, O=Android, CN=Android Debug\\nSigner #1 certificate SHA-256 digest: %s\\n' "$(printf 'ab%.0s' $(seq 32))" ;;
  *) printf 'Signer #1 certificate DN: CN=Fructus\\nSigner #1 certificate SHA-256 digest: %s\\n' "$FAKE_SIGNER" ;;
esac
"""


class CheckReleaseTest(unittest.TestCase):
    def run_check(
        self, *args, signer=FINGERPRINT.replace(":", "").lower(), version=VERSION, code=None, script=CHECK_RELEASE,
        library=b"",
    ):
        with tempfile.TemporaryDirectory() as tmp:
            tools = Path(tmp, "build-tools", "99.0.0")
            tools.mkdir(parents=True)
            for name, body in (("aapt2", FAKE_AAPT2), ("apksigner", FAKE_APKSIGNER)):
                (tools / name).write_text(body)
                (tools / name).chmod(0o755)
            apk = Path(tmp, "app.apk")
            with zipfile.ZipFile(apk, "w") as z:
                z.writestr("lib/arm64-v8a/libfructus_native.so", library)
            argv = [str(script)] + [str(apk) if a == "APK" else a for a in args]
            env = dict(
                os.environ, ANDROID_HOME=tmp, FAKE_SIGNER=signer,
                FAKE_VERSION=version, FAKE_CODE=str(code_of(version) if code is None else code),
            )
            return subprocess.run(argv, env=env, capture_output=True, text=True, check=False)

    def run_check_for(self, version, code):
        """Run a copy of the script in a tree whose gradle.properties holds this version."""
        with tempfile.TemporaryDirectory() as tmp:
            shutil.copytree(TOOLS, Path(tmp, "tools"), ignore=shutil.ignore_patterns("tests", "__pycache__"))
            Path(tmp, "gradle.properties").write_text(f"fructus.versionName={version}\n")
            return self.run_check("APK", signer=OTHER, version=version, code=code, script=Path(tmp, "tools", CHECK_RELEASE.name))

    def test_version_code_formula(self):
        for version, code in (
            ("0.3.0", 2_030_003_000),
            ("0.3.1", 2_030_003_001),
            ("1.0.0", 2_031_000_000),
            ("12.345.678", 2_042_345_678),
            ("0.999.999", 2_030_999_999),
            ("70.0.0", 2_100_000_000),
        ):
            with self.subTest(version=version):
                done = self.run_check_for(version, code)
                self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
                self.assertIn(f"version {version}, code {code}", done.stdout)

    def test_version_code_is_above_the_last_date_based_release(self):
        done = self.run_check_for("0.3.0", 2026121601)
        self.assertEqual(done.returncode, 1)
        self.assertIn("code 2030003000", done.stdout)

    def test_versions_without_a_version_code_are_refused(self):
        for version in (
            "20261216.01", "0.3", "0.3.0.1", "v0.3.0", "0.3.0-rc1", "0.3.0+5", "0.03.0", "00.3.0",
            "0.1000.0", "0.0.1000", "70.0.1", "71.0.0", "1000.0.0", "",
        ):
            with self.subTest(version=version):
                done = self.run_check_for(version, 0)
                self.assertEqual(done.returncode, 1)
                self.assertIn("gives no versionCode", done.stderr)
                self.assertIn("for example 0.3.0", done.stderr)

    def test_the_tracked_fingerprint_is_a_sha256(self):
        self.assertRegex(FINGERPRINT, r"^([0-9A-F]{2}:){31}[0-9A-F]{2}$")

    def test_any_real_key_passes_without_a_fingerprint_file(self):
        done = self.run_check("APK", signer=OTHER)
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
        self.assertIn(OTHER, done.stdout)

    def test_matching_fingerprint_passes(self):
        done = self.run_check("--cert-sha256", str(CERT_FILE), "APK")
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
        self.assertIn("release certificate", done.stdout)

    def test_other_fingerprint_fails(self):
        done = self.run_check("--cert-sha256", str(CERT_FILE), "APK", signer=OTHER)
        self.assertEqual(done.returncode, 1)
        self.assertIn("FAIL  certificate SHA-256", done.stdout)
        self.assertIn("wrong keystore", done.stdout)

    def test_debug_key_fails_with_a_fingerprint_file(self):
        done = self.run_check("--cert-sha256", str(CERT_FILE), "APK", signer="debug")
        self.assertEqual(done.returncode, 1)
        self.assertIn("debug key", done.stdout)

    def test_unsigned_fails(self):
        done = self.run_check("--cert-sha256", str(CERT_FILE), "APK", signer="unsigned")
        self.assertEqual(done.returncode, 1)
        self.assertIn("not signed", done.stdout)

    def test_debug_key_mode_still_accepts_the_debug_key(self):
        done = self.run_check("--debug-key", "APK", signer="debug")
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)

    def test_debug_key_without_the_option_fails(self):
        done = self.run_check("APK", signer="debug")
        self.assertEqual(done.returncode, 1)

    def test_wrong_version_fails(self):
        done = self.run_check("--cert-sha256", str(CERT_FILE), "APK", version="0.0.1")
        self.assertEqual(done.returncode, 1)
        self.assertIn(f"not version {VERSION}", done.stdout)

    def test_a_library_with_debug_data_fails(self):
        done = self.run_check("APK", library=b"\x7fELF\0.text\0" + b"\0" * 200_000 + b".debug_info\0.debug_line\0")
        self.assertEqual(done.returncode, 1)
        self.assertIn("FAIL  debug data in libfructus_native.so", done.stdout)
        self.assertIn("setup-android-sdk.sh", done.stdout)

    def test_a_stripped_library_passes(self):
        done = self.run_check("APK", library=b"\x7fELF\0.text\0.debug_frame\0")
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
        self.assertIn("PASS  no debug data", done.stdout)

    def test_the_two_modes_exclude_each_other(self):
        done = self.run_check("--debug-key", "--cert-sha256", str(CERT_FILE), "APK")
        self.assertEqual(done.returncode, 2)
        self.assertIn("exclude each other", done.stderr)

    def test_missing_fingerprint_file_is_an_error(self):
        done = self.run_check("--cert-sha256", "/nonexistent/fp.txt", "APK")
        self.assertEqual(done.returncode, 1)
        self.assertIn("not found", done.stderr)

    def test_a_file_without_a_fingerprint_is_an_error(self):
        with tempfile.NamedTemporaryFile("w", suffix=".txt") as bad:
            bad.write("not a fingerprint\n")
            bad.flush()
            done = self.run_check("--cert-sha256", bad.name, "APK")
        self.assertEqual(done.returncode, 1)
        self.assertIn("64 hex digits", done.stderr)

    def test_option_without_a_value_is_a_usage_error(self):
        done = self.run_check("APK", "--cert-sha256")
        self.assertEqual(done.returncode, 2)
        self.assertIn("Usage:", done.stderr)

    def test_help_goes_to_stdout(self):
        done = self.run_check("--help")
        self.assertEqual(done.returncode, 0)
        self.assertIn("--cert-sha256", done.stdout)


if __name__ == "__main__":
    unittest.main()
