"""Training data: what the teacher is asked, which answers are kept, and what never leaves this machine."""

import json
import random

import pytest

from data.sft import build_sft, make_requests, teach
from data.sft.build_sft import CHECKS, Dropped
from data.sft.make_requests import draft_posting, posting_text
from eval.data import CVS, JOBS, read_jsonl
from llm.backends import ModelUnavailable
from llm.prompts import schema
from jsonschema import Draft202012Validator

BAR = "=" * 20
CV = "Lập trình viên Java 3 năm.\nTối ưu truy vấn PostgreSQL."
PROMPT = f"{BAR} CV {BAR}\n{CV}\n{BAR} JOB DESCRIPTION {BAR}\nCần Java\n{BAR} END INPUT {BAR}"


def quote(text, supports="strengths[0]"):
    return {"source": "CV", "text": text, "supports": supports}


def evaluation(**changes):
    return {"evaluationScore": 80, "summary": "Phù hợp", "strengths": ["Có Java"], "weaknesses": [], "improvements": [],
            "evidence_spans": [quote("Java 3 năm"), quote("PostgreSQL")]} | changes


# ===================== Questions =====================


def test_every_cv_gets_postings_of_all_grades_from_its_own_split():
    jobs, cvs = read_jsonl(JOBS), [row for row in read_jsonl(CVS) if row["split"] != "holdout"][:40]
    pairs = make_requests.pairs(cvs, jobs, random.Random(1))
    assert {grade for *_, grade in pairs} == {0, 1, 2}
    assert all(job["split"] == ("train" if cv["split"] == "train" else "holdout") for cv, job, _ in pairs)


def test_answers_about_postings_are_right_by_construction():
    jobs = [job for job in read_jsonl(JOBS) if make_requests._level_is_visible(job)][:60]
    kinds = set()
    for number, job in enumerate(jobs):
        request, answer = draft_posting(job, number, random.Random(number))
        content = answer["content"]
        assert Draft202012Validator(schema("jd_structure")).is_valid(content)
        assert all(item["text"] in request["jd_text"] for item in content["requirements"])
        assert all(item["quote"] in request["jd_text"] for item in content["warnings"])
        kinds |= {item["type"] for item in content["warnings"]}
    assert kinds == {"DISCRIMINATORY", "VAGUE", "CONTRADICTORY"}


def test_posting_text_is_laid_out_like_the_website():
    job = {"title": "BA", "company": "A", "location": "Hà Nội", "language": "vi", "description": "Mô tả", "requirements": [{"kind": "NICE", "text": "SQL"}, {"kind": "MUST", "text": "BPMN"}]}
    assert posting_text(job).split("\n") == ["BA", "Công ty: A", "Địa điểm: Hà Nội", "", "Yêu cầu bắt buộc:", "- BPMN", "", "Ưu tiên:", "- SQL", "", "Mô tả công việc:", "Mô tả"]


# ===================== Answers =====================


def test_good_answers_are_kept_without_wrong_quotes():
    content = CHECKS["cv_jd_eval"](evaluation(evidence_spans=[quote("Java 3 năm"), quote("PostgreSQL"), quote("Kubernetes")]), {"grade": 2}, {"CV": CV, "JD": "Cần Java"})
    assert [span["text"] for span in content["evidence_spans"]] == ["Java 3 năm", "PostgreSQL"]


@pytest.mark.parametrize("changes, grade, reason", [
    ({"evidence_spans": [quote("Kubernetes"), quote("Java 3 năm")]}, 2, "trích dẫn"), ({"evaluationScore": 95}, 0, "trái với mức phù hợp"),
    ({"evaluationScore": 30}, 2, "trái với mức phù hợp"), ({"strengths": []}, 1, "không nêu điểm mạnh")])
def test_bad_habits_are_not_taught(changes, grade, reason):
    with pytest.raises(Dropped, match=reason):
        CHECKS["cv_jd_eval"](evaluation(**changes), {"grade": grade}, {"CV": CV, "JD": "Cần Java"})


def test_turns_and_reports_follow_the_interview_rules():
    plan = {"questions": [{"id": "q1"}, {"id": "q2"}]}
    turn, request = {"reply": "Bạn hãy kể rõ hơn nhé?", "currentQuestionId": "q1", "ended": False}, {"plan": plan, "config": {"language": "VI"}, "transcript": [1]}
    assert CHECKS["interview_turn"](turn, request, {}) == turn
    for change, reason in (({"currentQuestionId": "q9"}, "mã câu hỏi"), ({"reply": "**Chào** bạn, mời bạn kể"}, "Markdown"), ({"ended": True}, "quá sớm"), ({"reply": "Tell me more about it"}, "sai ngôn ngữ")):
        with pytest.raises(Dropped, match=reason):
            CHECKS["interview_turn"](turn | change, request, {})

    report = {"overallScore": 72, "verdict": "NO_HIRE", "questions": [{"questionId": "q2", "score": 8}, {"questionId": "q1", "score": 7}], "unansweredQuestionIds": ["q7"]}
    fixed = CHECKS["interview_report"](report, {"plan": plan}, {})
    assert fixed["verdict"] == "HIRE" and [item["questionId"] for item in fixed["questions"]] == ["q1", "q2"] and fixed["unansweredQuestionIds"] == []
    with pytest.raises(Dropped, match="lệch xa"):
        CHECKS["interview_report"](report | {"overallScore": 20}, {"plan": plan}, {})


