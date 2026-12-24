"""L2: Integrated Gradients of the cross-encoder score with respect to every input token.

Written out instead of using Captum, because three details decide whether the result can be trusted:

- The baseline replaces every word by <mask> and keeps the special tokens. The model has learned what <mask> means; with
  <pad> its answer to an empty input was arbitrary and the attributions did not add up.
- The score changes in a few short stretches of the path, so most steps are spent there.
- Steps are doubled until the attributions add up to the change in score within the tolerance (completeness).
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

import numpy as np

from retrieval.rerank import CrossEncoder
from textutil import WORD

TOLERANCE = 0.05


@dataclass
class Attribution:
    text: str
    # (start, end, value) per token, offsets in ``text``.
    tokens: list[tuple[int, int, float]]

    def words(self) -> list[tuple[int, int, float]]:
        """Values summed over the pieces of each word: "Back" + "end" means nothing to a reader."""
        spans = [(match.start(), match.end()) for match in WORD.finditer(self.text)]
        totals = [0.0] * len(spans)
        row = 0
        for start, end, value in self.tokens:
            while row < len(spans) and spans[row][1] <= start:
                row += 1
            if row < len(spans) and spans[row][0] < end:
                totals[row] += value
        return [(*span, total) for span, total in zip(spans, totals)]


@dataclass
class IgResult:
    cv: Attribution
    job: Attribution
    score: float
    baseline_score: float
    # |sum of attributions - (score - baseline)| / |score - baseline|
    convergence_delta: float
    steps: int

    @property
    def converged(self) -> bool:
        return self.convergence_delta <= TOLERANCE


def integrated_gradients(reranker: CrossEncoder, job_question: str, cv_text: str, *, steps: int = 64, max_steps: int = 256,
                         batch: int = 8) -> IgResult:
    import torch

    encoded = reranker.tokenizer(job_question, cv_text, truncation="only_second", max_length=reranker.max_length,
                                 return_offsets_mapping=True, return_tensors="pt")
    sequence = encoded.sequence_ids(0)
    ids = encoded["input_ids"].to(reranker.device)
    special = torch.tensor([part is None for part in sequence], device=reranker.device)

    with torch.no_grad():
        inputs = reranker.embeddings(ids)
        baseline = reranker.embeddings(torch.where(special, ids, torch.full_like(ids, reranker.tokenizer.mask_token_id))).float()
        difference = inputs.float() - baseline

    def score(shares: np.ndarray, gradient: bool = False) -> tuple[Any, Any]:
        """Scores at these shares of the way from the baseline to the input."""
        weight = torch.tensor(shares, dtype=torch.float32, device=reranker.device).view(-1, 1, 1)
        embeds = (baseline + weight * difference).detach().requires_grad_(gradient)
        mask = torch.ones(embeds.shape[:2], dtype=torch.long, device=reranker.device)
        return reranker.score_with_embeddings(embeds.to(inputs.dtype), mask), embeds

    with reranker.lock:
        grid = np.linspace(0, 1, 17)
        with torch.no_grad():
            path = np.concatenate([score(grid[start:start + batch])[0].cpu().numpy() for start in range(0, len(grid), batch)])
        empty, full = float(path[0]), float(path[-1])

        while True:
            points, widths = _spread(grid, path, steps)
            values = torch.zeros_like(difference)
            for start in range(0, len(points), batch):
                scores, embeds = score(points[start:start + batch], gradient=True)
                width = torch.tensor(widths[start:start + batch], dtype=torch.float32, device=reranker.device).view(-1, 1, 1)
                values += (torch.autograd.grad(scores.sum(), embeds)[0] * width).sum(dim=0, keepdim=True)
            tokens = (difference * values).sum(dim=-1)[0]
            delta = abs(float(tokens.sum()) - (full - empty)) / max(abs(full - empty), 1e-6)
            if delta <= TOLERANCE or steps * 2 > max_steps:
                break
            steps *= 2

    offsets = encoded["offset_mapping"][0].tolist()

    def side(part: int, text: str) -> Attribution:
        return Attribution(text, [(start, end, float(tokens[index])) for index, (start, end) in enumerate(offsets)
                                  if sequence[index] == part and end > start])

    return IgResult(side(1, cv_text), side(0, job_question), full, empty, delta, steps)


def _spread(grid: np.ndarray, path: np.ndarray, steps: int) -> tuple[np.ndarray, np.ndarray]:
    """Midpoints and widths of the steps: a fifth evenly spaced, the rest where the score moves."""
    change = np.abs(np.diff(path))
    share = 0.2 / len(change) + 0.8 * change / max(change.sum(), 1e-9)
    points, widths = [], []
    for start, end, part in zip(grid, grid[1:], share):
        count = max(1, round(part * steps))
        width = (end - start) / count
        points.append(start + (np.arange(count) + 0.5) * width)
        widths.append(np.full(count, width))
    return np.concatenate(points), np.concatenate(widths)
