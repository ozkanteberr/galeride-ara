"""Short-query search: compare the previous search (v1) with the current one (v2) and calibrate the result filter.

v1  the query text as typed, concept tags from the prompts "{}" / "{} fotoğrafı", tag weight 0.1
v2  queries of at most two words are wrapped as "bir {} resmi", tags from sentence prompts
    ("bir {} fotoğrafı", "bir {} resmi", "{} görüntüsü"), tag weight 0.2, query-side groups
    ("hayvan" -> köpek, kedi, ...): a named group boosts its members' tags and also shows every photo whose two
    strongest tags include a member (score >= 0.1)

Data:
  A14       the frozen 200-photo set and its 40 queries (dev 10, test 30) plus 5 negative controls
  XM held   the other 3,400 Crossmodal-3600 photos, never used by A14. A photo is relevant to a concept when
            every Turkish caption of it names the concept; photos named by only some captions are left out.
            Every concept with at least 3 such photos is one query (its label, a single short query).
            Groups are queried by name; a photo is relevant when it is relevant to any member.

The v2 choices (query prompt, tag prompts, weight) were picked on XM held and A14 dev; A14 test is reported
once. The filter uses the F0.5 rule of calibrate_search_filter.py, but on the 159 XM concept queries: ten A14
development queries picked thresholds that left 14 of 30 test queries empty. Queries with no confident match show
their closest photos in the app (GalleryViewModel opens the "closest results" list). Caption labels are incomplete (a caption may skip a visible object), so XM
precision is a lower bound.
"""
import argparse
import io
import json
import math
import sys
import tarfile
import zipfile
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import concept_index as ci  # noqa: E402
import model_variants as mv  # noqa: E402

ROOT = mv.ROOT
XM_VECTORS = mv.WORK / "xm_heldout_fp16.npy"
XM_IDS = mv.WORK / "xm_heldout_ids.json"
V1 = dict(query=lambda text: text, templates=["{}", "{} fotoğrafı"], weight=0.1, groups=False)
V2 = dict(query=ci.query_prompt, templates=ci.TEMPLATES, weight=ci.BOOST_WEIGHT, groups=True)


def unit(x):
    return x / np.linalg.norm(x, axis=-1, keepdims=True)


def heldout_vectors():
    if XM_VECTORS.exists():
        return np.load(XM_VECTORS), json.loads(XM_IDS.read_text())
    import onnxruntime as ort
    held = {json.loads(line)["image_id"] for line in (mv.DATA / "images.jsonl").read_text("utf8").splitlines()}
    session = ort.InferenceSession(str(mv.visual_variants()["fp16_weights"]), providers=["CPUExecutionProvider"])
    archive = tarfile.open(ROOT / "tmp/a14/images.tgz")
    ids, rows = [], []
    for member in archive:
        key = member.name[:-4]
        if not member.name.endswith(".jpg") or key in held:
            continue
        image = mv.to_rgb(Image.open(io.BytesIO(archive.extractfile(member).read())))
        rows.append(session.run(["image_features"], {"pixel_values": mv.tensor(image)[None]})[0][0])
        ids.append(key)
    vectors = unit(np.stack(rows)).astype(np.float32)
    np.save(XM_VECTORS, vectors)
    XM_IDS.write_text(json.dumps(ids))
    return vectors, ids


def caption_labels(ids, concepts):
    captions = {}
    for line in zipfile.ZipFile(ROOT / "tmp/a14/captions.zip").open("captions.jsonl"):
        row = json.loads(line)
        captions[row["image/key"]] = row["tr"]["caption"]
    full = np.zeros((len(ids), len(concepts)), bool)
    partial = np.zeros_like(full)
    for r, key in enumerate(ids):
        named = [set(ci.matched_concepts(c, concepts)) for c in captions[key]]
        every, some = set.intersection(*named), set.union(*named)
        full[r, sorted(every)] = True
        partial[r, sorted(some - every)] = True
    return full, partial


