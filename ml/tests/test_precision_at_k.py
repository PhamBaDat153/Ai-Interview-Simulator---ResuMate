"""Metrics against the values worked out by hand in docs/research/09_metrics_protocol.md, section 7."""

import math

import pytest

from eval import metrics, stats

GRADED = {"a": 2, "b": 1, "c": 0, "d": 1}
RANKED = ["b", "a", "c"]


def test_ndcg():
    assert metrics.ndcg_at_k(RANKED, GRADED, 3) == pytest.approx(0.700, abs=5e-4)
    assert metrics.ndcg_at_k(["a", "b", "d"], GRADED, 3) == 1
    assert metrics.ndcg_at_k(["c", "x"], GRADED, 3) == 0
    assert math.isnan(metrics.ndcg_at_k(RANKED, {"a": 0}, 3)), "a query without right answers must not count as zero"


def test_precision_recall_and_rank():
    assert metrics.precision_at_k(RANKED, {"a", "b"}, 3) == pytest.approx(2 / 3)
    assert metrics.precision_at_k(["a"], {"a"}, 5) == 0.2, "missing results are misses"
    assert metrics.active_precision_at_k(["a", "b", "c"], {"a", "c"}, 3) == pytest.approx(2 / 3)
    assert metrics.recall_at_k(RANKED, {"a", "d"}, 3) == 0.5
    assert math.isnan(metrics.recall_at_k(RANKED, set(), 3))
    assert metrics.reciprocal_rank(RANKED, {"a"}) == 0.5 and metrics.reciprocal_rank(RANKED, {"z"}) == 0
    with pytest.raises(ValueError):
        metrics.precision_at_k(RANKED, {"a"}, 0)


def test_agreement():
    assert metrics.quadratic_weighted_kappa([1, 2, 3, 4, 5, 3, 2], [1, 2, 3, 4, 4, 3, 1]) == pytest.approx(0.906, abs=1e-3)
    assert metrics.spearman([1, 2, 3], [10, 20, 90]) == pytest.approx(1)


def test_span_overlap():
    assert metrics.token_f1([1, 2, 3, 4], [3, 4, 5, 6]) == 0.5 and metrics.token_f1([], []) == 1
    assert metrics.iou_f1([(0, 10)], [(0, 9), (50, 60)]) == pytest.approx(2 / 3)
    assert metrics.iou_f1([(0, 10)], [(8, 30)]) == 0


def test_binary_scores():
    scores = metrics.binary_scores([True, True, False, False], [True, False, True, False])
    assert scores == {"precision": 0.5, "recall": 0.5, "f1": 0.5}


def test_bootstrap_interval():
    values = [0.7, 0.8, 0.6, 0.9, 0.75]
    interval = stats.bootstrap_ci(values)
    assert interval == stats.bootstrap_ci(values), "same seed, same interval"
    assert interval.mean == pytest.approx(0.75) and 0.6 <= interval.low < 0.75 < interval.high <= 0.9 and interval.n == 5
    assert stats.bootstrap_ci([0.5, float("nan")]).n == 1


def test_paired_tests():
    better, worse = [0.9, 0.8, 0.95, 0.85, 0.9, 0.8, 0.9, 0.85], [0.5, 0.4, 0.6, 0.5, 0.45, 0.5, 0.4, 0.5]
    assert stats.randomization_test(better, worse) < 0.02 and stats.wilcoxon(better, worse) < 0.02
    assert stats.randomization_test(worse, worse) == 1 and stats.wilcoxon(worse, worse) == 1
    assert stats.paired_difference(better, worse).low > 0
    with pytest.raises(ValueError):
        stats.randomization_test([1], [1, 2])


def test_mcnemar_and_holm():
    assert stats.mcnemar([True] * 8 + [False] * 2, [False] * 8 + [False] * 2) == pytest.approx(2 * 0.5 ** 8)
    assert stats.mcnemar([True], [True]) == 1
    assert stats.holm([0.01, 0.04, 0.03]) == pytest.approx([0.03, 0.06, 0.06])
    assert stats.holm([0.9, 0.8]) == pytest.approx([1.0, 1.0])
