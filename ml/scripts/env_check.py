"""Is this machine ready, and for what? Downloads nothing and changes nothing.

    python scripts/env_check.py            # bảng đọc nhanh
    python scripts/env_check.py --json     # để dán vào báo cáo
"""

from __future__ import annotations

import argparse
import json
import platform
import re
import shutil
import subprocess
import sys
import urllib.request
from importlib import metadata
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from settings import MODEL_REVISIONS, ROOT  # noqa: E402

BASE = ["fastapi", "uvicorn", "pydantic", "numpy", "pyyaml", "jsonschema", "rank-bm25"]
GPU = ["torch", "transformers", "peft", "accelerate", "bitsandbytes"]
OPTIONAL = {"xgrammar": "ép mô hình luôn trả JSON đúng định dạng", "scipy": "kiểm định thống kê khi đánh giá", "scikit-learn": "kiểm định và hiệu chỉnh"}


def command(*args: str) -> str:
    if not shutil.which(args[0]):
        return ""
    try:
        run = subprocess.run(args, capture_output=True, text=True, timeout=20, encoding="utf-8", errors="replace")
        return (run.stdout or run.stderr).strip()
    except (OSError, subprocess.SubprocessError):
        return ""


def version(package: str) -> str | None:
    try:
        return metadata.version(package)
    except metadata.PackageNotFoundError:
        return None


def gpu() -> dict[str, Any]:
    line = command("nvidia-smi", "--query-gpu=name,memory.total,memory.free,driver_version", "--format=csv,noheader,nounits").split("\n")[0]
    parts = [part.strip() for part in line.split(",")]
    result: dict[str, Any] = {"driver_sees": parts[0], "vram_mb": int(parts[1]), "free_mb": int(parts[2]), "driver": parts[3]} if len(parts) == 4 else {}
    if not version("torch"):
        return result | {"torch": None}

    import torch

    result |= {"torch": torch.__version__, "cuda_build": torch.version.cuda, "cuda_available": torch.cuda.is_available()}
    if torch.cuda.is_available():
        result |= {"name": torch.cuda.get_device_name(0), "compute_capability": ".".join(map(str, torch.cuda.get_device_capability(0))),
                   "bf16": torch.cuda.is_bf16_supported()}
        try:
            # A wheel that is too old for the card is "available" and fails on the first real operation.
            value = torch.ones(256, 256, device="cuda", dtype=torch.float16)
            result["computes"] = bool(((value @ value)[0, 0] == 256).item())
        except RuntimeError as error:
            result["computes"], result["error"] = False, str(error).split("\n")[0]
        if version("bitsandbytes") and result["computes"]:
            try:
                import bitsandbytes

                layer = bitsandbytes.nn.Linear4bit(64, 64, compute_dtype=torch.float16).cuda()
                result["four_bit"] = bool(torch.isfinite(layer(torch.ones(1, 64, device="cuda", dtype=torch.float16))).all())
            except Exception as error:  # noqa: BLE001 - any failure here means "4-bit does not work"
                result["four_bit"], result["error"] = False, f"{type(error).__name__}: {error}".split("\n")[0]
    return result


def models() -> dict[str, bool]:
    if not version("huggingface_hub"):
        return {name: False for name in MODEL_REVISIONS}
    from retrieval.encoder import model_folder

    found = {}
    for name, revision in MODEL_REVISIONS.items():
        try:
            model_folder(name, revision)
            found[name] = True
        except (FileNotFoundError, OSError, ValueError):
            found[name] = False
    return found


def ollama() -> list[str] | None:
    """Names of the installed models; None when Ollama is not running."""
    try:
        with urllib.request.urlopen("http://127.0.0.1:11434/api/tags", timeout=2) as response:
            return [item["name"] for item in json.loads(response.read()).get("models", [])]
    except (OSError, ValueError):
        return None


def report() -> dict[str, Any]:
    java = re.search(r'version "([\d.]+)', command("java", "-version"))
    return {"python": platform.python_version(), "system": platform.platform(), "java": java[1] if java else None,
            "disk_free_gb": round(shutil.disk_usage(ROOT).free / 1e9), "gpu": gpu(),
            "packages": {name: version(name) for name in [*BASE, *GPU, *OPTIONAL]}, "models": models(), "ollama": ollama()}


