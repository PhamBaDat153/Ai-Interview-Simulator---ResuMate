from dataclasses import replace

import numpy as np
import pytest

from retrieval.coverage import CoverageConfig, CvVectors, Phrase, best_similarities, explain_coverage
from retrieval.coverage import coverage_score as score_of
from retrieval.encoder import HashEncoder
from retrieval.job_store import Requirement
from textutil import accented

CONFIG = CoverageConfig(midpoint=0.6, scale=0.08)
ENCODER = HashEncoder()


def skills(*texts):
    return [Phrase(item.tokens, accented(text)) for text, item in zip(texts, ENCODER.encode(list(texts), tokens=True))]


def parts(cv, *requirements):
    items = tuple(Requirement(kind, text) for kind, text in requirements)
    return items, skills(*(part for item in items for part in item.parts)), CvVectors.encode([cv], ENCODER)[0]


def coverage_score(requirements, vectors, cv, config):
    return score_of(requirements, best_similarities([vectors], cv, config)[0], config)


def test_covered_requirement_points_to_its_sentence():
    cv = "Kỹ năng\n- Lập trình Java\n- Vẽ tranh"
    result = explain_coverage(*parts(cv, ("MUST", "Java"), ("MUST", "Kubernetes")), CONFIG)
    java, kubernetes = result.items
    assert java.coverage > 0.9 and cv[java.cv_start:java.cv_end] == "Lập trình Java"
    assert kubernetes.coverage < 0.3


def test_contributions_add_up_to_the_score():
    data = parts("Java, Docker", ("MUST", "Java"), ("NICE", "Docker"), ("MUST", "SQL Server"))
    result = explain_coverage(*data, CONFIG)
    assert sum(item.contribution for item in result.items) == pytest.approx(result.score)
    assert coverage_score(*data, CONFIG) == pytest.approx(result.score)


@pytest.mark.parametrize("cv, share", [
    ("Java\nLập trình viên với 4 năm kinh nghiệm", 1.0), ("Java\nLập trình viên với 1 năm kinh nghiệm", 0.75),
    ("Java\nSinh viên mới tốt nghiệp", 0.5), ("Java", 1.0)])
def test_a_requirement_with_years_is_half_about_the_skill_and_half_about_the_years(cv, share):
    requirements, vectors, encoded = parts(cv, ("MUST", "Từ 2 năm kinh nghiệm Java"), ("MUST", "Java"))
    long, plain = explain_coverage(requirements, vectors, encoded, CONFIG).items
    assert long.coverage == pytest.approx(plain.coverage * share) and long.experience == share
    fast = score_of(requirements, best_similarities([vectors], encoded, CONFIG)[0], CONFIG, encoded.years)
    assert fast == pytest.approx((long.coverage + plain.coverage) / 2), "the fast way gives the same score"


def test_missing_nice_to_have_costs_less():
    lacks_nice = coverage_score(*parts("Java", ("MUST", "Java"), ("NICE", "Kafka")), CONFIG)
    lacks_must = coverage_score(*parts("Java", ("NICE", "Java"), ("MUST", "Kafka")), CONFIG)
    assert lacks_nice > lacks_must


def test_a_long_requirement_does_not_outweigh_a_short_one():
    items = explain_coverage(*parts("x", ("MUST", "Java"), ("MUST", "Thiết kế hệ thống phân tán chịu tải lớn")), CONFIG).items
    full = explain_coverage(*parts("Java\nThiết kế hệ thống phân tán chịu tải lớn", *[(i.requirement.kind, i.requirement.text) for i in items]), CONFIG)
    assert full.items[0].contribution == pytest.approx(full.items[1].contribution, abs=0.01)


def test_words_of_one_requirement_must_come_from_one_sentence():
    apart = coverage_score(*parts("Quản lý kho\nHọc máy tính", ("MUST", "quản lý máy tính")), CONFIG)
    together = coverage_score(*parts("Quản lý máy tính trong phòng lab", ("MUST", "quản lý máy tính")), CONFIG)
    assert together > apart


@pytest.mark.parametrize("cv", ["", "   \n ", "...", "và của"])
def test_cv_without_words(cv):
    result = explain_coverage(*parts(cv, ("MUST", "Java")), CONFIG)
    assert result.score < 0.01 and result.items[0].cv_start is None


