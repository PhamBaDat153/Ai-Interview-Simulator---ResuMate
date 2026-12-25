"""FastAPI application. Request and response text is never logged, not even in error messages.

Status codes the website relies on (MlClient.translate): 400 malformed, 401 wrong token, 413 too long,
422 nothing left after removing instructions aimed at the AI, 429 busy, 5xx unavailable.
"""

from __future__ import annotations

import hmac
import logging
import threading
import time
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any

from fastapi import FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from llm.backends import LlmError, ModelUnavailable, PromptTooLong, load_backend
from llm.prompts import Message
from llm.service import Busy, GenerateService, InvalidOutput
from retrieval.coverage import CvVectors
from retrieval.index import Filters
from retrieval.job_store import Job, read_jobs
from retrieval.pipeline import Match, Pipeline, Timer
from retrieval.rerank import CrossEncoder
from security import pii_scrub
from security.injection_guard import Flag
from security.semantic_guard import Guard
from serve.models import (DeleteRequest, ExplainRequest, GenerateRequest, RankRequest, RebuildRequest, RecommendRequest,
                          ScanRequest, SearchRequest, UpsertRequest)
from settings import Settings, code_version
from textutil import nfc
from xai.align import coverage_payload, without_copies

log = logging.getLogger("resumate.ml")

RETRY_AFTER_SECONDS = 15


