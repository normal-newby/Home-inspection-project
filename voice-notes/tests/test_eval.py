import eval as ev
from conftest import ROWS

ROWS_BY_ID = {r.value_id: r for r in ROWS}
SHINGLE_CANDS = ["v-curl", "v-worn", "b-shingle"]


def _found(cands, status, value_id):
    return {"text": "t", "candidates": cands, "result": {"status": status, "valueId": value_id}}


DOCS = {"a.wav": {"file": "a.wav", "findings": [
    _found(SHINGLE_CANDS, "ok", "v-curl"),        # right
    _found(SHINGLE_CANDS, "ok", "v-curl"),        # wrong value, right field, answer was in the list -> llm
    _found(["v-drain", "b-drain"], "ok", "v-drain"),  # answer never shortlisted -> retrieval
]}}
EXPECTED = {"a.wav": [{"valueId": "v-curl"}, {"valueId": "v-worn"}, {"valueId": "v-gutter"}]}


def test_counts_hits_and_classifies_misses():
    r = ev.score(DOCS, EXPECTED, ROWS_BY_ID)
    assert (r["expected"], r["found"], r["top1"]) == (3, 3, 1)
    assert (r["recall_hits"], r["recall_total"]) == (2, 3)
    assert [m["cause"] for m in r["misses"]] == ["llm", "retrieval"]


def test_missing_finding_counts_as_wrong():
    r = ev.score({"a.wav": {"findings": []}}, {"a.wav": [{"valueId": "v-curl"}]}, ROWS_BY_ID)
    assert r["top1"] == 0 and r["recall_hits"] == 0 and r["recall_total"] == 1
    assert r["misses"][0]["cause"] == "not extracted"


def test_missing_output_file_counts_as_no_findings():
    r = ev.score({}, {"a.wav": [{"valueId": "v-curl"}]}, ROWS_BY_ID)
    assert (r["expected"], r["found"], r["top1"]) == (1, 0, 0)


def test_blank_expected_matches_status_none():
    docs = {"a.wav": {"findings": [_found(["v-curl"], "none", None)]}}
    r = ev.score(docs, {"a.wav": [{"valueId": "blank"}]}, ROWS_BY_ID)
    assert r["top1"] == 1 and r["recall_total"] == 0


def test_right_field_wrong_value_counts_for_field_top1():
    r = ev.score(DOCS, EXPECTED, ROWS_BY_ID)
    assert r["field_top1"] == 2  # first two are the shingle field; drain != gutter


def test_extra_findings_only_count_as_found():
    docs = {"a.wav": {"findings": [_found(SHINGLE_CANDS, "ok", "v-curl"), _found(SHINGLE_CANDS, "ok", "v-worn")]}}
    r = ev.score(docs, {"a.wav": [{"valueId": "v-curl"}]}, ROWS_BY_ID)
    assert (r["expected"], r["found"], r["top1"]) == (1, 2, 1)


def test_count_mismatch_marks_misses_misaligned():
    docs = {"a.wav": {"findings": [_found(SHINGLE_CANDS, "ok", "v-worn"), _found(SHINGLE_CANDS, "ok", "v-curl")]}}
    r = ev.score(docs, {"a.wav": [{"valueId": "v-curl"}]}, ROWS_BY_ID)  # stray extra finding came first
    assert r["misaligned"] == ["a.wav"]
    assert [m["cause"] for m in r["misses"]] == ["misaligned"]


def test_matching_counts_are_not_misaligned():
    assert ev.score(DOCS, EXPECTED, ROWS_BY_ID)["misaligned"] == []
