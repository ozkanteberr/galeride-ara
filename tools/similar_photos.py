"""Evaluate "find similar photos" on the frozen A14 gallery and choose its display cutoff.

python tools/similar_photos.py

There are no labels for photo-to-photo similarity, so two photos count as similar when both clearly match
(grade 2) the same positive query. Every photo with at least one such partner is used as a source. The
stored vectors are the shipped FP16-weight visual model's (tools/model_variants.py encode cache).
Writes evaluation/similar_photos.json.
"""
import collections
import csv
import json
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "evaluation/a14"
VECTORS = ROOT / "tmp/variants/images_fp16_weights_full.npy"
DROPS = [0.05, 0.08, 0.10, 0.15]
CHOSEN_DROP = 0.08


def main():
    ids = [json.loads(line)["image_id"] for line in (DATA / "images.jsonl").read_text("utf8").splitlines()]
    queries = {q["query_id"]: q for q in map(json.loads, (DATA / "queries.jsonl").read_text("utf8").splitlines())}
    relevant = collections.defaultdict(set)
    with open(DATA / "qrels.tsv", encoding="utf8") as f:
        for row in csv.DictReader(f, delimiter="\t"):
            if row["grade"] == "2" and queries[row["query_id"]]["kind"] == "positive":
                relevant[row["query_id"]].add(ids.index(row["image_id"]))
    similar = collections.defaultdict(set)
    for photos in relevant.values():
        for photo in photos:
            similar[photo] |= photos - {photo}
    sources = sorted(p for p in similar if similar[p])

    vectors = np.load(VECTORS)
    scores = vectors @ vectors.T
    np.fill_diagonal(scores, -9.0)
    order = np.argsort(-scores, axis=1)
    rng = np.random.default_rng(42)

    def at_k(k):
        return dict(
            hit=float(np.mean([bool(set(order[s, :k]) & similar[s]) for s in sources])),
            precision=float(np.mean([len(set(order[s, :k]) & similar[s]) / k for s in sources])),
            recall=float(np.mean([len(set(order[s, :k]) & similar[s]) / len(similar[s]) for s in sources])),
        )

    random_hit5 = float(np.mean([
        bool(set(rng.choice([i for i in range(len(ids)) if i != s], 5, replace=False)) & similar[s]) for s in sources]))
    cutoffs = {}
    for drop in DROPS:
        shown = [[b for b in order[s, :30] if scores[s, b] >= scores[s, order[s, 0]] - drop] for s in sources]
        cutoffs[str(drop)] = dict(
            precision=float(np.mean([len(set(k) & similar[s]) / len(k) for s, k in zip(sources, shown)])),
            recall=float(np.mean([len(set(k) & similar[s]) / len(similar[s]) for s, k in zip(sources, shown)])),
            mean_shown=float(np.mean([len(k) for k in shown])),
            empty=sum(1 for k in shown if not k),
        )
    report = dict(
        sources=len(sources), similarity="both photos clearly match (grade 2) the same positive A14 query",
        top5=at_k(5), top10=at_k(10), random_hit5=random_hit5, cutoffs=cutoffs, chosen_drop=CHOSEN_DROP,
    )
    (ROOT / "evaluation/similar_photos.json").write_text(json.dumps(report, indent=2), "utf8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
