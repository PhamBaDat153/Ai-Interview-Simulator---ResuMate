"""Prepare the work for human annotators: what to label and who does what, nothing about which system found it.

    python data/gold/make_tasks.py qrels --people "Người 1" "Người 2" "Người 3"
    python data/sft/make_requests.py gold                                      # cần cho hai loại dưới
    python data/gold/make_tasks.py fit --people "Người 1" "Người 2"
    python data/gold/make_tasks.py interview --people "Người 1" "Người 2"      # khi đã có buổi phỏng vấn mô phỏng

Writes data/gold/tasks/<kind>.json, to be opened with label.html. The labels come back through merge_labels.py.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import random
import sys
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))

from data.sft.make_requests import WORK, posting_text  # noqa: E402
from eval.data import JOBS, SILVER_QRELS, RetrievalSet, pipeline_with_index, read_jsonl  # noqa: E402

SEED = 20261224
TASKS = HERE / "tasks"
POOLED = ("A0", "A1", "A2", "A3", "A4")

Row = dict[str, Any]


def pool(depth: int, backend: str) -> tuple[list[Row], dict[str, Row]]:
    """The first results of every system, mixed, so that no system is favoured and nobody can tell who found what."""
    from eval.retrieval_eval import ranker

    data = RetrievalSet.load("holdout", SILVER_QRELS)
    pipeline, chance = pipeline_with_index(backend, data.jobs), random.Random(SEED)
    rankers = [ranker(system, pipeline, data) for system in POOLED]
    items: list[Row] = []
    for query in data.queries:
        found = sorted({job for rank in rankers for job in rank(query["cv_text"])[:depth]})
        chance.shuffle(found)
        items.append({"id": query["cv_id"], "language": query["language"], "cv_text": query["cv_text"], "jobs": found})
    used = {job for item in items for job in item["jobs"]}
    return items, {key: {"title": row["title"], "level": row["level"], "text": posting_text(row)} for key, row in data.raw_jobs.items() if key in used}


def fit(requests: list[Row]) -> list[Row]:
    """CV and posting side by side. Every requirement is a line of the posting that can be pointed at."""
    jobs = {job["job_id"]: job for job in read_jsonl(JOBS)}
    items = []
    for row in requests:
        text, requirements, start = row["jd_text"], [], 0
        for item in sorted(jobs[row["job_id"]]["requirements"], key=lambda item: item["kind"] != "MUST"):
            start = text.index(f"- {item['text']}\n", start) + 2
            requirements.append({"kind": item["kind"], "text": item["text"], "start": start, "end": start + len(item["text"])})
        items.append({"id": row["id"], "language": row["language"], "cv_id": row["cv_id"], "job_id": row["job_id"], "cv_text": row["cv_text"],
                      "jd_text": text, "level": jobs[row["job_id"]]["level"], "requirements": requirements})
    return items


def interview(requests: list[Row]) -> list[Row]:
    """One item per main question, with everything the candidate said about it."""
    items = []
    for row in requests:
        for question in row["plan"]["questions"]:
            turns = [turn for turn in row["transcript"] if turn["questionId"] == question["id"]]
            answer = "\n".join(turn["text"] for turn in turns if turn["role"] == "CANDIDATE")
            if answer:
                items.append({"id": f"{row['id']}/{question['id']}", "language": row["language"], "position": row["config"]["targetPosition"], "level": row["config"]["level"],
                              "competency": question["category"], "question": question["question"], "expected": question["expectedPoints"],
                              "turns": [{"role": turn["role"], "text": turn["text"]} for turn in turns], "answer": answer})
    return items


def assign(items: list[Row], people: list[str], shared: float) -> dict[str, list[str]]:
    """Everybody gets the same amount of work; the first part of the items goes to two people to measure agreement."""
    work: dict[str, list[str]] = {name: [] for name in people}
    load = dict.fromkeys(people, 0)
    for number, item in enumerate(items):
        wanted = 2 if number < shared * len(items) and len(people) > 1 else 1
        for name in sorted(people, key=load.__getitem__)[:wanted]:
            work[name].append(item["id"])
            load[name] += effort(item)
    return work


def effort(item: Row) -> int:
    return len(item.get("jobs", [1]))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("kind", choices=["qrels", "fit", "interview"])
    parser.add_argument("--people", nargs="+", required=True, metavar="TÊN")
    parser.add_argument("--depth", type=int, default=10, help="qrels: số kết quả đầu của mỗi hệ thống được đưa vào")
    parser.add_argument("--count", type=int, help="chỉ lấy chừng này mục, ví dụ 10 cho đợt gán thử")
    parser.add_argument("--shared", type=float, default=0.3, help="tỉ lệ mục do hai người cùng gán")
    parser.add_argument("--backend", choices=["hash", "bge"], default="bge")
    args = parser.parse_args()

    jobs: dict[str, Row] = {}
    if args.kind == "qrels":
        items, jobs = pool(args.depth, args.backend)
    else:
        task = {"fit": "cv_jd_eval", "interview": "interview_report"}[args.kind]
        source = WORK / "requests_gold.jsonl"
        requests = [row for row in read_jsonl(source) if row["task"] == task] if source.is_file() else []
        if not requests:
            print("Chưa có dữ liệu. Chạy data/sft/make_requests.py gold" + (" sau khi đã có buổi phỏng vấn mô phỏng." if args.kind == "interview" else "."), file=sys.stderr)
            return 2
        items = fit(requests) if args.kind == "fit" else interview(requests)

    random.Random(SEED).shuffle(items)
    items = items[:args.count]
    body = {"kind": args.kind, "items": items, "jobs": jobs, "assignment": assign(items, args.people, args.shared)}
    body["version"] = hashlib.sha256(json.dumps(body, sort_keys=True).encode()).hexdigest()[:8]
    TASKS.mkdir(exist_ok=True)
    path = TASKS / f"{args.kind}.json"
    path.write_text(json.dumps(body, ensure_ascii=False), encoding="utf-8")

    size = {item["id"]: effort(item) for item in items}
    print(f"{len(items)} mục, {sum(size.values())} nhãn -> {path}")
    for name, own in body["assignment"].items():
        print(f"  {name}: {sum(size[key] for key in own)} nhãn")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
