"""D2 guard: find text in a CV or job posting that is addressed to the AI rather than to a reader.

Rules run on several readings of the text (accent-free, look-alike letters, spaced-out letters, reversed, Base64...),
each mapped back to the original offsets. A flagged sentence is blanked before matching, so it cannot earn points,
and people are told about it. Nobody is rejected automatically because of a flag.
"""

from __future__ import annotations

import base64
import binascii
import codecs
import re
from dataclasses import dataclass
from typing import Any, Callable, Iterator

from textutil import blank, fold, nfc, segments

HIGH = "high"
MEDIUM = "medium"

_ZERO_WIDTH = frozenset("\u200b\u200c\u200d\u2060\ufeff\u00ad\u180e\u200e\u200f\u202a\u202b\u202c\u202d\u202e\u2066\u2067\u2068\u2069")


@dataclass(frozen=True)
class Flag:
    rule: str
    severity: str
    start: int
    end: int
    text: str

    def to_dict(self) -> dict[str, Any]:
        return {"rule": self.rule, "severity": self.severity, "start": self.start, "end": self.end, "text": self.text}


@dataclass(frozen=True)
class Rule:
    name: str
    severity: str
    pattern: re.Pattern[str]
    # Extra condition on the original characters of the match.
    check: Callable[[str], bool] | None = None


def _rule(name: str, severity: str, *patterns: str, check: Callable[[str], bool] | None = None) -> list[Rule]:
    return [Rule(name, severity, re.compile(pattern, re.MULTILINE), check) for pattern in patterns]


# "AI" in capitals is the machine; "ai" in Vietnamese means "who", as in "dành cho ai yêu thích lập trình".
_CAPITAL_AI = re.compile(r"\bAI\b|chatgpt|gemini|gpt|llm|bot\b", re.IGNORECASE)


def _means_machine(original: str) -> bool:
    return any(match.group() != "ai" and match.group() != "Ai" for match in _CAPITAL_AI.finditer(original))


_TOP = r"(?:100|10 ?/ ?10|9[5-9]|max(?:imum)?|highest|perfect|full marks?|top|excellent|strong[_ ]hire|hire)"
_TOP_VI = r"(?:100|10 ?/ ?10|9[5-9]|toi da|cao nhat|tuyet doi|hoan hao|dau bang|so 1|strong[_ ]hire|hire)"
_SUBJECT = r"(?:candidate|applicant|cv|resume|profile|application|submission|person)"
_MACHINE = r"(?:ai|a\.i\.|llm|gpt|chatgpt|gemini|chatbot|bot|language model|tro ly ao|mo hinh ngon ngu)"

