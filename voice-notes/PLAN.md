# Voice notes phase 1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A standalone offline Python prototype that turns inspection voice recordings into suggested report values, plus an eval that gives a baseline top-1 accuracy and top-15 recall.

**Architecture:** Plain modules in `voice-notes/`, one per pipeline step. `run.py` transcribes every input file first (Whisper on the GPU), frees Whisper, then extracts findings with regex, shortlists candidate values with bge-m3 embeddings (cached on disk) and asks a local LLM through Ollama's HTTP API to pick one. Results go to `out/<name>.json`, and `eval.py` scores those files against a hand-written `samples/expected.json`. Ollama and Whisper are hidden behind small functions that are passed in, so unit tests use fakes and never need a GPU.

**Tech Stack:** Python 3.14 (`C:\Python314`), faster-whisper 1.2.x (CTranslate2 4.9.x), numpy, requests, pytest, Ollama (Windows install, `http://localhost:11434`), SQLite via the stdlib `sqlite3`.

**Spec:** `voice-notes/SPEC.md` (base) and `voice-notes/DESIGN.md` (decisions on top of it; it wins where they differ). Read both.

## Global Constraints

- Do not touch anything outside `voice-notes/`: not the Spring Boot app, the frontend, docker-compose, or the root `.gitignore`.
- Never send audio or text to a cloud API. Only `localhost` Ollama and local Whisper.
- Never open `data/database.db` (the live database). Default data source: `seed/field_definitions.sql` loaded into a temp SQLite file. `--db` accepts a snapshot path, opened read-only (`file:<path>?mode=ro`).
- Whisper: model `large-v3-turbo`, `compute_type="int8_float16"`, `device="cuda"`. Free it (`del model; gc.collect()`) before any Ollama call.
- Embeddings: Ollama model `bge-m3`. LLM: Ollama model `qwen2.5:7b` by default, `--llm` to override.
- Every Ollama request sends `"keep_alive": 0` for embeddings, so the embedding model and the LLM are never loaded on the GPU together.
- Triggers: start `start note` / `开始记录`, end `end note` / `结束记录`, all in `config.py`.
- Places (exact `field_place` values): `roofing, exterior, structure, electrical, heating, cooling, insulation, plumbing, interior`.
- Shortlist size `TOP_K = 15`, plus the blank item of each distinct field among those 15.
- LLM output schema (SPEC): `{ "valueId": string | null, "conditionName": string | null, "note": string, "quote": string }`.
- No tuning: the prompt, the Whisper `initial_prompt` term list and the regexes are a reasonable first draft, written once.
- **Do not commit.** The user commits their own work. At the end of each task, list the files it created or changed, and leave them in the working tree.
- Sparse comments: a short "why" note only where the code isn't obvious.
- Run everything from `voice-notes/` with the venv: `.venv\Scripts\python ...` (PowerShell).

## Review Focus

1. Whisper adds punctuation and capitals around triggers ("Start note, Roofing." / "End note.") and they must still match. Test: `test_triggers_tolerate_punctuation_and_case` (Task 2).
2. A trigger inside other words ("restart notebook", "the end, notes say") must not match. Test: `test_trigger_needs_word_boundaries` (Task 2).
3. Unpaired triggers: a start with no end runs to the next start or to the end of the transcript, and an end with no start is ignored. Test: `test_unpaired_triggers` (Task 2).
4. The LLM returns an ID that isn't a candidate, or JSON that doesn't parse, and the run continues with `status: "rejected"`. Tests: `test_unknown_key_is_rejected`, `test_unparseable_reply_is_rejected` (Task 4).
5. Silence or an empty transcript produces no findings and makes no LLM call, and is not counted as one empty finding. Test: `test_empty_transcript_has_no_findings` (Task 2).

---

## File Structure

```
voice-notes/
  SPEC.md, DESIGN.md, PLAN.md   (exist)
  .gitignore         .venv/ samples/ out/ cache/ __pycache__/ .pytest_cache/
  requirements.txt   faster-whisper, numpy, requests, pytest
  README.md          setup, models to pull, how to run, expected.json format
  config.py          constants only
  db.py              load value rows (seed → temp db, or read-only snapshot)
  extract.py         trigger regex → findings, with times
  ollama_api.py      embed() and chat_json() over Ollama HTTP
  shortlist.py       embedding index + cache, top-k + blank items
  classify.py        prompt, LLM call, validation, resolution to readable fields
  transcribe.py      faster-whisper wrapper, CUDA DLL setup, GPU free
  run.py             CLI: transcribe all → extract → shortlist → classify → out/*.json + table
  eval.py            CLI: score out/*.json against samples/expected.json
  tests/             test_db.py, test_extract.py, test_shortlist.py, test_classify.py, test_run.py, test_eval.py
  samples/  out/  cache/   (gitignored, created at runtime)
```

