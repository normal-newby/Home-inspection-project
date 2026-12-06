# Voice notes → report fields (phase 1 prototype)

Standalone, offline prototype: transcribe inspection voice memos, pull out the dictated findings and suggest a report value for each.
It does not touch the Spring app. See [docs/SPEC.md](docs/SPEC.md) for the goal and [docs/DESIGN.md](docs/DESIGN.md) for the decisions; [docs/PLAN.md](docs/PLAN.md) is the build plan.

## Setup (Windows, NVIDIA GPU)

```powershell
cd voice-notes
C:\Python314\python.exe -m venv .venv
.venv\Scripts\python -m pip install -r requirements.txt
ollama pull bge-m3
ollama pull qwen2.5:7b
```

- `requirements.txt` includes NVIDIA's cuBLAS/cuDNN wheels; `transcribe.py` puts their DLL folders on the search path.
- The first transcription downloads the Whisper model (~1.6 GB). The first run also embeds every report value (~4 min on an RTX 2060),
  cached in `cache/` and rebuilt automatically when the values change.
- If an import fails with "being used by another process", antivirus is still scanning freshly installed DLLs: wait a minute and retry.
- On a 6 GB card qwen2.5:7b runs partly on the CPU (~15 s per finding).

## How to speak

> "…nice neighbourhood. **Start note, roofing.** Shingles curling on the south slope, about five years left. **End note.** So the gutters…"

- Triggers: `start note` … `end note` ("notes" also works), or `开始记录` … `结束记录` (traditional 開始記錄 and Whisper's 纪录 spelling also match).
  Change them in `config.py`.
- The word right after `start note` may be a place: roofing, exterior, structure, electrical, heating, cooling, insulation, plumbing, interior.
  Anything else (or nothing) searches all places.
- A recording with no triggers is treated as one finding.

## Run

```powershell
.venv\Scripts\python run.py samples\            # every audio file in the folder
.venv\Scripts\python run.py a.m4a b.m4a --language zh
```

Options: `--language en|zh|auto` (default auto), `--db <snapshot>` (a copy made with `sqlite3 data/database.db ".backup snap.db"`;
never the live file; default is `seed/field_definitions.sql`), `--llm qwen3:8b`, `--out <dir>`.
Writes `out/<name>.json` (transcript segments, findings with times, shortlist, chosen value) and prints a table.

## Evaluate

Put recordings in `samples/` (gitignored) and write `samples/expected.json`, findings listed in the order they're spoken:

```json
{
  "roof1.m4a": [
    { "valueId": "ad983457-56bd-48ce-840d-2411624ec2da", "quote": "shingles curling on the south slope" },
    { "valueId": "blank", "quote": "something no listed value covers" }
  ]
}
```

`valueId` is a value id, a field's `blank item` id (right field, value written by hand), or `"blank"` (nothing fits).
Find ids in `out/*.json` (`candidates`, `result.valueId`) or in `seed/field_definitions.sql`.

```powershell
.venv\Scripts\python run.py samples\
.venv\Scripts\python eval.py
```

`eval.py` prints the transcript spot-check, findings found vs expected, top-1 accuracy, field top-1 and top-15 recall,
and each miss labelled `retrieval` (right value never shortlisted), `llm` (shortlisted, not picked), `not extracted`,
or `misaligned` (that file's finding count differs from expected.json, so position matching can't be trusted).
A finding whose LLM call failed has `status: "error"` in the output; the rest of the run continues.

## Layout

- `run.py`, `eval.py`: the two commands.
- `voice_notes/`: the pipeline, one module per step: `transcribe` → `extract` → `shortlist` (embeddings via `ollama_api`) → `classify`;
  `db` loads the report values, `config` holds models, triggers and paths.
- `tests/`: unit tests. `docs/`: spec, design and build plan.
- `samples/`, `out/`, `cache/`: recordings, results and the embedding cache (gitignored).

## Tests

```powershell
.venv\Scripts\python -m pytest
```

Unit tests use fakes for Whisper and Ollama, so they need neither.
