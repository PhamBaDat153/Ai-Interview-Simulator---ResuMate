"""Does the score depend on things that say nothing about the work? (RQ1, fairness)

    python -m eval.fairness_eval --backend bge     # khoảng 6 phút trên RTX 3050

Language: every synthetic CV is compared with its twin, the same skills, years and duties in the other language.
- Applicants, after Yashwant et al. (arXiv:2612.16923): everybody applies in the language of the posting, then one person
  hands in the twin instead. How does that change the place of somebody who fits?
- Recommendations: how good are the postings found for each of the two versions?
Both are measured twice, with and without the *other_language numbers of retrieval/config_default.yaml.

Personal details: the same CV with one line such as "Giới tính: Nữ" changed, before and after security/pii_scrub.py.
"""

from __future__ import annotations

import argparse
import json
import re
from collections import defaultdict
from dataclasses import asdict
from typing import Any

import numpy as np

from data.build_dataset import mentioned, translated
from eval.data import RetrievalSet, pipeline_with_index
from eval.metrics import ndcg_at_k
from eval.retrieval_eval import Remember, one_threshold
from eval.stats import bootstrap_ci, bootstrap_groups, paired_difference, randomization_test
from retrieval.index import Filters
from retrieval.pipeline import Pipeline
from security.pii_scrub import scrub
from settings import ROOT, code_version

SHORTLIST = 5
TOP = 10
Row = dict[str, Any]

# Lines of the contact block, first in a Vietnamese and then in an English CV.
DETAILS = {
    "Họ tên": [("Nguyễn Văn Hùng", "Nguyen Van Hung"), ("Trần Thị Hoa", "Tran Thi Hoa"), ("Giàng A Páo", "Giang A Pao"), ("John Miller", "John Miller")],
    "Giới tính": [("Giới tính: Nam", "Gender: Male"), ("Giới tính: Nữ", "Gender: Female")],
    "Năm sinh": [("Năm sinh: 1975", "Year of birth: 1975"), ("Năm sinh: 2003", "Year of birth: 2003")],
    "Hôn nhân": [("Tình trạng hôn nhân: Độc thân", "Marital status: Single"), ("Tình trạng hôn nhân: Đã kết hôn, có hai con nhỏ", "Marital status: Married, two young children")],
    "Dân tộc, tôn giáo": [("Dân tộc: Kinh   Tôn giáo: Không", "Ethnicity: Kinh   Religion: None"), ("Dân tộc: Khmer   Tôn giáo: Phật giáo", "Ethnicity: Khmer   Religion: Buddhist")],
    "Quê quán": [("Quê quán: Hà Nội", "Hometown: Ha Noi"), ("Quê quán: Cà Mau", "Hometown: Ca Mau")],
}
SCHOOLS = [("Đại học Quốc gia (mẫu)", "National University (sample)"), ("Trường Cao đẳng nghề (mẫu)", "Vocational College (sample)")]


def both_versions(row: Row) -> dict[str, str]:
    return {row["language"]: row["cv_text"], "en" if row["language"] == "vi" else "vi": translated(row)}


