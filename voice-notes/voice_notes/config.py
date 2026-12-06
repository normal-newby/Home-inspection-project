from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent  # the voice-notes folder
SEED_SQL = ROOT.parent / "seed" / "field_definitions.sql"
CACHE_DIR = ROOT / "cache"
OUT_DIR = ROOT / "out"
SAMPLES_DIR = ROOT / "samples"

PLACES = frozenset({
    "roofing", "exterior", "structure", "electrical", "heating",
    "cooling", "insulation", "plumbing", "interior",
})

# Chinese variants: traditional script, and 纪录, which Whisper often writes for the same spoken word.
START_TRIGGERS = ["start note", "开始记录", "開始記錄", "开始纪录"]
END_TRIGGERS = ["end note", "结束记录", "結束記錄", "结束纪录"]

TOP_K = 15
BLANK_ITEM = "blank item"

OLLAMA_URL = "http://localhost:11434"
EMBED_MODEL = "bge-m3"
LLM_MODEL = "qwen2.5:7b"

WHISPER_MODEL = "large-v3-turbo"
WHISPER_COMPUTE = "int8_float16"
# Starter list to bias Whisper toward trade terms; not tuned. No trigger words: Whisper can
# repeat its prompt over silence, which would create fake findings.
INITIAL_PROMPT = (
    "Home inspection, roofing, plumbing. Asphalt shingles, flashing, gutters, downspouts, soffit, fascia, "
    "GFCI, furnace, water heater, sump pump, efflorescence. 屋顶，漏水，插座，热水器。"
)
