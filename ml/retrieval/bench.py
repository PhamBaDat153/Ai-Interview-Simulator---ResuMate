"""Speed with many postings (task N-03: 5,000 postings, p95 under 300 ms on a GPU and under 2 s on a CPU).

    python -m retrieval.bench --n 5000
    python -m retrieval.bench --n 5000 --device cpu --queries 15

Writes reports/bench_<backend>_<device>.json.
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from dataclasses import replace

from eval.data import CVS, JOBS, read_jsonl
from eval.metrics import percentiles
from retrieval.index import Filters
from retrieval.job_store import Job, read_jobs
from retrieval.pipeline import Pipeline, Timer
from security.semantic_guard import Guard
from settings import ROOT, Settings, code_version

QUERIES = ["lập trình viên java", "ke toan tong hop", "data analyst sql", "nhân viên marketing Đà Nẵng", "react frontend", "kỹ sư devops kubernetes", "security engineer", "thực tập sinh kiểm thử"]


def postings(count: int) -> list[Job]:
    """The synthetic postings, repeated with other titles and numbers until there are enough."""
    jobs = read_jobs(JOBS)
    return [replace(jobs[index % len(jobs)], job_id=f"bench-{index}", title=f"{jobs[index % len(jobs)].title} #{index}") for index in range(count)]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--n", type=int, default=5000)
    parser.add_argument("--queries", type=int, default=40)
    parser.add_argument("--backend", choices=["hash", "bge"], default="bge")
    parser.add_argument("--device", choices=["auto", "cuda", "cpu"], default="auto")
    args = parser.parse_args(argv)

    started = time.perf_counter()
    pipeline = Pipeline.from_settings(Settings(retrieval_backend=args.backend, retrieval_device=args.device, index_dir=""))
    loaded = time.perf_counter()
    jobs = postings(args.n)
    # Building the index on a CPU takes half an hour and is not what this measures.
    builder = Pipeline.from_settings(Settings(retrieval_backend=args.backend, index_dir="")) if args.device == "cpu" else pipeline
    began = time.perf_counter()
    builder.index.rebuild(jobs)
    built = time.perf_counter()
    pipeline.index = builder.index
    guard = Guard(pipeline.encoder)

    cvs = [row["cv_text"] for row in read_jsonl(CVS)[::max(1, 600 // args.queries)]][:args.queries]
    everything = Filters(only_active=False)
    pipeline.search(QUERIES[0], everything, 20)
    pipeline.recommend(cvs[0], everything, 10)

    search, recommend, scan, steps = [], [], [], []
    for index, cv in enumerate(cvs):
        begin = time.perf_counter()
        pipeline.search(QUERIES[index % len(QUERIES)], everything, 20)
        middle = time.perf_counter()
        # Like one request to /v2/jobs/recommend: first the guard, then the matching.
        guard.scan(cv)
        scanned = time.perf_counter()
        timer = Timer()
        pipeline.recommend(cv, everything, 10, timer=timer)
        search.append((middle - begin) * 1000)
        scan.append((scanned - middle) * 1000)
        recommend.append((time.perf_counter() - middle) * 1000)
        steps.append(timer.ms)
    begin = time.perf_counter()
    pipeline.index.upsert(replace(jobs[0], title="Tin vừa sửa", updated_at="2027-01-01T00:00:00+00:00"))
    upsert = (time.perf_counter() - begin) * 1000

    device = getattr(pipeline.encoder, "device", "cpu").split(":")[0]
    torch = sys.modules.get("torch")
    report = {"postings": args.n, "queries": len(cvs), "provider": pipeline.provider, "device": device, "code_version": code_version(),
              "gpu": torch.cuda.get_device_name(0) if torch and device == "cuda" else None,
              "peak_vram_mb": torch.cuda.max_memory_allocated() // 2**20 if torch and device == "cuda" else None,
              "load_s": round(loaded - started, 1), "build_s": round(built - began, 1), "built_on": getattr(builder.encoder, "device", "cpu").split(":")[0],
              "upsert_ms": round(upsert, 1), "search_ms": percentiles(search), "recommend_ms": percentiles(recommend), "scan_ms": percentiles(scan),
              "recommend_steps_p50_ms": {name: percentiles([step[name] for step in steps], (50,))["p50"] for name in steps[0]}}
    path = ROOT / f"reports/bench_{args.backend}_{device}.json"
    path.write_text(json.dumps(report, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=1))
    limit = 300 if device == "cuda" else 2000
    print(f"N-03, tìm việc p95 < {limit} ms: {'ĐẠT' if report['search_ms']['p95'] < limit else 'CHƯA ĐẠT'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
