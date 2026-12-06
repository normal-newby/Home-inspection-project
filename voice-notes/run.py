import argparse
import json
import sys
from collections.abc import Callable
from pathlib import Path

import numpy as np

from voice_notes import config
from voice_notes import ollama_api
from voice_notes.classify import ChatFn, Classification, classify, resolve
from voice_notes.db import ValueRow, load_values
from voice_notes.extract import Segment, extract_findings
from voice_notes.shortlist import build_index, shortlist

AUDIO_EXTS = {".wav", ".m4a", ".mp3", ".ogg", ".flac"}


def process(
    transcripts: dict[str, list[Segment]],
    rows: list[ValueRow],
    embed_fn: Callable[[list[str]], np.ndarray],
    chat_fn: ChatFn,
    cache_dir: Path = config.CACHE_DIR,
) -> dict[str, dict]:
    index = build_index(rows, embed_fn, cache_dir=cache_dir)
    rows_by_id = {r.value_id: r for r in rows}
    findings = {name: extract_findings(segs) for name, segs in transcripts.items()}

    # Embed every finding before the first chat call, so the embedder is unloaded when the LLM loads.
    texts = [f.text for fs in findings.values() for f in fs]
    vectors = iter(embed_fn(texts)) if texts else iter(())

    docs = {}
    for name, segs in transcripts.items():
        out_findings = []
        for f in findings[name]:
            cands = shortlist(index, next(vectors), f.place)
            try:
                result = resolve(classify(f, cands, chat_fn), rows_by_id)
            except ollama_api.OllamaError as e:
                # One failed call (e.g. out of memory) shouldn't throw away the rest of the run.
                result = resolve(Classification("error", None, None, "", "", str(e)), rows_by_id)
                result["error"] = str(e)
            out_findings.append({
                "text": f.text, "place": f.place, "start": f.start, "end": f.end,
                "candidates": [r.value_id for r in cands],
                "result": result,
            })
        docs[name] = {
            "file": name,
            "segments": [{"start": s.start, "end": s.end, "text": s.text} for s in segs],
            "findings": out_findings,
        }
    return docs


def write_outputs(docs: dict[str, dict], out_dir: Path) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    for name, doc in docs.items():
        path = out_dir / f"{Path(name).stem}.json"
        path.write_text(json.dumps(doc, ensure_ascii=False, indent=2), encoding="utf-8")


def _cut(s: str | None, n: int) -> str:
    s = (s or "").replace("\n", " ")
    return s if len(s) <= n else s[: n - 1] + "…"


def print_table(docs: dict[str, dict]) -> None:
    row = "{:<16} {:>5}  {:<10} {:<40} {:<40} {:<40} {}"
    print(row.format("file", "time", "place", "finding", "field", "value", "status"))
    for name, doc in docs.items():
        for f in doc["findings"]:
            r = f["result"]
            t = f["start"]
            field = f"{r['fieldPlace']} / {r['fieldName']}" if r["fieldName"] else ""
            value = f"blank item: {r['conditionName'] or '?'}" if r["isBlankItem"] else r["value"]
            print(row.format(
                _cut(name, 16), f"{int(t // 60)}:{int(t % 60):02d}", f["place"] or "-",
                _cut(f["text"], 40), _cut(field, 40), _cut(value, 40), r["status"],
            ))


def _audio_files(inputs: list[str]) -> list[Path]:
    paths = []
    for item in map(Path, inputs):
        if item.is_dir():
            paths += sorted(p for p in item.iterdir() if p.suffix.lower() in AUDIO_EXTS)
        else:
            paths.append(item)
    return paths


def main(argv: list[str] | None = None) -> int:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser(description="Voice notes -> suggested report values (phase 1 prototype)")
    ap.add_argument("inputs", nargs="+", help="audio files or folders")
    ap.add_argument("--language", choices=["en", "zh", "auto"], default="auto")
    ap.add_argument("--db", type=Path, help="read-only snapshot of the app database (default: seed SQL)")
    ap.add_argument("--llm", default=config.LLM_MODEL)
    ap.add_argument("--out", type=Path, default=config.OUT_DIR)
    args = ap.parse_args(argv)

    paths = _audio_files(args.inputs)
    if not paths:
        print("No audio files found.", file=sys.stderr)
        return 2

    try:
        ollama_api.check_models([config.EMBED_MODEL, args.llm])  # fail before minutes of transcription
    except ollama_api.OllamaError as e:
        print(e, file=sys.stderr)
        return 1

    from voice_notes.transcribe import transcribe_files  # imported late: pulls in faster-whisper / CUDA

    transcripts = transcribe_files(paths, None if args.language == "auto" else args.language)
    rows = load_values(args.db)
    try:
        docs = process(transcripts, rows, ollama_api.embed,
                       lambda s, u, schema: ollama_api.chat_json(args.llm, s, u, schema))
    except ollama_api.OllamaError as e:
        print(e, file=sys.stderr)
        return 1
    finally:
        try:
            ollama_api.unload(args.llm)  # free the GPU so a rerun can load Whisper
        except ollama_api.OllamaError:
            pass
    write_outputs(docs, args.out)
    print_table(docs)
    return 0


if __name__ == "__main__":
    sys.exit(main())
