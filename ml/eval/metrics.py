"""Metrics of docs/research/09_metrics_protocol.md. Section numbers refer to that file."""

from __future__ import annotations

import math
from collections import Counter
from typing import Iterable, Mapping, Sequence

import numpy as np

# ===================== Retrieval (2) =====================


def precision_at_k(ranked: Sequence[str], relevant: set[str], k: int) -> float:
    """2.1. Divides by K even when fewer results came back: an empty slot is a miss."""
    _check(k)
    return sum(item in relevant for item in ranked[:k]) / k


def recall_at_k(ranked: Sequence[str], relevant: set[str], k: int) -> float:
    """2.2. Undefined without relevant items; callers leave those queries out."""
    _check(k)
    if not relevant:
        return math.nan
    return len(set(ranked[:k]) & relevant) / len(relevant)


def ndcg_at_k(ranked: Sequence[str], graded: Mapping[str, float], k: int) -> float:
    """2.3, the main metric of RQ1."""
    _check(k)
    ideal = _dcg(sorted(graded.values(), reverse=True)[:k])
    return _dcg([graded.get(item, 0.0) for item in ranked[:k]]) / ideal if ideal > 0 else math.nan


def _dcg(gains: Iterable[float]) -> float:
    return sum((2.0 ** gain - 1.0) / math.log2(rank + 1) for rank, gain in enumerate(gains, start=1))


def active_precision_at_k(ranked: Sequence[str], active: set[str], k: int) -> float:
    """2.4. Share of the top K that is still open, whether or not it is relevant."""
    return precision_at_k(ranked, active, k)


def reciprocal_rank(ranked: Sequence[str], relevant: set[str]) -> float:
    return next((1.0 / rank for rank, item in enumerate(ranked, start=1) if item in relevant), 0.0)


def _check(k: int) -> None:
    if k <= 0:
        raise ValueError("k must be > 0")


# ===================== Agreement with people (3) =====================


def quadratic_weighted_kappa(truth: Sequence[int], predicted: Sequence[int]) -> float:
    from sklearn.metrics import cohen_kappa_score

    return float(cohen_kappa_score(truth, predicted, weights="quadratic"))


def spearman(truth: Sequence[float], predicted: Sequence[float]) -> float:
    from scipy.stats import spearmanr

    return float(spearmanr(truth, predicted).statistic)


# ===================== Explanations (4) =====================


def token_f1(predicted: Iterable[int], gold: Iterable[int]) -> float:
    """Overlap of two sets of character or token positions."""
    predicted, gold = set(predicted), set(gold)
    if not predicted and not gold:
        return 1.0
    return 2 * len(predicted & gold) / (len(predicted) + len(gold))


def iou_f1(predicted: Sequence[tuple[int, int]], gold: Sequence[tuple[int, int]], threshold: float = 0.5) -> float:
    """ERASER: a predicted span counts when its intersection over union with some gold span reaches the threshold."""
    if not predicted and not gold:
        return 1.0

    def iou(a: tuple[int, int], b: tuple[int, int]) -> float:
        shared = max(0, min(a[1], b[1]) - max(a[0], b[0]))
        return shared / ((a[1] - a[0]) + (b[1] - b[0]) - shared) if shared else 0.0

    precision = sum(any(iou(p, g) >= threshold for g in gold) for p in predicted) / len(predicted) if predicted else 0.0
    recall = sum(any(iou(p, g) >= threshold for p in predicted) for g in gold) / len(gold) if gold else 0.0
    return 2 * precision * recall / (precision + recall) if precision + recall else 0.0


# ===================== Shared =====================


def binary_scores(truth: Sequence[bool], predicted: Sequence[bool]) -> dict[str, float]:
    count = Counter(zip(map(bool, truth), map(bool, predicted)))
    hit, false_alarm, missed = count[True, True], count[False, True], count[True, False]
    precision = hit / (hit + false_alarm) if hit + false_alarm else 0.0
    recall = hit / (hit + missed) if hit + missed else 0.0
    return {"precision": precision, "recall": recall,
            "f1": 2 * precision * recall / (precision + recall) if precision + recall else 0.0}


def percentiles(values: Sequence[float], points: Sequence[int] = (50, 95)) -> dict[str, float]:
    return {f"p{point}": round(float(np.percentile(values, point)), 1) for point in points} if len(values) else {}
