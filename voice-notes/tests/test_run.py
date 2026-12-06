import json

from conftest import ROWS, fake_chat_picking, fake_embed, segs
from voice_notes.ollama_api import OllamaError
from run import print_table, process, write_outputs


def test_process_writes_resolved_findings(tmp_path):
    docs = process({"a.wav": segs("chat. start note roofing shingles curling end note")}, ROWS, fake_embed, fake_chat_picking("c1"), cache_dir=tmp_path)
    f = docs["a.wav"]["findings"][0]
    assert f["place"] == "roofing" and f["result"]["status"] == "ok"
    assert f["result"]["valueId"] == f["candidates"][0] == "v-curl"
    assert f["result"]["fieldPlace"] == "roofing"
    assert docs["a.wav"]["segments"][0] == {"start": 0.0, "end": 8.0, "text": " chat. start note roofing shingles curling end note"}


def test_file_without_speech_makes_no_llm_call(tmp_path):
    chat = fake_chat_picking("c1")
    docs = process({"silent.wav": []}, ROWS, fake_embed, chat, cache_dir=tmp_path)
    assert docs["silent.wav"]["findings"] == [] and chat.calls == 0


def test_output_is_utf8_json(tmp_path):
    docs = process({"z.wav": segs("开始记录 屋顶 漏水 结束记录")}, ROWS, fake_embed, fake_chat_picking("c1"), cache_dir=tmp_path)
    write_outputs(docs, tmp_path)
    text = (tmp_path / "z.json").read_text(encoding="utf-8")
    assert "漏水" in text and json.loads(text)["file"] == "z.wav"


def test_table_shows_value_or_blank_condition(tmp_path, capsys):
    docs = process({"a.wav": segs("start note roofing shingles curling end note")}, ROWS, fake_embed, fake_chat_picking("c1"), cache_dir=tmp_path)
    docs["b.wav"] = {"file": "b.wav", "segments": [], "findings": [{
        "text": "granules", "place": None, "start": 65.0, "end": 66.0, "candidates": [],
        "result": {"status": "ok", "valueId": "b-shingle", "fieldPlace": "roofing", "fieldType": "recommendations",
                   "fieldName": "Sloped roofing|Asphalt shingles", "value": "blank item", "isBlankItem": True,
                   "conditionName": "granule loss", "note": "", "quote": ""}}]}
    print_table(docs)
    out = capsys.readouterr().out
    assert "Curling shingles" in out and "blank item: granule loss" in out and "1:05" in out


def test_llm_error_on_one_finding_keeps_the_rest(tmp_path):
    ok = fake_chat_picking("c1")
    calls = []

    def flaky(system, user, schema):
        calls.append(1)
        if len(calls) == 1:
            raise OllamaError("out of memory")
        return ok(system, user, schema)

    docs = process({"a.wav": segs("start note roofing shingles curling end note start note roofing worn shingles end note")},
                   ROWS, fake_embed, flaky, cache_dir=tmp_path)
    results = [f["result"] for f in docs["a.wav"]["findings"]]
    assert [r["status"] for r in results] == ["error", "ok"]
    assert results[0]["error"] == "out of memory"
