"""Ask a teacher model for answers, one prompt per line, and keep the ones that pass the service's own checks.

    python data/sft/teach.py prompts_start.jsonl answers_start.jsonl --model qwen2.5:14b

The default teacher runs locally in Ollama. Any OpenAI-compatible server works, but read the notes on the Gemini terms in
README.md first. The run can be stopped at any time and started again: finished prompts are skipped.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1]))

from llm.backends import Backend, ModelUnavailable, load_backend  # noqa: E402
from llm.prompts import Message  # noqa: E402
from llm.service import GenerateService, InvalidOutput  # noqa: E402
from security import pii_scrub  # noqa: E402
from settings import Settings  # noqa: E402

WORK = Path(os.environ.get("SFT_WORK", HERE / "work"))
WAITS = (5, 15, 30, 60, 120, 300)


class Pace:
    """At most ``per_minute`` calls start in any minute, over all threads."""

    def __init__(self, per_minute: float):
        self._gap = 60 / per_minute if per_minute else 0
        self._next = 0.0
        self._lock = threading.Lock()

    def wait(self) -> None:
        with self._lock:
            start = max(time.monotonic(), self._next)
            self._next = start + self._gap
        time.sleep(max(0.0, start - time.monotonic()))


def fingerprint(row: dict[str, Any]) -> str:
    """An answer only counts for the exact text it was given to; the website's prompts change now and then."""
    return hashlib.sha256(json.dumps([row.get("system"), row["messages"]], ensure_ascii=False, sort_keys=True).encode()).hexdigest()[:12]


def ask(service: GenerateService, row: dict[str, Any], pace: Pace) -> dict[str, Any]:
    """One answer, or the reason why there is none."""
    messages = [Message(message["role"], message["text"]) for message in row["messages"]]
    base = {"id": row["id"], "task": row["task"], "prompt": fingerprint(row), "teacher": service.backend.model}

    for wait in (*WAITS, None):
        pace.wait()
        try:
            result = service.generate(row["task"], row.get("system"), messages)
            return base | {"created_at": datetime.now(timezone.utc).isoformat(timespec="seconds"), "content": result.content,
                           "attempts": result.attempts, "grounding": result.grounding}
        except InvalidOutput as error:
            return base | {"failed": str(error)}
        except ModelUnavailable as error:
            # Overload and rate limits pass; a wrong key or model name does not.
            if wait is None or error.status in (400, 401, 403, 404):
                raise
            print(f"  {error}; thử lại sau {wait} giây", file=sys.stderr)
            time.sleep(wait)
    raise AssertionError("unreachable")


def finished(path: Path, retry_failed: bool) -> set[tuple[str, str]]:
    if not path.is_file():
        return set()
    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    return {(row["id"], row["prompt"]) for row in rows if "content" in row or not retry_failed}


def personal_data(row: dict[str, Any]) -> bool:
    """Only synthetic CVs may leave this machine. Placeholders such as [EMAIL_1] are fine, real values are not."""
    found = pii_scrub.scrub("\n".join(message["text"] for message in row["messages"]), "JD").counts
    return any(found.get(kind) for kind in ("EMAIL", "PHONE", "ID_NUMBER"))


def run(backend: Backend, rows: list[dict[str, Any]], out: Path, *, rpm: float = 0, parallel: int = 1, retry_failed: bool = False) -> int:
    done = finished(out, retry_failed)
    pending = [row for row in rows if (row["id"], fingerprint(row)) not in done]
    leaking = [row["id"] for row in pending if personal_data(row)]
    if leaking:
        raise SystemExit(f"Dừng: {len(leaking)} prompt có vẻ chứa dữ liệu cá nhân thật, ví dụ {leaking[0]}. Chỉ được gửi CV mô phỏng.")

    service, pace = GenerateService(backend, queue=parallel, parallel=parallel), Pace(rpm)
    started, kept = time.monotonic(), 0
    print(f"{len(rows) - len(pending)} đã xong, còn {len(pending)} prompt, mô hình {backend.model}")

    with out.open("a", encoding="utf-8", newline="\n") as file, ThreadPoolExecutor(parallel) as pool:
        for number, answer in enumerate(pool.map(lambda row: ask(service, row, pace), pending), start=1):
            file.write(json.dumps(answer, ensure_ascii=False) + "\n")
            file.flush()
            kept += "content" in answer
            if number % 20 == 0 or number == len(pending):
                each = (time.monotonic() - started) / number
                print(f"{number}/{len(pending)}  dùng được {kept}  {each:.1f} giây/mẫu  còn khoảng {each * (len(pending) - number) / 60:.0f} phút")
    return kept


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("prompts", help="tên tệp trong data/sft/work, hoặc đường dẫn")
    parser.add_argument("answers")
    parser.add_argument("--model", default="qwen2.5:14b")
    parser.add_argument("--base-url", default="http://127.0.0.1:11434/v1")
    parser.add_argument("--key-env", default="", help="tên biến môi trường chứa API key, không phải bản thân key")
    parser.add_argument("--rpm", type=float, default=0, help="số lần gọi tối đa mỗi phút, 0 là không giới hạn")
    parser.add_argument("--parallel", type=int, default=1)
    parser.add_argument("--context", type=int, default=16_384)
    parser.add_argument("--limit", type=int, help="chỉ hỏi chừng này prompt đầu, để thử")
    parser.add_argument("--retry-failed", action="store_true")
    parser.add_argument("--stub", action="store_true", help="câu trả lời giả để thử quy trình, không dùng để huấn luyện")
    args = parser.parse_args()

    if args.key_env and not os.environ.get(args.key_env):
        parser.error(f"biến môi trường {args.key_env} chưa có giá trị")
    backend = load_backend(Settings(llm_backend="stub" if args.stub else "openai", llm_model=args.model, llm_base_url=args.base_url,
                                    llm_api_key=os.environ.get(args.key_env, "") if args.key_env else "",
                                    llm_context=args.context, llm_max_output=4_096, llm_timeout=600))
    rows = [json.loads(line) for line in (WORK / args.prompts).read_text(encoding="utf-8").splitlines() if line.strip()]
    # The generator already knows the right answers for these.
    rows = [row for row in rows if row["task"] != "jd_structure"][:args.limit]
    try:
        run(backend, rows, WORK / args.answers, rpm=args.rpm, parallel=args.parallel, retry_failed=args.retry_failed)
    except ModelUnavailable as error:
        print(f"Không gọi được mô hình: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
