#!/usr/bin/env python3
"""Video Lab: which ways of playing video TV LED's capture can read, and which it freezes, measured on a TV.

Plays one clip through the Video Lab app (the `videolab` module) in each way of the matrix below and, for each,
reads over ADB:
  - the video's layer in `dumpsys SurfaceFlinger`: on the chip's video plane (`uvm-dma`)? secure? its buffer;
  - frames a second the layer gets (`dumpsys SurfaceFlinger --latency`) and the app renders (its lab.log),
    before the capture and during it: a drop to 0 is the freeze (on a Yandex TV: HEVC, VP9, AV1 on the video plane;
    the player then stays stopped until it's restarted). The clip's clock on screen shows the same;
  - what TV LED's own grabber (the mirror, 160x90, from the installed io.tvled APK) sees: mean brightness and
    the share of lit pixels.

    ./gradlew :videolab:assembleDebug
    python3 tools/videolab.py -s 192.168.0.208:5555            # the whole matrix, about 4 minutes
    python3 tools/videolab.py -s 192.168.0.208:5555 L1 L2      # some cases

Needs adb, ffmpeg (makes the clips once, into ~/.cache/tvled-videolab) and TV LED installed on the TV. Stop TV
LED's backlight first: its own capture would run before the measured one, and it would pause the lights on its
scenes. The lab's own video freezes in some cases: that's the point.
"""
import argparse
import os
import pathlib
import re
import struct
import subprocess
import sys
import threading
import time

PKG = "io.tvled.videolab"
REMOTE = f"/sdcard/Android/data/{PKG}/files"
APK = pathlib.Path(__file__).resolve().parent.parent / "videolab/build/outputs/apk/debug/videolab-debug.apk"
CACHE = pathlib.Path.home() / ".cache/tvled-videolab"

