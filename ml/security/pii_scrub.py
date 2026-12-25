"""Hide personal data in CVs, contact data in job postings.

That includes what nobody may be judged by, such as gender, family or religion: neither the models nor a company that
screens applications get to see it.

Rules, not a model: they run everywhere, their misses can be reproduced, and email, phone and ID formats are
exactly what rules are good at. Names and addresses are found through labels, position and Vietnamese surnames.

Guarantees the website relies on:
- the number of line breaks never changes;
- the original value is never returned, only the placeholder and counts per type;
- text that is already scrubbed stays the same.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Iterator

from textutil import fold, nfc

CV_ONLY = frozenset({"NAME", "ADDRESS", "DATE_OF_BIRTH", "URL", "PRIVATE"})
PLACEHOLDER = re.compile(r"\[(?:EMAIL|PHONE|ID_NUMBER|URL|ADDRESS|DATE_OF_BIRTH|NAME|PRIVATE)_\d+\]")

# ===================== Formats =====================

_EMAIL = re.compile(
    r"[A-Za-z0-9][A-Za-z0-9._%+\-]*[ \t]?(?:@|\((?:at|a còng)\)|\[(?:at|a còng)\])[ \t]?[A-Za-z0-9\-]+"
    r"(?:[ \t]?(?:\.|\((?:dot|chấm)\)|\[(?:dot|chấm)\])[ \t]?[A-Za-z0-9\-]+)+", re.IGNORECASE)
_GAP = r"[ \t.\-()]{0,3}"
# Mobile numbers have 9 digits after the prefix, landlines have 10 (2xx area codes).
_PHONE = re.compile(
    rf"(?<![\d.,/])(?:(?:\(?\+?84\)?|0){_GAP}[35789](?:{_GAP}\d){{8}}|(?:\(?\+?84\)?|\(?0){_GAP}2(?:{_GAP}\d){{9}}"
    rf"|(?:1800|1900)(?:{_GAP}\d){{4,6}}|\+(?!84)\d{{1,3}}(?:{_GAP}\d){{7,12}})(?![\d/]|[.,]\d)")
_ID_LABEL = re.compile(
    r"(?:cccd|cmnd|cmt|can cuoc(?: cong dan)?|chung minh(?: nhan dan| thu)?|ho chieu|passport|citizen id|national id|"
    r"id (?:number|no|card)|so dinh danh|ma so thue(?: ca nhan)?|mst|tax code|so bhxh|bao hiem xa hoi)"
    r"[^\n\d]{0,25}?(?P<value>[a-z]?\d(?:[ .\-]?\d){6,12})")
_ID_PLAIN = re.compile(r"(?<![\d.,\-/])0\d{11}(?![\d.,\-/]\d|\d)")
_URL = re.compile(
    r"(?:https?://|www\.)[^\s<>\"')\]]+|(?<![\w@.])(?:[\w\-]+\.)*(?:linkedin\.com|github\.com|gitlab\.com|github\.io|"
    r"facebook\.com|fb\.com|instagram\.com|behance\.net|dribbble\.com|zalo\.me|t\.me|topcv\.vn|vercel\.app|netlify\.app)"
    r"(?:/[^\s<>\"')\]]*)?", re.IGNORECASE)

_DATE = r"\d{1,2}[ \t]*[/.\-][ \t]*\d{1,2}[ \t]*[/.\-][ \t]*(?:19|20)\d{2}|(?:19|20)\d{2}-\d{2}-\d{2}"
_BIRTH_LABEL = re.compile(
    r"(?:ngay(?:,? thang,? nam)? sinh|sinh ngay|nam sinh|sinh nam|(?:date|year) of birth|birth ?(?:date|day|year)|d\.?o\.?b\.?|born(?: on| in)?)"
    r"[ \t]*[:\-–]?[ \t]*(?P<value>" + _DATE + r"|(?:ngay )?\d{1,2} thang \d{1,2},? nam (?:19|20)\d{2}"
    r"|(?:\d{1,2}(?:st|nd|rd|th)? )?[a-z]{3,9}\.? (?:\d{1,2}(?:st|nd|rd|th)?,? )?(?:19|20)\d{2}|(?:19|20)\d{2})")
_BIRTH_HEADER = re.compile(rf"(?<![\d/\-])(?:{_DATE})(?![\d/\-])")

# ===================== Gender, family, religion and the like =====================

_PRIVATE = (r"gioi tinh|gender|sex|(?:tinh trang )?hon nhan|marital status|dan toc|ethnicity|ton giao|religion|que quan|nguyen quan|hometown|"
            r"noi sinh|place of birth|birthplace|tinh trang suc khoe|health (?:status|condition)")
_BODY = r"chieu cao|can nang|height|weight|tuoi|age"
# Several fields often share a line: "Giới tính: Nữ  Ngày sinh: ...", "Nam, SĐT: ...".
_NEXT_FIELD = (rf"(?:{_PRIVATE}|{_BODY}|ngay sinh|nam sinh|sinh ngay|date of birth|dob|(?:so )?dien thoai|sdt|phone|mobile|tel|e?-?mail|dia chi|address|"
               r"cccd|cmnd|quoc tich|nationality|facebook|linkedin|zalo|website|skype)[ \t]*:")
_PRIVATE_VALUE = (rf"(?:(?:{_PRIVATE})[ \t]*:[ \t]*|(?:{_BODY})[ \t]*:[ \t]*(?=\d))"
                  rf"(?P<value>[^\s|•·;][^\n\t|•·;]*?)(?=[ \t]*(?:$|[\n\t|•·;]|[ ]{{2}}|[,.]?[ ]?{_NEXT_FIELD}))")
_PRIVATE_LABEL = re.compile(r"(?:^|(?<=[|•·,;\t]))[ \t]*(?:[\-*+] )?" + _PRIVATE_VALUE, re.MULTILINE)
_PRIVATE_IN_HEADER = re.compile(r"(?<![\w\-])" + _PRIVATE_VALUE, re.MULTILINE)
# Templates with icons instead of labels leave a bare "Nam" or "Độc thân" next to the phone number.
_PRIVATE_PLAIN = re.compile(
    r"(?:^|(?<=[|•·,;\t])|(?<= [\-–] ))[ \t]*(?P<value>nam|nu|male|female|doc than|single|married|(?:chua|da) (?:ket hon|lap gia dinh|co gia dinh)|"
    r"\d{2} (?:tuoi|years old))[ \t]*(?=$|[\n|•·,;\t]|[\-–] )", re.MULTILINE)

# ===================== Addresses =====================

_ADDRESS_LABEL = re.compile(
    r"(?:^|(?<=[|•·,;\t]))[ \t]*(?:dia chi(?: (?:lien he|thuong tru|tam tru|hien tai|nha))?|noi o(?: hien tai)?|cho o(?: hien tai)?|"
    r"(?:dia chi )?thuong tru|ho khau(?: thuong tru)?|tam tru|(?:home |current |permanent |mailing )?address)"
    r"[ \t]*[:\-–][ \t]*(?P<value>[^\n|•·]+)", re.MULTILINE)
_UNIT = r"(?:duong|pho|ngo|ngach|hem|kiet|phuong|xa|quan|huyen|thon|to dan pho|khu pho|kdt|chung cu|toa(?: nha)?|street|st\.|ward|district|alley|lane|road)"
_ADDRESS_PLAIN = re.compile(
    rf"(?:so (?:nha )?)?\d{{1,4}}[a-z]?(?:/\d{{1,4}}[a-z]?){{0,3}},? (?:{_UNIT}) [^\n|•·;]{{2,80}}"
    rf"|\d{{1,4}}[a-z]?(?:/\d{{1,4}}[a-z]?){{0,3}} [^\n|•·;,\d]{{3,40}}, ?(?:{_UNIT}|p\.|q\.)[^\n|•·;]{{1,60}}")
# The city is not identifying and is useful for matching, so it stays readable.
_CITY = re.compile(
    r"(?:,|-|–|^)[ \t]*(?:tp\.?|thanh pho|tinh)?[ \t]*(?P<city>ha noi|hn|ho chi minh|hcm|tphcm|sai gon|da nang|hai phong|can tho|hue|"
    r"thua thien hue|nha trang|khanh hoa|da lat|lam dong|vung tau|ba ria ?- ?vung tau|bien hoa|dong nai|binh duong|bac ninh|bac giang|"
    r"hai duong|hung yen|nam dinh|thai binh|ninh binh|thanh hoa|nghe an|vinh|ha tinh|quang binh|quang tri|quang nam|quang ngai|"
    r"quang ninh|binh dinh|quy nhon|phu yen|gia lai|dak lak|dak nong|kon tum|binh phuoc|tay ninh|long an|tien giang|ben tre|tra vinh|"
    r"vinh long|dong thap|an giang|kien giang|hau giang|soc trang|bac lieu|ca mau|thai nguyen|phu tho|vinh phuc|yen bai|lao cai|"
    r"son la|dien bien|lai chau|hoa binh|ha giang|cao bang|lang son|tuyen quang|bac kan|ha nam|ninh thuan|binh thuan)"
    r"(?:[ \t]*(?:city|city center|, ?(?:viet ?nam|vn)))?[ \t.]*$")

# ===================== Names =====================

_SURNAMES = frozenset(
    """nguyen tran le pham hoang huynh phan vu vo dang bui do ho ngo duong ly dinh dao doan trinh truong luong mai to
    ta ha cao chau lam thai luu tang trieu tong nghiem kieu quach vuong phung diep la quan bach giang khuc
    khong lai lo luc mac nong ong phi sam tieu ton thach vi vien an au bang chu cu cung dam dau dieu han kim lieu
    ma nghe ngac ninh nhan on thi thieu tu ung van""".split())
_HONORIFIC = r"(?:(?:mr|mrs|ms|miss|dr|prof|anh|chi|ong|ba|co|thay|ts|ths|pgs|gs|bs|ks)\.?[ \t]+)*"
_NAME_LABEL = re.compile(
    r"(?:^|(?<=[|•·,;\t]))[ \t]*(?:ho (?:va|&) ten|ho ten|ten(?: day du| ung vien)?|ung vien|full ?name|candidate(?: name)?|name)"
    r"[ \t]*[:\-–][ \t]*(?P<value>[^\n\t|•·,;:()\d]{3,45})", re.MULTILINE)
_REFERENCE_LABEL = re.compile(
    r"(?:^|(?<=[|•·,;\t]))[ \t]*(?:nguoi tham chieu|tham chieu|reference|referee|quan ly truc tiep|line manager|reported to|bao cao cho)"
    r"[ \t]*[:\-–][ \t]*" + _HONORIFIC + r"(?P<value>[^\n\t|•·,;:()\-–\d]{3,45})", re.MULTILINE)
_NOT_A_NAME = re.compile(
    r"\b(cv|resume|curriculum|vitae|ho so|thong tin|muc tieu|kinh nghiem|hoc van|ky nang|du an|developer|engineer|manager|"
    r"lap trinh|ky su|nhan vien|chuyen vien|thuc tap|intern|designer|analyst|tester|ke toan|marketing|sales|leader|truong nhom|"
    r"giam doc|backend|frontend|fullstack|mobile|data|summary|profile|objective|contact|lien he|education|experience|skills?|"
    r"university|dai hoc|cao dang|hoc vien|cong ty|company|senior|junior|fresher|java|python|react|viet nam|quan tri|kinh doanh|"
    r"truong phong|pho phong|giao vien|tai chinh|ngan hang|cong nghe|phan mem|he thong|thiet ke|tieng|ke hoach|nhan su|"
    r"software|product|project|business|assistant|specialist|consultant|architect|portfolio|executive|officer|operations?|"
    r"supervisor|coordinator|associate|trainee|director|representative|administrator|technician|accountant|teacher|nurse|"
    r"hr|department|tro ly|giam sat|dieu phoi|cong tac vien|dai dien|tu van vien|"
    # Names of skills with several capitalised words: "Spring Boot", "Machine Learning", "Google Ads".
    r"spring|boot|machine|learning|power bi|google|facebook|microsoft|adobe|photoshop|office|excel|native|node|unit|test(?:ing)?|"
    r"api|cloud|web|server|sql|services?|management|analysis|design|english|communication|teamwork)\b")
_TITLE = re.compile(r"\b(?:cv|resume|curriculum vitae|ho so)\b")
_NAME_WORD = re.compile(r"[^\W\d_]+(?:['’.\-][^\W\d_]+)*\.?")
_REFERENCE_HEADING = re.compile(r"^[ \t]*(?:nguoi|thong tin)? ?(?:tham chieu|references?|referees?)\b[^\n]{0,30}$", re.MULTILINE)
_HEADER_LINES = 6
_LABEL_LINES = 15
_REFERENCE_LINES = 8
_EMPLOYMENT = re.compile(r"\b(?:nay|hien tai|present|now)\b|[-–—]|\bden\b|\bto\b|\btu\b|\bfrom\b")


@dataclass(frozen=True)
class Found:
    type: str
    start: int
    end: int


@dataclass(frozen=True)
class ScrubResult:
    text: str
    counts: dict[str, int]
    # For evaluation only: spans in the NFC input. Never sent over the API.
    found: tuple[Found, ...] = ()

    @property
    def pii_scrubbed(self) -> bool:
        return bool(self.counts)


def scrub(text: str, kind: str = "CV") -> ScrubResult:
    original = nfc(text)
    folded = fold(original)
    protected = [match.span() for match in PLACEHOLDER.finditer(original)]
    found: list[Found] = []

    for item in _detect(original, folded):
        if kind.upper() != "CV" and item.type in CV_ONLY:
            continue
        if any(item.start < end and start < item.end for start, end in protected):
            continue
        protected.append((item.start, item.end))
        found.append(item)

    found.sort(key=lambda item: item.start)
    numbers: dict[str, dict[str, int]] = {}
    pieces, cursor = [], 0

    for item in found:
        # The same value always gets the same number, so "[PHONE_1]" twice means one phone.
        key = re.sub(r"[\s.\-()]+", "", folded[item.start:item.end])
        number = numbers.setdefault(item.type, {}).setdefault(key, len(numbers[item.type]) + 1)
        pieces += [original[cursor:item.start], f"[{item.type}_{number}]"]
        cursor = item.end

    return ScrubResult("".join(pieces) + original[cursor:], {name: len(values) for name, values in sorted(numbers.items())},
                       tuple(found))


def _detect(text: str, folded: str) -> Iterator[Found]:
    """Most specific first: later, broader rules cannot claim characters that are already taken."""
    for match in _EMAIL.finditer(text):
        yield Found("EMAIL", *match.span())
    for match in _URL.finditer(text):
        yield Found("URL", match.start(), match.start() + len(match.group().rstrip(".,;")))
    for match in _ID_LABEL.finditer(folded):
        yield Found("ID_NUMBER", *match.span("value"))
    for match in _BIRTH_LABEL.finditer(folded):
        yield Found("DATE_OF_BIRTH", *match.span("value"))
    for pattern, limit in ((_PRIVATE_LABEL, len(text)), (_PRIVATE_IN_HEADER, _line_offset(text, _LABEL_LINES)), (_PRIVATE_PLAIN, _line_offset(text, 12))):
        for match in pattern.finditer(folded, 0, limit):
            yield Found("PRIVATE", *match.span("value"))
    for match in _PHONE.finditer(text):
        start = match.start()
        yield Found("PHONE", start, match.end())
    for match in _ID_PLAIN.finditer(text):
        yield Found("ID_NUMBER", *match.span())

    header_end = _line_offset(text, 12)
    for match in _BIRTH_HEADER.finditer(text, 0, header_end):
        line_start, line_end = text.rfind("\n", 0, match.start()) + 1, text.find("\n", match.end())
        around = folded[line_start:match.start()] + " " + folded[match.end():line_end if line_end >= 0 else len(text)]
        year = int(re.search(r"(?:19|20)\d{2}", match.group()).group())
        if 1950 <= year <= 2012 and not _EMPLOYMENT.search(around):
            yield Found("DATE_OF_BIRTH", *match.span())

    yield from _addresses(folded)
    yield from _names(text, folded)


def _addresses(folded: str) -> Iterator[Found]:
    for pattern, group in ((_ADDRESS_LABEL, "value"), (_ADDRESS_PLAIN, 0)):
        for match in pattern.finditer(folded):
            start, end = match.span(group)
            value = folded[start:end].rstrip(" \t.,;")
            end = start + len(value)
            city = _CITY.search(value)
            if city:
                end = start + len(value[:city.start()].rstrip(" \t,-–"))
            if end - start >= 3:
                yield Found("ADDRESS", start, end)


def _names(text: str, folded: str) -> Iterator[Found]:
    names: list[tuple[int, int]] = []

    # "Name:" further down usually labels a project, not a person.
    for pattern, limit in ((_NAME_LABEL, _line_offset(text, _LABEL_LINES)), (_REFERENCE_LABEL, len(text))):
        for match in pattern.finditer(folded, 0, limit):
            names.append(_name_span(text, folded, *match.span("value"), labelled=True))

    names += _names_in_lines(text, folded, 0, _HEADER_LINES, first_line_is_name=True)
    for heading in _REFERENCE_HEADING.finditer(folded):
        names += _names_in_lines(text, folded, heading.end() + 1, _REFERENCE_LINES)

    for start, end in filter(None, names):
        yield Found("NAME", start, end)
        # The same name again in a footer, a signature or an employer's note.
        for match in re.finditer(rf"(?<!\w){re.escape(folded[start:end])}(?!\w)", folded):
            yield Found("NAME", *match.span())


def _names_in_lines(text: str, folded: str, offset: int, count: int, first_line_is_name: bool = False) -> list:
    """Names without a label: 2-5 capitalised words that start or end with a Vietnamese surname."""
    names = []
    for line in text[offset:].split("\n")[:count]:
        # "Kỹ năng: Java, Spring Boot" is a labelled list; "CV: John Smith" is still a name.
        label = re.match(r"[^:]*(?=:)", fold(line))
        anybody = first_line_is_name and (label is None or bool(_TITLE.search(label.group())))
        for piece in re.finditer(r"[^|•·,;:\t–\-()]+", line):
            title = re.match(r"\s*" + _HONORIFIC, fold(piece.group()))
            span = _name_span(text, folded, offset + piece.start() + title.end(), offset + piece.end(), need_surname=not anybody)
            if span:
                names.append(span)
                break
        # A CV opens with the name, or with a title such as "Curriculum Vitae".
        first_line_is_name = first_line_is_name and not names and (not line.strip() or bool(_NOT_A_NAME.search(fold(line))))
        offset += len(line) + 1
    return names


def _name_span(text: str, folded: str, start: int, end: int, *, labelled: bool = False,
               need_surname: bool = False) -> tuple[int, int] | None:
    found = list(_NAME_WORD.finditer(text, start, end))
    if not 2 <= len(found) <= 5 or text[start:end].strip(" \t.") != text[found[0].start():found[-1].end()].strip("."):
        return None
    value = folded[found[0].start():found[-1].end()]
    if _NOT_A_NAME.search(value) or _CITY.search(value):
        return None
    if not labelled and not all(word.group()[0].isupper() for word in found):
        return None
    if need_surname and not {value.split()[0], value.split()[-1]} & _SURNAMES:
        return None
    return found[0].start(), found[-1].end()


def _line_offset(text: str, count: int) -> int:
    position = -1
    for _ in range(count):
        position = text.find("\n", position + 1)
        if position < 0:
            return len(text)
    return position
