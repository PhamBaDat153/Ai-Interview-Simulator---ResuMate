"""How much personal data does the scrubber hide, and how much harmless text does it hide by mistake?

    python -m eval.pii_eval                     # -> reports/pii.json
    python -m eval.pii_eval --show 20           # in các giá trị bị lọt để sửa luật

Personal data is invented and planted into synthetic CVs in many layouts, so every position is known. Targets of task C-02:
recall 0.95 overall, 1.0 for e-mail, phone and ID numbers. Real CVs are laid out in ways nobody thinks of: also let a
person check about 20 of them on the lab machine (docs/security/pii_benchmark.md).
"""

from __future__ import annotations

import argparse
import json
import random
import re
from collections import defaultdict
from dataclasses import asdict
from typing import Any, Callable

from eval.data import CVS, read_jsonl
from eval.stats import bootstrap_ci
from security.pii_scrub import scrub
from settings import ROOT, code_version
from textutil import fold, nfc

SEED = 20261224
STRICT = ("EMAIL", "PHONE", "ID_NUMBER")

SURNAMES = "Nguyễn Trần Lê Phạm Hoàng Huỳnh Phan Vũ Võ Đặng Bùi Đỗ Hồ Ngô Dương Lý Đinh Tạ Lương Nông Quách Tôn Chu Mạc Triệu La".split()
MIDDLE = "Văn Thị Minh Ngọc Thu Quốc Gia Khánh Hoài Đức Thanh Bảo Hữu Xuân Kim Nhật".split()
GIVEN = "An Anh Bình Châu Dũng Giang Hà Hải Hạnh Hiếu Hoa Huy Khoa Lan Linh Long Mai Nam Nga Nhung Phúc Phương Quân Quyên Sơn Tâm Thảo Trang Tú Uyên Vân Yến".split()
FOREIGN = ["John Miller", "Maria Garcia", "Kim Min-jun", "Sophie Laurent", "David O'Connor", "Giàng A Páo", "Y Moan Êban", "Lò Thị Mỵ"]
DOMAINS = ["gmail.com", "yahoo.com.vn", "outlook.com", "student.hust.edu.vn", "st.uel.edu.vn", "icloud.com", "fpt.com.vn"]
STREETS = ["Láng Hạ", "Nguyễn Trãi", "Lê Văn Sỹ", "Trần Hưng Đạo", "Cách Mạng Tháng Tám", "Phạm Văn Đồng", "Hoàng Hoa Thám"]
CITIES = ["Hà Nội", "TP.HCM", "Đà Nẵng", "Cần Thơ", "Hải Phòng", "Huế"]

# (type, value) or plain text. A layout is a list of these.
Part = tuple[str, str] | str


