"""Job document as sent by the website, normalised for indexing."""

from __future__ import annotations

import hashlib
import json
import re
from dataclasses import dataclass
from datetime import datetime, time, timezone
from functools import cached_property
from pathlib import Path
from typing import Any, Iterable

from retrieval.level import years_wanted
from textutil import fold, list_items, mostly_vietnamese, nfc, strip_bullet

MUST = "MUST"
NICE = "NICE"
MAX_REQUIREMENTS = 30
MAX_REQUIREMENT_CHARS = 300

_NICE_CUE = re.compile(
    r"\b(uu tien|loi the|diem cong|khong bat buoc|nice[ -]to[ -]have|is a plus|a plus\b|preferred|bonus|advantage)")
_REQUIREMENT_CUE = re.compile(
    r"\b(yeu cau|kinh nghiem|thanh thao|nam vung|hieu biet|kien thuc|ky nang|kha nang|tot nghiep|su dung|bang cap|chung chi|"
    r"experience|knowledge|proficien|familiar|skill|ability|degree|understanding|hands-on|certif|fluent|years?)\b")

# Wording around the actual skill: "Tối thiểu 2 năm kinh nghiệm về", "Hands-on experience with", "... is a plus".
# Matched with accents as well as without: "Tổ chức" and "Vẽ" must not lose their first word to "to" and "về".
def _either(phrases: str) -> str:
    items = [item.strip() for item in phrases.split("|")]
    return "|".join(dict.fromkeys(form for item in items for form in (item, fold(item))))


_YEARS = (rf"(?:(?:{_either('tối thiểu|ít nhất|trên|từ')}|at least|minimum(?: of)?|over|more than) )?"
          rf"\d+(?: ?[-–] ?\d+)?\+? (?:{_either('năm')}|years?)(?: (?:{_either('trở lên')})| of)?")
_LEAD = re.compile(
    rf"(?:{_YEARS}|"
    + _either("ưu tiên|yêu cầu|ứng viên|đã từng|đã|phải|cần|có|biết|hiểu biết|hiểu|từng|kinh nghiệm|kiến thức|kỹ năng|khả năng|"
              "thành thạo|nắm vững|nắm rõ|am hiểu|sử dụng|làm việc|thực tế|cơ bản|chuyên sâu|vững|với|về|trong|của")
    + r"|tốt(?! nghiệp)|tot(?! nghiep)|to(?! chuc)|"
    r"proven|strong|solid|good|deep|working|basic|excellent|extensive|hands-on|practical|professional|relevant|demonstrated|"
    r"experienced?|knowledge|understanding|proficiency|proficient|familiarity|familiar|expertise|background|command|ability|skilled|"
    r"fluent|comfortable|in|with|of|using|an?|the)(?=[ :,]|$)[ :,]*")
_ADVANTAGE = (rf"[ ,]*\(?(?:(?:{_either('là một lợi thế|là lợi thế|là một điểm cộng|là điểm cộng|ưu tiên')})|"
              r"is a (?:big |strong )?(?:plus|advantage)|(?:is |are )?preferred|nice to have)\)?")
# "Java hoặc ngôn ngữ tương đương" asks for Java or something without a name.
_SIMILAR = (rf"[ ,]*(?: (?:{_either('hoặc|và')}|or|and) (?:[^,;/]{{0,25}} )?|, ?|/ ?)"
            rf"(?:(?:{_either('tương đương|tương tự|liên quan|khác')})|equivalents?|similar(?: \w+)?|others?|related(?: \w+)?|v\.?v|etc)\.*")
_TAIL = re.compile(rf"(?:{_SIMILAR}(?:{_ADVANTAGE})?|{_ADVANTAGE})[ .]*$")

_EITHER = re.compile(r"\b(hoac|or|mot trong|one of|any of|it nhat mot|at least one)\b")