def advice(data: dict[str, Any]) -> list[str]:
    """What to do next, most basic problem first."""
    card, packages = data["gpu"], data["packages"]
    steps = []
    if missing := [name for name in BASE if not packages[name]]:
        steps.append(f"Cài gói cơ bản (thiếu {', '.join(missing)}): pip install -r requirements.txt")
    if "vram_mb" not in card:
        return steps + ["Máy không có GPU NVIDIA hoặc chưa cài driver: chỉ dùng được ML_PROFILE=dev."]
    if not card.get("torch"):
        return steps + ["Chưa có PyTorch: xem mục cài đặt trong requirements-gpu.txt"]
    if not card.get("cuda_available"):
        return steps + ["PyTorch đang là bản CPU. Gỡ ra rồi cài bản CUDA: xem requirements-gpu.txt"]
    if not card.get("computes"):
        return steps + [f"PyTorch {card['torch']} không chạy được trên {card['name']} (dòng RTX 50 cần bản cu128 trở lên): {card.get('error', '')}"]
    if missing := [name for name in GPU if not packages[name]]:
        steps.append(f"Thiếu {', '.join(missing)}: pip install -r requirements-gpu.txt")
    elif not card.get("four_bit"):
        steps.append(f"bitsandbytes chưa chạy được 4-bit nên chưa train được: {card.get('error', '')}")

    if card["vram_mb"] < 7_500:
        steps.append(f"{card['vram_mb'] / 1024:.0f} GB VRAM chỉ đủ cho tìm kiếm và so khớp: dùng ML_PROFILE=retrieval, để mô hình ngôn ngữ cho máy lab")
        if not data["models"]["BAAI/bge-m3"] or not data["models"]["BAAI/bge-reranker-v2-m3"]:
            steps.append("Tải mô hình tìm kiếm: python scripts/download_models.py retrieval")
        return steps

    big = card["vram_mb"] >= 15_000
    llm = "Qwen/Qwen2.5-7B-Instruct" if big else "Qwen/Qwen2.5-3B-Instruct"
    steps.append(f"{card['vram_mb'] / 1024:.0f} GB VRAM: dùng {llm.split('/')[1]} ({'ML_PROFILE=p7b' if big else 'ML_PROFILE=p3b'})")
    if not data["models"]["BAAI/bge-m3"] or not data["models"]["BAAI/bge-reranker-v2-m3"]:
        steps.append("Tải mô hình tìm kiếm: python scripts/download_models.py retrieval")
    if not data["models"][llm]:
        steps.append(f"Tải mô hình ngôn ngữ: python scripts/download_models.py {'llm-7b' if big else 'llm-3b'}")
    if data["disk_free_gb"] < 40:
        steps.append(f"Ổ đĩa chỉ còn {data['disk_free_gb']} GB, nên có ít nhất 40 GB")
    return steps


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()
    data = report()
    if args.json:
        print(json.dumps(data | {"next": advice(data)}, ensure_ascii=False, indent=2))
        return 0

    card = data["gpu"]
    yes = {True: "có", False: "KHÔNG", None: "chưa thử"}
    print(f"Python {data['python']}, Java {data['java'] or 'chưa có'}, ổ đĩa trống {data['disk_free_gb']} GB, {data['system']}")
    print(f"GPU: {card.get('driver_sees', 'không thấy')}" + (f", {card['vram_mb']} MB (trống {card['free_mb']}), driver {card['driver']}" if "vram_mb" in card else ""))
    if card.get("torch"):
        print(f"PyTorch {card['torch']}, tính được trên GPU: {yes[card.get('computes')]}, 4-bit: {yes[card.get('four_bit')]}, "
              f"kiến trúc {card.get('compute_capability', '?')}")
    print("Gói: " + ", ".join(f"{name} {number or 'THIẾU'}" for name, number in data["packages"].items()))
    for name, about in OPTIONAL.items():
        if not data["packages"][name]:
            print(f"  (nên có {name}: {about})")
    print("Mô hình trên máy: " + ", ".join(f"{name.split('/')[1]} {'có' if found else 'chưa'}" for name, found in data["models"].items()))
    print("Ollama: " + ("không chạy" if data["ollama"] is None else ", ".join(data["ollama"]) or "đang chạy, chưa có mô hình"))
    print("\nViệc tiếp theo:")
    for number, step in enumerate(advice(data), start=1):
        print(f"  {number}. {step}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
