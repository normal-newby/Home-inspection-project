import pytest

from voice_notes import ollama_api
from conftest import EXTRA_ROW, ROWS, fake_embed
from voice_notes.ollama_api import OllamaError
from voice_notes.shortlist import build_index, shortlist


def test_shortlist_ranks_by_similarity_and_appends_blank_items(tmp_path):
    idx = build_index(ROWS, fake_embed, cache_dir=tmp_path)
    got = shortlist(idx, fake_embed(["shingles curling"])[0], place=None, k=2)
    assert [r.value for r in got[:2]] == ["Curling shingles", "Worn shingles"]
    # blank item of the shared field, then the blank-only General field of the same place
    assert [r.value_id for r in got[2:]] == ["b-shingle", "b-rgen"]


def test_place_filter(tmp_path):
    idx = build_index(ROWS, fake_embed, cache_dir=tmp_path)
    got = shortlist(idx, fake_embed(["shingles"])[0], place="plumbing", k=3)
    assert got and all(r.field_place == "plumbing" for r in got)


def test_blank_items_are_not_embedded(tmp_path):
    seen = []
    build_index(ROWS, lambda t: seen.extend(t) or fake_embed(t), cache_dir=tmp_path)
    assert seen and not any("blank item" in t for t in seen)


def test_cache_is_reused_and_invalidated(tmp_path):
    calls = []

    def counting(t):
        calls.append(1)
        return fake_embed(t)

    build_index(ROWS, counting, cache_dir=tmp_path)
    build_index(ROWS, counting, cache_dir=tmp_path)
    assert len(calls) == 1
    build_index(ROWS + [EXTRA_ROW], counting, cache_dir=tmp_path)
    assert len(calls) == 2


def test_ollama_down_gives_a_hint(monkeypatch):
    monkeypatch.setattr(ollama_api.config, "OLLAMA_URL", "http://127.0.0.1:9")
    with pytest.raises(OllamaError, match="ollama serve"):
        ollama_api.embed(["x"])


def test_embed_unloads_model_only_after_last_batch(monkeypatch):
    sent = []

    def fake_post(path, payload, timeout=600):
        sent.append(payload)
        return {"embeddings": [[1.0, 0.0]] * len(payload["input"])}

    monkeypatch.setattr(ollama_api, "_post", fake_post)
    vecs = ollama_api.embed(["a", "b", "c"], batch=2)
    assert vecs.shape == (3, 2)
    assert ["keep_alive" in p for p in sent] == [False, True]
    assert sent[-1]["keep_alive"] == 0


def test_blank_only_fields_join_for_places_in_the_shortlist(tmp_path):
    idx = build_index(ROWS, fake_embed, cache_dir=tmp_path)
    roofing = shortlist(idx, fake_embed(["gutters"])[0], place="roofing", k=1)
    plumbing = shortlist(idx, fake_embed(["drain"])[0], place="plumbing", k=1)
    assert "b-rgen" in [r.value_id for r in roofing]
    assert "b-rgen" not in [r.value_id for r in plumbing]


def test_check_models_names_the_missing_model(monkeypatch):
    monkeypatch.setattr(ollama_api, "_get", lambda path: {"models": [{"name": "bge-m3:latest"}, {"name": "qwen2.5:7b"}]})
    ollama_api.check_models(["bge-m3", "qwen2.5:7b"])
    with pytest.raises(OllamaError, match="ollama pull qwen3:8b"):
        ollama_api.check_models(["bge-m3", "qwen3:8b"])


def test_unload_sends_keep_alive_zero(monkeypatch):
    sent = []
    monkeypatch.setattr(ollama_api, "_post", lambda path, payload, timeout=600: sent.append((path, payload)) or {})
    ollama_api.unload("qwen2.5:7b")
    assert sent == [("/api/generate", {"model": "qwen2.5:7b", "keep_alive": 0})]
