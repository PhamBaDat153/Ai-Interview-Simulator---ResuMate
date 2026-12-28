"""Help for small local models that interview, coach and write the notebook. The website's prompts are written for Gemini."""

from __future__ import annotations

import re
from difflib import SequenceMatcher
from typing import Any

from llm.prompts import Message
from textutil import content_words, fold, segments

_NOTICE = re.compile(r"\[(?:HỆ THỐNG|SYSTEM)\]")
# Sent with every turn, so it does not tell the model what to do now.
_CURRENT = re.compile(r"\[(?:HỆ THỐNG|SYSTEM)\] (?:Câu đang luyện|Current question) [^\n]*")
_NEXT = re.compile(r'(?:Câu hỏi chính tiếp theo là|The next main question is) (q\d+): "(.+)"\. (?:Đặt|Set) ')
_ID = re.compile(r"\s*[(\[]q\d+[)\]]")
_PLAN_HINTS = re.compile(r"^[ \t]*(?:Mục đích|Ý chính mong đợi|Purpose|Expected points): .*\n?", re.MULTILINE)
# A turn may have several lines. It ends at the next turn, at the note about a shortened transcript or at the end of the block.
_TURN = re.compile(r"^(Người hướng dẫn|Ứng viên): (.+?)(?=\n(?:Người hướng dẫn: |Ứng viên: |\.\.\.\(|\s*=====)|\Z)", re.MULTILINE | re.DOTALL)
_QUESTIONS = re.compile(r"^- \[(q\d+)\].*\n[ \t]*(?:Câu hỏi|Question): (.+)$", re.MULTILINE)
_QUOTED = re.compile(r"['\"‘“`]([^'\"’”`]{2,60})['\"’”`]")
# How a Vietnamese syllable looks without accents. Everything else is a name or a foreign term.
_SYLLABLE = re.compile(r"(?:ngh|ng|gh|gi|kh|nh|ph|th|tr|ch|qu|[bcdghklmnprstvx])?[aeiouy]{1,3}(?:ch|ng|nh|[cmnpt])?")
# "For example, ..." is where small models start to invent.
_EXAMPLE = re.compile(r"\b(?:vi du|for example|for instance)\b")
_FROM_CANDIDATE = 0.65
# Similarity from which two replies count as the same guidance.
_SAME = 0.6
_STEPS_VI = (
    ("Mình đã ghi nhận phần đó. Người nghe còn muốn biết việc bạn làm có ích gì: trước và sau khi bạn làm, điều gì đã thay đổi?",
     "Nêu kết quả trước và sau"),
    ("Kể thêm một khó khăn sẽ cho người nghe thấy cách bạn xử lý vấn đề. Lúc làm phần này, chỗ nào khó nhất và bạn giải quyết ra sao?",
     "Kể một khó khăn và cách bạn xử lý"),
    ("Bạn đã có đủ ý. Giờ bạn thử nói lại trọn vẹn trong khoảng 4 câu nhé: việc cần làm, phần bạn làm, cách làm và kết quả?",
     "Nói lại trọn vẹn trong 4 câu"))
_STEPS_EN = (
    ("I have noted that part. The listener also wants to know why it mattered: what was different before and after your work?",
     "Give the result, before and after"),
    ("One difficulty would show how you solve problems. What was the hardest part of this work, and how did you handle it?",
     "Name one difficulty and how you handled it"),
    ("You have all the pieces now. Can you say it again in about 4 sentences: the task, your part, how you did it and the result?",
     "Say it all again in 4 sentences"))
_PRAISE = re.compile(r"^(?:(?:Rất tốt|Rất hay|Tốt lắm|Tuyệt vời|Đúng rồi|Rất thú vị|Great|Excellent|Well done|Very good)(?: (?:job|answer))?"
                     r"[!.,]\s*)+", re.IGNORECASE)
# Share of the words of a question that shows it was really asked.
_ASKED = 0.7
_ASKS_BACK = re.compile(r"\?|\b(?:goi y|khong biet|chua biet|giai thich|chua hieu|khong hieu|cau (?:sau|khac|tiep)|bo qua|"
                        r"hint|do not know|don't know|not sure|explain|next question|skip)\b")
