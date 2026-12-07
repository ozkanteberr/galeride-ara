"""Calibrate a UI-only cosine filter on frozen development queries, then report holdout results."""
import argparse
import collections
import csv
import hashlib
import json
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runs", type=Path, default=Path("tmp/a15/redmi/B2_runs.jsonl"))
    parser.add_argument("--output", type=Path, default=Path("docs/validation/SEARCH_FILTER.json"))
    args = parser.parse_args()
    base = Path("evaluation/a14")
    frozen = json.loads((base / "frozen.json").read_text("utf8"))
    for name, digest in frozen.items():
        assert hashlib.sha256((base / name).read_bytes()).hexdigest() == digest, name
    queries = [json.loads(line) for line in (base / "queries.jsonl").read_text("utf8").splitlines()]
    grades = collections.defaultdict(dict)
    for row in csv.DictReader((base / "qrels.tsv").open(encoding="utf8"), delimiter="\t"):
        grades[row["query_id"]][row["image_id"]] = int(row["grade"])
    runs = collections.defaultdict(list)
    for line in args.runs.read_text("utf8").splitlines():
        row = json.loads(line)
        runs[row["query_id"]].append(row)
    for rows in runs.values():
        rows.sort(key=lambda row: row["rank"])
    assert set(runs) == {q["query_id"] for q in queries}

    def measure(minimum, gap, selected):
        tp = fp = fn = returned = hits = empty = 0
        for query in selected:
            qid = query["query_id"]
            rows = runs[qid]
            cutoff = max(minimum, rows[0]["similarity"] - gap)
            kept = [row for row in rows[:30] if row["similarity"] >= cutoff]
            found = sum(grades[qid][row["image_id"]] == 2 for row in kept)
            tp += found
            fp += len(kept) - found
            fn += sum(g == 2 for g in grades[qid].values()) - found
            returned += len(kept)
            hits += found > 0
            empty += not kept
        precision = tp / (tp + fp) if tp + fp else 0
        recall = tp / (tp + fn) if tp + fn else 0
        f05 = 1.25 * precision * recall / (.25 * precision + recall) if precision + recall else 0
        return dict(precision=precision, recall=recall, f05=f05, mean_results=returned / len(selected),
                    hit_rate=hits / len(selected), empty_queries=empty, queries=len(selected))

    dev = [q for q in queries if q["split"] == "dev"]
    candidates = [(minimum / 100, gap / 100) for minimum in range(10, 36) for gap in range(1, 16)]
    def objective(pair):
        result = measure(*pair, dev)
        return result["f05"], result["precision"], -result["mean_results"], -pair[1], pair[0]
    minimum, gap = max(candidates, key=objective)
    report = dict(model_revision="b01d72b7de9160a38730f6a8102bbbcbc799bb5a153caf9df6e21eec302a310d",
                  run_sha256=hashlib.sha256(args.runs.read_bytes()).hexdigest(), data_hashes=frozen,
                  selection="Development queries only; maximize micro F0.5, then precision, then fewer results and narrower gap",
                  grade_rule="Only grade 2 is counted as relevant",
                  label_source="Single AI visual annotator; no human adjudication",
                  minimum_similarity=minimum, maximum_drop_from_best=gap, candidate_limit=30,
                  limitation="Heuristic cosine scores are not confidence probabilities. Relevant results can be removed and unrelated results can remain.",
                  splits={split: dict(baseline=measure(-1, 2, [q for q in queries if q["split"] == split]),
                                      filtered=measure(minimum, gap, [q for q in queries if q["split"] == split]))
                          for split in ("dev", "test", "control")})
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", "utf8")
    print(json.dumps({"minimum": minimum, "gap": gap, "splits": report["splits"]}, indent=2))


if __name__ == "__main__":
    main()
