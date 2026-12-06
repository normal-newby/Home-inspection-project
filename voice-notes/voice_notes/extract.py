import bisect
import re
from dataclasses import dataclass

from . import config


@dataclass
class Word:
    text: str  # keeps Whisper's leading space
    start: float
    end: float


@dataclass
class Segment:
    start: float
    end: float
    text: str
    words: list[Word]


@dataclass
class Finding:
    text: str
    place: str | None
    start: float
    end: float


_CONTENT = re.compile(r"[^\W_](?:.*[^\W_])?", re.S)
_PLACE_WORD = re.compile(r"[\W_]*([A-Za-z]+)(?![A-Za-z])")


def _trigger_pattern(trigger: str) -> str:
    if trigger.isascii():
        body = r"[\W_]*".join(re.escape(p) for p in trigger.split())
        # Letter guards stop "restart notebook" from matching "start note".
        return rf"(?<![A-Za-z]){body}s?(?![A-Za-z])"  # "notes" is heard as often as "note"
    return r"[\s，,。.、]*".join(re.escape(c) for c in trigger if not c.isspace())


def _compile(triggers: list[str]) -> re.Pattern:
    return re.compile("|".join(f"(?:{_trigger_pattern(t)})" for t in triggers), re.IGNORECASE)


def extract_findings(
    segments: list[Segment],
    start_triggers: list[str] = config.START_TRIGGERS,
    end_triggers: list[str] = config.END_TRIGGERS,
    places: frozenset[str] = config.PLACES,
) -> list[Finding]:
    words = [w for s in segments for w in (s.words or [Word(s.text, s.start, s.end)])]
    if not words:
        return []

    offsets, pos = [], 0
    for w in words:
        offsets.append(pos)
        pos += len(w.text)
    text = "".join(w.text for w in words)

    def word_at(offset: int) -> Word:
        return words[bisect.bisect_right(offsets, offset) - 1]

    def make(a: int, b: int, start_time: float) -> Finding | None:
        place = None
        pm = _PLACE_WORD.match(text, a, b)
        if pm and pm.group(1).lower() in places:
            place = pm.group(1).lower()
            a = pm.end()
        cm = _CONTENT.search(text[a:b])
        if not cm:
            return None
        return Finding(cm.group(0), place, start_time, word_at(a + cm.end() - 1).end)

    events = [(m, True) for m in _compile(start_triggers).finditer(text)]
    if not events:
        f = make(0, len(text), words[0].start)
        return [f] if f else []
    events += [(m, False) for m in _compile(end_triggers).finditer(text)]
    events.sort(key=lambda e: e[0].start())

    found, open_m = [], None

    def close(at: int) -> None:
        f = make(open_m.end(), at, word_at(open_m.start()).start)
        if f:
            found.append(f)

    for m, is_start in events:
        if open_m is not None:
            close(m.start())
            open_m = None
        if is_start:
            open_m = m
    if open_m is not None:
        close(len(text))
    return found
