# Voice notes → report fields: Phase 1 prototype

## Goal
Build a **standalone Python prototype** that takes a few short inspection voice recordings, transcribes them correctly, and suggests which report field and value each spoken finding belongs to. This is **phase 1 only**: get a correct transcript and a first classification on small samples. **No tuning** (no glossary building, prompt iteration, threshold tweaking or fine-tuning). We only want a baseline accuracy number.

Do **not** touch the Spring Boot app, the frontend or docker-compose in this phase.

## Context
- The app is a home inspection report tool (Spring Boot + SQLite + a WeasyPrint Flask service). The inspector (my dad) wants to dictate findings during the inspection instead of clicking field values afterward.
- Everything runs **offline on a local GPU**. Right now that's an RTX 2060 (6 GB VRAM); an RTX 5070 (12 GB) is coming later. Don't send any audio or text to cloud APIs.
- The inspector may speak **English, Mandarin, or a mix** (Chinese sentences with English trade terms like "flashing", "GFCI", "furnace"). Report values are in English.

## Data the classifier matches against (SQLite, read-only)
- `inspection_field_definition(id, field_name, field_place, field_type, ...)`, about 690 rows
  - `field_place` ∈ roofing, exterior, structure, electrical, heating, cooling, insulation, plumbing, interior
  - `field_type` ∈ description, limitations, recommendations
- `inspection_field_definition_value(id, inspection_field_definition_id, value, default_implication)`, about 5,900 rows. Every field has a `blank item` value for findings that don't match any canned value.
- Use a copy of the real database (or `seed/field_definitions.sql` loaded into a temp SQLite file). Never write to the live DB.

## How the inspector will speak
Trigger words mark the findings that matter. Everything outside them (small talk with the client, explanations) is ignored:

> "…nice neighbourhood. **Note, roofing:** shingles curling on the south slope, about five years left. **End.** So the gutters…"

- Support English `Note <place>` … `End` and Chinese equivalents. Make the trigger words configurable, e.g. `记录` / `结束`.
- If a file contains **no** trigger words, treat the whole file as one finding (short memos recorded one at a time).
- The place after "Note" is optional. If it's missing or unrecognised, search across all places.

## Pipeline
1. **Transcribe** with `faster-whisper`, model `large-v3-turbo`, `compute_type="int8_float16"`.
   - CLI flag for language: `en`, `zh`, or auto.
   - Pass an `initial_prompt` containing common trade terms in English and Chinese, to help with mixed speech. Keep it as a hard-coded starter list; don't tune it.
   - Keep segment start/end timestamps (needed later for photo matching).
   - Free the Whisper model from GPU memory before step 3 (6 GB is tight).
2. **Extract findings:** use regex/string matching on the transcript to pull out the "Note … End" snippets, with each snippet's place (if given) and its start time. No LLM in this step.
3. **Shortlist candidates:** embed every `field_name + value` once with a **multilingual** embedding model (`bge-m3` through Ollama) and cache the vectors to disk. For each finding, take the top ~15 candidate values by cosine similarity, filtered to the snippet's place if one was given.
4. **Classify** with a local LLM through **Ollama** (e.g. `qwen2.5:7b` or `qwen3:8b`, Q4). Give the model the finding text plus the 15 candidates with their IDs. Use Ollama's `format` parameter with a JSON schema so the output always parses:
   `{ "valueId": string | null, "conditionName": string | null, "note": string, "quote": string }`
   - `valueId` must be one of the candidate IDs, or null meaning "blank item" (then fill `conditionName`).
   - `note` is an English note for the report, even when the speech was Chinese.
   - `quote` is the exact transcript text the decision is based on.
   - In code, reject any `valueId` that isn't in the candidate list.

## Output
For each input file, write `out/<name>.json` with the transcript segments, the extracted findings and the classification of each finding (including the resolved field_place / field_type / field_name / value text, so a person can read it). Also print a readable table to the console.

## Evaluation (baseline only)
- `samples/` holds a handful of recordings (start with 5–10), plus `samples/expected.json` that I fill in by hand: for each finding, the correct `valueId` (or `blank`).
- An `eval.py` (or `--eval` flag) reports:
  - transcription spot-check output (transcript printed next to my expected quote)
  - finding extraction: how many findings were found vs expected
  - **top-1 accuracy** of the classification, and **top-15 recall** of the shortlist (was the right value among the candidates at all?). That number tells us whether a miss came from retrieval or from the LLM.

## Structure
- New top-level folder `voice-notes/` with `transcribe.py`, `extract.py`, `classify.py`, `run.py`, `eval.py`, `requirements.txt` and a short `README.md` (setup, the Ollama models to pull, how to run).
- Keep it simple, plain functions, no frameworks. Config through CLI flags or a small `config.py`.

## Out of scope for this phase
- Spring/Docker integration, the review UI, audio storage
- Photo ↔ finding timestamp matching (but keep the timestamps)
- Glossary, prompt tuning, speaker diarization, re-encoding audio
