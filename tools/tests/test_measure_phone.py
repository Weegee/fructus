# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for tools/measure-phone.py: the parsers on made-up phone output, and what it refuses to touch."""

import contextlib
import importlib.util
import io
import os
import unittest
from pathlib import Path
from unittest import mock

SCRIPT = Path(__file__).resolve().parent.parent / "measure-phone.py"
spec = importlib.util.spec_from_file_location("measure_phone", SCRIPT)
mp = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mp)

LOG = """--------- beginning of main
      1766577000.120  4242  4260 D FructusPerf: surface render=7.5 ms passes drawn=4 cached=9
      1766577000.130  4242  4242 D FructusPerf: update latency=9.0 ms
      1766577000.300  4242  4260 D FructusPerf: preview render=6.0 ms copy=2.5 ms passes drawn=5 cached=8
      1766577001.000  4242  4242 D FructusPerf: frames=120 median=4.0 ms p90=6.0 ms janky=0 (over 8.3 ms)
"""


def node(package=mp.APP, name="", text="", bounds="[0,100][200,300]"):
    return f'<node text="{text}" resource-id="{name}" package="{package}" content-desc="" bounds="{bounds}" />'


class Fake(mp.Phone):
    """A phone that answers from a table; the first key found in the command counts."""

    def __init__(self, answers):
        super().__init__(pause=0)
        self.serial = "fake"
        self.answers = answers
        self.sent = []

    def choose(self):
        pass

    def shell(self, command):
        self.sent.append(command)
        return next((answer for key, answer in self.answers.items() if key in command), "")


class Parsers(unittest.TestCase):
    def test_devices(self):
        text = "List of devices attached\nAAA\tdevice\nBBB\tunauthorized\n\n"
        self.assertEqual(mp.devices(text), ["AAA"])

    def test_renders(self):
        first, second = mp.renders(LOG)
        self.assertEqual((first["at"], first["ms"], first["passes"], first["bitmap"]), (1766577000.12, 7.5, 4.0, 0.0))
        self.assertEqual((second["ms"], second["bitmap"]), (8.5, 1.0))
        self.assertEqual(mp.latencies(LOG), [9.0])

    def test_rails(self):
        text = "x energy meter y\n  VSYS_A 1.5 mWs\n  S2S_B 2 mWs\nEnd of PowerStats\n  LATER 9 mWs\n"
        self.assertEqual(mp.rails_mws(text), {"VSYS_A": 1.5, "S2S_B": 2.0})
        self.assertEqual(mp.rails_mws("Permission denied"), {})
        self.assertIsNone(mp.Measurement.spent({}, {}))

    def test_total_time(self):
        self.assertEqual(mp.total_time("LaunchState: COLD\nTotalTime: 412\n"), 412)
        self.assertIsNone(mp.total_time("LaunchState: HOT\nTotalTime: 40\n"))

    def test_small_ones(self):
        self.assertEqual(mp.frames("Total frames rendered: 600\nJanky frames: 3 (0.50%)\n"), (600, 3))
        self.assertEqual(mp.battery_tenths("  temperature: 312\n"), 312)
        self.assertEqual(mp.cpu_ms("120 30\n"), 1500)
        self.assertIsNone(mp.cpu_ms("cut: no such file"))

    def test_place_takes_only_the_editor(self):
        self.assertIsNone(mp.place(node("com.other", "slider"), "slider"))
        self.assertEqual(mp.place(node(name="slider"), "slider"), (0, 100, 200, 300))

    def test_place_in_the_row(self):
        xml = node(text="Vignette", bounds="[0,900][200,950]") + node(text="Vignette", bounds="[500,140][600,180]")
        self.assertEqual(mp.place(xml, "Vignette", row=(100, 300)), (500, 140, 600, 180))


class Safety(unittest.TestCase):
    def run_main(self, phone, *arguments):
        out, err = io.StringIO(), io.StringIO()
        with mock.patch.object(mp, "Phone", return_value=phone), contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = mp.main(list(arguments))
        return code, out.getvalue(), err.getvalue()

    def test_locked_phone_is_left_alone(self):
        phone = Fake({"pm path": "package:/x", "isKeyguardShowing": "isKeyguardShowing=true"})
        code, _, err = self.run_main(phone, "start")
        self.assertEqual(code, 3)
        self.assertIn("locked", err)
        self.assertFalse([command for command in phone.sent if command.startswith(("am ", "input ", "setprop "))])

    def test_missing_app(self):
        self.assertEqual(self.run_main(Fake({}), "start")[0], 3)

    def test_nothing_is_touched_when_another_app_is_in_front(self):
        phone = Fake({"mCurrentFocus": "mCurrentFocus=Window{1 u0 com.other/.Main}"})
        with self.assertRaises(mp.Blocked):
            mp.Measurement(phone, 3).tap((0, 0, 10, 10))
        self.assertFalse([command for command in phone.sent if command.startswith("input ")])

    def test_warm_phone(self):
        phone = Fake({"dumpsys battery": "  temperature: 400"})
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(mp.Blocked):
            mp.Measurement(phone, 3).cool()

    def test_start_passes_and_cleans_up(self):
        phone = Fake({"pm path": "package:/x", "am start -W": "LaunchState: COLD\nTotalTime: 500\n"})
        code, out, _ = self.run_main(phone, "start", "--repeat", "3")
        self.assertEqual(code, 0)
        self.assertIn("500 ms", out)
        self.assertIn("setprop log.tag.FructusPerf ''", phone.sent[-1])

    def test_several_devices_need_a_name(self):
        phone = mp.Phone()
        with mock.patch.object(phone, "adb", return_value="List\nA\tdevice\nB\tdevice\n"), \
                mock.patch.dict(os.environ, clear=True), self.assertRaises(mp.Blocked):
            phone.choose()

    def test_dry_run_sends_nothing_and_never_harms(self):
        out = io.StringIO()
        with mock.patch.object(mp.subprocess, "run", side_effect=AssertionError("sent")), \
                contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(mp.main(["--dry-run"]), 0)
        for word in ("uninstall", "pm clear", "reboot", "stayon", "logcat -c", "screencap"):
            self.assertNotIn(word, out.getvalue())
        # The release beside it is never opened: only the .dev build.
        self.assertNotRegex(out.getvalue(), r"-n de\.wg\.fructus/")

    def test_wrong_usage(self):
        for arguments in (["wrong"], ["--repeat", "2"]):
            with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as end:
                mp.main(arguments)
            self.assertEqual(end.exception.code, 2)


if __name__ == "__main__":
    unittest.main()
