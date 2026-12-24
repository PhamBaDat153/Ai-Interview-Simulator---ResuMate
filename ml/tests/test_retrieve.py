"""Postings and their requirements (retrieval/job_store.py)."""

import pytest

from retrieval.job_store import Job, Requirement, checksum, extract_requirements, parse_requirements


@pytest.mark.parametrize("text, core", [
    ("Có kinh nghiệm với Kafka", "Kafka"),
    ("Tối thiểu 5 năm kinh nghiệm Java", "Java"),
    ("3+ years of professional experience in backend development", "backend development"),
    ("Ưu tiên ứng viên biết Docker", "Docker"),
    ("Experience with Docker is a plus", "Docker"),
    ("co kinh nghiem voi java", "java"),
    # Words that only look like filler once accents are gone.
    ("Tốt nghiệp đại học chuyên ngành CNTT", "Tốt nghiệp đại học chuyên ngành CNTT"),
    ("Tổ chức sự kiện", "Tổ chức sự kiện"),
    ("Vẽ wireframe", "Vẽ wireframe"),
    # Nothing would be left.
    ("Kỹ năng", "Kỹ năng"),
    ("C", "C"),
])
def test_core_is_the_skill_without_the_wording_around_it(text, core):
    assert Requirement("MUST", text).core == core


def test_requirements_from_sections_of_a_description():
    found = extract_requirements("""Mô tả công việc
- Phát triển API
Yêu cầu:
- Java, Spring Boot, SQL
- Tối thiểu 2 năm kinh nghiệm
Ưu tiên:
- Biết Docker
Quyền lợi:
- Thưởng tháng 13""")
    assert [(item.kind, item.text) for item in found] == [
        ("MUST", "Java"), ("MUST", "Spring Boot"), ("MUST", "SQL"), ("MUST", "Tối thiểu 2 năm kinh nghiệm"), ("NICE", "Biết Docker")]


def test_requirements_accept_objects_and_strings():
    assert parse_requirements([{"kind": "NICE", "text": "Kafka"}, "Java", {"kind": "MUST", "text": " java "}]) == [
        Requirement("NICE", "Kafka"), Requirement("MUST", "Java")]
    assert parse_requirements("Java, SQL, Git") == [Requirement("MUST", name) for name in ("Java", "SQL", "Git")]
    assert parse_requirements([]) == []


def test_posting_without_optional_fields():
    job = Job.from_dict({"job_id": "job-1", "title": "Dev", "requirements": [], "level": None, "expires_at": None})
    assert job.active() and job.requirements == () and job.level == ""


def test_checksum_matches_the_website():
    # JobIndexServiceTest computes the same value from the same two documents.
    jobs = [Job.from_dict({"job_id": key, "updated_at": when}) for key, when in (("job-2", "2026-12-02T00:00:00Z"), ("job-1", "2026-12-01T00:00:00Z"))]
    import hashlib

    assert checksum(jobs) == hashlib.sha256(b"job-1|2026-12-01T00:00:00Z\njob-2|2026-12-02T00:00:00Z").hexdigest()[:16]
