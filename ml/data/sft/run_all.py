"""The whole silver set with one command. Stop it at any time and give the same command again: finished answers are kept.

    python data/sft/run_all.py --stub                  # thử cả quy trình với câu trả lời giả, khoảng 2 phút
    python data/sft/run_all.py --model qwen2.5:14b     # chạy thật, cần Ollama đang bật và JDK 25

Other options go to teach.py. The rehearsal works in its own folder (work_stub) and never touches the real data.
"""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ML = HERE.parents[1]
WEBSITE = ML.parent / "Source"


def python(work: Path, *arguments: str) -> None:
    print(f"\n> python {' '.join(arguments)}", flush=True)
    run = subprocess.run([sys.executable, *arguments], cwd=ML, env=os.environ | {"SFT_WORK": str(work), "PYTHONUTF8": "1"})
    if run.returncode:
        raise SystemExit(f"Dừng ở bước trên (mã {run.returncode}). Sửa xong thì chạy lại đúng lệnh cũ, phần đã làm được giữ nguyên.")


def java_version() -> int:
    java = Path(os.environ["JAVA_HOME"], "bin", "java") if os.environ.get("JAVA_HOME") else "java"
    try:
        text = subprocess.run([str(java), "-version"], capture_output=True, text=True).stderr
    except OSError:
        return 0
    found = re.search(r'version "(\d+)', text)
    return int(found[1]) if found else 0


def export(work: Path, *stages: str) -> None:
    """The website itself writes the prompts, so that training never differs from what the model sees later."""
    for stage in stages:
        source, target = work / f"requests_{stage}.jsonl", work / f"prompts_{stage}.jsonl"
        print(f"\n> website viết prompt cho {source.name}", flush=True)
        maven = str(WEBSITE / ("mvnw.cmd" if os.name == "nt" else "mvnw"))
        before = target.stat().st_mtime_ns if target.is_file() else 0
        run = subprocess.run([maven, "-B", "-q", "-ntp", "test", "-Dtest=PromptExportTest", f"-Dprompts.in={source}", f"-Dprompts.out={target}"],
                             cwd=WEBSITE, capture_output=True, text=True, encoding="utf-8", errors="replace")
        if run.returncode or not target.is_file() or target.stat().st_mtime_ns == before:
            raise SystemExit("Website không xuất được prompt:\n" + (run.stdout + run.stderr)[-3000:])


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--stub", action="store_true", help="câu trả lời giả, chỉ vài chục mẫu")
    args, teacher = parser.parse_known_args()

    if java_version() < 25:
        raise SystemExit("Cần JDK 25 để website viết prompt. Cài xong, mở lại terminal và kiểm tra bằng: java -version")
    work = HERE / ("work_stub/work" if args.stub else "work")
    work.mkdir(parents=True, exist_ok=True)
    few = ["--evaluations", "30", "--plans", "12", "--postings", "10", "--gold-interviews", "3"] if args.stub else []
    teacher += ["--stub"] if args.stub else []

    python(work, "data/sft/make_requests.py", "start", *few)
    export(work, "start")
    python(work, "data/sft/teach.py", "prompts_start.jsonl", "answers_start.jsonl", *teacher)
    python(work, "data/sft/make_requests.py", "interviews")
    python(work, "data/sft/teach.py", "prompts_interviews.jsonl", "answers_interviews.jsonl", *teacher)
    python(work, "data/sft/make_requests.py", "turns")
    python(work, "data/sft/make_requests.py", "gold")
    export(work, "turns", "gold")
    python(work, "data/sft/teach.py", "prompts_turns.jsonl", "answers_turns.jsonl", *teacher)
    python(work, "data/sft/build_sft.py")
    if not args.stub:
        python(work, "data/check_leakage.py")
    print(f"\nXong. Xem {work.parent / 'SILVER_STATS.md'} trước khi train.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
