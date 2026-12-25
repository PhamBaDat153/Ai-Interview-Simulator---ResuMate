"""The code around the real models, on tiny random weights: numbers mean nothing, shapes and offsets do."""

import numpy as np
import pytest

pytest.importorskip("torch")
pytest.importorskip("transformers")

from tiny_models import tiny_bge_m3, tiny_qwen, tiny_reranker  # noqa: E402

from baselines.attribution import attention_rollout, gradient_times_input  # noqa: E402
from llm.backends import PromptTooLong, TransformersBackend  # noqa: E402
from llm.prompts import Message  # noqa: E402
from retrieval.encoder import BgeM3Encoder, Encoded, _Memo  # noqa: E402
from retrieval.rerank import CrossEncoder  # noqa: E402
from settings import Settings  # noqa: E402
from xai.ig import integrated_gradients  # noqa: E402

CV = "🚀 Lập trình viên Java\n- Tối ưu truy vấn SQL cho hệ thống bán hàng"


@pytest.fixture(scope="module")
def encoder(tmp_path_factory):
    return BgeM3Encoder(str(tiny_bge_m3(tmp_path_factory.mktemp("bge"))), device="cpu", max_length=64, max_windows=3)


@pytest.fixture(scope="module")
def reranker(tmp_path_factory):
    return CrossEncoder(str(tiny_reranker(tmp_path_factory.mktemp("reranker"))), device="cpu", max_length=128)


# ===================== Encoder =====================


def test_token_offsets_point_into_the_text(encoder):
    item = encoder.encode([CV], tokens=True)[0]
    assert len(item.tokens) == len(item.spans) and item.spans.max() <= len(CV)
    covered = {position for start, end in item.spans for position in range(start, end)}
    assert all(index in covered for index, char in enumerate(CV) if not char.isspace())
    assert np.linalg.norm(item.tokens, axis=1) == pytest.approx(1, abs=1e-4)


def test_result_does_not_depend_on_the_batch(encoder):
    texts = ["Java", CV, "Kế toán tổng hợp " * 4]
    for alone, together in zip([encoder.encode([text])[0] for text in texts], encoder.encode(texts)):
        assert alone.dense == pytest.approx(together.dense, abs=1e-5)
        assert list(alone.sparse_ids) == list(together.sparse_ids)


def test_long_texts_are_read_in_windows_up_to_a_limit(encoder):
    text = "Java Spring Boot SQL Docker " * 60
    item = encoder.encode([text], tokens=True)[0]
    assert 64 < len(item.tokens) <= 3 * 64 and item.dense.shape == (32,)


def test_blank_text_has_no_tokens(encoder):
    item = encoder.encode([" \n"], tokens=True)[0]
    assert len(item.tokens) == 0 and len(item.sparse_ids) == 0 and np.isfinite(item.dense).all()


def test_a_sentence_is_read_once_in_a_while(encoder, monkeypatch):
    first = encoder.encode(["Nhớ câu này", "Java", "Java"], tokens=True)
    assert first[1] is first[2]
    monkeypatch.setattr(encoder, "_encode", lambda texts, tokens: pytest.fail(f"read again: {texts}"))
    assert encoder.encode(["Java", "Nhớ câu này"], tokens=True) == [first[1], first[0]]
    assert encoder.encode(["Nhớ câu này"])[0] is first[0], "token vectors are more than was asked for"


def test_remembered_sentences_expire_and_stay_few():
    def encoded(tokens):
        return Encoded(np.zeros(1), np.zeros(0), np.zeros(0), np.zeros((tokens, 1)))

    memo = _Memo(seconds=60, max_tokens=10)
    memo.add({"a": encoded(6), "b": encoded(3)})
    assert memo.get("a", True) and memo.get("b", True)
    memo.add({"c": encoded(5)})
    assert memo.get("a", True) is None and memo.get("c", True), "a full memory starts again"
    memo._since -= 61
    assert memo.get("c", True) is None


# ===================== Cross-encoder =====================


def test_scores_keep_the_order_of_the_pairs(reranker):
    pairs = [("Java", CV), ("Kế toán: Excel", "x"), ("Docker", CV * 3)]
    assert reranker.score(pairs) == pytest.approx([reranker.score([pair])[0] for pair in pairs], abs=1e-4)
    assert reranker.score([]) == []


def test_only_the_cv_is_cut(reranker):
    question = "Lập trình viên Java Spring Boot"
    long_cv = "Kế toán tổng hợp " * 200
    assert reranker.score([(question, long_cv)]) == pytest.approx(reranker.score([(question, long_cv + "Java")]))


# ===================== Integrated Gradients =====================


def test_attributions_add_up_to_the_score_change(reranker):
    result = integrated_gradients(reranker, "Lập trình viên: Java", CV)
    assert result.converged
    assert result.score == pytest.approx(reranker.score([("Lập trình viên: Java", CV)])[0], abs=1e-4)
    assert all(0 <= start < end <= len(CV) for start, end, _ in result.cv.tokens)
    assert all(0 <= start < end <= len("Lập trình viên: Java") for start, end, _ in result.job.tokens)
    words = result.job.words()
    assert ["Lập trình viên: Java"[start:end] for start, end, _ in words] == ["Lập", "trình", "viên", "Java"]


@pytest.mark.parametrize("method", [gradient_times_input, attention_rollout])
def test_simpler_attributions_cover_the_same_words(reranker, method):
    result = method(reranker, "Lập trình viên: Java", CV)
    assert [(start, end) for start, end, _ in result.tokens] == [(start, end) for start, end, _ in integrated_gradients(reranker, "Lập trình viên: Java", CV).cv.tokens]
    assert any(value for *_, value in result.words())
    assert reranker.model.config._attn_implementation == "sdpa", "scores are computed the fast way again"


def test_attention_rollout_is_a_distribution(reranker):
    """Every token of <s> question </s></s> CV </s> gets a share, and the shares add up to one."""
    shares = attention_rollout(reranker, "Java", CV)
    assert all(value >= 0 for *_, value in shares.tokens) and 0 < sum(value for *_, value in shares.tokens) < 1


# ===================== Language model =====================


@pytest.fixture(scope="module")
def backend(tmp_path_factory):
    folder = tiny_qwen(tmp_path_factory.mktemp("qwen"))
    return TransformersBackend(Settings(llm_backend="transformers", llm_model=str(folder), llm_context=600, llm_max_output=40, llm_timeout=60))


def test_model_in_process_answers(backend):
    text = backend.generate("interview_turn", [Message("system", "Bạn là người phỏng vấn"), Message("user", "Chào")])
    assert isinstance(text, str) and backend.info()["ready"]


def test_format_is_enforced_while_writing(backend):
    """Random weights write nonsense, but only inside the allowed format."""
    pytest.importorskip("xgrammar")
    assert backend.generate("interview_turn", [Message("user", "Chào")], retry=True).startswith('{"reply": "')


def test_prompts_are_trimmed_or_refused(backend):
    bar = "=" * 20
    cv = f"{bar} CV {bar}\n" + "Java SQL\n" * 900 + f"\n{bar} END INPUT {bar}"
    with pytest.raises(PromptTooLong):
        backend.generate("cv_jd_eval", [Message("user", "luật " * 3000)])
    with pytest.raises(PromptTooLong):
        # Even the shortest version of the CV does not fit 600 tokens.
        backend.generate("cv_jd_eval", [Message("user", cv)])
