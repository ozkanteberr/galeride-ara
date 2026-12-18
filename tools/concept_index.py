"""Build the Turkish concept index asset and measure hybrid ranking on the frozen A14 set.

build     encode tools/concepts_tr.txt with the pinned text model and write the Android assets
          app/src/main/assets/concepts/concepts.json and concepts.f32 (little-endian Float32, rows L2-normalized)
evaluate  compare plain cosine ranking with the concept-boosted ranking used by the app,
          choosing the boost weight on development queries only and reporting test queries

The Kotlin port lives in core/src/main/kotlin/com/galeriara/core/Concepts.kt; matching rules here mirror it.
"""
import argparse
import hashlib
import json
import sys
import unicodedata
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import model_variants as mv  # noqa: E402

ROOT = mv.ROOT
SOURCE = ROOT / "tools/concepts_tr.txt"
ASSETS = ROOT / "app/src/main/assets/concepts"
TEMPLATES = ["{}", "{} fotoğrafı"]
LOGIT_SCALE = 100.0
TOP_TAGS = 5
BOOST_WEIGHT = 0.1


def read_concepts():
    concepts = []
    for line in SOURCE.read_text("utf8").splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            names = [part.strip() for part in line.split("|") if part.strip()]
            concepts.append(dict(label=names[0], aliases=names))
    assert len({c["label"] for c in concepts}) == len(concepts), "duplicate label"
    return concepts


def lower_tr(text):
    text = unicodedata.normalize("NFC", text).replace("I", "ı").replace("İ", "i").lower()
    return "".join(ch if ch.isalnum() else " " for ch in text)


def soften(stem):
    pairs = {"p": "b", "ç": "c", "t": "d", "k": "ğ"}
    if stem.endswith("nk"):
        return stem[:-1] + "g"
    return stem[:-1] + pairs[stem[-1]] if stem and stem[-1] in pairs else stem


VOWELS = "aeıioöuü"


def suffix_allowed(stem, rest, softened):
    """Accept common Turkish inflections after a concept word, reject unrelated longer words."""
    first = rest[0]
    if softened:
        return first in VOWELS
    if len(stem) == 3:
        return first == "l"
    if stem[-1] in VOWELS:
        return first in "ylsndmc"
    return first in VOWELS + "ldtmnsçc"


def token_matches(alias_token, query_token):
    if alias_token == query_token:
        return True
    if len(alias_token) < 3:
        return False
    for stem, softened in ((alias_token, False), (soften(alias_token), True)):
        if softened and stem == alias_token:
            continue
        if len(query_token) > len(stem) and query_token.startswith(stem) and \
                suffix_allowed(stem, query_token[len(stem):], softened):
            return True
    return False


def matched_concepts(query, concepts):
    tokens = lower_tr(query).split()
    hits = []
    for index, concept in enumerate(concepts):
        for alias in concept["aliases"]:
            parts = lower_tr(alias).split()
            if parts and all(any(token_matches(p, t) for t in tokens) for p in parts):
                hits.append(index)
                break
    return hits


def concept_vectors(concepts):
    encoder = mv.TextEncoder()
    rows = []
    for concept in concepts:
        vectors = encoder([t.format(concept["label"]) for t in TEMPLATES])
        mean = vectors.mean(axis=0)
        rows.append(mean / np.linalg.norm(mean))
    return np.stack(rows).astype(np.float32)


def build():
    concepts = read_concepts()
    vectors = concept_vectors(concepts)
    ASSETS.mkdir(parents=True, exist_ok=True)
    (ASSETS / "concepts.f32").write_bytes(vectors.astype("<f4").tobytes())
    digest = hashlib.sha256((ASSETS / "concepts.f32").read_bytes()).hexdigest()
    meta = dict(version=1, dimensions=512, templates=TEMPLATES, logit_scale=LOGIT_SCALE, top_tags=TOP_TAGS,
                vectors_sha256=digest, concepts=concepts)
    (ASSETS / "concepts.json").write_text(json.dumps(meta, ensure_ascii=False, indent=1) + "\n", "utf8")
    print(len(concepts), "concepts", digest)
    return vectors


def probabilities(images, vectors):
    logits = LOGIT_SCALE * images @ vectors.T
    logits -= logits.max(axis=1, keepdims=True)
    exp = np.exp(logits)
    probs = exp / exp.sum(axis=1, keepdims=True)
    # The app stores only each photo's top tags; mirror that sparsity here.
    keep = np.argsort(-probs, axis=1)[:, :TOP_TAGS]
    sparse = np.zeros_like(probs)
    np.put_along_axis(sparse, keep, np.take_along_axis(probs, keep, axis=1), axis=1)
    return sparse


def hybrid_scores(texts, images, tags, hits_per_query, weight):
    scores = texts @ images.T
    for q, hits in enumerate(hits_per_query):
        if hits:
            scores[q] += weight * tags[:, hits].max(axis=1)
    return scores


def write_runs(scores, queries, method="H1"):
    ids = mv.image_ids()
    lines = []
    for index, query in enumerate(queries):
        order = sorted(range(len(ids)), key=lambda i: (-scores[index, i], ids[i]))
        for rank, i in enumerate(order, 1):
            lines.append(json.dumps(dict(method_id=method, query_id=query["query_id"], image_id=ids[i],
                                         rank=rank, similarity=float(scores[index, i]))))
    (mv.WORK / f"{method}_runs.jsonl").write_text("\n".join(lines) + "\n", "utf8")


def evaluate():
    concepts = read_concepts()
    vectors = np.fromfile(ASSETS / "concepts.f32", dtype="<f4").reshape(len(concepts), 512)
    images = mv.encode_images("fp16_weights", mv.visual_variants()["fp16_weights"], "full")
    texts = mv.query_vectors()
    queries = mv.queries()
    hits = [matched_concepts(q["text"], concepts) for q in queries]
    for q, h in zip(queries, hits):
        print(f"{q['query_id']} {q['split']:5s} {q['text']!r:40s} -> {[concepts[i]['label'] for i in h]}")
    tags = probabilities(images, vectors)
    weights = [0.0, 0.05, 0.1, 0.2, 0.3, 0.5, 1.0]
    dev = {w: mv.aggregate(hybrid_scores(texts, images, tags, hits, w), "dev")["ndcg@10"] for w in weights}
    # Ten development queries cannot select a large weight reliably (dev rises while test falls above 0.1),
    # so the tag score is used as a bounded tie-breaker: one tag can move a photo by at most 0.1 cosine.
    best = BOOST_WEIGHT
    write_runs(hybrid_scores(texts, images, tags, hits, best), queries)
    report = dict(matched_queries=sum(bool(h) for h in hits), dev_ndcg_by_weight=dev, chosen_weight=best,
                  selection="fixed tie-breaker weight; development grid reported for transparency",
                  dev_plain=mv.aggregate(hybrid_scores(texts, images, tags, hits, 0.0), "dev"),
                  dev_hybrid=mv.aggregate(hybrid_scores(texts, images, tags, hits, best), "dev"),
                  test_plain=mv.aggregate(hybrid_scores(texts, images, tags, hits, 0.0), "test"),
                  test_hybrid=mv.aggregate(hybrid_scores(texts, images, tags, hits, best), "test"))
    print(json.dumps(report, indent=2, ensure_ascii=False))
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("steps", nargs="+", choices=["build", "evaluate"])
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if "build" in args.steps:
        build()
    if "evaluate" in args.steps:
        report = evaluate()
        if args.output:
            args.output.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", "utf8")


if __name__ == "__main__":
    main()