def test_posting_without_requirements():
    assert explain_coverage(*parts("Java"), CONFIG).score == 0


def test_offsets_are_code_points():
    cv = "🚀 Kỹ sư 🎯\nDùng Docker mỗi ngày"
    item = explain_coverage(*parts(cv, ("MUST", "Docker")), CONFIG).items[0]
    assert cv[item.cv_start:item.cv_end] == "Dùng Docker mỗi ngày"


def test_plus_adds_a_sentence_and_leaves_the_original_alone():
    _, vectors, cv = parts("Java", ("MUST", "Kafka"))
    before = len(cv.tokens)
    extended = cv.plus(vectors)
    assert len(cv.tokens) == before and len(extended.tokens) > before
    assert np.array_equal(extended.starts, [0, before])


def test_many_postings_at_once_give_the_same_similarities():
    java, kafka, empty = skills("Java", "Apache Kafka", "...")
    cv = CvVectors.encode(["Java\nKafka"], ENCODER)[0]
    postings = [(java, kafka), (), (kafka, empty, java)]
    together = best_similarities(postings, cv, CONFIG)
    assert [len(row) for row in together] == [2, 0, 3] and together[2][1] == 0
    for vectors, row in zip(postings, together):
        assert row == pytest.approx([best_similarities([(part,)], cv, CONFIG)[0][0] for part in vectors])


def test_a_phrase_in_the_other_language_is_not_expected_to_look_just_as_alike():
    lenient = replace(CONFIG, other_language=0.1)
    english, vietnamese = skills("Docker", "Triển khai Docker")
    for cv, gains in (("Vận hành Docker mỗi ngày", (True, False)), ("Runs Docker every day", (False, True))):
        encoded = CvVectors.encode([cv], ENCODER)[0]
        plain, better = (best_similarities([(english, vietnamese)], encoded, config)[0] for config in (CONFIG, lenient))
        assert better - plain == pytest.approx([0.1 * gain for gain in gains], abs=1e-6)
    # Something without any words shows nothing in either language.
    assert best_similarities([skills("...")], CvVectors.encode(["Kế toán"], ENCODER)[0], lenient)[0][0] == 0


# ===================== Lists of skills =====================

def test_a_skill_inside_a_list_is_found_and_quoted_alone():
    cv = "KỸ NĂNG\nBackend: Java, Spring Boot, PostgreSQL và Git\nTrình bày rõ ràng, lắng nghe và trao đổi với nhiều bộ phận"
    item = explain_coverage(*parts(cv, ("MUST", "Git")), CONFIG).items[0]
    assert item.coverage > 0.9 and cv[item.cv_start:item.cv_end] == "Git"


def test_several_skills_in_one_requirement_may_stand_in_different_places():
    result = explain_coverage(*parts("Java\nDocker", ("MUST", "Thành thạo Java, Kubernetes và Docker"), ("MUST", "Java hoặc Kotlin"), ("MUST", "Rust, Kotlin")), CONFIG)
    several, either, neither = result.items
    assert several.coverage == pytest.approx(2 / 3, abs=0.05) and several.missing == ("Kubernetes",)
    assert either.coverage > 0.9 and either.missing == ()
    assert neither.coverage < 0.1 and neither.missing == ("Rust", "Kotlin")
    assert sum(item.contribution for item in result.items) == pytest.approx(result.score)


@pytest.mark.parametrize("text, wanted", [
    ("Thành thạo Java và Spring Boot", ("Java", "Spring Boot")), ("Phân tích và thiết kế hệ thống", ("Phân tích và thiết kế hệ thống",)),
    ("Kế toán, kiểm toán hoặc các ngành liên quan", ("Kế toán", "kiểm toán")), ("Java hoặc ngôn ngữ tương đương", ("Java",)),
    ("Hands-on experience with React, Vue or similar frameworks", ("React", "Vue")), ("HTML/CSS", ("HTML/CSS",)), ("Java, Kotlin, v.v.", ("Java", "Kotlin")),
    ("Làm việc độc lập, chịu được áp lực công việc rất cao", ("độc lập, chịu được áp lực công việc rất cao",))])
def test_parts_of_a_requirement(text, wanted):
    assert Requirement("MUST", text).parts == wanted