def lines(path, rows):
    path.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows), encoding="utf-8")


def test_rows_are_built_and_counted(tmp_path):
    lines(tmp_path / "requests_start.jsonl", [{"id": name, "task": "cv_jd_eval", "split": split, "language": "vi", "grade": 2, "cv_id": name, "job_id": f"j-{name}"}
                                              for name, split in (("a", "train"), ("b", "dev"), ("c", "train"), ("d", "gold"), ("e", "train"))])
    lines(tmp_path / "prompts_start.jsonl", [{"id": name, "task": "cv_jd_eval", "system": None, "messages": [{"role": "user", "text": PROMPT}]} for name in "abcde"])
    lines(tmp_path / "answers_start.jsonl", [{"id": "a", "teacher": "t", "content": dict(reversed(evaluation().items()))}, {"id": "b", "teacher": "t", "content": evaluation(summary="Khác")},
                                             {"id": "c", "teacher": "t", "failed": "không phải JSON"}, {"id": "d", "teacher": "t", "content": evaluation(summary="Holdout")}])
    rows, reasons = build_sft.build(tmp_path)
    assert [(row["id"], row["split"]) for row in rows] == [("a", "train"), ("b", "dev")]
    assert list(json.loads(rows[0]["completion"])) == list(schema("cv_jd_eval")["properties"]), "always the same order of fields"
    assert sorted(reason for _, reason in reasons) == ["chưa có câu trả lời", "mô hình thầy trả lời sai định dạng"]
    assert "| cv_jd_eval | 1 | 0 | 1 | 0 |" in build_sft.statistics(rows, reasons)


# ===================== Teacher =====================


class Teacher:
    name = model = "teacher"

    def __init__(self, *answers):
        self.answers = list(answers)

    def generate(self, task, messages, *, retry=False):
        answer = self.answers.pop(0)
        if isinstance(answer, Exception):
            raise answer
        return answer

    def info(self):
        return {"ready": True}


def prompt(name, text=PROMPT):
    return {"id": name, "task": "cv_jd_eval", "system": None, "messages": [{"role": "user", "text": text}]}


def test_a_stopped_run_continues_and_failures_can_be_retried(tmp_path, monkeypatch):
    good, out = json.dumps(evaluation(), ensure_ascii=False), tmp_path / "answers.jsonl"
    monkeypatch.setattr(teach, "WAITS", (0, 0))
    overloaded = ModelUnavailable("quá tải", 503)
    assert teach.run(Teacher(good, "xin lỗi", "xin lỗi"), [prompt("a"), prompt("b")], out) == 1
    assert teach.run(Teacher(overloaded, good), [prompt("a"), prompt("b"), prompt("c")], out) == 1, "only c is left, after a pause"
    assert teach.run(Teacher(good), [prompt("a"), prompt("b"), prompt("c")], out, retry_failed=True) == 1, "b once more"
    assert {row["id"] for row in read_jsonl(out) if "content" in row} == {"a", "b", "c"}
    with pytest.raises(ModelUnavailable):
        teach.run(Teacher(ModelUnavailable("sai key", 401)), [prompt("d")], out)


def test_an_answer_only_counts_for_the_prompt_it_was_given_to(tmp_path, monkeypatch):
    out, newer = tmp_path / "answers_start.jsonl", prompt("a", PROMPT + "\nTrả lời bằng JSON")
    teach.run(Teacher(json.dumps(evaluation(), ensure_ascii=False)), [prompt("a")], out)
    lines(tmp_path / "requests_start.jsonl", [{"id": "a", "task": "cv_jd_eval", "split": "train", "language": "vi", "grade": 2, "cv_id": "a", "job_id": "j"}])
    lines(tmp_path / "prompts_start.jsonl", [newer])
    monkeypatch.setattr(make_requests, "WORK", tmp_path)
    assert build_sft.build(tmp_path)[1] == {("cv_jd_eval", "prompt đã đổi sau khi hỏi, chạy lại teach.py"): 1} and make_requests.answered("start") == []

    assert teach.run(Teacher(json.dumps(evaluation(summary="Mới"), ensure_ascii=False)), [newer], out) == 1, "asked again"
    assert [row["content"]["summary"] for row in make_requests.answered("start")] == ["Mới"] and len(build_sft.build(tmp_path)[0]) == 1


def test_personal_data_is_never_sent_to_a_teacher(tmp_path):
    with pytest.raises(SystemExit, match="dữ liệu cá nhân"):
        teach.run(Teacher(), [prompt("a", PROMPT.replace("Tối ưu", "0912 345 678, tối ưu"))], tmp_path / "answers.jsonl")
    assert not (tmp_path / "answers.jsonl").exists()
