"""The version that ties every score and report to the code behind it."""

import settings


def test_the_version_follows_the_code_and_not_the_commit(tmp_path, monkeypatch):
    for folder in ("retrieval", "tests"):
        (tmp_path / folder).mkdir()
    code, config = tmp_path / "settings.py", tmp_path / "retrieval" / "config.yaml"
    code.write_bytes(b"a = 1\n")
    config.write_bytes(b"alpha: 0.2\n")
    monkeypatch.setattr(settings, "ROOT", tmp_path)
    version = settings.code_version.__wrapped__
    first = version()
    assert len(first) == 12

    # Windows line ends and new tests do not make another version, a changed setting does.
    code.write_bytes(b"a = 1\r\n")
    (tmp_path / "tests" / "test_new.py").write_bytes(b"b = 2\n")
    assert version() == first
    config.write_bytes(b"alpha: 0.3\n")
    assert version() != first
