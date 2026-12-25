import json

import pytest

from eval import structured_eval
from eval.stats import bootstrap_statistic
from eval.structured_eval import (BANDS, ask, compare, completeness, dev_prompts, judge, judge_posting, meaning, run, solved_examples, step, summarise,
                                  with_examples)

BAR = "=" * 20
GOOD = {"evaluationScore": 82, "summary": "Phù hợp", "strengths": ["Có Java"], "weaknesses": [], "improvements": [],
        "evidence_spans": [{"source": "CV", "text": "Java 3 năm", "supports": "strengths[0]"}, {"source": "JD", "text": "không có câu này", "supports": "strengths[0]"}]}


class Scripted:
    """Gives the same list of answers for every prompt."""

    name, model = "scripted", "scripted"

    def __init__(self, *answers):
        self.answers, self.asked = answers, []

    def generate(self, task, messages, *, retry=False):
        self.asked.append((task, messages, retry))
        return self.answers[min(int(retry), len(self.answers) - 1)]

    def info(self):
        return {"ready": True}


def prompt(number=0, task="cv_jd_eval"):
    return {"id": f"{task}-{number}", "task": task, "messages": [{"role": "user", "text": f"{BAR} CV {BAR}\nJava 3 năm\n{BAR} JOB DESCRIPTION {BAR}\nCần Java\n{BAR} END INPUT {BAR}"}]}


def request(number=0, task="cv_jd_eval", split="dev", **more):
    return {"id": f"{task}-{number}", "task": task, "split": split, "language": "vi", "grade": number % 3, **more}


@pytest.fixture(scope="module")
def same():
    return meaning("hash")


def test_a_second_try_is_counted_apart(same):
    backend = Scripted("xin lỗi, tôi không làm được", json.dumps(GOOD))
    answer = ask(backend, prompt())
    assert [retry for _, _, retry in backend.asked] == [False, True]
    row = judge(request(2), prompt(), answer, same)
    assert (row["valid_first"], row["valid"], row["completeness"]) == (False, True, 0.0)
    assert (row["band"], row["grade"], row["quotes"], row["quotes_found"]) == (2, 2, 2, 1)


def test_partly_filled_answers_get_partial_credit():
    assert completeness(GOOD, "cv_jd_eval") == 1
    assert completeness({"evaluationScore": "cao", "summary": "x", "strengths": []}, "cv_jd_eval") == pytest.approx(2 / 6)
    assert completeness(None, "cv_jd_eval") == 0
    assert [step(score, BANDS) for score in (0, 39, 40, 69, 70, 100)] == [0, 0, 1, 1, 2, 2]


def test_postings_are_compared_by_meaning_and_kind(same):
    labels = {"requirements": [{"kind": "MUST", "text": "Java"}, {"kind": "NICE", "text": "Docker"}], "warnings": [{"type": "VAGUE"}, {"type": "DISCRIMINATORY"}]}
    content = {"requirements": [{"kind": "NICE", "text": "Docker"}, {"kind": "NICE", "text": "Java"}, {"kind": "MUST", "text": "Nấu ăn"}],
               "warnings": [{"type": "VAGUE"}, {"type": "VAGUE"}]}
    row = judge_posting(content, labels, same)
    assert row["requirement_f1"] == pytest.approx(4 / 5) and (row["kind_right"], row["kind_total"]) == (1, 2)
    assert (row["warnings_right"], row["warnings_given"], row["warnings_planted"]) == (1, 2, 2)
    assert judge_posting({"requirements": [], "warnings": []}, labels, same)["requirement_f1"] == 0


def test_summary_and_comparison():
    def rows(score):
        return [{"id": str(i), "task": "cv_jd_eval", "language": "vi", "valid_first": True, "valid": True, "completeness": 1.0, "ms": 100.0 + i,
                 "quotes": 2, "quotes_found": 1, "score": score(i % 3), "band": step(score(i % 3), BANDS), "grade": i % 3} for i in range(30)]

    right, wrong = rows(lambda grade: 20 + 30 * grade), rows(lambda grade: 80 - 30 * grade)
    summary = summarise(right)["cv_jd_eval"]
    assert summary["qwk"]["mean"] == pytest.approx(1) and summary["spearman"]["mean"] == pytest.approx(1) and summary["grounding"] == 0.5
    assert summary["mean_score_by_grade"] == {"0": 20, "1": 50, "2": 80}
    assert summarise(wrong)["cv_jd_eval"]["qwk"]["mean"] < 0
    validity, error = compare({"rows": wrong}, {"rows": right})
    assert validity["p_value"] == 1 and error["a"] > error["b"] == 0 and error["p_value"] < 0.01


def test_statistics_of_a_whole_sample():
    from eval.metrics import spearman

    interval = bootstrap_statistic(spearman, range(40), [value + value % 5 for value in range(40)])
    assert interval.low < interval.mean < interval.high <= 1
    assert bootstrap_statistic(spearman, [1], [1]).n == 1


