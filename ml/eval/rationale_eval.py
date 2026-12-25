"""Does the score of a language model really depend on the lines it quotes? (RQ3, layer L3; needs the lab GPU)

    python -m eval.rationale_eval --name B2_7b_seed42 --pairs 30         # khoảng 2 giờ, dừng và chạy tiếp lúc nào cũng được
    python -m eval.rationale_eval --name B2_7b_seed42_gold --split gold

A model can name a reason that sounds right and had nothing to do with its score. So every CV is scored again without the
lines it quoted, with nothing but those lines, and, as a control, without random lines of about the same length.

Two more questions show whether the layers agree: do the quotes lie where the matching found its evidence (L1), and does
the model's score rise as well when a suggestion of the matching is carried out (L4)?

Answers are kept in reports/cache. Writes reports/rationale_<name>.json.
"""

from __future__ import annotations

import argparse
import json
import sys
from dataclasses import asdict, replace
from pathlib import Path
from typing import Any, Callable, Iterable

import numpy as np
from jsonschema import Draft202012Validator

from eval import metrics
from eval.data import JOBS, pipeline_with_index
from eval.stats import bootstrap_ci, holm, randomization_test
from eval.structured_eval import REPORTS, Answers, dev_prompts, gold_prompts
from llm.backends import load_backend
from llm.prompts import schema
from llm.service import parse_json
from retrieval.coverage import CvVectors
from retrieval.job_store import Job, read_jobs
from retrieval.pipeline import Pipeline
from settings import Settings, code_version
from xai.faithfulness import Faithfulness, Span, faithfulness
from xai.rationale_verify import verify_evidence_spans

TASK = "cv_jd_eval"
# Random controls per CV. Ten, as in the other tests, would keep a language model busy for a whole day.
DRAWS = 2

Row = dict[str, Any]


class NoAnswer(Exception):
    """The model gave no valid evaluation for one version of a CV."""


def with_cv(prompt: Row, old: str, new: str) -> Row:
    """The same prompt about another version of the CV."""
    if not any(old in message["text"] for message in prompt["messages"]):
        raise ValueError(f"{prompt['id']}: prompt không chứa nguyên văn CV")
    return prompt | {"messages": [message | {"text": message["text"].replace(old, new, 1)} for message in prompt["messages"]]}


def evaluation(answer: Row) -> Row:
    content = parse_json(answer["answers"][-1])
    if content is None or not Draft202012Validator(schema(TASK)).is_valid(content):
        raise NoAnswer
    return content


def examine(request: Row, prompt: Row, answers: Callable[[Row], Row], pipeline: Pipeline, job: Job, chance: np.random.Generator) -> Row | None:
    """One CV; None when the model quoted nothing from it."""
    cv_text = request["cv_text"]

    def score(versions: list[str]) -> list[float]:
        return [evaluation(answers(with_cv(prompt, cv_text, version)))["evaluationScore"] / 100 for version in versions]

    spans = evaluation(answers(prompt))["evidence_spans"]
    checks = verify_evidence_spans(spans, {"CV": cv_text, "JD": request["jd_text"]}).checks
    quotes = [(check.start, check.end) for span, check in zip(spans, checks) if check.ok and span["source"] == "CV"]
    lines = CvVectors.encode([cv_text], pipeline.encoder)[0].segments
    quoted = [line for line in lines if any(line[0] < end and start < line[1] for start, end in quotes)]
    if not quoted:
        return None

    # Only one length of rationale makes sense here: all that the model quoted.
    ranked = quoted + [line for line in lines if line not in quoted]
    result = asdict(faithfulness(score, cv_text, ranked, shares=(len(quoted) / len(lines),), draws=DRAWS))
    row = {"id": request["id"], "language": request["language"], "lines": len(lines), "quoted": len(quoted), **result}

    match = pipeline.rank(job, [cv_text], counterfactual=True)[0]
    supported = {(item.cv_start, item.cv_end) for item in match.coverage.items if item.coverage >= pipeline.config.coverage.covered and item.cv_start is not None}
    if supported:
        by_chance = [[lines[index] for index in chance.choice(len(lines), len(quoted), replace=False)] for _ in range(10)]
        row |= {"agreement": metrics.token_f1(_characters(quoted), _characters(supported)),
                "agreement_random": float(np.mean([metrics.token_f1(_characters(some), _characters(supported)) for some in by_chance]))}
    if match.counterfactuals:
        best = max(match.counterfactuals, key=lambda item: item["score_after"])
        before, after = score([cv_text, f"{cv_text}\n- {', '.join(best['add'])}"])
        row |= {"matching_gain": best["score_after"] - best["score_before"], "model_gain": after - before}
    return row


