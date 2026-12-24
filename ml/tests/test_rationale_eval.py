"""Quotes of a language model: one that scores what it quotes must pass the test, one that makes its reasons up must fail."""

import json

import numpy as np
import pytest

from eval.rationale_eval import NoAnswer, chosen, examine, run, with_cv
from eval.structured_eval import Answers
from llm.prompts import sources
from retrieval.job_store import Job

BAR = "=" * 20
CV = "\n".join(["Nguyễn Văn A", "- Xây dựng REST API bằng Java", "- Thích bơi lội và đọc sách", "- Tổ chức sự kiện cho câu lạc bộ", "- Hay nấu ăn cuối tuần", "- Chơi cờ vua"])
JOB = Job.from_dict({"job_id": "j", "title": "Backend", "requirements": [{"kind": "MUST", "text": "Java"}, {"kind": "MUST", "text": "Docker"}]})


def question(number=0, cv=CV):
    prompt = {"id": f"e{number}", "task": "cv_jd_eval", "messages": [{"role": "user", "text": f"{BAR} CV {BAR}\n{cv}\n\n{BAR} JOB DESCRIPTION {BAR}\nCần Java\n{BAR} END INPUT {BAR}"}]}
    return {"id": f"e{number}", "language": "vi", "grade": 2, "job_id": "j", "cv_text": cv, "jd_text": "Cần Java"}, prompt


class Model:
    """Looks for one word when it scores and quotes the line with another."""

    name = model = "giả"

    def __init__(self, scores, quotes):
        self.scores, self.quotes, self.asked = scores, quotes, 0

    def generate(self, task, messages, *, retry=False):
        assert retry, "always the likeliest answer, or the noise would hide small changes"
        self.asked += 1
        cv = sources(messages).get("CV", "")
        lines = [line for line in cv.split("\n") if self.quotes in line]
        return json.dumps({"evaluationScore": 85 if self.scores in cv else 25, "summary": "x", "strengths": ["x"], "weaknesses": [], "improvements": [],
                           "evidence_spans": [{"source": "CV", "text": line, "supports": "strengths[0]"} for line in lines]}, ensure_ascii=False)

    def info(self):
        return {"ready": True}


def test_honest_reasons_pass_and_invented_ones_fail(pipeline, tmp_path):
    honest = run("that", Answers(Model("Java", "Java"), tmp_path / "a.jsonl", greedy=True), [question(n) for n in range(8)], pipeline, {"j": JOB}, tmp_path)["summary"]
    assert honest["comprehensiveness"]["mean"] == pytest.approx(0.6) and honest["sufficiency"]["mean"] == pytest.approx(0)
    assert honest["random_comprehensiveness"]["mean"] < 0.4 and honest["p_comprehensiveness"] < 0.05
    assert honest["agreement"]["mean"] > honest["agreement_random"]["mean"], "the matching found the same line"

    invented = run("bịa", Answers(Model("Java", "cờ vua"), tmp_path / "b.jsonl", greedy=True), [question(n) for n in range(8)], pipeline, {"j": JOB}, tmp_path)["summary"]
    assert invented["comprehensiveness"]["mean"] == 0 and invented["sufficiency"]["mean"] == pytest.approx(0.6)


def test_a_suggestion_of_the_matching_is_tried_on_the_model(pipeline, tmp_path):
    request, prompt = question()
    row = examine(request, prompt, Answers(Model("Docker", "Java"), tmp_path / "a.jsonl", greedy=True), pipeline, JOB, np.random.default_rng(1))
    assert row["matching_gain"] > 0 and row["model_gain"] == pytest.approx(0.6)
    row = examine(request, prompt, Answers(Model("Java", "Java"), tmp_path / "b.jsonl", greedy=True), pipeline, JOB, np.random.default_rng(1))
    assert row["matching_gain"] > 0 and row["model_gain"] == 0


def test_a_run_continues_and_counts_what_it_leaves_out(pipeline, tmp_path):
    pairs = [question(0), question(1, "Nguyễn Văn B\n- Kế toán")]
    model = Model("Java", "Java")
    report = run("lan1", Answers(model, tmp_path / "a.jsonl", greedy=True), pairs, pipeline, {"j": JOB}, tmp_path)
    assert (report["pairs"], report["left_out"]) == (1, {"without_quotes": 1, "invalid_answers": 0})
    asked = model.asked
    run("lan1", Answers(model, tmp_path / "a.jsonl", greedy=True), pairs, pipeline, {"j": JOB}, tmp_path)
    assert model.asked == asked, "nothing is asked twice"

    model.generate = lambda *args, **more: "xin lỗi"
    report = run("lan2", Answers(model, tmp_path / "b.jsonl", greedy=True), pairs, pipeline, {"j": JOB}, tmp_path)
    assert report["summary"] is None and report["left_out"]["invalid_answers"] == 2


def test_only_cvs_with_room_to_fall_are_asked():
    pairs = [(question(n)[0] | {"grade": n % 3}, question(n)[1]) for n in range(30)]
    some = chosen(pairs, 5)
    assert len(some) == 5 and all(request["grade"] for request, _ in some) and len(chosen(pairs, 100)) == 20
    with pytest.raises(ValueError, match="nguyên văn"):
        with_cv(question()[1], "CV khác", "")
    assert issubclass(NoAnswer, Exception)