_SHORTEST_ANSWER = 5
# Share of the words of an answer from which the improved answer counts as containing it.
_KEPT = 0.5

_RULES_VI = """[HỆ THỐNG] Nhắc lại trước khi trả lời:
- answered: true nếu tin nhắn của ứng viên có nội dung trả lời câu hỏi, dù ngắn hay chưa đủ ý.
- reply: không khen, không chấm (không viết "Rất tốt", "Tuyệt vời"), không Markdown, xưng "mình", gọi ứng viên là "bạn"."""
_GUIDE_VI = """
- Nói ngay MỘT việc cần thêm và vì sao người nghe cần nó, rồi hỏi đúng một câu về việc chính ứng viên đã làm. Không hỏi lại điều họ đã nói. Tối đa 4 câu.
- Nếu ứng viên đã nêu việc tự làm, cách làm và kết quả thì chốt: ghép lời của họ thành câu trả lời hoàn chỉnh, rồi hỏi câu hỏi chính tiếp theo và đổi currentQuestionId."""
_RULES_EN = """[SYSTEM] Reminder before you reply:
- answered: true if the candidate's message contains an attempt at the question, even a short or incomplete one.
- reply: no praise, no verdict (never "Great", "Excellent"), no Markdown."""
_GUIDE_EN = """
- Name ONE thing to add and why the listener needs it, then ask exactly one question about what the candidate did. Do not ask for what they already said. At most 4 sentences.
- If they already gave their own part, how they did it and the result, wrap up: join their words into a complete answer, then ask the next main question and change currentQuestionId."""

_NOTEBOOK = """
[HỆ THỐNG] Nhắc lại cho improvedAnswer:
- Chỉ ghép lại những câu ứng viên đã trả lời cho đúng câu hỏi đó, giữ nguyên từ của họ, bỏ "dạ", "ạ". Viết ở ngôi thứ nhất.
- Không thêm công nghệ, tên bảng, tên cột, câu lệnh, con số hay kết quả mà ứng viên không nói. Thiếu kết quả thì viết [kết quả của bạn].
- firstAnswer: gọi ứng viên là "bạn"."""


def with_reminder(messages: list[Message]) -> list[Message]:
    """Repeat the rules that small models forget right after the last message, where they weigh most."""
    last = messages[-1]
    if last.role != "user" or not any(message.role == "assistant" for message in messages):
        return messages
    english = _english(messages)
    rules, guide = (_RULES_EN, _GUIDE_EN) if english else (_RULES_VI, _GUIDE_VI)
    # A notice from the website already says what to do in this turn: hint, wrap up or say goodbye.
    note = rules if _NOTICE.search(_CURRENT.sub("", last.text)) else rules + guide
    return [*messages[:-1], Message(last.role, f"{last.text}\n\n{note}")]


def without_repeating(content: dict[str, Any], messages: list[Message]) -> dict[str, Any]:
    """Another useful step when the reply says again what the coach already said and the candidate has answered."""
    said = [message.text for message in messages if message.role == "assistant"]
    if not content["answered"] or content["ended"] or not any(
            SequenceMatcher(None, content["reply"], text, autojunk=False).ratio() > _SAME for text in said[-3:]):
        return content
    steps = _STEPS_EN if _english(messages) else _STEPS_VI
    reply, focus = next((step for step in steps if step[0] not in said[-3:]), steps[-1])
    return content | {"reply": reply, "card": content["card"] | {"focus": focus, "starter": ""}}


def notebook_prompt(messages: list[Message]) -> list[Message]:
    """Without the expected points, which small models copy into the candidate's answer."""
    return [*messages[:-1], Message(messages[-1].role, _PLAN_HINTS.sub("", messages[-1].text) + _NOTEBOOK)]


