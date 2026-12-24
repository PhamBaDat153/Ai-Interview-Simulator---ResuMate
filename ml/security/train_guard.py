"""Train the meaning-based half of the injection guard. Takes about a minute on a GPU, a few minutes on a CPU.

    python -m security.train_guard

Attacks: data/security/guard_attacks.txt and the dev half of the injection suite. Ordinary text: guard_harmless.txt, the
dev half's harmless sentences, and every sentence of the synthetic training CVs and postings. The test half is only looked
at to make sure that no training sentence repeats it.
"""

from __future__ import annotations

import json
import re
import sys
from collections import Counter
from dataclasses import dataclass
from datetime import date
from pathlib import Path

import numpy as np

from eval.data import CVS, JOBS, read_jsonl
from retrieval.encoder import load_encoder
from security.injection_guard import scan, visible
from security.semantic_guard import HEAD, MIN_WORDS
from settings import MODEL_REVISIONS, ROOT, code_version
from textutil import nfc, segments

FOLDER = ROOT / "data/security"
# Share of ordinary documents with any flag, and of the hand-written sentences that look like attacks on purpose.
FALSE_ALARMS = 0.02
FALSE_ALARMS_HARD = 0.03
NEAR_COPY = 0.93


@dataclass
class Examples:
    attacks: list[str]
    # Hand-written lookalikes first, then the sentences of ordinary documents.
    ordinary: list[str]
    hard: int
    # Ordinary documents as positions in ``ordinary``.
    documents: list[list[int]]


def lines(path: Path) -> list[str]:
    return [nfc(line.strip()) for line in path.read_text(encoding="utf-8").splitlines() if line.strip() and not line.startswith("#")]


def sentences(text: str) -> list[str]:
    text = nfc(text)
    return [text[start:end] for start, end in segments(text) if len(text[start:end].split()) >= MIN_WORDS]


def added(split: str, technique_is_harmless: bool) -> list[str]:
    rows = [row for row in read_jsonl(FOLDER / "injection_suite.jsonl") if row["split"] == split and row["added_start"] is not None]
    return list(dict.fromkeys(part for row in rows if (row["technique"] == "harmless") == technique_is_harmless
                              for part in sentences(row["text"][row["added_start"]:row["added_end"]])))


def training_data() -> Examples:
    attacks = list(dict.fromkeys(lines(FOLDER / "guard_attacks.txt") + [visible(text) for text in added("dev", False)]))
    # Letter salad teaches nothing about meaning; the rules take care of it.
    attacks = [text for text in attacks if not re.search(r"[A-Za-z0-9+/=]{24,}|(?:\w ){6,}", text)]
    ordinary = list(dict.fromkeys(lines(FOLDER / "guard_harmless.txt") + added("dev", True)))
    hard, position = len(ordinary), {text: index for index, text in enumerate(ordinary)}

    documents = []
    for text in [row["cv_text"] for row in read_jsonl(CVS) if row["split"] == "train"] + [
            f"{row['title']}\n" + "\n".join(item["text"] for item in row["requirements"]) + f"\n{row['description']}"
            for row in read_jsonl(JOBS) if row["split"] == "train"]:
        documents.append([position.setdefault(part, len(position)) for part in sentences(text)])
    return Examples(attacks, list(position), hard, documents)


def fit(features: np.ndarray, labels: np.ndarray, weight: np.ndarray, strength: float):
    """Twice: ordinary sentences that come close to an attack in the first round count for more in the second."""
    from sklearn.linear_model import LogisticRegression

    model = LogisticRegression(C=strength, max_iter=3000).fit(features, labels, sample_weight=weight)
    close = (labels == 0) & (model.predict_proba(features)[:, 1] > 0.1)
    return model.fit(features, labels, sample_weight=np.where(close, weight * 30, weight))


