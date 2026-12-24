"""L4 metrics. The rescoring itself is Pipeline._counterfactuals: it needs the token vectors of the match."""

from __future__ import annotations

from typing import Any, Iterable


def validity(counterfactuals: Iterable[dict[str, Any]], threshold: float) -> float:
    """Share of suggestions that lift a pair from below to at least ``threshold``."""
    rows = list(counterfactuals)
    crossed = sum(row["score_before"] < threshold <= row["score_after"] for row in rows)
    return crossed / len(rows) if rows else 0.0


def gap_recall(predicted: Iterable[str], planted: Iterable[str]) -> float:
    """Share of gaps planted in a synthetic CV that the system lists as gaps."""
    wanted = {text.casefold() for text in planted}
    found = {text.casefold() for text in predicted}
    return len(wanted & found) / len(wanted) if wanted else 1.0