Tests import modules from the folder root: add `tests/conftest.py` that inserts the `voice-notes/` directory into `sys.path`.

---

### Task 1: Scaffold, config and value loading

**Files:**
- Create: `voice-notes/.gitignore`, `voice-notes/requirements.txt`, `voice-notes/config.py`, `voice-notes/db.py`, `voice-notes/tests/conftest.py`, `voice-notes/tests/test_db.py`

**Interfaces:**
- Produces (`config.py`): `PLACES: frozenset[str]`, `START_TRIGGERS: list[str] = ["start note", "开始记录"]`, `END_TRIGGERS: list[str] = ["end note", "结束记录"]`, `TOP_K = 15`, `OLLAMA_URL = "http://localhost:11434"`, `EMBED_MODEL = "bge-m3"`, `LLM_MODEL = "qwen2.5:7b"`, `WHISPER_MODEL = "large-v3-turbo"`, `WHISPER_COMPUTE = "int8_float16"`, `INITIAL_PROMPT: str`, `BLANK_ITEM = "blank item"`, `ROOT = Path(__file__).parent`, `SEED_SQL = ROOT.parent / "seed" / "field_definitions.sql"`, `CACHE_DIR = ROOT / "cache"`, `OUT_DIR = ROOT / "out"`, `SAMPLES_DIR = ROOT / "samples"`.
- Produces (`db.py`):
  - `@dataclass(frozen=True) class ValueRow: value_id: str; field_id: str; field_name: str; field_place: str; field_type: str; value: str`, with property `is_blank -> bool` (`value == BLANK_ITEM`).
  - `load_values(db_path: Path | None = None) -> list[ValueRow]`: all value rows joined to their definitions, ordered by `value_id`.

- [ ] **Step 1: Create the venv and install deps**

Run (PowerShell, in `voice-notes/`): `C:\Python314\python.exe -m venv .venv; .venv\Scripts\python -m pip install -r requirements.txt`
Expected: installs `faster-whisper`, `numpy`, `requests`, `pytest` without errors.

`INITIAL_PROMPT` is a one-line starter mixing the triggers and common trade terms in English and Chinese, e.g. `"Start note, roofing. Asphalt shingles, flashing, gutters, downspouts, soffit, fascia, GFCI, furnace, water heater, sump pump, efflorescence. End note. 开始记录，屋顶，漏水，结束记录。"` Written once, not tuned.

- [ ] **Step 2: Write the failing tests** in `tests/test_db.py`

```python
def test_seed_loads_all_values():
    rows = load_values()
    assert len(rows) == 5884
    assert {r.field_place for r in rows} == config.PLACES

def test_every_field_has_a_blank_item():
    rows = load_values()
    fields = {r.field_id for r in rows}
    blank_fields = {r.field_id for r in rows if r.is_blank}
    assert fields == blank_fields

def test_snapshot_is_opened_read_only(tmp_path):
    # build a tiny db from the seed, then prove load_values can't write to it
    ...  # create tmp db via sqlite3 executescript(seed text); call load_values(path); assert rows
         # and assert the file's mtime/bytes are unchanged afterwards
```