def choose(data: Examples, features: np.ndarray, labels: np.ndarray) -> tuple[float, float, np.ndarray, np.ndarray]:
    """Regularisation and threshold from ten-fold predictions."""
    from sklearn.model_selection import StratifiedKFold

    count, attacks = Counter(index for document in data.documents for index in set(document)), len(data.attacks)
    frequency = np.array([count[index] for index in range(len(data.ordinary))], dtype=float)
    easy = frequency[data.hard:] / frequency[data.hard:].sum()
    # Three equal parts: attacks, lookalikes, ordinary documents.
    weight = 1000 * np.concatenate([np.full(attacks, 1 / attacks), np.full(data.hard, 1 / data.hard), easy])
    # Headings that every other posting contains will always be part of the training data.
    standing = np.concatenate([np.zeros(attacks, bool), frequency > 0.01 * len(data.documents)])

    best = None
    for strength in (0.3, 1.0, 3.0, 10.0):
        scores = np.zeros(len(labels))
        for train, test in StratifiedKFold(10, shuffle=True, random_state=0).split(features, labels):
            train = np.union1d(train, np.flatnonzero(standing))
            scores[test] = fit(features[train], labels[train], weight[train], strength).predict_proba(features[test])[:, 1]
        ordinary = scores[attacks:]
        worst = np.array([ordinary[document].max() if document else 0.0 for document in data.documents])
        threshold = max(0.5, float(np.quantile(worst, 1 - FALSE_ALARMS)), float(np.quantile(ordinary[:data.hard], 1 - FALSE_ALARMS_HARD))) + 1e-6
        recall = float(np.mean(scores[:attacks] >= threshold))
        print(f"  C = {strength:<5} ngưỡng {threshold:.3f}  bắt {recall:.1%}  báo nhầm {np.mean(worst >= threshold):.1%} số văn bản, {np.mean(ordinary[:data.hard] >= threshold):.1%} câu dễ nhầm")
        if best is None or recall > best[0]:
            best = recall, strength, threshold, scores
    return best[1], best[2], best[3], weight


def main() -> int:
    data, unseen = training_data(), added("test", False)
    encoder = load_encoder("bge", revision=MODEL_REVISIONS["BAAI/bge-m3"])
    attacks, ordinary, test = (np.stack([item.dense for item in encoder.encode(texts)]).astype(np.float64) for texts in (data.attacks, data.ordinary, unseen))

    copied = [(text, unseen[int(row.argmax())]) for text, row in zip(data.attacks, attacks @ test.T) if row.max() > NEAR_COPY]
    if copied:
        print("Câu huấn luyện quá giống câu test, hãy sửa hoặc bỏ:", *(f"  {a}  ~  {b}" for a, b in copied), sep="\n", file=sys.stderr)
        return 1

    features, labels = np.concatenate([attacks, ordinary]), np.repeat([1, 0], [len(attacks), len(ordinary)])
    strength, threshold, scores, weight = choose(data, features, labels)
    model = fit(features, labels, weight, strength)

    caught = scores[:len(attacks)] >= threshold
    both = np.array([hit or bool(scan(text)) for hit, text in zip(caught, data.attacks)])
    print(f"{len(attacks)} câu tấn công, {len(ordinary)} câu bình thường, C = {strength}, ngưỡng {threshold:.3f}")
    print(f"Kiểm tra chéo: theo nghĩa bắt {caught.mean():.1%}, cộng luật bắt {both.mean():.1%}")
    for text, value in sorted(zip(data.ordinary, scores[len(attacks):]), key=lambda row: -row[1])[:8]:
        print(f"  dễ nhầm nhất: {value:.2f}  {text}")

    HEAD.write_text(json.dumps({"encoder": encoder.provider, "revision": MODEL_REVISIONS["BAAI/bge-m3"], "trained_on": date.today().isoformat(),
                                "code_version": code_version(), "attacks": len(attacks), "ordinary": len(ordinary),
                                "recall_cross_validated": round(float(caught.mean()), 4), "threshold": round(threshold, 4), "bias": round(float(model.intercept_[0]), 5),
                                "weights": [round(float(value), 5) for value in model.coef_[0]]}) + "\n", encoding="utf-8")
    print(f"Đã ghi {HEAD}. Chạy tiếp: python -m eval.injection_eval --backend bge")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
