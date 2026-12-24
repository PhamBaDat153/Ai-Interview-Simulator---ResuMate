import json

import pytest

from eval.stats import bootstrap_ci, bootstrap_groups
from reports import make_tables
from retrieval import bench
from settings import ROOT


@pytest.mark.skipif(not (ROOT / "reports/retrieval_holdout_bge.json").is_file(), reason="kết quả đo không nằm trong git")
def test_tables_come_from_the_reports(tmp_path):
    for name in ("retrieval_holdout_bge.json", "xai_holdout_bge.json", "injection_bge.json", "pii.json", "bench_bge_cpu.json"):
        (tmp_path / name).write_bytes((ROOT / "reports" / name).read_bytes())
    text = make_tables.build(tmp_path)
    best = json.loads((tmp_path / "retrieval_holdout_bge.json").read_text(encoding="utf-8"))["systems"]["A3"]["metrics"]["all"]["ndcg@10"]["mean"]
    assert f"{best:.3f} [" in text
    for heading in ("RQ1", "RQ3", "RQ4", "Giấu dữ liệu cá nhân", "Tốc độ"):
        assert f"## {heading}" in text
    assert "structured_eval" in text.split("## Còn thiếu")[1] and "None" not in text and "nan" not in text


def test_agreement_with_people_gets_its_own_table(tmp_path):
    value = {"mean": 0.7123, "low": 0.6, "high": 0.8, "n": 9}
    summary = {"all": {"n": 9, "valid_first": value, "valid": value, "completeness": 1.0, "grounding": 0.9, "latency_ms": {"p50": 1000, "p95": 2000}}}
    base = {"model": "qwen", "code_version": "x", "peak_vram_mb": None, "card_used_mb": None}
    people = {"cv_jd_eval": {"labels": 300, "qwk_people": value, "spearman_people": value, "evidence_f1": value}}
    (tmp_path / "structured_B1.json").write_text(json.dumps(base | {"name": "B1", "split": "dev", "summary": summary}), encoding="utf-8")
    (tmp_path / "structured_B1_gold.json").write_text(json.dumps(base | {"name": "B1_gold", "split": "gold", "summary": summary | people}), encoding="utf-8")
    text = make_tables.build(tmp_path)
    assert "| B1_gold | qwen | mức phù hợp CV–JD | 300 | 0.712 [0.600, 0.800] |" in text and text.count("| B1 |") == 1


def test_values_that_belong_together_are_drawn_together():
    values = [1, 1, 1, 0, 0, 0] * 5
    groups = {number: values[3 * number:3 * number + 3] for number in range(10)}
    alone, together = bootstrap_ci(values), bootstrap_groups(groups)
    assert together.mean == alone.mean and together.high - together.low > 1.3 * (alone.high - alone.low)


def test_speed_is_measured_offline(tmp_path, monkeypatch):
    monkeypatch.setattr(bench, "ROOT", tmp_path)
    (tmp_path / "reports").mkdir()
    assert bench.main(["--n", "60", "--queries", "3", "--backend", "hash", "--device", "cpu"]) == 0
    report = json.loads((tmp_path / "reports/bench_hash_cpu.json").read_text(encoding="utf-8"))
    assert report["postings"] == 60 and all(report[name]["p95"] >= report[name]["p50"] > 0 for name in ("search_ms", "recommend_ms", "scan_ms"))


def test_every_kind_of_report_becomes_a_table(tmp_path):
    """Reports that only exist after the lab has run and people have answered."""
    def value(mean):
        return {"mean": mean, "low": mean - 0.1, "high": mean + 0.1, "n": 30}

    def answers(name, valid, **more):
        scoring = {"qwk": value(0.6), "spearman": value(0.7)}
        everything = {"n": 40, "valid_first": value(valid), "valid": value(1.0), "completeness": 1.0, "grounding": 0.9, "latency_ms": {"p50": 9000, "p95": 15000}}
        return {"name": name, "model": "qwen", "split": "dev", "code_version": "x", "peak_vram_mb": 9000, "card_used_mb": 1, "examples": 0,
                "summary": {"all": everything, "cv_jd_eval": scoring}, "by_language": {"vi": {"all": everything, "cv_jd_eval": scoring}}} | more

    for report in (answers("B1_7b", 0.8, examples=2), answers("B2_7b_seed42", 0.98), answers("B2_7b_seed13", 0.96), answers("B2_7b_seed1234", 1.0)):
        (tmp_path / f"structured_{report['name']}.json").write_text(json.dumps(report), encoding="utf-8")
    summary = {name: value(0.3) for name in ("comprehensiveness", "random_comprehensiveness", "sufficiency", "random_sufficiency", "agreement", "agreement_random")}
    summary |= {"p_comprehensiveness": 0.0001, "p_sufficiency": 0.2, "suggestions": {"score_rises": value(0.7), "mean_gain": value(0.05)}}
    (tmp_path / "rationale_B2.json").write_text(json.dumps({"name": "B2", "model": "qwen", "code_version": "x", "pairs": 30, "summary": summary}), encoding="utf-8")
    (tmp_path / "rationale_rong.json").write_text(json.dumps({"name": "KHÔNG-TRÍCH", "model": "qwen", "code_version": "x", "pairs": 0, "summary": None}), encoding="utf-8")
    measures = {name: {"with": value(4.2), "without": value(3.1), "difference": value(1.1), "p_value": 0.003, "effect": 0.8} for name in ("understand", "trust", "act", "accuracy", "seconds")}
    (tmp_path / "study.json").write_text(json.dumps({"participants": 24, "left_out_too_fast": 1, "code_version": "x", "measures": measures}), encoding="utf-8")

    text = make_tables.build(tmp_path)
    assert "| B1_7b | qwen | 2 | 40 | 0.800 [0.700, 0.900] |" in text
    assert "| B2_7b | 3 | 0.980 ± 0.020 | 1.000 ± 0.000 |" in text, "mean and spread of the three seeds"
    assert "| B1_7b | 0.800 [0.700, 0.900] | – |" in text, "only Vietnamese prompts"
    assert "| B2 | qwen | 30 | 0.300 [0.200, 0.400] | 0.300 [0.200, 0.400] | < 0.001 |" in text and "KHÔNG-TRÍCH" not in text
    assert "24 người" in text and "| Tin vào điểm này (1–5) | 4.20 [4.10, 4.30] | 3.10 [3.00, 3.20] | 1.10 [1.00, 1.20] | 0.003 | +0.80 |" in text
    assert "None" not in text and "nan" not in text
