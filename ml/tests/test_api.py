"""Access, limits and error answers of the HTTP service."""

import logging

import pytest
from fastapi.testclient import TestClient

from conftest import JAVA_CV, TOKEN
from serve.__main__ import main
from serve.app import create_app
from settings import PROFILES, Settings

SECRET = "NoiDungBiMat"


def test_health_needs_no_token_and_describes_the_service(client):
    body = client.get("/health", headers={"X-Internal-Token": ""}).json()
    assert body["status"] == "ok" and body["profile"] == "dev"
    assert body["retrieval"]["index"]["count_total"] == 8
    assert body["llm"]["test_output"] is True


@pytest.mark.parametrize("token", ["", "wrong", TOKEN + "x", "ẩn".encode()])
def test_every_other_path_needs_the_token(client, token):
    for method, path in (("GET", "/v2/index/stats"), ("POST", "/v2/security/scan"), ("POST", "/v2/generate"), ("GET", "/unknown")):
        assert client.request(method, path, headers={"X-Internal-Token": token}, json={}).status_code == 401


def test_malformed_requests_are_400_and_never_echo_the_input(client):
    # 422 has another meaning for the website: "the text contains instructions for the AI".
    for path, body in (("/v2/jobs/recommend", {"cv_text": {"x": SECRET}}), ("/v2/jobs/search", {"query": "x", "top_k": SECRET}),
                       ("/v2/generate", {"task": SECRET, "messages": [{"role": "user", "text": SECRET}]}),
                       ("/v2/index/upsert", {"job": {"title": SECRET}})):
        response = client.post(path, json=body)
        assert response.status_code == 400 and SECRET not in response.text
    assert client.post("/v2/jobs/search", content=b"{not json", headers={"Content-Type": "application/json"}).status_code == 400


def test_long_input_is_413(client):
    assert client.post("/v2/security/scan", json={"text": "a" * 20_001}).status_code == 413
    assert client.post("/v2/security/scan", json={"text": "a" * 300_000}).status_code == 413


def test_size_must_be_declared(client):
    assert client.post("/v2/security/scan", content=iter([b'{"text":"a"}']), headers={"Content-Type": "application/json"}).status_code == 411


def test_old_v1_paths_are_gone(client):
    assert client.post("/v1/generate", json={}).status_code == 404


def test_logs_never_contain_text(client, caplog):
    caplog.set_level(logging.DEBUG)
    text = JAVA_CV + "\n" + SECRET
    client.post("/v2/security/scan", json={"text": text})
    client.post("/v2/jobs/recommend", json={"cv_text": text})
    client.post("/v2/generate", json={"task": "cv_jd_eval", "messages": [{"role": "user", "text": text}]})
    client.post("/v2/jobs/recommend", json={"cv_text": 5, "x": SECRET})
    assert "/v2/jobs/recommend" in caplog.text and SECRET not in caplog.text


def test_unexpected_errors_hide_their_message(settings, monkeypatch, caplog):
    app = create_app(settings)
    with TestClient(app, headers={"X-Internal-Token": TOKEN}, raise_server_exceptions=False) as client:
        def fail(*args, **kwargs):
            raise RuntimeError(SECRET)

        monkeypatch.setattr("serve.app.pii_scrub.scrub", fail)
        response = client.post("/v2/security/scan", json={"text": SECRET})
    assert response.status_code == 500 and SECRET not in response.text
    ours = [record for record in caplog.records if record.name == "resumate.ml"]
    assert ours and SECRET not in " ".join(record.getMessage() for record in ours)
    assert "RuntimeError at test_api.py" in caplog.text


def test_open_network_needs_a_token(monkeypatch, capsys):
    monkeypatch.setattr("sys.argv", ["serve", "--host", "0.0.0.0"])
    monkeypatch.setattr("settings.Settings.from_env", classmethod(lambda cls: Settings()))
    assert main() == 2
    assert "INTERNAL_ML_TOKEN" in capsys.readouterr().err


def test_settings_from_environment():
    settings = Settings.from_env({"ML_PROFILE": "p3b", "INTERNAL_ML_TOKEN": " t ", "ML_LLM_QUEUE": "2", "ML_LLM_TIMEOUT": "30.5", "ML_SEED_FILE": ""})
    assert (settings.token, settings.llm_queue, settings.llm_timeout, settings.retrieval_backend) == ("t", 2, 30.5, "bge")
    assert settings.llm_model.endswith("3B-Instruct") and settings.seed_file == ""
    assert set(PROFILES) == {"dev", "retrieval", "p7b", "p3b"}
    with pytest.raises(ValueError):
        Settings.from_env({"ML_PROFILE": "nope"})
