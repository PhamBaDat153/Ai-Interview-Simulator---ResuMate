"""R1/R2 encoders: one text gives a dense vector, learned-sparse weights and per-token vectors with offsets.

- ``hash``: offline stand-in for tests and for running the website without model files. Lexical only.
- ``bge``: BAAI/bge-m3 on plain transformers. FlagEmbedding is not used because it hides token offsets,
  which are what evidence spans are built from.
"""

from __future__ import annotations

import math
import threading
import time
import zlib
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path
from typing import Any, Protocol

import numpy as np

from settings import UNUSED_MODEL_FILES
from textutil import content_words

# Large enough for the bge-m3 vocabulary (250,002 pieces).
SPARSE_SIZE = 1 << 18


@dataclass
class Encoded:
    dense: np.ndarray
    sparse_ids: np.ndarray
    sparse_weights: np.ndarray
    tokens: np.ndarray | None = None
    spans: np.ndarray | None = None


class Encoder(Protocol):
    # Changes whenever vectors stop being comparable, so an old index on disk is not reused by mistake.
    signature: str
    provider: str

    def encode(self, texts: list[str], *, tokens: bool = False) -> list[Encoded]: ...


# ===================== Offline encoder =====================

_DIM = 256


@lru_cache(maxsize=50_000)
def _word_vector(word: str) -> np.ndarray:
    """Whole word plus character trigrams, so "postgres" and "postgresql" stay close."""
    padded = f"<{word}>"
    grams = [padded[i:i + 3] for i in range(len(padded) - 2)]
    vector = _feature(word).copy()
    for gram in grams:
        vector += 0.8 / math.sqrt(len(grams)) * _feature("#" + gram)
    return vector / np.linalg.norm(vector)


@lru_cache(maxsize=100_000)
def _feature(name: str) -> np.ndarray:
    seed = zlib.crc32(name.encode())
    vector = np.zeros(_DIM, dtype=np.float32)
    for _ in range(12):
        seed = (seed * 1103515245 + 12345) & 0x7FFFFFFF
        vector[(seed >> 8) % _DIM] += 1.0 if seed & 64 else -1.0
    return vector / (np.linalg.norm(vector) or 1.0)


class HashEncoder:
    signature = "hash-v2"
    provider = "hash"

    def encode(self, texts: list[str], *, tokens: bool = False) -> list[Encoded]:
        return [self._encode(text, tokens) for text in texts]

    @staticmethod
    def _encode(text: str, with_tokens: bool) -> Encoded:
        found = content_words(text)
        vectors = (np.stack([_word_vector(word) for word, _, _ in found]) if found
                   else np.zeros((0, _DIM), dtype=np.float32))
        counts: dict[int, int] = {}
        for word, _, _ in found:
            key = zlib.crc32(word.encode()) % SPARSE_SIZE
            counts[key] = counts.get(key, 0) + 1

        ids = np.array(sorted(counts), dtype=np.int32)
        weights = np.array([math.log1p(counts[key]) for key in sorted(counts)], dtype=np.float32)
        return Encoded(
            dense=_unit(vectors.sum(axis=0)) if found else np.zeros(_DIM, dtype=np.float32),
            sparse_ids=ids, sparse_weights=weights,
            tokens=vectors.astype(np.float32) if with_tokens else None,
            spans=np.array([(start, end) for _, start, end in found], dtype=np.int32).reshape(-1, 2) if with_tokens else None)


def _unit(vector: np.ndarray) -> np.ndarray:
    return (vector / (np.linalg.norm(vector) or 1.0)).astype(np.float32)


# ===================== BGE-M3 =====================

def pick_device(wanted: str = "auto") -> str:
    import torch
    from transformers.utils import logging

    logging.disable_progress_bar()

    if wanted != "auto":
        return wanted
    return "cuda" if torch.cuda.is_available() else "cpu"


class _Memo:
    """Sentences read in the last half minute, in memory only.

    One CV is read by the injection guard, by the coverage step and by the explanation. On a CPU each reading takes a second.
    """

    def __init__(self, seconds: float = 30.0, max_tokens: int = 20_000):
        self._seconds, self._max_tokens = seconds, max_tokens
        self._known: dict[str, Encoded] = {}
        self._size, self._since = 0, 0.0
        self._lock = threading.Lock()

    def get(self, text: str, tokens: bool) -> Encoded | None:
        with self._lock:
            if time.monotonic() - self._since > self._seconds:
                self._known, self._size = {}, 0
            found = self._known.get(text)
        return found if found and (found.tokens is not None or not tokens) else None

    def add(self, results: dict[str, Encoded]) -> None:
        with self._lock:
            for text, result in results.items():
                size = 0 if result.tokens is None else len(result.tokens)
                if not self._known or self._size + size > self._max_tokens:
                    self._known, self._size, self._since = {}, 0, time.monotonic()
                self._known[text] = result
                self._size += size


