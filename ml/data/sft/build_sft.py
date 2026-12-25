"""Turn prompts and teacher answers into training rows, dropping everything that would teach a bad habit.

    python data/sft/build_sft.py          # -> silver_train.jsonl, silver_dev.jsonl, SILVER_STATS.md
"""

from __future__ import annotations

import hashlib
import json
import os
import re
import sys
from collections import Counter
from pathlib import Path
from typing import Any, Callable

from jsonschema import Draft202012Validator

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))

from data.sft.teach import fingerprint  # noqa: E402
from llm.prompts import Message, schema, sources  # noqa: E402
from textutil import mostly_vietnamese  # noqa: E402
from xai.rationale_verify import verify_span  # noqa: E402

WORK = Path(os.environ.get("SFT_WORK", HERE / "work"))
SOURCES = [("requests_start.jsonl", "prompts_start.jsonl", ("answers_start.jsonl", "answers_jd.jsonl")),
           ("requests_turns.jsonl", "prompts_turns.jsonl", ("answers_turns.jsonl",))]
VERDICTS = [(85, "STRONG_HIRE"), (70, "HIRE"), (55, "LEAN_HIRE"), (0, "NO_HIRE")]

Row = dict[str, Any]


class Dropped(Exception):
    """The reason ends up in the statistics."""


# ===================== Checks per task =====================


def check_evaluation(content: Row, request: Row, data: dict[str, str]) -> Row:
    spans = [span for span in content["evidence_spans"] if verify_span(span, data).ok]
    if len(spans) < 2 or len(spans) < 0.6 * len(content["evidence_spans"]):
        raise Dropped("trích dẫn không có trong CV/JD")
    low, high = {2: (55, 100), 1: (25, 85), 0: (0, 60)}[request["grade"]]
    if not low <= content["evaluationScore"] <= high:
        raise Dropped("điểm trái với mức phù hợp đã biết")
    if not content["strengths"] and content["evaluationScore"] > 40:
        raise Dropped("điểm cao nhưng không nêu điểm mạnh")
    return content | {"evidence_spans": spans}


def check_plan(content: Row, request: Row, data: dict[str, str]) -> Row:
    config = request["config"]
    questions = content["questions"][:config["questionCount"]]
    if len(questions) < config["questionCount"]:
        raise Dropped("thiếu câu hỏi")
    _check_language(" ".join(item["question"] for item in questions), config["language"])
    if len({item["question"].strip().lower() for item in questions}) < len(questions):
        raise Dropped("câu hỏi trùng nhau")
    return content | {"level": config["level"], "questions": [item | {"id": f"q{index + 1}"} for index, item in enumerate(questions)]}


def check_turn(content: Row, request: Row, data: dict[str, str]) -> Row:
    known = {item["id"] for item in request["plan"]["questions"]}
    if content["currentQuestionId"] not in known | {""}:
        raise Dropped("mã câu hỏi không có trong kế hoạch")
    if len(content["reply"]) > 1200 or re.search(r"^\s*(#|[-*] )|\*\*", content["reply"], re.MULTILINE):
        raise Dropped("lời nói quá dài hoặc có Markdown")
    if content["ended"] and len(request["transcript"]) < 3:
        raise Dropped("kết thúc quá sớm")
    _check_language(content["reply"], request["config"]["language"])
    return content


def check_report(content: Row, request: Row, data: dict[str, str]) -> Row:
    planned = [item["id"] for item in request["plan"]["questions"]]
    rows = {item["questionId"]: item for item in content["questions"]}
    if set(planned) - set(rows):
        raise Dropped("báo cáo thiếu câu hỏi")
    wanted = next(name for score, name in VERDICTS if content["overallScore"] >= score)
    average = 10 * sum(rows[key]["score"] for key in planned) / len(planned)
    if abs(average - content["overallScore"]) > 25:
        raise Dropped("điểm tổng lệch xa điểm từng câu")
    return content | {"verdict": wanted, "questions": [rows[key] for key in planned],
                      "unansweredQuestionIds": [key for key in planned if key in content["unansweredQuestionIds"]]}


def check_posting(content: Row, request: Row, data: dict[str, str]) -> Row:
    return content


def _check_language(text: str, language: str) -> None:
    if mostly_vietnamese(text) != (language == "VI"):
        raise Dropped("sai ngôn ngữ")


CHECKS: dict[str, Callable[[Row, Row, dict[str, str]], Row]] = {
    "cv_jd_eval": check_evaluation, "interview_plan": check_plan, "interview_turn": check_turn, "interview_report": check_report,
    "jd_structure": check_posting}


# ===================== Assembly =====================