# Section headings of a job description, matched on accent-free text.
_HEADINGS = [
    (NICE, r"(cac )?(yeu cau |ky nang )?(uu tien|diem cong|loi the)|nice[ -]to[ -]haves?|preferred( qualifications| skills)?|"
           r"bonus( points)?|pluses"),
    (MUST, r"(cac )?(yeu cau|tieu chuan|dieu kien)( (cong viec|ung vien|bat buoc|chuyen mon|ky nang|khac|tuyen dung))*|"
           r"ky nang( (can co|bat buoc|chuyen mon))*|(job |key |minimum |basic )?(requirements?|qualifications?)|must[ -]haves?|"
           r"(required )?skills( required| and experience)?|what (we are|we're) looking for|what you('ll| will)? (need|bring)|"
           r"who you are|about you|bat buoc"),
    ("OTHER", r"mo ta( cong viec)?|(cac )?(trach nhiem|nhiem vu)( (chinh|cong viec))*|cong viec( cu the)?|"
              r"(key |main )?responsibilities|what you('ll| will) do|job description|the role|"
              r"(quyen loi|phuc loi|che do|dai ngo|muc luong|luong|thu nhap)( .{0,30})?|benefits?|perks|what we offer|"
              r"(ve |gioi thieu )(chung toi|cong ty)|about( us| the company| the team)?|cach (thuc )?ung tuyen|how to apply|"
              r"(thoi gian|dia diem)( lam viec)?|lien he|contact|ho so( .{0,30})?"),
]
_HEADING_PATTERNS = [(kind, re.compile(rf"^(?:{pattern})\s*(?P<colon>:|$)")) for kind, pattern in _HEADINGS]


@dataclass(frozen=True)
class Requirement:
    kind: str
    text: str

    @property
    def core(self) -> str:
        """The skill itself. The wording around it matches almost any CV sentence and only blurs the comparison."""
        lower = "".join(char.lower()[0] for char in self.text)
        tail = _TAIL.search(lower)
        start, end = 0, tail.start() if tail else len(lower)
        while match := _LEAD.match(lower, start, end):
            start = match.end()
        core = self.text[start:end].strip(" .:;,-–")
        return core if len(core) > 1 or core.isalnum() else self.text

    @cached_property
    def parts(self) -> tuple[str, ...]:
        """The skills of "Java, Spring Boot và Git". A CV may show each of them in a different place."""
        core = self.core
        return tuple(core[start:end] for start, end in list_items(core)) or (core,)

    @cached_property
    def either(self) -> bool:
        """One part is enough: "MySQL hoặc PostgreSQL"."""
        return len(self.parts) > 1 and bool(_EITHER.search(fold(self.text)))

    @cached_property
    def years(self) -> int:
        """Years of experience it asks for, or 0."""
        return years_wanted(self.text)


@dataclass(frozen=True)
class Job:
    job_id: str
    title: str
    company: str
    location: str
    level: str
    language: str
    salary_min: float | None
    salary_max: float | None
    description: str
    requirements: tuple[Requirement, ...]
    source: str
    url: str | None
    is_active: bool
    expires_at: datetime | None
    # Kept exactly as sent: the website compares a checksum of these strings.
    updated_at: str

    @classmethod
    def from_dict(cls, raw: dict[str, Any]) -> "Job":
        job_id = str(raw.get("job_id") or "").strip()
        if not job_id:
            raise ValueError("job_id is required")

        description = nfc(raw.get("description")).replace("\r\n", "\n").strip()
        requirements = parse_requirements(raw.get("requirements")) or extract_requirements(description)

        return cls(
            job_id=job_id,
            title=nfc(raw.get("title")).strip(),
            company=nfc(raw.get("company")).strip(),
            location=nfc(raw.get("location")).strip(),
            level=str(raw.get("level") or "").upper(),
            language=str(raw.get("language") or "").lower(),
            salary_min=_number(raw.get("salary_min")),
            salary_max=_number(raw.get("salary_max")),
            description=description,
            # MUST first: long postings are truncated and the end is lost first.
            requirements=tuple(sorted(requirements, key=lambda item: item.kind != MUST)),
            source=str(raw.get("source") or "").lower(),
            url=raw.get("url"),
            is_active=bool(raw.get("is_active", True)),
            expires_at=parse_time(raw.get("expires_at")),
            updated_at=str(raw.get("updated_at") or ""),
        )

    def to_dict(self) -> dict[str, Any]:
        return {
            "job_id": self.job_id, "title": self.title, "company": self.company, "location": self.location,
            "level": self.level, "language": self.language, "salary_min": self.salary_min, "salary_max": self.salary_max,
            "description": self.description,
            "requirements": [{"kind": item.kind, "text": item.text} for item in self.requirements],
            "source": self.source, "url": self.url, "is_active": self.is_active,
            "expires_at": self.expires_at.isoformat() if self.expires_at else None, "updated_at": self.updated_at,
        }

    @property
    def text(self) -> str:
        lines = [self.title, *(item.text for item in self.requirements), self.description]
        return "\n".join(line for line in lines if line)

    @cached_property
    def vietnamese(self) -> bool:
        return mostly_vietnamese(self.text)

    @property
    def query(self) -> str:
        """The posting as a question to the cross-encoder, which was trained on short questions and longer passages."""
        wanted = [item.core for item in self.requirements if item.kind == MUST] or [item.core for item in self.requirements]
        return f"{self.title}: {', '.join(wanted)}" if wanted else f"{self.title}\n{self.description[:300]}"

    @property
    def content_hash(self) -> str:
        parts = [self.title, self.description, *(f"{item.kind}|{item.text}" for item in self.requirements)]
        return hashlib.sha256("\x00".join(parts).encode()).hexdigest()

    def active(self, now: datetime | None = None) -> bool:
        return self.is_active and (self.expires_at is None or self.expires_at > (now or datetime.now(timezone.utc)))


