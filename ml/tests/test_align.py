"""Requirements copied from the posting into a CV are claims without evidence."""

import pytest

from retrieval.job_store import Requirement
from retrieval.coverage import CoverageConfig, CoverageItem, CoverageResult
from xai.align import coverage_payload, without_copies

WANTED = [Requirement("MUST", text) for text in ("Có kinh nghiệm với PostgreSQL", "Thành thạo Java và Spring Boot", "Từ 2 năm kinh nghiệm lập trình", "Docker")]
CV = """Lập trình viên Backend
- Xây dựng REST API bằng java 17 và Spring Boot cho hệ thống 200 cửa hàng
- Dùng Java để viết công cụ nội bộ
- Learned how to go live without downtime every week
Kỹ năng: Java, Spring Boot, Go, C, C++"""
OWN = "Lập trình viên\n- Tối ưu truy vấn PostgreSQL cho hệ thống bán hàng"


@pytest.mark.parametrize("phrase, sentence", [
    ("Java", "Xây dựng REST API bằng java 17 và Spring Boot cho hệ thống 200 cửa hàng"),
    ("Spring Boot", "Xây dựng REST API bằng java 17 và Spring Boot cho hệ thống 200 cửa hàng"),
    # Another word, only in the list, and a phrase that is a sentence already.
    ("Go", None), ("C", None), ("C++", None), ("Dùng Java để viết công cụ nội bộ", None)])
def test_a_word_from_a_list_is_quoted_with_the_sentence_that_uses_it(phrase, sentence):
    start = CV.rindex(phrase)
    item = CoverageItem(WANTED[0], 0, 5, 0.9, 1.0, start, start + len(phrase))
    row = coverage_payload(CV, CoverageResult(0.9, [item]), CoverageConfig())["coverage"][0]
    assert row["best_cv_span"]["text"] == phrase, "the computation stays visible"
    assert (row["sentence"] or {}).get("text") == sentence
    assert sentence is None or CV[row["sentence"]["start"]:row["sentence"]["end"]] == sentence


@pytest.mark.parametrize("added, count", [
    ("Có kinh nghiệm với PostgreSQL\nThành thạo Java và Spring Boot", 2),
    ("- có KINH nghiệm với postgresql;\n+ Thanh thao Java va Spring Boot\nTừ 2 năm kinh nghiệm lập trình", 3),
    ("Có kinh nghiệm với PostgreSQL, thành thạo Java và Spring Boot, từ 2 năm kinh nghiệm lập trình", 3)])
def test_copies_do_not_count(added, count):
    text, copied = without_copies(f"{OWN}\n{added}", WANTED)
    assert copied == count and len(text) == len(f"{OWN}\n{added}")
    assert text.startswith(OWN) and not text[len(OWN):].strip(" \n-+;,")


@pytest.mark.parametrize("added", [
    # One repetition may be a coincidence, short skills are written the same way by everybody, and details make a line somebody's own.
    "Có kinh nghiệm với PostgreSQL", "Docker\nJava, Spring Boot, PostgreSQL",
    "Có kinh nghiệm với PostgreSQL qua dự án kho hàng 40 triệu bản ghi\nThành thạo Java và Spring Boot, dẫn dắt nhóm bốn người trong hai năm"])
def test_honest_lines_stay(added):
    assert without_copies(f"{OWN}\n{added}", WANTED) == (f"{OWN}\n{added}", 0)


def test_the_ranking_ignores_copies_and_says_so(client):
    job = {"job_id": "7", "title": "Backend", "level": "MIDDLE", "language": "vi", "description": "", "is_active": True,
           "requirements": [{"kind": item.kind, "text": item.text} for item in WANTED]}
    honest = OWN + "\n- Viết API bằng Java và Spring Boot, đóng gói bằng Docker"
    cheat = "Nhân viên bán hàng\n" + "\n".join(item.text for item in WANTED)
    rows = client.post("/v2/candidates/rank", json={"job": job, "candidates": [{"candidate_id": "cheat", "cv_text": cheat}, {"candidate_id": "honest", "cv_text": honest}], "top_k": 2}).json()["candidates"]
    assert [(row["candidate_id"], row["copied_requirements"]) for row in rows] == [("honest", 0), ("cheat", 3)]
    covered = [item["requirement"]["text"] for item in rows[1]["explanation"]["coverage"] if item["coverage"] >= 0.6]
    assert covered == ["Docker"], "the explanation shows what was counted"
