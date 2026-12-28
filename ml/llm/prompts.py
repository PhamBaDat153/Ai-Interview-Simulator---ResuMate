"""What the service knows about the website's prompts: tasks, their JSON schemas and the marked data sections.

The prompts themselves live in the website (InterviewPlanServiceImplement and friends). They mark user data like this:

    ==================== CV ====================
    ...
    ==================== END INPUT ====================
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass
from functools import lru_cache
from typing import Any, Callable, Iterable

from security import injection_guard
from settings import ROOT
from textutil import nfc

TASKS = ("cv_jd_eval", "interview_plan", "interview_turn", "interview_report", "coach_turn", "coach_notebook", "jd_structure")
# Only used to make training data (data/sft/make_requests.py); the website never asks for it.
TEACHER_TASKS = (*TASKS, "interview_simulation")

_MARKER = re.compile(r"^={10,} ?(?P<name>[^=\n]+?) ?={10,}[ \t]*$", re.MULTILINE)
_NAMES = {"CV": "CV", "JOB DESCRIPTION": "JD", "TRANSCRIPT": "TRANSCRIPT", "HỘI THOẠI": "TRANSCRIPT",
          "KẾ HOẠCH PHỎNG VẤN": "PLAN", "CÂU HỎI": "PLAN",
          "YÊU CẦU CV CHƯA THỂ HIỆN RÕ": "GAPS", "TÓM TẮT ỨNG VIÊN": "SUMMARY", "CANDIDATE SUMMARY": "SUMMARY"}
# Written by people outside the system, so instructions in them are attacks, not wishes.
UNTRUSTED = ("CV", "JD")
Clean = Callable[[str], tuple[str, list[injection_guard.Flag]]]


@dataclass(frozen=True)
class Message:
    role: str
    text: str


@dataclass(frozen=True)
class Section:
    name: str
    start: int
    end: int


@lru_cache(maxsize=None)
def schema(task: str) -> dict[str, Any]:
    if task not in TEACHER_TASKS:
        raise ValueError(f"unknown task: {task}")
    return json.loads((ROOT / "schemas" / f"{task}.json").read_text(encoding="utf-8"))


def sections(text: str) -> list[Section]:
    markers = list(_MARKER.finditer(text))
    result = []
    for marker, following in zip(markers, markers[1:] + [None]):
        name = _NAMES.get(marker.group("name").strip().upper())
        if name:
            result.append(Section(name, marker.end(), following.start() if following else len(text)))
    return result


def sources(messages: Iterable[Message]) -> dict[str, str]:
    """Data sections by name, for grounding checks and for the test backend."""
    result: dict[str, str] = {}
    for message in messages:
        for section in sections(message.text):
            result.setdefault(section.name, message.text[section.start:section.end].strip())
    return result


def shorten(messages: list[Message], count: Callable[[str], int], budget: int) -> list[Message] | None:
    """Trim the data sections step by step until the prompt fits; None when even the last step does not.

    Instructions and the answer format are never touched: losing the end of a CV costs detail, losing the rules
    costs the whole answer.
    """
    for jd_chars, cv_chars, turn_chars in ((None, None, None), (4000, 6000, 1200), (2500, 4000, 700), (1500, 2500, 400), (800, 1500, 200)):
        limits = {"JD": jd_chars, "CV": cv_chars, "TRANSCRIPT": turn_chars}
        shorter = [Message(message.role, _cut(message.text, limits)) for message in messages]
        if sum(count(message.text) + 8 for message in shorter) <= budget:
            return shorter
    return None


def _cut(text: str, limits: dict[str, int | None]) -> str:
    for section in reversed(sections(text)):
        limit = limits.get(section.name)
        if limit is None:
            continue
        body = text[section.start:section.end].strip("\n")
        if section.name == "TRANSCRIPT":
            body = "\n".join(line if len(line) <= limit else line[:limit] + " …" for line in body.split("\n"))
        elif len(body) > limit:
            body = body[:limit].rsplit("\n", 1)[0] + "\n…"
        text = f"{text[:section.start]}\n{body}\n\n{text[section.end:]}"
    return text


def without_injections(messages: list[Message], clean: Clean = injection_guard.clean) -> tuple[list[Message], list[injection_guard.Flag]]:
    """Blank sentences aimed at the AI inside CV and JD sections. Chat turns stay: a candidate may talk about anything."""
    cleaned, flags = [], []
    for message in messages:
        text = nfc(message.text)
        for section in reversed(sections(text)):
            if section.name in UNTRUSTED:
                part, found = clean(text[section.start:section.end])
                text = text[:section.start] + part + text[section.end:]
                flags += found
        cleaned.append(Message(message.role, text))
    return cleaned, flags
