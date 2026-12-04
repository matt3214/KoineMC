"""Enrich res/constructions/constructions.json with the book's own source data
from the Cognitive_Lens repository (books/compose/koine_glance): stable K- ids,
the everyday-English meaning line, the clean prototypes and the editor's chosen
model sentence. Frequencies stay as extracted from the PDF (cards.json, which
holds them, is generated from the corpus database and is not committed).

    python tools/enrich_from_cognitive_lens.py ../cognitive_lens
"""
import json
import re
import sys

root = sys.argv[1].rstrip("/") + "/books/compose/koine_glance"
load = lambda f: json.load(open(f"{root}/{f}", encoding="utf-8"))
names, english, protos = load("names.json"), load("english.json"), load("prototypes.json")
sentences, ex_en = load("sentences.json"), load("examples_en.json")
by_name = {v.replace(" ", ""): k for k, v in names.items() if not k.startswith("_")}

path = "res/constructions/constructions.json"
book = json.load(open(path, encoding="utf-8"))
missing = []
for e in book:
    k = by_name.get(e["name"].replace(" ", ""))
    if not k:
        missing.append(e["name"])
        continue
    e["k_id"] = k
    if k in english:
        e["meaning"] = english[k]
    if k in protos:
        en = ex_en.get(k, {})
        e["short_examples"] = [{"greek": p["plain"], "source": p["group"], "english": en.get(p["plain"], "")}
                               for p in protos[k]["prototypes"]]
    s = sentences.get(k)
    if s and s.get("greek"):
        model = {"greek": re.sub(r"\[\[\d\|([^\]]*)\]\]", r"\1", s["greek"]),
                 "english": s["english"].replace("**", ""), "ref": s.get("ref"), "model": True}
        rest = [x for x in e["sentences"] if x["greek"][:15] != model["greek"][:15]]
        e["sentences"] = [model] + rest
json.dump(book, open(path, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print(f"enriched {len(book) - len(missing)} of {len(book)}; unmatched: {missing}")