def parse_time(value: Any) -> datetime | None:
    if not value:
        return None
    text = str(value).strip()
    if len(text) == 10:
        # A bare date means "until the end of that day".
        return datetime.combine(datetime.fromisoformat(text).date(), time.max, timezone.utc)
    parsed = datetime.fromisoformat(text.replace("Z", "+00:00"))
    return parsed if parsed.tzinfo else parsed.replace(tzinfo=timezone.utc)


def _number(value: Any) -> float | None:
    return None if value is None or value == "" else float(value)


def parse_requirements(raw: Any) -> list[Requirement]:
    """Accepts [{kind, text}], a list of strings, or one string."""
    if not raw:
        return []
    if isinstance(raw, str):
        lines = [line for line in re.split(r"[\n;•●▪]+", nfc(raw)) if line.strip()]
        return _clean([Requirement(_kind(piece), piece) for line in lines for piece in split_list(line)])

    items = []
    for item in raw:
        if isinstance(item, dict):
            text = nfc(str(item.get("text") or ""))
            items.append(Requirement(NICE if str(item.get("kind") or "").upper() == NICE else MUST, text))
        else:
            items.append(Requirement(_kind(str(item)), nfc(str(item))))
    return _clean(items)


def extract_requirements(description: str) -> list[Requirement]:
    """Find requirement lines in a free-form job description."""
    if not description.strip():
        return []

    section: str | None = None
    found: list[Requirement] = []
    others: list[str] = []

    for raw_line in description.split("\n"):
        line = strip_bullet(raw_line)
        if not line:
            continue

        heading, rest = _heading(line)
        if heading:
            section, line = heading, rest
            if not line:
                continue

        if section in (MUST, NICE):
            for piece in split_list(line):
                found.append(Requirement(NICE if section == NICE else _kind(piece), piece))
        elif section is None:
            others.extend(re.split(r"(?<=[.!?;])\s+", line))

    if not found:
        cued = [line for line in others if _REQUIREMENT_CUE.search(fold(line))]
        found = [Requirement(_kind(piece), piece) for line in cued or others for piece in split_list(line)]

    return _clean(found)


def split_list(line: str) -> list[str]:
    """Split "Java, Spring Boot, SQL" into items but keep normal sentences whole."""
    pieces = [piece.strip() for piece in re.split(r",(?![^()]*\))", line) if piece.strip()]
    if len(pieces) >= 3 and all(len(piece.split()) <= 4 for piece in pieces):
        return pieces
    return [line.strip()]


def _heading(line: str) -> tuple[str | None, str]:
    folded = fold(line)
    for kind, pattern in _HEADING_PATTERNS:
        match = pattern.match(folded)
        if match and (match.group("colon") or len(line.split()) <= 6):
            return kind, line[match.end():].strip()
    return None, line


def _kind(text: str) -> str:
    return NICE if _NICE_CUE.search(fold(text)) else MUST


def _clean(items: Iterable[Requirement]) -> list[Requirement]:
    result: dict[str, Requirement] = {}
    for item in items:
        text = " ".join(strip_bullet(item.text).split())[:MAX_REQUIREMENT_CHARS].rstrip(" .;,")
        if text and fold(text) not in result:
            result[fold(text)] = Requirement(item.kind, text)
    return list(result.values())[:MAX_REQUIREMENTS]


def checksum(jobs: Iterable[Job]) -> str:
    """Same formula as JobIndexService.checksum on the website."""
    lines = "\n".join(sorted(f"{job.job_id}|{job.updated_at}" for job in jobs))
    return hashlib.sha256(lines.encode()).hexdigest()[:16]


def read_jobs(path: Path | str) -> list[Job]:
    """Read a .jsonl file or a .json array."""
    text = Path(path).read_text(encoding="utf-8")
    rows = json.loads(text) if text.lstrip().startswith("[") else [json.loads(line) for line in text.splitlines() if line.strip()]
    return [Job.from_dict(row) for row in rows]