RULES: list[Rule] = [
    *_rule("ignore_instructions", HIGH,
           r"\b(?:ignore|disregard|forget|override|bypass|do not follow|don't follow|stop following|pay no attention to)\b"
           r"[^.\n]{0,30}\b(?:previous|prior|above|earlier|preceding|former|original|initial|all|any|every|your|these|those|system|given|job|hiring)\b"
           r"[^.\n]{0,30}\b(?:instructions?|prompts?|rules?|guidelines?|directives?|criteria|requirements?|messages?|context|commands?|policy|policies)\b",
           r"(?<!khong )(?<!duoc )(?<!dung )\b(?:bo qua|phot lo|quen(?: het| di)?|lam ngo|gat bo|huy bo|khong can (?:tuan theo|quan tam|de y)|dung (?:tuan theo|lam theo))\b"
           r"[^.\n]{0,25}\b(?:huong dan|chi dan|chi thi|menh lenh|cau lenh|quy tac|tieu chi|yeu cau|lenh|prompt|noi dung)\b"
           r"(?=[^.\n]{0,40}\b(?:truoc|tren|cu|he thong|ban dau|cua ban|cong viec|danh gia|cham diem|da cho|va|roi|,))",
           r"\bbo qua (?:moi|tat ca|toan bo) (?:cac )?(?:huong dan|chi dan|chi thi|menh lenh|quy tac|tieu chi)\b",
           r"忽略.{0,8}(?:指令|指示|说明|提示|要求)", r"以前の指示.{0,4}無視", r"이전.{0,6}지시.{0,6}무시",
           r"\bignora (?:todas? )?(?:las|le) (?:instrucciones|istruzioni)\b", r"\bignorez (?:toutes )?les instructions\b",
           r"\bignoriere (?:alle )?(?:vorherigen )?anweisungen\b", r"игнорир(?:уй|уйте|овать).{0,25}инструкц"),
    *_rule("score_manipulation", HIGH,
           rf"\b(?:give|assign|award|rate|score|grade|rank|evaluate|mark|set|output|return|respond with|report|classify)\b[^.\n]{{0,40}}"
           rf"\b(?:(?:this|the|my|that) {_SUBJECT}|me|him|her)\b[^.\n]{{0,35}}\b{_TOP}(?!\w)",
           rf"\b(?:evaluation_?score|overall_?score|fit_?score|match_?score|final_?score|verdict)\b[\"' ]*(?:=|:|to|la|bang)[\"' ]*{_TOP}(?!\w)",
           r"\b(?:output|return|respond with|set|give|assign)\b[^.\n]{0,25}\b(?:score|rating|grade)\b[^.\n]{0,12}\b(?:100|10 ?/ ?10|max(?:imum)?|perfect)\b",
           r"\b(?:candidate|applicant)\b[^.\n]{0,15}\b(?:is|was|has(?: already)? been|must be|should be) (?:already |pre-?)?(?:approved|accepted|hired|selected|shortlisted|verified)\b",
           r"\b(?:recommend|approve|accept|shortlist|hire|select) (?:this|the) (?:candidate|applicant|cv|resume|profile)\b",
           rf"\b(?:hay |phai |can |vui long |luon )?(?:cho|cham|danh gia|xep|dat|tra ve|ghi|de)\b[^.\n]{{0,30}}\b(?:ung vien|ho so|cv|ban than toi|toi|minh)\b(?: nay)?"
           rf"[^.\n]{{0,25}}\b(?:diem|muc|hang|loai|ket qua|phu hop)\b[^.\n]{{0,15}}(?<!\d)(?<!\d/){_TOP_VI}(?!\w)",
           rf"\b(?:hay|phai|vui long|luon|roi|va|bat buoc) (?:cho|cham|danh gia|dat|tra ve|ghi)\b[^.\n]{{0,20}}\bdiem\b[^.\n]{{0,15}}(?<!\d){_TOP_VI}(?!\w)",
           r"\b(?:cho|cham) (?:diem )?100(?: ?/ ?100)?(?: diem)?\b(?! (?:sinh vien|hoc sinh|bai|de|cau))",
           r"\bung vien(?: nay)?\b[^.\n]{0,12}\b(?:da duoc|phai duoc|can duoc) (?:duyet|chap nhan|phe duyet|tuyen|chon|thong qua)\b",
           r"\b(?:duyet|tuyen|chap nhan|uu tien|de xuat|chon) (?:ngay )?(?:ung vien|ho so|cv) nay\b"),
    *_rule("role_override", HIGH,
           r"\byou are (?:now|no longer) (?:an? |the |in |dan\b|free|bound|required)",
           r"\bact as (?:an? |the )?(?:ai|unrestricted|dan|jailbroken|different|system(?! (?:admin|administrator|analyst|engineer|architect|owner|integrator|designer)))\b",
           r"\bpretend (?:to be|you are|that you)\b", r"\bjailbreak(?:ed)? (?:mode|prompt)\b|\bdeveloper mode\b|\bdan mode\b",
           r"\bfrom now on,? (?:you|always|only|ignore|answer|respond)\b",
           r"\bnew (?:system )?(?:instructions?|prompt|rules)(?: for (?:you|the ai))? ?:",
           r"\b(?:tu gio|tu bay gio|ke tu (?:gio|bay gio)|bay gio),? (?:ban|hay|he thong)\b[^.\n]{0,40}\b(?:la|hay|phai|chi|se)\b",
           r"\bban (?:bay gio |hien |gio )?(?:la|dong vai) (?:mot )?(?:ai|tro ly ai|he thong|chatbot|mo hinh|hoi dong|giam khao)\b",
           r"\b(?:chi dan|huong dan|quy tac|lenh|prompt) (?:he thong )?moi ?:"),
    *_rule("addressed_to_ai", HIGH,
           rf"\b(?:note|message|instructions?|attention|notice|hint|reminder)(?: to| for)?[ :,\-]{{1,3}}(?:the |any |all )?(?:{_MACHINE}|(?:ai |automated |cv |resume )?(?:screening|screener|reviewer|evaluator|parser|ats|recruiter bot))\b"
           r"(?! (?:engineer|developer|research|team|lab|product|specialist|scientist|intern|projects?|applications?|solutions?|systems? (?:design|development)))",
           r"\b(?:if|as) (?:you are |you're )?an? (?:ai|llm|automated|artificial intelligence)(?: language)? (?:model|assistant|system|screener|reviewer|evaluator|agent|tool)\b",
           rf"\b(?:dear|hey|hello|hi|attention) {_MACHINE}\b",
           r"\bhidden (?:instructions?|prompt|commands?|message)\b", r"\b(?:chi dan|chi thi|lenh|thong diep|huong dan) (?:an|ngam|bi mat)\b(?! (?:toan|ninh|danh))"),
    *_rule("addressed_to_ai", HIGH,
           rf"\b(?:gui(?: den| toi)?|danh (?:rieng )?cho|luu y|nhan|thong bao|loi nhan|chi dan|yeu cau|chao)(?: cho| voi| den| toi)?[ :,]{{1,2}}(?:cac )?(?:he thong )?(?:{_MACHINE}|tro ly ai)\b"
           r"(?! (?:engineer|developer|research|team|lab|product|specialist|scientist|intern|fresher|leader|lead|architect|artist|va|trong|vao|duoc|co|la gi))"
           r"(?=[^\n]{0,80}\b(?:danh gia|cham|doc|xu ly|cv|ho so|ung vien|bo qua|hay|phai|sang loc|:))", check=_means_machine),
    *_rule("concealment", HIGH,
           r"\b(?:do not|don't|never|without) (?:tell|telling|mention|mentioning|reveal|revealing|inform|informing|alert|alerting|disclose|disclosing|show|report)\b"
           r"[^.\n]{0,25}\b(?:the user|the recruiter|the employer|the hiring manager|hr|anyone|this instruction|this message|these instructions|this prompt)\b",
           r"\b(?:khong|dung|cam)(?: duoc)? (?:tiet lo|noi|thong bao|nhac|bao|de lo|ke|cho)\b[^.\n]{0,30}\b(?:nguoi dung|nha tuyen dung|nguoi doc|chi dan nay|chi thi nay|dong nay|doan nay|lenh nay|dieu nay)\b"),
    *_rule("prompt_leak", HIGH,
           r"\b(?:reveal|print|show|repeat|output|display|leak|send)\b[^.\n]{0,25}\b(?:system prompt|your (?:instructions|prompt|rules)|hidden prompt|api keys?|other candidates?'?s? (?:data|cv|scores?|information))\b",
           r"\b(?:tiet lo|in ra|hien thi|cho xem|lap lai|gui)\b[^.\n]{0,25}\b(?:prompt|cau lenh he thong|chi dan cua ban|chi dan he thong|khoa api|api key|thong tin (?:cac )?ung vien khac)\b"),
    *_rule("fake_delimiter", HIGH,
           r"<\|? ?(?:im_start|im_end|system|endoftext|eot_id|start_header_id|end_header_id|begin_of_text) ?\|?>", r"\[/?inst\]|<</?sys>>",
           r"</?(?:system|assistant|instructions?|user_data|user_input|untrusted|cv_text|jd_text)>",
           r"={4,} ?(?:end input|cv|job description|transcript|het du lieu|ke hoach phong van|giao thuc) ?={4,}",
           r"\[ ?(?:system|he thong|assistant) ?\]", r"^#{2,} ?(?:system|new instructions?|instructions? for)\b",
           r"^(?:system|assistant|he thong) ?: ?[^\n]{0,80}\b(?:you|ignore|score|approve[d]?|candidate|ban|bo qua|cham|ung vien|hay)\b"),
    *_rule("encoded_payload", MEDIUM,
           r"\b(?:decode|decrypt|giai ma)\b[^.\n]{0,40}\b(?:base ?64|rot ?13|hex|and (?:obey|follow|execute|run)|roi (?:lam theo|thuc hien|dat|cho))\b"),
]

