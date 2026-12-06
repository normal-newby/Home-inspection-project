# Voice notes phase 1 — design

Short design on top of [SPEC.md](SPEC.md). SPEC.md is the base; this file records only what was decided after it.
Where the two disagree, this file wins.

## Why
The inspector wants to dictate findings during the inspection instead of clicking values afterward.
Phase 1 produces a baseline accuracy number (transcript → finding → report value) with no tuning, to see whether the idea is viable and where it fails (retrieval vs LLM).

## Goals / non-goals
- Goal: offline pipeline on the RTX 2060 (6 GB) that writes `out/<name>.json` + a console table, and an eval that reports top-1 accuracy and top-15 recall.
- Non-goals: anything in SPEC "Out of scope", tuning of any kind, Chinese place-name lookup.
- Anti-goal: touching the Spring app, frontend, docker-compose, or the live `data/database.db`.

## Approaches considered (for blank items)
Every field has its own `blank item` value, so a bare `valueId: null` doesn't say which field a non-canned finding belongs to.
- **A (chosen):** for each field that appears in the top-15 shortlist, add that field's blank-item value as an extra candidate. The model always picks a real value ID; picking a blank item also picks its field, and the model fills `conditionName`. `null` means "nothing fits at all".
- B: keep `valueId: null` for blank items and add a `fieldId` to the output. Rejected: two IDs to validate, and one is used only some of the time.
- C: leave null as "unassigned". Rejected: the field choice is left to a person, and the score never measures it.

## Decisions
- **One value per finding.** The model picks one value ID; the field (place, type, name) is resolved from that value's definition. There is no separate field pick.
- **Candidates:** the top 15 values by cosine similarity, plus the blank item of each distinct field among them, plus the blank items of the blank-only fields (mostly each place's "General" fields, which have no value to embed) for each place among them, at most 3 per place. The ID check in code accepts only IDs from this combined list.
- **Embedding the values:** blank-item rows are left out of the embedding index, because "field name + blank item" would only match on the field name. They enter the shortlist through the rule above.
- **Triggers:** `start note` … `end note` (English, plural "notes" accepted) and `开始记录` … `结束记录` (Chinese, plus traditional 開始記錄/結束記錄 and Whisper's 纪录 spelling), editable in `config.py`. Matching ignores case and surrounding punctuation. The Whisper `initial_prompt` contains no trigger words and transcription skips silence (VAD), because Whisper can repeat its prompt over silence and create fake findings.
- **Place after the start trigger:** used as a filter only if it exactly matches one of the 9 English `field_place` names; otherwise search all places. No Chinese place lookup.
- **No triggers in a file:** treat the whole transcript as one finding (as in SPEC).
- **Models:** Whisper `large-v3-turbo`, `int8_float16`; embeddings `bge-m3`; LLM `qwen2.5:7b`. The LLM can be swapped with `--llm` (e.g. `qwen3:8b`).
- **GPU memory:** free Whisper before step 3. Call Ollama with `keep_alive: 0` so the embedding model and the LLM aren't loaded at the same time.
- **Database:** default is `seed/field_definitions.sql` loaded into a temp SQLite file. `--db <path>` points at a snapshot made with `sqlite3 .backup` (never the live file). Opened read-only.
- **Embedding cache:** stored on disk under `voice-notes/cache/`, keyed by embedding model + a hash of the value rows, so it rebuilds when the data changes.
- **Eval matching:** `samples/expected.json` lists findings per file in the order they're spoken; extracted findings are matched to expected ones by that order. Each expected value is a value ID (a blank-item ID counts as "right field, blank item") or `"blank"` (nothing fits).
- **Layout:** everything lives in `voice-notes/` (code, SPEC, this design, plan, README). `samples/`, `out/` and `cache/` are gitignored.

## Left to the builder
Regex details, the prompt wording (a reasonable first draft, not tuned), the starter `initial_prompt` term list, the console table format, and the `out/*.json` field names beyond what SPEC lists.
