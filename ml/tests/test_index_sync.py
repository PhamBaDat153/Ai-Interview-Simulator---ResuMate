"""Index changes, filters and persistence (retrieval/index.py)."""

from datetime import datetime, timedelta, timezone

import pytest

from retrieval.encoder import HashEncoder
from retrieval.index import Filters, JobIndex
from retrieval.job_store import Job, checksum


def job(key, title="Lập trình viên Java", updated="2026-12-01T00:00:00Z", **more):
    return Job.from_dict({"job_id": key, "title": title, "requirements": [{"kind": "MUST", "text": "Java"}], "updated_at": updated,
                          "location": "Hà Nội", "level": "JUNIOR", **more})


class CountingEncoder(HashEncoder):
    def __init__(self):
        self.texts = 0

    def encode(self, texts, *, tokens=False):
        self.texts += len(texts)
        return super().encode(texts, tokens=tokens)


def found(index, query="java", **filters):
    return [hit.entry.job.job_id for hit in index.search(index.encoder.encode([query])[0], Filters(**filters))]


def test_upsert_delete_and_stale_updates():
    index = JobIndex(HashEncoder())
    assert index.upsert(job("job-1", updated="2026-12-02T00:00:00Z"))
    assert not index.upsert(job("job-1", "Tên cũ", updated="2026-12-01T00:00:00Z")), "an older version must not win"
    assert index.get("job-1").job.title == "Lập trình viên Java"
    assert index.delete("job-1") and not index.delete("job-1")
    assert found(index) == []


def test_rebuild_replaces_everything_and_reuses_vectors():
    index = JobIndex(CountingEncoder())
    index.rebuild([job("job-1"), job("job-2", "Kế toán")])
    encoded = index.encoder.texts
    index.rebuild([job("job-2", "Kế toán", updated="2026-12-05T00:00:00Z"), job("job-3")])
    assert set(index.snapshot.entries) == {"job-2", "job-3"}
    assert index.encoder.texts == encoded, "unchanged postings must not be encoded again"


@pytest.mark.parametrize("filters, expected", [
    ({"location": "ha noi"}, {"hn"}),
    ({"location": "Đà Nẵng"}, {"dn"}),
    ({"level": "senior"}, {"dn"}),
    ({"salary_min": 30_000_000}, {"dn"}),
    ({"salary_min": 10_000_000}, {"hn", "dn"}),
    ({"only_active": False}, {"hn", "dn", "old", "closed"}),
    ({"allowed_ids": frozenset({"dn"})}, {"dn"}),
    ({}, {"hn", "dn"}),
])
def test_filters(filters, expected):
    index = JobIndex(HashEncoder())
    past = (datetime.now(timezone.utc) - timedelta(days=1)).isoformat()
    index.rebuild([
        job("hn", salary_min=10_000_000, salary_max=20_000_000),
        job("dn", location="Đà Nẵng", level="SENIOR", salary_min=40_000_000),
        job("old", location="Huế", expires_at=past),
        job("closed", location="Huế", is_active=False)])
    assert set(found(index, **filters)) == expected


def test_saved_index_survives_a_restart(tmp_path):
    index = JobIndex(HashEncoder(), tmp_path)
    index.rebuild([job("job-1"), job("job-2", "Kế toán", requirements=[]), job("job-3", "Tiếng Việt có dấu")])
    copy = JobIndex(CountingEncoder(), tmp_path)
    assert copy.load()
    assert copy.stats() == index.stats()
    assert found(copy) == found(index)
    assert copy.encoder.texts == 1, "only the query itself is encoded"
    first, second = index.get("job-1").requirements, copy.get("job-1").requirements
    assert len(first) == len(second) == 1 and first[0].tokens == pytest.approx(second[0].tokens, abs=1e-3)
    assert first[0].accented == second[0].accented


def test_equal_requirements_share_their_vectors(tmp_path):
    index = JobIndex(CountingEncoder(), tmp_path)
    index.rebuild([job("job-1"), job("job-2", "Kế toán"), job("job-3", "Kho", requirements=["Kinh nghiệm Java", "Excel"])])
    copy = JobIndex(CountingEncoder(), tmp_path)
    assert copy.load()
    for current in (index, copy):
        assert current.get("job-1").requirements[0] is current.get("job-2").requirements[0] is current.get("job-3").requirements[0]
    copy.upsert(job("job-4", "Thủ kho"))
    assert copy.encoder.texts == 1, "only the text of the posting is new, not its requirement"


def test_index_of_another_encoder_is_ignored(tmp_path):
    JobIndex(HashEncoder(), tmp_path).rebuild([job("job-1")])

    class Other(HashEncoder):
        signature = "other"

    assert not JobIndex(Other(), tmp_path).load()


def test_damaged_index_is_ignored(tmp_path):
    JobIndex(HashEncoder(), tmp_path).rebuild([job("job-1")])
    next(tmp_path.glob("*/vectors.npz")).write_bytes(b"not a zip")
    assert not JobIndex(HashEncoder(), tmp_path).load()


def test_stats_describe_the_content():
    index = JobIndex(HashEncoder())
    jobs = [job("job-1", language="vi"), job("job-2", language="en", is_active=False)]
    index.rebuild(jobs)
    stats = index.stats()
    assert (stats["count_total"], stats["count_active"], stats["by_language"]) == (2, 1, {"vi": 1, "en": 1})
    assert stats["checksum"] == checksum(jobs) and isinstance(stats["index_version"], str)
