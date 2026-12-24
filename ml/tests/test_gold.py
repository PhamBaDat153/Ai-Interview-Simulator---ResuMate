"""From the work of annotators to the numbers in the paper. Labels in these tests are made up on the spot."""

import json

import pytest

from data.gold import make_tasks, merge_labels
from data.gold.merge_labels import krippendorff_alpha, merge
from data.sft import make_requests
from eval import xai_eval
from eval.data import CVS, JOBS, read_jsonl, reserved_for_gold
from eval.structured_eval import FIT_LIMITS, compare, gold_prompts, judge, step, summarise
from retrieval.coverage import CvVectors
from retrieval.job_store import read_jobs
from retrieval.pipeline import Pipeline
from settings import Settings

BAR = "=" * 20


def write(path, rows):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows), encoding="utf-8")


@pytest.fixture(scope="module")
def pairs():
    return make_requests.gold_pairs(45)


@pytest.fixture(scope="module")
def fit_items(pairs):
    return make_tasks.fit([make_requests.evaluation_request(f"gold-eval-{number}", "gold", cv, job, grade) for number, (cv, job, grade) in enumerate(pairs)])


# ===================== What is labelled =====================


def test_people_label_what_nothing_was_tuned_on(pairs):
    assert len(pairs) == 45 and [sum(grade == wanted for *_, grade in pairs) for wanted in (0, 1, 2)] == [15, 15, 15]
    assert all(cv["split"] == "holdout" and job["split"] == "holdout" and reserved_for_gold(job["job_id"]) for cv, job, _ in pairs)
    assert len({(cv["cv_id"], job["job_id"]) for cv, job, _ in pairs}) == 45


def test_requirements_point_into_the_posting_and_grades_are_not_shown(fit_items):
    for item in fit_items:
        assert item["requirements"] and all(item["jd_text"][need["start"]:need["end"]] == need["text"] for need in item["requirements"])
        assert not {"grade", "intended_fit", "skills"} & set(item)


def test_an_answer_is_everything_said_about_one_question():
    question = {"id": "q1", "question": "Vì sao?", "category": "TECHNICAL", "expectedPoints": ["x"]}
    row = {"id": "gold-report-0001", "language": "vi", "config": {"targetPosition": "BA", "level": "JUNIOR"}, "plan": {"questions": [question, question | {"id": "q2"}]},
           "transcript": [{"role": "INTERVIEWER", "questionId": "q1", "text": "Vì sao?"}, {"role": "CANDIDATE", "questionId": "q1", "text": "Vì vậy."},
                          {"role": "INTERVIEWER", "questionId": "q1", "text": "Cụ thể?"}, {"role": "CANDIDATE", "questionId": "q1", "text": "Giảm 30%."}]}
    (item,) = make_tasks.interview([row])
    assert (item["id"], item["answer"], len(item["turns"])) == ("gold-report-0001/q1", "Vì vậy.\nGiảm 30%.", 4)


def test_work_is_shared_fairly_and_part_of_it_twice():
    items = [{"id": str(number), "jobs": ["a"] * (number % 5 + 1)} for number in range(60)]
    work = make_tasks.assign(items, ["An", "Bình", "Chi"], 0.3)
    owners = [sum(str(number) in own for own in work.values()) for number in range(60)]
    assert owners == [2] * 18 + [1] * 42
    load = [sum(make_tasks.effort(items[int(key)]) for key in own) for own in work.values()]
    assert max(load) - min(load) <= 5
    assert make_tasks.assign(items[:3], ["An"], 0.3) == {"An": ["0", "1", "2"]}


# ===================== Merging =====================


def test_alpha_agrees_with_the_published_example():
    # Krippendorff (2011), "Computing Krippendorff's Alpha-Reliability", section D: ordinal alpha 0.815.
    units = [[1, 1, 1], [2, 2, 3, 2], [3, 3, 3, 3], [3, 3, 3, 3], [2, 2, 2, 2], [1, 2, 3, 4], [4, 4, 4, 4], [1, 1, 2, 1], [2, 2, 2, 2], [5, 5, 5], [1, 1], [3]]
    assert krippendorff_alpha(units, (1, 2, 3, 4, 5)) == pytest.approx(0.815, abs=0.0005)
    assert krippendorff_alpha([[1, 1], [2, 2]], (1, 2)) == 1


def label(annotator, value, name="p1", spans=()):
    return {"kind": "fit", "version": "v", "annotator": annotator, "pair_id": name, "cv_id": "c", "job_id": "j", "language": "vi", "fit": value, "evidence_spans": list(spans)}