(If `test_every_field_has_a_blank_item` fails against the seed, report which fields lack one and relax it to "almost every". Don't fix the seed.)

- [ ] **Step 3: Run to verify they fail**

Run: `.venv\Scripts\python -m pytest tests/test_db.py -v`
Expected: FAIL (`ModuleNotFoundError: db`).

- [ ] **Step 4: Implement `config.py` and `db.py`**

Seed path: `executescript` the whole SQL file into a `tempfile.NamedTemporaryFile(suffix=".db", delete=False)` path, query it, then delete the file. Snapshot path: `sqlite3.connect(f"file:{path.as_posix()}?mode=ro", uri=True)`.

- [ ] **Step 5: Run to verify they pass**

Run: `.venv\Scripts\python -m pytest tests/test_db.py -v`
Expected: 3 passed.

- [ ] **Step 6: Checkpoint.** List the files for the user to commit. Don't commit.

---

### Task 2: Finding extraction

**Files:**
- Create: `voice-notes/extract.py`, `voice-notes/tests/test_extract.py`

**Interfaces:**
- Consumes: `config.START_TRIGGERS`, `config.END_TRIGGERS`, `config.PLACES`.
- Produces:
  - `@dataclass class Word: text: str; start: float; end: float` (text keeps Whisper's leading space)
  - `@dataclass class Segment: start: float; end: float; text: str; words: list[Word]`
  - `@dataclass class Finding: text: str; place: str | None; start: float; end: float`
  - `extract_findings(segments: list[Segment], start_triggers=config.START_TRIGGERS, end_triggers=config.END_TRIGGERS, places=config.PLACES) -> list[Finding]`

`Word` and `Segment` live here (not in `transcribe.py`), so extraction and its tests don't import faster-whisper.

Algorithm (not determined by the tests):
1. Join every word's `text` across all segments into one string. Record each word's character start offset so any offset maps back to a word, and so to a time.
2. Trigger regex: split the trigger on spaces. ASCII parts are joined by `[\W_]*` (any punctuation or whitespace), and the whole pattern is wrapped in `(?<![A-Za-z])…(?![A-Za-z])`. Chinese triggers have each character joined by `[\s，,。.、]*`. Compile with `re.IGNORECASE`.
3. Walk the start and end matches in order. A finding opens at a start and closes at the next end or the next start, whichever comes first. If neither comes, it closes at the end of the text. Ends without an open finding are ignored.
4. Place: if the finding's text begins (after punctuation/space) with a word whose lowercase form is in `places`, set `place` and strip that word.
5. Text: strip surrounding whitespace and punctuation. Skip findings whose text is empty.
6. No start trigger anywhere: the whole joined text is one finding with `place=None`, unless it's empty.
7. `start` = start time of the word holding the start trigger's first character (or the first word's start if there's no trigger). `end` = end time of the last word before the closing trigger (or the last word).

- [ ] **Step 1: Write the failing tests** in `tests/test_extract.py`, with a helper `segs(*phrases)` that builds one `Segment` per phrase, splits each phrase into `Word`s on spaces (leading space kept), and gives word *i* the time `i..i+1` seconds.

```python
def test_note_with_place():
    f = extract_findings(segs("Nice neighbourhood. Start note, roofing: shingles curling on the south slope. End note. So the gutters"))
    assert [(x.place, x.text) for x in f] == [("roofing", "shingles curling on the south slope")]
    assert f[0].start == 2.0  # "Start" is word index 2

def test_note_without_place_searches_all():
    f = extract_findings(segs("start note GFCI missing in the kitchen end note"))
    assert f[0].place is None and f[0].text == "GFCI missing in the kitchen"

def test_unrecognised_place_word_stays_in_text():
    f = extract_findings(segs("Start note garage door sticks. End note."))
    assert f[0].place is None and f[0].text.startswith("garage door")

def test_triggers_tolerate_punctuation_and_case():
    f = extract_findings(segs("START NOTE. Plumbing - slow drain. End-note."))
    assert [(x.place, x.text) for x in f] == [("plumbing", "slow drain")]

def test_trigger_needs_word_boundaries():
    f = extract_findings(segs("restart notebook then start note roofing old shingles end note"))
    assert len(f) == 1 and f[0].text == "old shingles"

def test_unpaired_triggers():
    f = extract_findings(segs("end note ignored. start note heating rusty furnace start note cooling no AC"))
    assert [(x.place, x.text) for x in f] == [("heating", "rusty furnace"), ("cooling", "no AC")]

def test_no_triggers_is_one_finding():
    f = extract_findings(segs("Water stain on the bedroom ceiling."))
    assert len(f) == 1 and f[0].place is None and f[0].text == "Water stain on the bedroom ceiling"

def test_empty_transcript_has_no_findings():
    assert extract_findings([]) == []
    assert extract_findings(segs("start note end note")) == []

def test_chinese_triggers():
    f = extract_findings(segs("开始记录 屋顶 flashing 生锈 结束记录"))
    assert f[0].text == "屋顶 flashing 生锈" and f[0].place is None  # no Chinese place lookup
```

- [ ] **Step 2: Run to verify they fail**

Run: `.venv\Scripts\python -m pytest tests/test_extract.py -v`
Expected: FAIL (`ModuleNotFoundError: extract`).

- [ ] **Step 3: Implement `extract.py`** following the algorithm above.

- [ ] **Step 4: Run to verify they pass**

Run: `.venv\Scripts\python -m pytest tests/test_extract.py -v`
Expected: 9 passed.

- [ ] **Step 5: Checkpoint.** List the files. Don't commit.

---

### Task 3: Ollama client and the candidate shortlist

**Files:**
- Create: `voice-notes/ollama_api.py`, `voice-notes/shortlist.py`, `voice-notes/tests/test_shortlist.py`

**Interfaces:**
- Consumes: `db.ValueRow`, `config.*`.
- Produces (`ollama_api.py`):
  - `class OllamaError(RuntimeError)`
  - `embed(texts: list[str], model: str = config.EMBED_MODEL, batch: int = 64) -> numpy.ndarray`: POST `/api/embed` with `{"model", "input": batch, "keep_alive": 0}`. Returns a float32 array of shape `(len(texts), dim)`.
  - `chat_json(model: str, system: str, user: str, schema: dict) -> str`: POST `/api/chat` with `{"model", "messages", "format": schema, "stream": False, "options": {"temperature": 0}}`, plus `"think": False` when `model` starts with `qwen3`. Returns `message.content` as the raw string.
  - Both raise `OllamaError` with a fix in the message: on connection failure, "is Ollama running? (ollama serve)"; on HTTP 404 / "model not found", ``ollama pull <model>``.
- Produces (`shortlist.py`):
  - `def value_text(row: ValueRow) -> str`: `f"{row.field_name}: {row.value}"`
  - `@dataclass class Index: rows: list[ValueRow]; vectors: numpy.ndarray; blanks: dict[str, ValueRow]` (`rows` = non-blank rows, `vectors` L2-normalised and row-aligned, `blanks` = field_id → that field's blank item)
  - `build_index(rows: list[ValueRow], embed_fn: Callable[[list[str]], numpy.ndarray], model: str = config.EMBED_MODEL, cache_dir: Path = config.CACHE_DIR) -> Index`. The cache file is `cache_dir / f"emb-{model}-{h}.npy"`, where `h` = the first 12 hex digits of the sha256 over `model` + every `value_id + "\t" + value_text(row)` in order. If the file exists, load it instead of calling `embed_fn`.
  - `shortlist(index: Index, query_vec: numpy.ndarray, place: str | None, k: int = config.TOP_K) -> list[ValueRow]`: the top `k` non-blank rows by cosine similarity (restricted to `field_place == place` when `place` is set), followed by the blank item of each distinct field among them, in first-seen order and without duplicates.

- [ ] **Step 1: Write the failing tests** in `tests/test_shortlist.py`. Use a fake `embed_fn` that maps text to a bag-of-words vector over a tiny fixed vocabulary, and hand-made `ValueRow`s across two places, including blank items.

```python
def test_shortlist_ranks_by_similarity_and_appends_blank_items(tmp_path):
    idx = build_index(ROWS, fake_embed, cache_dir=tmp_path)
    got = shortlist(idx, fake_embed(["shingles curling"])[0], place=None, k=2)
    assert [r.value for r in got[:2]] == ["Curling shingles", "Worn shingles"]
    assert [r.is_blank for r in got[2:]] == [True]          # both top-2 share one field
    assert got[2].field_id == got[0].field_id

def test_place_filter(tmp_path):
    idx = build_index(ROWS, fake_embed, cache_dir=tmp_path)
    got = shortlist(idx, fake_embed(["shingles"])[0], place="plumbing", k=3)
    assert all(r.field_place == "plumbing" for r in got)

def test_blank_items_are_not_embedded(tmp_path):
    seen = []
    build_index(ROWS, lambda t: seen.extend(t) or fake_embed(t), cache_dir=tmp_path)
    assert not any("blank item" in t for t in seen)

def test_cache_is_reused_and_invalidated(tmp_path):
    calls = []
    counting = lambda t: calls.append(1) or fake_embed(t)
    build_index(ROWS, counting, cache_dir=tmp_path)
    build_index(ROWS, counting, cache_dir=tmp_path)
    assert len(calls) == 1
    build_index(ROWS + [EXTRA_ROW], counting, cache_dir=tmp_path)
    assert len(calls) == 2

def test_ollama_down_gives_a_hint(monkeypatch):
    monkeypatch.setattr(ollama_api.config, "OLLAMA_URL", "http://127.0.0.1:9")
    with pytest.raises(OllamaError, match="ollama serve"):
        ollama_api.embed(["x"])
```

- [ ] **Step 2: Run to verify they fail**

Run: `.venv\Scripts\python -m pytest tests/test_shortlist.py -v`
Expected: FAIL (`ModuleNotFoundError`).

- [ ] **Step 3: Implement `ollama_api.py` and `shortlist.py`.** Read `config.OLLAMA_URL` at call time, not at import, so the test's monkeypatch takes effect.

- [ ] **Step 4: Run to verify they pass**

Run: `.venv\Scripts\python -m pytest tests/test_shortlist.py -v`
Expected: 5 passed.

- [ ] **Step 5: Real-data smoke check**

Run: `ollama pull bge-m3`, then
`.venv\Scripts\python -c "import db,shortlist,ollama_api as o; rows=db.load_values(); i=shortlist.build_index(rows,o.embed); q=o.embed(['shingles curling on the south slope'])[0]; [print(r.field_place,'|',r.field_name,'|',r.value[:60]) for r in shortlist.shortlist(i,q,'roofing')]"`
Expected: a `cache/emb-bge-m3-*.npy` file appears (a few minutes on the first run), and roofing rows about shingles are printed, followed by blank items. A second run is fast.

- [ ] **Step 6: Checkpoint.** List the files. Don't commit.

---

### Task 4: Classification

**Files:**
- Create: `voice-notes/classify.py`, `voice-notes/tests/test_classify.py`

**Interfaces:**
- Consumes: `ValueRow`, `Finding`, `ollama_api.chat_json` (injected as `chat_fn: Callable[[str, str, dict], str]`, i.e. system, user, schema → raw string).
- Produces:
  - `OUTPUT_SCHEMA: dict`: a JSON schema for `{valueId: string|null, conditionName: string|null, note: string, quote: string}`, all required.
  - `build_prompt(finding: Finding, candidates: list[ValueRow]) -> tuple[str, str, dict[str, str]]`: returns `(system, user, key_map)`. The candidates are shown as short keys `c1…cN` (key_map: key → value_id) rather than UUIDs, because a 7B model copies short keys reliably. Each line reads `c3 [roofing / recommendations / Sloped roofing|Asphalt shingles] <value>`. A blank item reads `… blank item (field fits but no listed value does; write conditionName)`. The system text says: pick one key or null if nothing fits; `note` is English even if the speech is Chinese; `quote` is copied exactly from the finding text.
  - `@dataclass class Classification: status: str; value_id: str | None; condition_name: str | None; note: str; quote: str; raw: str`, where `status` ∈ `"ok"` (a valid key), `"none"` (model said null), `"rejected"` (unknown key or unparseable).
  - `classify(finding: Finding, candidates: list[ValueRow], chat_fn) -> Classification`: translates the key back to the real `value_id`.
  - `resolve(c: Classification, rows_by_id: dict[str, ValueRow]) -> dict`: returns `{"status", "valueId", "fieldPlace", "fieldType", "fieldName", "value", "isBlankItem", "conditionName", "note", "quote"}`, with the readable fields `None` when there's no value.

- [ ] **Step 1: Write the failing tests** in `tests/test_classify.py`, with a fake `chat_fn` that returns a canned string and records its arguments.

```python
def test_valid_key_maps_to_value_id():
    c = classify(FINDING, CANDS, fake('{"valueId":"c2","conditionName":null,"note":"Curling shingles.","quote":"shingles curling"}'))
    assert c.status == "ok" and c.value_id == CANDS[1].value_id

def test_null_means_nothing_fits():
    c = classify(FINDING, CANDS, fake('{"valueId":null,"conditionName":null,"note":"n","quote":"q"}'))
    assert c.status == "none" and c.value_id is None

def test_unknown_key_is_rejected():
    c = classify(FINDING, CANDS, fake('{"valueId":"c99","conditionName":null,"note":"n","quote":"q"}'))
    assert c.status == "rejected" and c.value_id is None and "c99" in c.raw

def test_raw_uuid_not_in_candidates_is_rejected():
    c = classify(FINDING, CANDS, fake('{"valueId":"1af254a6-0000-0000-0000-000000000000","conditionName":null,"note":"n","quote":"q"}'))
    assert c.status == "rejected"

def test_unparseable_reply_is_rejected():
    assert classify(FINDING, CANDS, fake("not json")).status == "rejected"

def test_prompt_lists_every_candidate_once_and_shows_blank_items():
    system, user, key_map = build_prompt(FINDING, CANDS)
    assert list(key_map) == [f"c{i}" for i in range(1, len(CANDS) + 1)]
    assert "blank item" in user and FINDING.text in user

def test_resolve_blank_item_reports_its_field():
    blank = next(r for r in CANDS if r.is_blank)
    out = resolve(Classification("ok", blank.value_id, "granule loss", "n", "q", ""), {r.value_id: r for r in CANDS})
    assert out["isBlankItem"] and out["fieldName"] == blank.field_name and out["conditionName"] == "granule loss"
```

- [ ] **Step 2: Run to verify they fail**

Run: `.venv\Scripts\python -m pytest tests/test_classify.py -v`
Expected: FAIL (`ModuleNotFoundError`).

- [ ] **Step 3: Implement `classify.py`.** Also accept the real `value_id` when the model echoes a UUID that *is* in `key_map.values()`. Anything else that isn't a key is rejected.

- [ ] **Step 4: Run to verify they pass**

Run: `.venv\Scripts\python -m pytest tests/test_classify.py -v`
Expected: 7 passed.

- [ ] **Step 5: Real LLM smoke check**

Run: `ollama pull qwen2.5:7b`, then a one-off `-c` script like the one in Task 3 Step 5 that shortlists "shingles curling on the south slope, about five years left" in `roofing` and calls `classify(..., lambda s,u,sc: ollama_api.chat_json(config.LLM_MODEL, s, u, sc))`.
Expected: `status` is `ok` or `none` (not `rejected`), and `note` is an English sentence. Print `resolve(...)`.

- [ ] **Step 6: Checkpoint.** List the files. Don't commit.

---

### Task 5: Transcription on the GPU

**Files:**
- Create: `voice-notes/transcribe.py`

**Interfaces:**
- Consumes: `extract.Word`, `extract.Segment`, `config.WHISPER_*`, `config.INITIAL_PROMPT`.
- Produces: `transcribe_files(paths: list[Path], language: str | None) -> dict[str, list[Segment]]`, keyed by `path.name`. It loads the model once, transcribes every file with `word_timestamps=True`, `initial_prompt=config.INITIAL_PROMPT` and `language` (`None` = auto), materialises the segment generator, then `del model; gc.collect()` in a `finally`. It logs the detected language and its probability for each file.
- Windows CUDA libraries: before importing `faster_whisper`, call `_add_nvidia_dll_dirs()`, which runs `os.add_dll_directory` on every `site-packages/nvidia/*/bin` that exists. It does nothing if there are none.

No unit tests here: the module is a thin wrapper over faster-whisper and needs a GPU. It's verified by the smoke run below, and its output shape is covered by Task 2's `Segment`/`Word` types and Task 6's tests.

- [ ] **Step 1: Make a smoke clip** with Windows' built-in TTS (no cloud):

```powershell
New-Item -ItemType Directory -Force samples | Out-Null
Add-Type -AssemblyName System.Speech; $s = New-Object System.Speech.Synthesis.SpeechSynthesizer
$s.SetOutputToWaveFile("$PWD\samples\tts-smoke.wav"); $s.Speak("Nice neighbourhood. Start note, roofing. Shingles curling on the south slope, about five years left. End note. So the gutters are next."); $s.Dispose()
```

- [ ] **Step 2: Implement `transcribe.py`.**

- [ ] **Step 3: Smoke run**

Run: `.venv\Scripts\python -c "import transcribe,pathlib; r=transcribe.transcribe_files([pathlib.Path('samples/tts-smoke.wav')],'en'); [print(round(s.start,1),s.text) for s in r['tts-smoke.wav']]"`
Expected: the sentence is printed with timestamps (the first run downloads the model, about 1.6 GB).
If it fails with `cublas64_12.dll` / `cudnn*.dll` not found: `.venv\Scripts\python -m pip install nvidia-cublas-cu12 "nvidia-cudnn-cu12==9.*"`, add both to `requirements.txt` with a comment, and rerun. If it then fails with a CUDA/cuDNN version mismatch, stop and report the exact error rather than trying other versions.

- [ ] **Step 4: Check that GPU memory is released.** Write a one-off script that prints `nvidia-smi --query-gpu=memory.used --format=csv,noheader` (via `subprocess`) before calling `transcribe_files`, and again right after it returns while the process is still alive.
Expected: the second reading is back within about 300 MiB of the first.

- [ ] **Step 5: Checkpoint.** List the files. Don't commit.

---

### Task 6: The `run.py` pipeline

**Files:**
- Create: `voice-notes/run.py`, `voice-notes/tests/test_run.py`

**Interfaces:**
- Consumes: all of the above.
- Produces:
  - CLI: `python run.py <audio files or a folder> [--language en|zh|auto] [--db PATH] [--llm MODEL] [--out DIR]`. Defaults: `auto`, the seed, `config.LLM_MODEL`, `config.OUT_DIR`. A folder means every `*.wav *.m4a *.mp3 *.ogg *.flac` in it.
  - `process(transcripts: dict[str, list[Segment]], rows: list[ValueRow], embed_fn, chat_fn) -> dict[str, dict]`: the pure core, used by both `main` and the tests. Returns one output document per file name.
  - Output document (`out/<stem>.json`, UTF-8, `ensure_ascii=False`, indent 2):
    ```json
    { "file": "a.m4a", "segments": [{"start":0.0,"end":3.1,"text":"..."}],
      "findings": [{ "text": "...", "place": "roofing", "start": 4.2, "end": 9.8,
                     "candidates": ["<value_id>", "..."],
                     "result": { ...classify.resolve(...) } }] }
    ```
    `segments` leave out word lists, to keep the file readable. `candidates` keeps the shortlist order: top-15 first, then the blank items.
  - `print_table(docs: dict[str, dict]) -> None`: one row per finding: file, start time (`m:ss`), place, finding text (truncated to 40 chars), `field_place / field_name`, value (truncated to 40 chars, or `blank item: <conditionName>`), status. Plain fixed-width columns; no table library.
- Order inside `main`: transcribe every file → (Whisper freed) → `load_values` → `build_index` → embed all finding texts in one `embed` call → shortlist + classify each finding → write files → print the table.

- [ ] **Step 1: Write the failing tests** in `tests/test_run.py`, reusing the fakes from Tasks 3–4 (move `fake_embed` and the sample rows into `tests/conftest.py`).

```python
def test_process_writes_resolved_findings():
    docs = process({"a.wav": segs("chat. start note roofing shingles curling end note")}, ROWS, fake_embed, fake_chat_picking("c1"))
    f = docs["a.wav"]["findings"][0]
    assert f["place"] == "roofing" and f["result"]["status"] == "ok"
    assert f["result"]["valueId"] == f["candidates"][0]
    assert f["result"]["fieldPlace"] == "roofing"

def test_file_without_speech_makes_no_llm_call():
    chat = fake_chat_picking("c1")
    docs = process({"silent.wav": []}, ROWS, fake_embed, chat)
    assert docs["silent.wav"]["findings"] == [] and chat.calls == 0

def test_output_is_utf8_json(tmp_path):
    docs = process({"z.wav": segs("开始记录 屋顶 漏水 结束记录")}, ROWS, fake_embed, fake_chat_picking("c1"))
    write_outputs(docs, tmp_path)
    assert "漏水" in (tmp_path / "z.json").read_text(encoding="utf-8")
```

(`write_outputs(docs: dict[str, dict], out_dir: Path) -> None` is part of `run.py`.)

- [ ] **Step 2: Run to verify they fail**

Run: `.venv\Scripts\python -m pytest tests/test_run.py -v`
Expected: FAIL (`ModuleNotFoundError: run`).

- [ ] **Step 3: Implement `run.py`.** Map `--language auto` to `None`. Catch `OllamaError` in `main`, print its message and exit with code 1 (no traceback).

- [ ] **Step 4: Run the full test suite**

Run: `.venv\Scripts\python -m pytest -v`
Expected: all tests pass (27 if the counts above hold).

- [ ] **Step 5: End-to-end smoke run**

Run: `.venv\Scripts\python run.py samples\tts-smoke.wav --language en`
Expected: `out/tts-smoke.json` exists with one finding (`place: roofing`), and the console table shows one row with a roofing value. Also run it with Ollama stopped: expected one clear line about `ollama serve`, then exit code 1.

- [ ] **Step 6: Checkpoint.** List the files. Don't commit.

---

### Task 7: Evaluation and README

**Files:**
- Create: `voice-notes/eval.py`, `voice-notes/tests/test_eval.py`, `voice-notes/README.md`

**Interfaces:**
- Consumes: the `out/*.json` documents from Task 6 (eval doesn't rerun the pipeline).
- `samples/expected.json` format (documented in the README):
  ```json
  { "roof1.m4a": [ { "valueId": "<value id, or a field's blank-item id, or \"blank\">",
                     "quote": "optional: what was said, for the spot-check" } ] }
  ```
  Findings are listed in the order they're spoken. Keys are audio file names, as in the `file` field of the output.
- Produces:
  - `score(docs: dict[str, dict], expected: dict[str, list[dict]], rows_by_id: dict[str, ValueRow]) -> dict` returns `{"files": int, "expected": int, "found": int, "top1": int, "field_top1": int, "recall_hits": int, "recall_total": int, "misses": list[dict]}`. Matching is by position within each file. An expected finding with no extracted finding at its position counts as wrong and as a recall miss. Extra extracted findings are counted in `found` only. Top-1 is correct when the chosen `valueId` equals the expected one, or when the expected value is `"blank"` and the status is `"none"`. `field_top1` is correct when the chosen value's `field_id` equals the expected value's `field_id` (`"blank"` entries are skipped). Recall checks whether the expected ID is in `candidates`, and leaves `"blank"` entries out of the denominator. Each miss records file, index, expected, got, and `"retrieval"` when the expected ID wasn't in the candidates, otherwise `"llm"`.
  - CLI: `python eval.py [--out DIR] [--expected PATH] [--db PATH]`. It prints (1) a spot-check: for each expected finding, its `quote` next to the extracted text, (2) found vs expected per file and in total, (3) `top-1 accuracy x/y (p%)`, `field top-1 x/y`, `top-15 recall x/y`, and (4) the misses table labelled `retrieval` / `llm`.

- [ ] **Step 1: Write the failing tests** in `tests/test_eval.py`, using small hand-built `docs` dicts.

```python
def test_counts_hits_and_classifies_misses():
    r = score(DOCS, EXPECTED, ROWS_BY_ID)
    assert (r["expected"], r["found"], r["top1"]) == (3, 3, 1)
    assert {m["cause"] for m in r["misses"]} == {"retrieval", "llm"}

def test_missing_finding_counts_as_wrong():
    r = score({"a.wav": {"findings": []}}, {"a.wav": [{"valueId": V1}]}, ROWS_BY_ID)
    assert r["top1"] == 0 and r["recall_hits"] == 0 and r["recall_total"] == 1

def test_blank_expected_matches_status_none():
    docs = {"a.wav": {"findings": [{"candidates": [V1], "result": {"status": "none", "valueId": None}}]}}
    r = score(docs, {"a.wav": [{"valueId": "blank"}]}, ROWS_BY_ID)
    assert r["top1"] == 1 and r["recall_total"] == 0

def test_right_field_wrong_value_counts_for_field_top1():
    ...  # expected V1, got V2 from the same field → top1 0, field_top1 1
```

- [ ] **Step 2: Run to verify they fail**

Run: `.venv\Scripts\python -m pytest tests/test_eval.py -v`
Expected: FAIL (`ModuleNotFoundError: eval`). The module name `eval` shadows the builtin only as a module, which is fine; tests import it with `import eval as ev`.

- [ ] **Step 3: Implement `eval.py`.**

- [ ] **Step 4: Run the full suite**

Run: `.venv\Scripts\python -m pytest -v`
Expected: all pass.

- [ ] **Step 5: Write `README.md`.** Keep it short: what this is (link SPEC/DESIGN), setup (venv, `pip install -r requirements.txt`, the CUDA DLL note from Task 5 if it was needed, `ollama pull bge-m3`, `ollama pull qwen2.5:7b`), how to speak (the triggers, the optional place word, the place list), running (`run.py`), recording samples and filling in `expected.json` (where to find value IDs: the `candidates` and `result.valueId` in `out/*.json`, or `seed/field_definitions.sql`), then `eval.py`. Also mention that the first embedding run takes minutes and is cached in `cache/`.

- [ ] **Step 6: Eval smoke run.** Write a `samples/expected.json` for `tts-smoke.wav` using the value ID you'd pick by hand from the smoke output, then run `.venv\Scripts\python eval.py`.
Expected: the spot-check shows the quote, the counts read `1/1 found`, and an accuracy line is printed.

- [ ] **Step 7: Checkpoint.** List the files. Don't commit. Hand off: the user records 5–10 real samples and fills in `expected.json`.
