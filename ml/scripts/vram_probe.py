"""Gate G1: which Qwen fits this card, how fast it answers, and how long training will take.

    python scripts/vram_probe.py            # đo những mô hình đã tải, ghi reports/vram_probe.md
    python scripts/vram_probe.py --size 3b

Every measurement runs in its own process, so memory of one never counts for the next. Nothing is downloaded.
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from settings import MODEL_REVISIONS, ROOT, code_version  # noqa: E402

CONFIGS = {"3b": ROOT / "train/configs/sft_3b_fallback.yaml", "7b": ROOT / "train/configs/sft_default.yaml"}
# Smallest first, so a small card gives useful numbers before it runs out of memory.
PLAN = [("3b", "answer", 4096), ("3b", "train", 4096), ("7b", "answer", 4096), ("7b", "train", 4096), ("7b", "train", 6144)]
ANSWER_TOKENS = 1000


def measure(size: str, kind: str, length: int) -> dict[str, Any]:
    """Runs in a child process."""
    import torch

    from train.sft_qlora import Example, SftConfig, add_lora, answer_loss, load_base

    config = SftConfig.load(CONFIGS[size], max_seq_length=length)
    started = time.perf_counter()
    tokenizer, model = load_base(config)
    result: dict[str, Any] = {"load_s": round(time.perf_counter() - started, 1)}
    # Ordinary tokens in random order: the content does not matter for memory or speed.
    ids = torch.randint(100, min(150_000, model.config.vocab_size), (length,), generator=torch.Generator().manual_seed(0)).tolist()

    if kind == "train":
        model = add_lora(model, config)
        weights = [parameter for parameter in model.parameters() if parameter.requires_grad]
        optimizer = torch.optim.AdamW(weights, lr=1e-5)
        times = []
        for _ in range(3):
            started = time.perf_counter()
            answer_loss(model, Example("probe", "probe", ids, ANSWER_TOKENS)).backward()
            torch.cuda.synchronize()
            times.append(time.perf_counter() - started)
        optimizer.step()
        result |= {"sample_s": round(min(times), 2), "tokens_per_s": round(length / min(times))}
    else:
        model.config.use_cache = True
        prompt = torch.tensor([ids[:length - 256]], device="cuda")
        times = []
        with torch.inference_mode():
            for new in (1, 129):
                started = time.perf_counter()
                model.generate(input_ids=prompt, attention_mask=torch.ones_like(prompt), max_new_tokens=new, min_new_tokens=new, do_sample=False,
                               pad_token_id=tokenizer.pad_token_id)
                times.append(time.perf_counter() - started)
        result |= {"read_s": round(times[0], 2), "tokens_per_s": round(128 / (times[1] - times[0]), 1)}

    free, total = torch.cuda.mem_get_info()
    return result | {"ok": True, "allocated_mb": torch.cuda.max_memory_allocated() // 2**20, "reserved_mb": torch.cuda.max_memory_reserved() // 2**20,
                     "card_used_mb": (total - free) // 2**20, "card_total_mb": total // 2**20}


def in_child(size: str, kind: str, length: int) -> dict[str, Any]:
    run = subprocess.run([sys.executable, __file__, "--child", size, kind, str(length)], capture_output=True, text=True, encoding="utf-8", errors="replace")
    row = {"model": size, "kind": kind, "length": length}
    if run.returncode == 0:
        return row | json.loads(run.stdout.strip().split("\n")[-1])
    lines = [line for line in run.stderr.strip().split("\n") if line.strip()]
    memory = "OutOfMemoryError" in run.stderr
    return row | {"ok": False, "error": "hết VRAM" if memory else (lines[-1][:300] if lines else "không rõ")}


def training_size() -> tuple[int, float, bool]:
    """Rows and mean length of the real silver set, or an assumption while there is none."""
    path = ROOT / "data/sft/silver_train.jsonl"
    if not path.is_file():
        return 2000, 3300, False
    rows = path.read_text(encoding="utf-8").splitlines()
    # About 2.6 characters per token for Vietnamese in the Qwen tokenizer.
    return len(rows), sum(map(len, rows)) / max(len(rows), 1) / 2.6, True


def verdict(rows: list[dict[str, Any]]) -> str:
    fits = {(row["model"], row["length"]) for row in rows if row["ok"] and row["kind"] == "train" and row["card_used_mb"] < 0.95 * row["card_total_mb"]}
    if ("7b", 6144) in fits:
        return "7B_OK"
    if ("7b", 4096) in fits:
        return "7B_TIGHT (max_seq_length 4096)"
    return "3B_ONLY" if ("3b", 4096) in fits else "KHÔNG ĐỦ VRAM ĐỂ TRAIN"


def text(rows: list[dict[str, Any]], machine: dict[str, Any]) -> str:
    count, length, real = training_size()
    lines = ["# Kết quả đo VRAM (Gate G1)", "", f"**Kết luận: {verdict(rows)}**", "",
             f"{machine['gpu']}, driver {machine['driver']}, torch {machine['torch']}, đo lúc {machine['time']}, mã {machine['code_version']}.", "",
             "| Mô hình | Việc | Token | Kết quả | VRAM của tiến trình | VRAM cả card | Tốc độ | Train 2 epoch, 1 seed |", "|---|---|---|---|---|---|---|---|"]
    for row in rows:
        name, kind = f"Qwen2.5-{row['model'].upper()}", "train" if row["kind"] == "train" else "trả lời"
        if not row["ok"]:
            lines.append(f"| {name} | {kind} | {row['length']} | {row['error']} | | | | |")
            continue
        speed = f"{row['sample_s']} giây/mẫu" if row["kind"] == "train" else f"{row['tokens_per_s']} token/giây, đọc prompt {row['read_s']} giây"
        hours = f"~{2 * count * length / row['tokens_per_s'] / 3600:.0f} giờ" if row["kind"] == "train" else ""
        lines.append(f"| {name} | {kind} | {row['length']} | được | {row['reserved_mb']} MB | {row['card_used_mb']}/{row['card_total_mb']} MB | {speed} | {hours} |")
    lines += ["", f"Thời gian train ước tính cho {count} mẫu, trung bình {length:.0f} token ({'dữ liệu silver đang có' if real else 'giả định, chưa có dữ liệu silver'}).",
              "Đo lại lần hai, VRAM lệch dưới 3% là đạt."]
    return "\n".join(lines) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--size", choices=list(CONFIGS), help="chỉ đo một cỡ mô hình")
    parser.add_argument("--child", nargs=3, help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.child:
        print(json.dumps(measure(args.child[0], args.child[1], int(args.child[2]))))
        return 0

    import torch

    from retrieval.encoder import model_folder
    from scripts.env_check import gpu
    from train.sft_qlora import SftConfig

    if not torch.cuda.is_available():
        print("Không thấy GPU NVIDIA. Chạy python scripts/env_check.py để biết thiếu gì.", file=sys.stderr)
        return 2

    rows = []
    for size, kind, length in PLAN:
        if args.size not in (None, size):
            continue
        name = SftConfig.load(CONFIGS[size]).model
        try:
            model_folder(name, MODEL_REVISIONS[name])
        except FileNotFoundError:
            if kind == "answer":
                print(f"Bỏ qua {name}: chưa tải (python scripts/download_models.py llm-{size})")
            continue
        print(f"{name}, {kind}, {length} token ...", flush=True)
        rows.append(in_child(size, kind, length))
        print("  ", json.dumps(rows[-1], ensure_ascii=False), flush=True)
    if not rows:
        return 1

    card = gpu()
    machine = {"gpu": f"{card.get('name')} {card.get('vram_mb')} MB", "driver": card.get("driver"), "torch": card.get("torch"),
               "time": datetime.now(timezone.utc).isoformat(timespec="seconds"), "code_version": code_version()}
    (ROOT / "reports/vram_probe.json").write_text(json.dumps({"machine": machine, "verdict": verdict(rows), "rows": rows}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    (ROOT / "reports/vram_probe.md").write_text(text(rows, machine), encoding="utf-8")
    print("\n" + text(rows, machine))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