def test_large_differences_wait_for_a_decision():
    rows = [label("An", 4), label("Bình", 3), label("An", 1, "p2"), label("Bình", 3, "p2"), label("An", 5, "p3")]
    gold, found, undecided = merge("fit", rows, [])
    assert [(row["pair_id"], row["fit"], row["all_labels"]) for row in gold] == [("p1", 3, [4, 3]), ("p3", 5, [5])]
    assert found["shared"] == 2 and len(undecided) == 1 and "p2" in undecided[0]
    gold, _, undecided = merge("fit", rows, [label("Chi", 2, "p2")])
    assert [row["fit"] for row in gold] == [3, 2, 5] and not undecided


@pytest.fixture()
def folder(tmp_path, fit_items):
    (tmp_path / "tasks").mkdir()
    (tmp_path / "tasks/fit.json").write_text(json.dumps({"kind": "fit", "version": "v", "items": fit_items}), encoding="utf-8")
    return tmp_path


def exported(items, annotator, value=3):
    """Lines as label.html writes them."""
    return [{"kind": "fit", "version": "v", "annotator": annotator, "pair_id": item["id"], "cv_id": item["cv_id"], "job_id": item["job_id"], "language": item["language"],
             "fit": 1 + number % 5 if value == 3 else value,
             "evidence_spans": [{"source": "CV", "start": 0, "end": 8, "text": item["cv_text"][:8], "requirement": 0}]} for number, item in enumerate(items)]


def test_files_of_everybody_become_gold_data(folder, fit_items, capsys):
    write(folder / "labels_fit_an.jsonl", exported(fit_items[:30], "An"))
    write(folder / "labels_fit_binh.jsonl", exported(fit_items[20:], "Bình"))
    assert merge_labels.main(["fit", str(folder / "labels_fit_*.jsonl")], folder) == 0
    gold, printed = read_jsonl(folder / "fit.jsonl"), capsys.readouterr().out
    assert len(gold) == 45 and '"shared": 10' in printed and "CHƯA ĐẠT" not in printed
    assert gold[0]["evidence_spans"][0]["requirement"] in {need["text"] for item in fit_items for need in item["requirements"]}
    note = (folder / "FREEZE.md").read_text(encoding="utf-8")
    assert "fit.jsonl" in note and "SHA-256" in note


@pytest.mark.parametrize("change, message", [
    ({"version": "khác"}, "nhiệm vụ khác"), ({"fit": 6}, "sai định dạng"), ({"pair_id": "?"}, "sai định dạng"),
    ({"evidence_spans": [{"start": 0, "end": 3, "text": "xyz", "requirement": 0}]}, "nguyên văn")])
def test_files_that_do_not_belong_here_are_refused(folder, fit_items, change, message):
    write(folder / "labels.jsonl", [exported(fit_items[:1], "An")[0] | change])
    with pytest.raises(SystemExit, match=message):
        merge_labels.main(["fit", str(folder / "labels.jsonl")], folder)
    assert not (folder / "fit.jsonl").exists()


# ===================== Models against people =====================


