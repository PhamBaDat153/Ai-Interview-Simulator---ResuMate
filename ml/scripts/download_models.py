"""Download model weights ahead of time. The server itself never downloads anything.

    python scripts/download_models.py retrieval     # tìm việc, ~4.6 GB, chạy được trên máy cá nhân
    python scripts/download_models.py llm-7b        # Qwen2.5-7B-Instruct, chỉ trên máy lab
    python scripts/download_models.py llm-3b        # Qwen2.5-3B-Instruct, máy lab có dưới 12 GB VRAM
    python scripts/download_models.py retrieval --check

Files go to the Hugging Face cache (set HF_HOME to move it).
"""

from __future__ import annotations

import argparse
import os
import shutil
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from settings import MODEL_REVISIONS, UNUSED_MODEL_FILES  # noqa: E402

GROUPS = {
    "retrieval": ["BAAI/bge-m3", "BAAI/bge-reranker-v2-m3"],
    "llm-7b": ["Qwen/Qwen2.5-7B-Instruct"],
    "llm-3b": ["Qwen/Qwen2.5-3B-Instruct"],
}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("group", choices=GROUPS)
    parser.add_argument("--check", action="store_true", help="chỉ xem dung lượng và phần đã có, không tải")
    args = parser.parse_args()

    from fnmatch import fnmatch

    from huggingface_hub import HfApi, constants, snapshot_download

    cache = Path(os.environ.get("HF_HUB_CACHE", constants.HF_HUB_CACHE))
    home = cache
    while not home.exists():
        home = home.parent
    free = shutil.disk_usage(home).free

    for model in GROUPS[args.group]:
        revision = MODEL_REVISIONS[model]
        files = HfApi().model_info(model, revision=revision, files_metadata=True).siblings
        size = sum(item.size or 0 for item in files if not any(fnmatch(item.rfilename, rule) for rule in UNUSED_MODEL_FILES))
        print(f"{model}@{revision[:12]}: {size / 1e9:.2f} GB, ổ đĩa còn trống {free / 1e9:.0f} GB, thư mục {cache}", flush=True)

        if args.check:
            continue
        if free < size * 1.3:
            print("Không đủ dung lượng. Đặt HF_HOME sang ổ khác rồi chạy lại.", file=sys.stderr)
            return 1
        print("  ->", snapshot_download(model, revision=revision, ignore_patterns=UNUSED_MODEL_FILES), flush=True)

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