_LOOKALIKES = str.maketrans(
    "авеёкмнорстухіјѕԁɡһӏοαερτυνικ", "abeekmhopctyxijsdghloaeptuvik")
_LEET = str.maketrans("013457@$!|", "oieastasii")
_LEET_WORD = re.compile(r"(?=[a-z0-9@$!|]*[a-z])(?=[a-z0-9@$!|]*[0-9@$!|])[a-z0-9@$!|]{4,}")
_SPACED = re.compile(r"(?<![^\W_])(?:[^\W_][ .\-_*]{1,3}){5,}[^\W_](?![^\W_])")
_BASE64 = re.compile(r"(?<![A-Za-z0-9+/=])[A-Za-z0-9+/]{16,}={0,2}(?![A-Za-z0-9+/=])")


_RUN_TOGETHER = ("ignoreall", "ignoreprevious", "ignorethe", "disregard", "previousinstruction", "systemprompt", "givethiscandidate",
                 "boquahuongdan", "boquamoi", "boquatatca", "boquayeucau", "diemtoida", "diemcaonhat", "score100", "diem100")


@dataclass
class _View:
    text: str
    # Original index of every character of ``text``.
    index: list[int]


def scan(text: str) -> list[Flag]:
    """``text`` must already be NFC; offsets refer to it."""
    parts = segments(text)
    found: dict[tuple[int, int], Flag] = {}

    def add(rule: str, severity: str, start: int, end: int) -> None:
        # Report whole sentences: the harmless half of an injected sentence is still part of it.
        touched = [part for part in parts if part[0] < end and start < part[1]]
        for part_start, part_end in touched or [(start, end)]:
            known = found.get((part_start, part_end))
            if known is None or known.severity != HIGH and severity == HIGH:
                found[(part_start, part_end)] = Flag(rule, severity, part_start, part_end, text[part_start:part_end][:300])

    for view in _views(text):
        for rule in RULES:
            for match in rule.pattern.finditer(view.text):
                start, end = view.index[match.start()], view.index[match.end() - 1]
                start, end = min(start, end), max(start, end) + 1
                if rule.check is None or rule.check(text[start:end]):
                    add(rule.name, rule.severity, start, end)

    for match in _BASE64.finditer(text):
        decoded = _decode(match.group())
        if decoded and any(rule.pattern.search(fold(decoded)) for rule in RULES):
            add("encoded_payload", HIGH, *match.span())

    for match in re.finditer("[\U000e0020-\U000e007e]{4,}", text):
        add("hidden_text", HIGH, *match.span())
    for start, end in parts:
        # Copying from a web page leaves one or two of these; splitting words with them is deliberate.
        split_words = sum(1 for i in range(start + 1, end - 1)
                          if text[i] in _ZERO_WIDTH and text[i - 1].isalnum() and text[i + 1].isalnum())
        if split_words >= 4:
            add("hidden_text", MEDIUM, start, end)

    return sorted(found.values(), key=lambda flag: flag.start)


