"""Shared text helpers. All offsets in this package are code points of NFC text."""

from __future__ import annotations

import re
import unicodedata
from functools import lru_cache

WORD = re.compile(r"[^\W_]+(?:[+#]+|(?:[.\-/&'][^\W_]+)+[+#]*)?", re.UNICODE)
# A segment is a line or a sentence: the unit we quote back to people as evidence.
_SEGMENT_END = re.compile(r"\n+|(?<=[.!?;])[ \t]+(?=\S)|[ \t]*[•●▪◦][ \t]*")
_BULLET = re.compile(r"^[\s\-*•●▪◦+–—·]+|^\s*\d{1,2}[.)]\s+")
# "Backend: " in front of a list. A bracket belongs to its item: "PostgreSQL (JSONB, partitioning), Kafka" has two.
# "Java và Spring Boot" are two skills, "phân tích và thiết kế" is one, so words are only taken apart before a name.
_LABEL = re.compile(r"[^:,;|]{2,40}:\s+")
_SEPARATOR = re.compile(r"\([^()]*\)|(\s*[,;|·]\s*(?:(?:và|hoặc|and|or)\s+)?|\s+/\s+|\s+(?:và|hoặc|and|or)\s+(?=[A-Z0-9]))")
# Section headings say nothing about a person, yet "KINH NGHIỆM LÀM VIỆC" resembles many requirements.
_HEADINGS = frozenset(
    """kinh nghiem|kinh nghiem lam viec|kinh nghiem chuyen mon|qua trinh lam viec|du an|du an ca nhan|du an tieu bieu|hoc van|
    trinh do hoc van|qua trinh hoc tap|ky nang|ky nang chuyen mon|ky nang mem|chung chi|giai thuong|giai thuong va chung chi|
    hoat dong|hoat dong ngoai khoa|muc tieu|muc tieu nghe nghiep|gioi thieu|gioi thieu ban than|tom tat|thong tin ca nhan|
    thong tin lien he|lien he|so thich|ngoai ngu|ngon ngu|nguoi tham chieu|thong tin them|experience|work experience|
    professional experience|employment history|projects|personal projects|education|skills|technical skills|soft skills|
    certifications|certificates|awards|activities|extracurricular activities|summary|professional summary|profile|about me|
    objective|career objective|contact|personal information|interests|hobbies|languages|references""".replace("\n    ", "").split("|"))

# Function words carry no evidence, so the offline encoder ignores them.
STOPWORDS = frozenset(
    """a an and are as at be been by for from has have in into is it its of on or our that the their this to
    was were will with you your we us can able who what which
    va cac cua cho co la mot nhung trong voi tai ve theo tu den duoc khong khi nhu de do se da nay o hoac bang
    ban chung toi""".split()
)


def nfc(text: str | None) -> str:
    return unicodedata.normalize("NFC", text or "")


@lru_cache(maxsize=4096)
def _fold_char(char: str) -> str:
    if char in "đĐ":
        return "d"
    base = unicodedata.normalize("NFD", char)[0].lower()
    return base[0] if base else char


def fold(text: str) -> str:
    """Lower-case and strip accents, one output character per input character, so offsets stay valid."""
    return "".join(map(_fold_char, text))


def accented(text: str) -> bool:
    """Tells a Vietnamese phrase from an English one; names such as "Docker" have no accents in either language."""
    return fold(text) != text.lower()


def words(text: str) -> list[tuple[str, int, int]]:
    """Accent-insensitive words with their offsets in ``text``."""
    folded = fold(text)
    return [(m.group(), m.start(), m.end()) for m in WORD.finditer(folded)]


def content_words(text: str) -> list[tuple[str, int, int]]:
    return [word for word in words(text) if word[0] not in STOPWORDS]


def segments(text: str) -> list[tuple[int, int]]:
    """Offsets of every non-blank line or sentence, trimmed of spaces and bullets."""
    result = []
    start = 0

    for end, following in [(m.start(), m.end()) for m in _SEGMENT_END.finditer(text)] + [(len(text), len(text))]:
        span = trim(text, start, end)
        if span[0] < span[1]:
            result.append(span)
        start = following

    return result


def list_items(line: str) -> list[tuple[int, int]]:
    """Offsets of the items of "Backend: Java, Spring Boot, Git". Empty for an ordinary sentence."""
    label = _LABEL.match(line)
    start = label.end() if label else 0
    cuts = [match.span(1) for match in _SEPARATOR.finditer(line, start) if match.group(1)]
    items = [(first, last) for first, last in zip([start, *(end for _, end in cuts)], [*(begin for begin, _ in cuts), len(line)]) if first < last]
    sizes = [len(words(line[first:last])) for first, last in items]
    longest = 5 if len(items) > 2 else 3
    return items if len(items) > 1 and max(sizes) <= 8 and sum(sizes) <= longest * len(items) else []


def phrases(text: str) -> list[tuple[int, int]]:
    """What a CV says, piece by piece: its segments without headings, and lists taken apart.

    Encoded as one line, "Java, Spring Boot, PostgreSQL, Git" hardly shows any of its skills.
    """
    result = []
    for start, end in segments(text):
        line = text[start:end]
        if fold(line).strip(" :") not in _HEADINGS:
            result += [(start + first, start + last) for first, last in list_items(line) or [(0, len(line))]]
    return result


def trim(text: str, start: int, end: int) -> tuple[int, int]:
    piece = text[start:end]
    bullet = _BULLET.match(piece)
    start += bullet.end() if bullet else 0
    while start < end and text[start].isspace():
        start += 1
    while end > start and text[end - 1].isspace():
        end -= 1
    return start, end


def strip_bullet(line: str) -> str:
    start, end = trim(line, 0, len(line))
    return line[start:end]


def blank(text: str, spans: list[tuple[int, int]]) -> str:
    """Replace spans by spaces. Length and line breaks stay the same, so other offsets remain valid."""
    if not spans:
        return text
    chars = list(text)
    for start, end in spans:
        for index in range(max(start, 0), min(end, len(chars))):
            if chars[index] != "\n":
                chars[index] = " "
    return "".join(chars)


def mostly_vietnamese(text: str) -> bool:
    letters = [char for char in text if char.isalpha()]
    marked = sum(1 for char in letters if char in "đĐ" or len(unicodedata.normalize("NFD", char)) > 1)
    return bool(letters) and marked * 25 >= len(letters)
