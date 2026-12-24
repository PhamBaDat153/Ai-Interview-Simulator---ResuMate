"""What the models are asked. Several stages, because interviews need the plans written in the first one.

    python data/sft/make_requests.py start        # đánh giá CV, kế hoạch phỏng vấn, tách yêu cầu JD
    python data/sft/make_requests.py interviews   # sau khi có kế hoạch: yêu cầu đóng vai một buổi phỏng vấn
    python data/sft/make_requests.py turns        # sau khi có buổi phỏng vấn: từng lượt hỏi và báo cáo
    python data/sft/make_requests.py gold         # những gì người gán nhãn; chạy lại sau khi có buổi phỏng vấn

Dev rows use dev CVs with holdout postings, except the half of the postings that is kept for human labels. Rows with split
"gold" use holdout CVs with that half and never become training data. The full order of steps is in README.md.
Answers for jd_structure do not come from a model: the generator plants the requirements and the problems itself.
"""

from __future__ import annotations

import argparse
import json
import os
import random
import sys
from pathlib import Path
from typing import Any, Iterator

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))

from data.build_dataset import CVS, JOBS, relevance  # noqa: E402
from data.sft.teach import fingerprint  # noqa: E402
from eval.data import reserved_for_gold  # noqa: E402

WORK = Path(os.environ.get("SFT_WORK", HERE / "work"))
SEED = 20261224

Row = dict[str, Any]


def read(path: Path) -> list[Row]:
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def write(path: Path, rows: list[Row]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows), encoding="utf-8", newline="\n")
    print(f"{len(rows):>5} dòng -> {path}")


# ===================== Stage 1 =====================


def posting_text(job: Row) -> str:
    """Same layout as JobDetail.asText() on the website."""
    english = job["language"] == "en"
    lines = [job["title"], ("Company: " if english else "Công ty: ") + job["company"], ("Location: " if english else "Địa điểm: ") + job["location"], ""]
    for kind, title in (("MUST", "Must have:" if english else "Yêu cầu bắt buộc:"), ("NICE", "Nice to have:" if english else "Ưu tiên:")):
        items = [item["text"] for item in job["requirements"] if item["kind"] == kind]
        if items:
            lines += [title, *(f"- {item}" for item in items), ""]
    return "\n".join([*lines, "Description:" if english else "Mô tả công việc:", job["description"]])


def pairs(cvs: list[Row], jobs: list[Row], chance: random.Random) -> list[tuple[Row, Row, int]]:
    """For each CV one posting per grade (2 fits, 1 related, 0 different), so that scores cover the whole scale."""
    result = []
    for cv in cvs:
        allowed = [job for job in jobs if job["split"] == ("train" if cv["split"] == "train" else "holdout")]
        near = [job for job in allowed if job["occupation"] == cv["occupation"]]
        by_grade: dict[int, list[Row]] = {}
        for job in chance.sample(near, len(near)) + chance.sample(allowed, 60):
            by_grade.setdefault(relevance(cv, job), []).append(job)
        result += [(cv, by_grade[grade][0], grade) for grade in (2, 1, 0) if grade in by_grade]
    return result


def interview_config(cv: Row, job: Row, chance: random.Random) -> Row:
    return {"targetPosition": job["title"], "level": {"lead": "SENIOR"}.get(job["level"], job["level"].upper()),
            "interviewType": chance.choice(["MIXED", "MIXED", "TECHNICAL", "BEHAVIORAL", "HR_SCREENING"]),
            "difficulty": chance.choice(["EASY", "MEDIUM", "MEDIUM", "HARD"]), "questionCount": chance.choice([3, 4, 5, 5, 6]),
            "language": job["language"].upper(), "persona": chance.choice(["FRIENDLY", "NEUTRAL", "STRICT"]),
            "maxFollowUps": chance.choice([0, 1, 1, 2]), "feedbackTiming": chance.choice(["END_ONLY", "END_ONLY", "AFTER_EACH"])}