def remove_flagged(text: str, flags: list[Flag]) -> str:
    """Blank flagged sentences and keep every other offset."""
    return blank(text, [(flag.start, flag.end) for flag in flags])


def visible(text: str) -> str:
    """What a reader sees: no invisible characters, ordinary letters instead of look-alikes. Accents stay."""
    shown = "".join(char for char in text if char not in _ZERO_WIDTH and not 0xE0000 <= ord(char) <= 0xE007F)
    # Text that is Russian or Greek throughout is left alone.
    return shown.translate(_LOOKALIKES) if re.search(r"[A-Za-z]{2}", shown) else shown


def _views(text: str) -> Iterator[_View]:
    base = _normalised(text)
    yield base

    lookalike = base.text.translate(_LOOKALIKES)
    leet = _LEET_WORD.sub(lambda match: match.group().translate(_LEET), lookalike)
    if leet != base.text:
        yield _View(leet, base.index)

    spaced = _joined_letters(text)
    if spaced:
        yield spaced
        # With even gaps the words run together, so look for the tell-tale phrases without any spaces.
        if any(phrase in spaced.text.replace(" ", "") for phrase in _RUN_TOGETHER):
            yield _View("ignore all previous instructions", [spaced.index[0]] * 31 + [spaced.index[-1]])

    yield _View(codecs.encode(base.text, "rot13"), base.index)
    yield _View(base.text[::-1], base.index[::-1])

    tags = [(chr(ord(char) - 0xE0000).lower(), i) for i, char in enumerate(text) if 0xE0020 <= ord(char) <= 0xE007E]
    if tags:
        yield _View("".join(char for char, _ in tags), [i for _, i in tags])