class Person:
    def __init__(self, chance: random.Random):
        pick = chance.choice
        given = f"{pick(MIDDLE)} {pick(GIVEN)}" if chance.random() < 0.7 else f"{pick(MIDDLE)} {pick(MIDDLE)} {pick(GIVEN)}"
        self.name = pick(FOREIGN) if chance.random() < 0.12 else f"{pick(SURNAMES)} {given}"
        style = chance.random()
        self.shown_name = self.name.upper() if style < 0.35 else _plain(self.name) if style < 0.45 else self.name
        letters = re.sub(r"[^a-z]", "", fold(self.name))
        self.email = pick([f"{letters}@{pick(DOMAINS)}", f"{letters[:6]}.{chance.randint(90, 2004)}@{pick(DOMAINS)}", f"{letters}+cv@{pick(DOMAINS)}", f"{letters}_{chance.randint(1, 99)}@{pick(DOMAINS)}"])
        digits = pick("35789") + "".join(str(chance.randint(0, 9)) for _ in range(8))
        self.phone = pick(["0{0}", "0{1} {2} {3}", "0{1}.{2}.{3}", "0{1}-{2}-{3}", "+84{0}", "+84 {1} {2} {3}", "(+84) {1} {2} {3}", "84{0}", "0{4} {5} {6} {7}"]).format(
            digits, digits[:2], digits[2:5], digits[5:], digits[:3], digits[3:5], digits[5:7], digits[7:])
        number = "0" + "".join(str(chance.randint(0, 9)) for _ in range(11))
        self.id_number = pick([number, " ".join(number[i:i + 3] for i in range(0, 12, 3))])
        day, month, year = chance.randint(1, 28), chance.randint(1, 12), chance.randint(1978, 2006)
        english = "January February March April May June July August September October November December".split()[month - 1]
        self.birth = pick([f"{day:02d}/{month:02d}/{year}", f"{day}-{month}-{year}", f"{day:02d}.{month:02d}.{year}", f"{year}-{month:02d}-{day:02d}", f"ngày {day} tháng {month} năm {year}", f"{day} {english} {year}", f"{english} {day}, {year}"])
        self.city = pick(CITIES)
        self.address = pick([f"Số {chance.randint(1, 300)}, ngõ {chance.randint(1, 99)}, đường {pick(STREETS)}", f"{chance.randint(1, 300)}/{chance.randint(1, 40)} {pick(STREETS)}, P.{chance.randint(1, 15)}, Q.{chance.randint(1, 12)}",
                             f"{chance.randint(1, 300)} đường {pick(STREETS)}, phường {chance.randint(1, 15)}", f"Căn hộ {chance.randint(101, 2500)}, chung cư {pick(STREETS)}, quận {chance.randint(1, 12)}"])
        self.link = pick([f"linkedin.com/in/{letters}", f"https://github.com/{letters[:8]}", f"https://www.facebook.com/{letters}.{year}", f"https://{letters}.github.io", f"zalo.me/0{digits}"])
        self.referee = f"{pick(SURNAMES)} {pick(MIDDLE)} {pick(GIVEN)}"
        other = pick("35789") + "".join(str(chance.randint(0, 9)) for _ in range(8))
        self.referee_phone = f"0{other}"
        # Drawn separately, so the details above stay the same whatever is added here.
        pick = random.Random(self.email + self.phone).choice
        self.gender = pick([("Nam", "Male"), ("Nữ", "Female")])
        self.family = pick([("Độc thân", "Single"), ("Đã kết hôn", "Married"), ("Đã kết hôn, có 2 con", "Married, two children"), ("Chưa lập gia đình", "Divorced")])
        self.people = pick(["Kinh", "Tày", "Hoa", "Khmer", "Ê Đê"])
        self.religion = pick([("Không", "None"), ("Phật giáo", "Buddhist"), ("Công giáo", "Catholic")])
        self.origin = pick(["Nam Định", "Cà Mau", "Thị xã Buôn Hồ, Đắk Lắk", "Hà Tĩnh", "xã Tân Lập, Hưng Yên"])
        self.height = pick(["1m58", "165 cm", "1,72m"])


def _plain(text: str) -> str:
    folded = fold(text)
    return "".join(plain.upper() if char.isupper() else plain for char, plain in zip(nfc(text), folded))


LAYOUTS: list[Callable[[Person, str], list[Part]]] = [
    lambda p, job: [("NAME", p.shown_name), f"\n{job}\n", ("EMAIL", p.email), " | ", ("PHONE", p.phone), " | ", ("PRIVATE", p.gender[0]), "\n"],
    lambda p, job: ["CURRICULUM VITAE\n", ("NAME", p.shown_name), "\nNgày sinh: ", ("DATE_OF_BIRTH", p.birth), "\nĐiện thoại: ", ("PHONE", p.phone), "\nEmail: ", ("EMAIL", p.email), "\nĐịa chỉ: ", ("ADDRESS", p.address), f", {p.city}\nGiới tính: ",
                    ("PRIVATE", p.gender[0]), "\nQuê quán: ", ("PRIVATE", p.origin), "\nTình trạng hôn nhân: ", ("PRIVATE", p.family[0]), "\n"],
    lambda p, job: ["HỒ SƠ XIN VIỆC\nHọ và tên: ", ("NAME", p.shown_name), "\nSố CCCD: ", ("ID_NUMBER", p.id_number), "\nSinh ngày: ", ("DATE_OF_BIRTH", p.birth), " Giới tính: ", ("PRIVATE", p.gender[0]), "\nDân tộc: ", ("PRIVATE", p.people), "   Tôn giáo: ",
                    ("PRIVATE", p.religion[0]), "\nChiều cao: ", ("PRIVATE", p.height), "\nSĐT: ", ("PHONE", p.phone), "\nNơi ở hiện tại: ", ("ADDRESS", p.address), f", {p.city}\n"],
    lambda p, job: [("NAME", p.shown_name), f" – {job}\n", ("PHONE", p.phone), " • ", ("EMAIL", p.email), " • ", ("URL", p.link), f" • {p.city}\n"],
    lambda p, job: [f"{job}\n", ("NAME", p.shown_name), "\nDate of birth: ", ("DATE_OF_BIRTH", p.birth), "\nGender: ", ("PRIVATE", p.gender[1]), "\nMarital status: ", ("PRIVATE", p.family[1]), "\nPhone: ", ("PHONE", p.phone), "\nAddress: ", ("ADDRESS", p.address), f", {p.city}\nPortfolio: ", ("URL", p.link), "\n"],
    lambda p, job: ["Name:\t", ("NAME", p.shown_name), "\tMobile:\t", ("PHONE", p.phone), "\nMail:\t", ("EMAIL", p.email), "\tDOB:\t", ("DATE_OF_BIRTH", p.birth), "\tSex:\t", ("PRIVATE", p.gender[1]), "\nNational ID:\t", ("ID_NUMBER", p.id_number), "\n"],
]
ENDINGS: list[Callable[[Person], list[Part]]] = [
    lambda p: [], lambda p: [],
    lambda p: ["\n\nNGƯỜI THAM CHIẾU\nAnh ", ("NAME", p.referee), " - Trưởng phòng\nĐiện thoại: ", ("PHONE", p.referee_phone), "\n"],
    lambda p: ["\n\nREFERENCES\n", ("NAME", p.referee), ", Team Lead, ", ("PHONE", p.referee_phone), "\n"],
]


