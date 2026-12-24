"""Quality of the job search box on queries people type: titles, skills, no accents, and jobs we do not have.

    python -m eval.search_eval --backend bge
"""

from __future__ import annotations

import argparse
import json
import re
from collections import defaultdict

import numpy as np

from data.catalog import occupations, skills
from eval.data import RetrievalSet, pipeline_with_index
from retrieval.index import Filters
from textutil import fold

# Fields that the synthetic data does not contain: the right answer is an empty list.
ABSENT = ["bác sĩ thú y", "đầu bếp", "phi công", "giáo viên mầm non", "luật sư", "tài xế xe tải", "nurse", "pastry chef", "thợ hàn",
          "hướng dẫn viên du lịch", "bac si nha khoa", "electrician"]


def queries() -> list[tuple[str, str, object]]:
    """(group, query, test for a relevant posting)."""
    result = []
    for key, item in occupations().items():
        for title in (item["vi"][0], item["en"][0]):
            result.append(("chức danh", title.lower(), ("occupation", key)))
        result.append(("chức danh không dấu", fold(item["vi"][0]), ("occupation", key)))
        for skill in item["skills"][:2]:
            result.append(("kỹ năng", skills()[skill].vi, ("skill", skill)))
            result.append(("kỹ năng không dấu", fold(skills()[skill].vi), ("skill", skill)))
    return result + [("không có tin", text, None) for text in ABSENT]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--backend", choices=["hash", "bge"], default="bge")
    parser.add_argument("--show", type=int, default=0, help="in vài kết quả đầu của những truy vấn kém nhất")
    args = parser.parse_args()

    data = RetrievalSet.load("dev", limit=1)
    pipeline = pipeline_with_index(args.backend, data.jobs)
    filters = Filters(only_active=False, allowed_ids=data.active)
    scores, sizes, worst = defaultdict(list), defaultdict(list), []

    for group, text, wanted in queries():
        found = pipeline.search(text, filters, 20)
        sizes[group].append(len(found))
        if wanted is None:
            value = float(not found)
        else:
            kind, key = wanted
            raw = [data.raw_jobs[match.entry.job.job_id] for match in found[:10]]
            value = sum(row["occupation"] == key if kind == "occupation" else key in {item["skill"] for item in row["requirements"]} for row in raw) / 10
        scores[group].append(value)
        worst.append((value, group, text, [match.entry.job.title for match in found[:4]]))

    print(f"{pipeline.version}\n{'nhóm truy vấn':<22} {'P@10':>6}  số tin trả về (trung bình)")
    for group, values in scores.items():
        label = "tỉ lệ trả về rỗng" if group == "không có tin" else ""
        print(f"{group:<22} {np.mean(values):6.3f}  {np.mean(sizes[group]):.1f} {label}")
    for row in sorted(worst, key=lambda row: row[0])[:args.show]:
        print("  ", json.dumps(row, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