def only_own_words(content: dict[str, Any], messages: list[Message]) -> dict[str, Any]:
    """Show the real first answer, and an improved answer made only of what the candidate said."""
    text = messages[-1].text
    said, questions = " ".join(line for speaker, line in _TURN.findall(text) if speaker == "Ứng viên"), dict(_QUESTIONS.findall(text))
    answers = _answers(text, questions)
    notes = []
    for note in content["notes"]:
        given = answers.get(note["questionId"], [])
        first = given[0] if given else note["firstAnswer"].strip()
        improved = _own_sentences(note["improvedAnswer"], said, questions.get(note["questionId"], ""))
        # The first answer is the weak one; what was added later must not get lost.
        improved = _with_missing(improved, given[1:]) or _first_person(first)
        notes.append(note | {"firstAnswer": first, "improvedAnswer": improved})
    return content | {"notes": notes}


def _answers(transcript: str, questions: dict[str, str]) -> dict[str, list[str]]:
    """The candidate's attempts at each question, without requests for a hint and short replies."""
    keys, current = list(questions), 0
    found: dict[str, list[str]] = {}
    for speaker, line in _TURN.findall(transcript):
        line = " ".join(line.split())
        if speaker == "Ứng viên":
            if keys and len(line.split()) >= _SHORTEST_ANSWER and not _ASKS_BACK.search(fold(line)):
                found.setdefault(keys[current], []).append(line)
        else:
            current = next((number for number in range(current + 1, len(keys)) if _asks(line, questions[keys[number]])), current)
    return found


def _with_missing(improved: str, later: list[str]) -> str:
    """Add the later answers that the model left out, in their order and in the candidate's words."""
    shares = [len(_words(answer) & _words(improved)) / max(1, len(_words(answer))) for answer in later]
    best = shares.index(max(shares)) if shares else 0
    before = [_first_person(answer) for answer, share in zip(later[:best], shares) if share < _KEPT]
    after = [_first_person(answer) for answer, share in zip(later[best:], shares[best:]) if share < _KEPT]
    if after:
        # The result that the blank stands for follows now.
        improved = re.sub(r"\s*\[[^\]]*\]\.?\s*$", "", improved)
    return " ".join([*before, *([improved] if improved else []), *after])


def _first_person(answer: str) -> str:
    """The same words, written instead of spoken: "Dạ em làm ... ạ." becomes "Tôi làm ..."."""
    text = re.sub(r"^(?:dạ|vâng|thưa)[ ,]+(?:(?:dạ|vâng)[ ,]+)?|\s+ạ\b", "", answer.strip(), flags=re.IGNORECASE)
    text = re.sub(r"(?<!các )(?<!trẻ )(?<!những )\bem\b(?! (?:trai|gái|họ|nhỏ|bé))", "tôi", text)
    text = re.sub(r"\bEm\b(?! (?:trai|gái|họ|nhỏ|bé))", "Tôi", text)
    return text[:1].upper() + text[1:]


def without_blanks(content: dict[str, Any], messages: list[Message]) -> dict[str, Any]:
    """Drop sentences such as "My name is [your name]". While coaching, blanks are part of the guidance after the greeting."""
    if "card" in content and any(message.role == "assistant" for message in messages):
        return content
    reply = content["reply"]
    kept = " ".join(reply[start:end] for start, end in segments(reply) if not re.search(r"\[[^\]]+\]", reply[start:end]))
    return content | {"reply": kept or reply}


def _purpose(messages: list[Message], key: str) -> str:
    """What the employer wants to learn from a question, as written in the plan."""
    system = "\n".join(message.text for message in messages if message.role == "system")
    found = re.search(rf"^- \[{key}\].*\n.*\n[ \t]*(?:Mục đích|Purpose): (.+)$", system, re.MULTILINE)
    return found[1].strip() if found else ""


def _english(messages: list[Message]) -> bool:
    return any("Always speak English" in message.text for message in messages if message.role == "system")


def _own_sentences(answer: str, said: str, question: str) -> str:
    known, asked = _words(said), _words(question)
    vietnamese = fold(answer) != answer.lower()
    kept = []
    for start, end in segments(answer):
        sentence = answer[start:end]
        # Blanks such as [số liệu của bạn] are for the candidate to fill in.
        plain = re.sub(r"\[[^\]]*\]", " ", sentence)
        new = _words(plain) - asked
        strange = {word for word in new - known if any(char.isdigit() for char in word) or vietnamese and not _SYLLABLE.fullmatch(word)}
        quoted = any(_words(quote) - known - asked for quote in _QUOTED.findall(plain))
        example = _EXAMPLE.search(fold(plain)) and not _EXAMPLE.search(fold(said))
        if not strange and not quoted and not example and len(new & known) >= _FROM_CANDIDATE * len(new):
            kept.append(sentence)
    return " ".join(kept)