class Setup:
    def __init__(self, config, concepts, groups, encoder):
        self.config, self.concepts, self.groups, self.encoder = config, concepts, groups, encoder
        self.vectors = np.stack([unit(encoder([t.format(c["label"]) for t in config["templates"]]).mean(0))
                                 for c in concepts])

    def queries(self, texts):
        return unit(self.encoder([self.config["query"](t) for t in texts]))

    def hits(self, text):
        return ci.matched_concepts(text, self.concepts, self.groups if self.config["groups"] else ())

    def scores(self, texts, images):
        tags = ci.probabilities(images, self.vectors)
        return ci.hybrid_scores(self.queries(texts), images, tags, [self.hits(t) for t in texts], self.config["weight"])

    def group_members(self, texts, images):
        """Per query and photo: shown because the query names a group the photo belongs to (never in v1)."""
        tags = ci.probabilities(images, self.vectors)
        rows = []
        for text in texts:
            members = ci.named_group_members(text, self.concepts, self.groups) if self.config["groups"] else []
            rows.append(ci.group_members_shown(tags, members) if members else np.zeros(len(images), bool))
        return np.stack(rows)


def ranking(scores, relevant, skip):
    rows = []
    for s, rel, out in zip(scores, relevant, skip):
        keep = ~out
        order = np.argsort(-s[keep], kind="stable")
        g = rel[keep][order]
        dcg = sum(1 / math.log2(i + 2) for i in range(10) if g[i])
        ideal = sum(1 / math.log2(i + 2) for i in range(min(10, int(rel[keep].sum()))))
        hits = np.cumsum(g)
        rows.append(dict(ndcg10=dcg / ideal, p10=g[:10].mean(), p30=g[:30].mean(),
                         ap=float((hits[g] / (np.nonzero(g)[0] + 1)).mean())))
    return {k: round(float(np.mean([r[k] for r in rows])), 4) for k in rows[0]}


def shown_mask(top, member, minimum, gap):
    """The app's rule: within the relevance cutoff, or a member of a group the query names."""
    return (top >= max(minimum, top[0] - gap)) | member


def filtered(scores, relevant, skip, minimum, gap, limit=30, groups=None, recall_at=None):
    tp = shown = empty = 0
    recalls = []
    for q, (s, rel, out) in enumerate(zip(scores, relevant, skip)):
        keep = ~out
        order = np.argsort(-s[keep], kind="stable")[:limit]
        top = s[keep][order]
        g = groups[q][keep][order] if groups is not None else np.zeros(len(top), bool)
        kept = shown_mask(top, g, minimum, gap)
        if recall_at:
            recalls.append(rel[keep][order][kept].sum() / min(limit, rel[keep].sum()))
        tp += int(rel[keep][order][kept].sum())
        shown += int(kept.sum())
        empty += not kept.any()
    result = dict(precision=round(tp / shown, 4) if shown else 0.0, mean_results=round(shown / len(scores), 2),
                  empty_queries=empty, queries=len(scores))
    if recall_at:
        result[f"recall_within_top{limit}"] = round(float(np.mean(recalls)), 4)
    return result


def xm_f05(scores, relevant, skip, minimum, gap, limit=30):
    tp = shown = total = 0
    for s, rel, out in zip(scores, relevant, skip):
        keep = ~out
        order = np.argsort(-s[keep], kind="stable")[:limit]
        top = s[keep][order]
        kept = top >= max(minimum, top[0] - gap)
        tp += int(rel[keep][order][kept].sum())
        shown += int(kept.sum())
        total += int(rel[keep].sum())
    precision, recall = (tp / shown if shown else 0), tp / total
    f05 = 1.25 * precision * recall / (.25 * precision + recall) if precision + recall else 0
    # Ties: higher precision, then the narrower gap.
    return round(f05, 4), round(precision, 4), -gap


