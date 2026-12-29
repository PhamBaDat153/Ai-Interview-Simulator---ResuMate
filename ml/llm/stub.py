"""Canned answers for tests and for running the website without a model.

Everything is derived from the CV, JD and transcript in the prompt by simple word matching, and every answer says that
it is test output. Never use it for a demo of quality or for any measurement.
"""

from __future__ import annotations

import json
import re
from typing import Any

from llm.prompts import Message, sources
from retrieval.job_store import NICE, extract_requirements
from textutil import content_words, fold, segments

LABEL = "[Dữ liệu thử, không phải mô hình thật]"
_PLAN_ITEM = re.compile(r"^[ \t-]*\[(q\d+)\](?P<body>.*?)(?=^[ \t-]*\[q\d+\]|\Z)", re.MULTILINE | re.DOTALL)
_QUESTION = re.compile(r"^\s*(?:Câu hỏi|Question): (.+)$", re.MULTILINE)
_BIASED = re.compile(r"\b(chi tuyen (?:nam|nu)|tuyen (?:nam|nu)\b|ngoai hinh|chua ket hon|doc than|(?:male|female) only|"
                     r"(?:duoi|khong qua|under) \d{2} tuoi|good[- ]looking)")
_VAGUE = re.compile(r"\b(chiu (?:duoc )?ap luc|nang dong|nhiet tinh|work under pressure|dynamic)\b")


