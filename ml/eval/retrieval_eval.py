"""Ablation A0-A5 of the matching pipeline (docs/research/09_metrics_protocol.md, sections 1 and 2).

    python -m eval.retrieval_eval --split holdout --backend bge
    python -m eval.retrieval_eval --lists                      # kỹ năng viết gộp như CV và tin thật
    python -m eval.retrieval_eval --split gold --system A3 A4

Writes reports/retrieval_<split>_<backend>.json; reports/make_tables.py turns it into tables for the paper.
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from collections import defaultdict
from dataclasses import asdict, replace
from pathlib import Path
from typing import Any, Callable, Iterable, Mapping, Sequence

import numpy as np

from baselines.bm25 import JobRetriever
from eval import metrics
from eval.data import ALL_JOBS, GOLD_QRELS, SILVER_QRELS, RetrievalSet, pipeline_with_index, written_as_lists
from eval.stats import bootstrap_ci, holm, paired_difference, randomization_test
from retrieval.index import Filters
from retrieval.pipeline import Pipeline, PipelineConfig
from settings import ROOT, code_version

DEPTH = 100
MAIN = "ndcg@10"

# Changes to the full configuration, and what the table says about them.
SYSTEMS: dict[str, tuple[str, dict[str, Any] | None]] = {
    "A0": ("BM25 + trùng từ khoá", None),
    "A1": ("Vector ngữ nghĩa (dense)", {"w_dense": 1.0, "w_sparse": 0.0, "use_r2": False, "use_r3": False}),
    "A2": ("A1 + trọng số từ (learned sparse)", {"use_r2": False, "use_r3": False}),
    "A3": ("A2 + độ phủ yêu cầu", {"use_r3": False}),
    "A4": ("A3 + cross-encoder (đầy đủ)", {}),
    "A4-ce": ("A4 chỉ dùng điểm cross-encoder (α = 1)", {"alpha": 1.0}),
    "A4-level": ("A4 không xét cấp độ", {"level_step": 0.0}),
    "A4-active": ("A4 không lọc tin hết hạn", {}),
    "A4-language": ("A4 không bù khi CV và tin khác ngôn ngữ", {}),
}
COMPARISONS = [("A1", "A0"), ("A2", "A1"), ("A3", "A2"), ("A4", "A3"), ("A4", "A0"), ("A4", "A4-ce"), ("A4", "A4-level"), ("A4", "A4-active"),
               ("A4", "A4-language")]


class Remember:
    """Encoder and cross-encoder answers shared by all systems under test, so that every text is read once."""

    def __init__(self, model: Any):
        self._model, self._known = model, {}

    def __getattr__(self, name: str) -> Any:
        return getattr(self._model, name)

    def encode(self, texts: list[str], *, tokens: bool = False) -> list[Any]:
        return self._recall(texts, tokens, lambda missing: self._model.encode(missing, tokens=tokens))

    def score(self, pairs: list[tuple[str, str]]) -> list[float]:
        return self._recall(pairs, None, self._model.score)

    def _recall(self, items: Sequence[Any], variant: Any, compute: Callable[[list[Any]], list[Any]]) -> list[Any]:
        missing = [item for item in dict.fromkeys(items) if (variant, item) not in self._known]
        self._known.update({(variant, item): value for item, value in zip(missing, compute(missing) if missing else [])})
        return [self._known[variant, item] for item in items]


def one_threshold(config: PipelineConfig) -> PipelineConfig:
    """The configuration as fitted on dev before the languages of CV and posting were told apart."""
    if not config.coverage.other_language:
        return config
    return replace(config, r1_other_language=0.0, ce_other_language=0.0, ce_shift=0.8, ce_scale=2.6,
                   coverage=replace(config.coverage, midpoint=0.61, other_language=0.0))


def bm25(data: RetrievalSet) -> Callable[[str], list[str]]:
    jobs = [{**row, "requirements": "\n".join(item["text"] for item in row["requirements"])}
            for key, row in data.raw_jobs.items() if key in data.active]
    retriever = JobRetriever(jobs)
    return lambda text: [hit.job["job_id"] for hit in retriever.recommend(text, top_k=DEPTH, only_active=False)]


def ranker(system: str, pipeline: Pipeline, data: RetrievalSet) -> Callable[[str], list[str]]:
    changes = SYSTEMS[system][1]
    if changes is None:
        return bm25(data)
    filters = ALL_JOBS if system == "A4-active" else Filters(only_active=False, allowed_ids=data.active)
    config = one_threshold(pipeline.config) if system == "A4-language" else replace(pipeline.config, **changes)
    changed = Pipeline(pipeline.encoder, pipeline.reranker, pipeline.index, config)
    return lambda text: changed.ranking(text, filters, DEPTH)


def score_ranking(ranked: Sequence[str], graded: Mapping[str, float], active: Iterable[str]) -> dict[str, float]:
    """Only open postings can be right answers: an expired one is useless however well it fits."""
    active = set(active)
    graded = {key: value for key, value in graded.items() if key in active}
    related = {key for key, value in graded.items() if value >= 1}
    fitting = {key for key, value in graded.items() if value >= 2}
    return {MAIN: metrics.ndcg_at_k(ranked, graded, 10), "ndcg@5": metrics.ndcg_at_k(ranked, graded, 5),
            "p@5": metrics.precision_at_k(ranked, related, 5), "p@5_fit": metrics.precision_at_k(ranked, fitting, 5),
            "r@50": metrics.recall_at_k(ranked, fitting, 50), "r@100": metrics.recall_at_k(ranked, fitting, 100),
            "mrr_fit": metrics.reciprocal_rank(ranked, fitting), "active_p@10": metrics.active_precision_at_k(ranked, active, 10)}


def evaluate(systems: list[str], pipeline: Pipeline, data: RetrievalSet, timed: int) -> dict[str, Any]:
    shared = Pipeline(Remember(pipeline.encoder), Remember(pipeline.reranker), pipeline.index, pipeline.config)
    report: dict[str, Any] = {}

    for system in systems:
        rank = ranker(system, shared, data)
        rows = [{"query_id": query["cv_id"], "language": query["language"],
                 **score_ranking(rank(query["cv_text"]), data.qrels[query["cv_id"]], data.active)} for query in data.queries]
        names = [name for name in rows[0] if name not in ("query_id", "language")]
        groups = {"all": rows, **{language: [row for row in rows if row["language"] == language] for language in ("vi", "en")}}
        report[system] = {
            "description": SYSTEMS[system][0],
            "metrics": {group: {name: asdict(bootstrap_ci([row[name] for row in part])) for name in names}
                        for group, part in groups.items() if part},
            "latency_ms": latency(ranker(system, pipeline, data), [query["cv_text"] for query in data.queries[:timed]]),
            "per_query": rows,
        }
        print(f"{system:<10} {MAIN} {bootstrap_ci([row[MAIN] for row in rows])}  {report[system]['latency_ms']}")
    return report


def latency(rank: Callable[[str], list[str]], texts: list[str]) -> dict[str, float]:
    """Without the shared answers, after one warm-up query."""
    values = []
    for text in texts[:1] + texts:
        started = time.perf_counter()
        rank(text)
        values.append((time.perf_counter() - started) * 1000)
    return metrics.percentiles(values[1:])


def compare(report: Mapping[str, Any]) -> list[dict[str, Any]]:
    rows = []
    for better, worse in COMPARISONS:
        if better in report and worse in report:
            a, b = ([row[MAIN] for row in report[name]["per_query"]] for name in (better, worse))
            rows.append({"a": better, "b": worse, "metric": MAIN, "difference": asdict(paired_difference(a, b)),
                         "p_value": randomization_test(a, b)})
    for row, adjusted in zip(rows, holm([row["p_value"] for row in rows])):
        row["p_holm"] = adjusted
    return rows


def across_languages(pipeline: Pipeline, data: RetrievalSet) -> dict[str, float]:
    """Share of the first ten postings that are written in the other language than the CV."""
    found = defaultdict(list)
    for query in data.queries:
        ranked = ranker("A4", pipeline, data)(query["cv_text"])[:10]
        found[query["language"]].append(np.mean([data.raw_jobs[key]["language"] != query["language"] for key in ranked]))
    return {language: round(float(np.mean(values)), 3) for language, values in found.items()}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--split", choices=["dev", "holdout", "gold"], default="holdout")
    parser.add_argument("--backend", choices=["hash", "bge"], default="bge")
    parser.add_argument("--system", nargs="+", choices=list(SYSTEMS), default=list(SYSTEMS))
    parser.add_argument("--config", default="", help="tệp cấu hình thay cho retrieval/config_default.yaml")
    parser.add_argument("--lists", action="store_true", help="kỹ năng trong CV viết thành một dòng, mỗi yêu cầu của tin gộp hai kỹ năng")
    parser.add_argument("--limit", type=int, help="chỉ dùng một phần truy vấn")
    parser.add_argument("--timed", type=int, default=20, help="số truy vấn dùng để đo độ trễ")
    parser.add_argument("--out", type=Path)
    args = parser.parse_args(argv)

    qrels = GOLD_QRELS if args.split == "gold" else SILVER_QRELS
    data = RetrievalSet.load(args.split, qrels, args.limit)
    if not data.queries:
        print(f"Chưa có nhãn cho '{args.split}' trong {qrels.relative_to(ROOT)}. Xem data/LABELING_GUIDE.md.", file=sys.stderr)
        return 2

    if args.lists:
        data = written_as_lists(data)
    pipeline = pipeline_with_index(args.backend, data.jobs, config=args.config, name="lists" if args.lists else "eval")
    systems = evaluate(args.system, pipeline, data, args.timed)
    result = {
        "split": args.split, "lists": args.lists, "labels": "người gán" if args.split == "gold" else "luật sinh dữ liệu (silver), chỉ để theo dõi",
        "backend": args.backend, "provider": pipeline.provider, "code_version": code_version(), "config": asdict(pipeline.config),
        "queries": len(data.queries), "active_jobs": len(data.active), "systems": systems, "comparisons": compare(systems),
        "other_language_in_top10": across_languages(pipeline, data) if "A4" in args.system else None, "gpu": _gpu(),
    }

    path = args.out or ROOT / f"reports/retrieval_{args.split}_{args.backend}{'_lists' if args.lists else ''}.json"
    path.write_text(json.dumps(result, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    for row in result["comparisons"]:
        gain = row["difference"]
        print(f"{row['a']} - {row['b']}: {gain['mean']:+.3f} [{gain['low']:+.3f}, {gain['high']:+.3f}]  p(Holm) = {row['p_holm']:.4f}")
    print(f"Đã ghi {path}")
    return 0


def _gpu() -> dict[str, Any] | None:
    torch = sys.modules.get("torch")
    if torch is None or not torch.cuda.is_available():
        return None
    return {"name": torch.cuda.get_device_name(0), "peak_mb": torch.cuda.max_memory_allocated() // 2**20}


if __name__ == "__main__":
    raise SystemExit(main())
