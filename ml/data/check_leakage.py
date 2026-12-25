"""Is anything from the test data also in the training data? (task D-14; run before every training and before freezing gold)

    python data/check_leakage.py                   # mã CV, mã tin, văn bản trùng, cụm 13 từ trùng
    python data/check_leakage.py --backend bge     # thêm so nghĩa bằng bge-m3 (cosine > 0,95), khoảng 1 phút

Prints "LEAKAGE: 0" and exits with 0 only when nothing is shared. Similar texts are reported but do not fail the check:
all synthetic CVs are put together from the same catalogue of sentences.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path
from typing import Any, Iterable

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

from eval.data import CVS, GOLD_FIT, GOLD_QRELS, JOBS, SILVER_QRELS, read_jsonl, reserved_for_gold  # noqa: E402
from textutil import words  # noqa: E402

SFT = HERE / "sft"
SAME_MEANING = 0.95
RUN = 13

Row = dict[str, Any]


def optional(path: Path) -> list[Row]:
    return read_jsonl(path) if path.is_file() else []


def shared_ids(cvs: list[Row], jobs: list[Row]) -> list[str]:
    """Every broken rule about who may appear where, as a sentence."""
    split = {row["cv_id"]: row["split"] for row in cvs}
    job_split = {row["job_id"]: row["split"] for row in jobs}
    train, dev = optional(SFT / "silver_train.jsonl"), optional(SFT / "silver_dev.jsonl")
    fit = [row for row in optional(GOLD_FIT) if row.get("cv_id")]
    problems = []

    def rule(broken: Iterable[Any], text: str) -> None:
        found = sorted(set(broken))
        if found:
            problems.append(f"{text}: {len(found)}, ví dụ {found[0]}")

    rule((row["query_id"] for row in optional(GOLD_QRELS) if split.get(row["query_id"]) != "holdout"), "CV gold không thuộc holdout")
    rule((row["query_id"] for row in optional(SILVER_QRELS) if split.get(row["query_id"]) != row.get("split")), "CV trong qrels silver sai split")
    for name, rows in (("train", train), ("dev", dev)):
        rule((row["cv_id"] for row in rows if row["cv_id"] and split.get(row["cv_id"]) != name), f"CV trong silver_{name} không thuộc {name}")
        rule((row["job_id"] for row in rows if job_split.get(row["job_id"]) == "holdout" and (name == "train" or reserved_for_gold(row["job_id"]))),
             f"tin dành cho nhãn gold nằm trong silver_{name}")
    rule({row["cv_id"] for row in train if row["cv_id"]} & {row["cv_id"] for row in dev}, "CV có ở cả silver_train và silver_dev")
    rule({row["job_id"] for row in train} & {row["job_id"] for row in dev}, "tin có ở cả silver_train và silver_dev")
    rule({row["cv_id"] for row in fit} & {row["cv_id"] for row in train + dev if row["cv_id"]}, "CV gold fit có trong dữ liệu huấn luyện")
    rule({row["job_id"] for row in fit} & {row["job_id"] for row in train + dev}, "tin gold fit có trong dữ liệu huấn luyện")

    texts: dict[str, str] = {}
    for row in cvs:
        other = texts.setdefault(row["cv_text"], row["split"])
        rule([row["cv_id"]] if other != row["split"] else [], "CV giống hệt nhau ở hai split")
    return problems


def runs(text: str) -> set[str]:
    """All sequences of 13 words."""
    found = [word for word, _, _ in words(text)]
    return {" ".join(found[index:index + RUN]) for index in range(len(found) - RUN + 1)}


def similar(cvs: list[Row], backend: str | None) -> list[str]:
    held, known = ([row["cv_text"] for row in cvs if (row["split"] == "holdout") == wanted] for wanted in (True, False))
    seen = set().union(*map(runs, known))
    share = np.mean([len(runs(text) & seen) / max(1, len(runs(text))) for text in held])
    lines = [f"Cụm {RUN} từ của CV holdout đã có trong train/dev: trung bình {share:.1%}"]
    if backend:
        from retrieval.encoder import load_encoder
        from settings import MODEL_REVISIONS

        encoder = load_encoder(backend, **({"revision": MODEL_REVISIONS["BAAI/bge-m3"]} if backend == "bge" else {}))
        a, b = (np.stack([item.dense for item in encoder.encode(texts)]) for texts in (held, known))
        best = (a @ b.T).max(axis=1)
        lines.append(f"CV holdout gần trùng nghĩa với một CV train/dev (cosine > {SAME_MEANING}): {int((best > SAME_MEANING).sum())}/{len(held)}, cao nhất {best.max():.3f}, trung vị {np.median(best):.3f}")
    return lines


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--backend", choices=["hash", "bge"])
    args = parser.parse_args(argv)

    cvs = read_jsonl(CVS)
    problems = shared_ids(cvs, read_jsonl(JOBS))
    print(*similar(cvs, args.backend), sep="\n")
    print(*(f"LỖI: {text}" for text in problems), sep="\n" if problems else "")
    print(f"LEAKAGE: {len(problems)}")
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
