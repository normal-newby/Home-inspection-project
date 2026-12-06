import json
from collections.abc import Callable
from dataclasses import dataclass

from .db import ValueRow
from .extract import Finding

OUTPUT_SCHEMA = {
    "type": "object",
    "properties": {
        "valueId": {"type": ["string", "null"]},
        "conditionName": {"type": ["string", "null"]},
        "note": {"type": "string"},
        "quote": {"type": "string"},
    },
    "required": ["valueId", "conditionName", "note", "quote"],
}

SYSTEM = """You file a home inspector's spoken finding into an inspection report.
You get the finding (transcribed speech; it may be English, Chinese or a mix) and a list of candidate report values.
Each candidate line is: key [place / section / field] value text.

Reply with JSON:
- valueId: the key (for example "c3") of the one candidate that best matches the finding, or null if none fits.
- conditionName: if the finding belongs in a field but none of that field's listed values fits, pick that field's
  "blank item" candidate and give a short English name for the condition here (for example "granule loss").
  Otherwise null.
- note: one or two English sentences describing the finding for the report, even if the speech was Chinese.
- quote: the exact words from the finding text your choice is based on, copied unchanged."""

ChatFn = Callable[[str, str, dict], str]


@dataclass
class Classification:
    status: str  # "ok" | "none" | "rejected"
    value_id: str | None
    condition_name: str | None
    note: str
    quote: str
    raw: str


def build_prompt(finding: Finding, candidates: list[ValueRow]) -> tuple[str, str, dict[str, str]]:
    # Short keys instead of UUIDs: a small model copies "c3" far more reliably than a 36-char id.
    key_map, lines = {}, []
    for i, r in enumerate(candidates, start=1):
        key = f"c{i}"
        key_map[key] = r.value_id
        value = "blank item (field fits but no listed value does; write conditionName)" if r.is_blank else r.value
        lines.append(f"{key} [{r.field_place} / {r.field_type} / {r.field_name}] {value}")
    place = finding.place or "not given"
    user = f"Finding (place: {place}):\n{finding.text}\n\nCandidates:\n" + "\n".join(lines)
    return SYSTEM, user, key_map


def classify(finding: Finding, candidates: list[ValueRow], chat_fn: ChatFn) -> Classification:
    system, user, key_map = build_prompt(finding, candidates)
    raw = chat_fn(system, user, OUTPUT_SCHEMA)
    try:
        data = json.loads(raw)
    except json.JSONDecodeError:
        return Classification("rejected", None, None, "", "", raw)
    if not isinstance(data, dict):
        return Classification("rejected", None, None, "", "", raw)

    picked = data.get("valueId") or None
    condition = data.get("conditionName") or None
    note, quote = str(data.get("note") or ""), str(data.get("quote") or "")
    if picked is None:
        return Classification("none", None, condition, note, quote, raw)
    if picked in key_map:
        return Classification("ok", key_map[picked], condition, note, quote, raw)
    if picked in key_map.values():
        return Classification("ok", picked, condition, note, quote, raw)
    return Classification("rejected", None, condition, note, quote, raw)


def resolve(c: Classification, rows_by_id: dict[str, ValueRow]) -> dict:
    row = rows_by_id.get(c.value_id) if c.value_id else None
    return {
        "status": c.status,
        "valueId": c.value_id,
        "fieldPlace": row.field_place if row else None,
        "fieldType": row.field_type if row else None,
        "fieldName": row.field_name if row else None,
        "value": row.value if row else None,
        "isBlankItem": bool(row and row.is_blank),
        "conditionName": c.condition_name,
        "note": c.note,
        "quote": c.quote,
    }
