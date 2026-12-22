#!/usr/bin/env python3
"""Benchmark Pony Chaos in Android's live-wallpaper preview on a CI emulator."""
import argparse
import json
import re
import statistics
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "org.example.ponywallpaper"
DEFAULT_PACKAGE = PACKAGE
DEFAULT_SERVICE_CLASS = "org.example.ponywallpaper.PonyWallpaperService"
COMPONENT = PACKAGE + "/" + DEFAULT_SERVICE_CLASS
STATS_FILE = "shared_prefs/pony_wallpaper_runtime_stats.xml"
OUT = Path("emulator-benchmark")
KEYS = {
    "fps": "debug_fps", "frame_ms": "debug_avg_render_ms",
    "canvas_wait_ms": "debug_avg_lock_ms", "canvas_scene_ms": "debug_avg_scene_ms",
    "canvas_post_ms": "debug_avg_post_ms", "background_ms": "debug_avg_background_ms",
    "sky_ms": "debug_avg_sky_ms", "panorama_ms": "debug_avg_panorama_ms",
    "background_setup_ms": "debug_avg_background_setup_ms", "snow_ms": "debug_avg_snow_ms",
    "ponies_ms": "debug_avg_ponies_ms", "effects_ms": "debug_avg_fireworks_ms",
    "dropped_frames": "debug_dropped_frames", "active_ponies": "debug_active_ponies",
    "canvas_mode": "debug_canvas_mode", "wallpaper_mode": "debug_mode",
    "refresh_rate_hz": "debug_refresh_rate_hz", "updated_at_uptime_ms": "debug_stats_updated_at",
}