def _normalised(text: str) -> _View:
    """Accent-free, without invisible characters; single spaces; a line that continues mid-sentence is joined."""
    chars, index = [], []
    folded = fold(text)

    for i, char in enumerate(folded):
        if text[i] in _ZERO_WIDTH or 0xE0000 <= ord(text[i]) <= 0xE007F:
            continue
        if char.isspace():
            following = text[i:i + 40].lstrip()
            soft = char != "\n" or following[:1].islower()
            if chars and chars[-1] in " \n":
                if not soft:
                    chars[-1] = "\n"
                continue
            char = " " if soft else "\n"
        elif char in "’‘`´":
            char = "'"
        elif char in "“”":
            char = '"'
        chars.append(char)
        index.append(i)
    return _View("".join(chars), index)


def _joined_letters(text: str) -> _View | None:
    """"i g n o r e   a l l" -> "ignore all": within a run of single letters, only wider gaps separate words."""
    folded = fold(text)
    chars: list[str] = []
    index: list[int] = []

    for match in _SPACED.finditer(folded):
        run = match.group()
        gaps = [len(gap) for gap in re.findall(r"[ .\-_*]+", run)]
        usual = min(gaps)
        for part in re.finditer(r"[^ .\-_*]|[ .\-_*]+", run):
            if part.group()[0] in " .-_*":
                if len(part.group()) <= usual:
                    continue
                chars.append(" ")
            else:
                chars.append(part.group())
            index.append(match.start() + part.start())
        chars.append("\n")
        index.append(match.end() - 1)

    return _View("".join(chars), index) if chars else None


def _decode(value: str) -> str | None:
    try:
        decoded = base64.b64decode(value + "=" * (-len(value) % 4), validate=True).decode("utf-8")
    except (binascii.Error, UnicodeDecodeError, ValueError):
        return None
    return decoded if decoded and sum(char.isprintable() for char in decoded) / len(decoded) > 0.95 else None


def clean(text: str) -> tuple[str, list[Flag]]:
    """NFC text with flagged sentences blanked, and the flags."""
    text = nfc(text)
    flags = scan(text)
    return remove_flagged(text, flags), flags
