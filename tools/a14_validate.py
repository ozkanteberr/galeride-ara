"""Validate evaluation inputs. --freeze requires complete visual judgments and blind rechecks."""
import argparse
import csv
import hashlib
import json
from pathlib import Path
from collections import Counter

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--freeze", action="store_true")
    args = parser.parse_args()
    base = Path("evaluation/a14")
    images = list(map(json.loads, (base / "images.jsonl").read_text("utf8").splitlines()))
    queries = list(map(json.loads, (base / "queries.jsonl").read_text("utf8").splitlines()))
    image_ids = {i["image_id"] for i in images}
    query_ids = {q["query_id"] for q in queries}
    assert len(images) == len(image_ids) == 200
    assert len(queries) == len(query_ids) == 45
    assert Counter(q["split"] for q in queries) == {"dev": 10, "test": 30, "control": 5}
    groups = {}
    for query in queries:
        group = query["semantic_group"]
        assert group not in groups or groups[group] == query["split"]
        groups[group] = query["split"]
    rows = list(csv.DictReader((base / "judgments.tsv").open(encoding="utf8"), delimiter="\t"))
    assert {(r["query_id"], r["image_id"]) for r in rows} == {(q, i) for q in query_ids for i in image_ids}
    assert len(rows) == 9000
    assert all(r["grade"] in ("", "0", "1", "2") and r["review_grade"] in ("", "0", "1", "2") for r in rows)
    qrels = list(csv.DictReader((base / "qrels.tsv").open(encoding="utf8"), delimiter="\t"))
    assert qrels == [{k: r[k] for k in ("query_id", "image_id", "grade")} for r in rows], "qrels differ from judgments"
    assert Counter(q["category"] for q in queries if q["kind"] == "positive") == dict.fromkeys(["object", "scene", "color", "action", "relation"], 8)
    completed = sum(r["grade"] != "" for r in rows)
    reviewed = sum(r["review_grade"] != "" for r in rows)
    if args.freeze:
        assert completed == 9000, "Visual judgments incomplete"
        assert reviewed >= 900, "At least 900 blind rechecks required"
        assert all(r["review_grade"] in ("", r["grade"]) or r["note"].strip() for r in rows), "Explain disagreements"
        for query in queries:
            grades = [int(r["grade"]) for r in rows if r["query_id"] == query["query_id"]]
            assert 2 in grades if query["kind"] == "positive" else max(grades) == 0
        for image in images:
            source = Path("tmp/a14/images") / (image["image_id"] + ".jpg")
            assert hashlib.sha256(source.read_bytes()).hexdigest() == image["sha256"]
        files = ["images.jsonl", "queries.jsonl", "judgments.tsv", "qrels.tsv", "selected_ids.json", "annotation_method.json", "sources.json"]
        manifest = {name: hashlib.sha256((base / name).read_bytes()).hexdigest() for name in files}
        (base / "frozen.json").write_text(json.dumps(manifest, indent=2), "utf8")
    print(f"Validated 200 images / 45 queries / 9000 pairs; labeled {completed}; rechecked {reviewed}")

if __name__ == "__main__":
    main()
