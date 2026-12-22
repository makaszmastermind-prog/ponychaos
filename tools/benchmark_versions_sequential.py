#!/usr/bin/env python3
"""Run several Pony Chaos APKs sequentially on one already-booted emulator."""
import argparse, json, statistics, subprocess, sys, time
from pathlib import Path

PACKAGE = "org.example.ponywallpaper"
OUT = Path("emulator-benchmark")

def adb(*args, check=False):
    p = subprocess.run(["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                       text=True, check=False)
    if check and p.returncode:
        raise RuntimeError("adb " + " ".join(args) + " failed: " + p.stderr.strip())
    return p.stdout

def close_previous_preview(package):
    # Exit the preview and stop that build's service. Keep packages installed:
    # uninstalling between versions made Pixel Launcher enter an ANR state.
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(2)
    adb("shell", "am", "force-stop", package)
    adb("shell", "am", "force-stop", "com.android.wallpaper.livepicker")
    time.sleep(3)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--version", action="append", required=True,
        help="VERSION=PACKAGE_ID=APK_PATH; repeat in the desired order."
    )
    parser.add_argument("--warmup-seconds", type=int, default=20)
    parser.add_argument("--measure-seconds", type=int, default=60)
    parser.add_argument("--sample-interval-seconds", type=int, default=4)
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)

    sequence = []
    for item in args.version:
        parts = item.split("=", 2)
        if len(parts) != 3:
            parser.error("--version must be VERSION=PACKAGE_ID=APK_PATH")
        version, package, apk = parts
        if not version or not package or not Path(apk).is_file():
            parser.error("Missing version, package ID or APK file: " + item)
        sequence.append((version, package, str(Path(apk).resolve())))

    adb("wait-for-device", check=True)
    adb("shell", "svc", "power", "stayon", "true", check=False)
    adb("shell", "settings", "put", "system", "screen_off_timeout", "1800000", check=False)
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP", check=False)

    device = {
        "model": adb("shell", "getprop", "ro.product.model").strip(),
        "android": adb("shell", "getprop", "ro.build.version.release").strip(),
        "api": adb("shell", "getprop", "ro.build.version.sdk").strip(),
        "screen": adb("shell", "wm", "size").strip(),
        "density": adb("shell", "wm", "density").strip(),
    }

    # Install every distinct application ID before the benchmark starts. No
    # package removal/replacement is performed between measurement runs.
    installed_packages = set()
    for version, package, apk in sequence:
        if package in installed_packages:
            continue
        print(f"Preinstalling {version} as {package}", flush=True)
        adb("install", apk, check=True)
        installed_packages.add(package)

    # Let PackageManager and Pixel Launcher finish the initial package additions.
    adb("shell", "input", "keyevent", "KEYCODE_HOME", check=False)
    time.sleep(12)

    results = []
    failures = []
    previous_package = None
    for index, (version, package, apk) in enumerate(sequence, start=1):
        print(f"\n===== {index}/{len(sequence)}: Pony Chaos {version} ({package}) =====", flush=True)
        if previous_package is not None:
            close_previous_preview(previous_package)
        output_dir = OUT / version.replace("/", "_") / f"run-{index}"
        output_dir.mkdir(parents=True, exist_ok=True)
        harness_script = Path(__file__).resolve().with_name("benchmark_wallpaper_emulator.py")
        command = [
            sys.executable, str(harness_script),
            "--apk", apk,
            "--package", package,
            "--service-class", "org.example.ponywallpaper.PonyWallpaperService",
            "--skip-install",
            "--warmup-seconds", str(args.warmup_seconds),
            "--measure-seconds", str(args.measure_seconds),
            "--sample-interval-seconds", str(args.sample_interval_seconds),
            "--output-dir", str(output_dir),
        ]

        with (output_dir / "runner.log").open("w", encoding="utf-8") as log:
            process = subprocess.Popen(
                command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                text=True, bufsize=1
            )
            assert process.stdout is not None
            for line in process.stdout:
                log.write(line)
                log.flush()
                print(line.rstrip(), flush=True)
            return_code = process.wait()

        report_path = output_dir / "benchmark.json"
        report = json.loads(report_path.read_text(encoding="utf-8")) if report_path.exists() else {
            "status": "failed", "error": "Measurement script did not create benchmark.json"
        }
        entry = {
            "sequence": index, "version": version, "package": package, "apk": apk,
            "status": report.get("status", "failed"),
            "sample_count": report.get("sample_count", 0),
            "summary": report.get("summary", {}),
            "canvas_mode": report.get("canvas_mode"),
            "wallpaper_mode": report.get("wallpaper_mode"),
            "error": report.get("error"), "output_dir": str(output_dir),
        }
        results.append(entry)
        if return_code != 0 or entry["status"] != "success":
            failures.append(version)

        previous_package = package

    aggregate = {
        "status": "success" if not failures else "completed-with-failures",
        "device": device,
        "measurement": {
            "warmup_seconds": args.warmup_seconds,
            "measure_seconds": args.measure_seconds,
            "sample_interval_seconds": args.sample_interval_seconds,
            "same_emulator_for_all_versions": True,
            "unique_package_ids_preinstalled": True,
            "packages_retained_during_sequence": True,
        },
        "results": results, "failed_versions": failures,
    }
    (OUT / "sequential-benchmark.json").write_text(
        json.dumps(aggregate, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    lines = [
        "# Pony Chaos — sequential Android Emulator benchmark", "",
        f"- Emulator: {device}",
        "- All versions ran sequentially on the same virtual device.",
        "- Each version used its own package ID; no package was uninstalled between runs.",
        f"- Warm-up: {args.warmup_seconds}s; measurement: {args.measure_seconds}s.",
        "",
        "| Run | Version | Status | Samples | FPS median | Frame ms median | Scene ms median | Sky ms median | Panorama ms median |",
        "|---:|---|---|---:|---:|---:|---:|---:|---:|",
    ]
    def med(entry, metric):
        value = entry.get("summary", {}).get(metric, {}).get("median")
        return f"{value:.2f}" if isinstance(value, (int, float)) else "—"
    for item in results:
        lines.append(
            f"| {item['sequence']} | {item['version']} | {item['status']} | {item['sample_count']} | "
            f"{med(item,'fps')} | {med(item,'frame_ms')} | {med(item,'canvas_scene_ms')} | "
            f"{med(item,'sky_ms')} | {med(item,'panorama_ms')} |"
        )
    lines.extend(["", "## Details", ""])
    for item in results:
        lines.extend([f"### {item['sequence']}. {item['version']} — {item['status']}", ""])
        for metric, values in item.get("summary", {}).items():
            lines.append(f"- {metric}: median {values.get('median')}; mean {values.get('mean')}.")
        if item.get("error"):
            lines.append("- Error: " + str(item["error"]))
        lines.append("")
    lines.append("Raw per-run JSON, logcat, screenshot and wallpaper dumps are stored in each run directory.")
    (OUT / "summary.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n" + (OUT / "summary.md").read_text(encoding="utf-8"))
    return 1 if failures else 0

if __name__ == "__main__":
    sys.exit(main())
