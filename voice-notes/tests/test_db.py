import sqlite3

from voice_notes import config

# 5884 value rows in the seed, minus 34 whose field definition was deleted.
LINKED_VALUES = 5850
from voice_notes.db import load_values


def test_seed_loads_all_values():
    rows = load_values()
    assert len(rows) == LINKED_VALUES
    assert {r.field_place for r in rows} == config.PLACES


def test_every_field_has_a_blank_item():
    rows = load_values()
    fields = {r.field_id for r in rows}
    blank_fields = {r.field_id for r in rows if r.is_blank}
    assert fields == blank_fields


def test_snapshot_is_opened_read_only(tmp_path):
    path = tmp_path / "snap.db"
    con = sqlite3.connect(path)
    con.executescript(config.SEED_SQL.read_text(encoding="utf-8"))
    con.close()
    before = path.read_bytes()

    rows = load_values(path)

    assert len(rows) == LINKED_VALUES
    assert path.read_bytes() == before