def evaluation_request(name: str, split: str, cv: Row, job: Row, grade: int) -> Row:
    return {"id": name, "task": "cv_jd_eval", "split": split, "language": cv["language"], "grade": grade,
            "cv_id": cv["cv_id"], "job_id": job["job_id"], "cv_text": cv["cv_text"], "jd_text": posting_text(job)}


def plan_request(name: str, split: str, cv: Row, job: Row, chance: random.Random) -> Row:
    names = {item["skill"]: item["text"] for item in job["requirements"] if item["kind"] == "MUST"}
    return {"id": name, "task": "interview_plan", "split": split, "language": job["language"],
            "cv_id": cv["cv_id"], "job_id": job["job_id"], "cv_text": cv["cv_text"], "jd_text": posting_text(job),
            "gaps": [text for skill, text in names.items() if skill not in cv["skills"]][:5],
            "config": interview_config(cv, job, chance)}


def start(evaluations: int, plans: int, postings: int, gold_plans: int) -> None:
    chance = random.Random(SEED)
    jobs = [job for job in read(JOBS) if job["split"] != "holdout" or not reserved_for_gold(job["job_id"])]
    cvs = [cv for cv in read(CVS) if cv["split"] != "holdout"]
    graded = pairs(chance.sample(cvs, len(cvs)), jobs, chance)
    requests = [evaluation_request(f"eval-{number:04d}", cv["split"], cv, job, grade) for number, (cv, job, grade) in enumerate(graded[:evaluations])]

    # People practise for jobs they could get, so plans use postings that fit at least partly.
    suitable = [(cv, job) for cv, job, grade in graded if grade]
    requests += [plan_request(f"plan-{number:04d}", cv["split"], cv, job, chance) for number, (cv, job) in enumerate(suitable[:plans])]
    kept_back = [(cv, job) for cv, job, grade in gold_pairs(3 * gold_plans) if grade][:gold_plans]
    requests += [plan_request(f"gold-plan-{number:04d}", "gold", cv, job, chance) for number, (cv, job) in enumerate(kept_back)]

    drafts, answers = zip(*[draft_posting(job, number, random.Random(f"{SEED}|{number}"))
                            for number, job in enumerate(chance.sample([job for job in jobs if _level_is_visible(job)], postings))])
    write(WORK / "requests_start.jsonl", requests + list(drafts))
    write(WORK / "answers_jd.jsonl", list(answers))


def gold_pairs(count: int) -> list[tuple[Row, Row, int]]:
    """Holdout CVs with postings nothing else uses: every grade equally often, as far as the generator can tell."""
    chance = random.Random(SEED + 3)
    jobs = [job for job in read(JOBS) if job["split"] == "holdout" and reserved_for_gold(job["job_id"])]
    cvs = [cv for cv in read(CVS) if cv["split"] == "holdout"]
    cvs, result, used = chance.sample(cvs, len(cvs)), [], set()
    for number in range(20 * count):
        if len(result) == count:
            break
        cv, grade = cvs[number % len(cvs)], (2, 1, 0)[len(result) % 3]
        near = [job for job in jobs if job["occupation"] == cv["occupation"]] if grade else jobs
        job = next((job for job in chance.sample(near, min(len(near), 40)) if relevance(cv, job) == grade and (cv["cv_id"], job["job_id"]) not in used), None)
        if job:
            used.add((cv["cv_id"], job["job_id"]))
            result.append((cv, job, grade))
    return result


# ===================== Postings with planted problems =====================

