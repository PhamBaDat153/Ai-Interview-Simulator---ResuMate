"""Do the explanations name what the score really depends on? (RQ3; section 4 of the metrics protocol)

    python -m eval.xai_eval --backend bge --split holdout --pairs 30      # khoảng 15 phút trên RTX 3050
    python -m eval.xai_eval --backend bge --split gold                    # có thêm phần so với bằng chứng do người bôi
    python -m eval.xai_eval --backend hash --pairs 8                      # thử nhanh, không cần mô hình

L1  sentences ranked by the coverage they contribute, tested on the final score
L2  words ranked by Integrated Gradients and by two simpler methods, tested on the cross-encoder score they explain
L4  gaps that were planted in synthetic CVs, and what happens when suggestions are really carried out
L3 (quotes of the language model) is tested by eval/rationale_eval.py, which needs the lab GPU.
Gold pairs also say whether the explanations point at the places that people marked (plausibility).
Every rationale is compared with random text of the same length. Writes reports/xai_<split>_<backend>.json.
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from dataclasses import asdict, dataclass, replace
from typing import Any

import numpy as np

from baselines.attribution import attention_rollout, gradient_times_input
from eval import metrics
from eval.data import CVS, GOLD_FIT, RetrievalSet, pipeline_with_index, read_jsonl
from eval.retrieval_eval import Remember
from eval.stats import bootstrap_ci, holm, randomization_test
from retrieval.coverage import CvVectors, similarities
from retrieval.job_store import Job
from retrieval.pipeline import Match, Pipeline
from settings import ROOT, code_version
from textutil import mostly_vietnamese
from xai.counterfactual import validity
from xai.faithfulness import FILLER, Faithfulness, Span, faithfulness

FILLERS = {"delete": "", "replace": FILLER}
RIVALS = {"Gradient × Input": gradient_times_input, "Attention rollout": attention_rollout}
# "Fits well" for counterfactuals, on the scale of the final score (section 6 of the protocol).
THRESHOLD = 0.7

Row = dict[str, Any]


def pairs(split: str, count: int) -> list[Row]:
    """CVs with the posting they were written for, evenly spaced over the occupations; or the pairs that people labelled."""
    if split == "gold":
        cvs = {row["cv_id"]: row for row in read_jsonl(CVS)}
        rows = [cvs[row["cv_id"]] | {"anchor_job_id": row["job_id"], "human": row} for row in read_jsonl(GOLD_FIT)]
    else:
        rows = [row for row in read_jsonl(CVS) if row["split"] == split]
    return [rows[int(index * len(rows) / min(count, len(rows)))] for index in range(min(count, len(rows)))]


# ===================== L1 and L2 =====================


def ranked_sentences(pipeline: Pipeline, job: Job, match: Match, cv_text: str) -> list[Span]:
    """Most important first: the coverage a sentence supports, then how close it comes to any requirement."""
    cv = CvVectors.encode([cv_text], pipeline.encoder)[0]
    support = dict.fromkeys(cv.segments, 0.0)
    for item in match.coverage.items:
        if item.cv_start is not None:
            support[item.cv_start, item.cv_end] += item.contribution
    closeness = dict(zip(cv.segments, similarities(pipeline.index.entry(job).requirements, cv, pipeline.config.coverage).max(axis=0)))
    return sorted(cv.segments, key=lambda span: (-support[span], -closeness[span]))


def sentence_faithfulness(pipeline: Pipeline, job: Job, match: Match, cv_text: str) -> dict[str, Faithfulness]:
    ranked = ranked_sentences(pipeline, job, match, cv_text)
    return {name: faithfulness(lambda texts: [item.final for item in pipeline.rank(job, texts)], cv_text, ranked, filler=filler)
            for name, filler in FILLERS.items()}


@dataclass
class Words:
    """What one CV says about the attributions of the cross-encoder."""

    own: dict[str, Faithfulness]
    rivals: dict[str, dict[str, Faithfulness]]
    weights: list[tuple[int, int, float]]
    convergence_delta: float
    seconds: float


def word_faithfulness(pipeline: Pipeline, job: Job, cv_text: str) -> Words:
    from xai.ig import integrated_gradients

    question, reranker = pipeline._question(job), pipeline.reranker
    other_language = job.vietnamese != mostly_vietnamese(cv_text)

    def score(texts: list[str]) -> list[float]:
        return [pipeline._calibrated(value, other_language) for value in reranker.score([(question, text) for text in texts])]

    def test(words: list[tuple[int, int, float]]) -> dict[str, Faithfulness]:
        ranked = [(start, end) for start, end, _ in sorted(words, key=lambda word: -word[2])]
        return {name: faithfulness(score, cv_text, ranked, filler=filler) for name, filler in FILLERS.items()}

    started = time.perf_counter()
    result = integrated_gradients(reranker, question, cv_text)
    seconds, words = time.perf_counter() - started, result.cv.words()
    return Words(test(words), {name: test(method(reranker, question, cv_text).words()) for name, method in RIVALS.items()},
                 words, result.convergence_delta, seconds)


def against_rivals(results: list[Words]) -> Row:
    """The same measures for the simpler methods, and whether Integrated Gradients really names better words."""
    summary = {name: summarise([row.rivals[name] for row in results]) for name in RIVALS}
    tests = [(name, filler) for name in RIVALS for filler in FILLERS]
    p_values = [randomization_test([row.own[filler].comprehensiveness for row in results], [row.rivals[name][filler].comprehensiveness for row in results])
                for name, filler in tests]
    for (name, filler), value in zip(tests, holm(p_values)):
        summary[name][filler]["p_against_ig"] = value
    return summary


# ===================== Compared with people =====================


def same_places(row: Row, job: Job, match: Match, sentences: list[Span], covered: float, chance: np.random.Generator) -> Row:
    """One gold pair: which requirements the CV shows, and where. ``row["human"]`` holds the spans that people marked."""
    marked: dict[str, list[Span]] = {}
    for span in row["human"]["evidence_spans"]:
        marked.setdefault(span["requirement"], []).append((span["start"], span["end"]))
    items = list(zip(job.requirements, match.coverage.items))
    everything = [span for spans in marked.values() for span in spans]
    chosen = list({(item.cv_start, item.cv_end) for _, item in items if item.coverage >= covered and item.cv_start is not None})

    def closeness(spans: list[Span]) -> tuple[float, float]:
        characters = ({index for start, end in part for index in range(start, end)} for part in (spans, everything))
        return metrics.token_f1(*characters), metrics.iou_f1(spans, everything)

    lines = np.array(sentences)
    by_chance = [closeness([tuple(span) for span in chance.choice(lines, min(len(chosen), len(lines)), replace=False)]) for _ in range(10)] if chosen else [(0.0, 0.0)]
    (token, iou), (token_chance, iou_chance) = closeness(chosen), np.mean(by_chance, axis=0)
    return {"missing": [text.text not in marked for text, _ in items], "coverage": [item.coverage for _, item in items],
            "right_place": [any(item.cv_start < end and start < item.cv_end for start, end in marked[text.text])
                            for text, item in items if text.text in marked and item.coverage >= covered and item.cv_start is not None],
            "token_f1": token, "iou_f1": iou, "token_f1_random": float(token_chance), "iou_f1_random": float(iou_chance)}


def word_ranking(row: Row, words: list[tuple[int, int, float]]) -> tuple[float, float]:
    """Area under the precision-recall curve of the word weights, and what random weights would reach."""
    from sklearn.metrics import average_precision_score

    marked = [(span["start"], span["end"]) for span in row["human"]["evidence_spans"]]
    truth = [any(start < b and a < end for a, b in marked) for start, end, _ in words]
    return (float(average_precision_score(truth, [weight for *_, weight in words])), float(np.mean(truth))) if any(truth) else (float("nan"), float("nan"))


def plausibility(places: list[Row], rankings: list[tuple[float, float]], covered: float) -> Row:
    from sklearn.metrics import roc_auc_score

    missing, coverage = ([value for row in places for value in row[name]] for name in ("missing", "coverage"))
    columns = {name: [row[name] for row in places] for name in ("token_f1", "token_f1_random", "iou_f1", "iou_f1_random")}
    right = [value for row in places for value in row["right_place"]]
    result = {"pairs": len(places), "gaps": metrics.binary_scores(missing, [value < covered for value in coverage]),
              "coverage_auc": float(roc_auc_score(missing, [-value for value in coverage])) if 0 < sum(missing) < len(missing) else None,
              "right_place": float(np.mean(right)) if right else None, **{name: asdict(bootstrap_ci(values)) for name, values in columns.items()},
              "p_token_f1": randomization_test(columns["token_f1"], columns["token_f1_random"])}
    if rankings:
        found, chance = zip(*rankings)
        result |= {"auprc": asdict(bootstrap_ci(found)), "auprc_random": asdict(bootstrap_ci(chance)), "p_auprc": randomization_test(found, chance)}
    return result


# ===================== L4 =====================


def gaps(rows: list[Row], pipeline: Pipeline, jobs: dict[str, Job], raw_jobs: dict[str, Row]) -> Row:
    """Listed gaps against the skills that the generator left out. The generator knows exactly what each CV shows."""
    recall, truth, listed, evidence = [], [], [], []
    for row in rows:
        job, skills = jobs[row["anchor_job_id"]], [item["skill"] for item in raw_jobs[row["anchor_job_id"]]["requirements"]]
        items = pipeline.rank(job, [row["cv_text"]])[0].coverage.items
        gap = {skill for skill, item in zip(skills, items) if item.skill < pipeline.config.coverage.covered}
        planted = set(row["planted_gaps"]) & set(skills)
        if planted:
            recall.append(len(planted & gap) / len(planted))
        for skill, item in zip(skills, items):
            truth.append(skill not in row["skills"])
            listed.append(skill in gap)
            places = row["skill_spans"].get(skill)
            if places and skill not in gap:
                evidence.append(any(item.cv_start < end and start < item.cv_end for start, end in places))
    return {"cvs": len(rows), "planted_gap_recall": asdict(bootstrap_ci(recall)), "all_gaps": metrics.binary_scores(truth, listed),
            "gaps_per_job": round(sum(listed) / len(rows), 2),
            "evidence_shows_the_skill": round(float(np.mean(evidence)), 4) if evidence else None}


def counterfactuals(rows: list[Row], pipeline: Pipeline, jobs: dict[str, Job]) -> Row:
    """The promised score against the score of a CV in which the sentence was really added."""
    promised, real, before = [], [], []
    for row in rows:
        job = jobs[row["anchor_job_id"]]
        match = pipeline.rank(job, [row["cv_text"]], counterfactual=True)[0]
        for item in match.counterfactuals:
            changed = pipeline.rank(job, [f"{row['cv_text']}\n- {', '.join(item['add'])}"])[0]
            before.append(item["score_before"])
            promised.append(item["score_after"])
            real.append(changed.final)
    if not promised:
        return {"suggestions": 0}
    below = [{"score_before": a, "score_after": b} for a, b in zip(before, real) if a < THRESHOLD]
    return {"suggestions": len(promised), "score_rises": round(float(np.mean(np.array(real) > np.array(before))), 4),
            "mean_promised_gain": round(float(np.mean(np.array(promised) - np.array(before))), 4),
            "mean_real_gain": round(float(np.mean(np.array(real) - np.array(before))), 4),
            "mean_error": round(float(np.mean(np.abs(np.array(promised) - np.array(real)))), 4),
            "threshold": THRESHOLD, "validity": round(validity(below, THRESHOLD), 4), "below_threshold": len(below)}


def smallest_sets(rows: list[Row], pipeline: Pipeline, jobs: dict[str, Job]) -> Row:
    """How many missing skills must a CV really gain to pass the threshold? Largest gain first, scored again after each."""
    below, needed = 0, []
    for row in rows:
        job, text, added = jobs[row["anchor_job_id"]], row["cv_text"], []
        match = pipeline.rank(job, [text], counterfactual=True)[0]
        below += match.final < THRESHOLD
        while match.final < THRESHOLD and (left := [item for item in match.counterfactuals if item["add"] not in added]):
            best = max(left, key=lambda item: item["score_after"])
            added.append(best["add"])
            text += f"\n- {', '.join(best['add'])}"
            match = pipeline.rank(job, [text], counterfactual=True)[0]
        if added and match.final >= THRESHOLD:
            needed.append(len(added))
    return {"threshold": THRESHOLD, "cvs": len(rows), "below_threshold": below, "reached": asdict(bootstrap_ci([1.0] * len(needed) + [0.0] * (below - len(needed)))) if below else None,
            "additions": {str(count): needed.count(count) for count in sorted(set(needed))}, "mean_additions": round(float(np.mean(needed)), 2) if needed else None}


# ===================== Summary =====================


def summarise(results: list[dict[str, Faithfulness]]) -> Row:
    summary = {}
    for name in FILLERS:
        part = [result[name] for result in results]
        columns = {key: [getattr(item, key) for item in part] for key in Faithfulness.__dataclass_fields__}
        summary[name] = {key: asdict(bootstrap_ci(values)) for key, values in columns.items()} | {
            "better_than_random": round(float(np.mean([item.better_than_random for item in part])), 4),
            "p_comprehensiveness": randomization_test(columns["comprehensiveness"], columns["random_comprehensiveness"]),
            "p_sufficiency": randomization_test(columns["sufficiency"], columns["random_sufficiency"])}
    return summary


def adjust(report: Row) -> None:
    """Holm over all tests of the run."""
    tests = [(part, key) for layer in ("L1", "L2") if layer in report for part in report[layer]["methods"].values() for key in ("p_comprehensiveness", "p_sufficiency")]
    for (part, key), value in zip(tests, holm([part[key] for part, key in tests])):
        part[key] = value


def evaluate(split: str, backend: str, count: int, words: bool) -> Row:
    data = RetrievalSet.load("holdout" if split == "gold" else split)
    jobs, rows = {job.job_id: job for job in data.jobs}, pairs(split, count)
    base = pipeline_with_index(backend, data.jobs)
    # Variants of one CV share most sentences; each is read once.
    pipeline = Pipeline(Remember(base.encoder), base.reranker, base.index, base.config)
    report: Row = {"split": split, "backend": backend, "provider": base.provider, "code_version": code_version(), "pairs": len(rows)}

    sentences, tokens, places, rankings = [], [], [], []
    covered, chance = base.config.coverage.covered, np.random.default_rng(42)
    for number, row in enumerate(rows, start=1):
        job = jobs[row["anchor_job_id"]]
        match = pipeline.rank(job, [row["cv_text"]])[0]
        sentences.append(sentence_faithfulness(pipeline, job, match, row["cv_text"]))
        if "human" in row:
            places.append(same_places(row, job, match, CvVectors.encode([row["cv_text"]], pipeline.encoder)[0].segments, covered, chance))
        if words:
            tokens.append(word_faithfulness(base, job, row["cv_text"]))
            if "human" in row:
                rankings.append(word_ranking(row, tokens[-1].weights))
        if number % 5 == 0:
            print(f"  {number}/{len(rows)}", flush=True)

    report["L1"] = {"unit": "câu trong CV", "score": "điểm khớp cuối cùng", "methods": summarise(sentences)}
    if words:
        deltas = [row.convergence_delta for row in tokens]
        report["L2"] = {"unit": "từ trong CV", "score": "điểm cross-encoder", "methods": summarise([row.own for row in tokens]), "rivals": against_rivals(tokens),
                        "seconds": metrics.percentiles([row.seconds for row in tokens], (50, 95)), "converged": round(float(np.mean(np.array(deltas) <= 0.05)), 4),
                        "convergence_delta": metrics.percentiles(deltas, (50, 95)) | {"mean": round(float(np.mean(deltas)), 4)}}
    adjust(report)
    if places:
        report["plausibility"] = plausibility(places, rankings, covered)
        return report

    # Coverage alone: cheap enough for the whole split.
    light = Pipeline(pipeline.encoder, base.reranker, base.index, replace(base.config, use_r3=False))
    everyone = [row for row in read_jsonl(CVS) if row["split"] == split]
    report["L4"] = {"gaps": gaps(everyone, light, jobs, data.raw_jobs), "counterfactuals": counterfactuals(rows, pipeline, jobs),
                    "smallest_sets": smallest_sets(everyone, pipeline, jobs)}
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--split", choices=["dev", "holdout", "gold"], default="holdout")
    parser.add_argument("--backend", choices=["hash", "bge"], default="bge")
    parser.add_argument("--pairs", type=int, default=30)
    args = parser.parse_args(argv)

    if args.split == "gold" and not read_jsonl(GOLD_FIT):
        print("Chưa có nhãn của người trong data/gold/fit.jsonl (xem data/gold/README.md).", file=sys.stderr)
        return 2
    report = evaluate(args.split, args.backend, args.pairs, words=args.backend == "bge")
    path = ROOT / f"reports/xai_{args.split}_{args.backend}.json"
    path.write_text(json.dumps(report, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    for layer in ("L1", "L2"):
        for name, part in report.get(layer, {}).get("methods", {}).items():
            print(f"{layer} {name:<8} comp {part['comprehensiveness']['mean']:+.3f} (ngẫu nhiên {part['random_comprehensiveness']['mean']:+.3f}, p {part['p_comprehensiveness']:.4f})   "
                  f"suff {part['sufficiency']['mean']:+.3f} (ngẫu nhiên {part['random_sufficiency']['mean']:+.3f}, p {part['p_sufficiency']:.4f})   tốt hơn ngẫu nhiên {part['better_than_random']:.0%}")
    for name, methods in report.get("L2", {}).get("rivals", {}).items():
        for filler, part in methods.items():
            print(f"{name:<17} {filler:<8} comp {part['comprehensiveness']['mean']:+.3f}   suff {part['sufficiency']['mean']:+.3f}   p so với IG {part['p_against_ig']:.4f}")
    print(json.dumps({**{name: report[name] for name in ("plausibility", "L4") if name in report}, **({"ig": {key: report["L2"][key] for key in ("seconds", "converged", "convergence_delta")}} if "L2" in report else {})}, ensure_ascii=False, indent=1))
    print(f"Đã ghi {path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
