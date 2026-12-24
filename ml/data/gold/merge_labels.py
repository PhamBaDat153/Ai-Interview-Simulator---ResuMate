"""Join the files of all annotators, measure how far they agree, and write the gold data.

    python data/gold/merge_labels.py qrels labels_qrels_*.jsonl
    python data/gold/merge_labels.py fit labels_fit_*.jsonl
    python data/gold/merge_labels.py interview labels_interview_*.jsonl

Two people one step apart: the lower label counts. Two steps or more: somebody has to decide. Those items are listed and
stay out of the gold data until a label file of the person who decides is passed with --decided. Agreement below 0.6
means that the guide has to be discussed and the shared part labelled again before anything is frozen.
"""

from __future__ import annotations

import argparse
import glob
import hashlib
import json
import sys
from collections import Counter, defaultdict
from datetime import date
from itertools import combinations
from pathlib import Path
from typing import Any, Iterable

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))

from eval.data import read_jsonl  # noqa: E402
from eval.metrics import quadratic_weighted_kappa, token_f1  # noqa: E402

TARGET = 0.6
# kind: (names that identify an item, field with the label, allowed labels)
KINDS: dict[str, tuple[tuple[str, ...], str, tuple[int, ...]]] = {
    "qrels": (("query_id", "job_id"), "rel", (0, 1, 2)),
    "fit": (("pair_id",), "fit", (1, 2, 3, 4, 5)),
    "interview": (("item_id",), "score", (1, 2, 3, 4, 5)),
}

Row = dict[str, Any]


def krippendorff_alpha(units: list[list[int]], levels: tuple[int, ...]) -> float:
    """Ordinal alpha over the units with at least two labels."""
    position = {level: index for index, level in enumerate(levels)}
    seen = np.zeros((len(levels), len(levels)))
    for labels in units:
        for a, b in combinations(labels, 2):
            seen[position[a], position[b]] += 1 / (len(labels) - 1)
            seen[position[b], position[a]] += 1 / (len(labels) - 1)
    count, size = seen.sum(axis=1), range(len(levels))
    distance = np.array([[(count[min(a, b):max(a, b) + 1].sum() - (count[a] + count[b]) / 2) ** 2 for b in size] for a in size])
    expected = (np.outer(count, count) * distance).sum()
    return float(1 - (count.sum() - 1) * (seen * distance).sum() / expected) if expected else 1.0


def read_labels(kind: str, paths: Iterable[Path], tasks: Path) -> list[Row]:
    """Checks what cannot be repaired later: the version, the scale and the exact position of every quote."""
    names, field, levels = KINDS[kind]
    task = json.loads(tasks.read_text(encoding="utf-8"))
    items = {item["id"]: item for item in task["items"]}
    rows = []
    for path in paths:
        for number, row in enumerate(read_jsonl(path), start=1):
            place = f"{path.name}, dòng {number}"
            if row.get("version") != task["version"] or row.get("kind") != kind:
                raise SystemExit(f"{place}: nhãn thuộc nhiệm vụ khác với {tasks.name} (phiên bản {task['version']}).")
            if row.get(field) not in levels or not row.get("annotator") or row[names[0]] not in items:
                raise SystemExit(f"{place}: nhãn sai định dạng.")
            item = items[row[names[0]]]
            for span in row.get("evidence_spans", []):
                if (item.get("cv_text") or item["answer"])[span["start"]:span["end"]] != span["text"]:
                    raise SystemExit(f"{place}: đoạn trích không khớp nguyên văn.")
                if kind == "fit" and isinstance(span["requirement"], int):
                    # Readable without the task file.
                    span["requirement"] = item["requirements"][span["requirement"]]["text"]
            rows.append(row)
    return rows


def positions(row: Row) -> set[int]:
    return {index for span in row["evidence_spans"] for index in range(span["start"], span["end"])}


def agreement(kind: str, groups: Iterable[list[Row]]) -> Row:
    _, field, levels = KINDS[kind]
    shared = [labels for labels in groups if len(labels) > 1]
    pairs = [pair for labels in shared for pair in combinations(labels, 2)]
    if not pairs:
        return {"shared": 0}
    first, second = [a[field] for a, _ in pairs], [b[field] for _, b in pairs]
    result = {"shared": len(shared), "identical": float(np.mean(np.array(first) == np.array(second))),
              # Undefined when everybody gave one and the same label throughout.
              "kappa": quadratic_weighted_kappa(first, second) if len({*first, *second}) > 1 else None,
              "alpha": krippendorff_alpha([[row[field] for row in labels] for labels in shared], levels)}
    if kind != "qrels":
        result["evidence_f1"] = float(np.mean([token_f1(positions(a), positions(b)) for a, b in pairs]))
    return result