class Services:
    """Everything that is slow to build, shared by all requests."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self.pipeline = Pipeline.from_settings(settings)
        if not self.pipeline.index.load() and settings.seed_file:
            self.pipeline.index.rebuild(read_jobs(Path(settings.seed_file)))
        self.guard = Guard(self.pipeline.encoder)
        self.llm = GenerateService(load_backend(settings), settings.llm_queue, clean=self.guard.clean)
        self.started = time.time()


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or Settings.from_env()
    state: dict[str, Services] = {}

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        state["services"] = Services(settings)
        stats = state["services"].pipeline.index.stats()
        log.info("ready: profile=%s pipeline=%s jobs=%s llm=%s", settings.profile, state["services"].pipeline.version,
                 stats["count_total"], state["services"].llm.backend.model)
        yield
        state["services"].pipeline.index.save()

    app = FastAPI(title="ResuMate ML", version="2.0", lifespan=lifespan, docs_url=None, redoc_url=None)
    _add_limits(app, settings)
    _add_error_handlers(app)

    def services() -> Services:
        return state["services"]

    # ===================== Health =====================

    @app.get("/health")
    def health() -> dict[str, Any]:
        current = services()
        backend = current.llm.backend
        return {"status": "ok", "profile": settings.profile, "code_version": code_version(),
                "uptime_s": round(time.time() - current.started),
                "retrieval": {"provider": current.pipeline.provider, "pipeline_version": current.pipeline.version,
                              "device": getattr(current.pipeline.encoder, "device", "cpu"), "index": current.pipeline.index.stats()},
                "guard": current.guard.info(),
                "llm": {"backend": backend.name, "model": backend.model, **backend.info()}, "gpu": _gpu()}

    # ===================== Security =====================

    @app.post("/v2/security/scan")
    def scan(body: ScanRequest) -> dict[str, Any]:
        _check_length(body.text, settings)
        scrubbed = pii_scrub.scrub(body.text, body.kind)
        flags = services().guard.scan(scrubbed.text)
        return {"scrubbed_text": scrubbed.text, "pii_scrubbed": scrubbed.pii_scrubbed, "counts": scrubbed.counts,
                "injection_flagged": bool(flags), "injection_flags": [flag.to_dict() for flag in flags]}

    # ===================== Jobs =====================

    @app.post("/v2/jobs/search")
    def search(body: SearchRequest) -> dict[str, Any]:
        pipeline, timer = services().pipeline, Timer()
        filters = Filters(body.filters.location, body.filters.level, body.filters.salary_min, body.filters.only_active)
        matches = pipeline.search(nfc(body.query).strip() or "-", filters, body.top_k)
        timer.lap("retrieve")
        return _job_response(pipeline, [_job_payload(match) for match in matches], timer)

    @app.post("/v2/jobs/recommend")
    def recommend(body: RecommendRequest) -> dict[str, Any]:
        pipeline, timer = services().pipeline, Timer()
        cv, pii, flags = _safe_cv(body.cv_text, services(), scrub=body.scrub_pii)
        matches = pipeline.recommend(cv, Filters(only_active=body.only_active), body.top_k,
                                     counterfactual=body.explain.counterfactual, timer=timer)
        jobs = [_job_payload(match, _explanation(pipeline, cv, match) if body.explain.coverage else None) for match in matches]
        if body.explain.token_attribution and matches:
            jobs[0]["explanation"] = (jobs[0]["explanation"] or {}) | {"token_attribution": _attribution(pipeline, cv, matches[0])}
            timer.lap("token_attribution")
        return _job_response(pipeline, jobs, timer) | {
            "security": {"pii_scrubbed": pii, "injection_flags": [flag.to_dict() for flag in flags]}}

    @app.post("/v2/candidates/rank")
    def rank(body: RankRequest) -> dict[str, Any]:
        pipeline = services().pipeline
        job = _job(body.job)
        texts, flags, copies = [], [], []
        for candidate in body.candidates:
            _check_length(candidate.cv_text, settings)
            text, found = services().guard.clean(candidate.cv_text)
            text, copied = without_copies(text, job.requirements)
            texts.append(text)
            flags.append(len(found))
            copies.append(copied)

        matches = pipeline.rank(job, texts, counterfactual=body.counterfactual)
        rows = [{"candidate_id": candidate.candidate_id, "score": _score(match.final), "scores": match.scores(),
                 "injection_flags": count, "copied_requirements": copied, "explanation": _explanation(pipeline, text, match)}
                for candidate, text, count, copied, match in zip(body.candidates, texts, flags, copies, matches)]
        rows.sort(key=lambda row: -row["score"])
        return {"pipeline_version": pipeline.version, "candidates": rows[:body.top_k]}

    @app.post("/v2/explain")
    def explain(body: ExplainRequest) -> dict[str, Any]:
        pipeline = services().pipeline
        if body.job is not None:
            job = _job(body.job)
        else:
            entry = pipeline.index.get(body.job_id or "")
            if entry is None:
                raise HTTPException(404, "job is not in the index")
            job = entry.job
        cv, pii, flags = _safe_cv(body.cv_text, services(), scrub=True)
        match = pipeline.rank(job, [cv], counterfactual=True)[0]
        return {"pipeline_version": pipeline.version, "job_id": job.job_id, "score": _score(match.final), "scores": match.scores(),
                "explanation": _explanation(pipeline, cv, match)
                | ({"token_attribution": _attribution(pipeline, cv, match)} if body.token_attribution else {}),
                "security": {"pii_scrubbed": pii, "injection_flags": [flag.to_dict() for flag in flags]}}

    # ===================== Index =====================

    @app.post("/v2/index/upsert")
    def upsert(body: UpsertRequest) -> dict[str, Any]:
        index = services().pipeline.index
        changed = index.upsert(_job(body.job))
        index.save_if_due()
        return {"changed": changed} | _index_stats(services())

    @app.post("/v2/index/delete")
    def delete(body: DeleteRequest) -> dict[str, Any]:
        index = services().pipeline.index
        changed = index.delete(body.job_id)
        index.save_if_due()
        return {"changed": changed} | _index_stats(services())

    @app.post("/v2/index/rebuild")
    def rebuild(body: RebuildRequest) -> dict[str, Any]:
        services().pipeline.index.rebuild([_job(raw) for raw in body.jobs])
        return {"changed": True} | _index_stats(services())

    @app.get("/v2/index/stats")
    def stats() -> dict[str, Any]:
        return _index_stats(services())

    # ===================== Language model =====================

    @app.post("/v2/generate")
    def generate(body: GenerateRequest) -> dict[str, Any]:
        _check_length((body.system or "") + "".join(message.text for message in body.messages), settings)
        service = services().llm
        try:
            result = service.generate(body.task, body.system, [Message(message.role, message.text) for message in body.messages])
        except InvalidOutput as error:
            # The service is healthy and a second try may work, so this must not look like an outage.
            log.warning("invalid model output: %s", error)
            return {"content": None, "error": "invalid_output", "model": service.backend.model}
        return {"content": result.content, "model": service.backend.model, "attempts": result.attempts,
                "grounding": result.grounding, "injection_flags": [flag.to_dict() for flag in result.injection_flags],
                "timing_ms": {"generate": result.timing_ms}}

    return app


# ===================== Payloads =====================


def _job(raw: dict[str, Any]) -> Job:
    try:
        return Job.from_dict(raw)
    except (TypeError, ValueError, AttributeError):
        raise HTTPException(400, "job is not valid") from None


def _score(value: float) -> float:
    return round(max(0.0, min(1.0, float(value))), 4)


def _job_payload(match: Match, explanation: dict[str, Any] | None = None) -> dict[str, Any]:
    job = match.entry.job
    return {"job_id": job.job_id, "title": job.title, "company": job.company, "location": job.location, "language": job.language,
            "is_active": job.active(), "score": _score(match.final), "scores": match.scores(), "explanation": explanation,
            "source": job.source, "url": job.url}


def _explanation(pipeline: Pipeline, cv: str, match: Match) -> dict[str, Any]:
    return {"method": {"coverage": "requirement_maxsim"}, **coverage_payload(cv, match.coverage, pipeline.config.coverage),
            "counterfactuals": match.counterfactuals,
            "level": None if match.level is None else {"cv": match.level.cv, "job": match.level.job, "years": match.level.years,
                                                       "factor": round(match.level.factor, 4)}}


def _attribution(pipeline: Pipeline, cv: str, match: Match) -> dict[str, Any] | None:
    """Integrated Gradients need the real cross-encoder and a GPU to be worth waiting for."""
    if not isinstance(pipeline.reranker, CrossEncoder) or not pipeline.config.use_r3:
        return None
    from xai.ig import integrated_gradients

    result = integrated_gradients(pipeline.reranker, pipeline._question(match.entry.job),
                                  pipeline._focus(CvVectors.encode([cv], pipeline.encoder)[0], match.entry))
    return {"method": "integrated_gradients", "convergence_delta": round(result.convergence_delta, 4), "converged": result.converged,
            **{name: [{"text": side.text[start:end], "start": start, "end": end, "value": round(value, 4)} for start, end, value in side.words()]
               for name, side in (("cv", result.cv), ("job", result.job))},
            "cv_text": result.cv.text, "job_text": result.job.text}


def _job_response(pipeline: Pipeline, jobs: list[dict[str, Any]], timer: Timer) -> dict[str, Any]:
    return {"provider": pipeline.provider, "pipeline_version": pipeline.version, "count": len(jobs), "jobs": jobs, "timing_ms": timer.ms}


def _index_stats(services: Services) -> dict[str, Any]:
    return services.pipeline.index.stats() | {"pipeline_version": services.pipeline.version}


# ===================== Input checks =====================


def _check_length(text: str, settings: Settings) -> None:
    if len(text) > settings.max_text_chars:
        raise HTTPException(413, "text is too long")


def _safe_cv(text: str, services: Services, *, scrub: bool) -> tuple[str, bool, list[Flag]]:
    _check_length(text, services.settings)
    pii = False
    if scrub:
        result = pii_scrub.scrub(text, "CV")
        text, pii = result.text, result.pii_scrubbed
    cleaned, flags = services.guard.clean(text)
    if flags and not cleaned.strip():
        raise HTTPException(422, "only instructions for the AI were found")
    return cleaned, pii, flags


def _add_limits(app: FastAPI, settings: Settings) -> None:
    @app.middleware("http")
    async def guard(request: Request, call_next):
        started = time.perf_counter()
        path = request.url.path
        limit = settings.max_rebuild_bytes if path == "/v2/index/rebuild" else settings.max_body_bytes

        if path != "/health" and settings.token and not hmac.compare_digest(
                request.headers.get("X-Internal-Token", "").encode(), settings.token.encode()):
            response = _error(401, "missing or wrong X-Internal-Token")
        elif request.method == "POST" and not request.headers.get("content-length", "").isdigit():
            # Without a declared size the limit below could be bypassed.
            response = _error(411, "Content-Length is required")
        elif int(request.headers.get("content-length") or 0) > limit:
            response = _error(413, "request body is too large")
        else:
            response = await call_next(request)

        log.info("%s %s %s %.0fms", request.method, path, response.status_code, (time.perf_counter() - started) * 1000)
        return response


def _error(status: int, message: str, headers: dict[str, str] | None = None) -> JSONResponse:
    return JSONResponse({"detail": message}, status, headers)


def _add_error_handlers(app: FastAPI) -> None:
    @app.exception_handler(RequestValidationError)
    async def malformed(_: Request, error: RequestValidationError) -> JSONResponse:
        # Pydantic would echo the offending input, which may be a CV. Only say which field is wrong.
        problems = [{"field": ".".join(str(part) for part in item["loc"][1:]), "problem": item["type"]} for item in error.errors()]
        return JSONResponse({"detail": "request is not valid", "problems": problems[:20]}, 400)

    @app.exception_handler(LlmError)
    async def language_model(_: Request, error: LlmError) -> JSONResponse:
        log.warning("language model: %s", error)
        if isinstance(error, Busy):
            return _error(429, "busy", {"Retry-After": str(RETRY_AFTER_SECONDS)})
        if isinstance(error, PromptTooLong):
            return _error(413, "text is too long for the language model")
        return _error(503, str(error) if isinstance(error, ModelUnavailable) else "language model failed")

    @app.exception_handler(Exception)
    async def unexpected(request: Request, error: Exception) -> JSONResponse:
        # The message of an unexpected error may contain input text, so only its type is logged.
        frame = error.__traceback__
        while frame and frame.tb_next:
            frame = frame.tb_next
        where = f"{Path(frame.tb_frame.f_code.co_filename).name}:{frame.tb_lineno}" if frame else "?"
        log.error("%s failed: %s at %s", request.url.path, type(error).__name__, where)
        return _error(500, "internal error")


_gpu_lock = threading.Lock()


def _gpu() -> dict[str, Any] | None:
    import sys

    # Asking torch would load it; without real models there is nothing to report.
    torch = sys.modules.get("torch")
    if torch is None or not torch.cuda.is_available():
        return None
    with _gpu_lock:
        free, total = torch.cuda.mem_get_info()
        return {"name": torch.cuda.get_device_name(0), "total_mb": total // 2**20, "used_mb": (total - free) // 2**20,
                "peak_this_process_mb": torch.cuda.max_memory_allocated() // 2**20}
