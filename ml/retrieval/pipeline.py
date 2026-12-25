"""R1 -> R2 -> R3 matching between CVs and job postings, with the explanation of every score."""

from __future__ import annotations

import time
from dataclasses import dataclass, field, replace
from pathlib import Path
from typing import Any

import numpy as np

from retrieval.coverage import (CoverageConfig, CoverageResult, CvVectors, best_similarities, coverage_score, explain_coverage,
                                similarities)
from retrieval.encoder import Encoder, load_encoder
from retrieval.index import Entry, Filters, JobIndex
from retrieval.job_store import Job
from retrieval.level import LevelFit, level_fit
from retrieval.rerank import CrossEncoder, Reranker, load_reranker, sigmoid
from settings import MODEL_REVISIONS, Settings, code_version
from textutil import mostly_vietnamese

DEFAULT_CONFIG = Path(__file__).with_name("config_default.yaml")


@dataclass(frozen=True)
class PipelineConfig:
    w_dense: float = 0.7
    w_sparse: float = 0.3
    r1_top_k: int = 100
    r3_candidates: int = 20
    r3_question_chars: int = 600
    use_r2: bool = True
    use_r3: bool = True
    counterfactual_jobs: int = 3
    counterfactual_gaps: int = 2
    alpha: float = 0.6
    ce_shift: float = 0.0
    ce_scale: float = 1.0
    level_step: float = 0.15
    # What a CV and a posting in different languages lose in R1 and in the logit of the cross-encoder; given back here.
    r1_other_language: float = 0.0
    ce_other_language: float = 0.0
    search_midpoint: float = 0.5
    search_scale: float = 0.05
    search_threshold: float = 0.5
    coverage: CoverageConfig = field(default_factory=CoverageConfig)

    @classmethod
    def load(cls, backend: str, path: Path | str | None = None) -> "PipelineConfig":
        import yaml

        raw = yaml.safe_load(Path(path or DEFAULT_CONFIG).read_text(encoding="utf-8"))
        raw.update(raw.pop("backends", {}).get(backend, {}))
        return cls(**{**raw, "coverage": CoverageConfig(**raw.get("coverage", {}))})

    @property
    def system(self) -> str:
        """Name in the ablation table of the paper."""
        if self.use_r3:
            return "A4"
        if self.use_r2:
            return "A3"
        return "A2" if self.w_sparse else "A1"


@dataclass
class Match:
    """One CV against one posting."""

    entry: Entry
    dense: float | None
    sparse: float | None
    coverage: CoverageResult | None = None
    s_cov: float = 0.0
    cross_encoder: float | None = None
    level: LevelFit | None = None
    # The CV is not written in the language of the posting.
    other_language: bool = False
    final: float = 0.0
    # Order in which postings are handed to the cross-encoder.
    shortlist: float = 0.0
    counterfactuals: list[dict[str, Any]] = field(default_factory=list)

    def scores(self) -> dict[str, float | None]:
        return {"final": _round(self.final), "dense": _round(self.dense), "sparse": _round(self.sparse),
                "coverage": _round(self.s_cov), "cross_encoder": _round(self.cross_encoder)}


class Timer:
    def __init__(self) -> None:
        self.ms: dict[str, float] = {}
        self._last = time.perf_counter()

    def lap(self, name: str) -> None:
        now = time.perf_counter()
        self.ms[name] = round((now - self._last) * 1000, 1)
        self._last = now