def test_only_dev_prompts_are_asked_and_a_run_continues(tmp_path, monkeypatch, capsys):
    pairs = [(request(number, split=split), prompt(number)) for number, split in enumerate(["dev", "train", "dev", "dev"])]
    for name, index in (("requests_start.jsonl", 0), ("prompts_start.jsonl", 1)):
        (tmp_path / name).write_text("".join(json.dumps(pair[index]) + "\n" for pair in pairs), encoding="utf-8")
    chosen = dev_prompts(["cv_jd_eval"], 10, tmp_path)
    assert [item[1]["id"] for item in chosen] == ["cv_jd_eval-0", "cv_jd_eval-2", "cv_jd_eval-3"]
    assert len(dev_prompts(["cv_jd_eval"], 2, tmp_path)) == 2

    backend = Scripted(json.dumps(GOOD))
    run("B1", backend, chosen[:2], "hash", tmp_path)
    report = run("B1", backend, chosen, "hash", tmp_path)
    assert len(backend.asked) == 3, "finished prompts are not asked again"
    assert report["summary"]["all"]["valid"]["mean"] == 1 and json.loads((tmp_path / "structured_B1.json").read_text(encoding="utf-8"))["rows"] == report["rows"]

    monkeypatch.setattr(structured_eval, "WORK", tmp_path / "missing")
    monkeypatch.setattr(structured_eval, "dev_prompts", lambda tasks, limit: [])
    assert structured_eval.main(["--name", "B1"]) == 2


# ===================== Variants of a model =====================


def training_row(number, task="cv_jd_eval", grade=None, language="vi", length=10):
    return {"id": f"{task}-{number}", "task": task, "language": language, "grade": grade, "completion": f'{{"mẫu": {number}}}',
            "messages": [{"role": "system", "content": "luật"}, {"role": "user", "content": f"{BAR} CV {BAR}\nPython 9 năm\n{BAR} END INPUT {BAR}" + "x" * length}]}


def test_examples_are_short_and_show_the_scale(tmp_path):
    rows = [training_row(n, grade=n % 3, length=10 * n) for n in range(12)] + [training_row(50, "interview_plan"), training_row(51, grade=1, language="en")]
    (tmp_path / "silver.jsonl").write_text("".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8")
    chosen = solved_examples(2, tmp_path / "silver.jsonl")
    assert {key: len(value) for key, value in chosen.items()} == {("cv_jd_eval", "vi"): 2, ("interview_plan", "vi"): 1, ("cv_jd_eval", "en"): 1}
    poor, good = chosen["cv_jd_eval", "vi"]
    assert poor["grade"] < good["grade"] and {poor["id"], good["id"]} <= {f"cv_jd_eval-{n}" for n in range(6)}, "from the shorter half"


def test_examples_come_before_the_question_and_are_no_source_of_quotes(tmp_path):
    question = prompt() | {"system": "Bạn là người đánh giá"}
    full = with_examples(question, [training_row(1)])
    assert [message["role"] for message in full["messages"]] == ["system", "user", "assistant", "system", "user"] and full["messages"][-1] == question["messages"][-1]
    assert with_examples(question, []) is question

    copied = GOOD | {"evidence_spans": [{"source": "CV", "text": "Python 9 năm", "supports": "strengths[0]"}]}
    backend, pairs = Scripted(json.dumps(copied)), [(request(), question)]
    assert run("B1", backend, pairs, "hash", tmp_path)["examples"] == 0
    report = run("B1", backend, pairs, "hash", tmp_path, examples={("cv_jd_eval", "vi"): [training_row(1)]})
    assert report["examples"] == 1 and [len(messages) for _, messages, _ in backend.asked] == [2, 5], "asked again, because the prompt is another one"
    assert (report["rows"][0]["quotes"], report["rows"][0]["quotes_found"]) == (1, 0)
    assert report["by_language"]["vi"]["all"]["n"] == 1 and "en" not in report["by_language"]


def test_a_model_may_write_without_the_grammar(tmp_path, monkeypatch, capsys):
    class InProcess(Scripted):
        grammars = "khuôn"

    backend = InProcess(json.dumps(GOOD))
    monkeypatch.setattr(structured_eval, "REPORTS", tmp_path)
    monkeypatch.setattr(structured_eval, "dev_prompts", lambda tasks, limit: [(request(), prompt())])
    monkeypatch.setattr(structured_eval, "load_backend", lambda settings: backend)
    monkeypatch.setattr(structured_eval, "run", lambda name, backend, *args, **more: run(name, backend, *args, **more, folder=tmp_path))
    assert structured_eval.main(["--name", "B4", "--free", "--encoder", "hash"]) == 0
    assert not backend.grammars.available and backend.grammars.processors("cv_jd_eval") == []
    assert json.loads((tmp_path / "structured_B4.json").read_text(encoding="utf-8"))["model"] == "scripted, không ép JSON"

    monkeypatch.setattr(structured_eval, "load_backend", lambda settings: Scripted(json.dumps(GOOD)))
    with pytest.raises(SystemExit):
        structured_eval.main(["--name", "B4", "--free"])
    monkeypatch.setattr(structured_eval, "SILVER", tmp_path / "missing.jsonl")
    assert structured_eval.main(["--name", "B1", "--shots", "2"]) == 2 and "silver_train" in capsys.readouterr().err
