"""Compatibility wrapper — BM25 lives in baselines/ for ablation A0.

Serving path should prefer retrieval.pipeline; this module keeps existing
imports (jobs.retrieve) working until gate G3.
"""

from __future__ import annotations

from baselines.bm25 import (  # noqa: F401
    DEFAULT_SEED,
    JobRetriever,
    RankedJob,
    tokenize,
)

__all__ = ["DEFAULT_SEED", "JobRetriever", "RankedJob", "tokenize"]