CLIPS = {
    "1080p.mp4": ["-f", "lavfi", "-i", "testsrc2=size=1920x1080:rate=30", "-t", "20",
                  "-c:v", "libx264", "-pix_fmt", "yuv420p", "-g", "30"],
    "2160p.mp4": ["-f", "lavfi", "-i", "testsrc2=size=3840x2160:rate=30", "-t", "20",
                  "-c:v", "libx265", "-tag:v", "hvc1", "-pix_fmt", "yuv420p", "-x265-params", "keyint=30:log-level=error"],
    "1080p-hevc.mp4": ["-f", "lavfi", "-i", "testsrc2=size=1920x1080:rate=30", "-t", "20",
                       "-c:v", "libx265", "-tag:v", "hvc1", "-pix_fmt", "yuv420p", "-x265-params", "keyint=30:log-level=error"],
    "2160p-h264.mp4": ["-f", "lavfi", "-i", "testsrc2=size=3840x2160:rate=30", "-t", "20",
                       "-c:v", "libx264", "-pix_fmt", "yuv420p", "-g", "30"],
    # YouTube's codecs (SmartTube).
    "1080p-vp9.webm": ["-f", "lavfi", "-i", "testsrc2=size=1920x1080:rate=30", "-t", "20",
                       "-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "8", "-b:v", "4M", "-g", "30"],
    "1080p-av1.mp4": ["-f", "lavfi", "-i", "testsrc2=size=1920x1080:rate=30", "-t", "20",
                      "-c:v", "libsvtav1", "-preset", "12", "-g", "30", "-pix_fmt", "yuv420p"],
}

# case: (mode, clip, what the research expects)
MATRIX = {
    "L1": ("surface", "1080p.mp4", "video plane; capture black; freezes"),
    "L2": ("texture", "1080p.mp4", "app window; capture has color; smooth"),
    "L3": ("texture", "2160p.mp4", "as L2, at 4K"),
    "L4": ("readback", "1080p.mp4", "as L2; the app reads its own frame cheaply"),
    "L5": ("secure", "1080p.mp4", "video plane, secure; capture black; smooth"),
    # As L1, but the capture is already on when the player starts: the way VK Video meets it.
    "L6": ("surface", "1080p.mp4", "as L1, the capture on before the video"),
    "L7": ("surface", "2160p.mp4", "as L6, at 4K"),
    "L8": ("surface", "2160p.mp4", "as L1, at 4K"),
    # L1 is H.264 at 1080p, L8 HEVC at 4K: which of the two matters.
    "L9": ("surface", "1080p-hevc.mp4", "as L1, HEVC"),
    "L10": ("surface", "2160p-h264.mp4", "as L8, H.264"),
    "L11": ("surface", "1080p-vp9.webm", "as L1, VP9"),
    "L12": ("surface", "1080p-av1.mp4", "as L1, AV1"),
}
CAPTURE_FIRST = {"L6", "L7"}

SETTLE_S = 5      # after the start, before measuring
WINDOW_S = 3      # each frame-rate measurement
CAPTURE_S = 8     # how long the grabber runs


def adb(serial, *args, check=True):
    cmd = ["adb"] + (["-s", serial] if serial else []) + list(args)
    return subprocess.run(cmd, capture_output=True, text=True, check=check).stdout


def shell(serial, command):
    return adb(serial, "shell", command, check=False)


def make_clips():
    CACHE.mkdir(parents=True, exist_ok=True)
    for name, args in CLIPS.items():
        out = CACHE / name
        if not out.exists():
            print(f"making {name} ...", flush=True)
            subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", *args, str(out)], check=True)


def layer_info(serial):
    """The lab's layers (flags, buffer) and whether the video plane is busy."""
    dump = shell(serial, "dumpsys SurfaceFlinger | grep -E '^\\+ [A-Za-z]*Layer \\(|flags=0x|activeBuffer=|uvm-dma'")
    layers, current = [], None
    for line in dump.splitlines():
        m = re.match(r"^\+ [A-Za-z]*Layer \((.*)\)\s*$", line)
        if m:
            name = m.group(1)
            current = {"name": name} if PKG in name and not name.startswith("Background") else None
            if current:
                layers.append(current)
            continue
        if current is None:
            continue
        if f := re.search(r"\bflags=0x([0-9a-fA-F]+)", line):
            current["flags"] = int(f.group(1), 16)
        if b := re.search(r"activeBuffer=\[\s*(\d+)x\s*(\d+):\s*\d+,([^\]]*)\]", line):
            current["buffer"] = f"{b.group(1)}x{b.group(2)} {b.group(3).strip()}"
    return "uvm-dma" in dump, [l for l in layers if l.get("buffer", "0x0").split("x")[0] != "0"]


def present_rate(serial, layer):
    """Frames a second the layer got over WINDOW_S, from SurfaceFlinger's last 128 present times."""
    def stamps():
        rows = shell(serial, f"dumpsys SurfaceFlinger --latency '{layer}'").splitlines()[1:]
        return {r.split()[1] for r in rows if len(r.split()) == 3 and r.split()[1] not in ("0", "9223372036854775807")}
    first = stamps()
    time.sleep(WINDOW_S)
    return len(stamps() - first) / WINDOW_S


def lab_log(serial):
    lines = shell(serial, f"cat {REMOTE}/lab.log").splitlines()[1:]
    return [dict(kv.split("=", 1) for kv in l.split()) for l in lines if l.startswith("t=")]


class Grab(threading.Thread):
    """TV LED's grabber over `adb exec-out`, as ShellCapture runs it on the TV."""

    def __init__(self, serial, apk):
        super().__init__(daemon=True)
        cmd = ["adb"] + (["-s", serial] if serial else []) + [
            "exec-out", f"CLASSPATH={apk} app_process / io.tvled.grabber.Grabber 160 90 12"]
        self.proc = subprocess.Popen(cmd, stdout=subprocess.PIPE)
        self.frames, self.mean, self.lit = 0, 0.0, 0.0

    def run(self):
        src = self.proc.stdout
        assert src is not None
        while True:
            head = src.read(12)
            if len(head) < 12:
                return
            _, w, h = struct.unpack(">iii", head)
            data = src.read(w * h * 4)
            if len(data) < w * h * 4:
                return
            values = [max(data[i], data[i + 1], data[i + 2]) for i in range(0, len(data), 4)]
            self.frames += 1
            self.mean += sum(values) / len(values)
            self.lit += sum(v > 16 for v in values) / len(values)

    def stop(self, serial):
        self.proc.kill()
        shell(serial, "pkill -f 'Grabber 160 90 12'")
        self.join(2)
        n = max(self.frames, 1)
        return self.frames, self.mean / n, 100 * self.lit / n


def avg(rows, key):
    vals = [float(r[key].replace(",", ".")) for r in rows if key in r]
    return sum(vals) / len(vals) if vals else None


def fmt(v, digits=0):
    return "-" if v is None else f"{v:.{digits}f}"


def run_case(serial, case, tvled_apk):
    mode, clip, expect = MATRIX[case]
    first = case in CAPTURE_FIRST
    shell(serial, f"am force-stop {PKG}")
    grab = None
    if first:
        print("  capture on before the video: does the clock on screen stop?", flush=True)
        grab = Grab(serial, tvled_apk)
        grab.start()
        time.sleep(2)
    adb(serial, "shell", f"am start -S -W -n {PKG}/.LabActivity --es mode {mode} --es clip {clip}")
    time.sleep(SETTLE_S)
    uvm, layers = layer_info(serial)
    # The layer the video's frames land in: the SurfaceView's, or else the window's (a TextureView draws there).
    names = [l["name"] for l in layers]
    layer = next((n for n in names if n.startswith("SurfaceView")), None) or next(iter(names), None)
    before_sf = None if first or not layer else present_rate(serial, layer)
    before_app = [] if first else lab_log(serial)[-WINDOW_S:]

    if grab is None:
        print(f"  capture on for {CAPTURE_S} s: does the clock on screen stop?", flush=True)
        grab = Grab(serial, tvled_apk)
        grab.start()
        time.sleep(2)
    during_sf = present_rate(serial, layer) if layer else None
    time.sleep(max(0, CAPTURE_S - 2 - WINDOW_S))
    during_app = lab_log(serial)[-WINDOW_S:]
    frames, mean, lit = grab.stop(serial)
    print("  capture off", flush=True)
    shell(serial, f"am force-stop {PKG}")

    errors = {r["error"] for r in lab_log(serial) if "error" in r}
    secure = any(l.get("flags", 0) & 0x80 for l in layers)
    return {
        "case": case, "mode": mode, "clip": clip, "expect": expect,
        "plane": "uvm-dma" if uvm else "window", "secure": secure,
        "buffers": "; ".join(f"{l['name'].split(' - ')[0].split('/')[0]}: {l['buffer']}" for l in layers),
        "sf": (before_sf, during_sf),
        "rendered": (avg(before_app, "rendered"), avg(during_app, "rendered")),
        "updated": (avg(before_app, "updated"), avg(during_app, "updated")),
        "readback": (avg(before_app, "readback_ms"), avg(before_app, "mean")),
        "capture": (frames, mean, lit),
        "errors": ", ".join(sorted(errors)),
    }


def report(results):
    print()
    print("| Case | Mode | Clip | Layer | Secure | Layer fps before → during capture | App renders/s before → during | "
          "Capture: frames, mean, lit % | Expected |")
    print("| --- | --- | --- | --- | --- | --- | --- | --- | --- |")
    for r in results:
        sf, rd, up = r["sf"], r["rendered"], r["updated"]
        app = f"{fmt(rd[0])} → {fmt(rd[1])}"
        if up[0] is not None:
            app += f" (texture {fmt(up[0])} → {fmt(up[1])})"
        frames, mean, lit = r["capture"]
        print(f"| {r['case']} | {r['mode']} | {r['clip']} | {r['plane']} | {'yes' if r['secure'] else 'no'} | "
              f"{fmt(sf[0])} → {fmt(sf[1])} | {app} | {frames}, {mean:.0f}, {lit:.0f} | {r['expect']} |")
    print()
    for r in results:
        extra = []
        if r["readback"][0] is not None:
            extra.append(f"readback {fmt(r['readback'][0], 1)} ms, mean {fmt(r['readback'][1])}")
        if r["buffers"]:
            extra.append(f"buffers: {r['buffers']}")
        if r["errors"]:
            extra.append(f"errors: {r['errors']}")
        if extra:
            print(f"- {r['case']}: " + "; ".join(extra))


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("-s", "--serial", default=os.environ.get("ANDROID_SERIAL"), help="the TV, as adb -s takes it")
    p.add_argument("cases", nargs="*", default=list(MATRIX), help="L1..L5 (default: all)")
    a = p.parse_args()
    unknown = [c for c in a.cases if c not in MATRIX]
    if unknown:
        sys.exit(f"unknown cases: {unknown}; known: {list(MATRIX)}")
    if not APK.exists():
        sys.exit(f"build the app first: ./gradlew :videolab:assembleDebug ({APK} is missing)")
    tvled = shell(a.serial, "pm path io.tvled").strip().removeprefix("package:")
    if not tvled:
        sys.exit("TV LED (io.tvled) isn't installed on the TV: its grabber does the capture")

    make_clips()
    adb(a.serial, "install", "-r", str(APK))
    # One start makes the app's folder on shared storage, owned by it; then the clips go in.
    shell(a.serial, f"am start -W -n {PKG}/.LabActivity --es clip none")
    shell(a.serial, f"am force-stop {PKG}")
    for name in CLIPS:
        # A straight push into the app's folder fails on chown: through /data/local/tmp, then cp.
        adb(a.serial, "push", str(CACHE / name), f"/data/local/tmp/{name}")
        shell(a.serial, f"cp /data/local/tmp/{name} {REMOTE}/{name} && rm /data/local/tmp/{name}")

    results = []
    for case in a.cases:
        print(f"{case}: {MATRIX[case][0]} {MATRIX[case][1]} ...", flush=True)
        results.append(run_case(a.serial, case, tvled))
    report(results)


if __name__ == "__main__":
    main()
