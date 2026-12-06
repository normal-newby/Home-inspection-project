from voice_notes.classify import Classification, build_prompt, classify, resolve
from conftest import ROWS, FakeChat
from voice_notes.extract import Finding

FINDING = Finding("shingles curling on the south slope", "roofing", 0.0, 4.0)
CANDS = [ROWS[0], ROWS[1], ROWS[3], ROWS[2], ROWS[4]]  # curl, worn, gutter, blank shingle, blank gutter


def test_valid_key_maps_to_value_id():
    c = classify(FINDING, CANDS, FakeChat('{"valueId":"c2","conditionName":null,"note":"Curling shingles.","quote":"shingles curling"}'))
    assert c.status == "ok" and c.value_id == CANDS[1].value_id


def test_null_means_nothing_fits():
    c = classify(FINDING, CANDS, FakeChat('{"valueId":null,"conditionName":null,"note":"n","quote":"q"}'))
    assert c.status == "none" and c.value_id is None


def test_unknown_key_is_rejected():
    c = classify(FINDING, CANDS, FakeChat('{"valueId":"c99","conditionName":null,"note":"n","quote":"q"}'))
    assert c.status == "rejected" and c.value_id is None and "c99" in c.raw


def test_raw_uuid_not_in_candidates_is_rejected():
    c = classify(FINDING, CANDS, FakeChat('{"valueId":"1af254a6-0000-0000-0000-000000000000","conditionName":null,"note":"n","quote":"q"}'))
    assert c.status == "rejected"


def test_candidate_value_id_echoed_back_is_accepted():
    c = classify(FINDING, CANDS, FakeChat(f'{{"valueId":"{CANDS[2].value_id}","conditionName":null,"note":"n","quote":"q"}}'))
    assert c.status == "ok" and c.value_id == CANDS[2].value_id


def test_unparseable_reply_is_rejected():
    assert classify(FINDING, CANDS, FakeChat("not json")).status == "rejected"


def test_prompt_lists_every_candidate_once_and_shows_blank_items():
    system, user, key_map = build_prompt(FINDING, CANDS)
    assert list(key_map) == [f"c{i}" for i in range(1, len(CANDS) + 1)]
    assert list(key_map.values()) == [r.value_id for r in CANDS]
    assert "blank item" in user and FINDING.text in user


def test_resolve_blank_item_reports_its_field():
    blank = next(r for r in CANDS if r.is_blank)
    out = resolve(Classification("ok", blank.value_id, "granule loss", "n", "q", ""), {r.value_id: r for r in CANDS})
    assert out["isBlankItem"] and out["fieldName"] == blank.field_name and out["conditionName"] == "granule loss"


def test_resolve_without_value_has_no_field():
    out = resolve(Classification("none", None, None, "n", "q", ""), {})
    assert out["status"] == "none" and out["fieldName"] is None and out["valueId"] is None