def _words(text: str) -> set[str]:
    return {word for word, _, _ in content_words(text)}


def correct(content: dict[str, Any], messages: list[Message]) -> dict[str, Any]:
    """The website counts attempts with `answered`; a missed answer would keep the session on one question."""
    card = content["card"]
    # An opening sentence has blanks to fill in; small models put a question here instead.
    starter = card["starter"] if re.search(r"\[|\.\.\.|…|_{2,}", card["starter"]) else ""
    reply = _PRAISE.sub("", _ID.sub("", content["reply"]).strip())
    content = content | {"reply": reply[:1].upper() + reply[1:] or content["reply"], "card": card | {"starter": starter}}
    if content["answered"] or not any(message.role == "assistant" for message in messages):
        return content
    said = _NOTICE.split(messages[-1].text)[0]
    attempt = len(said.split()) >= _SHORTEST_ANSWER and not _ASKS_BACK.search(fold(said))
    return content | {"answered": attempt}


def move_on(content: dict[str, Any], messages: list[Message]) -> dict[str, Any]:
    """When the website moves to the next question, the reply must ask it. Small models often stay with the old one."""
    announced = _NEXT.search(messages[-1].text)
    button = "Ứng viên muốn sang câu sau" in messages[-1].text or "The candidate wants to move on" in messages[-1].text
    if not announced or not (content["answered"] or button):
        return content
    key, question = announced.groups()
    if _asks(content["reply"], question):
        return content | {"currentQuestionId": key, "ended": False}

    english = announced.group().startswith("The next")
    focus = content["card"]["focus"].strip().rstrip(".")
    remember = "" if not focus else f"One thing to remember for this one: {focus}. " if english else f"Điều cần nhớ ở câu này: {focus}. "
    # The card still describes the old question; the website clears it when the question changes.
    return content | {"reply": remember + (f"Let's move to the next question. {question}" if english else f"Mình sang câu tiếp theo nhé. {question}"),
                      "currentQuestionId": key, "ended": False, "card": {"goal": _purpose(messages, key), "outline": [], "focus": "", "starter": ""}}


# ===================== Mock interview =====================

_ECHO = 0.85
_FOLLOW_UPS = re.compile(r"(?:hỏi thêm tối đa|ask up to) (\d+)")
_NOT_UNDERSTOOD = re.compile(r"\?|\b(?:nhac lai|giai thich|chua hieu|khong hieu|repeat|explain|not sure what you mean)\b")


def interview_step(messages: list[Message]) -> tuple[str, str] | None:
    """The main question to ask now because the follow-ups are used up, ("", "") to say goodbye, None to let the model decide."""
    system = "\n".join(message.text for message in messages if message.role == "system")
    questions = _QUESTIONS.findall(system)
    said = [message.text for message in messages if message.role == "assistant"]
    last = messages[-1]
    if not questions or not said or last.role != "user" or _NOTICE.search(last.text) or _NOT_UNDERSTOOD.search(fold(last.text)):
        return None

    current = follow_ups = 0
    for text in said[1:]:
        if current + 1 < len(questions) and _asks(text, questions[current + 1][1]):
            current, follow_ups = current + 1, 0
        else:
            follow_ups += 1
    limit = _FOLLOW_UPS.search(system)
    if follow_ups < (int(limit[1]) if limit else 0):
        return None
    return questions[current + 1] if current + 1 < len(questions) else ("", "")