class Pipeline:
    def __init__(self, encoder: Encoder, reranker: Reranker, index: JobIndex, config: PipelineConfig):
        self.encoder = encoder
        self.reranker = reranker
        self.index = index
        self.config = config

    @classmethod
    def from_settings(cls, settings: Settings) -> "Pipeline":
        backend = settings.retrieval_backend
        options = {"device": settings.retrieval_device} if backend == "bge" else {}
        encoder = load_encoder(backend, **options, **_revision(backend, "BAAI/bge-m3"))
        reranker = load_reranker(backend, **options, **_revision(backend, "BAAI/bge-reranker-v2-m3"))
        config = PipelineConfig.load(backend, settings.pipeline_config or None)
        if isinstance(reranker, CrossEncoder) and not reranker.device.startswith("cuda"):
            # Reading 20 CVs takes over a minute on a CPU; coverage alone still ranks and explains.
            config = replace(config, use_r3=False)
        return cls(encoder, reranker, JobIndex(encoder, settings.index_dir or None), config)

    @property
    def provider(self) -> str:
        return self.encoder.provider + (f"+{self.reranker.provider}" if self.config.use_r3 else "")

    @property
    def version(self) -> str:
        return f"{self.config.system}-{self.provider}@{code_version()}"

    # ===================== Job search =====================

    def search(self, query: str, filters: Filters, top_k: int) -> list[Match]:
        """Meaning (dense) or words, whichever says more: people also type company names, and Vietnamese without accents."""
        config, snapshot = self.config, self.index.snapshot
        hits = snapshot.search(self.encoder.encode([query])[0], filters, len(snapshot.rows), 1.0, 0.0)
        words = dict(zip(snapshot.entries, snapshot.word_match(query)))
        matches = []

        for hit in hits:
            meaning = sigmoid((hit.dense - config.search_midpoint) / config.search_scale)
            score = max(words[hit.entry.job.job_id], meaning)
            if score >= config.search_threshold:
                # Among postings that contain every word, the closer meaning goes first.
                matches.append(Match(hit.entry, hit.dense, hit.sparse, final=0.85 * score + 0.15 * meaning))
        return sorted(matches, key=lambda match: -match.final)[:top_k]

    # ===================== CV -> jobs =====================

    def recommend(self, cv_text: str, filters: Filters = Filters(), top_k: int = 10, *,
                  counterfactual: bool = False, timer: Timer | None = None) -> list[Match]:
        config, timer = self.config, timer or Timer()
        cv, matches = self._shortlist(cv_text, filters, max(config.r1_top_k, top_k), timer)

        if config.use_r3:
            matches = matches[:max(config.r3_candidates, top_k)]
            self._rerank([(cv, match) for match in matches])
        timer.lap("rerank")

        matches = sorted(matches, key=lambda match: -match.final)[:top_k]
        for match in matches:
            match.coverage = explain_coverage(match.entry.job.requirements, match.entry.requirements, cv, config.coverage)
            match.s_cov = match.coverage.score
        if counterfactual:
            self._counterfactuals(cv, matches[:config.counterfactual_jobs])
        timer.lap("explain")
        return matches

    def ranking(self, cv_text: str, filters: Filters = Filters(), depth: int = 100) -> list[str]:
        """Job ids only, for evaluation: the cross-encoder orders the head, earlier stages order the rest."""
        config = self.config
        if not config.use_r2 and not config.use_r3:
            matches = self._retrieve(cv_text, filters, depth)
        else:
            cv, matches = self._shortlist(cv_text, filters, max(config.r1_top_k, depth), Timer())
            head, tail = (matches[:config.r3_candidates], matches[config.r3_candidates:]) if config.use_r3 else (matches, [])
            if config.use_r3:
                self._rerank([(cv, match) for match in head])
            matches = sorted(head, key=lambda match: -match.final) + tail
        return [match.entry.job.job_id for match in matches[:depth]]

    def _retrieve(self, cv_text: str, filters: Filters, limit: int) -> list[Match]:
        config, vietnamese = self.config, mostly_vietnamese(cv_text)
        hits = self.index.search(self.encoder.encode([cv_text])[0], filters, top_k=limit, w_dense=config.w_dense, w_sparse=config.w_sparse,
                                 bonus=config.r1_other_language, vietnamese=vietnamese)
        return [Match(hit.entry, hit.dense, hit.sparse, final=hit.score, other_language=hit.entry.job.vietnamese != vietnamese) for hit in hits]

    def _shortlist(self, cv_text: str, filters: Filters, limit: int, timer: Timer) -> tuple[CvVectors, list[Match]]:
        config = self.config
        matches = self._retrieve(cv_text, filters, limit)
        timer.lap("retrieve")

        cv = CvVectors.encode([cv_text], self.encoder)[0]
        if config.use_r2:
            for match, best in zip(matches, best_similarities([match.entry.requirements for match in matches], cv, config.coverage)):
                match.s_cov = coverage_score(match.entry.job.requirements, best, config.coverage, cv.years)
                match.level = level_fit(cv.years, match.entry.job.level, config.level_step)
                match.shortlist = (match.final + match.s_cov) / 2 * _factor(match)
                match.final = match.s_cov * _factor(match)
            matches.sort(key=lambda match: -match.shortlist)
        timer.lap("coverage")
        return cv, matches

    # ===================== Job -> CVs =====================

    def rank(self, job: Job, cv_texts: list[str], *, counterfactual: bool = False) -> list[Match]:
        """Scores of each CV for one posting, in the order given."""
        entry = self.index.entry(job)
        pairs = []

        for encoded, cv in zip(self.encoder.encode(cv_texts), CvVectors.encode(cv_texts, self.encoder)):
            result = explain_coverage(job.requirements, entry.requirements, cv, self.config.coverage)
            match = Match(entry, float(encoded.dense @ entry.dense), None, coverage=result, s_cov=result.score,
                          level=level_fit(cv.years, job.level, self.config.level_step),
                          other_language=job.vietnamese != mostly_vietnamese(cv.text))
            match.final = result.score * _factor(match)
            pairs.append((cv, match))
        if self.config.use_r3:
            self._rerank(pairs)
        if counterfactual:
            for cv, match in pairs:
                self._counterfactuals(cv, [match])
        return [match for _, match in pairs]

    # ===================== Steps =====================

    def _rerank(self, pairs: list[tuple[CvVectors, Match]]) -> None:
        scores = self.reranker.score([(self._question(match.entry.job), self._focus(cv, match.entry)) for cv, match in pairs])
        for (_, match), score in zip(pairs, scores):
            match.cross_encoder = score
            match.final = self._fuse(score, match.s_cov, match)

    def _fuse(self, cross_encoder: float, s_cov: float, match: Match) -> float:
        alpha = self.config.alpha if self.config.use_r2 else 1.0
        return (alpha * self._calibrated(cross_encoder, match.other_language) + (1.0 - alpha) * s_cov) * _factor(match)

    def _calibrated(self, cross_encoder: float, other_language: bool) -> float:
        config = self.config
        return sigmoid((cross_encoder + config.ce_other_language * other_language - config.ce_shift) / config.ce_scale)

    def _question(self, job: Job) -> str:
        return job.query[:self.config.r3_question_chars]

    def _focus(self, cv: CvVectors, entry: Entry, reserve: int = 0) -> str:
        """A CV that does not fit the cross-encoder is cut to the sentences closest to this posting."""
        budget = self.reranker.max_length - self.config.r3_question_chars // 3 - reserve
        if len(cv.tokens) <= budget or not entry.requirements:
            return cv.text

        similarity = similarities(entry.requirements, cv, self.config.coverage)
        relevance = similarity.mean(axis=0) + similarity.max(axis=0)
        sizes = np.diff(np.append(cv.starts, len(cv.tokens)))
        kept = []
        for row in np.argsort(-relevance):
            if sizes[row] <= budget:
                kept.append(row)
                budget -= sizes[row]
        return "\n".join(cv.text[slice(*cv.segments[row])] for row in sorted(kept))

    def _counterfactuals(self, cv: CvVectors, matches: list[Match]) -> None:
        """Score each match again as if the CV showed one missing requirement (XAI L4)."""
        config = self.config
        trials: list[tuple[Match, int, float]] = []

        for match in matches:
            items = match.coverage.items if match.coverage else []
            # Somebody who knows Java but not for long enough cannot fix that by adding "Java".
            gaps = [index for index, item in enumerate(items) if item.skill < config.coverage.covered]
            gaps.sort(key=lambda index: (items[index].requirement.kind != "MUST", items[index].coverage))
            requirements, vectors = match.entry.job.requirements, match.entry.requirements
            starts = np.cumsum([0, *(len(item.parts) for item in requirements)])
            for index in gaps[:config.counterfactual_gaps]:
                best = best_similarities([vectors], cv.plus(vectors[starts[index]:starts[index + 1]]), config.coverage)[0]
                trials.append((match, index, coverage_score(requirements, best, config.coverage, cv.years)))

        if config.use_r3:
            reranked = self.reranker.score([
                (self._question(match.entry.job), self._focus(cv, match.entry, reserve=60) + "\n" + match.entry.job.requirements[index].core)
                for match, index, _ in trials])
        else:
            reranked = [None] * len(trials)

        for (match, index, s_cov), score in zip(trials, reranked):
            after = s_cov * _factor(match) if score is None else self._fuse(score, s_cov, match)
            if after > match.final:
                item = match.coverage.items[index]
                match.counterfactuals.append({"add": list(item.missing) or [item.requirement.text],
                                              "score_before": _round(match.final), "score_after": _round(after)})


def _factor(match: Match) -> float:
    return match.level.factor if match.level else 1.0


def _revision(backend: str, model: str) -> dict[str, Any]:
    return {"revision": MODEL_REVISIONS[model]} if backend == "bge" else {}


def _round(value: float | None) -> float | None:
    return None if value is None else round(float(value), 4)
