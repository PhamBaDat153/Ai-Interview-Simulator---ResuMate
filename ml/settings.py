"""Settings of the ML service, read from environment variables (or ml/.env).

ML_PROFILE picks a set of defaults; any single value can still be overridden.

| Profile   | Retrieval            | Language model                     | Where                          |
|-----------|----------------------|------------------------------------|--------------------------------|
| dev       | offline hash encoder | canned answers, clearly labelled   | tests, machines without models |
| retrieval | bge-m3 + reranker    | canned answers                     | laptops; the website uses Gemini |
| p7b       | bge-m3 + reranker    | Qwen2.5-7B (+ LoRA)                | lab GPU with 16 GB             |
| p3b       | bge-m3 + reranker    | Qwen2.5-3B (+ LoRA)                | lab GPU with 8 GB              |
"""

from __future__ import annotations

import hashlib
import os
from dataclasses import dataclass, fields
from functools import lru_cache
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent

# Pinned so that everyone, and every paper table, uses the same weights.
MODEL_REVISIONS = {
    "BAAI/bge-m3": "5617a9f61b028005a4858fdac845db406aefb181",
    "BAAI/bge-reranker-v2-m3": "953dc6f6f85a1b2dbfca4c34a2796e7dde08d41e",
    "Qwen/Qwen2.5-7B-Instruct": "a09a35458c702b33eeacc393d103063234e8bc28",
    "Qwen/Qwen2.5-3B-Instruct": "aa8e72537993ba99e69dfaafa59ed015b17504d1",
}

# Never downloaded: documentation, and the ONNX copy of the bge-m3 weights.
UNUSED_MODEL_FILES = ["onnx/*", "imgs/*", "assets/*", "*.md", ".gitattributes", "*.jpg"]

PROFILES: dict[str, dict[str, Any]] = {
    "dev": {},
    "retrieval": {"retrieval_backend": "bge"},
    "p7b": {"retrieval_backend": "bge", "llm_backend": "transformers", "llm_model": "Qwen/Qwen2.5-7B-Instruct"},
    "p3b": {"retrieval_backend": "bge", "llm_backend": "transformers", "llm_model": "Qwen/Qwen2.5-3B-Instruct"},
}


@dataclass(frozen=True)
class Settings:
    profile: str = "dev"
    token: str = ""

    # hash | bge
    retrieval_backend: str = "hash"
    # auto | cuda | cpu
    retrieval_device: str = "auto"
    pipeline_config: str = ""
    index_dir: str = str(ROOT / "indexes")
    # Jobs loaded when there is no saved index. The website replaces them on its first sync.
    seed_file: str = ""

    # stub | transformers | openai
    llm_backend: str = "stub"
    llm_model: str = ""
    # Folder of a trained LoRA adapter.
    llm_adapter: str = ""
    # OpenAI-compatible server: Ollama, vLLM, llama.cpp, LM Studio.
    llm_base_url: str = "http://127.0.0.1:11434/v1"
    llm_api_key: str = ""
    llm_context: int = 16_384
    llm_max_output: int = 3_072
    llm_timeout: float = 110.0
    # Requests allowed to wait for the GPU before the service answers "busy".
    llm_queue: int = 6

    max_text_chars: int = 100_000
    max_body_bytes: int = 4_000_000
    max_rebuild_bytes: int = 100_000_000

    @classmethod
    def from_env(cls, environ: dict[str, str] | None = None) -> "Settings":
        env = dict(_dotenv(ROOT / ".env")) | dict(os.environ) if environ is None else environ
        profile = (env.get("ML_PROFILE") or "dev").strip().lower()
        if profile not in PROFILES:
            raise ValueError(f"ML_PROFILE phải là một trong: {', '.join(PROFILES)}")

        values: dict[str, Any] = dict(PROFILES[profile], profile=profile, token=(env.get("INTERNAL_ML_TOKEN") or "").strip())
        for item in fields(cls):
            raw = env.get("ML_" + item.name.upper())
            if item.name not in ("profile", "token") and raw is not None and raw.strip():
                values[item.name] = type(item.default)(raw.strip())
        return cls(**values)


def _dotenv(path: Path) -> list[tuple[str, str]]:
    if not path.is_file():
        return []
    lines = [line.strip() for line in path.read_text(encoding="utf-8").splitlines()]
    pairs = [line.split("=", 1) for line in lines if line and not line.startswith("#") and "=" in line]
    return [(key.strip(), value.strip().strip('"').strip("'")) for key, value in pairs]


@lru_cache(maxsize=1)
def code_version() -> str:
    """Hash of the code and settings behind every answer, so scores and reports can be traced to them.

    The same code has the same version on every machine, in a container and before it is committed.
    Tests, evaluation scripts and data do not count.
    """
    files = list(ROOT.glob("*.py"))
    for folder in ("llm", "retrieval", "schemas", "security", "serve", "xai"):
        files += [path for path in (ROOT / folder).rglob("*") if path.suffix in {".py", ".yaml", ".json"}]
    digest = hashlib.sha256()
    for name, path in sorted((path.relative_to(ROOT).as_posix(), path) for path in files):
        digest.update(name.encode() + b"\0" + path.read_bytes().replace(b"\r\n", b"\n") + b"\0")
    return digest.hexdigest()[:12]

