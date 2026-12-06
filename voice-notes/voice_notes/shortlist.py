import hashlib
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from . import config
from .db import ValueRow


def value_text(row: ValueRow) -> str:
    return f"{row.field_name}: {row.value}"


@dataclass
class Index:
    rows: list[ValueRow]  # non-blank rows, aligned with vectors
    vectors: np.ndarray  # L2-normalised
    blanks: dict[str, ValueRow]  # field_id -> that field's blank item
    general: dict[str, list[ValueRow]]  # place -> blank items of fields that have no other value ("General")


def _normalise(m: np.ndarray) -> np.ndarray:
    norms = np.linalg.norm(m, axis=-1, keepdims=True)
    return m / np.where(norms == 0, 1, norms)


def build_index(
    rows: list[ValueRow],
    embed_fn: Callable[[list[str]], np.ndarray],
    model: str = config.EMBED_MODEL,
    cache_dir: Path = config.CACHE_DIR,
) -> Index:
    # Blank items would only match on the field name; they join the shortlist via their field instead.
    values = [r for r in rows if not r.is_blank]
    blanks = {r.field_id: r for r in rows if r.is_blank}
    valued_fields = {r.field_id for r in values}
    general: dict[str, list[ValueRow]] = {}
    for r in blanks.values():
        if r.field_id not in valued_fields:
            general.setdefault(r.field_place, []).append(r)
    texts = [value_text(r) for r in values]

    h = hashlib.sha256(model.encode())
    for r, t in zip(values, texts):
        h.update(f"{r.value_id}\t{t}\n".encode())
    cache = Path(cache_dir) / f"emb-{model.replace(':', '_')}-{h.hexdigest()[:12]}.npy"

    if cache.exists():
        vectors = np.load(cache)
    else:
        vectors = _normalise(np.asarray(embed_fn(texts), dtype=np.float32))
        cache.parent.mkdir(parents=True, exist_ok=True)
        np.save(cache, vectors)
    return Index(values, vectors, blanks, general)


def shortlist(index: Index, query_vec: np.ndarray, place: str | None, k: int = config.TOP_K) -> list[ValueRow]:
    sims = index.vectors @ _normalise(np.asarray(query_vec, dtype=np.float32))
    if place is not None:
        allowed = np.array([r.field_place == place for r in index.rows])
        sims = np.where(allowed, sims, -np.inf)
    order = [i for i in np.argsort(-sims, kind="stable")[:k] if np.isfinite(sims[i])]
    top = [index.rows[i] for i in order]

    blanks, seen = [], set()
    for r in top:
        if r.field_id not in seen and r.field_id in index.blanks:
            seen.add(r.field_id)
            blanks.append(index.blanks[r.field_id])
    # Blank-only fields have nothing to embed, so they'd never be reachable; offer those of the places in play.
    for place in dict.fromkeys(r.field_place for r in top):
        blanks += [g for g in index.general.get(place, []) if g.field_id not in seen]
    return top + blanks
