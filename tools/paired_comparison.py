"""Per-query comparison of the search methods on the 30 A14 test queries.

python tools/paired_comparison.py --repo .

With only 30 queries a small difference in a mean can be luck. This script compares two methods query by
query (how many queries got better, worse or stayed the same), gives a 95% bootstrap interval for the mean
nDCG@10 difference and an exact two-sided sign test, and breaks the results down by query type.
Writes evaluation/paired_comparison.json.
"""
import argparse
import json
import random
from math import comb
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('--repo', type=Path, required=True)
args = parser.parse_args()
repo = args.repo

METHODS = {
    'B0': repo / 'evaluation/a15/B0.json',
    'B1': repo / 'evaluation/a15/B1.json',
    'B2': repo / 'evaluation/a15/B2.json',
    'B3': repo / 'evaluation/current_device/Redmi_Note_7/B3_device.json',
}
METRICS = ['recall@5', 'recall@10', 'precision@5', 'hit@5', 'ndcg@10']
PAIRS = [('B2', 'B3'), ('B1', 'B3'), ('B0', 'B3')]
BOOTSTRAP = 10_000
EPS = 1e-9

per_query = {}
for name, path in METHODS.items():
    data = json.loads(path.read_text('utf8'))['per_query']
    per_query[name] = {q: v for q, v in data.items() if v['split'] == 'test'}
test_ids = sorted(per_query['B3'])
assert len(test_ids) == 30 and all(sorted(per_query[m]) == test_ids for m in METHODS)


def sign_test(wins, losses):
    """Exact two-sided sign test; ties are left out."""
    n = wins + losses
    if n == 0:
        return 1.0
    k = min(wins, losses)
    return min(1.0, 2 * sum(comb(n, i) for i in range(k + 1)) / 2 ** n)


def bootstrap(diffs, seed=26):
    rng = random.Random(seed)
    means = sorted(sum(rng.choice(diffs) for _ in diffs) / len(diffs) for _ in range(BOOTSTRAP))
    return means[int(0.025 * BOOTSTRAP)], means[int(0.975 * BOOTSTRAP) - 1]


pairs = {}
for a, b in PAIRS:
    diffs = [per_query[b][q]['metrics']['ndcg@10'] - per_query[a][q]['metrics']['ndcg@10'] for q in test_ids]
    wins = sum(d > EPS for d in diffs)
    losses = sum(d < -EPS for d in diffs)
    low, high = bootstrap(diffs)
    pairs[f'{a}_vs_{b}'] = {
        'metric': 'ndcg@10',
        'mean_difference': sum(diffs) / len(diffs),
        'better': wins, 'worse': losses, 'same': len(diffs) - wins - losses,
        'bootstrap_95': [low, high],
        'sign_test_p': sign_test(wins, losses),
    }

categories = sorted({per_query['B3'][q]['category'] for q in test_ids})
by_category = {}
for category in categories:
    ids = [q for q in test_ids if per_query['B3'][q]['category'] == category]
    by_category[category] = {
        'queries': len(ids),
        **{m: {k: sum(per_query[m][q]['metrics'][k] for q in ids) / len(ids) for k in METRICS} for m in METHODS},
    }

output = {
    'description': 'Per-query comparison on the 30 A14 test queries (only grade 2 counts as correct).',
    'bootstrap_samples': BOOTSTRAP,
    'pairs': pairs,
    'by_category': by_category,
}
target = repo / 'evaluation/paired_comparison.json'
target.write_text(json.dumps(output, ensure_ascii=False, indent=2) + '\n', 'utf8')
for key, value in pairs.items():
    print(key, {k: (round(v, 3) if isinstance(v, float) else v) for k, v in value.items() if k != 'bootstrap_95'},
          [round(x, 3) for x in value['bootstrap_95']])
for category, value in by_category.items():
    print(category, {m: round(value[m]['ndcg@10'], 3) for m in METHODS})
