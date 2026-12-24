"""Tiny models with random weights, built on the spot, so that the real model code is tested without any download."""

from __future__ import annotations

from pathlib import Path

CHATML = ("{% for message in messages %}<|im_start|>{{ message['role'] }}\n{{ message['content'] }}<|im_end|>\n{% endfor %}"
          "{% if add_generation_prompt %}<|im_start|>assistant\n{% endif %}")
CORPUS = ["Lập trình viên Java Spring Boot, thiết kế REST API và tối ưu truy vấn SQL.", "Kế toán tổng hợp, lập báo cáo tài chính hằng tháng.",
          "Backend developer with Docker, Kubernetes and three years of experience.", '{"reply": "Chào bạn", "ended": false, "currentQuestionId": "q1"}'] * 4


def _tokenizer(folder: Path, special: list[str], pair_template: bool, **names: str) -> int:
    from tokenizers import Tokenizer, decoders, models, pre_tokenizers, processors, trainers
    from transformers import PreTrainedTokenizerFast

    tokenizer = Tokenizer(models.BPE())
    tokenizer.pre_tokenizer = pre_tokenizers.ByteLevel(add_prefix_space=False)
    tokenizer.decoder = decoders.ByteLevel()
    # The byte alphabet covers every text, also text that is not in the corpus.
    tokenizer.train_from_iterator(CORPUS, trainers.BpeTrainer(vocab_size=600, special_tokens=special, initial_alphabet=pre_tokenizers.ByteLevel.alphabet()))
    if pair_template:
        tokenizer.post_processor = processors.TemplateProcessing(
            single="<s> $A </s>", pair="<s> $A </s> </s> $B </s>", special_tokens=[(name, tokenizer.token_to_id(name)) for name in ("<s>", "</s>")])
    fast = PreTrainedTokenizerFast(tokenizer_object=tokenizer, model_max_length=1024, **names)
    if not pair_template:
        fast.chat_template = CHATML
    fast.save_pretrained(folder)
    return len(fast)


def _xlm_roberta_config(folder: Path, **more):
    import torch
    from transformers import XLMRobertaConfig

    size = _tokenizer(folder, ["<s>", "<pad>", "</s>", "<unk>", "<mask>"], True, bos_token="<s>", pad_token="<pad>", eos_token="</s>",
                      unk_token="<unk>", mask_token="<mask>", cls_token="<s>", sep_token="</s>")
    torch.manual_seed(0)
    return XLMRobertaConfig(vocab_size=size, hidden_size=32, num_hidden_layers=2, num_attention_heads=2, intermediate_size=64,
                            max_position_embeddings=1030, type_vocab_size=1, pad_token_id=1, **more)


def tiny_bge_m3(folder: Path) -> Path:
    import torch
    from transformers import XLMRobertaModel

    XLMRobertaModel(_xlm_roberta_config(folder)).save_pretrained(folder)
    torch.save(torch.nn.Linear(32, 1).state_dict(), folder / "sparse_linear.pt")
    torch.save(torch.nn.Linear(32, 32).state_dict(), folder / "colbert_linear.pt")
    return folder


def tiny_reranker(folder: Path) -> Path:
    from transformers import XLMRobertaForSequenceClassification

    XLMRobertaForSequenceClassification(_xlm_roberta_config(folder, num_labels=1)).save_pretrained(folder)
    return folder


def tiny_qwen(folder: Path) -> Path:
    import torch
    from transformers import Qwen2Config, Qwen2ForCausalLM

    size = _tokenizer(folder, ["<|endoftext|>", "<|im_start|>", "<|im_end|>"], False, eos_token="<|im_end|>", pad_token="<|endoftext|>")
    torch.manual_seed(0)
    model = Qwen2ForCausalLM(Qwen2Config(vocab_size=size, hidden_size=64, num_hidden_layers=2, num_attention_heads=4, num_key_value_heads=2,
                                         intermediate_size=128, max_position_embeddings=8192, eos_token_id=2, pad_token_id=0))
    model.generation_config.eos_token_id = 2
    model.save_pretrained(folder)
    return folder
