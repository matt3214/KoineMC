"""Construction grammar for the translator, from *Koine at a Glance*.

The glossary tells the model which *words* to use; this module tells it which
*constructions* to use. For each lang entry, `select()` returns the entries of
the book whose English shape matches (see res/constructions/minecraft_map.json),
and `prompt_block()` formats them, with the book's own examples, for the prompt.

    from constructions import Constructions
    cx = Constructions()
    print(cx.prompt_block("death.attack.mob", "%1$s was slain by %2$s"))

The model should return the ids it used (e.g. "constructions": ["S27"]) so the
review sheet and Anki deck can teach the construction alongside the line.
"""
import json
import re
from dataclasses import dataclass, field

BOOK = "res/constructions/constructions.json"
MAP = "res/constructions/minecraft_map.json"


@dataclass
class Match:
    rule: str
    hint: str
    ids: list = field(default_factory=list)
    en: str = ""
    draft: str = ""


class Constructions:
    def __init__(self, book_path=BOOK, map_path=MAP):
        with open(book_path, encoding="utf-8") as f:
            self.book = {e["id"]: e for e in json.load(f)}
        with open(map_path, encoding="utf-8") as f:
            self.rules = json.load(f)["rules"]
        for r in self.rules:
            r["_rx"] = re.compile(r["english"], re.I) if r.get("english") else None

    def select(self, key: str, english: str) -> list:
        out = []
        for r in self.rules:
            if r.get("key") and not key.startswith(r["key"]):
                continue
            if r["_rx"] and not r["_rx"].search(english):
                continue
            out.append(Match(r["name"], r["hint"], list(r["use"]), r.get("en", ""), r.get("draft", "")))
        return out

    def describe(self, cid: str, sentences: int = 2) -> str:
        e = self.book[cid]
        lines = [f"[{cid}] {e['name']} (per 100k words: NT {e['per_100k']['NT']}, papyri {e['per_100k']['PAP']})"]
        if e.get("meaning"):
            lines.append(f"  in English: {e['meaning']}")
        for s in e["short_examples"][:2]:
            lines.append(f"  {s['greek']} = {s['english']}")
        for s in e["sentences"][:sentences]:
            lines.append(f"  {s['greek']}  ({s['ref']}: {s['english']})")
        return "\n".join(lines)

    def prompt_block(self, key: str, english: str) -> str:
        """Text to add to the translation prompt, or '' when nothing matches."""
        matches = self.select(key, english)
        if not matches:
            return ""
        parts = ["Koine constructions to prefer for this line (cite their ids in \"constructions\"):"]
        seen = set()
        for m in matches:
            parts.append(f"- {m.hint}")
            for cid in m.ids:
                if cid not in seen:
                    seen.add(cid)
                    parts.append(self.describe(cid))
        return "\n".join(parts)


def coverage(lang: dict, cx: "Constructions" = None) -> dict:
    """How many lang entries each rule matches: {rule_name: count}."""
    cx = cx or Constructions()
    counts = {r["name"]: 0 for r in cx.rules}
    for k, v in lang.items():
        for m in cx.select(k, v):
            counts[m.rule] += 1
    return counts


if __name__ == "__main__":
    import sys
    if len(sys.argv) == 2:
        with open(sys.argv[1], encoding="utf-8") as f:
            lang = json.load(f)
        c = coverage(lang)
        hit = sum(1 for k, v in lang.items() if Constructions().select(k, v))
        for name, n in sorted(c.items(), key=lambda x: -x[1]):
            print(f"{n:6}  {name}")
        print(f"{hit} of {len(lang)} entries get at least one construction")
    else:
        print(Constructions().prompt_block(sys.argv[1], sys.argv[2]))