def interview_prompt(messages: list[Message]) -> list[Message]:
    step = interview_step(messages)
    if step is None:
        return messages
    key, question = step
    if _english(messages):
        note = f'[SYSTEM] Acknowledge the answer briefly, then ask the next main question, {key}: "{question}".' if key else \
            "[SYSTEM] That was the last question. Thank the candidate, say goodbye and set ended to true."
    else:
        note = f'[HỆ THỐNG] Cảm ơn ứng viên bằng một câu ngắn, không nhắc lại lời họ, rồi hỏi câu hỏi chính tiếp theo, {key}: "{question}".' if key else \
            "[HỆ THỐNG] Đó là câu cuối. Cảm ơn, chào ứng viên và đặt ended là true."
    return [*messages[:-1], Message(messages[-1].role, f"{messages[-1].text}\n\n{note}")]


def follow_plan(content: dict[str, Any], messages: list[Message]) -> dict[str, Any]:
    """Keep the promised number of follow-ups even when the model wants to go on with the same question."""
    step, english = interview_step(messages), _english(messages)
    content = content | {"reply": _without_echo(content["reply"], messages[-1].text)}
    if step is None:
        return content
    key, question = step
    if not key:
        last = _QUESTIONS.findall("\n".join(message.text for message in messages if message.role == "system"))[-1][0]
        goodbye = content["reply"] if "?" not in content["reply"] else \
            "Thank you for your time today. That was my last question. Goodbye!" if english else \
            "Cảm ơn bạn đã dành thời gian hôm nay. Đó là câu hỏi cuối của mình. Chào bạn!"
        return {"reply": goodbye, "currentQuestionId": last, "ended": True}
    reply = content["reply"] if _asks(content["reply"], question) else \
        (f"Thank you. Let's move on. {question}" if english else f"Cảm ơn bạn. Mình sang câu tiếp theo nhé. {question}")
    return {"reply": reply, "currentQuestionId": key, "ended": False}


# ===================== Interview report =====================

# How far the overall score may be from the average of the questions.
_FREE = 5
_CANDIDATE = re.compile(r"(?<!một )(?<!các )(?<!những )(?<!nhiều )\b(ứng viên|anh ấy|chị ấy|cô ấy|anh ta|cô ta)\b", re.IGNORECASE)
_REPORT_QUESTIONS = re.compile(r"^\[(q\d+)\] ", re.MULTILINE)


def consistent_report(content: dict[str, Any], messages: list[Message]) -> dict[str, Any]:
    """An overall score and verdict that agree with the scores of the questions, and a report that speaks to the candidate."""
    scores = {item["questionId"]: item["score"] for item in content["questions"]}
    planned = set(_REPORT_QUESTIONS.findall(messages[-1].text)) or set(scores)
    overall = content["overallScore"]
    if planned:
        average = 10 * sum(scores.get(key, 0) for key in planned) / len(planned)
        overall = round(min(max(overall, average - _FREE, 0), average + _FREE, 100))
    verdict = "STRONG_HIRE" if overall >= 85 else "HIRE" if overall >= 70 else "LEAN_HIRE" if overall >= 55 else "NO_HIRE"
    return content | {
        "overallScore": overall, "verdict": verdict, "summary": _to_you(content["summary"]),
        "competencies": [item | {"comment": _to_you(item["comment"])} for item in content["competencies"]],
        "questions": [item | {"answerSummary": _to_you(item["answerSummary"]), "feedback": _to_you(item["feedback"])}
                      for item in content["questions"]],
        "strengths": [_to_you(text) for text in content["strengths"]],
        "improvements": [_to_you(text) for text in content["improvements"]]}


def _to_you(text: str) -> str:
    return _CANDIDATE.sub(lambda found: "Bạn" if found[0][0].isupper() else "bạn", text)


def _without_echo(reply: str, said: str) -> str:
    """Drop sentences that only repeat the candidate or the instruction."""
    spoken = [said[start:end] for start, end in segments(said)]
    kept = [sentence for sentence in (reply[start:end] for start, end in segments(reply))
            if "ghi nhận ngắn gọn" not in sentence.lower()
            and not any(SequenceMatcher(None, sentence, other, autojunk=False).ratio() > _ECHO for other in spoken)]
    return " ".join(kept) or reply


def _asks(text: str, question: str) -> bool:
    asked = _words(question)
    return len(asked & _words(text)) >= _ASKED * len(asked)