def adb(*args, check=True):
    p = subprocess.run(["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                       text=True, check=False)
    if check and p.returncode:
        raise RuntimeError("adb " + " ".join(args) + " failed: " + p.stderr.strip())
    return p.stdout

def read_stats():
    raw = adb("shell", "run-as", PACKAGE, "cat", STATS_FILE, check=False)
    if "<map" not in raw:
        return None
    try:
        root = ET.fromstring(raw)
    except ET.ParseError:
        return None
    source = {}
    for item in root:
        name = item.attrib.get("name")
        if name:
            source[name] = item.attrib.get("value", (item.text or "").strip())
    result = {}
    for out_name, key in KEYS.items():
        value = source.get(key)
        if value is None:
            continue
        if out_name in ("canvas_mode", "wallpaper_mode"):
            result[out_name] = value
        else:
            try:
                n = float(value)
                result[out_name] = int(n) if out_name in (
                    "dropped_frames", "active_ponies", "updated_at_uptime_ms"
                ) else n
            except ValueError:
                result[out_name] = value
    return result or None

def device_info():
    props = {"model":"ro.product.model", "manufacturer":"ro.product.manufacturer",
             "android":"ro.build.version.release", "api":"ro.build.version.sdk",
             "abi":"ro.product.cpu.abi"}
    result = {k:adb("shell","getprop",v).strip() for k,v in props.items()}
    result["screen"] = adb("shell","wm","size").strip()
    result["density"] = adb("shell","wm","density").strip()
    return result

def capture_diagnostics(report):
    OUT.mkdir(exist_ok=True)
    (OUT/"ui.xml").write_text(
        adb("shell","uiautomator","dump","/sdcard/ponychaos-ui.xml",check=False) +
        adb("shell","cat","/sdcard/ponychaos-ui.xml",check=False), encoding="utf-8"
    )
    report["wallpaper_dumpsys"] = adb("shell","dumpsys","wallpaper",check=False)
    (OUT/"wallpaper-dumpsys.txt").write_text(report["wallpaper_dumpsys"],encoding="utf-8")
    report["activity_dumpsys"] = adb("shell","dumpsys","activity","activities",check=False)
    logs = adb("logcat","-d","-v","threadtime",check=False)
    (OUT/"logcat.txt").write_text(logs,encoding="utf-8")
    shot = subprocess.run(["adb","exec-out","screencap","-p"],stdout=subprocess.PIPE,check=False)
    if shot.returncode == 0 and shot.stdout:
        (OUT/"screen.png").write_bytes(shot.stdout)
    report["crash_markers"] = [
        line for line in logs.splitlines()
        if any(s in line for s in ("FATAL EXCEPTION","Fatal signal","ANR in "))
        and (PACKAGE in line or "ANR in" in line)
    ][:50]
    report["wallpaper_process"] = adb("shell","pidof",PACKAGE+":wallpaper",check=False).strip()

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk",required=True)
    parser.add_argument("--package",default=DEFAULT_PACKAGE)
    parser.add_argument("--service-class",default=DEFAULT_SERVICE_CLASS)
    parser.add_argument("--skip-install",action="store_true")
    parser.add_argument("--warmup-seconds",type=int,default=20)
    parser.add_argument("--measure-seconds",type=int,default=60)
    parser.add_argument("--sample-interval-seconds",type=int,default=4)
    parser.add_argument("--output-dir",default="emulator-benchmark")
    args = parser.parse_args()
    global OUT, PACKAGE, COMPONENT
    OUT = Path(args.output_dir)
    PACKAGE = args.package
    COMPONENT = PACKAGE + "/" + args.service_class
    OUT.mkdir(parents=True,exist_ok=True)
    report = {"status":"starting","apk":args.apk,"package":args.package,"component":args.package + "/" + args.service_class,"device":{},"samples":[],"summary":{}}
    error = None
    try:
        adb("wait-for-device")
        report["device"] = device_info()
        adb("shell","svc","power","stayon","true",check=False)
        adb("shell","settings","put","system","screen_off_timeout","1800000",check=False)
        adb("shell","input","keyevent","KEYCODE_WAKEUP",check=False)
        adb("logcat","-c",check=False)
        if not args.skip_install:
            adb("install","-r","-d",args.apk)

        previous_stats = read_stats()
        previous_updated_at = (
            previous_stats.get("updated_at_uptime_ms", 0) if previous_stats else 0
        )

        # The preview starts the real WallpaperService and renders the real scene.
        # Applying it to the home screen is unnecessary for renderer timing.
        adb("shell","am","start","-a","android.service.wallpaper.CHANGE_LIVE_WALLPAPER",
            "--ecn","android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT",COMPONENT)

        print("Waiting for preview service and its first stats sample...")
        first = None
        deadline = time.time() + 90
        while time.time() < deadline:
            pid = adb("shell","pidof",PACKAGE+":wallpaper",check=False).strip()
            sample = read_stats()
            if pid and sample and sample.get("updated_at_uptime_ms",0) > previous_updated_at:
                first = sample
                report["wallpaper_pid"] = pid
                break
            time.sleep(2)
        if first is None:
            raise RuntimeError("Wallpaper preview did not start or renderer stats were not readable.")
        report["preview_started"] = True
        report["canvas_mode"] = first.get("canvas_mode")
        report["wallpaper_mode"] = first.get("wallpaper_mode")
        report["active_ponies"] = first.get("active_ponies")

        print("Warm-up:",args.warmup_seconds,"seconds")
        time.sleep(args.warmup_seconds)
        finish = time.time() + args.measure_seconds
        last_update = None
        while time.time() < finish:
            sample = read_stats()
            if sample and sample.get("updated_at_uptime_ms") != last_update:
                report["samples"].append(sample)
                last_update = sample.get("updated_at_uptime_ms")
            time.sleep(args.sample_interval_seconds)

        report["sample_count"] = len(report["samples"])
        if report["sample_count"] < 5:
            raise RuntimeError("Fewer than five independent renderer-stat samples were collected.")
        numeric = [k for k in KEYS if k not in (
            "canvas_mode","wallpaper_mode","updated_at_uptime_ms","active_ponies"
        )]
        for field in numeric:
            values = [float(s[field]) for s in report["samples"]
                      if isinstance(s.get(field),(int,float))]
            if values:
                report["summary"][field] = {
                    "mean":round(statistics.mean(values),2),
                    "median":round(statistics.median(values),2),
                    "min":round(min(values),2),
                    "max":round(max(values),2)}
        report["canvas_mode"] = report["samples"][-1].get("canvas_mode")
        report["wallpaper_mode"] = report["samples"][-1].get("wallpaper_mode")
        report["active_ponies"] = report["samples"][-1].get("active_ponies")
        report["status"] = "success"
    except Exception as exc:
        error = str(exc)
        report["status"] = "failed"
        report["error"] = error
        print("Benchmark failed:",error,file=sys.stderr)
    finally:
        capture_diagnostics(report)
        (OUT/"benchmark.json").write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding="utf-8")
        lines = [
            "# Pony Chaos — Android Emulator benchmark","",
            "- Status: **"+report["status"]+"**",
            "- Device: "+str(report.get("device")),
            "- Preview active: "+str(report.get("preview_started",False)),
            "- Canvas: "+str(report.get("canvas_mode")),
            "- Samples: "+str(report.get("sample_count",0)),"",
            "| Metric | Mean | Median | Min | Max |","|---|---:|---:|---:|---:|"
        ]
        for metric,values in report.get("summary",{}).items():
            lines.append("| "+metric+" | "+str(values["mean"])+" | "+str(values["median"])+" | "+
                         str(values["min"])+" | "+str(values["max"])+" |")
        if error:
            lines.extend(["","Error: "+error])
        if report.get("crash_markers"):
            lines.extend(["","Crash/ANR markers were found in logcat."])
        lines.extend(["","Raw diagnostics: logcat.txt, wallpaper-dumpsys.txt, ui.xml, screen.png."])
        (OUT/"summary.md").write_text("\n".join(lines)+"\n",encoding="utf-8")
        print((OUT/"summary.md").read_text(encoding="utf-8"))
    return 1 if error else 0

if __name__ == "__main__":
    sys.exit(main())
