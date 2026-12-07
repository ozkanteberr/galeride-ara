"""Validate and summarize the final physical-device A15 measurements."""
from collections import Counter
import hashlib
import json
import math
from pathlib import Path
import shutil
import statistics

source = Path("tmp/a15/redmi/remaining.json")
report = json.loads(source.read_text("utf8"))
assert report["status"] == "passed"
assert report["ui_samples"] == 90 and len(report["ui_times"]) == 90
assert report["warmup_queries"] == 5 and report["created_test_photos"] == 200
assert report["cleanup_failures"] == []
assert report["reference_vector_comparisons"] == 200
base = Path("evaluation/a14")
for name, digest in json.loads((base / "frozen.json").read_text("utf8")).items():
    assert hashlib.sha256((base / name).read_bytes()).hexdigest() == digest
queries = list(map(json.loads, (base / "queries.jsonl").read_text("utf8").splitlines()))
images = list(map(json.loads, (base / "images.jsonl").read_text("utf8").splitlines()))
expected = {q["query_id"]: 3 for q in queries if q["split"] == "test"}
assert Counter(r["query_id"] for r in report["ui_times"]) == expected
assert [r["order"] for r in report["ui_times"]] == list(range(90))
assert len(report["phases"]) == 200
assert {r["image_id"] for r in report["phases"]} == {r["image_id"] for r in images}

def stats(values):
    assert values and all(math.isfinite(v) and v >= 0 for v in values)
    ordered = sorted(values)
    return dict(n=len(values), mean=statistics.mean(values),
                p50=ordered[math.ceil(.5 * len(values)) - 1],
                p95=ordered[math.ceil(.95 * len(values)) - 1])

cleanup_file = source.parent / "cleanup.json"
cleanup = json.loads(cleanup_file.read_text("utf8"))
assert cleanup["status"] == "passed"
assert cleanup["remaining_test_photos"] == cleanup["remaining_test_catalog_rows"] == 0

summary = dict(status="passed", device=report["device"], api=report["api"],
               model_revision=report["model_revision"],
               ui_visible_ms=stats([r["duration_ms"] for r in report["ui_times"]]),
               phase_ms={key: stats([r[key] for r in report["phases"]])
                         for key in ["decode_exif_ms", "preprocessing_ms", "inference_ms",
                                     "normalization_ms", "room_transaction_ms"]},
               poll_interval_ms=report["poll_interval_ms"],
               ui_observation=report["ui_observation"], cleanup_verified=True)
target = Path("evaluation/a15/redmi")
target.mkdir(parents=True, exist_ok=True)
shutil.copyfile(source, target / "remaining.json")
shutil.copyfile(cleanup_file, target / "cleanup.json")
phase_source = Path("tmp/a15/redmi/completed-phases.json")
if report.get("phase_measurement_source"):
    assert phase_source.is_file()
    original = json.loads(phase_source.read_text("utf8"))
    assert original["phases"] == report["phases"]
    assert original["reference_vector_comparisons"] == 200
    shutil.copyfile(phase_source, target / "completed-phases.json")
    summary["phase_measurement_source"] = "completed-phases.json"
    summary["separate_phase_and_ui_passes"] = True
(target / "remaining_summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", "utf8")
print(json.dumps(summary, ensure_ascii=False, indent=2))