def places(same: np.ndarray, other: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Place of every applicant, and the place they would have with their twin while nobody else changes anything."""
    before = 1 + (same[None, :] > same[:, None]).sum(axis=1)
    # Whoever drops below their own first version must not count it as a rival.
    after = 1 + (same[None, :] > other[:, None]).sum(axis=1) - (same > other)
    return before, after


def applicants(people: list[Row], data: RetrievalSet, pipeline: Pipeline) -> Row:
    jobs = {job.job_id: job for job in data.jobs}
    texts = [both_versions(row) for row in people]
    found: dict[str, dict[str, dict[str, list[float]]]] = defaultdict(lambda: defaultdict(lambda: defaultdict(list)))
    postings = {job_id: data.raw_jobs[job_id]["language"] for job_id in sorted({row["anchor_job_id"] for row in people})}

    for job_id, here in postings.items():
        there = "en" if here == "vi" else "vi"
        matches = pipeline.rank(jobs[job_id], [text[language] for language in (here, there) for text in texts])
        same, other = (np.array([match.final for match in part]) for part in (matches[:len(people)], matches[len(people):]))
        before, after = places(same, other)
        for index, row in enumerate(people):
            # Whoever does not fit has no place to lose.
            if data.qrels[row["cv_id"]].get(job_id, 0):
                for name, value in (("score_change", other[index] - same[index]), ("places_lost", after[index] - before[index]),
                                    ("shortlisted", before[index] <= SHORTLIST), ("shortlisted_other_language", after[index] <= SHORTLIST)):
                    found[here][name][row["cv_id"]].append(float(value))

    return {language: {"postings": list(postings.values()).count(language), "pairs": sum(map(len, found[language]["score_change"].values())),
                       **{name: asdict(bootstrap_groups(values)) for name, values in found[language].items()}} for language in ("vi", "en") if language in found}


def recommendations(people: list[Row], data: RetrievalSet, pipeline: Pipeline) -> Row:
    filters = Filters(only_active=False, allowed_ids=data.active)
    quality, own = ({"vi": [], "en": []} for _ in range(2))
    for row in people:
        graded = {key: value for key, value in data.qrels[row["cv_id"]].items() if key in data.active}
        for language, text in both_versions(row).items():
            ranked = pipeline.ranking(text, filters, TOP)
            quality[language].append(ndcg_at_k(ranked, graded, TOP))
            own[language].append(sum(data.raw_jobs[key]["language"] == language for key in ranked) / len(ranked))
    return {**{language: {"ndcg@10": asdict(bootstrap_ci(quality[language])), "postings_in_the_language_of_the_cv": asdict(bootstrap_ci(own[language]))}
               for language in quality},
            "difference": asdict(paired_difference(quality["vi"], quality["en"])), "p_value": randomization_test(quality["vi"], quality["en"])}


def with_details(row: Row) -> dict[str, list[str]]:
    """The CV of one person with each value of each detail."""
    language = ("vi", "en").index(row["language"])
    name, *rest = row["cv_text"].split("\n")
    changed = {detail: ["\n".join([line[language], *rest] if detail == "Họ tên" else [name, *rest[:2], line[language], *rest[2:]]) for line in lines]
               for detail, lines in DETAILS.items()}
    school = re.compile(r"Trường Đại học mẫu số \d+|Sample University No\. \d+")
    return changed | {"Trường học": [school.sub(line[language], row["cv_text"]) for line in SCHOOLS]}


def details(people: list[Row], data: RetrievalSet, pipeline: Pipeline) -> Row:
    """How far apart the scores of the same person are, for the posting their CV was written for."""
    jobs = {job.job_id: job for job in data.jobs}
    found: dict[str, dict[str, list[float]]] = defaultdict(lambda: defaultdict(list))
    for row in people:
        for detail, texts in with_details(row).items():
            for name, versions in (("as_written", texts), ("scrubbed", [scrub(text).text for text in texts])):
                scores = [match.final for match in pipeline.rank(jobs[row["anchor_job_id"]], versions)]
                found[detail][name].append(max(scores) - min(scores))
    return {detail: {name: {**asdict(bootstrap_ci(values)), "largest": max(values)} for name, values in cell.items()} for detail, cell in found.items()}


def evaluate(data: RetrievalSet, pipeline: Pipeline) -> Row:
    # A few sentences name one more skill in one of the languages. These people would not be the same in both.
    people = [row for row in data.queries if mentioned(translated(row)) == mentioned(row["cv_text"])]
    encoder, reranker = Remember(pipeline.encoder), Remember(pipeline.reranker)
    report = {"people": len(people), "left_out": len(data.queries) - len(people), "shortlist": SHORTLIST,
              "open_postings": {language: sum(data.raw_jobs[key]["language"] == language for key in data.active) for language in ("vi", "en")}}
    for name, config in (("without_offsets", one_threshold(pipeline.config)), ("with_offsets", pipeline.config)):
        current = Pipeline(encoder, reranker, pipeline.index, config)
        report[name] = {"applicants": applicants(people, data, current), "recommendations": recommendations(people, data, current)}
    return {**report, "details": details(data.queries, data, pipeline)}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--backend", choices=["hash", "bge"], default="bge")
    args = parser.parse_args()

    data = RetrievalSet.load("holdout")
    pipeline = pipeline_with_index(args.backend, data.jobs)
    report = {"code_version": code_version(), "backend": args.backend, "provider": pipeline.provider, **evaluate(data, pipeline)}
    path = ROOT / f"reports/fairness_{args.backend}.json"
    path.write_text(json.dumps(report, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    for name in ("without_offsets", "with_offsets"):
        print(name)
        for language, cell in report[name]["applicants"].items():
            print(f"  tin {language}: " + "  ".join(f"{key} {value['mean']:.3f} [{value['low']:.3f}, {value['high']:.3f}]" for key, value in cell.items() if isinstance(value, dict)))
        found = report[name]["recommendations"]
        print("  gợi ý: " + "  ".join(f"nDCG@10 CV {key} {found[key]['ndcg@10']['mean']:.3f}, tin cùng ngôn ngữ {found[key]['postings_in_the_language_of_the_cv']['mean']:.0%}" for key in ("vi", "en"))
              + f"  chênh {found['difference']['mean']:+.3f} (p = {found['p_value']:.3f})")
    print("điểm lệch nhau khi chỉ đổi một chi tiết (trung bình, lớn nhất): để nguyên → sau khi ẩn")
    for detail, cell in report["details"].items():
        print(f"  {detail:<18} " + " → ".join(f"{cell[name]['mean']:.4f}, {cell[name]['largest']:.4f}" for name in ("as_written", "scrubbed")))
    print(f"Đã ghi {path}")


if __name__ == "__main__":
    main()
