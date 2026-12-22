#!/usr/bin/env python3
"""Run Pony Chaos live wallpaper on an Android CI emulator and collect diagnostics."""
import argparse, json, re, statistics, subprocess, sys, time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "org.example.ponywallpaper"
COMPONENT = PACKAGE + "/" + PACKAGE + ".PonyWallpaperService"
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

def adb(*args, check=True, binary=False):
    p = subprocess.run(["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                       text=not binary, check=False)
    if check and p.returncode:
        raise RuntimeError("adb " + " ".join(args) + " failed: " + str(p.stderr))
    return p.stdout

def ui_dump():
    adb("shell", "uiautomator", "dump", "/sdcard/ponychaos-ui.xml", check=False)
    return adb("shell", "cat", "/sdcard/ponychaos-ui.xml", check=False)

def tap_ui(pattern, exact=()):
    try:
        root = ET.fromstring(ui_dump())
    except (ET.ParseError, TypeError):
        return None
    options = []
    for node in root.iter("node"):
        label = " ".join((node.attrib.get("text", ""), node.attrib.get("content-desc", ""))).strip()
        bounds = re.search(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
        if label and re.search(pattern, label, re.IGNORECASE) and bounds:
            options.append((label, tuple(map(int, bounds.groups()))))
    if not options:
        return None
    exact = {s.casefold() for s in exact}
    options.sort(key=lambda x: (x[0].casefold() not in exact, len(x[0])))
    label, (x1, y1, x2, y2) = options[0]
    adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
    print("Tapped system UI:", label)
    return label

def read_stats():
    raw = adb("shell", "run-as", PACKAGE, "cat", STATS_FILE, check=False)
    if not isinstance(raw, str) or "<map" not in raw:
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

def get_device_info():
    props = {"model":"ro.product.model", "android":"ro.build.version.release",
             "api":"ro.build.version.sdk", "abi":"ro.product.cpu.abi"}
    result = {k:str(adb("shell","getprop",v)).strip() for k,v in props.items()}
    result["screen"] = str(adb("shell","wm","size")).strip()
    result["density"] = str(adb("shell","wm","density")).strip()
    return result

def save_diagnostics(report):
    OUT.mkdir(exist_ok=True)
    (OUT/"ui.xml").write_text(str(ui_dump()), encoding="utf-8")
    wallpaper = str(adb("shell","dumpsys","wallpaper",check=False))
    (OUT/"wallpaper-dumpsys.txt").write_text(wallpaper, encoding="utf-8")
    logs = str(adb("logcat","-d","-v","threadtime","PonyChaos:V","AndroidRuntime:E",check=False))
    (OUT/"logcat.txt").write_text(logs, encoding="utf-8")
    shot = subprocess.run(["adb","exec-out","screencap","-p"],stdout=subprocess.PIPE,check=False)
    if shot.returncode == 0 and shot.stdout:
        (OUT/"screen.png").write_bytes(shot.stdout)
    report["crash_markers"] = [line for line in logs.splitlines()
        if any(s in line for s in ("FATAL EXCEPTION","Fatal signal","ANR in "))][:30]
    report["wallpaper_service_seen"] = PACKAGE in wallpaper and "PonyWallpaperService" in wallpaper

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True)
    parser.add_argument("--warmup-seconds", type=int, default=20)
    parser.add_argument("--measure-seconds", type=int, default=45)
    parser.add_argument("--sample-interval-seconds", type=int, default=5)
    args = parser.parse_args()
    OUT.mkdir(exist_ok=True)
    report = {"status":"starting","apk":args.apk,"device":{},"samples":[],"summary":{}}
    error = None
    try:
        adb("wait-for-device")
        report["device"] = get_device_info()
        adb("shell","svc","power","stayon","true",check=False)
        adb("shell","settings","put","system","screen_off_timeout","1800000",check=False)
        adb("shell","input","keyevent","KEYCODE_WAKEUP",check=False)
        adb("shell","input","keyevent","82",check=False)
        adb("logcat","-c",check=False)
        adb("install","-r",args.apk)
        adb("shell","am","start","-a","android.service.wallpaper.CHANGE_LIVE_WALLPAPER",
            "--ecn","android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT",COMPONENT)
        set_button = None
        deadline = time.time() + 35
        while time.time() < deadline and set_button is None:
            set_button = tap_ui(r"set wallpaper|set as wallpaper|установить обои")
            if set_button is None:
                time.sleep(1)
        if set_button is None:
            raise RuntimeError("System wallpaper preview did not show a Set wallpaper button.")
        time.sleep(2)
        home_button = tap_ui(r"home screen|домашний экран|главный экран",
                             exact=("Home screen","Домашний экран","Главный экран"))
        if home_button is None:
            adb("shell","am","start","-a","android.intent.action.MAIN",
                "-c","android.intent.category.HOME",check=False)
        active = False
        for _ in range(20):
            dump = str(adb("shell","dumpsys","wallpaper",check=False))
            pid = str(adb("shell","pidof",PACKAGE+":wallpaper",check=False)).strip()
            if (PACKAGE in dump and "PonyWallpaperService" in dump) or pid:
                active = True
                break
            time.sleep(2)
        if not active:
            raise RuntimeError("PonyWallpaperService did not become active after applying the wallpaper.")
        report["status"] = "wallpaper-active"
        print("Warm-up:", args.warmup_seconds, "seconds")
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
        if report["sample_count"] < 3:
            raise RuntimeError("Fewer than three renderer diagnostic samples were collected.")
        numeric = [k for k in KEYS if k not in (
            "canvas_mode","wallpaper_mode","updated_at_uptime_ms","active_ponies"
        )]
        for field in numeric:
            values = [float(s[field]) for s in report["samples"] if isinstance(s.get(field),(int,float))]
            if values:
                report["summary"][field] = {
                    "mean":round(statistics.mean(values),2),
                    "min":round(min(values),2),"max":round(max(values),2)}
        report["canvas_mode"] = report["samples"][-1].get("canvas_mode")
        report["wallpaper_mode"] = report["samples"][-1].get("wallpaper_mode")
        report["active_ponies"] = report["samples"][-1].get("active_ponies")
        report["status"] = "success"
    except Exception as exc:
        error = str(exc)
        report["status"] = "failed"
        report["error"] = error
        print("Benchmark failed:", error, file=sys.stderr)
    finally:
        save_diagnostics(report)
        (OUT/"benchmark.json").write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding="utf-8")
        lines = ["# Pony Chaos — Android Emulator benchmark", "",
                 "- Status: **"+report["status"]+"**",
                 "- Device: "+str(report.get("device")),
                 "- Samples: "+str(report.get("sample_count",0)), "",
                 "| Metric | Mean | Min | Max |","|---|---:|---:|---:|"]
        for metric, values in report.get("summary",{}).items():
            lines.append("| "+metric+" | "+str(values["mean"])+" | "+str(values["min"])+" | "+str(values["max"])+" |")
        if error:
            lines.extend(["","Error: "+error])
        if report.get("crash_markers"):
            lines.extend(["","Crash markers were found in logcat."])
        lines.extend(["","Raw diagnostics: logcat.txt, wallpaper-dumpsys.txt, ui.xml, screen.png."])
        (OUT/"summary.md").write_text("\n".join(lines)+"\n",encoding="utf-8")
        print((OUT/"summary.md").read_text(encoding="utf-8"))
    return 1 if error else 0

if __name__ == "__main__":
    sys.exit(main())
