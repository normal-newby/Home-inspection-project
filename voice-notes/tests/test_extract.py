from conftest import segs
from voice_notes.extract import extract_findings


def test_note_with_place():
    f = extract_findings(segs("Nice neighbourhood. Start note, roofing: shingles curling on the south slope. End note. So the gutters"))
    assert [(x.place, x.text) for x in f] == [("roofing", "shingles curling on the south slope")]
    assert f[0].start == 2.0  # "Start" is word index 2


def test_note_without_place_searches_all():
    f = extract_findings(segs("start note GFCI missing in the kitchen end note"))
    assert f[0].place is None and f[0].text == "GFCI missing in the kitchen"


def test_unrecognised_place_word_stays_in_text():
    f = extract_findings(segs("Start note garage door sticks. End note."))
    assert f[0].place is None and f[0].text.startswith("garage door")


def test_triggers_tolerate_punctuation_and_case():
    f = extract_findings(segs("START NOTE. Plumbing - slow drain. End-note."))
    assert [(x.place, x.text) for x in f] == [("plumbing", "slow drain")]


def test_trigger_needs_word_boundaries():
    f = extract_findings(segs("restart notebook then start note roofing old shingles end note"))
    assert len(f) == 1 and f[0].text == "old shingles"


def test_unpaired_triggers():
    f = extract_findings(segs("end note ignored. start note heating rusty furnace start note cooling no AC"))
    assert [(x.place, x.text) for x in f] == [("heating", "rusty furnace"), ("cooling", "no AC")]


def test_no_triggers_is_one_finding():
    f = extract_findings(segs("Water stain on the bedroom ceiling."))
    assert len(f) == 1 and f[0].place is None and f[0].text == "Water stain on the bedroom ceiling"


def test_empty_transcript_has_no_findings():
    assert extract_findings([]) == []
    assert extract_findings(segs("start note end note")) == []


def test_chinese_triggers():
    f = extract_findings(segs("开始记录 屋顶 flashing 生锈 结束记录"))
    assert f[0].text == "屋顶 flashing 生锈" and f[0].place is None  # no Chinese place lookup


def test_end_time_is_last_word_before_end_trigger():
    f = extract_findings(segs("start note roofing old shingles end note"))
    assert (f[0].start, f[0].end) == (0.0, 5.0)  # "shingles" is word 4, ends at 5


def test_traditional_and_homophone_chinese_triggers():
    for phrase in ("開始記錄 漏水 結束記錄", "开始纪录 漏水 结束纪录"):
        f = extract_findings(segs(phrase))
        assert [x.text for x in f] == ["漏水"], phrase


def test_plural_notes():
    f = extract_findings(segs("Start notes, roofing. Old shingles. End notes. Chat."))
    assert [(x.place, x.text) for x in f] == [("roofing", "Old shingles")]
