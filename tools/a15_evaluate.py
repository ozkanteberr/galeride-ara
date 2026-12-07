"""Measure B0 or score externally produced retrieval runs against frozen A14 judgments."""
import argparse
import csv
import hashlib
import json
import math
from pathlib import Path
import re
import unicodedata


def tokens(text):
    text = unicodedata.normalize("NFC", text).translate(str.maketrans({"I": "ı", "İ": "i"})).lower()
    return set(re.findall(r"[^\W_]+", text, flags=re.UNICODE))


def metrics(order, grades):
    relevant = sum(g == 2 for g in grades.values())
    result = {}
    for k in (5, 10):
        found = sum(grades[i] == 2 for i in order[:k])
        result[f"recall@{k}"] = found / relevant if relevant else None
        result[f"hit@{k}"] = int(found > 0)
    result["precision@5"] = sum(grades[i] == 2 for i in order[:5]) / 5
    def dcg(values):
        return sum((2 ** g - 1) / math.log2(rank + 2) for rank, g in enumerate(values))
    ideal = dcg(sorted(grades.values(), reverse=True)[:10])
    result["ndcg@10"] = dcg([grades[i] for i in order[:10]]) / ideal if ideal else None
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runs", type=Path, help="JSONL with query_id,image_id,rank,similarity,method_id")
    parser.add_argument("--output", type=Path, default=Path("evaluation/a15/B0.json"))
    args = parser.parse_args()
    base = Path("evaluation/a14")
    frozen = json.loads((base / "frozen.json").read_text("utf8"))
    for name, expected in frozen.items():
        assert hashlib.sha256((base / name).read_bytes()).hexdigest() == expected, name
    images = list(map(json.loads, (base / "images.jsonl").read_text("utf8").splitlines()))
    queries = list(map(json.loads, (base / "queries.jsonl").read_text("utf8").splitlines()))
    image_ids = {r["image_id"] for r in images}
    query_ids = {q["query_id"] for q in queries}
    qrels = {q: {} for q in query_ids}
    for row in csv.DictReader((base / "qrels.tsv").open(encoding="utf8"), delimiter="\t"):
        qrels[row["query_id"]][row["image_id"]] = int(row["grade"])
    assert all(set(grades) == image_ids for grades in qrels.values())
    runs = {q: [] for q in query_ids}
    method = "B0"
    if args.runs:
        rows = list(map(json.loads, args.runs.read_text("utf8").splitlines()))
        assert rows, "Empty run"
        methods = {r["method_id"] for r in rows}
        assert len(methods) == 1, "Score each method separately"
        method = methods.pop()
        for row in rows:
            assert row["query_id"] in query_ids and row["image_id"] in image_ids
            assert isinstance(row["rank"], int) and row["rank"] > 0
            assert math.isfinite(row["similarity"])
            runs[row["query_id"]].append(row)
        assert all(runs.values()), "Missing query run"
        for rows in runs.values():
            assert len({r["image_id"] for r in rows}) == len(rows), "Duplicate result"
            rows.sort(key=lambda r: r["rank"])
            assert [r["rank"] for r in rows] == list(range(1, len(rows) + 1)), "Invalid ranks"
            assert rows == sorted(rows, key=lambda r: (-r["similarity"], r["image_id"])), "Score/tie order mismatch"
    else:
        captions = {r["image_id"]: tokens(" ".join(r["turkish_captions"])) for r in images}
        for query in queries:
            words = tokens(query["text"])
            scored = []
            for image_id, description in captions.items():
                union = words | description
                score = len(words & description) / len(union) if union else 0
                scored.append((image_id, score))
            for rank, (image_id, score) in enumerate(sorted(scored, key=lambda x: (-x[1], x[0])), 1):
                runs[query["query_id"]].append(dict(method_id=method, query_id=query["query_id"], image_id=image_id, rank=rank, similarity=score))
    per_query = {}
    for query in queries:
        rows = runs[query["query_id"]]
        per_query[query["query_id"]] = dict(split=query["split"], category=query["category"],
            metrics=metrics([r["image_id"] for r in rows], qrels[query["query_id"]]),
            returned=len(rows), top_similarity=rows[0]["similarity"] if rows else None)
    aggregate = {}
    for split in ("dev", "test"):
        selected = [v["metrics"] for v in per_query.values() if v["split"] == split]
        assert selected
        aggregate[split] = {k: sum(v[k] for v in selected) / len(selected) for k in selected[0]}
    serialized = "".join(json.dumps(r) + "\n" for query_id in sorted(runs) for r in runs[query_id])
    summary = dict(run_sha256=hashlib.sha256(serialized.encode("utf8")).hexdigest(), method_id=method, status="quality_measured", data_hashes=frozen,
        label_source="single AI visual annotator; no human adjudication",
        aggregate=aggregate, per_query=per_query,
        negative_controls="No abstention threshold selected; top scores reported individually; excluded from positive means")
    args.output.parent.mkdir(exist_ok=True, parents=True)
    args.output.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", "utf8")
    output = Path("tmp/a15") / (method + "_runs.jsonl")
    output.parent.mkdir(exist_ok=True, parents=True)
    output.write_bytes(serialized.encode("utf8"))
    print(json.dumps(aggregate, indent=2))


if __name__ == "__main__":
    main()