def ordered(value: Any, node: Row) -> Any:
    """Fields in the order of the schema, so the model always writes them in the same order."""
    if isinstance(value, dict):
        return {key: ordered(value[key], node["properties"][key]) for key in node["properties"] if key in value}
    return [ordered(item, node["items"]) for item in value] if isinstance(value, list) else value


def training_row(request: Row, prompt: Row, answer: Row) -> Row:
    task = prompt["task"]
    # Answers of the generator carry no fingerprint: they belong to the posting, not to a wording.
    if answer.get("prompt", fingerprint(prompt)) != fingerprint(prompt):
        raise Dropped("prompt đã đổi sau khi hỏi, chạy lại teach.py")
    if "content" not in answer:
        raise Dropped("mô hình thầy trả lời sai định dạng")
    messages = ([{"role": "system", "content": prompt["system"]}] if prompt.get("system") else []) \
        + [{"role": message["role"], "content": message["text"]} for message in prompt["messages"]]
    content = CHECKS[task](answer["content"], request, sources(Message(item["role"], item["content"]) for item in messages))
    if not Draft202012Validator(schema(task)).is_valid(content):
        raise Dropped("sai schema")
    return {"id": prompt["id"], "task": task, "split": request["split"], "language": request["language"], "cv_id": request.get("cv_id"),
            "job_id": request["job_id"], "grade": request.get("grade"), "teacher": answer["teacher"], "messages": messages,
            "completion": json.dumps(ordered(content, schema(task)), ensure_ascii=False)}


def build(work: Path) -> tuple[list[Row], Counter]:
    rows, reasons, seen = [], Counter(), set()
    for requests_file, prompts_file, answer_files in SOURCES:
        if not (work / prompts_file).is_file():
            continue
        requests = {row["id"]: row for row in _read(work / requests_file)}
        answers = {row["id"]: row for name in answer_files if (work / name).is_file() for row in _read(work / name)}
        for prompt in _read(work / prompts_file):
            # Holdout CVs, asked only to get interviews that people score.
            if requests[prompt["id"]]["split"] == "gold":
                continue
            if prompt["id"] not in answers:
                reasons[prompt["task"], "chưa có câu trả lời"] += 1
                continue
            try:
                row = training_row(requests[prompt["id"]], prompt, answers[prompt["id"]])
                digest = hashlib.sha256((row["messages"][-1]["content"] + row["completion"]).encode()).digest()
                if digest in seen:
                    raise Dropped("trùng mẫu khác")
                seen.add(digest)
                rows.append(row)
            except Dropped as reason:
                reasons[prompt["task"], str(reason)] += 1
    return rows, reasons


def _read(path: Path) -> list[Row]:
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def statistics(rows: list[Row], reasons: Counter) -> str:
    count = Counter((row["task"], row["split"], row["language"]) for row in rows)
    lines = ["# Dữ liệu huấn luyện silver", "", f"Mô hình thầy: {', '.join(sorted({row['teacher'] for row in rows})) or '(chưa có)'}.",
             "Nhãn do máy tạo: chỉ dùng cho train/dev, không bao giờ dùng làm test.", "",
             "| Tác vụ | Train VI | Train EN | Dev VI | Dev EN |", "|---|---|---|---|---|"]
    lines += [f"| {task} | " + " | ".join(str(count[task, split, language]) for split in ("train", "dev") for language in ("vi", "en")) + " |" for task in CHECKS]
    lines += [f"| **Tổng** | " + " | ".join(str(sum(count[task, split, language] for task in CHECKS)) for split in ("train", "dev") for language in ("vi", "en")) + " |",
              "", "| Bị loại | Lý do | Số mẫu |", "|---|---|---|", *(f"| {task} | {reason} | {number} |" for (task, reason), number in sorted(reasons.items()))]
    return "\n".join(lines) + "\n"


def main() -> int:
    rows, reasons = build(WORK)
    train, dev = ([row for row in rows if row["split"] == split] for split in ("train", "dev"))
    shared = {row["cv_id"] for row in train if row["cv_id"]} & {row["cv_id"] for row in dev}
    if shared or {row["job_id"] for row in train} & {row["job_id"] for row in dev}:
        raise SystemExit("Dừng: train và dev có chung CV hoặc tin tuyển dụng")
    if any(row["teacher"] == "stub" for row in rows):
        print("CẢNH BÁO: có câu trả lời giả (--stub). Chỉ để thử quy trình.", file=sys.stderr)

    for name, part in (("silver_train.jsonl", train), ("silver_dev.jsonl", dev)):
        (WORK.parent / name).write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in part), encoding="utf-8", newline="\n")
    text = statistics(rows, reasons)
    (WORK.parent / "SILVER_STATS.md").write_text(text, encoding="utf-8", newline="\n")
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