class BgeM3Encoder:
    provider = "bge-m3"

    def __init__(self, model: str = "BAAI/bge-m3", *, revision: str | None = None, device: str = "auto",
                 max_length: int = 1024, max_windows: int = 6, batch_tokens: int = 8192):
        import torch
        from transformers import AutoModel, AutoTokenizer

        folder = model_folder(model, revision)
        self.device = pick_device(device)
        self.dtype = torch.float16 if self.device.startswith("cuda") else torch.float32
        self.max_length = max_length
        self.max_windows = max_windows
        self.batch_tokens = batch_tokens
        self.signature = f"{model}@{(revision or folder.name)[:12]}-{max_length}"

        self.tokenizer = AutoTokenizer.from_pretrained(folder)
        self.model = AutoModel.from_pretrained(folder, dtype=self.dtype).to(self.device).eval()
        self.sparse = self._head(folder / "sparse_linear.pt", 1)
        self.multi = self._head(folder / "colbert_linear.pt", None)
        # The GPU is shared by searches, indexing and reranking: one batch at a time.
        self.lock = threading.Lock()
        self._memo = _Memo()

    def _head(self, path: Path, size: int | None) -> Any:
        import torch

        state = torch.load(path, map_location="cpu", weights_only=True)
        out_size, in_size = state["weight"].shape
        assert size in (None, out_size)
        layer = torch.nn.Linear(in_size, out_size)
        layer.load_state_dict(state)
        return layer.to(self.device, self.dtype).eval()

    def encode(self, texts: list[str], *, tokens: bool = False) -> list[Encoded]:
        results = {text: self._memo.get(text, tokens) for text in texts}
        missing = [text for text, result in results.items() if result is None]
        if missing:
            fresh = dict(zip(missing, self._encode(missing, tokens)))
            results |= fresh
            if tokens:
                self._memo.add(fresh)
        return [results[text] for text in texts]

    def _encode(self, texts: list[str], tokens: bool) -> list[Encoded]:
        batch = self.tokenizer([text if text.strip() else "-" for text in texts], truncation=True,
                               max_length=self.max_length, return_overflowing_tokens=True, return_offsets_mapping=True)
        owners = batch["overflow_to_sample_mapping"]
        windows = [index for index in range(len(owners))
                   if index < self.max_windows or owners[index - self.max_windows] != owners[index]]
        windows.sort(key=lambda index: len(batch["input_ids"][index]))

        parts: dict[int, list[tuple[int, tuple]]] = {}
        for group in self._groups(windows, batch["input_ids"]):
            for index, result in zip(group, self._forward([batch["input_ids"][index] for index in group], tokens)):
                offsets = np.array(batch["offset_mapping"][index], dtype=np.int32).reshape(-1, 2)
                parts.setdefault(owners[index], []).append((index, (*result, offsets)))

        return [self._merge([part for _, part in sorted(parts[owner], key=lambda item: item[0])],
                            tokens, blank=not texts[owner].strip())
                for owner in range(len(texts))]

    def _groups(self, windows: list[int], ids: list[list[int]]) -> list[list[int]]:
        groups: list[list[int]] = []
        for index in windows:
            # Sorted by length, so the newest window is always the longest of its group.
            if groups and (len(groups[-1]) + 1) * len(ids[index]) <= self.batch_tokens:
                groups[-1].append(index)
            else:
                groups.append([index])
        return groups

    def _forward(self, ids: list[list[int]], tokens: bool) -> list[tuple]:
        import torch

        batch = self.tokenizer.pad({"input_ids": ids}, return_tensors="pt")
        with self.lock, torch.inference_mode():
            inputs = batch["input_ids"].to(self.device)
            mask = batch["attention_mask"].to(self.device)
            hidden = self.model(input_ids=inputs, attention_mask=mask).last_hidden_state
            dense = torch.nn.functional.normalize(hidden[:, 0].float(), dim=-1).cpu().numpy()
            sparse = torch.relu(self.sparse(hidden)).squeeze(-1).float().cpu().numpy()
            multi = torch.nn.functional.normalize(self.multi(hidden).float(), dim=-1).cpu().numpy() if tokens else None

        return [(dense[row], np.array(ids[row]), sparse[row][:len(ids[row])],
                 multi[row][:len(ids[row])] if tokens else None) for row in range(len(ids))]

    def _merge(self, parts: list[tuple], tokens: bool, blank: bool) -> Encoded:
        """Join the windows of a long text."""
        lengths = np.array([len(ids) for _, ids, _, _, _ in parts], dtype=np.float32)
        dense = _unit((np.stack([part[0] for part in parts]) * lengths[:, None]).sum(axis=0))
        ids = np.concatenate([part[1] for part in parts])
        weights = np.concatenate([part[2] for part in parts])
        offsets = np.concatenate([part[4] for part in parts])
        # Special tokens have no characters behind them.
        real = (offsets[:, 1] > offsets[:, 0]) & (not blank)

        unique, inverse = np.unique(ids[real], return_inverse=True)
        best = np.zeros(len(unique), dtype=np.float32)
        np.maximum.at(best, inverse, weights[real])
        kept = best > 0

        return Encoded(dense=dense, sparse_ids=unique[kept].astype(np.int32), sparse_weights=best[kept],
                       tokens=np.concatenate([part[3] for part in parts])[real] if tokens else None,
                       spans=offsets[real] if tokens else None)


def model_folder(model: str, revision: str | None = None) -> Path:
    """Local folder of a model. Never downloads: serving must not start pulling gigabytes by itself."""
    if Path(model).is_dir():
        return Path(model)

    from huggingface_hub import snapshot_download
    from huggingface_hub.errors import LocalEntryNotFoundError

    try:
        return Path(snapshot_download(model, revision=revision, local_files_only=True, ignore_patterns=UNUSED_MODEL_FILES))
    except LocalEntryNotFoundError as error:
        raise FileNotFoundError(f"Mô hình {model} chưa có hoặc chưa tải đủ trên máy này. Tải bằng: "
                                "python scripts/download_models.py (retrieval | llm-7b | llm-3b)") from error


def load_encoder(backend: str = "hash", **options: Any) -> Encoder:
    if backend == "hash":
        return HashEncoder()
    if backend == "bge":
        return BgeM3Encoder(**options)
    raise ValueError(f"unknown encoder backend: {backend}")