def a14_filter(scores, queries, ids, grades, split, minimum, gap, groups=None):
    tp = fp = fn = shown = empty = hit = 0
    selected = [i for i, q in enumerate(queries) if q["split"] == split]
    for i in selected:
        qid = queries[i]["query_id"]
        order = sorted(range(len(ids)), key=lambda j: (-scores[i, j], ids[j]))[:30]
        top = scores[i, order]
        g = groups[i, order] if groups is not None else np.zeros(len(top), bool)
        kept = [ids[j] for j, m in zip(order, shown_mask(top, g, minimum, gap)) if m]
        found = sum(grades[qid].get(k) == 2 for k in kept)
        tp, fp = tp + found, fp + len(kept) - found
        fn += sum(g == 2 for g in grades[qid].values()) - found
        shown, empty, hit = shown + len(kept), empty + (not kept), hit + (found > 0)
    precision = tp / (tp + fp) if tp + fp else 0
    recall = tp / (tp + fn) if tp + fn else 0
    f05 = 1.25 * precision * recall / (.25 * precision + recall) if precision + recall else 0
    return dict(precision=round(precision, 4), recall=round(recall, 4), f05=round(f05, 4),
                mean_results=round(shown / len(selected), 2), hit_rate=round(hit / len(selected), 4),
                empty_queries=empty, queries=len(selected))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "evaluation/short_queries.json")
    args = parser.parse_args()
    concepts = ci.read_concepts()
    groups = ci.read_categories(concepts)
    encoder = mv.TextEncoder()
    setups = {"v1": Setup(V1, concepts, groups, encoder), "v2": Setup(V2, concepts, groups, encoder)}

    a14_images = mv.encode_images("fp16_weights", mv.visual_variants()["fp16_weights"], "full")
    a14_queries, a14_ids, grades = mv.queries(), mv.image_ids(), mv.qrels()
    xm, xm_ids = heldout_vectors()
    full, partial = caption_labels(xm_ids, concepts)
    index_of = {c["label"]: i for i, c in enumerate(concepts)}
    concept_ids = [i for i in range(len(concepts)) if full[:, i].sum() >= 3]
    concept_texts = [concepts[i]["label"] for i in concept_ids]
    concept_rel = [full[:, i] for i in concept_ids]
    concept_skip = [partial[:, i] for i in concept_ids]
    group_rel, group_skip = [], []
    for group in groups:
        members = [index_of[m] for m in group["members"]]
        rel = full[:, members].any(axis=1)
        group_rel.append(rel)
        group_skip.append(partial[:, members].any(axis=1) & ~rel)
    group_texts = [g["label"] for g in groups]

    report = dict(description=__doc__.strip(), heldout_photos=len(xm_ids), concept_queries=len(concept_ids),
                  group_queries=group_texts, versions={})
    for name, setup in setups.items():
        a14 = setup.scores([q["text"] for q in a14_queries], a14_images)
        xc = setup.scores(concept_texts, xm)
        xg = setup.scores(group_texts, xm)
        entry = dict(a14_dev=mv.aggregate(a14, "dev"), a14_test=mv.aggregate(a14, "test"),
                     xm_concepts=ranking(xc, concept_rel, concept_skip), xm_groups=ranking(xg, group_rel, group_skip),
                     xm_groups_by_name={t: ranking(xg[i:i + 1], group_rel[i:i + 1], group_skip[i:i + 1])
                                        for i, t in enumerate(group_texts)})
        a14_groups = setup.group_members([q["text"] for q in a14_queries], a14_images)
        xg_groups = setup.group_members(group_texts, xm)
        if name == "v1":
            minimum, gap = 0.25, 0.04
        else:
            grid = [(m / 100, g / 100) for m in range(10, 46) for g in range(1, 16)]
            minimum, gap = max(grid, key=lambda pair: xm_f05(xc, concept_rel, concept_skip, *pair))
        entry["filter"] = dict(minimum_similarity=minimum, maximum_drop_from_best=gap)
        if name == "v2":
            entry["filter"]["group_members"] = f"two strongest tags include a member with >= {ci.GROUP_MIN_TAG}"
            entry["filtered_without_group_rule"] = filtered(xg, group_rel, group_skip, minimum, gap, recall_at=True)
        entry["filtered"] = {split: a14_filter(a14, a14_queries, a14_ids, grades, split, minimum, gap, a14_groups)
                             for split in ("dev", "test")}
        controls = [i for i, q in enumerate(a14_queries) if q["split"] == "control"]
        entry["filtered"]["control_results"] = round(float(np.mean(
            [(a14[i] >= max(minimum, a14[i].max() - gap)).sum() for i in controls])), 2)
        entry["filtered"]["xm_concepts"] = filtered(xc, concept_rel, concept_skip, minimum, gap)
        entry["filtered"]["xm_groups"] = filtered(xg, group_rel, group_skip, minimum, gap, groups=xg_groups,
                                                  recall_at=True)
        report["versions"][name] = entry
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", "utf8")
    for name, entry in report["versions"].items():
        print(name, json.dumps({k: v for k, v in entry.items() if k != "xm_groups_by_name"}, ensure_ascii=False))


if __name__ == "__main__":
    main()
