"""Quality of the structured answers of a language model (RQ2, gate G4; section 3 of the metrics protocol).

    python -m eval.structured_eval --name B1_3b --shots 2                  # mô hình đang cấu hình trong ml/.env, 2 ví dụ mẫu
    python -m eval.structured_eval --name B2_3b --tasks jd_structure --limit 60
    python -m eval.structured_eval --name B4_3b --free                    # không ép khuôn JSON
    python -m eval.structured_eval --name B2_3b_gold --split gold         # so với nhãn của người, số liệu cho bài báo
    python -m eval.structured_eval --compare B1_3b B2_3b

Prompts are those of data/sft/work, exactly as the website writes them (see data/sft/README.md). Dev answers are compared
with what the generator knows; only the gold split says how far a model agrees with people. Answers are kept in
reports/cache, so an interrupted run continues where it stopped.
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
import time
from collections import Counter
from dataclasses import asdict, replace
from pathlib import Path
from typing import Any, Callable, Iterable

import numpy as np
from jsonschema import Draft202012Validator

from data.sft.build_sft import CHECKS, Dropped
from data.sft.teach import Pace, fingerprint
from eval import metrics
from eval.data import read_jsonl
from eval.stats import bootstrap_ci, bootstrap_statistic, mcnemar, paired_difference, randomization_test
from llm.backends import Backend, load_backend
from llm.prompts import TASKS, Message, schema, sources, without_injections
from llm.service import parse_json
from settings import ROOT, Settings, code_version
from xai.rationale_verify import verify_evidence_spans

WORK = ROOT / "data/sft/work"
GOLD = ROOT / "data/gold"
SILVER = ROOT / "data/sft/silver_train.jsonl"
REPORTS = ROOT / "reports"
GATE_VALIDITY = 0.98
# Room for a question after two solved ones. Qwen2.5 reads up to 32,768 tokens.
CONTEXT_WITH_EXAMPLES = 24_576
# Same bands as the scoring prompt: below 40 "rất ít phù hợp", from 70 on "khá phù hợp" or better.
BANDS = (40, 70)
# People use five steps. For a CV the limits are the milestones of the scoring prompt, for an answer (0-10) equal parts.
FIT_LIMITS = (40, 60, 70, 90)
ANSWER_LIMITS = (3, 5, 7, 9)
# Two requirements with at least this cosine mean the same.
SAME_REQUIREMENT = 0.85

Row = dict[str, Any]


# ===================== Asking the model =====================


def dev_prompts(tasks: Iterable[str], limit: int, folder: Path = WORK) -> list[tuple[Row, Row]]:
    """(request, prompt) pairs, evenly spaced within each task so that all languages and occupations stay in."""
    known = folder / "answers_jd.jsonl"
    labels = {row["id"]: row["content"] for row in read_jsonl(known)} if known.is_file() else {}
    by_task: dict[str, list[tuple[Row, Row]]] = {}
    for request, prompt in _prompts(folder, ("start", "turns"), "dev", tasks):
        by_task.setdefault(prompt["task"], []).append((request | {"labels": labels.get(prompt["id"])}, prompt))
    return [rows[int(index * len(rows) / min(limit, len(rows)))] for rows in by_task.values() for index in range(min(limit, len(rows)))]


def gold_prompts(tasks: Iterable[str], limit: int, folder: Path = WORK, gold: Path = GOLD) -> list[tuple[Row, Row]]:
    """Only what people have labelled: the fit of a CV, and the answers of an interview."""
    fits = {row["pair_id"]: row for row in read_jsonl(gold / "fit.jsonl")}
    answers: dict[str, dict[str, Row]] = {}
    for row in read_jsonl(gold / "interview.jsonl"):
        report, question = row["item_id"].split("/")
        answers.setdefault(report, {})[question] = row
    count, result = Counter(), []
    for request, prompt in _prompts(folder, ("gold",), "gold", tasks):
        human = (fits if prompt["task"] == "cv_jd_eval" else answers).get(prompt["id"])
        if human and count[prompt["task"]] < limit:
            count[prompt["task"]] += 1
            result.append((request | {"human": human}, prompt))
    return result


def _prompts(folder: Path, stages: Iterable[str], split: str, tasks: Iterable[str]) -> Iterable[tuple[Row, Row]]:
    for stage in stages:
        if (folder / f"prompts_{stage}.jsonl").is_file():
            requests = {row["id"]: row for row in read_jsonl(folder / f"requests_{stage}.jsonl") if row["split"] == split}
            yield from ((requests[prompt["id"]], prompt) for prompt in read_jsonl(folder / f"prompts_{stage}.jsonl")
                        if prompt["id"] in requests and prompt["task"] in tasks)


def conversation(prompt: Row) -> list[Message]:
    system = [Message("system", prompt["system"])] if prompt.get("system") else []
    return without_injections(system + [Message(item["role"], item["text"]) for item in prompt["messages"]])[0]


def ask(backend: Backend, prompt: Row, *, greedy: bool = False) -> Row:
    """Like the service: one retry when the first answer does not follow the schema. ``greedy`` always takes the likeliest word."""
    validator, answers, timing = Draft202012Validator(schema(prompt["task"])), [], []
    for retry in (True,) if greedy else (False, True):
        started = time.perf_counter()
        answers.append(backend.generate(prompt["task"], conversation(prompt), retry=retry))
        timing.append(round((time.perf_counter() - started) * 1000, 1))
        content = parse_json(answers[-1])
        if content is not None and validator.is_valid(content):
            break
    return {"id": prompt["id"], "answers": answers, "ms": timing}


class Answers:
    """What a model has said so far, kept on disk: an interrupted run continues where it stopped."""

    def __init__(self, backend: Backend, file: Path, *, rpm: float = 0, greedy: bool = False):
        self.backend, self.file, self.pace, self.greedy = backend, file, Pace(rpm), greedy
        file.parent.mkdir(parents=True, exist_ok=True)
        rows = read_jsonl(file) if file.is_file() else []
        self.rows = {(row["id"], row["prompt"]): row for row in rows if row["model"] == backend.model}

    def knows(self, prompt: Row) -> bool:
        return (prompt["id"], fingerprint(prompt)) in self.rows

    def __call__(self, prompt: Row) -> Row:
        key = prompt["id"], fingerprint(prompt)
        if key not in self.rows:
            self.pace.wait()
            self.rows[key] = ask(self.backend, prompt, greedy=self.greedy) | {"prompt": key[1], "model": self.backend.model}
            with self.file.open("a", encoding="utf-8", newline="\n") as file:
                file.write(json.dumps(self.rows[key], ensure_ascii=False) + "\n")
        return self.rows[key]


# ===================== Variants of a model =====================


def solved_examples(count: int, file: Path = SILVER) -> dict[tuple[str, str], list[Row]]:
    """Training rows to show before a question, per task and language (few-shot).

    They come from the shorter half, and from different grades where there are any: a good and a poor CV show the scale.
    """
    groups: dict[tuple[str, str], list[Row]] = {}
    for row in sorted(read_jsonl(file), key=lambda row: sum(len(message["content"]) for message in row["messages"])):
        groups.setdefault((row["task"], row["language"]), []).append(row)
    chosen = {}
    for key, rows in groups.items():
        rows, number = sorted(rows[:max(count, len(rows) // 2)], key=lambda row: row["grade"] or 0), min(count, len(rows))
        chosen[key] = [rows[(2 * index + 1) * len(rows) // (2 * number)] for index in range(number)]
    return chosen


def with_examples(prompt: Row, examples: list[Row]) -> Row:
    """The question after solved ones, each written exactly like a training row."""
    if not examples:
        return prompt
    solved = [{"role": item["role"], "text": item["content"]} for row in examples
              for item in (*row["messages"], {"role": "assistant", "content": row["completion"]})]
    own = [{"role": "system", "text": prompt["system"]}] if prompt.get("system") else []
    return prompt | {"system": None, "messages": solved + own + prompt["messages"]}


class FreeText:
    """Takes the place of the grammars of a model in this process: it may write anything."""

    available = False

    def processors(self, task: str) -> list[Any]:
        return []


# ===================== Judging one answer =====================


def completeness(content: Row | None, task: str) -> float:
    """Share of required fields that are there with the right type, also in answers that are invalid as a whole."""
    properties, required = schema(task)["properties"], schema(task)["required"]
    return sum(name in (content or {}) and Draft202012Validator(properties[name]).is_valid(content[name]) for name in required) / len(required)


def step(score: float, limits: tuple[int, ...]) -> int:
    return sum(score >= limit for limit in limits)


def judge(request: Row, prompt: Row, answer: Row, same: Callable[[list[str], list[str]], np.ndarray]) -> Row:
    task, validator = prompt["task"], Draft202012Validator(schema(prompt["task"]))
    contents = [parse_json(raw) for raw in answer["answers"]]
    valid = [content is not None and validator.is_valid(content) for content in contents]
    row = {"id": prompt["id"], "task": task, "language": request["language"], "valid_first": valid[0], "valid": valid[-1],
           "completeness": completeness(contents[0], task), "ms": sum(answer["ms"])}
    if not valid[-1]:
        return row

    content, data = contents[-1], sources(conversation(prompt))
    if "evidence_spans" in content:
        grounding = verify_evidence_spans(content["evidence_spans"], data)
        row |= {"quotes": grounding.total, "quotes_found": grounding.verified}
    if task == "cv_jd_eval" and "human" in request:
        marked = {index for span in request["human"]["evidence_spans"] for index in range(span["start"], span["end"])}
        quoted = {index for span, check in zip(content["evidence_spans"], grounding.checks) if span["source"] == "CV" for index in range(check.start, check.end)}
        return row | {"score": content["evaluationScore"], "step": 1 + step(content["evaluationScore"], FIT_LIMITS), "human": request["human"]["fit"],
                      "evidence_f1": metrics.token_f1(quoted, marked)}
    if task == "cv_jd_eval":
        return row | {"score": content["evaluationScore"], "band": step(content["evaluationScore"], BANDS), "grade": request["grade"]}
    if task == "interview_report" and "human" in request:
        given = {item["questionId"]: item["score"] for item in content["questions"]}
        row["answers"] = [{"score": given[key], "step": 1 + step(given[key], ANSWER_LIMITS), "human": label["score"]}
                          for key, label in request["human"].items() if key in given]
    if task == "jd_structure":
        return row | judge_posting(content, request["labels"], same)
    try:
        CHECKS[task](content, request, data)
        return row | {"follows_rules": True}
    except Dropped as reason:
        return row | {"follows_rules": False, "broken_rule": str(reason)}


def judge_posting(content: Row, labels: Row, same: Callable[[list[str], list[str]], np.ndarray]) -> Row:
    from scipy.optimize import linear_sum_assignment

    found, wanted = content["requirements"], labels["requirements"]
    pairs = []
    if found and wanted:
        similarity = same([item["text"] for item in found], [item["text"] for item in wanted])
        pairs = [(a, b) for a, b in zip(*linear_sum_assignment(-similarity)) if similarity[a, b] >= SAME_REQUIREMENT]
    warned, planted = (Counter(item["type"] for item in part["warnings"]) for part in (content, labels))
    hits = sum((warned & planted).values())
    return {"requirement_f1": 2 * len(pairs) / (len(found) + len(wanted)) if found or wanted else 1.0,
            "kind_right": sum(found[a]["kind"] == wanted[b]["kind"] for a, b in pairs), "kind_total": len(pairs),
            "warnings_right": hits, "warnings_given": sum(warned.values()), "warnings_planted": sum(planted.values())}


def meaning(backend: str) -> Callable[[list[str], list[str]], np.ndarray]:
    """Cosine between two lists of phrases. On the CPU, because the language model needs the GPU."""
    from retrieval.encoder import load_encoder
    from settings import MODEL_REVISIONS

    options = {"device": "cpu", "revision": MODEL_REVISIONS["BAAI/bge-m3"]} if backend == "bge" else {}
    encoder, known = load_encoder(backend, **options), {}

    def similarity(first: list[str], second: list[str]) -> np.ndarray:
        missing = [text for text in dict.fromkeys(first + second) if text not in known]
        known.update(zip(missing, (item.dense for item in encoder.encode(missing)) if missing else ()))
        return np.stack([known[text] for text in first]) @ np.stack([known[text] for text in second]).T

    return similarity


# ===================== Summary =====================


def summarise(rows: list[Row]) -> dict[str, Any]:
    def share(top: str, bottom: str, part: list[Row]) -> float | None:
        total = sum(row.get(bottom, 0) for row in part)
        return round(sum(row.get(top, 0) for row in part) / total, 4) if total else None

    result = {}
    for task in [name for name in TASKS if any(row["task"] == name for row in rows)] + ["all"]:
        part = [row for row in rows if task in (row["task"], "all")]
        summary: dict[str, Any] = {
            "n": len(part), "valid_first": asdict(bootstrap_ci([row["valid_first"] for row in part])),
            "valid": asdict(bootstrap_ci([row["valid"] for row in part])), "completeness": round(float(np.mean([row["completeness"] for row in part])), 4),
            "grounding": share("quotes_found", "quotes", part), "latency_ms": metrics.percentiles([row["ms"] for row in part])}
        rules = [row["follows_rules"] for row in part if "follows_rules" in row]
        if rules:
            summary |= {"follows_rules": round(float(np.mean(rules)), 4),
                        "broken_rules": dict(Counter(row["broken_rule"] for row in part if "broken_rule" in row).most_common())}
        graded = [row for row in part if "grade" in row]
        if task == "cv_jd_eval" and len(graded) > 1:
            grades, scores = [row["grade"] for row in graded], [row["score"] for row in graded]
            summary |= {"qwk": asdict(bootstrap_statistic(metrics.quadratic_weighted_kappa, grades, [row["band"] for row in graded])),
                        "spearman": asdict(bootstrap_statistic(metrics.spearman, grades, scores)),
                        "mean_score_by_grade": {str(grade): round(float(np.mean([row["score"] for row in graded if row["grade"] == grade])), 1)
                                                for grade in sorted(set(grades))}}
        people = [row for row in part if "human" in row]
        if task == "cv_jd_eval" and len(people) > 1:
            summary |= agreement([[row] for row in people]) | {"evidence_f1": asdict(bootstrap_ci([row["evidence_f1"] for row in people]))}
        if task == "interview_report" and any(row.get("answers") for row in part):
            summary |= agreement([row["answers"] for row in part if row.get("answers")])
        if task == "jd_structure":
            summary |= {"requirement_f1": asdict(bootstrap_ci([row.get("requirement_f1", 0.0) for row in part])), "kind_accuracy": share("kind_right", "kind_total", part),
                        "warning_precision": share("warnings_right", "warnings_given", part), "warning_recall": share("warnings_right", "warnings_planted", part)}
        result[task] = summary
    return result


def agreement(groups: list[list[Row]]) -> Row:
    """Agreement with people. The answers of one interview belong together, so whole interviews are drawn."""
    def over(statistic: Callable[..., float], name: str) -> Callable[[Any], float]:
        return lambda chosen: statistic(*zip(*((row["human"], row[name]) for index in chosen for row in groups[index])))

    return {"labels": sum(map(len, groups)), "qwk_people": asdict(bootstrap_statistic(over(metrics.quadratic_weighted_kappa, "step"), range(len(groups)))),
            "spearman_people": asdict(bootstrap_statistic(over(metrics.spearman, "score"), range(len(groups))))}


def card_memory_mb() -> int | None:
    """Memory in use on the whole card, which also covers a model server in another process."""
    try:
        run = subprocess.run(["nvidia-smi", "--query-gpu=memory.used", "--format=csv,noheader,nounits"], capture_output=True, text=True, timeout=10)
        return int(run.stdout.split("\n")[0])
    except (OSError, ValueError, subprocess.SubprocessError):
        return None


def compare(first: Row, second: Row) -> list[Row]:
    """Paired tests on the prompts that both systems answered."""
    left, right = ({row["id"]: row for row in report["rows"]} for report in (first, second))
    shared = [key for key in left if key in right]
    a, b = [left[key] for key in shared], [right[key] for key in shared]
    result = [{"metric": "JSON hợp lệ ngay lần đầu", "n": len(shared), "a": np.mean([row["valid_first"] for row in a]), "b": np.mean([row["valid_first"] for row in b]),
               "p_value": mcnemar([row["valid_first"] for row in a], [row["valid_first"] for row in b]), "test": "McNemar"}]

    people = any("human" in row or "answers" in row for row in a + b)

    # A missing or invalid score counts as the largest possible error.
    def error(row: Row) -> float:
        if people:
            return abs(row["step"] - row["human"]) if "step" in row else 4.0
        return abs(row["band"] - row["grade"]) if "band" in row else 2.0

    def answer_error(row: Row) -> float:
        return float(np.mean([abs(answer["step"] - answer["human"]) for answer in row["answers"]])) if row.get("answers") else 4.0

    values = [(f"Sai lệch mức điểm CV so với {'người' if people else 'bộ sinh'} (càng nhỏ càng tốt)", "cv_jd_eval", error),
              ("F1 yêu cầu của tin tuyển dụng", "jd_structure", lambda row: row.get("requirement_f1", 0.0))]
    if people:
        values.append(("Sai lệch điểm câu trả lời so với người (càng nhỏ càng tốt)", "interview_report", answer_error))
    for name, task, value in values:
        pairs = [(value(x), value(y)) for x, y in zip(a, b) if x["task"] == task]
        if pairs:
            x, y = map(list, zip(*pairs))
            result.append({"metric": name, "n": len(pairs), "a": np.mean(x), "b": np.mean(y), "difference": asdict(paired_difference(y, x)),
                           "p_value": randomization_test(x, y), "test": "hoán vị ghép cặp"})
    return [{key: float(value) if isinstance(value, np.floating) else value for key, value in row.items()} for row in result]


# ===================== Command line =====================


def run(name: str, backend: Backend, pairs: list[tuple[Row, Row]], encoder: str, folder: Path = REPORTS, split: str = "dev", *,
        examples: dict[tuple[str, str], list[Row]] | None = None, rpm: float = 0) -> Row:
    answers = Answers(backend, folder / f"cache/structured_{name}.jsonl", rpm=rpm)
    asked = [with_examples(prompt, (examples or {}).get((prompt["task"], request["language"]), [])) for request, prompt in pairs]
    started, todo = time.monotonic(), [prompt for prompt in asked if not answers.knows(prompt)]
    print(f"{backend.model}: {len(pairs)} câu hỏi, còn {len(todo)}")
    for number, prompt in enumerate(todo, start=1):
        answers(prompt)
        if number % 10 == 0:
            each = (time.monotonic() - started) / number
            print(f"  {number}/{len(todo)}, còn khoảng {each * (len(todo) - number) / 60:.0f} phút", flush=True)

    memory = card_memory_mb()
    same = meaning(encoder) if any(prompt["task"] == "jd_structure" for _, prompt in pairs) else None
    # Judged against the question alone: the CVs of the examples are not a source of quotes.
    rows = [judge(request, prompt, answers(full), same) for (request, prompt), full in zip(pairs, asked)]
    torch = sys.modules.get("torch")
    report = {"name": name, "split": split, "model": backend.model, "backend": backend.info(), "examples": max(map(len, examples.values()), default=0) if examples else 0,
              "code_version": code_version(), "summary": summarise(rows),
              "by_language": {language: summarise(part) for language in ("vi", "en") if (part := [row for row in rows if row["language"] == language])},
              "peak_vram_mb": torch.cuda.max_memory_allocated() // 2**20 if torch and torch.cuda.is_available() else None, "card_used_mb": memory, "rows": rows}
    (folder / f"structured_{name}.json").write_text(json.dumps(report, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--name", help="tên lần chạy, ví dụ B1_3b, B2_3b_seed42")
    parser.add_argument("--tasks", nargs="+", choices=TASKS, default=list(TASKS))
    parser.add_argument("--split", choices=["dev", "gold"], default="dev")
    parser.add_argument("--limit", type=int, help="số câu hỏi mỗi tác vụ, mặc định 40 với dev và tất cả với gold")
    parser.add_argument("--shots", type=int, choices=[0, 1, 2], default=0, help="số ví dụ đã giải đặt trước mỗi câu hỏi, lấy từ silver_train.jsonl")
    parser.add_argument("--free", action="store_true", help="không ép mô hình viết đúng khuôn JSON")
    parser.add_argument("--rpm", type=float, default=0, help="số lần gọi tối đa mỗi phút, khi mô hình là dịch vụ bên ngoài")
    parser.add_argument("--encoder", choices=["bge", "hash"], default="bge", help="so nghĩa hai yêu cầu bằng bge-m3; hash chỉ để thử")
    parser.add_argument("--compare", nargs=2, metavar=("A", "B"), help="so sánh hai lần chạy đã có")
    args = parser.parse_args(argv)

    if args.compare:
        reports = [json.loads((REPORTS / f"structured_{name}.json").read_text(encoding="utf-8")) for name in args.compare]
        for row in compare(*reports):
            print(f"{row['metric']}: {args.compare[0]} {row['a']:.3f}, {args.compare[1]} {row['b']:.3f}, n = {row['n']}, p = {row['p_value']:.4f} ({row['test']})")
        return 0
    if not args.name:
        parser.error("cần --name hoặc --compare")

    pairs = dev_prompts(args.tasks, args.limit or 40) if args.split == "dev" else gold_prompts(args.tasks, args.limit or sys.maxsize)
    if not pairs:
        print("Chưa có prompt để hỏi. Chạy hai bước đầu trong data/sft/README.md trước." if args.split == "dev" else
              "Chưa có nhãn của người (data/gold/README.md) hoặc chưa xuất prompts_gold.jsonl (data/sft/README.md).", file=sys.stderr)
        return 2
    if args.shots and not SILVER.is_file():
        print("Chưa có silver_train.jsonl để lấy ví dụ. Làm dữ liệu huấn luyện trước (data/sft/README.md).", file=sys.stderr)
        return 2
    settings = Settings.from_env()
    # No website waits for these answers.
    backend = load_backend(replace(settings, llm_timeout=600.0, llm_context=max(settings.llm_context, CONTEXT_WITH_EXAMPLES if args.shots else 0)))
    if args.free:
        if not hasattr(backend, "grammars"):
            parser.error("--free chỉ dùng được khi mô hình chạy trong chương trình này (ML_PROFILE=p7b hoặc p3b)")
        backend.grammars = FreeText()
        backend.model += ", không ép JSON"
    report = run(args.name, backend, pairs, args.encoder, split=args.split, examples=solved_examples(args.shots) if args.shots else None, rpm=args.rpm)
    print(json.dumps(report["summary"], ensure_ascii=False, indent=1))
    valid = report["summary"]["all"]["valid"]["mean"]
    print(f"G4 (JSON hợp lệ ≥ {GATE_VALIDITY:.0%}): {'ĐẠT' if valid >= GATE_VALIDITY else 'CHƯA ĐẠT'} ({valid:.1%})")
    if settings.llm_backend == "stub":
        print("Đây là câu trả lời mẫu có sẵn, không phải mô hình. Đặt ML_PROFILE=p3b hoặc p7b trong ml/.env.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
