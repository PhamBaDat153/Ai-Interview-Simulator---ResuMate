"""Seniority: an intern should not be sent to lead positions, however well the skills match.

The years a CV shows are read by rules. When they cannot be read, or the posting has no level, nothing is adjusted.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from datetime import date

from textutil import fold

LEVELS = ("INTERN", "FRESHER", "JUNIOR", "MIDDLE", "SENIOR")
# The website has no separate lead level.
_JOB_LEVELS = {**{name: index for index, name in enumerate(LEVELS)}, "MID": 3, "LEAD": 4}

_NUMBER = r"(?P<years>\d{1,2})(?:[.,]\d)?\+? ?(?:nam|years?|yrs)"
_STATED = [
    re.compile(rf"{_NUMBER}(?:[ \w]{{0,25}}?)? (?:kinh nghiem|experience)"),
    re.compile(rf"(?:kinh nghiem|experience)[ :\w]{{0,20}}? {_NUMBER}"),
]
_MONTH = r"(?:(?P<{0}m>\d{{1,2}})[/.\-])?(?P<{0}y>(?:19|20)\d{{2}})"
_PERIOD = re.compile(_MONTH.format("a") + r" ?(?:-|–|—|den|to) ?(?:" + _MONTH.format("b") + r"|(?P<now>nay|hien tai|present|now|current))")
# "Dưới 1 năm kinh nghiệm" asks for nothing.
_WANTED = re.compile(r"(?<!duoi )(?<!toi da )(?<!less than )(?<!under )(?<!up to )\b(\d{1,2})(?: ?[-–] ?\d{1,2})? ?\+? ?(?:nam|years?|yrs)\b")
_EXPERIENCE = re.compile(r"\b(?:kinh nghiem|experience)\b")
_STARTER = re.compile(r"\b(?:thuc tap(?: sinh)?|sinh vien nam|(?:moi|vua|sap) tot nghiep|intern(?:ship)?|fresh graduate|final[- ]year student)\b")
_NOT_WORK = re.compile(r"^\s*(?:hoc van|trinh do hoc van|education|academic|bang cap|chung chi|certificat|hoat dong|activities)", re.MULTILINE)
_WORK = re.compile(r"^\s*(?:kinh nghiem|qua trinh lam viec|work|experience|professional experience|employment|du an|projects?)", re.MULTILINE)


@dataclass(frozen=True)
class LevelFit:
    cv: str
    job: str
    years: float
    factor: float


def years_of_experience(text: str, today: date | None = None) -> float | None:
    folded = fold(text)
    stated = [int(match["years"]) for pattern in _STATED for match in pattern.finditer(folded)]
    stated = [value for value in stated if value <= 45]
    if stated:
        return float(max(stated))

    months = _worked_months(folded, today or date.today())
    if months >= 6 and not (months < 12 and _STARTER.search(folded)):
        return round(months / 12, 1)
    return 0.0 if _STARTER.search(folded) else None


def years_wanted(requirement: str) -> int:
    """2 for "Từ 2 năm kinh nghiệm Java", 0 for a requirement that does not ask for years of experience."""
    folded = fold(requirement)
    match = _WANTED.search(folded) if _EXPERIENCE.search(folded) else None
    return int(match[1]) if match else 0


def _worked_months(folded: str, today: date) -> int:
    """Months covered by the periods of the work section; overlapping jobs count once."""
    covered: set[int] = set()
    now = today.year * 12 + today.month - 1
    for match in _PERIOD.finditer(folded):
        before = folded[:match.start()]
        study = max((item.start() for item in _NOT_WORK.finditer(before)), default=-1)
        work = max((item.start() for item in _WORK.finditer(before)), default=-1)
        if study > work:
            continue
        start = int(match["ay"]) * 12 + int(match["am"] or 1) - 1
        end = now if match["now"] else int(match["by"]) * 12 + int(match["bm"] or 1) - 1
        if start <= end <= now and end - start <= 45 * 12:
            covered.update(range(start, end))
    return len(covered)


def level_of(years: float) -> int:
    return 0 if years <= 0 else 1 if years < 1 else 2 if years < 3 else 3 if years < 5 else 4


def level_fit(years: float | None, job_level: str, step: float) -> LevelFit | None:
    """Neighbouring levels fit equally well; each further level costs ``step``."""
    wanted = _JOB_LEVELS.get(job_level.upper())
    if years is None or wanted is None:
        return None
    shown = level_of(years)
    # Someone without experience fits internships and fresher jobs alike.
    distance = abs(shown - wanted) - (1 if shown == 0 and wanted > 0 else 0)
    return LevelFit(LEVELS[shown], LEVELS[wanted], years, 1.0 - step * max(0, distance - 1))
