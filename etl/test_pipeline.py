import gzip
import io
from types import SimpleNamespace

import pytest

import fetch_and_build_full as pipeline
from build_seed_db import build


def response(data, expected=None):
    stream = io.BytesIO(data)
    stream.headers = {"Content-Length": str(len(data) if expected is None else expected)}
    return stream


def test_download_promotes_only_complete_file(tmp_path, monkeypatch):
    monkeypatch.setattr(pipeline, "RAW", tmp_path)
    payload = gzip.compress(b"valid corpus\n" * 100)
    monkeypatch.setattr(pipeline.urllib.request, "urlopen", lambda *a, **kw: response(payload))
    target = pipeline.download("corpus.gz", "https://example.invalid/corpus.gz")
    assert target.read_bytes() == payload
    assert not target.with_name("corpus.gz.part").exists()
    # Only a file with a matching complete-download receipt may be reused.
    monkeypatch.setattr(pipeline.urllib.request, "urlopen", lambda *a, **kw: pytest.fail("unexpected download"))
    assert pipeline.download("corpus.gz", "https://example.invalid/corpus.gz") == target


def test_legacy_partial_cache_is_not_silently_reused(tmp_path, monkeypatch):
    monkeypatch.setattr(pipeline, "RAW", tmp_path)
    (tmp_path / "corpus.gz").write_bytes(b"partial old download")
    payload = gzip.compress(b"complete")
    monkeypatch.setattr(pipeline.urllib.request, "urlopen", lambda *a, **kw: response(payload))
    assert pipeline.download("corpus.gz", "https://example.invalid/corpus.gz").read_bytes() == payload


@pytest.mark.parametrize("payload,expected", [(b"short", 100), (b"not gzip", 8)])
def test_download_rejects_truncation_and_bad_gzip(tmp_path, monkeypatch, payload, expected):
    monkeypatch.setattr(pipeline, "RAW", tmp_path)
    monkeypatch.setattr(pipeline.urllib.request, "urlopen", lambda *a, **kw: response(payload, expected))
    with pytest.raises((OSError, EOFError)):
        pipeline.download("corpus.gz", "https://example.invalid/corpus.gz")
    assert not (tmp_path / "corpus.gz").exists()
    assert not (tmp_path / "corpus.gz.part").exists()


def prepare_report(tmp_path, monkeypatch, code):
    db = build(pipeline.HERE / "schema.sql", tmp_path / "lexicon.db")
    monkeypatch.setattr(pipeline, "DB", db)
    monkeypatch.setattr(pipeline, "GZ", tmp_path / "missing.gz")
    monkeypatch.setattr(pipeline.subprocess, "run", lambda *a, **kw: SimpleNamespace(
        returncode=code, stdout="probe output", stderr="probe failure" if code else "",
    ))


def test_verify_only_tolerates_missing_archive(tmp_path, monkeypatch, capsys):
    prepare_report(tmp_path, monkeypatch, 0)
    pipeline.report()
    assert "gzipped not present" in capsys.readouterr().out


def test_report_propagates_failed_probes(tmp_path, monkeypatch):
    prepare_report(tmp_path, monkeypatch, 1)
    with pytest.raises(SystemExit) as error:
        pipeline.report()
    assert error.value.code == 1
