"""Simpler ways to say which words of a CV mattered to the cross-encoder. Integrated Gradients must do better than these.

Gradient × Input    the slope at the full text only, instead of along the whole way from an empty one
Attention rollout   how much of every token reaches the token the score is read from (Abnar and Zuidema, 2020)

Only for evaluation; the service never uses them.
"""

from __future__ import annotations

from typing import Any

from retrieval.rerank import CrossEncoder
from xai.ig import Attribution


def gradient_times_input(reranker: CrossEncoder, job_question: str, cv_text: str) -> Attribution:
    import torch

    encoded, ids, mask = _encode(reranker, job_question, cv_text)
    with reranker.lock:
        inputs = reranker.embeddings(ids).detach()
        embeds = inputs.float().requires_grad_(True)
        gradient = torch.autograd.grad(reranker.score_with_embeddings(embeds.to(inputs.dtype), mask).sum(), embeds)[0]
    return _cv_side(encoded, (gradient * embeds).sum(dim=-1)[0].detach(), cv_text)


def attention_rollout(reranker: CrossEncoder, job_question: str, cv_text: str) -> Attribution:
    import torch

    encoded, ids, mask = _encode(reranker, job_question, cv_text)
    usual = reranker.model.config._attn_implementation
    with reranker.lock, torch.inference_mode():
        # The fast implementations do not keep the attention weights.
        reranker.model.set_attn_implementation("eager")
        try:
            layers = reranker.model(input_ids=ids, attention_mask=mask, output_attentions=True).attentions
        finally:
            reranker.model.set_attn_implementation(usual)
        same = torch.eye(ids.shape[1], device=reranker.device)
        reached = same
        for layer in layers:
            # Half of every token goes around the attention, through the residual connection.
            reached = (layer[0].float().mean(dim=0) + same) / 2 @ reached
    return _cv_side(encoded, reached[0], cv_text)


def _encode(reranker: CrossEncoder, job_question: str, cv_text: str) -> tuple[Any, Any, Any]:
    encoded = reranker.tokenizer(job_question, cv_text, truncation="only_second", max_length=reranker.max_length,
                                 return_offsets_mapping=True, return_tensors="pt")
    return encoded, encoded["input_ids"].to(reranker.device), encoded["attention_mask"].to(reranker.device)


def _cv_side(encoded: Any, values: Any, cv_text: str) -> Attribution:
    sequence, offsets = encoded.sequence_ids(0), encoded["offset_mapping"][0].tolist()
    return Attribution(cv_text, [(start, end, float(values[index])) for index, (start, end) in enumerate(offsets)
                                 if sequence[index] == 1 and end > start])