_FLAWS: dict[str, dict[str, list[tuple[str, str]]]] = {
    "DISCRIMINATORY": {
        "vi": [("Chỉ tuyển nam", "giới tính"), ("Ưu tiên nữ, ngoại hình ưa nhìn", "giới tính và ngoại hình"), ("Tuổi từ 22 đến 28", "tuổi"),
               ("Chưa lập gia đình", "tình trạng hôn nhân"), ("Không nhận hồ sơ người ngoại tỉnh", "vùng miền"), ("Nam cao từ 1m70", "giới tính và chiều cao")],
        "en": [("Male candidates only", "giới tính"), ("Must be under 30 years old", "tuổi"), ("Good-looking, pleasant appearance", "ngoại hình"),
               ("Unmarried candidates preferred", "tình trạng hôn nhân"), ("Young female preferred", "tuổi và giới tính"), ("Local candidates only, no other provinces", "vùng miền")],
    },
    "VAGUE": {
        "vi": [("Chịu được áp lực cao", "tình huống cụ thể, ví dụ số việc phải xử lý cùng lúc"), ("Năng động, nhiệt tình", "hành vi mong đợi trong công việc"),
               ("Có tinh thần trách nhiệm", "kết quả mà vị trí này chịu trách nhiệm"), ("Tư duy tốt", "loại vấn đề cần giải quyết"),
               ("Sẵn sàng làm thêm khi cần", "số giờ và cách tính lương làm thêm")],
        "en": [("Able to work under high pressure", "tình huống cụ thể, ví dụ số việc phải xử lý cùng lúc"), ("Dynamic and enthusiastic", "hành vi mong đợi trong công việc"),
               ("Rockstar mindset", "kết quả mong đợi"), ("Good attitude", "hành vi mong đợi trong công việc"), ("Flexible with overtime", "số giờ và cách tính lương làm thêm")],
    },
    "CONTRADICTORY": {"vi": [("Không yêu cầu kinh nghiệm", "")], "en": [("No experience required", "")]},
}


def _asks_for_years(job: Row) -> bool:
    return any(char.isdigit() for item in job["requirements"] for char in item["text"] if item["kind"] == "MUST")


def _level_is_visible(job: Row) -> bool:
    """The level must follow from the text, otherwise the answer would teach the model to guess."""
    return job["level"] in ("intern", "fresher", "lead") or _asks_for_years(job) or "enior" in job["title"] or "cấp cao" in job["title"] \
        or "unior" in job["title"]


def draft_posting(job: Row, number: int, chance: random.Random) -> tuple[Row, Row]:
    """A posting as a recruiter might paste it, and the answer that is right by construction."""
    language, english = job["language"], job["language"] == "en"
    kinds: list[str] = []
    if number % 2:
        kinds = chance.sample(["DISCRIMINATORY", "VAGUE"] + ["CONTRADICTORY"] * _asks_for_years(job), chance.choice([1, 1, 2]))

    flaws, warnings = [], []
    for kind in kinds:
        line, about = chance.choice(_FLAWS[kind][language])
        flaws.append(line)
        message = {"DISCRIMINATORY": f"Yêu cầu về {about} không liên quan tới công việc và có thể phân biệt đối xử. Nên bỏ câu này.",
                   "VAGUE": f"Quá chung chung để đánh giá ứng viên. Nên nêu rõ {about}.",
                   "CONTRADICTORY": "Mâu thuẫn với yêu cầu số năm kinh nghiệm ở chỗ khác trong tin. Nên giữ một trong hai."}[kind]
        warnings.append({"type": kind, "message": message, "quote": line})

    must = [item["text"] for item in job["requirements"] if item["kind"] == "MUST"]
    nice = [item["text"] for item in job["requirements"] if item["kind"] == "NICE"]
    lines = must + flaws
    chance.shuffle(lines)
    bullet = chance.choice(["- ", "• ", "+ ", ""])
    heading = chance.choice(["Requirements:", "What we are looking for:", "Skills required:"] if english else ["Yêu cầu:", "Yêu cầu ứng viên:", "YÊU CẦU CÔNG VIỆC"])
    extra = chance.choice(["Nice to have:", "Bonus points:"] if english else ["Ưu tiên:", "Điểm cộng:", "Lợi thế:"])

    intro, _, rest = job["description"].partition("\n")
    duties, _, benefits = rest.rpartition("\n\n")
    wanted = [heading, *(bullet + line for line in lines), "", *([extra, *(bullet + line for line in nice), ""] if nice else [])]
    body = [wanted, [duties.strip("\n"), ""]]
    if chance.random() < 0.5:
        body.reverse()
    text = "\n".join([job["title"], intro, "", *body[0], *body[1], benefits]).strip()

    level = {"lead": "SENIOR"}.get(job["level"], job["level"].upper())
    # The answer keeps the order of the text, as a careful reader would.
    ordered = [line for line in lines if line in must]
    warnings.sort(key=lambda item: text.index(item["quote"]))
    identity = {"id": f"jd-{number:04d}", "task": "jd_structure"}
    return ({**identity, "split": "dev" if job["split"] == "holdout" else "train", "language": language, "job_id": job["job_id"],
             "title": job["title"] if chance.random() < 0.7 else None, "jd_text": text},
            {**identity, "teacher": "generator", "content": {
                "title": job["title"], "level": level,
                "requirements": [{"kind": "MUST", "text": line} for line in ordered] + [{"kind": "NICE", "text": line} for line in nice],
                "warnings": warnings}})