def merge(kind: str, rows: list[Row], decided: list[Row]) -> tuple[list[Row], Row, list[str]]:
    names, field, _ = KINDS[kind]
    groups: dict[tuple[str, ...], dict[str, Row]] = defaultdict(dict)
    for row in rows:
        groups[tuple(row[name] for name in names)][row["annotator"]] = row
    last_word = {tuple(row[name] for name in names): row for row in decided}

    gold, undecided = [], []
    for name, labels in sorted(groups.items()):
        values = [row[field] for row in labels.values()]
        if name not in last_word and max(values) - min(values) >= 2:
            undecided.append(f"{' / '.join(name)}: " + ", ".join(f"{who} chấm {row[field]}" for who, row in labels.items()))
            continue
        chosen = last_word.get(name) or min(labels.values(), key=lambda row: row[field])
        gold.append({key: value for key, value in chosen.items() if key not in ("kind", "version")} | {"all_labels": values})
    return gold, agreement(kind, [list(labels.values()) for labels in groups.values()]), undecided


def freeze_note(folder: Path) -> str:
    lines = ["# Tập gold", "", f"merge_labels.py ghi ngày {date.today().isoformat()}. Sau khi ký gate G2, mọi sửa đổi phải thành phiên bản mới, không sửa đè.", "",
             "| Tệp | Số nhãn | Ngôn ngữ | Mẫu gán đôi | κ | α | F1 bằng chứng | SHA-256 |", "|---|---|---|---|---|---|---|---|"]

    def number(value: float | None) -> str:
        return "–" if value is None else f"{value:.3f}"

    for kind in KINDS:
        path, note = folder / f"{kind}.jsonl", folder / f"tasks/{kind}_agreement.json"
        if path.is_file() and note.is_file():
            languages, found = Counter(row["language"] for row in read_jsonl(path)), json.loads(note.read_text(encoding="utf-8"))
            lines.append(f"| {path.name} | {sum(languages.values())} | {', '.join(f'{name} {count}' for name, count in sorted(languages.items()))} | {found['shared']} | "
                         f"{number(found.get('kappa'))} | {number(found.get('alpha'))} | {number(found.get('evidence_f1'))} | `{hashlib.sha256(path.read_bytes()).hexdigest()}` |")
    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None, folder: Path = HERE) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("kind", choices=list(KINDS))
    parser.add_argument("files", nargs="+", help="tệp nhãn của mọi người, dùng được dấu *")
    parser.add_argument("--decided", nargs="*", default=[], help="nhãn của người chốt cho những mẫu lệch nhiều")
    args = parser.parse_args(argv)

    # PowerShell and cmd do not expand "*" themselves.
    files, decided = ([Path(name) for pattern in patterns for name in sorted(glob.glob(pattern)) or [pattern]] for patterns in (args.files, args.decided))
    tasks = folder / f"tasks/{args.kind}.json"
    gold, found, undecided = merge(args.kind, read_labels(args.kind, files, tasks), read_labels(args.kind, decided, tasks))

    (folder / f"{args.kind}.jsonl").write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in gold), encoding="utf-8", newline="\n")
    (folder / f"tasks/{args.kind}_agreement.json").write_text(json.dumps(found, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    (folder / "FREEZE.md").write_text(freeze_note(folder), encoding="utf-8", newline="\n")

    print(f"{len(gold)} nhãn -> {folder / (args.kind + '.jsonl')}\nĐồng thuận: {json.dumps(found)}")
    if undecided:
        print(f"{len(undecided)} mẫu lệch từ hai mức trở lên, chưa đưa vào gold. Cần một người chốt (--decided):", *undecided, sep="\n  ")
    if not found["shared"] or min(found["kappa"] or 0, found["alpha"]) < TARGET:
        print(f"CHƯA ĐẠT gate G2: cần κ và α từ {TARGET} trở lên trên phần gán đôi.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
