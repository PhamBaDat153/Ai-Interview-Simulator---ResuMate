"""Fit the numbers in retrieval/config_default.yaml. The CVs that give the final numbers are never looked at.

    python -m eval.tune --backend bge               # dev mô phỏng
    python -m eval.tune --backend bge --people      # một phần ba số CV do người gán nhãn

Features are computed once (about two minutes on a 6 GB laptop GPU) and kept in indexes/, so trying other grids is instant.
Results go to stdout; copying them into the config is a deliberate, manual step. The cross-encoder reads the postings that
the current config would hand it, so run it again after changing the coverage or level numbers.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import time
from dataclasses import replace
from pathlib import Path

import numpy as np

from eval.data import GOLD_QRELS, RetrievalSet, pipeline_with_index
from retrieval.coverage import CvVectors, best_similarities, coverage_score, experience
from retrieval.index import Filters
from retrieval.job_store import NICE
from retrieval.level import level_fit
from retrieval.pipeline import Pipeline, PipelineConfig
from textutil import mostly_vietnamese

DISCOUNT = 1.0 / np.log2(np.arange(2, 12))


def features(pipeline: Pipeline, data: RetrievalSet, head: int) -> dict[str, np.ndarray]:
    """Arrays of shape (queries, jobs) or (queries, requirement parts of all jobs)."""
    entries = [row for row in pipeline.index.snapshot.rows if row.job.job_id in data.active]
    position = {entry.job.job_id: index for index, entry in enumerate(entries)}
    everything = Filters(only_active=False, allowed_ids=frozenset(position))
    # One value per part of a requirement; the generator knows one skill per requirement.
    skills = {entry.job.job_id: [row["skill"] for row, item in zip(sorted(data.raw_jobs[entry.job.job_id]["requirements"],
                                                                          key=lambda row: row["kind"] != "MUST"), entry.job.requirements)
                                 for _ in item.parts] for entry in entries}
    vectors, config = [entry.requirements for entry in entries], pipeline.config
    columns: dict[str, list] = {name: [] for name in ("dense", "sparse", "near", "far", "other", "ce", "gain", "shown", "same", "level", "years")}

    for query in data.queries:
        text = query["cv_text"]
        cv = CvVectors.encode([text], pipeline.encoder)[0]
        dense, sparse = np.zeros(len(entries), np.float32), np.zeros(len(entries), np.float32)
        for hit in pipeline.index.search(pipeline.encoder.encode([text])[0], everything, top_k=len(entries)):
            index = position[hit.entry.job.job_id]
            dense[index], sparse[index] = hit.dense, hit.sparse
        other = np.array([entry.job.vietnamese != mostly_vietnamese(text) for entry in entries])
        # With a bonus this large only the CV phrases in the same language count (near), or only the others (far).
        near, far = (np.concatenate(best_similarities(vectors, cv, replace(config.coverage, other_language=bonus))) for bonus in (-1.0, 1.0))

        # Levels beyond the neighbouring one, recovered from the factor for a step of 1.
        fits = [level_fit(cv.years, entry.job.level, 1.0) for entry in entries]
        beyond = np.array([0 if fit is None else round(1.0 - fit.factor) for fit in fits], np.int8)
        covered = np.array([coverage_score(entry.job.requirements, row, config.coverage, cv.years)
                            for entry, row in zip(entries, best_similarities(vectors, cv, config.coverage))])
        rough = (config.w_dense * dense + config.w_sparse * sparse + config.r1_other_language * other + covered) * (1 - config.level_step * beyond)
        ce = np.full(len(entries), np.nan, np.float32)
        top = np.argsort(-rough)[:head]
        ce[top] = pipeline.reranker.score([(pipeline._question(entries[i].job), pipeline._focus(cv, entries[i])) for i in top])

        graded = data.qrels[query["cv_id"]]
        owned = set(query["skills"])
        columns["dense"].append(dense)
        columns["sparse"].append(sparse)
        columns["near"].append(near.astype(np.float32))
        columns["far"].append((far - 1.0).astype(np.float32))
        columns["other"].append(other)
        columns["ce"].append(ce)
        columns["gain"].append(np.array([graded.get(entry.job.job_id, 0) for entry in entries], np.int8))
        columns["shown"].append(np.array([skill in owned for entry in entries for skill in skills[entry.job.job_id]]))
        columns["same"].append(np.array([data.raw_jobs[entry.job.job_id]["occupation"] == query["occupation"] for entry in entries]))
        columns["level"].append(beyond)
        columns["years"].append(np.array([share for entry in entries for item, share in zip(entry.job.requirements, experience(entry.job.requirements, cv.years))
                                          for _ in item.parts], np.float32))

    result = {name: np.stack(values) for name, values in columns.items()}
    result["count"] = np.array([len(entry.requirements) for entry in entries])
    result["nice"] = np.array([item.kind == NICE for entry in entries for item in entry.job.requirements for _ in item.parts])
    result["share"] = np.array([1 / len(item.parts) for entry in entries for item in entry.job.requirements for _ in item.parts])
    return result


def cached_features(args: argparse.Namespace) -> dict[str, np.ndarray]:
    code = b"".join(path.read_bytes() for path in sorted((Path(__file__).parents[1] / "retrieval").glob("*.*")) if path.is_file())
    data = RetrievalSet.load("gold_dev", GOLD_QRELS, args.limit) if args.people else RetrievalSet.load("dev", limit=args.limit)
    if not data.queries:
        raise SystemExit("Chưa có nhãn của người. Xem data/gold/README.md.")
    code += json.dumps(data.qrels, sort_keys=True).encode()
    key = hashlib.sha256(code + json.dumps([args.head, args.limit, sorted(data.active), [q["cv_id"] for q in data.queries]]).encode())
    pipeline = pipeline_with_index(args.backend, data.jobs)
    path = Path(pipeline.index.directory) / f"tune-{key.hexdigest()[:12]}.npz"
    if not path.is_file():
        started = time.perf_counter()
        np.savez(path, **features(pipeline, data, args.head))
        print(f"Tính đặc trưng: {time.perf_counter() - started:.0f} giây")
    with np.load(path) as stored:
        return dict(stored)


def ndcg(score: np.ndarray, gain: np.ndarray) -> float:
    """Mean nDCG@10 over all queries."""
    top = np.argsort(-score, axis=1, kind="stable")[:, :10]
    value = 2.0 ** gain - 1
    ideal = -np.sort(-value, axis=1)[:, :10] @ DISCOUNT
    return float(np.mean((np.take_along_axis(value, top, axis=1) @ DISCOUNT)[ideal > 0] / ideal[ideal > 0]))


def sigmoid(value: np.ndarray) -> np.ndarray:
    return 1.0 / (1.0 + np.exp(-value))


def places(score: np.ndarray) -> np.ndarray:
    return np.argsort(np.argsort(-score, axis=1), axis=1)


def logistic(features: np.ndarray, label: np.ndarray) -> tuple[float, float, float, float]:
    """Slope, what the second feature is worth in units of the first one, midpoint and log loss, both classes counting the same."""
    from sklearn.linear_model import LogisticRegression

    fit = LogisticRegression(C=1e6, class_weight="balanced").fit(features, label)
    slope, *others = fit.coef_[0]
    margin = fit.decision_function(features) * np.where(label, 1, -1)
    loss = np.mean([np.mean(np.logaddexp(0, -margin[label == side])) for side in (True, False)])
    return float(slope), float(others[0] / slope) if others else 0.0, float(-fit.intercept_[0] / slope), float(loss)


def main() -> int:
    from sklearn.metrics import roc_auc_score

    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--backend", choices=["hash", "bge"], default="bge")
    parser.add_argument("--head", type=int, default=30, help="số tin mỗi truy vấn cho cross-encoder đọc")
    parser.add_argument("--limit", type=int, help="chỉ dùng một phần truy vấn dev")
    parser.add_argument("--people", action="store_true", help="dùng nhãn của người thay cho dev mô phỏng")
    args = parser.parse_args()
    data = cached_features(args)
    gain, starts = data["gain"], np.append(0, np.cumsum(data["count"])[:-1])
    print(f"{gain.shape[0]} CV để hiệu chỉnh, {gain.shape[1]} tin còn hạn\n")

    current = PipelineConfig.load(args.backend)
    midpoint, scale, offset = current.coverage.midpoint, current.coverage.scale, current.coverage.other_language
    if not args.people:
        # 1. Coverage as the probability that the CV shows a requirement of its own field. People grade whole postings, so
        # their labels say nothing about single requirements.
        mask = np.repeat(data["same"], data["count"], axis=1)
        far = np.repeat(data["other"], data["count"], axis=1)[mask]
        shown = data["shown"][mask]
        best = np.inf
        print("R2: other_language  AUC    midpoint  scale   log loss   tìm đúng kỹ năng có, ngưỡng 0.6: tin cùng ngôn ngữ / khác ngôn ngữ")
        for trial in np.arange(0, 0.125, 0.01):
            raw = np.maximum(data["near"], data["far"] + trial)[mask]
            slope, _, middle, loss = logistic(raw[:, None], shown)
            chance = sigmoid((raw - middle) * slope)
            found = [np.mean(chance[shown & side] >= .6) for side in (~far, far)]
            print(f"{trial:19.2f}  {roc_auc_score(shown, raw):.4f}  {middle:.3f}     {1 / slope:.3f}   {loss:.4f}     {found[0]:.1%} / {found[1]:.1%}")
            if loss < best:
                best, midpoint, scale, offset = loss, middle, 1 / slope, trial
        print(f"chọn other_language {offset:.2f}  midpoint {midpoint:.3f}  scale {scale:.3f}\n")

    def coverage(nice: float = 0.5) -> np.ndarray:
        weight = np.where(data["nice"], nice, 1.0) * data["share"]
        chance = sigmoid((np.maximum(data["near"], data["far"] + offset) - midpoint) / scale)
        return np.add.reduceat(chance * data["years"] * weight, starts, axis=1) / np.add.reduceat(weight, starts)

    # 2. Seniority.
    s_cov = coverage()
    print("level_step  nDCG@10 của độ phủ × cấp độ")
    for step in (0, 0.05, 0.1, 0.15, 0.2, 0.3):
        print(f"{step:9.2f}   {ndcg(s_cov * (1 - step * data['level']), gain):.4f}")

    # 3. First stage: weights and how many postings it must hand over.
    level = 1 - 0.15 * data["level"]
    print("\nw_dense   R1 một mình   sau R2: 100 tin   300 tin   1000 tin")
    for w in (0, 0.3, 0.5, 0.7, 0.9, 1.0):
        first = w * data["dense"] + (1 - w) * data["sparse"] + current.r1_other_language * data["other"]
        cells = [ndcg(first, gain)] + [ndcg(np.where(places(first) < k, s_cov * level, -1), gain) for k in (100, 300, 1000)]
        print(f"{w:7.1f}   " + "   ".join(f"{value:9.4f}" for value in cells))

    print("\nr1_other_language   tin rất hợp còn lại sau R1 (1000 tin)   trong 20 tin cho cross-encoder   nDCG@10   tin cùng ngôn ngữ trong 10 tin đầu")
    fits = gain == 2
    for bonus in (0, 0.02, 0.04, 0.06, 0.08, 0.1):
        first = current.w_dense * data["dense"] + current.w_sparse * data["sparse"] + bonus * data["other"]
        kept = places(first) < 1000
        chosen = places(np.where(kept, (first + s_cov) * level, -9)) < current.r3_candidates
        final = np.where(chosen, s_cov * level, -9)
        print(f"{bonus:17.2f}   {(kept & fits).sum() / fits.sum():37.1%}   {(chosen & fits).sum() / np.minimum(fits.sum(axis=1), current.r3_candidates).sum():30.1%}"
              f"   {ndcg(final, gain):7.4f}   {np.mean(~data['other'][places(final) < 10]):.1%}")

    # 4. Cross-encoder logits as probabilities, then the fusion weight.
    read = ~np.isnan(data["ce"])
    slope, bonus, shift, _ = logistic(np.column_stack([data["ce"][read], data["other"][read]]), gain[read] == 2)
    logit = np.nan_to_num(data["ce"], nan=-99) + bonus * data["other"]
    print(f"\nR3  AUC {roc_auc_score(gain[read] == 2, data['ce'][read]):.3f}, sau khi bù ngôn ngữ {roc_auc_score(gain[read] == 2, logit[read]):.3f}, trong {args.head} tin đầu"
          f"  ce_other_language {bonus:.2f}  ce_shift {shift:.2f}  ce_scale {1 / slope:.2f}")
    print("alpha   nDCG@10")
    calibrated = sigmoid((logit - shift) / max(1 / slope, 0.1))
    for alpha in np.arange(0, 1.01, 0.1):
        fused = (alpha * calibrated + (1 - alpha) * s_cov) * level
        print(f"{alpha:5.1f}   {ndcg(np.where(read, fused, fused - 10), gain):.4f}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
