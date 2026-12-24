"""Synthetic dataset v2: postings, CVs and silver relevance labels built from the skill catalog.

    python data/build_dataset.py            # ghi dữ liệu, STATS.md và MANIFEST.json
    python data/build_dataset.py --check    # dựng lại trong bộ nhớ và so với file đang có

Which CV has which skill is known by construction, so labels never come from a model.
They are for tuning and regression tests only: numbers in the paper need the human-labelled gold set.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import random
import re
import sys
from collections import Counter
from datetime import date, timedelta
from pathlib import Path
from typing import Any

DATA = Path(__file__).resolve().parent
sys.path.insert(0, str(DATA.parent))

from data.catalog import LEVELS, occupations, skills  # noqa: E402
from textutil import fold  # noqa: E402

SEED = 20261224
GENERATOR = "catalog_v2"
REFERENCE_DATE = date(2026, 12, 24)
VARIANTS = 17
CVS_PER_OCCUPATION = 40

JOBS = DATA / "jobs/synthetic/jobs_v2.jsonl"
CVS = DATA / "cv/synthetic/cvs_v2.jsonl"
QRELS = DATA / "silver/qrels.jsonl"
STATS = DATA / "jobs/synthetic/STATS.md"
MANIFEST = DATA / "MANIFEST.json"

# ===================== Wording =====================

# Invented names. "(công ty mẫu)" stays visible so nobody mistakes them for employers.
_COMPANY_WORDS = ["Sao Khuê", "Lá Phong", "Mây Trắng", "Đồi Chè", "Cánh Buồm", "Hạt Dẻ", "Sông Xanh", "Ngọn Hải Đăng", "Vầng Dương",
                  "Cỏ May", "Hoa Gạo", "Đá Cuội", "Gió Mùa", "Bến Lúa", "Núi Đôi", "Cầu Vồng"]
_COMPANY_KINDS = {"tech": ["Software", "Digital", "Tech Lab"], "creative": ["Studio", "Creative", "Media"],
                  "commerce": ["Trading", "Retail", "Group"]}
_CITIES = [("Hà Nội", 34), ("TP. Hồ Chí Minh", 38), ("Đà Nẵng", 10), ("Bình Dương", 5), ("Hải Phòng", 4), ("Cần Thơ", 4)]
_CITIES_EN = {"Hà Nội": "Hanoi", "TP. Hồ Chí Minh": "Ho Chi Minh City", "Đà Nẵng": "Da Nang", "Bình Dương": "Binh Duong",
              "Hải Phòng": "Hai Phong", "Cần Thơ": "Can Tho"}
_SALARY_FACTOR = {"intern": 0.2, "fresher": 0.45, "junior": 0.65, "middle": 1.0, "senior": 1.6, "lead": 2.1}
_YEARS = {"intern": (0, 0), "fresher": (0, 1), "junior": (1, 2), "middle": (3, 4), "senior": (5, 7), "lead": (7, 10)}

_REQUIREMENT = {
    "vi": ["{}", "{}", "{}", "Thành thạo {}", "Có kinh nghiệm với {}", "Nắm vững {}", "Có kiến thức về {}"],
    "en": ["{}", "{}", "{}", "Proficient in {}", "Hands-on experience with {}", "Solid knowledge of {}", "Working knowledge of {}"],
}
_REQUIREMENT_YEARS = {"vi": "Tối thiểu {} năm kinh nghiệm {}", "en": "At least {} years of experience in {}"}
_INTRO = {
    "vi": ["{company} đang tìm {title} làm việc tại {place}.", "Chúng tôi mở rộng đội ngũ và cần thêm {title} ({place}).",
           "Vị trí {title} thuộc bộ phận đang phát triển nhanh của {company}."],
    "en": ["{company} is looking for a {title} in {place}.", "Our team is growing and we need a {title} ({place}).",
           "Join {company} as a {title}."],
}
_BENEFITS = {
    "vi": ["Thưởng tháng 13 và thưởng theo kết quả", "Bảo hiểm đầy đủ theo luật", "12 ngày phép mỗi năm", "Khám sức khỏe định kỳ",
           "Hỗ trợ chi phí học tập", "Giờ làm việc linh hoạt", "Du lịch công ty hằng năm"],
    "en": ["13th-month salary and performance bonus", "Full statutory insurance", "12 days of annual leave", "Yearly health check",
           "Learning budget", "Flexible working hours", "Annual company trip"],
}
_COMMON_NOUNS = {"Teamwork", "Statistics", "Auditing", "Payroll", "Budgeting", "Recruitment", "Procurement", "Logistics", "Wireframing",
                 "Pentest", "Caching", "Container", "Collaboration", "Communication", "Troubleshooting", "Branding", "Animation"}
_CV_WORDS = {
    "vi": {"summary": "MỤC TIÊU NGHỀ NGHIỆP", "experience": "KINH NGHIỆM LÀM VIỆC", "projects": "DỰ ÁN", "skills": "KỸ NĂNG",
           "education": "HỌC VẤN", "other": "HOẠT ĐỘNG"},
    "en": {"summary": "SUMMARY", "experience": "WORK EXPERIENCE", "projects": "PROJECTS", "skills": "SKILLS",
           "education": "EDUCATION", "other": "ACTIVITIES"},
}
_SUMMARY = {
    "vi": ["{title} với {years}, mong muốn gắn bó lâu dài và phát triển chuyên môn.",
           "Có {years} ở vị trí {title}. Tìm môi trường có cơ hội học hỏi."],
    "en": ["{title} with {years}, looking for a long-term position.", "{years} as a {title}. Looking for a place to keep learning."],
}
_SCHOOLS = {"vi": ["Trường Đại học mẫu số {}, chuyên ngành {}"], "en": ["Sample University No. {}, major in {}"]}
_COURSE = {"vi": "Đồ án môn học", "en": "Course project"}
_NOW = {"vi": "nay", "en": "present"}
_OTHER = {
    "vi": ["Tình nguyện viên hiến máu nhân đạo", "Thành viên câu lạc bộ chạy bộ", "Đọc sách và du lịch"],
    "en": ["Volunteer at blood donation events", "Member of a running club", "Reading and travelling"],
}


def _rng(*parts: Any) -> random.Random:
    """One generator per record, so adding a record never changes the others."""
    return random.Random("|".join(map(str, (SEED, *parts))))


def _weighted(rng: random.Random, pairs: list[tuple[Any, int]]) -> Any:
    return rng.choices([value for value, _ in pairs], [weight for _, weight in pairs])[0]


def _pick(rng: random.Random, items: list[str], count: int) -> list[str]:
    """Sample without replacement; earlier items are the core of the occupation and are drawn more often."""
    keyed = sorted(items, key=lambda item: rng.random() ** (1.0 / (len(items) - items.index(item) + 2)), reverse=True)
    return keyed[:count]


def _in_sentence(name: str) -> str:
    """Skill name as written in the middle of a sentence: "Học máy" -> "học máy", but "Java" and "Power BI" stay."""
    first, _, rest = name.partition(" ")
    common = not first.isascii() or (rest[:1].islower() and first != "English") or name in _COMMON_NOUNS
    return name[0].lower() + name[1:] if common and not first.isupper() else name


def _short_title(title: str) -> str:
    short = re.sub(r"^(Nhân viên|Chuyên viên|Kỹ sư|Lập trình viên) ", "", title)
    return short if short.split()[0].isupper() or short.split()[0] in ("Backend", "Frontend", "Mobile", "Digital", "DevOps") \
        else short[0].lower() + short[1:]


def _title(rng: random.Random, title: str, level: str, language: str) -> str:
    if language == "vi":
        return {"intern": f"Thực tập sinh {_short_title(title)}", "fresher": f"{title} (Fresher)",
                "junior": rng.choice([f"{title} (Junior)", title]), "middle": title,
                "senior": rng.choice([f"{title} cấp cao", f"{title} (Senior)"]), "lead": f"Trưởng nhóm {_short_title(title)}"}[level]
    return {"intern": f"{title} Intern", "fresher": f"Fresher {title}", "junior": f"Junior {title}", "middle": title,
            "senior": f"Senior {title}", "lead": f"Lead {title}"}[level]


# ===================== Postings =====================

def build_jobs() -> list[dict[str, Any]]:
    jobs = [_job(occupation, language, level, variant)
            for occupation in occupations() for level in LEVELS for language in ("vi", "en") for variant in range(VARIANTS)]
    return sorted(jobs, key=lambda job: job["job_id"])


def _job(occupation: str, language: str, level: str, variant: int) -> dict[str, Any]:
    rng = _rng("job", occupation, language, level, variant)
    spec, catalog = occupations()[occupation], skills()
    rank = LEVELS.index(level)

    must = _pick(rng, spec["skills"], [3, 3, 4, 4, 5, 5][rank] + rng.randint(0, 1))
    must += _pick(rng, [item for item in spec["common"] if item not in must], 1)
    if level == "lead":
        must[-1] = "leadership"
    rest = [item for item in spec["skills"] + spec["common"] if item not in must]
    nice = _pick(rng, rest, rng.randint(1, 3))

    requirements = []
    for kind, items in (("MUST", must), ("NICE", nice)):
        for position, item in enumerate(items):
            names = catalog[item].names(language)
            name = names[0] if len(names) == 1 or rng.random() < 0.75 else rng.choice(names[1:])
            if kind == "MUST" and position == 0 and rank >= 2 and rng.random() < 0.6:
                text = _REQUIREMENT_YEARS[language].format(_YEARS[level][0], _in_sentence(name))
            else:
                form = rng.choice(_REQUIREMENT[language])
                text = form.format(name if form == "{}" else _in_sentence(name))
            requirements.append({"kind": kind, "text": text, "skill": item})

    remote = spec["sector"] != "commerce" and rng.random() < 0.12
    city = _weighted(rng, _CITIES)
    title = _title(rng, rng.choice(spec[language]), level, language)
    company = f"{rng.choice(_COMPANY_WORDS)} {rng.choice(_COMPANY_KINDS[spec['sector']])} (công ty mẫu)"
    place = ("Remote" if language == "en" else "làm từ xa") if remote else (_CITIES_EN[city] if language == "en" else city)

    salary: list[int | None] = [None, None]
    if rng.random() > 0.2:
        factor = _SALARY_FACTOR[level] * rng.uniform(0.9, 1.12)
        salary = [max(2, round(value * factor)) * 1_000_000 for value in spec["salary"]]

    posted = REFERENCE_DATE - timedelta(days=rng.randint(0, 75))
    expires = posted + timedelta(days=rng.randint(30, 75))
    headings = ("Mô tả công việc", "Quyền lợi") if language == "vi" else ("What you will do", "Benefits")
    duties = rng.sample(spec[f"duties_{language}"], rng.randint(3, 4))
    benefits = rng.sample(_BENEFITS[language], 3)
    job_id = f"syn2-{language}-{occupation.replace('_', '-')}-{level}-{variant:02d}"

    return {
        "job_id": job_id, "external_seed_id": job_id, "title": title, "company": company,
        "location": "Remote" if remote else city, "work_mode": "REMOTE" if remote else rng.choice(["ONSITE", "ONSITE", "HYBRID"]),
        "level": level, "salary_min": salary[0], "salary_max": salary[1],
        "description": "\n".join([rng.choice(_INTRO[language]).format(company=company, title=title, place=place), "",
                                  f"{headings[0]}:", *(f"- {item}" for item in duties), "", f"{headings[1]}:",
                                  *(f"- {item}" for item in benefits)]),
        "requirements": requirements, "language": language,
        "posted_at": posted.isoformat(), "expires_at": expires.isoformat(), "is_active": expires >= REFERENCE_DATE,
        "source": "synthetic_seed", "url": None, "occupation": occupation, "split": _split(job_id),
        "generator": GENERATOR, "generator_seed": SEED,
    }


def _split(key: str) -> str:
    """Postings used for silver training never appear in human-labelled pairs."""
    return "train" if int(hashlib.sha256(key.encode()).hexdigest(), 16) % 10 < 7 else "holdout"


# ===================== CVs =====================

def build_cvs(jobs: list[dict[str, Any]]) -> list[dict[str, Any]]:
    by_occupation: dict[tuple[str, str], list[dict[str, Any]]] = {}
    for job in jobs:
        if job["is_active"]:
            by_occupation.setdefault((job["occupation"], job["split"]), []).append(job)
    return [_cv(occupation, number, by_occupation) for occupation in occupations() for number in range(CVS_PER_OCCUPATION)]


def _cv(occupation: str, number: int, by_occupation: dict[tuple[str, str], list[dict[str, Any]]]) -> dict[str, Any]:
    rng = _rng("cv", occupation, number)
    language = "vi" if number % 2 == 0 else "en"
    fit = ("good", "partial", "poor")[number % 3]
    # 400 for silver training, 100 to tune on, 100 never looked at while tuning.
    split = "train" if number < 27 else "dev" if number < 34 else "holdout"
    spec, catalog = occupations()[occupation], skills()

    anchor = rng.choice(by_occupation[(occupation, "train" if split == "train" else "holdout")])
    level = anchor["level"]
    must = [item["skill"] for item in anchor["requirements"] if item["kind"] == "MUST"]
    nice = [item["skill"] for item in anchor["requirements"] if item["kind"] == "NICE"]
    missing = {"good": rng.randint(0, 1), "partial": round(len(must) * 0.5), "poor": len(must) - 1}[fit]
    gaps = rng.sample(must, missing)
    owned = [item for item in must if item not in gaps]

    if fit == "good":
        owned += rng.sample(nice, min(len(nice), rng.randint(1, 2)))
    # Skills nobody asked for, from the same field or a neighbouring one.
    pool = spec["skills"] + spec["common"] if fit != "poor" else \
        occupations()[rng.choice(spec["related"])]["skills"] + spec["common"]
    extra = [item for item in dict.fromkeys(pool) if item not in must + nice + owned]
    owned += rng.sample(extra, min(len(extra), rng.randint(2, 4)))
    rng.shuffle(owned)

    years = rng.randint(*_YEARS[level])
    text, spans = _cv_text(rng, spec, catalog, language, level, years, owned)
    # A title or another sentence may name a skill by accident; the label follows what the CV says.
    named = mentioned(text)
    owned += sorted(named - set(owned))
    gaps = [item for item in gaps if item not in named]
    return {
        "cv_id": f"cv2-{language}-{occupation.replace('_', '-')}-{number:02d}", "language": language, "occupation": occupation,
        "level": level, "years_experience": years, "intended_fit": fit, "anchor_job_id": anchor["job_id"],
        "skills": owned, "planted_gaps": sorted(gaps), "skill_spans": spans, "cv_text": text, "split": split,
        "source": "synthetic_persona", "generator": GENERATOR, "generator_seed": SEED,
    }


def mentioned(text: str) -> set[str]:
    """Skills named in the text, by any of their names."""
    folded = fold(text)
    return {item.id for item in skills().values()
            if any(re.search(rf"(?<![\w]){re.escape(fold(name))}(?![\w])", folded) for name in (item.vi, item.en, *item.aliases))}


def _cv_text(rng: random.Random, spec: dict, catalog: dict, language: str, level: str, years: int,
             owned: list[str]) -> tuple[str, dict[str, list[list[int]]]]:
    words = _CV_WORDS[language]
    lines: list[tuple[str, str | None]] = []

    def add(line: str = "", skill: str | None = None) -> None:
        lines.append((line, skill))

    # A third of the skills are only described, never named: a word search would miss them.
    style = {item: rng.choices(["listed", "described", "both"], [35, 30, 35])[0] for item in owned}
    described = [item for item in owned if style[item] != "listed"]
    titles = [title for title in spec[language] if mentioned(title) <= set(owned)]
    title = rng.choice(titles or spec[language])

    add("[NAME_1]")
    add(title)
    add("[EMAIL_1] | [PHONE_1]")
    add()
    add(words["summary"])
    add(_summary(rng.choice(_SUMMARY[language]), title, years, language))
    add()

    cut = len(described) if years < 3 else (len(described) + 1) // 2
    sections = [described[:cut], described[cut:]] if years >= 1 else [described]
    add(words["experience"] if years else words["projects"])
    year = REFERENCE_DATE.year
    for position, items in enumerate(part for part in sections if part or years >= 3):
        length = max(1, years // len(sections)) if years else 0
        period = f"{year - length} - {_NOW[language]}" if position == 0 else f"{year - length} - {year}"
        year -= length
        kind = rng.choice(_COMPANY_KINDS[spec["sector"]])
        where = f"{rng.choice(_COMPANY_WORDS)} {kind}" if years else _COURSE[language]
        add(f"{where} ({period})")
        for item in items:
            add("- " + catalog[item].evidence(language), item)
        add("- " + rng.choice(spec[f"duties_{language}"]))
    add()

    listed = [item for item in owned if style[item] != "described"]
    if listed:
        add(words["skills"])
        for item in listed:
            names = catalog[item].names(language)
            add("- " + (names[0] if rng.random() < 0.8 or len(names) == 1 else rng.choice(names[1:])), item)
        add()

    add(words["education"])
    add(rng.choice(_SCHOOLS[language]).format(rng.randint(1, 30), _major(spec, language)))
    add()
    add(words["other"])
    add("- " + rng.choice(_OTHER[language]))

    text, spans = "", {}
    for line, skill in lines:
        if skill:
            start = len(text) + 2
            spans.setdefault(skill, []).append([start, len(text) + len(line)])
        text += line + "\n"
    return text.rstrip("\n"), spans


def _summary(pattern: str, title: str, years: int, language: str) -> str:
    if language == "vi":
        experience = f"{years} năm kinh nghiệm" if years else "kinh nghiệm thực tập"
    else:
        experience = f"{years} year{'s' if years > 1 else ''} of experience" if years else "internship experience"
    summary = pattern.format(title=title, years=experience)
    return summary[0].upper() + summary[1:]


def _major(spec: dict, language: str) -> str:
    return _short_title(spec["vi"][0]) if language == "vi" else spec["en"][0].rsplit(" ", 1)[0]


def translated(cv: dict[str, Any]) -> str:
    """The same CV in the other language, line by line: same skills, years, employers and duties, nothing added or lost."""
    here = cv["language"]
    there = "en" if here == "vi" else "vi"
    spec, years = occupations()[cv["occupation"]], cv["years_experience"]

    same = {line: line for line in ("", "[NAME_1]", "[EMAIL_1] | [PHONE_1]")}
    same |= {word: _CV_WORDS[there][key] for key, word in _CV_WORDS[here].items()} | dict(zip(spec[here], spec[there]))
    same |= {f"- {line}": f"- {twin}" for line, twin in zip(spec[f"duties_{here}"] + _OTHER[here], spec[f"duties_{there}"] + _OTHER[there])}
    same |= {_summary(pattern, title, years, here): _summary(twin, title_twin, years, there)
             for pattern, twin in zip(_SUMMARY[here], _SUMMARY[there]) for title, title_twin in zip(spec[here], spec[there])}
    same |= {_SCHOOLS[here][0].format(number, _major(spec, here)): _SCHOOLS[there][0].format(number, _major(spec, there)) for number in range(1, 31)}
    skill_at = {start - 2: skills()[item] for item, spans in cv["skill_spans"].items() for start, _ in spans}

    def twin_of(line: str, start: int) -> str:
        skill, words = skill_at.get(start), line[2:]
        if skill is None:
            period = re.fullmatch(rf"(.+) \((\d{{4}}) - (\d{{4}}|{_NOW[here]})\)", line)
            if period is None:
                return same[line]
            where, begin, end = period.groups()
            return f"{_COURSE[there] if where == _COURSE[here] else where} ({begin} - {_NOW[there] if end == _NOW[here] else end})"
        if words == skill.evidence(here):
            return "- " + skill.evidence(there)
        # "Software architecture" and "K8s" are written the same way in both languages.
        alias = words != skill.name(here) and words in skill.names(there)
        return "- " + (words if alias else skill.name(there))

    result, start = [], 0
    for line in cv["cv_text"].split("\n"):
        result.append(twin_of(line, start))
        start += len(line) + 1
    return "\n".join(result)


# ===================== Silver relevance =====================

def relevance(cv: dict[str, Any], job: dict[str, Any]) -> int:
    """Rule of LABELING_GUIDE.md section 1, computed from the known skills."""
    must = [item["skill"] for item in job["requirements"] if item["kind"] == "MUST"]
    overlap = sum(item in cv["skills"] for item in must) / len(must)
    distance = abs(LEVELS.index(cv["level"]) - LEVELS.index(job["level"]))

    if overlap >= 0.6 and distance <= 1:
        return 2
    return 1 if overlap >= 0.6 or overlap >= 0.35 and distance <= 2 else 0


def build_qrels(jobs: list[dict[str, Any]], cvs: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Only judged-relevant pairs are written; every other posting counts as 0."""
    return [{"query_id": cv["cv_id"], "job_id": job["job_id"], "rel": value, "split": cv["split"], "source": "silver_rule"}
            for cv in cvs if cv["split"] != "train" for job in jobs if (value := relevance(cv, job))]


