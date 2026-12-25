"""L1 payload: requirement coverage with the CV phrase behind it."""

from __future__ import annotations

import re
from typing import Any, Iterable

from retrieval.coverage import CoverageConfig, CoverageResult
from retrieval.job_store import Requirement
from textutil import blank, list_items, segments, words

# Shorter requirements ("Java", "Chăm sóc khách hàng") are written the same way by everybody. With these numbers none of the
# 600 synthetic CVs changes, and copying gains .32 instead of .46; four syllables would hit honest lists of skills.
COPY_WORDS = 5
COPY_SHARE = 0.75
COPIES = 2

# A phrase with fewer words only says that a skill is there; a sentence says what it was used for.
SENTENCE_WORDS = 6
SENTENCE_CHARS = 300


def coverage_payload(cv_text: str, result: CoverageResult, config: CoverageConfig) -> dict[str, Any]:
    sentences = [(start, end) for start, end in segments(cv_text) if end - start <= SENTENCE_CHARS
                 and len(words(cv_text[start:end])) >= SENTENCE_WORDS and not list_items(cv_text[start:end])]
    rows = [{
        "kind": item.requirement.kind,
        "requirement": {"text": item.requirement.text, "start": item.start, "end": item.end},
        # What the coverage was computed from, and where the CV says more about it than "Java" in a list of skills.
        "best_cv_span": _span(cv_text, item.cv_start, item.cv_end),
        "sentence": _sentence(cv_text, item.cv_start, item.cv_end, sentences),
        "coverage": round(item.coverage, 4),
        "contribution": round(item.contribution, 6),
        "missing": list(item.missing),
        # "Từ 2 năm kinh nghiệm Java": the coverage of the skill was multiplied by factor. The CV shows None when it does not say.
        "years": {"wanted": item.requirement.years, "shown": result.years, "factor": round(item.experience, 4)} if item.requirement.years else None,
    } for item in result.items]
    return {
        "coverage": rows,
        "gaps": [{"kind": row["kind"], "requirement": row["requirement"], "coverage": row["coverage"]}
                 for row in rows if row["coverage"] < config.covered],
    }


def _span(cv_text: str, start: int | None, end: int | None) -> dict[str, Any] | None:
    return None if start is None else {"text": cv_text[start:end], "start": start, "end": end}


def _sentence(cv_text: str, start: int | None, end: int | None, sentences: list[tuple[int, int]]) -> dict[str, Any] | None:
    """The longest sentence that mentions a short piece of evidence word for word."""
    if start is None or not 0 < len(words(cv_text[start:end])) < SENTENCE_WORDS:
        return None
    phrase = cv_text[start:end]
    # "Go" is a language, "go" is not.
    mention = re.compile(rf"(?<![\w+#]){re.escape(phrase)}(?![\w+#])", 0 if len(phrase) <= 3 else re.IGNORECASE)
    found = [span for span in sentences if mention.search(cv_text, *span)]
    return _span(cv_text, *max(found, key=lambda span: span[1] - span[0])) if found else None


def without_copies(cv_text: str, requirements: Iterable[Requirement]) -> tuple[str, int]:
    """Blank CV lines that only repeat the posting, and say how many requirements they repeated.

    Copying the requirements into the CV raises the matching score far more than any instruction to the AI. A repeated
    requirement is a claim without evidence, so it does not count. One repetition may be a coincidence and stays.
    Somebody who rewords the requirements still gets the points: whether a claim is true is for people to find out.
    """
    wanted = {tuple(word for word, _, _ in words(item.text)) for item in requirements}
    wanted = {phrase for phrase in wanted if len(phrase) >= COPY_WORDS}
    lines, copied = [], set()
    for start, end in segments(cv_text):
        line = [word for word, _, _ in words(cv_text[start:end])]
        repeated, inside = set(), set()
        for phrase in wanted:
            for index in range(len(line) - len(phrase) + 1):
                if tuple(line[index:index + len(phrase)]) == phrase:
                    repeated.update(range(index, index + len(phrase)))
                    inside.add(phrase)
        # A line that says more than the posting does is somebody's own.
        if repeated and len(repeated) >= COPY_SHARE * len(line):
            lines.append((start, end))
            copied |= inside
    return (blank(cv_text, lines), len(copied)) if len(copied) >= COPIES else (cv_text, 0)
