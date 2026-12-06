import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from voice_notes.extract import Segment, Word  # noqa: E402


def segs(*phrases: str) -> list[Segment]:
    """One Segment per phrase; word i (counted across all phrases) spans i..i+1 seconds."""
    out, t = [], 0
    for phrase in phrases:
        words = []
        for w in phrase.split(" "):
            words.append(Word(" " + w, float(t), float(t + 1)))
            t += 1
        out.append(Segment(words[0].start, words[-1].end, "".join(w.text for w in words), words))
    return out

import re  # noqa: E402

import numpy as np  # noqa: E402

from voice_notes.db import ValueRow  # noqa: E402

VOCAB = ["shingles", "curling", "worn", "gutters", "leaking", "drain", "slow", "roofing", "sloped", "asphalt", "water"]


def fake_embed(texts: list[str]) -> np.ndarray:
    """Bag-of-words over a tiny vocabulary: enough to make similarity predictable."""
    out = np.zeros((len(texts), len(VOCAB)), dtype=np.float32)
    for i, t in enumerate(texts):
        for tok in re.findall(r"[a-z]+", t.lower()):
            if tok in VOCAB:
                out[i, VOCAB.index(tok)] += 1
    return out


def _row(vid, fid, name, place, ftype, value):
    return ValueRow(vid, fid, name, place, ftype, value)


ROWS = [
    _row("v-curl", "f-shingle", "Sloped roofing|Asphalt shingles", "roofing", "recommendations", "Curling shingles"),
    _row("v-worn", "f-shingle", "Sloped roofing|Asphalt shingles", "roofing", "recommendations", "Worn shingles"),
    _row("b-shingle", "f-shingle", "Sloped roofing|Asphalt shingles", "roofing", "recommendations", "blank item"),
    _row("v-gutter", "f-gutter", "Gutters", "roofing", "recommendations", "Leaking gutters"),
    _row("b-gutter", "f-gutter", "Gutters", "roofing", "recommendations", "blank item"),
    _row("v-drain", "f-drain", "Drain", "plumbing", "recommendations", "Slow drain"),
    _row("b-drain", "f-drain", "Drain", "plumbing", "recommendations", "blank item"),
    _row("b-rgen", "f-rgen", "Recommendations|General", "roofing", "recommendations", "blank item"),  # blank-only field
]
EXTRA_ROW = _row("v-gutter2", "f-gutter", "Gutters", "roofing", "recommendations", "Gutters overflowing water")


class FakeChat:
    """Stands in for ollama_api.chat_json: returns a canned reply and records each call."""

    def __init__(self, reply: str):
        self.reply = reply
        self.calls = 0
        self.last = None

    def __call__(self, system: str, user: str, schema: dict) -> str:
        self.calls += 1
        self.last = (system, user, schema)
        return self.reply


def fake_chat_picking(key: str | None) -> FakeChat:
    value = "null" if key is None else f'"{key}"'
    return FakeChat(f'{{"valueId": {value}, "conditionName": null, "note": "Note.", "quote": "q"}}')
