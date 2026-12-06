import argparse
import json
import sys
from pathlib import Path

from voice_notes import config
from voice_notes.db import ValueRow, load_values

BLANK = "blank"  # expected.json: nothing in the list fits


def _pct(a: int, b: int) -> str:
    return f"{a}/{b} ({100 * a / b:.0f}%)" if b else f"{a}/{b}"


def score(docs: dict[str, dict], expected: dict[str, list[dict]], rows_by_id: dict[str, ValueRow]) -> dict:
    r = {"files": len(expected), "expected": 0, "found": 0, "top1": 0, "field_top1": 0,
         "recall_hits": 0, "recall_total": 0, "misses": [], "misaligned": []}
    for name, exp_list in expected.items():
        found = docs.get(name, {}).get("findings", [])
        # Matching is by position, so a count mismatch shifts every later pair: don't blame retrieval or the LLM.
        misaligned = len(found) != len(exp_list)
        if misaligned:
            r["misaligned"].append(name)
        r["expected"] += len(exp_list)
        r["found"] += len(found)
        for i, exp in enumerate(exp_list):
            want = exp["valueId"]
            f = found[i] if i < len(found) else None
            got = f["result"]["valueId"] if f else None
            status = f["result"]["status"] if f else None

            if want == BLANK:
                hit = status == "none"
            else:
                hit = got == want
                r["recall_total"] += 1
                in_list = bool(f) and want in f["candidates"]
                r["recall_hits"] += in_list
                want_row, got_row = rows_by_id.get(want), rows_by_id.get(got) if got else None
                if want_row and got_row and want_row.field_id == got_row.field_id:
                    r["field_top1"] += 1
            r["top1"] += hit

            if not hit:
                if f is None:
                    cause = "not extracted"
                elif misaligned:
                    cause = "misaligned"
                elif want != BLANK and want not in f["candidates"]:
                    cause = "retrieval"
                else:
                    cause = "llm"
                r["misses"].append({"file": name, "index": i, "expected": want, "got": got or status, "cause": cause})
    return r


def _describe(value_id: str | None, rows_by_id: dict[str, ValueRow]) -> str:
    row = rows_by_id.get(value_id) if value_id else None
    if not row:
        return str(value_id)
    return f"{row.field_place} / {row.field_name} / {row.value[:50]}"


def main(argv: list[str] | None = None) -> int:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser(description="Score out/*.json against samples/expected.json")
    ap.add_argument("--out", type=Path, default=config.OUT_DIR)
    ap.add_argument("--expected", type=Path, default=config.SAMPLES_DIR / "expected.json")
    ap.add_argument("--db", type=Path, help="read-only snapshot used for the run (default: seed SQL)")
    args = ap.parse_args(argv)

    expected = json.loads(args.expected.read_text(encoding="utf-8"))
    docs = {}
    for p in sorted(args.out.glob("*.json")):
        doc = json.loads(p.read_text(encoding="utf-8"))
        docs[doc["file"]] = doc
    rows_by_id = {r.value_id: r for r in load_values(args.db)}

    print("== Transcription spot-check (expected quote | extracted text)")
    for name, exp_list in expected.items():
        found = docs.get(name, {}).get("findings", [])
        for i, exp in enumerate(exp_list):
            text = found[i]["text"] if i < len(found) else "(not extracted)"
            print(f"{name} #{i + 1}\n  expected: {exp.get('quote', '')}\n  got     : {text}")

    r = score(docs, expected, rows_by_id)
    print("\n== Finding extraction (found / expected)")
    for name, exp_list in expected.items():
        print(f"  {name}: {len(docs.get(name, {}).get('findings', []))} / {len(exp_list)}")
    print(f"  total: {r['found']} / {r['expected']}")
    if r["misaligned"]:
        print(f"  WARNING: found != expected in {', '.join(r['misaligned'])}; findings are matched by position,"
              " so their misses are labelled 'misaligned' instead of retrieval/llm")

    print("\n== Accuracy")
    print(f"  top-1 accuracy : {_pct(r['top1'], r['expected'])}")
    print(f"  field top-1    : {_pct(r['field_top1'], r['recall_total'])}")
    print(f"  top-15 recall  : {_pct(r['recall_hits'], r['recall_total'])}")

    if r["misses"]:
        print("\n== Misses")
        for m in r["misses"]:
            print(f"  [{m['cause']}] {m['file']} #{m['index'] + 1}")
            print(f"     expected: {_describe(m['expected'], rows_by_id)}")
            print(f"     got     : {_describe(m['got'], rows_by_id)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