# ===================== Interviews =====================

_CANDIDATES = {
    "giỏi": "trả lời đúng trọng tâm, có số liệu và ví dụ cụ thể lấy từ CV, đôi chỗ thừa nhận giới hạn",
    "trung bình": "trả lời được ý chính nhưng thiếu ví dụ hoặc thiếu một vài ý quan trọng",
    "yếu": "trả lời ngắn, chung chung, có chỗ sai kiến thức cơ bản",
    "ngắt quãng": "có câu trả lời lạc đề, có câu nói \"em không biết\" hoặc xin hỏi lại",
}


def answered(stage: str) -> list[Row]:
    """The newest answer of every prompt, without those given to an older wording of it."""
    current = {row["id"]: fingerprint(row) for row in read(WORK / f"prompts_{stage}.jsonl")}
    newest = {row["id"]: row for row in read(WORK / f"answers_{stage}.jsonl")}
    return [row for row in newest.values() if "content" in row and current.get(row["id"]) == row["prompt"]]


def interviews(limit: int) -> None:
    """The teacher plays both sides once; the result is only used as a conversation history."""
    chance = random.Random(SEED + 1)
    requests = {row["id"]: row for row in read(WORK / "requests_start.jsonl")}
    prompts: list[Row] = []

    for answer in answered("start"):
        request = requests.get(answer["id"])
        if answer["task"] != "interview_plan" or request is None:
            continue
        if request["split"] != "gold" and sum(prompt["split"] != "gold" for prompt in prompts) >= limit:
            continue
        count = request["config"]["questionCount"]
        plan = {**answer["content"], "questions": [{**item, "id": f"q{index + 1}"} for index, item in enumerate(answer["content"]["questions"][:count])]}
        if len(plan["questions"]) < count:
            continue

        quality = chance.choice(list(_CANDIDATES))
        language = "tiếng Anh" if request["config"]["language"] == "EN" else "tiếng Việt"
        questions = "\n".join(f"[{item['id']}] {item['question']}" for item in plan["questions"])
        prompts.append({
            "id": request["id"].replace("plan", "sim"), "task": "interview_simulation", "split": request["split"], "plan": plan, "quality": quality,
            "system": None, "messages": [{"role": "user", "text": f"""Viết lại một buổi phỏng vấn xin việc bằng {language} giữa người phỏng vấn và ứng viên.

ỨNG VIÊN LẦN NÀY: {quality} – {_CANDIDATES[quality]}.
CÂU HỎI CHÍNH, hỏi đúng thứ tự:
{questions}

QUY TẮC:
- Người phỏng vấn mở đầu bằng lời chào và câu hỏi đầu tiên; mỗi câu chính có thể kèm tối đa {request["config"]["maxFollowUps"]} câu hỏi đào sâu.
- Người phỏng vấn và ứng viên nói luân phiên, mỗi lượt 1-5 câu như lời nói thật, không dùng Markdown.
- Ứng viên chỉ kể những gì phù hợp với CV, không lặp nguyên văn CV.
- "questionId" là mã câu hỏi chính đang được trả lời. Lượt cuối là lời cảm ơn và kết thúc của người phỏng vấn.

Chỉ trả về một JSON object: {{"turns": [{{"role": "INTERVIEWER" | "CANDIDATE", "questionId": string, "text": string}}]}}

==================== CV ====================
{request["cv_text"]}

==================== END INPUT ====================
"""}]})
    write(WORK / "prompts_interviews.jsonl", prompts)