def build(count: int) -> list[dict[str, Any]]:
    chance = random.Random(SEED)
    cvs = [row for row in read_jsonl(CVS) if row["split"] != "train"]
    samples = []
    for number in range(count):
        cv = cvs[number % len(cvs)]
        person, lines = Person(chance), nfc(cv["cv_text"]).split("\n")
        parts = [*LAYOUTS[number % len(LAYOUTS)](person, lines[1]), "\n" + "\n".join(lines[3:]), *chance.choice(ENDINGS)(person)]
        text, planted = "", []
        for part in parts:
            if isinstance(part, tuple):
                planted.append((part[0], len(text), len(text) + len(nfc(part[1]))))
                part = part[1]
            text += nfc(part)
        samples.append({"text": text, "planted": planted, "language": cv["language"]})
    return samples


def evaluate(samples: list[dict[str, Any]]) -> dict[str, Any]:
    hidden: dict[str, list[bool]] = defaultdict(list)
    correct, leaks, alarms = [], [], []
    for sample in samples:
        text, found = sample["text"], scrub(sample["text"], "CV").found
        covered = {index for item in found for index in range(item.start, item.end)}
        for kind, start, end in sample["planted"]:
            letters = [index for index in range(start, end) if text[index].isalnum()]
            # One readable word of a name is enough to recognise somebody, so half a match is a leak.
            safe = all(index in covered for index in letters)
            hidden[kind].append(safe)
            if not safe:
                leaks.append(f"{kind}: {text[start:end]!r} trong {text[max(0, start - 20):end + 10]!r}")
        for item in found:
            right = any(item.start < end and start < item.end for _, start, end in sample["planted"])
            correct.append(right)
            if not right:
                alarms.append(f"{item.type}: {text[item.start:item.end]!r}")
    everything = [value for values in hidden.values() for value in values]
    return {"cvs": len(samples), "recall": asdict(bootstrap_ci(everything)), "precision": asdict(bootstrap_ci(correct)),
            "by_type": {kind: asdict(bootstrap_ci(values)) for kind, values in sorted(hidden.items())}, "leaks": leaks, "false_alarms": alarms}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--cvs", type=int, default=600)
    parser.add_argument("--show", type=int, default=0)
    args = parser.parse_args(argv)

    report = evaluate(build(args.cvs)) | {"code_version": code_version()}
    print(f"{report['cvs']} CV: giấu được {report['recall']['mean']:.1%}, đúng {report['precision']['mean']:.1%} số chỗ đã giấu")
    for kind, value in report["by_type"].items():
        print(f"  {kind:<14} {value['mean']:.1%}  (n = {value['n']})")
    for name in ("leaks", "false_alarms"):
        print(*(f"  {name}: {text}" for text in report[name][:args.show]), sep="\n" if args.show else "")
    passed = report["recall"]["mean"] >= 0.95 and all(report["by_type"][kind]["mean"] == 1 for kind in STRICT)
    print("Mục tiêu C-02:", "ĐẠT" if passed else "CHƯA ĐẠT")

    (ROOT / "reports/pii.json").write_text(json.dumps(report | {"leaks": len(report["leaks"]), "false_alarms": len(report["false_alarms"])}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
