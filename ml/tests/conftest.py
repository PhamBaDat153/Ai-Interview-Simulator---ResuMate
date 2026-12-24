from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from retrieval.job_store import read_jobs
from retrieval.pipeline import Pipeline
from serve.app import create_app
from settings import ROOT, Settings

SEED_JOBS = ROOT / "data/jobs/seed/jobs.json"
TOKEN = "test-token"

JAVA_CV = """[NAME_1]
Lập trình viên Backend 3 năm kinh nghiệm với Java và Spring Boot.
- Xây dựng REST API cho hệ thống bán hàng, dùng PostgreSQL và Docker.
- Viết unit test với JUnit. Tiếng Anh giao tiếp tốt."""


@pytest.fixture()
def pipeline() -> Pipeline:
    result = Pipeline.from_settings(Settings(index_dir=""))
    result.index.rebuild(read_jobs(SEED_JOBS))
    return result


@pytest.fixture()
def settings() -> Settings:
    return Settings(index_dir="", seed_file=str(SEED_JOBS), token=TOKEN, max_text_chars=20_000, max_body_bytes=200_000)


@pytest.fixture()
def client(settings):
    # raise_server_exceptions=False: we want to see the response people get, not the traceback.
    with TestClient(create_app(settings), headers={"X-Internal-Token": TOKEN}, raise_server_exceptions=False) as result:
        yield result