# ===================== Files =====================

def _dump(rows: list[dict[str, Any]]) -> str:
    return "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows)


def _stats(jobs: list[dict[str, Any]], cvs: list[dict[str, Any]], qrels: list[dict[str, Any]]) -> str:
    active = sum(job["is_active"] for job in jobs)
    grades = Counter((row["split"], row["rel"]) for row in qrels)
    queries = Counter(cv["split"] for cv in cvs)
    lines = ["# Thống kê dữ liệu mô phỏng v2", "",
             f"Sinh bởi `data/build_dataset.py` (seed {SEED}, ngày mốc {REFERENCE_DATE}). Không thu thập từ trang tuyển dụng nào.", "",
             "| | Số lượng |", "|---|---|",
             f"| Tin tuyển dụng | {len(jobs)} |", f"| Còn hạn tại ngày mốc | {active} ({active / len(jobs):.0%}) |",
             f"| Tiếng Việt / tiếng Anh | {sum(j['language'] == 'vi' for j in jobs)} / {sum(j['language'] == 'en' for j in jobs)} |",
             f"| Có ghi mức lương | {sum(j['salary_min'] is not None for j in jobs)} |",
             f"| Nhóm nghề / cấp độ | {len(occupations())} / {len(LEVELS)} |", f"| Kỹ năng trong danh mục | {len(skills())} |",
             f"| CV | {len(cvs)} (train {queries['train']}, dev {queries['dev']}, holdout {queries['holdout']}) |",
             f"| Nhãn liên quan mức 2 / mức 1, dev | {grades['dev', 2]} / {grades['dev', 1]} |",
             f"| Nhãn liên quan mức 2 / mức 1, holdout | {grades['holdout', 2]} / {grades['holdout', 1]} |", "",
             "Nhãn liên quan suy ra từ kỹ năng đã cài sẵn khi sinh dữ liệu, chỉ dùng để hiệu chỉnh và kiểm tra hồi quy.",
             "Số liệu trong bài báo phải lấy từ bộ gold do người gán nhãn (`data/gold/`).", ""]
    return "\n".join(lines)