def _characters(spans: Iterable[Span]) -> set[int]:
    return {index for start, end in spans for index in range(start, end)}


def summarise(rows: list[Row]) -> Row:
    def column(name: str) -> list[float]:
        return [row[name] for row in rows if name in row]

    summary: Row = {name: asdict(bootstrap_ci(column(name))) for name in Faithfulness.__dataclass_fields__}
    names = ("comprehensiveness", "sufficiency")
    for name, value in zip(names, holm([randomization_test(column(name), column(f"random_{name}")) for name in names])):
        summary[f"p_{name}"] = value
    summary["quoted_share"] = round(float(np.mean([row["quoted"] / row["lines"] for row in rows])), 4)
    if column("agreement"):
        summary |= {name: asdict(bootstrap_ci(column(name))) for name in ("agreement", "agreement_random")}
        summary["p_agreement"] = randomization_test(column("agreement"), column("agreement_random"))
    if column("model_gain"):
        gains = np.array(column("model_gain"))
        summary["suggestions"] = {"n": len(gains), "score_rises": asdict(bootstrap_ci((gains > 0).astype(float))), "score_falls": round(float(np.mean(gains < 0)), 4),
                                  "mean_gain": asdict(bootstrap_ci(gains)), "mean_gain_of_the_matching": round(float(np.mean(column("matching_gain"))), 4)}
    return summary


def chosen(prompts: list[tuple[Row, Row]], count: int) -> list[tuple[Row, Row]]:
    """CVs that suit the posting at least partly: a score near zero has no room to fall. Evenly spaced over the occupations."""
    prompts = [(request, prompt) for request, prompt in prompts if request["grade"]]
    count = min(count, len(prompts))
    return [prompts[index * len(prompts) // count] for index in range(count)]


def run(name: str, answers: Answers, pairs: list[tuple[Row, Row]], pipeline: Pipeline, jobs: dict[str, Job], folder: Path = REPORTS, split: str = "dev") -> Row:
    rows, chance, left_out = [], np.random.default_rng(42), {"without_quotes": 0, "invalid_answers": 0}
    for number, (request, prompt) in enumerate(pairs, start=1):
        try:
            row = examine(request, prompt, answers, pipeline, jobs[request["job_id"]], chance)
            if row:
                rows.append(row)
            else:
                left_out["without_quotes"] += 1
        except NoAnswer:
            left_out["invalid_answers"] += 1
        print(f"  {number}/{len(pairs)}", flush=True)
    report = {"name": name, "split": split, "model": answers.backend.model, "code_version": code_version(), "pairs": len(rows), "left_out": left_out,
              "summary": summarise(rows) if rows else None, "rows": rows}
    (folder / f"rationale_{name}.json").write_text(json.dumps(report, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--name", required=True, help="tên lần chạy, ví dụ B2_7b_seed42")
    parser.add_argument("--split", choices=["dev", "gold"], default="dev")
    parser.add_argument("--pairs", type=int, default=30)
    parser.add_argument("--encoder", choices=["bge", "hash"], default="bge", help="mô hình so khớp; hash chỉ để thử")
    args = parser.parse_args(argv)

    pairs = chosen((dev_prompts if args.split == "dev" else gold_prompts)([TASK], sys.maxsize), args.pairs)
    if not pairs:
        print("Chưa có prompt để hỏi. Làm dữ liệu huấn luyện trước (data/sft/README.md)." if args.split == "dev" else
              "Chưa có nhãn của người (data/gold/README.md) hoặc chưa xuất prompts_gold.jsonl (data/sft/README.md).", file=sys.stderr)
        return 2
    settings = Settings.from_env()
    answers = Answers(load_backend(replace(settings, llm_timeout=600.0)), REPORTS / f"cache/rationale_{args.name}.jsonl", greedy=True)
    wanted = {request["job_id"] for request, _ in pairs}
    jobs = {job.job_id: job for job in read_jobs(JOBS) if job.job_id in wanted}
    report = run(args.name, answers, pairs, pipeline_with_index(args.encoder, list(jobs.values()), name="rationale"), jobs, split=args.split)
    print(json.dumps({key: value for key, value in report.items() if key != "rows"}, ensure_ascii=False, indent=1))
    if settings.llm_backend == "stub":
        print("Đây là câu trả lời mẫu có sẵn, không phải mô hình. Đặt ML_PROFILE=p3b hoặc p7b trong ml/.env.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
