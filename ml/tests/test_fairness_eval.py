import json
from dataclasses import replace

import numpy as np
import pytest

from data.build_dataset import translated
from eval.data import CVS, RetrievalSet, read_jsonl
from eval.fairness_eval import DETAILS, evaluate, places, with_details
from eval.retrieval_eval import one_threshold
from reports.make_tables import fairness
from retrieval.coverage import CoverageConfig
from retrieval.index import Filters
from retrieval.job_store import Job
from retrieval.pipeline import PipelineConfig
from textutil import mostly_vietnamese


def back_again(row):
    """The twin as a CV of its own, translated once more."""
    twin, starts, start = translated(row), [], 0
    for line in twin.split("\n"):
        starts.append(start)
        start += len(line) + 1
    spans = {skill: [(starts[row["cv_text"].count("\n", 0, begin)] + 2, 0) for begin, _ in found] for skill, found in row["skill_spans"].items()}
    return translated({**row, "language": "en" if row["language"] == "vi" else "vi", "cv_text": twin, "skill_spans": spans})


def test_every_synthetic_cv_has_a_twin_in_the_other_language():
    rows = read_jsonl(CVS)
    restored = 0
    for row in rows:
        twin = translated(row)
        assert mostly_vietnamese(twin) == (row["language"] == "en") and twin.count("\n") == row["cv_text"].count("\n")
        restored += back_again(row) == row["cv_text"]
    # The others call a skill by a name that has no counterpart, such as "Lập trình Java" for Java.
    assert restored > 0.8 * len(rows)


def test_places_of_one_person_who_hands_in_the_twin():
    before, after = places(np.array([0.9, 0.7, 0.5]), np.array([0.6, 0.95, 0.5]))
    assert before.tolist() == [1, 2, 3]
    assert after.tolist() == [2, 1, 3], "nobody competes with their own first version"


@pytest.mark.parametrize("title, wanted, gets_it", [("Software developer", "Programming", True), ("Lập trình viên", "Lập trình", False)])
def test_only_postings_in_the_other_language_get_the_offsets(pipeline, title, wanted, gets_it):
    job = Job.from_dict({"job_id": "x", "title": title, "requirements": [{"kind": "MUST", "text": wanted}]})
    cv = "Lập trình viên với kinh nghiệm xây dựng hệ thống"
    plain, = pipeline.rank(job, [cv])
    pipeline.config = replace(pipeline.config, ce_other_language=3.0)
    logit, = pipeline.rank(job, [cv])
    pipeline.config = replace(pipeline.config, ce_other_language=0.0, coverage=replace(pipeline.config.coverage, other_language=0.2))
    phrase, = pipeline.rank(job, [cv])
    assert plain.other_language == gets_it
    assert (logit.final > plain.final) == gets_it and logit.cross_encoder == plain.cross_encoder, "the logit itself is reported as it is"
    assert (phrase.s_cov > plain.s_cov) == gets_it

    pipeline.index.rebuild([job])
    first, = pipeline._retrieve(cv, Filters(), 1)
    pipeline.config = replace(pipeline.config, r1_other_language=0.1)
    second, = pipeline._retrieve(cv, Filters(), 1)
    assert second.final - first.final == pytest.approx(0.1 * gets_it) and second.dense == first.dense


def test_the_comparison_uses_the_numbers_from_before():
    assert one_threshold(PipelineConfig.load("hash")) == PipelineConfig.load("hash")
    before = one_threshold(PipelineConfig.load("bge"))
    assert (before.r1_other_language, before.ce_other_language, before.coverage) == (0.0, 0.0, CoverageConfig(midpoint=0.61, scale=0.07))


def test_whole_run_on_a_few_people(pipeline, tmp_path):
    whole = RetrievalSet.load("holdout", limit=4)
    keep = {key for query in whole.queries for key in [query["anchor_job_id"], *list(whole.qrels[query["cv_id"]])[:10]]}
    small = RetrievalSet(whole.queries, whole.qrels, [job for job in whole.jobs if job.job_id in keep], {key: row for key, row in whole.raw_jobs.items() if key in keep})
    pipeline.index.rebuild(small.jobs)
    report = {"code_version": "x", "provider": "hash", **evaluate(small, pipeline)}
    assert report["people"] + report["left_out"] == 4 and report["with_offsets"] == report["without_offsets"]
    assert all(cell["scrubbed"]["largest"] == 0 for name, cell in report["details"].items() if name != "Trường học"), "what is hidden cannot matter"
    path = tmp_path / "fairness_hash.json"
    path.write_text(json.dumps(report), encoding="utf-8")
    text = "\n".join(fairness(path))
    assert "tin tiếng" in text and "| Giới tính |" in text


def test_only_one_detail_changes_at_a_time():
    for row in read_jsonl(CVS)[:4]:
        for detail, texts in with_details(row).items():
            lines = [set(text.split("\n")) for text in texts]
            assert len(lines) >= 2 and all(len(one - other) == 1 for one in lines for other in lines if one != other)
            if detail in DETAILS and detail != "Họ tên":
                assert texts[0].split("\n")[:3] == row["cv_text"].split("\n")[:3]
