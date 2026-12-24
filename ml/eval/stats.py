"""Confidence intervals and significance tests of the metrics protocol (section 1)."""

from __future__ import annotations

import warnings
from dataclasses import dataclass
from typing import Any, Callable, Mapping, Sequence

import numpy as np

RESAMPLES = 1000


@dataclass(frozen=True)
class Interval:
    mean: float
    low: float
    high: float
    n: int

    def __str__(self) -> str:
        return f"{self.mean:.3f} [{self.low:.3f}, {self.high:.3f}]"


def bootstrap_ci(values: Sequence[float], *, resamples: int = RESAMPLES, alpha: float = 0.05, seed: int = 42) -> Interval:
    """Percentile bootstrap over the sampling unit (query, pair or session). NaN entries are undefined and left out."""
    data = np.asarray(values, dtype=float)
    data = data[~np.isnan(data)]
    if not len(data):
        return Interval(float("nan"), float("nan"), float("nan"), 0)
    draws = np.random.default_rng(seed).integers(0, len(data), (resamples, len(data)))
    low, high = np.quantile(data[draws].mean(axis=1), [alpha / 2, 1 - alpha / 2])
    return Interval(float(data.mean()), float(low), float(high), len(data))


def bootstrap_groups(groups: Mapping[Any, Sequence[float]], **options) -> Interval:
    """For values that belong together, such as one sentence placed in several CVs: whole groups are drawn, not single values."""
    return bootstrap_ci([float(np.mean(values)) for values in groups.values()], **options)


def bootstrap_statistic(statistic: Callable[..., float], *columns: Sequence[float], resamples: int = RESAMPLES, alpha: float = 0.05,
                        seed: int = 42) -> Interval:
    """The same for a number computed from the whole sample, such as a correlation. Rows stay together."""
    data = [np.asarray(column) for column in columns]
    size = len(data[0])
    if size < 2:
        return Interval(float("nan"), float("nan"), float("nan"), size)
    draws = np.random.default_rng(seed).integers(0, size, (resamples, size))
    with np.errstate(all="ignore"), warnings.catch_warnings():
        # A resample in which every value is the same has no correlation; it is left out.
        warnings.simplefilter("ignore")
        values = np.array([statistic(*(column[draw] for column in data)) for draw in draws], dtype=float)
        value = float(statistic(*data))
    values = values[~np.isnan(values)]
    low, high = np.quantile(values, [alpha / 2, 1 - alpha / 2]) if len(values) else (float("nan"), float("nan"))
    return Interval(value, float(low), float(high), size)


def paired_difference(a: Sequence[float], b: Sequence[float], **options) -> Interval:
    """Interval of mean(a - b) on the same queries."""
    return bootstrap_ci(_paired(a, b), **options)


def randomization_test(a: Sequence[float], b: Sequence[float], *, rounds: int = 10_000, seed: int = 42) -> float:
    """Two-sided paired test: under the null, swapping the two systems on any query changes nothing."""
    difference = _paired(a, b)
    difference = difference[~np.isnan(difference)]
    if not len(difference) or not difference.any():
        return 1.0
    signs = np.random.default_rng(seed).choice([-1.0, 1.0], (rounds, len(difference)))
    extreme = np.abs((signs * difference).mean(axis=1)) >= abs(difference.mean()) - 1e-12
    return float((extreme.sum() + 1) / (rounds + 1))


def wilcoxon(a: Sequence[float], b: Sequence[float]) -> float:
    from scipy.stats import wilcoxon as signed_rank

    difference = _paired(a, b)
    return float(signed_rank(difference, zero_method="wilcox").pvalue) if difference.any() else 1.0


def mcnemar(a: Sequence[bool], b: Sequence[bool]) -> float:
    """Exact test for two systems that are each right or wrong on the same items."""
    from scipy.stats import binomtest

    only_a = sum(bool(x) and not y for x, y in zip(a, b, strict=True))
    only_b = sum(bool(y) and not x for x, y in zip(a, b, strict=True))
    return float(binomtest(only_a, only_a + only_b).pvalue) if only_a + only_b else 1.0


def holm(p_values: Sequence[float]) -> list[float]:
    """Holm-Bonferroni adjusted p-values, in the original order."""
    order = np.argsort(p_values)
    adjusted = np.empty(len(p_values))
    running = 0.0
    for rank, index in enumerate(order):
        running = max(running, min(1.0, (len(p_values) - rank) * p_values[index]))
        adjusted[index] = running
    return [float(value) for value in adjusted]


def _paired(a: Sequence[float], b: Sequence[float]) -> np.ndarray:
    if len(a) != len(b):
        raise ValueError("paired sequences must have equal length")
    return np.asarray(a, dtype=float) - np.asarray(b, dtype=float)
