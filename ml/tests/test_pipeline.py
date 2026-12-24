from dataclasses import replace

from conftest import JAVA_CV
from retrieval.index import Filters
from retrieval.job_store import Job
from retrieval.pipeline import PipelineConfig


def ids(matches):
    return [match.entry.job.job_id for match in matches]


def test_java_cv_gets_the_java_job_first(pipeline):
    matches = pipeline.recommend(JAVA_CV, top_k=3)
    assert ids(matches)[0] == "seed-vi-be-001"
    assert [match.final for match in matches] == sorted((match.final for match in matches), reverse=True)
    assert all(0 <= match.final <= 1 and match.coverage for match in matches)


def test_language_of_the_cv_does_not_hide_other_postings(pipeline):
    languages = {match.entry.job.language for match in pipeline.recommend(JAVA_CV, top_k=6)}
    assert languages == {"vi", "en"}


def test_expired_postings_only_on_request(pipeline):
    inactive = {row.job.job_id for row in pipeline.index.snapshot.rows if not row.job.active()}
    assert inactive and not inactive & set(ids(pipeline.recommend(JAVA_CV, top_k=8)))
    assert inactive <= set(ids(pipeline.recommend(JAVA_CV, Filters(only_active=False), top_k=8)))


def test_search_ignores_accents_and_drops_unrelated_postings(pipeline):
    assert ids(pipeline.search("lập trình viên java", Filters(), 5)) == ids(pipeline.search("lap trinh vien java", Filters(), 5))
    assert pipeline.search("bác sĩ thú y", Filters(), 5) == []


def test_search_respects_accents_once_they_are_typed(pipeline):
    index = pipeline.index
    index.rebuild([Job.from_dict({"job_id": "cloud", "title": "Kỹ sư hạ tầng", "description": "Tối ưu chi phí, làm việc tại công ty"}),
                   Job.from_dict({"job_id": "pilot", "title": "Phi công", "description": "Lái máy bay"})])
    assert ids(pipeline.search("phi công", Filters(), 5)) == ["pilot"]
    assert ids(pipeline.search("phi cong", Filters(), 5))[0] == "pilot"


def test_search_does_not_split_vietnamese_words(pipeline):
    pipeline.index.rebuild([Job.from_dict({"job_id": "security", "title": "Kỹ sư bảo mật", "description": "Bảo hiểm theo luật"}),
                            Job.from_dict({"job_id": "lawyer", "title": "Luật sư", "location": "Hà Nội", "description": "Tư vấn hợp đồng"})])
    assert ids(pipeline.search("luật sư", Filters(), 5)) == ["lawyer"]
    assert ids(pipeline.search("luật sư hà nội", Filters(), 5)) == ["lawyer"]


def test_counterfactuals_name_real_requirements_and_never_lower_the_score(pipeline):
    match = pipeline.recommend(JAVA_CV, top_k=1, counterfactual=True)[0]
    texts = {item.text for item in match.entry.job.requirements}
    assert match.counterfactuals
    for row in match.counterfactuals:
        assert set(row["add"]) <= texts and row["score_after"] > row["score_before"]


def test_nobody_is_told_to_add_a_skill_that_only_lacks_years(pipeline):
    job = Job.from_dict({"job_id": "7", "title": "Backend", "level": "JUNIOR", "requirements": [
        {"kind": "MUST", "text": "Từ 5 năm kinh nghiệm Java"}, {"kind": "MUST", "text": "Từ 5 năm kinh nghiệm Kubernetes"}]})
    match = pipeline.rank(job, ["Sinh viên mới tốt nghiệp\nJava"], counterfactual=True)[0]
    java = match.coverage.items[0]
    assert java.coverage < pipeline.config.coverage.covered <= java.skill
    assert [row["add"] for row in match.counterfactuals] == [["Từ 5 năm kinh nghiệm Kubernetes"]]


def test_ranking_keeps_the_order_of_the_input(pipeline):
    job = Job.from_dict({"job_id": "job-1", "title": "Backend", "requirements": ["Java", "Spring Boot"], "level": None})
    good, bad = pipeline.rank(job, [JAVA_CV, "Nhân viên kế toán, thành thạo MISA"])
    assert good.final > bad.final
    assert pipeline.rank(job, []) == []


def test_ablations_run_and_are_named(pipeline):
    expected = {"A1": {"w_dense": 1.0, "w_sparse": 0.0, "use_r2": False, "use_r3": False}, "A2": {"use_r2": False, "use_r3": False},
                "A3": {"use_r3": False}, "A4": {}}
    full = pipeline.config
    for name, changes in expected.items():
        pipeline.config = replace(full, **changes)
        assert pipeline.version.startswith(name + "-")
        assert pipeline.recommend(JAVA_CV, top_k=3)
        assert len(pipeline.ranking(JAVA_CV)) == 6


def test_config_file_knows_both_backends():
    for backend in ("hash", "bge"):
        config = PipelineConfig.load(backend)
        assert 0 < config.coverage.midpoint < 1 and config.coverage.scale > 0 and 0 <= config.alpha <= 1
        # The website colours requirements with this number (MatchView.COVERED).
        assert config.coverage.covered == 0.6


def test_long_cv_is_cut_to_the_sentences_about_the_job(pipeline):
    filler = "\n".join(f"Tham gia hoạt động ngoại khóa số {number} cùng câu lạc bộ" for number in range(300))
    cv = filler + "\nPhát triển dịch vụ Java với Spring Boot\n" + filler
    from retrieval.coverage import CvVectors

    vectors = CvVectors.encode([cv], pipeline.encoder)[0]
    focused = pipeline._focus(vectors, pipeline.index.get("seed-vi-be-001"))
    assert "Phát triển dịch vụ Java với Spring Boot" in focused and len(focused) < len(cv) / 2
