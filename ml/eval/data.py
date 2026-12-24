"""Loading of queries, postings and relevance labels for evaluation."""

from __future__ import annotations

import json
import re
import zlib
from dataclasses import dataclass, replace
from itertools import zip_longest
from pathlib import Path
from typing import Any

from retrieval.index import Filters
from retrieval.job_store import MUST, NICE, Job, Requirement, read_jobs
from retrieval.pipeline import Pipeline
from settings import ROOT, Settings

DATA = ROOT / "data"
JOBS = DATA / "jobs/synthetic/jobs_v2.jsonl"
CVS = DATA / "cv/synthetic/cvs_v2.jsonl"
SILVER_QRELS = DATA / "silver/qrels.jsonl"
GOLD_QRELS = DATA / "gold/qrels.jsonl"
GOLD_FIT = DATA / "gold/fit.jsonl"
# The generator's own calendar: "still open" must not depend on the day the evaluation runs.
ALL_JOBS = Filters(only_active=False)


def reserved_for_gold(job_id: str) -> bool:
    """Half of the holdout postings. Silver dev data must not use them, so that people label pairs nothing was tuned on."""
    return zlib.crc32(job_id.encode()) % 2 == 0


def tuning_cvs() -> frozenset[str]:
    """A third of the CVs that people label: two of every occupation, as many Vietnamese as English ones.

    eval/tune.py --people may look at their labels. The final numbers come from the other two thirds.
    """
    return frozenset(row["cv_id"] for row in [row for row in read_jsonl(CVS) if row["split"] == "holdout"][::3])


def read_jsonl(path: Path) -> list[dict[str, Any]]:
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


@dataclass
class RetrievalSet:
    queries: list[dict[str, Any]]
    # query id -> job id -> 0, 1 or 2
    qrels: dict[str, dict[str, float]]
    jobs: list[Job]
    raw_jobs: dict[str, dict[str, Any]]

    @property
    def active(self) -> frozenset[str]:
        return frozenset(key for key, row in self.raw_jobs.items() if row["is_active"])

    @classmethod
    def load(cls, split: str, qrels: Path = SILVER_QRELS, limit: int | None = None) -> "RetrievalSet":
        graded: dict[str, dict[str, float]] = {}
        for row in read_jsonl(qrels):
            if row.get("split", split) == split:
                graded.setdefault(row["query_id"], {})[row["job_id"]] = float(row["rel"])
        queries = [row for row in read_jsonl(CVS) if row["cv_id"] in graded]
        if split in ("gold", "gold_dev"):
            tuning = tuning_cvs()
            queries = [row for row in queries if (row["cv_id"] in tuning) == (split == "gold_dev")]
        if limit and limit < len(queries):
            # Evenly spaced, so every occupation stays represented.
            queries = [queries[int(index * len(queries) / limit)] for index in range(limit)]
        return cls(queries, {row["cv_id"]: graded[row["cv_id"]] for row in queries}, read_jobs(JOBS),
                   {row["job_id"]: row for row in read_jsonl(JOBS)})


def written_as_lists(data: RetrievalSet) -> RetrievalSet:
    """The same people and postings in the style of real ones: the skills of a CV on one line, two requirements in one.

    The generator writes one skill per line, which is the easy case for a comparison of single phrases.
    """
    raw = {}
    for key, row in data.raw_jobs.items():
        merged = []
        for kind in (MUST, NICE):
            items = [item for item in row["requirements"] if item["kind"] == kind]
            merged += [{**first, "text": first["text"] + (f", {Requirement(kind, second['text']).core}" if second else "")}
                       for first, second in zip_longest(items[::2], items[1::2])]
        raw[key] = {**row, "requirements": merged}
    skills = re.compile(r"(?m)^(SKILLS|KỸ NĂNG)\n((?:- .+\n?)+)")
    queries = [{**row, "cv_text": skills.sub(lambda match: f"{match[1]}\n{', '.join(match[2].strip()[2:].split(chr(10) + '- '))}\n", row["cv_text"])}
               for row in data.queries]
    return replace(data, queries=queries, jobs=[Job.from_dict(row) for row in raw.values()], raw_jobs=raw)


def pipeline_with_index(backend: str, jobs: list[Job], *, device: str = "auto", config: str = "", name: str = "eval") -> Pipeline:
    """Reuses the vectors of earlier evaluation runs as long as the postings did not change."""
    pipeline = Pipeline.from_settings(Settings(retrieval_backend=backend, retrieval_device=device, pipeline_config=config,
                                               index_dir=str(ROOT / "indexes" / f"{name}-{backend}")))
    pipeline.index.load()
    pipeline.index.rebuild(jobs)
    return pipeline
