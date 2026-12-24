"""R3: cross-encoder that reads a posting and a CV together and returns one relevance logit.

Pairs are (posting as a short question, CV as the passage). The other way round it could not tell postings of the same
field apart at all (AUC 0.50 against 0.74 on the dev split).
"""

from __future__ import annotations

import math
import threading
from typing import Any, Protocol

import numpy as np

from retrieval.encoder import model_folder, pick_device
from textutil import content_words


class Reranker(Protocol):
    provider: str
    # Tokens a pair may use; longer input is cut from the end by the tokenizer.
    max_length: int

    def score(self, pairs: list[tuple[str, str]]) -> list[float]: ...

    def count(self, texts: list[str]) -> list[int]: ...


class HashReranker:
    """Offline stand-in: share of the question's words that the passage also uses."""

    provider = "hash"
    max_length = 1024

    def score(self, pairs: list[tuple[str, str]]) -> list[float]:
        return [self._score(question, passage) for question, passage in pairs]

    def count(self, texts: list[str]) -> list[int]:
        return [len(text.split()) for text in texts]

    @staticmethod
    def _score(question: str, passage: str) -> float:
        wanted = {word for word, _, _ in content_words(question)}
        shown = {word for word, _, _ in content_words(passage)}
        if not wanted or not shown:
            return -4.0
        return 8.0 * len(wanted & shown) / len(wanted) - 4.0


class CrossEncoder:
    provider = "bge-reranker-v2-m3"

    def __init__(self, model: str = "BAAI/bge-reranker-v2-m3", *, revision: str | None = None, device: str = "auto",
                 max_length: int = 1024, batch_tokens: int = 8192):
        import torch
        from transformers import AutoModelForSequenceClassification, AutoTokenizer

        folder = model_folder(model, revision)
        self.device = pick_device(device)
        self.max_length = max_length
        self.batch_tokens = batch_tokens
        self.tokenizer = AutoTokenizer.from_pretrained(folder)
        self.model = AutoModelForSequenceClassification.from_pretrained(
            folder, dtype=torch.float16 if self.device.startswith("cuda") else torch.float32).to(self.device).eval()
        self.lock = threading.Lock()

    def count(self, texts: list[str]) -> list[int]:
        return [len(ids) for ids in self.tokenizer(texts, add_special_tokens=False)["input_ids"]] if texts else []

    def score(self, pairs: list[tuple[str, str]]) -> list[float]:
        import torch

        if not pairs:
            return []
        # Only the passage is ever cut.
        ids = self.tokenizer([question for question, _ in pairs], [passage for _, passage in pairs],
                             truncation="only_second", max_length=self.max_length)["input_ids"]
        order = sorted(range(len(pairs)), key=lambda index: len(ids[index]))
        scores = np.zeros(len(pairs))

        while order:
            # Longest first, so running out of memory shows up immediately rather than at the end.
            size = max(1, self.batch_tokens // len(ids[order[-1]]))
            group, order = order[-size:], order[:-size]
            batch = self.tokenizer.pad({"input_ids": [ids[index] for index in group]}, return_tensors="pt")
            with self.lock, torch.inference_mode():
                logits = self.model(input_ids=batch["input_ids"].to(self.device),
                                    attention_mask=batch["attention_mask"].to(self.device)).logits
                scores[group] = logits.view(-1).float().cpu().numpy()

        return [float(value) for value in scores]

    def embeddings(self, input_ids: Any) -> Any:
        return self.model.get_input_embeddings()(input_ids)

    def score_with_embeddings(self, inputs_embeds: Any, attention_mask: Any) -> Any:
        """Differentiable score, used by xai/ig.py."""
        return self.model(inputs_embeds=inputs_embeds, attention_mask=attention_mask).logits.view(-1).float()


def sigmoid(value: float) -> float:
    return 1.0 / (1.0 + math.exp(-value)) if value >= 0 else math.exp(value) / (1.0 + math.exp(value))


def load_reranker(backend: str = "hash", **options: Any) -> Reranker:
    if backend == "hash":
        return HashReranker()
    if backend == "bge":
        return CrossEncoder(**options)
    raise ValueError(f"unknown reranker backend: {backend}")
