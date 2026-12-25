"""QLoRA fine-tuning of Qwen2.5 on the silver data (tasks N-07 and N-08). Only run it on the lab machine.

    python -m train.sft_qlora --config train/configs/sft_default.yaml --smoke      # N-07: 100 mẫu, 1 epoch
    python -m train.sft_qlora --config train/configs/sft_default.yaml --seed 42    # N-08, lặp lại với seed 13 và 1234

A plain PyTorch loop with PEFT and bitsandbytes. Three things differ from the usual trainer, because our prompts are long
(3,000 to 5,000 tokens) and the lab card is small:
- a prompt that does not fit loses the end of the CV or posting, never the rules and never the answer;
- the vocabulary-sized output layer only runs on the answer, which saves several GB;
- frozen layers stay in 16 bit instead of being cast to 32 bit.

An interrupted run continues where it stopped when the same command is given again.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import shutil
import sys
import time
from dataclasses import asdict, dataclass, field, replace
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Iterable

import numpy as np

from llm.prompts import Message, shorten
from settings import MODEL_REVISIONS, ROOT, code_version


@dataclass(frozen=True)
class SftConfig:
    model: str
    output_dir: str
    max_seq_length: int = 6144
    load_in_4bit: bool = True
    lora_r: int = 16
    lora_alpha: int = 32
    lora_dropout: float = 0.05
    target_modules: tuple[str, ...] = ("q_proj", "k_proj", "v_proj", "o_proj")
    learning_rate: float = 2e-4
    warmup_ratio: float = 0.03
    weight_decay: float = 0.01
    max_grad_norm: float = 1.0
    gradient_accumulation_steps: int = 16
    epochs: int = 2
    # In optimizer steps.
    eval_every: int = 25
    eval_rows: int = 60
    seed: int = 42
    train_file: str = "data/sft/silver_train.jsonl"
    dev_file: str = "data/sft/silver_dev.jsonl"

    @classmethod
    def load(cls, path: Path | str, **changes: Any) -> "SftConfig":
        import yaml

        raw = yaml.safe_load(Path(path).read_text(encoding="utf-8"))
        raw["target_modules"] = tuple(raw.get("target_modules", cls.target_modules))
        return replace(cls(**raw), **{key: value for key, value in changes.items() if value is not None})


# ===================== Data =====================


@dataclass(frozen=True)
class Example:
    id: str
    task: str
    ids: list[int]
    # Length of the answer, including the end-of-turn token. It is always the end of ``ids``.
    answer: int


def encode(tokenizer: Any, row: dict[str, Any], max_length: int) -> Example | None:
    """None when even the shortest version of the prompt does not fit."""
    answer = tokenizer(row["completion"], add_special_tokens=False)["input_ids"] + [tokenizer.eos_token_id]
    messages = [Message(item["role"], item["content"]) for item in row["messages"]]
    fitted = shorten(messages, lambda text: len(tokenizer(text, add_special_tokens=False)["input_ids"]), max_length - len(answer) - 64)
    if fitted is None:
        return None
    prompt = tokenizer.apply_chat_template([{"role": item.role, "content": item.text} for item in fitted], add_generation_prompt=True,
                                           return_dict=True)["input_ids"]
    return Example(row["id"], row["task"], list(prompt) + answer, len(answer)) if len(prompt) + len(answer) <= max_length else None


def load_examples(tokenizer: Any, path: Path, max_length: int, limit: int | None = None) -> list[Example]:
    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    if limit:
        rows = balanced(rows, limit)
    examples = [encode(tokenizer, row, max_length) for row in rows]
    if None in examples:
        print(f"{examples.count(None)}/{len(rows)} mẫu trong {path.name} quá dài cho {max_length} token, đã bỏ")
    return [item for item in examples if item is not None]


def balanced(rows: list[dict[str, Any]], limit: int) -> list[dict[str, Any]]:
    """The first rows of every task in turn."""
    by_task: dict[str, list[dict[str, Any]]] = {}
    for row in rows:
        by_task.setdefault(row["task"], []).append(row)
    mixed = [part[index] for index in range(max(map(len, by_task.values()), default=0)) for part in by_task.values() if index < len(part)]
    return mixed[:limit]


# ===================== Model =====================


def load_base(config: SftConfig) -> tuple[Any, Any]:
    import torch
    from transformers import AutoModelForCausalLM, AutoTokenizer, BitsAndBytesConfig

    from retrieval.encoder import model_folder

    folder = model_folder(config.model, MODEL_REVISIONS.get(config.model))
    cuda = torch.cuda.is_available()
    dtype = torch.bfloat16 if cuda and torch.cuda.is_bf16_supported() else torch.float32
    quantization = BitsAndBytesConfig(load_in_4bit=True, bnb_4bit_quant_type="nf4", bnb_4bit_use_double_quant=True,
                                      bnb_4bit_compute_dtype=dtype) if cuda and config.load_in_4bit else None
    model = AutoModelForCausalLM.from_pretrained(folder, dtype=dtype, quantization_config=quantization, device_map={"": 0} if cuda else None)
    model.config.use_cache = False
    return AutoTokenizer.from_pretrained(folder), model


def add_lora(model: Any, config: SftConfig) -> Any:
    from peft import LoraConfig, get_peft_model

    for parameter in model.parameters():
        parameter.requires_grad_(False)
    model.gradient_checkpointing_enable(gradient_checkpointing_kwargs={"use_reentrant": False})
    # Checkpointing needs one input that carries gradients, and all embeddings are frozen.
    model.enable_input_require_grads()
    return get_peft_model(model, LoraConfig(r=config.lora_r, lora_alpha=config.lora_alpha, lora_dropout=config.lora_dropout,
                                            target_modules=list(config.target_modules), task_type="CAUSAL_LM"))


def answer_loss(model: Any, example: Example) -> Any:
    """Mean cross-entropy over the answer; the prompt is only read."""
    import torch

    ids = torch.tensor([example.ids], device=model.device)
    with torch.autocast(model.device.type, dtype=torch.bfloat16, enabled=model.device.type == "cuda"):
        # Position i predicts token i + 1, so one position before the answer is needed as well.
        logits = model(input_ids=ids, attention_mask=torch.ones_like(ids), logits_to_keep=example.answer + 1).logits
    return torch.nn.functional.cross_entropy(logits[0, :-1].float(), ids[0, -example.answer:])


# ===================== Training =====================


@dataclass
class Progress:
    step: int = 0
    best: float = math.inf
    history: list[dict[str, float]] = field(default_factory=list)
    seconds: float = 0.0


def train(config: SftConfig, *, limit: int | None = None, max_steps: int | None = None) -> dict[str, Any]:
    import torch

    out = _path(config.output_dir) / f"seed{config.seed}"
    torch.manual_seed(config.seed)
    tokenizer, base = load_base(config)
    train_rows = load_examples(tokenizer, _path(config.train_file), config.max_seq_length, limit)
    dev_rows = load_examples(tokenizer, _path(config.dev_file), config.max_seq_length, config.eval_rows)
    if not train_rows or not dev_rows:
        raise SystemExit("Chưa có dữ liệu huấn luyện. Chạy các bước trong data/sft/README.md trước.")

    size = config.gradient_accumulation_steps
    # The whole order is fixed by the seed, so a restart only needs the number of finished steps.
    order = np.concatenate([np.random.default_rng([config.seed, epoch]).permutation(len(train_rows)) for epoch in range(config.epochs)])
    total = min(max(1, len(order) // size), max_steps or sys.maxsize)
    model, progress = add_lora(base, config), Progress()
    weights = [parameter for parameter in model.parameters() if parameter.requires_grad]
    optimizer = torch.optim.AdamW(weights, lr=config.learning_rate, weight_decay=config.weight_decay)
    identity = _identity(config, total)
    if (out / "last/state.pt").is_file():
        progress = _resume(model, optimizer, out / "last", identity)
        print(f"Tiếp tục từ bước {progress.step}/{total}")

    print(f"{len(train_rows)} mẫu train, {len(dev_rows)} mẫu dev, {total} bước, "
          f"{sum(p.numel() for p in weights) / 1e6:.1f} triệu trọng số LoRA, dài nhất {max(len(row.ids) for row in train_rows)} token")
    started, warmup = time.monotonic() - progress.seconds, max(1, round(total * config.warmup_ratio))

    while progress.step < total:
        batch = [train_rows[index] for index in order[progress.step * size:(progress.step + 1) * size]]
        rate = config.learning_rate * _schedule(progress.step, warmup, total)
        for group in optimizer.param_groups:
            group["lr"] = rate

        model.train()
        losses = []
        for example in batch:
            loss = answer_loss(model, example)
            if not torch.isfinite(loss):
                raise SystemExit(f"Loss không còn là số ở mẫu {example.id}. Giảm learning_rate rồi chạy lại.")
            (loss / len(batch)).backward()
            losses.append(float(loss))
        torch.nn.utils.clip_grad_norm_(weights, config.max_grad_norm)
        optimizer.step()
        optimizer.zero_grad(set_to_none=True)

        progress.step += 1
        progress.seconds = time.monotonic() - started
        entry = {"step": progress.step, "train_loss": float(np.mean(losses)), "learning_rate": rate}
        if progress.step % config.eval_every == 0 or progress.step == total:
            entry["dev_loss"] = evaluate(model, dev_rows)
            if entry["dev_loss"] < progress.best:
                progress.best = entry["dev_loss"]
                model.save_pretrained(out)
            progress.history.append(entry)
            _save(model, optimizer, out / "last", identity, progress)
        else:
            progress.history.append(entry)
        left = progress.seconds / progress.step * (total - progress.step)
        print(f"bước {progress.step}/{total}  train {entry['train_loss']:.3f}" + (f"  dev {entry['dev_loss']:.3f}" if "dev_loss" in entry else "")
              + f"  còn khoảng {left / 3600:.1f} giờ", flush=True)

    report = {**identity, "finished_at": datetime.now(timezone.utc).isoformat(timespec="seconds"), "hours": round(progress.seconds / 3600, 2),
              "best_dev_loss": round(progress.best, 4), "peak_vram_mb": torch.cuda.max_memory_allocated() // 2**20 if torch.cuda.is_available() else 0,
              "gpu": torch.cuda.get_device_name(0) if torch.cuda.is_available() else "cpu", "adapter_sha256": _sha(out / "adapter_model.safetensors"),
              "history": progress.history}
    (out / "training.json").write_text(json.dumps(report, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    tokenizer.save_pretrained(out)
    shutil.rmtree(out / "last", ignore_errors=True)
    print(f"Xong: adapter tốt nhất (dev loss {progress.best:.3f}) nằm ở {out}")
    return report


def evaluate(model: Any, rows: Iterable[Example]) -> float:
    import torch

    model.eval()
    with torch.no_grad():
        return float(np.mean([float(answer_loss(model, row)) for row in rows]))


def _schedule(step: int, warmup: int, total: int) -> float:
    """Linear warm-up, then cosine to zero."""
    if step < warmup:
        return (step + 1) / warmup
    return 0.5 * (1 + math.cos(math.pi * (step - warmup) / max(1, total - warmup)))


# ===================== Files =====================


def _path(name: str) -> Path:
    return Path(name) if Path(name).is_absolute() else ROOT / name


def _identity(config: SftConfig, total: int) -> dict[str, Any]:
    """What a result depends on. A saved state with another identity is not continued."""
    return {"config": json.loads(json.dumps(asdict(config))), "revision": MODEL_REVISIONS.get(config.model), "steps": total,
            "code_version": code_version(), "train_sha256": _sha(_path(config.train_file)), "dev_sha256": _sha(_path(config.dev_file))}


def _sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest() if path.is_file() else ""


def _save(model: Any, optimizer: Any, folder: Path, identity: dict[str, Any], progress: Progress) -> None:
    import torch

    model.save_pretrained(folder)
    torch.save({"optimizer": optimizer.state_dict(), "identity": identity, "progress": asdict(progress)}, folder / "state.tmp")
    (folder / "state.tmp").replace(folder / "state.pt")


def _resume(model: Any, optimizer: Any, folder: Path, identity: dict[str, Any]) -> Progress:
    import torch
    from peft import set_peft_model_state_dict
    from safetensors.torch import load_file

    state = torch.load(folder / "state.pt", map_location="cpu", weights_only=True)
    changed = [key for key in ("config", "steps", "train_sha256", "dev_sha256") if state["identity"][key] != identity[key]]
    if changed:
        raise SystemExit(f"{folder} là của một lần chạy khác ({', '.join(changed)} đã đổi). Đổi output_dir hoặc tự xoá thư mục đó.")
    set_peft_model_state_dict(model, load_file(folder / "adapter_model.safetensors"))
    optimizer.load_state_dict(state["optimizer"])
    return Progress(**state["progress"])


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--config", type=Path, default=ROOT / "train/configs/sft_default.yaml")
    parser.add_argument("--seed", type=int)
    parser.add_argument("--smoke", action="store_true", help="100 mẫu, 1 epoch, để chắc chắn mọi thứ chạy trước khi train thật")
    parser.add_argument("--max-steps", type=int)
    args = parser.parse_args(argv)

    import torch

    if not torch.cuda.is_available():
        print("Không thấy GPU NVIDIA. Bước này chỉ chạy trên máy lab, xem mục Huấn luyện Qwen trong ml/README.md.", file=sys.stderr)
        return 2

    config = SftConfig.load(args.config, seed=args.seed)
    if args.smoke:
        config = replace(config, output_dir=config.output_dir + "_smoke", epochs=1, gradient_accumulation_steps=4, eval_every=5, eval_rows=20)
    try:
        train(config, limit=100 if args.smoke else None, max_steps=args.max_steps)
    except torch.cuda.OutOfMemoryError:
        print(f"Hết VRAM với max_seq_length={config.max_seq_length}. Tắt chương trình khác đang dùng GPU, giảm max_seq_length còn "
              f"{config.max_seq_length * 2 // 3}, hoặc dùng train/configs/sft_3b_fallback.yaml.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
