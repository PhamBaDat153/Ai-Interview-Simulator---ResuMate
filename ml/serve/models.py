"""Request bodies. Limits are generous for people and tight for abuse."""

from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field


class Body(BaseModel):
    # The website may send newer fields than this service knows.
    model_config = ConfigDict(extra="ignore")


class ScanRequest(Body):
    text: str
    kind: Literal["CV", "JD"] = "CV"


class SearchFilters(Body):
    location: str | None = Field(None, max_length=200)
    level: str | None = Field(None, max_length=20)
    salary_min: float | None = Field(None, ge=0)
    only_active: bool = True


class SearchRequest(Body):
    query: str = Field(min_length=1, max_length=500)
    filters: SearchFilters = SearchFilters()
    top_k: int = Field(20, ge=1, le=200)


class ExplainOptions(Body):
    coverage: bool = True
    counterfactual: bool = False
    token_attribution: bool = False


class RecommendRequest(Body):
    cv_text: str = Field(min_length=1)
    # Language of the CV. It never hides postings in another language.
    language: str | None = Field(None, max_length=10)
    top_k: int = Field(10, ge=1, le=50)
    only_active: bool = True
    scrub_pii: bool = True
    explain: ExplainOptions = ExplainOptions()


class Candidate(Body):
    candidate_id: str = Field(min_length=1, max_length=100)
    cv_text: str


class RankRequest(Body):
    job: dict[str, Any]
    candidates: list[Candidate] = Field(max_length=500)
    top_k: int = Field(50, ge=1, le=500)
    counterfactual: bool = False


class ExplainRequest(Body):
    cv_text: str = Field(min_length=1)
    # Either a posting in the index or a full posting.
    job_id: str | None = Field(None, max_length=100)
    job: dict[str, Any] | None = None
    token_attribution: bool = True


class UpsertRequest(Body):
    job: dict[str, Any]


class DeleteRequest(Body):
    job_id: str = Field(min_length=1, max_length=100)


class RebuildRequest(Body):
    jobs: list[dict[str, Any]] = Field(max_length=50_000)


class ChatMessage(Body):
    role: Literal["user", "assistant"]
    text: str


class GenerateRequest(Body):
    system: str | None = None
    messages: list[ChatMessage] = Field(min_length=1, max_length=200)
    task: Literal["cv_jd_eval", "interview_plan", "interview_turn", "interview_report", "coach_turn", "coach_notebook",
                  "jd_structure"]
