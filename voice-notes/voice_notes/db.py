import os
import sqlite3
import tempfile
from dataclasses import dataclass
from pathlib import Path

from . import config

_QUERY = """
SELECT v.id, d.id, d.field_name, d.field_place, d.field_type, v.value
FROM inspection_field_definition_value v
JOIN inspection_field_definition d ON d.id = v.inspection_field_definition_id
ORDER BY v.id
"""


@dataclass(frozen=True)
class ValueRow:
    value_id: str
    field_id: str
    field_name: str
    field_place: str
    field_type: str
    value: str

    @property
    def is_blank(self) -> bool:
        return self.value == config.BLANK_ITEM


def _query(con: sqlite3.Connection) -> list[ValueRow]:
    return [ValueRow(*row) for row in con.execute(_QUERY)]


def load_values(db_path: Path | None = None) -> list[ValueRow]:
    if db_path is not None:
        con = sqlite3.connect(f"file:{Path(db_path).resolve().as_posix()}?mode=ro", uri=True)
        try:
            return _query(con)
        finally:
            con.close()

    fd, tmp = tempfile.mkstemp(suffix=".db")
    os.close(fd)
    try:
        con = sqlite3.connect(tmp)
        try:
            con.executescript(config.SEED_SQL.read_text(encoding="utf-8"))
            return _query(con)
        finally:
            con.close()
    finally:
        os.remove(tmp)
