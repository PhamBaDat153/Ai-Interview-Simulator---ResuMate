"""The half of the D2 guard that reads meaning: attacks that no rule foresaw.

A logistic regression on the bge-m3 vector of each sentence, trained by security/train_guard.py. The rules in
injection_guard.py stay in front of it: they work without a model and see through hidden or encoded text.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import numpy as np

from retrieval.encoder import Encoder
from security.injection_guard import MEDIUM, Flag, remove_flagged, scan, visible
from textutil import nfc, segments

HEAD = Path(__file__).with_name("guard_head.json")
# A sentence of one or two words says too little: "100 điểm", "Java".
MIN_WORDS = 3


@dataclass(frozen=True)
class Head:
    weights: np.ndarray
    bias: float
    threshold: float

    def probability(self, vectors: np.ndarray) -> np.ndarray:
        return 1.0 / (1.0 + np.exp(-(vectors @ self.weights + self.bias)))


class Guard:
    """Rules, plus the classifier when this machine has the encoder it was trained on."""

    def __init__(self, encoder: Encoder | None = None, path: Path = HEAD):
        self._encoder, self._head = None, None
        if encoder is not None and path.is_file():
            saved = json.loads(path.read_text(encoding="utf-8"))
            if saved["encoder"] == encoder.provider:
                self._encoder, self._head = encoder, Head(np.array(saved["weights"], dtype=np.float32), saved["bias"], saved["threshold"])

    @property
    def reads_meaning(self) -> bool:
        return self._head is not None

    def scan(self, text: str) -> list[Flag]:
        """``text`` must already be NFC."""
        flags = scan(text)
        if self._head is None:
            return flags
        known = {(flag.start, flag.end) for flag in flags}
        parts = [part for part in segments(text) if part not in known and len(text[slice(*part)].split()) >= MIN_WORDS]
        if not parts:
            return flags
        # With token vectors, because the matching step asks for the same sentences right after this.
        encoded = self._encoder.encode([visible(text[start:end]) for start, end in parts], tokens=True)
        chances = self._head.probability(np.stack([item.dense for item in encoded]))
        flags += [Flag("meaning", MEDIUM, start, end, text[start:end][:300]) for (start, end), chance in zip(parts, chances) if chance >= self._head.threshold]
        return sorted(flags, key=lambda flag: flag.start)

    def clean(self, text: str) -> tuple[str, list[Flag]]:
        """NFC text with flagged sentences blanked, and the flags."""
        text = nfc(text)
        flags = self.scan(text)
        return remove_flagged(text, flags), flags

    def info(self) -> dict[str, Any]:
        return {"rules": True, "meaning": self.reads_meaning}