def test_model_scores_are_compared_with_people(tmp_path):
    data = f"{BAR} CV {BAR}\nJava 3 năm\n{BAR} JOB DESCRIPTION {BAR}\nCần Java\n{BAR} END INPUT {BAR}"
    write(tmp_path / "requests_gold.jsonl", [{"id": f"e{n}", "task": "cv_jd_eval", "split": "gold", "language": "vi", "grade": 0} for n in range(12)]
          + [{"id": f"r{n}", "task": "interview_report", "split": "gold", "language": "vi", "plan": {"questions": [{"id": "q1"}, {"id": "q2"}]}} for n in range(6)])
    write(tmp_path / "prompts_gold.jsonl", [{"id": f"{kind}{n}", "task": task, "messages": [{"role": "user", "text": data}]}
                                            for kind, task, count in (("e", "cv_jd_eval", 12), ("r", "interview_report", 6)) for n in range(count)])
    write(tmp_path / "fit.jsonl", [{"pair_id": f"e{n}", "fit": 1 + n % 5, "evidence_spans": [{"start": 0, "end": 4, "text": "Java", "requirement": "Java"}]} for n in range(10)])
    write(tmp_path / "interview.jsonl", [{"item_id": f"r{n}/q{q}", "score": 1 + (n + q) % 5} for n in range(6) for q in (1, 2)])
    asked = gold_prompts(["cv_jd_eval", "interview_report"], 100, tmp_path, tmp_path)
    assert [prompt["id"] for _, prompt in asked] == [f"e{n}" for n in range(10)] + [f"r{n}" for n in range(6)], "only what people labelled"

    def answer(request, prompt, wrong=0):
        if prompt["task"] == "cv_jd_eval":
            score = (20, 50, 65, 80, 95)[(request["human"]["fit"] - 1 + wrong) % 5]
            content = {"evaluationScore": score, "summary": "x", "strengths": ["Java"], "weaknesses": [], "improvements": [],
                       "evidence_spans": [{"source": "CV", "text": "Java", "supports": "strengths[0]"}]}
        else:
            text = {"question": "?", "answerSummary": "", "feedback": "", "missedPoints": [], "sampleAnswer": ""}
            content = {"overallScore": 50, "verdict": "NO_HIRE", "summary": "x", "strengths": [], "improvements": [], "unansweredQuestionIds": [],
                       "competencies": [{"name": name, "score": 5, "comment": ""} for name in ("Kiến thức chuyên môn", "Giải quyết vấn đề", "Giao tiếp", "Mức độ phù hợp với JD", "Tính nhất quán với CV")],
                       "questions": [text | {"questionId": key, "score": 2 * request["human"][key]["score"]} for key in ("q1", "q2")]}
        return {"answers": [json.dumps(content, ensure_ascii=False)], "ms": [1.0]}

    rows = [judge(request, prompt, answer(request, prompt), None) for request, prompt in asked]
    summary = summarise(rows)
    assert summary["cv_jd_eval"]["qwk_people"]["mean"] == pytest.approx(1) and summary["cv_jd_eval"]["evidence_f1"]["mean"] == 1
    assert summary["interview_report"]["labels"] == 12 and summary["interview_report"]["qwk_people"]["mean"] == pytest.approx(1)
    assert [1 + step(score, FIT_LIMITS) for score in (0, 39, 40, 60, 70, 89, 90, 100)] == [1, 1, 2, 3, 4, 4, 5, 5]

    other = [judge(request, prompt, answer(request, prompt, wrong=2), None) for request, prompt in asked]
    differences = {row["metric"]: row for row in compare({"rows": other}, {"rows": rows})}
    fit = next(row for name, row in differences.items() if "CV so với người" in name)
    assert fit["a"] > fit["b"] == 0


# ===================== Explanations against people =====================


def test_explanations_are_compared_with_marked_places():
    raw, cvs = {row["job_id"]: row for row in read_jsonl(JOBS)}, [row for row in read_jsonl(CVS) if row["split"] == "holdout"][:6]
    pipeline = Pipeline.from_settings(Settings(retrieval_backend="hash", index_dir=""))
    pipeline.index.rebuild([job for job in read_jobs(JOBS) if job.job_id in {row["anchor_job_id"] for row in cvs}])
    covered, chance = pipeline.config.coverage.covered, xai_eval.np.random.default_rng(1)

    def places(mark):
        result = []
        for cv in cvs:
            job = next(job for job in read_jobs(JOBS) if job.job_id == cv["anchor_job_id"])
            match = pipeline.rank(job, [cv["cv_text"]])[0]
            row = cv | {"human": {"evidence_spans": mark(cv, raw[job.job_id], job, match)}}
            result.append(xai_eval.same_places(row, job, match, CvVectors.encode([cv["cv_text"]], pipeline.encoder)[0].segments, covered, chance))
        return xai_eval.plausibility(result, [], covered)

    same = places(lambda cv, _, job, match: [{"start": item.cv_start, "end": item.cv_end, "requirement": need.text}
                                             for need, item in zip(job.requirements, match.coverage.items) if item.coverage >= covered])
    assert same["token_f1"]["mean"] == same["iou_f1"]["mean"] == same["right_place"] == same["gaps"]["f1"] == 1 and same["token_f1_random"]["mean"] < 0.7

    truth = places(lambda cv, job, *_: [{"start": start, "end": end, "requirement": need["text"]}
                                        for need in job["requirements"] for start, end in cv["skill_spans"].get(need["skill"], [])])
    assert truth["coverage_auc"] > 0.9 and truth["right_place"] > 0.8 and truth["token_f1"]["mean"] > truth["token_f1_random"]["mean"]

    row = {"human": {"evidence_spans": [{"start": 5, "end": 9, "text": "Java", "requirement": "Java"}]}}
    assert xai_eval.word_ranking(row, [(0, 4, 0.1), (5, 9, 0.9), (10, 12, 0.2)]) == (1.0, pytest.approx(1 / 3))
