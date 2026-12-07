"""Run controlled A13/A15 checks on an explicitly selected Android device."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import zipfile
from a11_install_model import install

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--phase", choices=["screen", "cold", "measure", "regression", "delta", "remaining", "remaining-ui", "cleanup"], required=True)
    parser.add_argument("--output", type=Path, default=Path("tmp/a15/redmi"))
    args = parser.parse_args()
    adb = [args.adb, "-s", args.serial]
    args.output.mkdir(parents=True, exist_ok=True)
    def run(*command, timeout=180):
        return subprocess.check_output(adb + list(command), timeout=timeout).decode("utf8", errors="replace")
    def instrument(name, phase=None, repetition=None):
        command = ["shell", "am", "instrument", "-w", "-r", "-e", "class", name]
        if phase:
            command += ["-e", "a15Phase", phase, "-e", "a15Repetition", str(repetition)]
        command += ["com.galeriara.test/androidx.test.runner.AndroidJUnitRunner"]
        text = run(*command, timeout=2400)
        log = args.output / f"{args.phase}-{repetition}.txt"
        log.write_text(text, "utf8")
        print(text, flush=True)
        if "OK (" not in text or "FAILURES!!!" in text or "INSTRUMENTATION_FAILED" in text or "Process crashed" in text:
            raise RuntimeError(f"Device test failed; see {log}")
    def retrieve(name):
        raw = subprocess.check_output(adb + ["exec-out", "run-as", "com.galeriara", "cat", f"files/a15/{name}"])
        (args.output / name).write_bytes(raw)
    if args.phase == "screen":
        instrument("com.galeriara.evaluation.A13ScreenDeviceTest")
        retrieve("screen.json")
    elif args.phase == "cold":
        for i in range(3):
            instrument("com.galeriara.evaluation.A15DeviceEvaluationTest#evaluate", "cold", i)
            retrieve(f"cold-{i}.json")
        pids = {json.loads((args.output / f"cold-{i}.json").read_text("utf8"))["pid"] for i in range(3)}
        assert len(pids) == 3, "Cold repetitions must use distinct processes"
    elif args.phase == "cleanup":
        instrument("com.galeriara.evaluation.A15RemainingMeasurementsTest#verifyFixturesCleaned")
        retrieve("cleanup.json")
    elif args.phase in ("remaining", "remaining-ui"):
        base = Path("evaluation/a14")
        frozen = json.loads((base / "frozen.json").read_text("utf8"))
        for name, expected in frozen.items():
            assert hashlib.sha256((base / name).read_bytes()).hexdigest() == expected, name
        archive = Path("tmp/a15/evaluation.zip")
        with zipfile.ZipFile(archive) as dataset:
            for name in ["images.jsonl", "queries.jsonl"]:
                assert dataset.read(name) == (base / name).read_bytes()
            for row in map(json.loads, (base / "images.jsonl").read_text("utf8").splitlines()):
                data = dataset.read(row["image_id"] + ".jpg")
                assert hashlib.sha256(data).hexdigest() == row["sha256"]
        install(adb, archive, "evaluation.zip", hashlib.sha256(archive.read_bytes()).hexdigest())
        instrument("com.galeriara.evaluation.A15RemainingMeasurementsTest#measurePhasesAndVisibleSearches", "reuse_phases" if args.phase == "remaining-ui" else "remaining")
        retrieve("remaining.json")
    elif args.phase == "delta":
        instrument("com.galeriara.evaluation.A15DeviceEvaluationTest#addAndDeleteControlledPhoto")
        retrieve("delta.json")
    elif args.phase == "regression":
        instrument("com.galeriara.data.vectors.RoomVectorRepositoryInstrumentedTest,com.galeriara.data.indexing.IncrementalIndexInstrumentedTest,com.galeriara.data.vectors.AccessibleSearchVectorsTest")
    else:
        base = Path("evaluation/a14")
        frozen = json.loads((base / "frozen.json").read_text("utf8"))
        for name, expected in frozen.items():
            assert hashlib.sha256((base / name).read_bytes()).hexdigest() == expected, name
        archive = Path("tmp/a15/evaluation.zip")
        with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_STORED) as target:
            for name in ["images.jsonl", "queries.jsonl"]:
                target.write(base / name, name)
            for row in map(json.loads, (base / "images.jsonl").read_text("utf8").splitlines()):
                image = Path("tmp/a14/images") / (row["image_id"] + ".jpg")
                assert hashlib.sha256(image.read_bytes()).hexdigest() == row["sha256"]
                target.write(image, image.name)
        install(adb, archive, "evaluation.zip", hashlib.sha256(archive.read_bytes()).hexdigest())
        (args.output / "battery-before.txt").write_text(run("shell", "dumpsys", "battery"), "utf8")
        instrument("com.galeriara.evaluation.A15DeviceEvaluationTest#evaluate", "measure")
        for name in ["device.json", "timings.json", "B2_runs.jsonl"]:
            retrieve(name)
        (args.output / "battery-after.txt").write_text(run("shell", "dumpsys", "battery"), "utf8")
        subprocess.run([sys.executable, "tools/a15_evaluate.py", "--runs", str(args.output / "B2_runs.jsonl"),
                        "--output", "evaluation/a15/B2.json"], check=True)

if __name__ == "__main__":
    main()
