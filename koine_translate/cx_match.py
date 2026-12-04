"""Decide with an LLM which *Koine at a Glance* constructions fit each lang line.

Instead of hand-written regex rules, a few large calls show a model the whole
construction catalogue (all ids, names, meanings and a short example each)
plus a few hundred lang lines at a time, and ask which constructions a good
Koine rendering of each line would naturally use. Most lines get none.

Results are checkpointed after every call to ``res/constructions/llm_matches.json``
(key -> {"en", "ids", "why", "model"}), so a run can be stopped and resumed, and
lines whose English changes are re-examined. The translator reads this file to
decide which constructions to put in each chunk's prompt.

Runs through OpenRouter's OpenAI-compatible API:

    OPENROUTER_API_KEY=... python -m koine_translate.cx_match --model <openrouter model id>
"""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path

BOOK = Path("res/constructions/constructions.json")
MATCHES = Path("res/constructions/llm_matches.json")
OPENROUTER_URL = "https://openrouter.ai/api/v1"

INSTRUCTIONS = """\
You are helping translate the text of the video game Minecraft into Koine Greek
for a learner. Below is a catalogue of Koine constructions and style patterns
from the book "Koine at a Glance" (ids C1-C49 are constructions, S1-S79 style
patterns), followed by lines from the game's language file.

For each line, decide which catalogue entries a skilled Koine writer would
naturally use to render THAT line idiomatically. Be selective:
- Most lines (item names, single words, labels) need none: return [] for them.
- Only pick an entry if it genuinely fits the meaning and syntax of the line,
  not just because a word overlaps.
- Prefer at most 1-2 entries per line.
- Give a very short reason (a few words) when you pick something, else "".
Return an entry for every key you are given, with the key unchanged.
"""

SCHEMA = {
    "type": "object",
    "properties": {
        "lines": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "key": {"type": "string"},
                    "ids": {"type": "array", "items": {"type": "string"}},
                    "why": {"type": "string"},
                },
                "required": ["key", "ids", "why"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["lines"],
    "additionalProperties": False,
}


def catalogue(book: list[dict]) -> str:
    lines = []
    for e in book:
        ex = e["short_examples"][0] if e.get("short_examples") else None
        row = f"{e['id']}: {e['name']}"
        if e.get("meaning"):
            row += f" | {e['meaning']}"
        if ex:
            row += f" | e.g. {ex['greek']} = {ex['english']}"
        lines.append(row)
    return "\n".join(lines)


def load_matches(path: Path = MATCHES) -> dict[str, dict]:
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return {}


def save_matches(matches: dict, path: Path = MATCHES) -> None:
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(matches, ensure_ascii=False, indent=1, sort_keys=True), encoding="utf-8")
    os.replace(tmp, path)


def pending(source: dict[str, str], matches: dict[str, dict]) -> dict[str, str]:
    return {k: v for k, v in source.items() if matches.get(k, {}).get("en") != v}


def run(source: dict[str, str], book: list[dict], client, model: str, batch: int, path: Path, limit: int = 0) -> None:
    valid = {e["id"] for e in book}
    matches = load_matches(path)
    todo = list(pending(source, matches).items())
    calls = [dict(todo[i : i + batch]) for i in range(0, len(todo), batch)][: limit or None]
    print(f"{len(todo)} lines to examine in {len(calls)} calls")
    system = INSTRUCTIONS + "\nCatalogue:\n" + catalogue(book)
    for n, lines in enumerate(calls, 1):
        try:
            resp = client.chat.completions.create(
                model=model,
                messages=[
                    {"role": "system", "content": system},
                    {"role": "user", "content": "Lines (JSON of key -> English):\n" + json.dumps(lines, ensure_ascii=False, indent=0)},
                ],
                response_format={"type": "json_schema", "json_schema": {"name": "cx_matches", "strict": True, "schema": SCHEMA}},
            )
            rows = json.loads(resp.choices[0].message.content)["lines"]
        except Exception as e:  # keep going; unexamined lines stay pending
            print(f"[{n}/{len(calls)}] failed: {e}")
            continue
        got = 0
        for row in rows:
            key = row.get("key")
            if key in lines:
                ids = [i for i in row.get("ids", []) if i in valid]
                matches[key] = {"en": lines[key], "ids": ids, "why": row.get("why", "") if ids else "", "model": model}
                got += 1
        save_matches(matches, path)
        hits = sum(1 for k in lines if matches.get(k, {}).get("ids"))
        print(f"[{n}/{len(calls)}] {got}/{len(lines)} answered, {hits} with constructions")


def main(argv=None, client=None) -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--source", type=Path, default=Path("res/lang/en_us.json"))
    p.add_argument("--book", type=Path, default=BOOK)
    p.add_argument("--out", type=Path, default=MATCHES)
    p.add_argument("--model", required=True, help="OpenRouter model id, e.g. from https://openrouter.ai/models")
    p.add_argument("--batch", type=int, default=300, help="lang lines per call")
    p.add_argument("--limit", type=int, default=0, help="stop after N calls")
    args = p.parse_args(argv)
    if client is None:
        from dotenv import load_dotenv
        from openai import OpenAI

        load_dotenv()
        client = OpenAI(base_url=OPENROUTER_URL, api_key=os.environ["OPENROUTER_API_KEY"])
    source = json.loads(args.source.read_text(encoding="utf-8"))
    book = json.loads(args.book.read_text(encoding="utf-8"))
    run(source, book, client, args.model, args.batch, args.out, args.limit)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
