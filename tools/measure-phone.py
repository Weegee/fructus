#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Measure on the connected phone what a computer cannot tell: how fast Fructus starts, follows a slider and exports,
and what the open editor costs without a touch.

Drives only the build beside the release (de.wg.fructus.dev), so the draft of the release stays, and opens only
synthetic pictures. Installs, clears and uninstalls nothing. What the numbers decide: docs/development/measure-phone.md.
"""
from __future__ import annotations

import argparse
import html
import json
import os
import re
import statistics
import subprocess
import sys
import time
from pathlib import Path

APP = "de.wg.fructus.dev"
ACTIVITY = f"{APP}/de.wg.fructus.MainActivity"
PICTURES = "de.wg.fructus.framegate"
RAILS = "dumpsys android.hardware.power.stats.IPowerStats/default"
SCREEN = "/data/local/tmp/fructus-screen.xml"
PARTS = ("start", "open", "slider", "idle", "export", "back")
#: Limits that decide; docs/development/measure-phone.md says what follows from each.
START_MS = 700
OPEN_MS = 1500
RENDER_MS = 33.0
IDLE_FRAMES = 5
IDLE_MW = 50.0
EXPORT_AGAIN_S = 1.0
BACK_MS = 700
WARM_TENTHS = 380
COOL_MINUTES = 10
IDLE_SECONDS = 60
TICK_MS = 10
#: How long the export sheet may say "calculating size" before the picture counts as not measured; over 35 s was seen
#: right after an installation.
SIZE_WAIT_S = 90
#: A number of the editor's log; older builds wrote a decimal comma on a German phone.
NUMBER = r"([0-9]+(?:[.,][0-9]+)?)"
#: What the export sheet says, in the words of app/src/main/res/values*/strings.xml (the tests compare them).
FILE_SIZE = re.compile(r"\d\s?(?:B|kB|MB|GB)\b")
CALCULATING = ("calculating size", "Größe wird berechnet")
FORMAT_ROW = ("Format and size", "Format und Größe")
CHOICES = (("Looks like before", "Sieht aus wie vorher"), ("May cost fine detail", "Kann feine Details kosten"))
EXPORT_FAILED = ("Couldn't create the image", "Not enough memory to save", "Not enough free space to save",
                 "This photo is too large", "The photo in the draft", "Bild ließ sich nicht erzeugen",
                 "Zu wenig Arbeitsspeicher", "Zu wenig freier Platz", "Dieses Foto ist zu groß", "Das Foto im Entwurf")
TOOLS = {"Exposure": ("Exposure", "Belichtung"), "Noise": ("Noise", "Rauschen"), "Vignette": ("Vignette",)}
#: (name, picture, slider or filter set first, slider dragged)
CASES = (
    ("Exposure", "12mp.jpg", None, "Exposure"),
    ("Vignette", "12mp.jpg", None, "Vignette"),
    ("Noise, then Exposure", "12mp.jpg", "Noise", "Exposure"),
    ("Noise, then Vignette", "12mp.jpg", "Noise", "Vignette"),
    ("Athletic, then Vignette", "12mp.jpg", "Athletic", "Vignette"),
    ("Exposure, Display P3", "12mp-p3.jpg", None, "Exposure"),
)


class Blocked(Exception):
    """The phone cannot be measured as it is now."""


class ExportFailed(Exception):
    """The export sheet says that it could not make the picture."""


class Phone:
    def __init__(self, dry_run: bool = False, pause: float = 1.0) -> None:
        self.dry_run = dry_run
        self.pause = pause
        self.serial = ""

    def wait(self, seconds: float) -> None:
        if not self.dry_run:
            time.sleep(seconds * self.pause)

    def adb(self, *words: str, timeout: int = 90) -> str:
        try:
            done = subprocess.run(["adb", *words], capture_output=True, text=True, errors="replace", timeout=timeout,
                                  stdin=subprocess.DEVNULL, check=False)
        except FileNotFoundError:
            raise Blocked("adb is not installed") from None
        except subprocess.TimeoutExpired:
            raise Blocked("the phone did not answer in time") from None
        return done.stdout.replace("\r", "")

    def shell(self, command: str) -> str:
        if self.dry_run:
            print(f"  adb shell {command}")
            return ""
        return self.adb("-s", self.serial, "shell", command)

    def choose(self) -> None:
        """Always one named device: ANDROID_SERIAL, or the only one there is."""
        there = devices(self.adb("devices"))
        wanted = os.environ.get("ANDROID_SERIAL")
        if wanted:
            if wanted not in there:
                raise Blocked("the device in ANDROID_SERIAL is not connected. Connect it and allow USB debugging")
            self.serial = wanted
        elif len(there) == 1:
            self.serial = there[0]
        elif there:
            raise Blocked("several devices are connected. Name one in ANDROID_SERIAL")
        else:
            raise Blocked("no phone connected. Connect it and allow USB debugging")


# What the phone prints, turned into numbers.

def number(text: str) -> float:
    return float(text.replace(",", "."))


def devices(text: str) -> list[str]:
    return [line.split()[0] for line in text.splitlines()[1:] if line.split()[1:2] == ["device"]]


def rails_mws(text: str) -> dict[str, float]:
    """Energy per power rail in mWs, as Pixel phones print it; empty when the phone does not tell."""
    section = text.partition("energy meter")[2].partition("End of PowerStats")[0]
    return {name: float(value) for name, value in re.findall(r"^\s*(\S+)\s+([0-9.]+) mWs", section, re.MULTILINE)}


def total_time(text: str) -> int | None:
    """Milliseconds to the first frame of a cold start; None when the app was still there."""
    found = re.search(r"^TotalTime: (\d+)", text, re.MULTILINE)
    return int(found[1]) if found and "LaunchState: COLD" in text else None


def frames(text: str) -> tuple[int, int]:
    """(frames drawn, frames late) of the window."""
    total = re.search(r"Total frames rendered: (\d+)", text)
    late = re.search(r"Janky frames: (\d+)", text)
    return (int(total[1]) if total else 0), (int(late[1]) if late else 0)


def renders(text: str) -> list[dict[str, float]]:
    """The preview renders in the log of the editor: when, how long, passes drawn, and whether through a bitmap."""
    found = []
    for line in text.splitlines():
        hit = re.search(rf"^\s*(\d+\.\d+).*(surface|preview) render={NUMBER} ms(?: copy={NUMBER} ms)? passes drawn=(\d+)", line)
        if hit:
            found.append({"at": float(hit[1]), "ms": number(hit[3]) + number(hit[4] or "0"), "passes": float(hit[5]),
                          "bitmap": float(hit[2] == "preview")})
    return found


def latencies(text: str) -> list[float]:
    return [number(value) for value in re.findall(rf"update latency={NUMBER} ms", text)]


def battery_tenths(text: str) -> int | None:
    found = re.search(r"^\s*temperature: (\d+)", text, re.MULTILINE)
    return int(found[1]) if found else None


def cpu_ms(text: str) -> int | None:
    """Processor time of the editor from the fields 14 and 15 of /proc/PID/stat."""
    words = text.split()
    return sum(map(int, words)) * TICK_MS if len(words) == 2 and all(word.isdigit() for word in words) else None


def nodes(xml: str) -> list[dict[str, str]]:
    return [dict(re.findall(r'([a-z-]+)="([^"]*)"', node)) for node in re.findall(r"<node [^>]*>", xml)]


def place(xml: str, *names: str, row: tuple[int, int] | None = None) -> tuple[int, int, int, int] | None:
    """The bounds of the control of the editor with one of [names] as its id, text or description; with [row] only between these heights."""
    for node in nodes(xml):
        words = (node.get("resource-id"), node.get("text"), node.get("content-desc"))
        box = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if box and node.get("package") == APP and any(name in words for name in names):
            left, top, right, bottom = map(int, box.groups())
            if right > left and bottom > top and (row is None or row[0] <= (top + bottom) // 2 <= row[1]):
                return left, top, right, bottom
    return None


def export_state(xml: str, page: str) -> str:
    """
    What the export sheet shows about the file size: "shown", "calculating", "failed", or "" when [page] is not on the
    screen. [page] is "sheet" (the line under Format and size) or "choices" (Format and size itself, both qualities).
    """
    texts = [html.unescape(node.get("text", "")) for node in nodes(xml) if node.get("package") == APP]
    if page == "sheet":
        if not any(text in FORMAT_ROW for text in texts):
            return ""
        if any(text.startswith(EXPORT_FAILED) for text in texts):
            return "failed"
        lines = [text for text in texts if re.match(r"(JPEG|PNG|WebP|HEIC) · ", text)][:1]
    else:
        lines = [text for text in texts if any(text.startswith(words) for words in CHOICES)]
        if len(lines) < len(CHOICES):
            return ""
    if not lines:
        return ""
    if any(word in line for line in lines for word in CALCULATING):
        return "calculating"
    return "shown" if all(FILE_SIZE.search(line) for line in lines) else ""


class Measurement:
    def __init__(self, phone: Phone, repeat: int) -> None:
        self.phone = phone
        self.repeat = repeat
        self.results: dict[str, dict[str, object]] = {}
        #: The phone's clock from which on the log counts. The log itself is never cleared: it is the owner's.
        self.since = 0.0
        #: Top and bottom of the row of tools, once seen.
        self.row: tuple[int, int] | None = None

    def note(self, text: str) -> None:
        print(f"{Path(sys.argv[0]).name}: {text}", file=sys.stderr, flush=True)

    def verdict(self, part: str, word: str, text: str, **numbers: object) -> None:
        self.results[part] = {"verdict": word, "text": text, **numbers}
        colour = {"PASS": "32", "FAIL": "31", "SKIP": "33"}[word]
        rich = sys.stdout.isatty() and "NO_COLOR" not in os.environ
        print(f"\033[{colour}m{word}\033[0m  {part:<8}{text}" if rich else f"{word}  {part:<8}{text}", flush=True)

    # Safety: only the editor under test is touched, and only while it is in front.

    def ready(self) -> None:
        if self.phone.dry_run:
            return
        self.phone.choose()
        for package in (APP, PICTURES):
            if not self.phone.shell(f"pm path {package}").startswith("package:"):
                raise Blocked(f"{package} is not installed. See docs/development/measure-phone.md, step 1")
        if "isKeyguardShowing=true" in self.phone.shell("dumpsys window | grep isKeyguardShowing"):
            raise Blocked("the phone is locked. Unlock it and run this again")

    def in_front(self) -> None:
        if not self.phone.dry_run and f" {APP}/" not in self.phone.shell("dumpsys window | grep mCurrentFocus"):
            raise Blocked("another app is in front, so nothing more is touched. Run this again")

    def temperature(self) -> int | None:
        return battery_tenths(self.phone.shell("dumpsys battery | grep temperature"))

    def cool(self) -> int | None:
        for minute in range(COOL_MINUTES + 1):
            tenths = self.temperature()
            if tenths is None or tenths < WARM_TENTHS:
                return tenths
            if minute < COOL_MINUTES:
                self.note(f"battery at {tenths / 10:.1f} °C, waiting a minute for it to cool")
                self.phone.wait(60)
        raise Blocked("the phone stays warm. Let it cool down and run this again")

    # Hands.

    def mark(self) -> None:
        clock = self.phone.shell("date +%s.%N").strip()
        if not self.phone.dry_run:
            if not re.fullmatch(r"\d+\.\d+", clock):
                raise Blocked("the phone did not tell its clock")
            self.since = float(clock)

    def open(self, picture: str) -> None:
        """Opens [picture] from outside as a gallery does."""
        self.phone.shell(f"am force-stop {APP}")
        self.phone.wait(1)
        self.mark()
        self.phone.shell(f"am start -a android.intent.action.EDIT -d content://{PICTURES}.picture/{picture} -t image/jpeg "
                         f"--grant-read-uri-permission --ez de.wg.fructus.extra.NO_TOUR true -n {ACTIVITY}")

    def log(self) -> str:
        return self.phone.shell(f"logcat -d -v epoch -T {self.since:.3f} -s FructusPerf:D")

    def opened(self, seconds: int = 20) -> list[dict[str, float]]:
        """Waits for the first picture of the editor."""
        for _ in range(seconds):
            self.phone.wait(1)
            found = renders(self.log())
            if found or self.phone.dry_run:
                return found
        raise Blocked("the editor showed no picture. Is it the benchmark build of this source?")

    def screen(self) -> str:
        # A dump that fails (the screen keeps moving) must not leave the one before to be read.
        return self.phone.shell(f"rm -f {SCREEN}; uiautomator dump {SCREEN} >/dev/null; cat {SCREEN}")

    def find(self, *names: str, strip: str | None = None) -> tuple[int, int, int, int]:
        """The control named [names]; the row that holds [strip] is moved on until it is on screen."""
        if self.phone.dry_run:
            print(f"  (find {names[0]} on the screen)")
            return 100, 100, 900, 200
        for _ in range(8):
            xml = self.screen()
            found = place(xml, *names)
            if found:
                return found
            row = place(xml, strip) if strip else None
            if row is None and strip:
                raise Blocked(f"the row with {names[0]} is not on the screen")
            self.in_front()
            if row:
                y = (row[1] + row[3]) // 2
                self.phone.shell(f"input swipe {row[2] - 150} {y} {row[0] + 150} {y} 400")
            self.phone.wait(1)
        raise Blocked(f"{names[0]} was not found on the screen")

    def tap(self, box: tuple[int, int, int, int], share: float = 0.5) -> None:
        self.in_front()
        self.phone.shell(f"input tap {int(box[0] + (box[2] - box[0]) * share)} {(box[1] + box[3]) // 2}")
        self.phone.wait(1)

    def tool(self, name: str) -> None:
        """Selects a slider. Its name also stands above the slider, so only the row that Auto leads counts."""
        if self.phone.dry_run:
            self.tap(self.find(name))
            return
        for turn in range(16):
            xml = self.screen()
            auto = place(xml, "auto")
            if auto:
                self.row = auto[1], auto[3]
            if self.row is None:
                raise Blocked("the sliders are not on the screen")
            found = place(xml, *TOOLS[name], row=self.row)
            if found:
                self.tap(found)
                return
            # First on to the end of the row, then back to its start.
            left, right = (800, 200) if turn < 8 else (200, 800)
            y = sum(self.row) // 2
            self.in_front()
            self.phone.shell(f"input swipe {left} {y} {right} {y} 400")
            self.phone.wait(1)
        raise Blocked(f"the slider {name} was not found")

    def drag(self, box: tuple[int, int, int, int]) -> None:
        left, right, y = box[0] + (box[2] - box[0]) // 4, box[2] - (box[2] - box[0]) // 4, (box[1] + box[3]) // 2
        for a, b in ((left, right), (right, left)):
            self.in_front()
            self.phone.shell(f"input swipe {a} {y} {b} {y} 2500")

    def energy(self) -> dict[str, float]:
        return rails_mws(self.phone.shell(RAILS))

    @staticmethod
    def spent(before: dict[str, float], after: dict[str, float]) -> float | None:
        return sum(after[name] - before[name] for name in before if name in after) if before and after else None

    # The questions.

    def start(self) -> None:
        times = []
        for turn in range(self.repeat):
            self.note(f"start {turn + 1} of {self.repeat}")
            self.phone.shell(f"am force-stop {APP}")
            self.phone.wait(3)
            found = total_time(self.phone.shell(f"am start -W -n {ACTIVITY} --ez de.wg.fructus.extra.NO_TOUR true"))
            if found is not None:
                times.append(found)
            self.phone.wait(2)
            if self.phone.dry_run:
                return
        if len(times) < 3:
            self.verdict("start", "SKIP", f"only {len(times)} of {self.repeat} starts were cold ones")
            return
        middle = statistics.median(times)
        self.verdict("start", "FAIL" if middle > START_MS else "PASS",
                     f"{middle:.0f} ms to the first frame ({min(times)} to {max(times)}), limit {START_MS} ms", times=times)

    def open_photo(self) -> None:
        times = []
        for turn in range(self.repeat):
            self.note(f"open {turn + 1} of {self.repeat}")
            self.open("12mp.jpg")
            found = self.opened()
            if self.phone.dry_run:
                return
            if turn:  # The first one also makes the picture.
                times.append((found[0]["at"] - self.since) * 1000)
        middle = statistics.median(times)
        self.verdict("open", "FAIL" if middle > OPEN_MS else "PASS",
                     f"{middle:.0f} ms from the tap in the gallery to the first preview of 12 megapixels, limit {OPEN_MS} ms",
                     times=[round(value) for value in times])

    def slider(self) -> None:
        rows: dict[str, dict[str, float]] = {}
        for name, picture, base, moved in CASES:
            self.note(f"slider: {name}")
            self.cool()
            self.open(picture)
            self.opened()
            self.phone.wait(2)
            if base == "Athletic":
                self.tap(self.find("area-filter"))
                self.phone.wait(4)
                self.tap(self.find("filter-athletic", strip="filters"))
                self.tap(self.find("area-adjust"))
            elif base:
                self.tool(base)
                self.tap(self.find("slider"), 0.7)
            self.tool(moved)
            box = self.find("slider")
            # One drag outside the count: it builds the passes and the cache.
            self.drag(box)
            self.phone.wait(1)
            self.mark()
            self.phone.shell(f"dumpsys gfxinfo {APP} reset >/dev/null")
            before = self.energy()
            for _ in range(max(2, self.repeat // 3)):
                self.drag(box)
            after = self.energy()
            text = self.log()
            drawn, late = frames(self.phone.shell(f"dumpsys gfxinfo {APP}"))
            if self.phone.dry_run:
                return
            found, waits = renders(text), latencies(text)
            if len(found) < 20 or drawn == 0:
                self.note(f"{name}: only {len(found)} previews, left out")
                continue
            row = {"previews": len(found), "render_ms": statistics.median(value["ms"] for value in found),
                   "render_p90_ms": statistics.quantiles([value["ms"] for value in found], n=10)[-1],
                   "passes": statistics.median(value["passes"] for value in found),
                   "bitmap": max(value["bitmap"] for value in found),
                   "latency_ms": statistics.median(waits) if waits else 0.0, "late_percent": 100.0 * late / drawn}
            energy = self.spent(before, after)
            if energy is not None:
                row["mws"] = energy
            rows[name] = row
            print(f"      {name:<24}{row['render_ms']:6.1f} ms per preview, {row['passes']:.0f} passes, "
                  f"{row['late_percent']:.1f} % late frames{', through a bitmap' if row['bitmap'] else ''}", flush=True)
        if len(rows) < 2:
            self.verdict("slider", "SKIP", "too few previews were counted")
            return
        slow = [name for name, row in rows.items() if row["render_ms"] > RENDER_MS]
        worst = max(rows, key=lambda name: rows[name]["render_ms"])
        self.verdict("slider", "FAIL" if slow else "PASS",
                     f"{len(slow)} of {len(rows)} cases over {RENDER_MS:.0f} ms per preview, slowest {worst} "
                     f"with {rows[worst]['render_ms']:.0f} ms", cases=rows)

    def still(self, seconds: int) -> tuple[int, float | None]:
        """(frames drawn, mW of all rails) while nobody touches the phone."""
        self.phone.shell(f"dumpsys gfxinfo {APP} reset >/dev/null")
        before = self.energy()
        self.phone.shell(f"sleep {seconds}")
        energy = self.spent(before, self.energy())
        return frames(self.phone.shell(f"dumpsys gfxinfo {APP}"))[0], energy / seconds if energy is not None else None

    def idle(self) -> None:
        kept: dict[str, list[tuple[int, float | None]]] = {"start view": [], "editor": []}
        rate = ""
        for turn in range(3):
            self.note(f"idle {turn + 1} of 3, two minutes each")
            self.phone.shell(f"am force-stop {APP}")
            self.phone.shell(f"am start -W -n {ACTIVITY} --ez de.wg.fructus.extra.NO_TOUR true")
            self.phone.wait(5)
            kept["start view"].append(self.still(IDLE_SECONDS))
            self.open("12mp.jpg")
            self.opened()
            self.phone.wait(5)
            kept["editor"].append(self.still(IDLE_SECONDS))
            rate = self.phone.shell("dumpsys display | grep -m 1 -o 'renderFrameRate [0-9.]*'").strip()
            self.in_front()
            if self.phone.dry_run:
                return
        drawn = statistics.median(row[0] for row in kept["editor"])
        power = {name: [row[1] for row in rows if row[1] is not None] for name, rows in kept.items()}
        more = None
        if all(power.values()):
            more = statistics.median(power["editor"]) - statistics.median(power["start view"])
        bad = drawn > IDLE_FRAMES or (more is not None and more > IDLE_MW)
        self.verdict("idle", "FAIL" if bad else "PASS",
                     f"{drawn:.0f} frames in {IDLE_SECONDS} s without a touch (limit {IDLE_FRAMES}), "
                     + (f"{more:+.0f} mW against the start view (limit {IDLE_MW:.0f})" if more is not None else "no power rails to read"),
                     windows=kept, rate=rate)

    def cpu(self) -> int | None:
        return cpu_ms(self.phone.shell(f"cut -d' ' -f14,15 /proc/$(pidof {APP})/stat"))

    def size_after(self, box: tuple[int, int, int, int], page: str) -> tuple[float, float]:
        """Taps [box] and waits until [page] shows the size; the processor time of the editor and the time that took."""
        self.in_front()
        before = self.cpu()
        begun = time.monotonic()
        self.phone.shell(f"input tap {(box[0] + box[2]) // 2} {(box[1] + box[3]) // 2}")
        state = ""
        while True:
            state = export_state(self.screen(), page) or state
            took = time.monotonic() - begun
            if state == "shown" or self.phone.dry_run:
                break
            if state == "failed":
                raise ExportFailed
            if took > SIZE_WAIT_S:
                raise Blocked(f"the size was still being calculated after {SIZE_WAIT_S} s" if state
                              else f"the size did not show within {SIZE_WAIT_S} s")
            self.phone.wait(0.5)
        after = self.cpu()
        if not self.phone.dry_run and (before is None or after is None):
            raise Blocked("the phone does not let the shell read the processor times")
        return ((after or 0) - (before or 0)) / 1000, took

    def export_one(self, picture: str) -> dict[str, float]:
        self.cool()
        self.open(picture)
        self.opened(60)
        self.phone.wait(3)
        self.tool("Exposure")
        self.tap(self.find("slider"), 0.6)
        self.phone.wait(2)
        first_cpu, first_wall = self.size_after(self.find("done"), "sheet")
        again_cpu, again_wall = self.size_after(self.find(*FORMAT_ROW), "choices")
        memory = re.search(r"TOTAL PSS:\s+(\d+)", self.phone.shell(f"dumpsys meminfo {APP}"))
        return {"first_cpu_s": first_cpu, "first_wall_s": first_wall, "again_cpu_s": again_cpu, "again_wall_s": again_wall,
                "pss_mb": int(memory[1]) // 1024 if memory else 0}

    def export(self) -> None:
        rows: dict[str, dict[str, float]] = {}
        failed: list[str] = []
        missing: list[str] = []
        for picture in ("12mp.jpg", "50mp.jpg"):
            self.note(f"export: {picture}")
            try:
                row = self.export_one(picture)
            except ExportFailed:
                failed.append(f"{picture}: the app could not make the export")
                continue
            except Blocked as reason:
                missing.append(f"{picture} not measured: {reason}")
                continue
            if not self.phone.dry_run:
                rows[picture] = row
        if self.phone.dry_run:
            return
        said = failed + missing
        over = False
        if rows:
            worst = max(row["again_cpu_s"] for row in rows.values())
            over = worst > EXPORT_AGAIN_S
            said.insert(0, f"Format and size computes for {worst:.1f} s once more, limit {EXPORT_AGAIN_S:.0f} s")
        # One picture that was not measured leaves the question open, unless another one already answers it.
        word = "FAIL" if failed or over else "SKIP" if missing else "PASS"
        self.verdict("export", word, "; ".join(said), pictures=rows)

    def back(self) -> None:
        times = []
        self.open("12mp.jpg")
        self.opened()
        self.tool("Exposure")
        self.tap(self.find("slider"), 0.6)
        for turn in range(self.repeat):
            self.note(f"back {turn + 1} of {self.repeat}")
            self.phone.shell("input keyevent KEYCODE_HOME")
            self.phone.wait(5)
            # Twice the key of the recent apps leads back to the last one; `am start` would open a second window.
            self.phone.shell("input keyevent KEYCODE_APP_SWITCH")
            self.phone.wait(1)
            self.mark()
            self.phone.shell("input keyevent KEYCODE_APP_SWITCH")
            self.phone.wait(4)
            found = renders(self.log())
            if self.phone.dry_run:
                return
            if found:
                times.append((found[0]["at"] - self.since) * 1000)
        if len(times) < 3:
            self.verdict("back", "SKIP", f"a fresh preview was seen after only {len(times)} of {self.repeat} returns", times=times)
            return
        middle = statistics.median(times)
        self.verdict("back", "FAIL" if middle > BACK_MS else "PASS",
                     f"{middle:.0f} ms from the return to the fresh preview, limit {BACK_MS} ms", times=[round(t) for t in times])

    def run(self, parts: list[str]) -> int:
        self.ready()
        work = {"open": self.open_photo}
        temperatures: dict[str, list[int | None]] = {}
        # Silent in a release-like build until this is set; it holds until the phone restarts, so it is taken back.
        self.phone.shell("setprop log.tag.FructusPerf DEBUG")
        try:
            for part in parts:
                if self.phone.dry_run:
                    print(f"{part}, repeated, shown once:")
                before = self.cool()
                try:
                    work.get(part, getattr(self, part))()
                except Blocked as reason:
                    self.verdict(part, "SKIP", str(reason))
                temperatures[part] = [before, self.temperature()]
                if part in self.results:
                    self.results[part]["battery_tenths"] = temperatures[part]
        finally:
            self.phone.shell(f"am force-stop {APP}")
            self.phone.shell(f"setprop log.tag.FructusPerf ''; rm -f {SCREEN}")
        return 1 if any(result["verdict"] == "FAIL" for result in self.results.values()) else 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Measure on the connected phone how fast Fructus starts, follows a slider and exports.",
        epilog="Parts: start (cold start), open (photo from outside), slider (six edits), idle (editor open, no touch),\n"
               "export (first and second export), back (return from the home screen).\n"
               "Exit status: 0 all within the limits, 1 one is not, 2 wrong usage, 3 the phone cannot be measured now.\n\n"
               "Example: tools/measure-phone.py --json result.json",
        formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("parts", nargs="*", metavar="PART", help=f"what to measure: {', '.join(PARTS)} (default all)")
    parser.add_argument("--repeat", type=int, default=10, metavar="N", help="measure N times where it repeats (default 10, at least 3)")
    parser.add_argument("--json", type=Path, metavar="FILE", help="also write the numbers to FILE")
    parser.add_argument("-n", "--dry-run", action="store_true", help="show the commands and send none to the phone")
    parser.add_argument("--pause", type=float, default=1.0, help=argparse.SUPPRESS)
    options = parser.parse_args(argv)
    unknown = [part for part in options.parts if part not in PARTS]
    if unknown:
        parser.error(f"unknown part {unknown[0]}, choose from {', '.join(PARTS)}")
    if options.repeat < 3:
        parser.error("--repeat needs at least 3")
    parts = [part for part in PARTS if part in options.parts] or list(PARTS)
    measurement = Measurement(Phone(options.dry_run, options.pause), options.repeat)
    try:
        code = measurement.run(parts)
    except Blocked as reason:
        print(f"{parser.prog}: error: {reason}", file=sys.stderr)
        code = 3
    except KeyboardInterrupt:
        print(f"{parser.prog}: stopped", file=sys.stderr)
        code = 130
    if options.json and measurement.results:
        options.json.write_text(json.dumps(measurement.results, indent=2) + "\n", encoding="utf-8")
    return code


if __name__ == "__main__":
    sys.exit(main())
