# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for tools/measure-phone.py: the parsers on made-up phone output, and what it refuses to touch."""

import contextlib
import importlib.util
import io
import itertools
import os
import re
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


def screen(*texts, package=mp.APP):
    return "".join(node(package, text=text) for text in texts)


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

    def test_decimal_comma_of_older_builds(self):
        comma = LOG.replace("7.5 ms", "7,5 ms").replace("6.0 ms copy=2.5", "6,0 ms copy=2,5").replace("9.0 ms", "9,0 ms")
        self.assertEqual(mp.renders(comma), mp.renders(LOG))
        self.assertEqual(mp.latencies(comma), [9.0])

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


CALCULATING = screen("Save and share", "Format and size", "JPEG · Optimal · calculating size…")
SHEET = screen("Save and share", "Format and size", "JPEG · Optimal · 5.1&#160;MB · Location removed")
CHOOSING = screen("Format and size", "JPEG like the original · 9 MB", "Looks like before · 5.1 MB",
                  "May cost fine detail · calculating size…")
CHOSEN = screen("Format and size", "JPEG like the original · 9 MB", "Looks like before · 5.1 MB",
                "May cost fine detail · 2.0 MB at quality 85")


class Sheet(unittest.TestCase):
    def test_sizes_of_the_sheet(self):
        self.assertEqual(mp.export_state(CALCULATING, "sheet"), "calculating")
        self.assertEqual(mp.export_state(SHEET, "sheet"), "shown")
        german = screen("Format und Größe", "JPEG · Optimal · 5,1\u00a0MB")
        self.assertEqual(mp.export_state(german, "sheet"), "shown")
        failed = screen("Format and size", "Couldn&apos;t create the image. Close this view and try again.")
        self.assertEqual(mp.export_state(failed, "sheet"), "failed")

    def test_both_choices_need_a_size(self):
        self.assertEqual(mp.export_state(CHOOSING, "choices"), "calculating")
        self.assertEqual(mp.export_state(CHOSEN, "choices"), "shown")
        german = screen("Sieht aus wie vorher · 5,1 MB", "Kann feine Details kosten · Größe wird berechnet …")
        self.assertEqual(mp.export_state(german, "choices"), "calculating")

    def test_another_page_or_app_says_nothing(self):
        self.assertEqual(mp.export_state("", "sheet"), "")
        self.assertEqual(mp.export_state(SHEET, "choices"), "")
        self.assertEqual(mp.export_state(CHOSEN, "sheet"), "")
        self.assertEqual(mp.export_state(screen("Format and size", "JPEG · Optimal · 5 MB", package="com.other"), "sheet"), "")

    def test_the_words_are_those_of_the_app(self):
        res = SCRIPT.parent.parent / "app/src/main/res"
        for index, folder in enumerate(("values", "values-de")):
            xml = (res / folder / "strings.xml").read_text(encoding="utf-8")
            strings = {name: text.replace("\\'", "'") for name, text in re.findall(r'<string name="(\w+)">(.*?)</string>', xml)}
            self.assertEqual(mp.FORMAT_ROW[index], strings["export_format_row"])
            self.assertEqual([pair[index] for pair in mp.CHOICES],
                             [strings["format_optimal_detail"], strings["format_smaller_detail"]])
            self.assertTrue(strings["export_size_calculating"].startswith(mp.CALCULATING[index]))
            for name in ("line", "memory", "space", "large", "source"):
                self.assertTrue(strings[f"export_failed_{name}"].startswith(mp.EXPORT_FAILED), name)


class Exporting(Fake):
    """Answers each screen dump and each reading of the processor time with the next of a list; the last one stays."""

    def __init__(self, screens, ticks):
        super().__init__({})
        self.screens, self.ticks = list(screens), list(ticks)

    def shell(self, command):
        self.sent.append(command)
        for key, answers in (("uiautomator", self.screens), ("/proc/", self.ticks)):
            if key in command:
                return answers.pop(0) if len(answers) > 1 else answers[0]
        return f" {mp.APP}/" if "mCurrentFocus" in command else ""


class Export(unittest.TestCase):
    def measure(self, screens, ticks):
        measurement = mp.Measurement(Exporting(screens, ticks), 3)
        quiet = {name: mock.DEFAULT for name in ("cool", "open", "opened", "tool", "tap")}
        clock = itertools.count(step=10)
        with mock.patch.multiple(measurement, find=mock.Mock(return_value=(0, 0, 10, 10)), **quiet), \
                mock.patch.object(mp.time, "monotonic", lambda: next(clock)), \
                contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            measurement.export()
        return measurement.results["export"]

    def test_waits_for_the_sizes(self):
        # A rest before the size is there does not count, nor an empty dump (the progress bar keeps moving).
        screens = ["", CALCULATING, CALCULATING, SHEET, SHEET, CHOOSING, CHOOSING, CHOSEN] * 2
        result = self.measure(screens, ["100 0", "150 0", "150 0", "200 0"] * 2)
        self.assertEqual(result["verdict"], "PASS")
        row = result["pictures"]["50mp.jpg"]
        self.assertEqual((row["first_cpu_s"], row["again_cpu_s"]), (0.5, 0.5))
        self.assertEqual((row["first_wall_s"], row["again_wall_s"]), (40, 40))

    def test_over_the_limit(self):
        result = self.measure([SHEET, CHOSEN] * 2, ["0 0", "100 0", "100 0", "380 0"] * 2)
        self.assertEqual(result["verdict"], "FAIL")
        self.assertIn("2.8 s", result["text"])

    def test_a_size_that_never_shows_is_no_pass(self):
        result = self.measure([CALCULATING], ["100 0"])
        self.assertEqual(result["verdict"], "SKIP")
        self.assertIn("still being calculated after 90 s", result["text"])
        self.assertEqual(result["pictures"], {})

    def test_an_unreadable_screen_is_no_pass(self):
        result = self.measure([""], ["100 0"])
        self.assertEqual(result["verdict"], "SKIP")
        self.assertIn("did not show within 90 s", result["text"])

    def test_one_picture_missing_is_no_pass(self):
        result = self.measure([SHEET, CHOSEN, CALCULATING], ["100 0"])
        self.assertEqual(result["verdict"], "SKIP")
        self.assertEqual(list(result["pictures"]), ["12mp.jpg"])
        self.assertIn("50mp.jpg not measured", result["text"])

    def test_unreadable_processor_time(self):
        result = self.measure([SHEET, CHOSEN] * 2, ["cut: no such file"])
        self.assertEqual(result["verdict"], "SKIP")
        self.assertIn("processor times", result["text"])

    def test_a_failed_export_fails(self):
        failed = screen("Format and size", "Not enough memory to save this photo. Close other apps and try again.")
        result = self.measure([failed], ["100 0"])
        self.assertEqual(result["verdict"], "FAIL")
        self.assertIn("could not make the export", result["text"])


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
