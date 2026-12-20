"""Measure the current version on a phone with the A15 backend protocol and compare it with A15.

python tools/current_device_check.py --serial <adb serial> --adb <path to adb> [--phase backend|screen]

Installs the debug and test APKs (build them first: gradlew :app:assembleDebug :app:assembleDebugAndroidTest),
copies the frozen evaluation archive into the app and runs one phase, writing evaluation/current_device/<device>/:
  backend  CurrentVersionDeviceTest: device.json, timings.json, B3_device_runs.jsonl, B3_device.json
  screen   CurrentVersionScreenTest: screen.json (visible-result and find-similar times)
summary.json puts this version next to the A15 numbers of evaluation/a15/redmi when the device matches.
Both tests read the 200 photos from the app's controlled test provider: the personal gallery is not touched.
"""
import argparse
import hashlib
import json
from pathlib import Path
import statistics
import subprocess
import sys

from a11_install_model import install

ROOT = Path(__file__).resolve().parents[1]
APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
TEST_APK = ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
ARCHIVE = ROOT / "tmp/a15/evaluation.zip"
TESTS = {
    "backend": ("com.galeriara.evaluation.CurrentVersionDeviceTest#measureIndexAndSearch", ["device.json", "timings.json", "B3_device_runs.jsonl"]),
    "screen": ("com.galeriara.evaluation.CurrentVersionScreenTest#measureVisibleSearches", ["screen.json"]),
}


def stats(values):
    values = sorted(values)
    pick = lambda q: values[min(len(values) - 1, int(round(q * (len(values) - 1))))]
    return dict(n=len(values), mean=statistics.fmean(values), p50=statistics.median(values), p95=pick(0.95))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--phase", choices=sorted(TESTS), default="backend")
    args = parser.parse_args()
    test, results = TESTS[args.phase]
    adb = [args.adb, "-s", args.serial]

    def run(*command, timeout=600):
        return subprocess.check_output(adb + list(command), timeout=timeout).decode("utf8", errors="replace")

    for apk in (APK, TEST_APK):
        print(run("install", "-r", "-t", str(apk), timeout=900).strip().splitlines()[-1])
    install(adb, ARCHIVE, "evaluation.zip", hashlib.sha256(ARCHIVE.read_bytes()).hexdigest())
    model = run("shell", "getprop", "ro.product.model").strip()
    out = ROOT / "evaluation/current_device" / model.replace(" ", "_")
    out.mkdir(parents=True, exist_ok=True)
    (out / f"{args.phase}-battery-before.txt").write_text(run("shell", "dumpsys", "battery"), "utf8")
    if args.phase == "screen":
        # MIUI refuses activities the app starts from the background: bring it to the front the normal way.
        run("shell", "am", "start", "-W", "-n", "com.galeriara/.MainActivity")
    log = run("shell", "am", "instrument", "-w", "-r", "-e", "class", test,
              "com.galeriara.test/androidx.test.runner.AndroidJUnitRunner", timeout=3600)
    (out / f"{args.phase}-instrument.txt").write_text(log, "utf8")
    (out / f"{args.phase}-battery-after.txt").write_text(run("shell", "dumpsys", "battery"), "utf8")
    for name in results:
        data = subprocess.run(adb + ["exec-out", "run-as", "com.galeriara", "cat", f"files/current/{name}"],
                              capture_output=True, check=True).stdout
        (out / name).write_bytes(data)
    if "OK (1 test)" not in log:
        sys.exit(f"Device test failed; see {out / (args.phase + '-instrument.txt')}")
    if args.phase == "backend":
        subprocess.run([sys.executable, str(ROOT / "tools/a15_evaluate.py"), "--runs", str(out / "B3_device_runs.jsonl"),
                    "--output", str(out / "B3_device.json")], check=True, cwd=ROOT)

    summarize(out)


def summarize(out):
    summary = {}
    previous = json.loads((ROOT / "evaluation/a15/redmi/summary.json").read_text("utf8"))
    previous_ui = json.loads((ROOT / "evaluation/a15/redmi/remaining_summary.json").read_text("utf8"))
    if (out / "device.json").exists():
        device = json.loads((out / "device.json").read_text("utf8"))
        timings = json.loads((out / "timings.json").read_text("utf8"))
        quality = json.loads((out / "B3_device.json").read_text("utf8"))
        summary["current"] = dict(
            device=device["device"], api=device["api"],
            initial_index_seconds=device["initial_index_ms"] / 1000,
            seconds_per_photo=device["initial_index_ms"] / 1000 / 200,
            unchanged_refresh_ms=device["unchanged_refresh_ms"],
            single_change_ms=device["single_change_ms"],
            search_ms=stats([t["duration_ms"] for t in timings]),
            encoding_ms=stats([t["encoding_ms"] for t in timings]),
            ranking_ms=stats([t["ranking_ms"] for t in timings]),
            index_load_ms=device["index_load_ms"],
            max_sampled_pss_mib=device["max_sampled_pss_kib"] / 1024,
            first_launch_model_check_ms=device["first_launch_model_check_ms"],
            visual_open_ms=device["visual_open_ms"], text_open_ms=device["text_open_ms"],
            query_image_encoder_calls=device["query_image_encoder_calls"],
            test_quality=quality["aggregate"]["test"],
        )
        same_device = previous["device"] == device["device"]
    if (out / "screen.json").exists():
        screen = json.loads((out / "screen.json").read_text("utf8"))
        summary.setdefault("current", {}).update(
            ui_visible_ms=stats([t["duration_ms"] for t in screen["ui_times"]]),
            similar_ui_visible_ms=stats([t["duration_ms"] for t in screen["similar_ui_times"]]),
        )
        same_device = previous["device"] == screen["device"]
    if summary and same_device:
        summary["previous_a15"] = dict(
            initial_index_seconds=previous["initial_index_seconds"],
            seconds_per_photo=previous["initial_index_seconds"] / 200,
            unchanged_refresh_ms=previous["unchanged_refresh_ms"],
            search_ms=previous["backend_ms"]["duration_ms"],
            encoding_ms=previous["backend_ms"]["encoding_ms"],
            max_sampled_pss_mib=previous["max_sampled_pss_mib"],
            ui_visible_ms=previous_ui["ui_visible_ms"],
        )
    (out / "summary.json").write_text(json.dumps(summary, indent=2, ensure_ascii=False), "utf8")
    print(json.dumps(summary, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
