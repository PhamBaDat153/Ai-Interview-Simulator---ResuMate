"""BM25 baseline lives in baselines/; jobs.retrieve re-exports for compat."""

from pathlib import Path

import pytest

from baselines.bm25 import JobRetriever as BaselineRetriever
from jobs.retrieve import JobRetriever

SEED = Path(__file__).resolve().parents[1] / "data" / "jobs" / "seed" / "jobs.json"


def test_baseline_and_compat_agree():
    a = BaselineRetriever.from_json_path(SEED)
    b = JobRetriever.from_json_path(SEED)
    cv = "Java Spring Boot SQL Docker"
    ha = a.recommend(cv, top_k=3)
    hb = b.recommend(cv, top_k=3)
    assert [h.job["job_id"] for h in ha] == [h.job["job_id"] for h in hb]


def test_baseline_filters_inactive():
    r = BaselineRetriever.from_json_path(SEED)
    hits = r.recommend("data analyst SQL Power BI", top_k=10, only_active=True)
    assert "seed-vi-ds-003" not in {h.job["job_id"] for h in hits}


def test_empty_cv_raises():
    r = BaselineRetriever.from_json_path(SEED)
    with pytest.raises(ValueError):
        r.recommend("  ")