class StubBackend:
    name = "stub"
    model = "stub"

    def generate(self, task: str, messages: list[Message], *, retry: bool = False) -> str:
        data = sources(messages)
        system = messages[0].text if messages and messages[0].role == "system" else ""
        chat = [message for message in messages if message.role != "system"]
        return json.dumps(getattr(self, "_" + task)(data, system, chat), ensure_ascii=False)

    def info(self) -> dict[str, Any]:
        return {"ready": True, "test_output": True}

    # ===================== Tasks =====================

    @staticmethod
    def _cv_jd_eval(data: dict[str, str], system: str, chat: list[Message]) -> dict[str, Any]:
        cv, jd = data.get("CV", ""), data.get("JD", "")
        strengths, weaknesses, spans = [], [], []
        total = met = 0.0

        for requirement in extract_requirements(jd)[:10]:
            weight = 0.5 if requirement.kind == NICE else 1.0
            total += weight
            quote = _sentence_with(cv, requirement.core)
            if quote:
                met += weight
                if len(strengths) < 5:
                    spans.append({"source": "CV", "text": quote, "supports": f"strengths[{len(strengths)}]"})
                    strengths.append(f"Đáp ứng yêu cầu \"{requirement.text}\"")
            elif len(weaknesses) < 6:
                if requirement.text in jd:
                    spans.append({"source": "JD", "text": requirement.text, "supports": f"weaknesses[{len(weaknesses)}]"})
                weaknesses.append(f"Chưa có bằng chứng trong CV cho yêu cầu \"{requirement.text}\"")

        score = round(100 * met / total) if total else 0
        return {"evaluationScore": score,
                "summary": f"{LABEL} CV nhắc tới {len(strengths)} yêu cầu và chưa nhắc tới {len(weaknesses)} yêu cầu trong mô tả công việc.",
                "strengths": strengths, "weaknesses": weaknesses,
                "improvements": ["Nêu kết quả cụ thể cho từng dự án", "Bổ sung ví dụ cho các yêu cầu còn thiếu, nếu bạn thật sự có kinh nghiệm"],
                "evidence_spans": spans}

    @staticmethod
    def _interview_plan(data: dict[str, str], system: str, chat: list[Message]) -> dict[str, Any]:
        count = int((re.search(r"đúng (\d+) câu", system) or [0, 5])[1])
        english = "tiếng Anh (English)" in system
        requirements = extract_requirements(data.get("JD", "")) or []
        topics = [item.core for item in requirements] or (["your last project"] if english else ["dự án gần nhất"])
        forms = (["Tell me about a time you used {}.", "What was hardest when you worked with {}?", "How would you check the quality of work on {}?"]
                 if english else
                 ["Hãy kể về một lần bạn áp dụng {}.", "Khi làm việc với {}, bạn gặp khó khăn gì lớn nhất?", "Bạn kiểm tra chất lượng công việc về {} như thế nào?"])
        level = re.search(r"Cấp độ ứng viên: ([A-Z]+)", system)
        position = re.search(r'Vị trí ứng tuyển: "([^"\n]+)"', system)
        return {
            "position": position[1] if position else _first_line(data.get("JD", ""), "Vị trí trong mô tả công việc"),
            "level": level[1] if level and level[1] in ("INTERN", "FRESHER", "JUNIOR", "MIDDLE", "SENIOR") else "JUNIOR",
            "candidateSummary": f"{LABEL} {_first_line(data.get('CV', ''), 'Chưa có thông tin.')}",
            "questions": [{"id": f"q{number + 1}", "category": ("TECHNICAL", "SITUATIONAL", "BEHAVIORAL")[number % 3],
                           "question": forms[number // len(topics) % len(forms)].format(topics[number % len(topics)]),
                           "purpose": f"{LABEL} Kiểm tra yêu cầu: {topics[number % len(topics)]}",
                           "expectedPoints": ["Bối cảnh cụ thể", "Việc bạn trực tiếp làm", "Kết quả đo được"],
                           "difficulty": ("EASY", "MEDIUM", "HARD")[min(2, number * 3 // max(count, 1))]} for number in range(count)],
        }

    @staticmethod
    def _interview_turn(data: dict[str, str], system: str, chat: list[Message]) -> dict[str, Any]:
        plan = _plan(system)
        english = "Always speak English" in system
        asked = sum(message.role == "assistant" for message in chat)
        last_note = chat[-1].text if chat and re.match(r"\[(HỆ THỐNG|SYSTEM)\]", chat[-1].text) else ""
        over = asked >= len(plan) or bool(re.search(r"giới hạn|1 phút|turn limit|1 minute", last_note))

        if over or not plan:
            return {"reply": "Thank you for your time. The interview is over." if english
                    else "Cảm ơn bạn đã dành thời gian. Buổi phỏng vấn kết thúc tại đây.",
                    "currentQuestionId": plan[min(asked, len(plan)) - 1][0] if plan and asked else "", "ended": True}
        greeting = ("Hello, this is a test interviewer. " if english else f"Chào bạn, đây là người phỏng vấn thử nghiệm {LABEL}. ") \
            if not asked else ("Thank you. " if english else "Cảm ơn bạn. ")
        return {"reply": greeting + plan[asked][1], "currentQuestionId": plan[asked][0], "ended": False}

    @staticmethod
    def _interview_report(data: dict[str, str], system: str, chat: list[Message]) -> dict[str, Any]:
        plan = _plan(data.get("PLAN", ""))
        answers = re.findall(r"^\[[\d:\-]+\] Ứng viên: (.+)$", data.get("TRANSCRIPT", ""), re.MULTILINE)
        questions, scores = [], []
        for number, (key, question) in enumerate(plan):
            answer = answers[number] if number < len(answers) else ""
            score = min(8, len(answer.split()) // 6 + 2) if answer else 0
            scores.append(score)
            questions.append({"questionId": key, "question": question,
                              "answerSummary": answer[:200] or "Ứng viên chưa trả lời câu hỏi này.", "score": score,
                              "feedback": f"{LABEL} Điểm chỉ dựa trên độ dài câu trả lời.", "missedPoints": [], "sampleAnswer": ""})
        overall = round(10 * sum(scores) / len(scores)) if scores else 0
        names = ("Kiến thức chuyên môn", "Giải quyết vấn đề", "Giao tiếp", "Mức độ phù hợp với JD", "Tính nhất quán với CV")
        return {"overallScore": overall, "verdict": "HIRE" if overall >= 70 else "LEAN_HIRE" if overall >= 50 else "NO_HIRE",
                "summary": f"{LABEL} Ứng viên trả lời {sum(score > 0 for score in scores)}/{len(plan)} câu hỏi.",
                "competencies": [{"name": name, "score": round(overall / 10), "comment": LABEL} for name in names],
                "questions": questions, "strengths": [f"{LABEL} Tham gia đầy đủ buổi phỏng vấn"],
                "improvements": ["Nêu ví dụ cụ thể kèm kết quả"],
                "unansweredQuestionIds": [item["questionId"] for item in questions if not item["score"]]}

    @staticmethod
    def _coach_turn(data: dict[str, str], system: str, chat: list[Message]) -> dict[str, Any]:
        """One attempt per question: ask, then wrap up and ask the next one."""
        turn = StubBackend._interview_turn(data, system, chat)
        waiting = len(chat) < 2 or bool(re.search(r"\[(HỆ THỐNG|SYSTEM)\]", chat[-1].text))
        card = {"goal": f"{LABEL} Bạn tự làm được phần nào.", "outline": [] if turn["ended"] else ["Bối cảnh", "Việc bạn tự làm", "Kết quả"],
                "focus": "", "starter": ""}
        return turn | {"answered": not waiting, "card": card}

    @staticmethod
    def _coach_notebook(data: dict[str, str], system: str, chat: list[Message]) -> dict[str, Any]:
        answers = re.findall(r"^Ứng viên: (.+)$", data.get("TRANSCRIPT", ""), re.MULTILINE)
        notes = []
        for number, (key, _) in enumerate(_plan(data.get("PLAN", ""))):
            answer = answers[number] if number < len(answers) else ""
            notes.append({"questionId": key, "firstAnswer": answer[:200], "improvedAnswer": answer,
                          "outline": ["Bối cảnh", "Việc bạn tự làm", "Kết quả"], "takeaway": f"{LABEL} Nêu kết quả cụ thể."})
        return {"notes": notes or [{"questionId": "", "firstAnswer": "", "improvedAnswer": "", "outline": [], "takeaway": LABEL}],
                "nextSteps": ["Nêu kết quả bằng con số"]}

    @staticmethod
    def _interview_simulation(data: dict[str, str], system: str, chat: list[Message]) -> dict[str, Any]:
        plan = [(key, text) for key, text in re.findall(r"^\[(q\d+)\] (.+)$", chat[-1].text, re.MULTILINE)]
        english = "bằng tiếng Anh" in chat[-1].text
        answer = f"{LABEL} " + ("I worked on this in my last project." if english else "Em đã làm việc này trong dự án gần nhất.")
        turns = [{"role": role, "questionId": key, "text": text} for key, question in plan for role, text in (("INTERVIEWER", question), ("CANDIDATE", answer))]
        bye = "Thank you, goodbye." if english else "Cảm ơn bạn, buổi phỏng vấn kết thúc."
        return {"turns": [*turns, {"role": "INTERVIEWER", "questionId": plan[-1][0] if plan else "", "text": bye}]}

    @staticmethod
    def _jd_structure(data: dict[str, str], system: str, chat: list[Message]) -> dict[str, Any]:
        jd = data.get("JD", "")
        title = re.search(r"TÊN VỊ TRÍ: (.+)", chat[-1].text if chat else "")
        warnings = []
        for start, end in segments(jd):
            line = jd[start:end]
            for pattern, kind, message in ((_BIASED, "DISCRIMINATORY", "Điều kiện không liên quan tới công việc, nên bỏ."),
                                           (_VAGUE, "VAGUE", "Quá chung chung để đánh giá, nên nêu tình huống cụ thể.")):
                if pattern.search(fold(line)):
                    warnings.append({"type": kind, "message": message, "quote": line})
        years = [int(value) for value in re.findall(r"(\d+)\+? (?:nam|years?)", fold(jd))]
        return {"title": title[1].strip() if title and title[1].strip() != "(chưa có)" else _first_line(jd, "Vị trí tuyển dụng"),
                "level": "SENIOR" if max(years, default=1) >= 5 else "MIDDLE" if max(years, default=1) >= 3 else "JUNIOR",
                "requirements": [{"kind": item.kind, "text": item.text} for item in extract_requirements(jd)[:20]]
                or [{"kind": "MUST", "text": _first_line(jd, "Yêu cầu")}],
                "warnings": warnings[:10]}


def _plan(text: str) -> list[tuple[str, str]]:
    items = []
    for match in _PLAN_ITEM.finditer(text):
        question = _QUESTION.search(match["body"])
        items.append((match[1], question[1].strip() if question else match["body"].strip().split("\n")[0]))
    return items


def _sentence_with(text: str, wanted: str) -> str | None:
    needed = {word for word, _, _ in content_words(wanted)}
    for start, end in segments(text):
        if needed and needed <= {word for word, _, _ in content_words(text[start:end])}:
            return text[start:end]
    return None


def _first_line(text: str, default: str) -> str:
    return next((line.strip()[:150] for line in text.split("\n") if line.strip()), default)
