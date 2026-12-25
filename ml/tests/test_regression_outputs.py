"""The committed synthetic data: rebuilt from the catalogue it must come out the same, and its promises must hold."""

import json
import random
import re

import pytest

from data import build_dataset, check_leakage
from data.build_dataset import CVS, JOBS, QRELS, relevance
from eval.data import read_jsonl
from security import pii_scrub


@pytest.fixture(scope="module")
def cvs():
    return read_jsonl(CVS)


@pytest.fixture(scope="module")
def jobs():
    return {row["job_id"]: row for row in read_jsonl(JOBS)}


def test_files_are_what_the_generator_writes():
    different = [path.name for path, content in build_dataset.build().items() if not path.is_file() or path.read_text(encoding="utf-8") != content]
    assert different == [], "chạy lại data/build_dataset.py rồi commit, hoặc bỏ thay đổi trong tệp dữ liệu"


def test_postings_are_marked_as_samples(jobs):
    assert len(jobs) >= 300 and {row["language"] for row in jobs.values()} == {"vi", "en"}
    for row in jobs.values():
        assert row["source"] == "synthetic_seed" and "(công ty mẫu)" in row["company"], row["job_id"]
        assert any(item["kind"] == "MUST" for item in row["requirements"]) and isinstance(row["is_active"], bool)


def test_cvs_hold_placeholders_instead_of_people(cvs):
    assert len({row["cv_id"] for row in cvs}) == len(cvs) == 600
    for row in cvs:
        assert "[NAME_1]" in row["cv_text"] and "[EMAIL_1]" in row["cv_text"]
    for row in random.Random(1).sample(cvs, 60):
        assert pii_scrub.scrub(row["cv_text"], "CV").counts == {}, row["cv_id"]


def test_known_skills_are_really_in_the_text(cvs, jobs):
    for row in cvs:
        wanted = {item["skill"] for item in jobs[row["anchor_job_id"]]["requirements"]}
        assert set(row["planted_gaps"]) <= wanted and not set(row["planted_gaps"]) & set(row["skills"]), row["cv_id"]
        for places in row["skill_spans"].values():
            assert all(0 <= start < end <= len(row["cv_text"]) and row["cv_text"][start:end].strip() for start, end in places)


def test_relevance_labels_follow_from_the_skills(cvs, jobs):
    known = {row["cv_id"]: row for row in cvs}
    labels = read_jsonl(QRELS)
    assert {row["split"] for row in labels} == {"dev", "holdout"}
    for row in random.Random(2).sample(labels, 400):
        assert relevance(known[row["query_id"]], jobs[row["job_id"]]) == row["rel"]


def test_nothing_leaks_between_splits(capsys):
    assert check_leakage.main([]) == 0
    assert "LEAKAGE: 0" in capsys.readouterr().out


def test_leaks_are_found(cvs, jobs, tmp_path, monkeypatch):
    held = next(row["cv_id"] for row in cvs if row["split"] == "holdout")
    posting = next(key for key, row in jobs.items() if row["split"] == "train")
    row = {"cv_id": held, "job_id": posting}
    for name in ("silver_train.jsonl", "silver_dev.jsonl"):
        (tmp_path / name).write_text(json.dumps(row) + "\n", encoding="utf-8")
    monkeypatch.setattr(check_leakage, "SFT", tmp_path)
    problems = check_leakage.shared_ids(cvs, list(jobs.values()))
    assert any("cả silver_train và silver_dev" in text and held in text for text in problems)
    assert any(re.search("không thuộc train", text) for text in problems)
