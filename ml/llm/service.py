"""One guarded, validated call to the language model."""

from __future__ import annotations

import json
import re
import threading
import time
from dataclasses import dataclass, field
from typing import Any

from jsonschema import Draft202012Validator

from llm import coaching
from llm.backends import Backend, LlmError
from llm.prompts import Clean, Message, schema, sources, without_injections
from security import injection_guard
from xai.rationale_verify import verify_evidence_spans


class Busy(LlmError):
    """The queue is full. Waiting longer would only make the website time out."""


class InvalidOutput(LlmError):
    pass


@dataclass
class Generation:
    content: dict[str, Any]
    attempts: int
    injection_flags: list[injection_guard.Flag]
    # Quotes found word for word in the CV or JD, and quotes given. None when the task has no quotes.
    grounding: dict[str, int] | None
    timing_ms: float
    errors: list[str] = field(default_factory=list)


class GenerateService:
    def __init__(self, backend: Backend, queue: int = 6, parallel: int = 1, clean: Clean = injection_guard.clean):
        self.backend = backend
        self._clean = clean
        self._places = threading.BoundedSemaphore(queue + parallel)
        self._running = threading.Semaphore(parallel)

    def generate(self, task: str, system: str | None, messages: list[Message]) -> Generation:
        validator = Draft202012Validator(schema(task))
        conversation = ([Message("system", system)] if system else []) + messages
        conversation, flags = without_injections(conversation, self._clean)
        prompt = conversation
        if self.backend.name != "stub":
            prompt = {"coach_turn": coaching.with_reminder, "coach_notebook": coaching.notebook_prompt,
                      "interview_turn": coaching.interview_prompt}.get(task, list)(conversation)
        if not self._places.acquire(blocking=False):
            raise Busy("language model queue is full")

        started = time.perf_counter()
        try:
            with self._running:
                content, attempts, errors = self._valid_answer(task, prompt, validator)
        finally:
            self._places.release()

        if task in ("coach_turn", "interview_turn") and self.backend.name != "stub":
            content = coaching.without_blanks(content, conversation)
        if task == "coach_turn":
            content = coaching.without_repeating(coaching.correct(content, conversation), conversation)
            content = coaching.move_on(content, conversation)
        elif task == "interview_turn" and self.backend.name != "stub":
            content = coaching.follow_plan(content, conversation)
        elif task == "coach_notebook":
            content = coaching.only_own_words(content, conversation)
        elif task == "interview_report" and self.backend.name != "stub":
            content = coaching.consistent_report(content, conversation)
        return Generation(content, attempts, flags, _grounding(content, conversation),
                          round((time.perf_counter() - started) * 1000, 1), errors)

    def _valid_answer(self, task: str, conversation: list[Message], validator: Draft202012Validator) -> tuple[dict[str, Any], int, list[str]]:
        problems: list[str] = []

        for attempt in (1, 2):
            raw = self.backend.generate(task, conversation, retry=attempt > 1)
            content = parse_json(raw)
            if content is not None:
                failures = [f"{error.json_path}: {error.validator}" for error in validator.iter_errors(content)]
                if not failures:
                    return content, attempt, problems
                problems += failures[:5]
            else:
                problems.append("$: not a JSON object")

        raise InvalidOutput(f"{task}: " + "; ".join(problems[:5]))


def parse_json(raw: str) -> dict[str, Any] | None:
    """The JSON object in a reply, with or without a Markdown fence."""
    text = re.sub(r"^\s*```(?:json)?\s*|\s*```\s*$", "", raw)
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end < start:
        return None
    try:
        # Not strict: models like to write a real line break inside a string.
        value = json.loads(text[start:end + 1], strict=False)
    except json.JSONDecodeError:
        return None
    return value if isinstance(value, dict) else None


def _grounding(content: dict[str, Any], conversation: list[Message]) -> dict[str, int] | None:
    spans = content.get("evidence_spans")
    if spans is None:
        return None
    report = verify_evidence_spans(spans, sources(conversation))
    return {"verified": report.verified, "total": report.total}
