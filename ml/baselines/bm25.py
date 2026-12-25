"""CPU-first Active Job Match baseline: BM25 + skill overlap + is_active filter.

Used only for ablation A0. Serving path uses retrieval/pipeline.py.
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from rank_bm25 import BM25Okapi

_TOKEN_RE = re.compile(r"[a-zA-Z0-9_#+.\u00C0-\u024F\u1E00-\u1EFF]+", re.UNICODE)

DEFAULT_SEED = Path(__file__).resolve().parent.parent / "data" / "jobs" / "seed" / "jobs.json"


def tokenize(text: str) -> list[str]:
    return [t.lower() for t in _TOKEN_RE.findall(text or "")]


@dataclass
class RankedJob:
    job: dict[str, Any]
    score: float
    reasons: list[str]


class JobRetriever:
    def __init__(self, jobs: list[dict[str, Any]]):
        if not jobs:
            raise ValueError("Job corpus is empty")
        self.jobs = jobs
        corpus = [
            tokenize(
                " ".join(
                    [
                        str(j.get("title") or ""),
                        str(j.get("description") or ""),
                        str(j.get("requirements") or ""),
                    ]
                )
            )
            for j in jobs
        ]
        self._bm25 = BM25Okapi(corpus)

    @classmethod
    def from_json_path(cls, path: Path | str = DEFAULT_SEED) -> "JobRetriever":
        data = json.loads(Path(path).read_text(encoding="utf-8"))
        if not isinstance(data, list):
            raise ValueError("jobs.json must be a JSON array")
        return cls(data)

    def recommend(
        self,
        cv_text: str,
        *,
        top_k: int = 5,
        only_active: bool = True,
        language: str | None = None,
    ) -> list[RankedJob]:
        if not cv_text or not cv_text.strip():
            raise ValueError("cv_text must not be empty")
        query = tokenize(cv_text)
        query_set = set(query)
        bm25_scores = self._bm25.get_scores(query)
        # Sparse hybrid lite: BM25 + title/requirements token overlap (dense later).
        combined: list[tuple[int, float]] = []
        for i, job in enumerate(self.jobs):
            skill_tokens = set(
                tokenize(f"{job.get('title') or ''} {job.get('requirements') or ''}")
            )
            overlap = len(query_set.intersection(skill_tokens))
            score = float(bm25_scores[i]) + 0.35 * overlap
            combined.append((i, score))
        ranked = sorted(combined, key=lambda t: t[1], reverse=True)

        results: list[RankedJob] = []
        for i, score in ranked:
            job = self.jobs[i]
            if only_active and not bool(job.get("is_active", False)):
                continue
            if language:
                job_lang = str(job.get("language") or "").lower()
                if job_lang and job_lang != language.lower():
                    continue
            if score <= 0:
                continue
            reasons = _match_reasons(cv_text, job)
            results.append(RankedJob(job=job, score=score, reasons=reasons))
            if len(results) >= top_k:
                break
        return results


def _match_reasons(cv_text: str, job: dict[str, Any]) -> list[str]:
    cv_tokens = set(tokenize(cv_text))
    req_tokens = set(tokenize(str(job.get("requirements") or "")))
    overlap = sorted(cv_tokens & req_tokens)
    reasons: list[str] = []
    if overlap:
        reasons.append("Matched skills/keywords: " + ", ".join(overlap[:8]))
    if job.get("is_active"):
        reasons.append("Job marked active")
    title = job.get("title")
    if title:
        reasons.append(f"Ranked for role: {title}")
    return reasons[:5]