def build() -> dict[Path, str]:
    jobs = build_jobs()
    cvs = build_cvs(jobs)
    qrels = build_qrels(jobs, cvs)
    files = {JOBS: _dump(jobs), CVS: _dump(cvs), QRELS: _dump(qrels), STATS: _stats(jobs, cvs, qrels)}
    rows = {JOBS: len(jobs), CVS: len(cvs), QRELS: len(qrels)}
    manifest = {
        "generator": GENERATOR, "seed": SEED, "reference_date": REFERENCE_DATE.isoformat(),
        "files": {path.relative_to(DATA).as_posix(): {"rows": count, "sha256": hashlib.sha256(files[path].encode()).hexdigest()}
                  for path, count in rows.items()},
    }
    return files | {MANIFEST: json.dumps(manifest, indent=2, ensure_ascii=False) + "\n"}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true", help="báo lỗi nếu file đang có khác với kết quả dựng lại")
    args = parser.parse_args()

    changed = []
    for path, content in build().items():
        if args.check:
            if not path.is_file() or path.read_text(encoding="utf-8") != content:
                changed.append(path)
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8", newline="\n")
        print(f"{path.relative_to(DATA)}: {len(content) / 1e6:.2f} MB")

    for path in changed:
        print(f"Khác với bản dựng lại: {path.relative_to(DATA)}", file=sys.stderr)
    return 1 if changed else 0


if __name__ == "__main__":
    raise SystemExit(main())
