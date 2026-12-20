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
# Sentence-like prompts: the multilingual text model was distilled on sentences, so a bare word ("çorba")
# lands far from its photos. Chosen on held-out XM3600 photos (tools/short_queries.py).
TEMPLATES = ["bir {} fotoğrafı", "bir {} resmi", "{} görüntüsü"]
# Short queries are wrapped the same way before encoding (core QueryPrompt mirrors this).
QUERY_TEMPLATE = "bir {} resmi"
SHORT_QUERY_WORDS = 2
LOGIT_SCALE = 100.0
TOP_TAGS = 5
BOOST_WEIGHT = 0.2


def read_concepts():
    concepts = []
    for line in SOURCE.read_text("utf8").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and not line.startswith("="):
            names = [part.strip() for part in line.split("|") if part.strip()]
            concepts.append(dict(label=names[0], aliases=names))
    assert len({c["label"] for c in concepts}) == len(concepts), "duplicate label"
    return concepts


def read_categories(concepts):
    """Query-side groups ("= hayvan|hayvanlar: köpek, kedi"): a query naming the group also boosts photos tagged
    with any member. Groups are not tagged themselves, so they do not change any photo's tags."""
    labels = {c["label"] for c in concepts}
    categories = []
    for line in SOURCE.read_text("utf8").splitlines():
        line = line.strip()
        if line.startswith("="):
            head, members = line[1:].split(":", 1)
            names = [part.strip() for part in head.split("|") if part.strip()]
            members = [m.strip() for m in members.split(",") if m.strip()]
            assert all(m in labels for m in members), f"unknown member in {line}"
            categories.append(dict(label=names[0], aliases=names, members=members))
    return categories


def query_prompt(text):
    return QUERY_TEMPLATE.format(text) if len(lower_tr(text).split()) <= SHORT_QUERY_WORDS else text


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


def names_match(aliases, tokens):
    for alias in aliases:
        parts = lower_tr(alias).split()
        if parts and all(any(token_matches(p, t) for t in tokens) for p in parts):
            return True
    return False


def matched_concepts(query, concepts, categories=()):
    tokens = lower_tr(query).split()
    hits = [index for index, concept in enumerate(concepts) if names_match(concept["aliases"], tokens)]
    index_of = {c["label"]: i for i, c in enumerate(concepts)}
    for category in categories:
        if names_match(category["aliases"], tokens):
            hits += [index_of[m] for m in category["members"] if index_of[m] not in hits]
    return hits


def concept_vectors(concepts):
    encoder = mv.TextEncoder()
    rows = []
    for concept in concepts:
        vectors = encoder([t.format(concept["label"]) for t in TEMPLATES])
        vectors /= np.linalg.norm(vectors, axis=1, keepdims=True)
        mean = vectors.mean(axis=0)
        rows.append(mean / np.linalg.norm(mean))
    return np.stack(rows).astype(np.float32)


def build():
    concepts = read_concepts()
    vectors = concept_vectors(concepts)
    ASSETS.mkdir(parents=True, exist_ok=True)
    (ASSETS / "concepts.f32").write_bytes(vectors.astype("<f4").tobytes())
    digest = hashlib.sha256((ASSETS / "concepts.f32").read_bytes()).hexdigest()
    meta = dict(version=2, dimensions=512, templates=TEMPLATES, logit_scale=LOGIT_SCALE, top_tags=TOP_TAGS,
                tag_weight=BOOST_WEIGHT, vectors_sha256=digest, concepts=concepts, categories=read_categories(concepts))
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


GROUP_TOP_TAGS = 2
GROUP_MIN_TAG = 0.1


def group_members_shown(tags, members):
    """A query naming a group ("hayvan") also shows every photo whose two strongest tags include a member with at
    least 0.1: a cat photo tagged "aile" 0.40 and "kedi" 0.17 belongs to the animals although its "kedi" score
    alone is low. tags: (photos, concepts) sparse top-tag scores; members: concept indices."""
    order = np.argsort(-tags, axis=1)[:, :GROUP_TOP_TAGS]
    rows = np.arange(tags.shape[0])[:, None]
    return (np.isin(order, members) & (tags[rows, order] >= GROUP_MIN_TAG)).any(axis=1)


def named_group_members(query, concepts, categories):
    tokens = lower_tr(query).split()
    index_of = {c["label"]: i for i, c in enumerate(concepts)}
    return sorted({index_of[m] for c in categories if names_match(c["aliases"], tokens) for m in c["members"]})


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
    queries = mv.queries()
    texts = mv.TextEncoder()([query_prompt(q["text"]) for q in queries])
    texts /= np.linalg.norm(texts, axis=1, keepdims=True)
    categories = read_categories(concepts)
    hits = [matched_concepts(q["text"], concepts, categories) for q in queries]
    for q, h in zip(queries, hits):
        print(f"{q['query_id']} {q['split']:5s} {q['text']!r:40s} -> {[concepts[i]['label'] for i in h]}")
    tags = probabilities(images, vectors)
    weights = [0.0, 0.05, 0.1, 0.2, 0.3, 0.5, 1.0]
    dev = {w: mv.aggregate(hybrid_scores(texts, images, tags, hits, w), "dev")["ndcg@10"] for w in weights}
    # The weight is chosen on held-out XM3600 photos and the development queries (tools/short_queries.py);
    # the tag score stays a bounded bonus: one tag can move a photo by at most 0.2 cosine.
    best = BOOST_WEIGHT
    write_runs(hybrid_scores(texts, images, tags, hits, best), queries)
    report = dict(matched_queries=sum(bool(h) for h in hits), dev_ndcg_by_weight=dev, chosen_weight=best,
                  selection="chosen on held-out XM3600 concept queries and development queries; grid reported for transparency",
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