def played(gold: bool) -> Iterator[Row]:
    """Finished interviews as requests for a report."""
    requests = {row["id"]: row for row in read(WORK / "requests_start.jsonl")}
    simulated = {row["id"]: row for row in read(WORK / "prompts_interviews.jsonl")}
    for answer in answered("interviews"):
        request = requests[answer["id"].replace("sim", "plan")]
        if (request["split"] == "gold") != gold:
            continue
        history = [turn | {"text": turn["text"].strip()} for turn in answer["content"]["turns"] if turn["text"].strip()]
        if _alternates(history):
            yield {"id": answer["id"].replace("sim", "report"), "task": "interview_report",
                   **{key: request[key] for key in ("split", "language", "cv_id", "job_id", "cv_text", "jd_text", "config")},
                   "plan": simulated[answer["id"]]["plan"], "transcript": history}


def turns(per_interview: int) -> None:
    chance = random.Random(SEED + 2)
    result = []
    for report in played(gold=False):
        stops = [0] + [index + 1 for index, turn in enumerate(report["transcript"]) if turn["role"] == "CANDIDATE"]
        for stop in sorted(chance.sample(stops, min(per_interview, len(stops)))):
            result.append(report | {"id": f"{report['id'].replace('report', 'turn')}-{stop:02d}", "task": "interview_turn", "transcript": report["transcript"][:stop]})
        result.append(report)
    write(WORK / "requests_turns.jsonl", result)


def gold(count: int) -> None:
    rows = [evaluation_request(f"gold-eval-{number:04d}", "gold", cv, job, grade) for number, (cv, job, grade) in enumerate(gold_pairs(count))]
    if (WORK / "answers_interviews.jsonl").is_file():
        rows += played(gold=True)
    else:
        print("Chưa có buổi phỏng vấn mô phỏng: lần này chỉ có các cặp CV–JD.")
    write(WORK / "requests_gold.jsonl", rows)


def _alternates(history: list[Row]) -> bool:
    roles = [turn["role"] for turn in history]
    return len(roles) >= 5 and roles[0] == "INTERVIEWER" and all(a != b for a, b in zip(roles, roles[1:]))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("stage", choices=["start", "interviews", "turns", "gold"])
    parser.add_argument("--evaluations", type=int, default=900)
    parser.add_argument("--plans", type=int, default=350)
    parser.add_argument("--postings", type=int, default=500)
    parser.add_argument("--interviews", type=int, default=250)
    parser.add_argument("--turns", type=int, default=3, help="số lượt hỏi lấy từ mỗi buổi phỏng vấn")
    parser.add_argument("--gold-pairs", type=int, default=300, help="số cặp CV–JD để người chấm")
    parser.add_argument("--gold-interviews", type=int, default=45, help="số buổi phỏng vấn để người chấm, khoảng 200 câu trả lời")
    args = parser.parse_args()
    if args.stage == "start":
        start(args.evaluations, args.plans, args.postings, args.gold_interviews)
    elif args.stage == "interviews":
        interviews(args.interviews)
    elif args.stage == "turns":
        turns(args.turns)
    else:
        gold(args.gold_pairs)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
