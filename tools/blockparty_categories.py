"""One offline Jev run that sorts Block Party floor blocks into categories.

For every block in res/blockparty/floor_blocks.txt (dumped from the game with
KOINEGAMES_DUMP_BLOCKS, see fabric-games) it asks Jev one yes/no ("noul")
question per category: colours, materials and qualities. The result ships in
the Koine Games jar, so games never call the API.

    OPENROUTER_API_KEY=... python tools/blockparty_categories.py            # all blocks (resumable)
    python tools/blockparty_categories.py --rethreshold 0.6                 # re-cut from stored probabilities

Writes res/blockparty/jev_probabilities.json (block -> category -> p, every p kept)
and res/blockparty/categories.json ({"categories": [...], "blocks": {block: [ids]}}).
Each category has a Koine phrase (shown in game), an English gloss and the
definition Jev judged against.
"""
from __future__ import annotations

import argparse
import json
import os
import random
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BLOCKS = ROOT / "res/blockparty/floor_blocks.txt"
PROBS = ROOT / "res/blockparty/jev_probabilities.json"
OUT = ROOT / "res/blockparty/categories.json"
URL = "https://openrouter.ai/api/alpha/decisions"
MODEL = "~typesafe/jev-latest"

# Dropped after the first run (2026-12-08) because Jev's answers were too noisy or too
# broad to make a fair round: "clear" (see-through: said yes to logs and deepslate) and
# "varied" (patterned: 131 blocks). Their probabilities stay in jev_probabilities.json.
# id, group, Koine phrase (title in game), English, definition for Jev
CATEGORIES = [
    ("white", "colour", "Κύβος λευκός", "white", "Its main colour is white or off-white."),
    ("black", "colour", "Κύβος μέλας", "black", "Its main colour is black or very dark grey."),
    ("red", "colour", "Κύβος ἐρυθρός", "red", "Its main colour is red (including dark red and crimson)."),
    ("orange", "colour", "Κύβος κρόκινος", "orange", "Its main colour is orange."),
    ("yellow", "colour", "Κύβος ξανθός", "yellow", "Its main colour is yellow or gold-coloured."),
    ("green", "colour", "Κύβος χλωρός", "green", "Its main colour is green (any shade, including lime and teal-green)."),
    ("blue", "colour", "Κύβος κυάνεος", "blue", "Its main colour is blue (any shade, including light blue and cyan)."),
    ("purple", "colour", "Κύβος πορφυροῦς", "purple", "Its main colour is purple, violet or magenta."),
    ("pink", "colour", "Κύβος ῥόδινος", "pink", "Its main colour is pink."),
    ("brown", "colour", "Κύβος φαιός", "brown", "Its main colour is brown (including tan and dark wood brown)."),
    ("grey", "colour", "Κύβος πολιός", "grey", "Its main colour is grey (light or medium grey, like stone)."),
    ("wood", "material", "Κύβος ξύλινος", "made of wood", "It is made of wood: logs, planks, stems, hyphae, bamboo or wooden crafted blocks."),
    ("stone", "material", "Κύβος λίθινος", "made of stone", "It is stone or made of stone or rock: stone, cobblestone, deepslate, granite, sandstone, bricks of stone, blackstone, basalt, tuff and similar."),
    ("metal", "material", "Κύβος ἐκ μετάλλου", "made of metal", "It is made of metal: iron, gold, copper, netherite or other metal (not ore still in rock)."),
    ("copper", "material", "Κύβος χαλκοῦς", "made of copper", "It is made of copper or contains copper (any oxidation stage, waxed or not), including copper ore."),
    ("gold", "material", "Κύβος χρυσοῦς", "made of gold", "It is made of gold or contains gold, including gold ore."),
    ("iron", "material", "Κύβος σιδηροῦς", "made of iron", "It is made of iron or contains iron, including iron ore."),
    ("ore", "material", "Μέταλλον ἐν λίθῳ", "ore in rock", "It is an ore block: rock with a mineral or metal in it waiting to be mined."),
    ("gem", "material", "Κύβος λίθου τιμίου", "precious stone", "It is made of or contains a precious stone or gem: diamond, emerald, lapis lazuli, amethyst, quartz."),
    ("glass", "material", "Κύβος ὑάλινος", "made of glass", "It is glass of any kind (clear, stained or tinted)."),
    ("plant", "material", "Κύβος ἐκ φυτῶν", "made of plants", "It is made of plant matter: leaves, moss, hay, dried kelp, melon, pumpkin, wart, mushroom blocks, bamboo."),
    ("earth", "material", "Κύβος χοϊκός", "earth or soil", "It is soil or earth: dirt, grass block, mud, clay, podzol, mycelium, farmland-like ground."),
    ("clay", "material", "Κύβος ὀστράκινος", "fired clay", "It is fired clay or ceramic: terracotta (plain, coloured or glazed), bricks, or mud bricks."),
    ("wool", "material", "Κύβος ἐρεοῦς", "made of wool", "It is wool or cloth."),
    ("sand", "material", "Κύβος ἐξ ἄμμου", "made of sand", "It is made from sand: sandstone, red sandstone and their variants."),
    ("light", "quality", "Κύβος φωτίζων", "gives off light", "It gives off light in the game (glowstone, sea lantern, shroomlight, froglight, lit lamps, jack o'lantern, magma, crying obsidian and similar)."),
    ("smooth", "quality", "Κύβος λεῖος", "smooth", "Its surface looks smooth and even, with little texture (polished, smooth or concrete blocks, glass, ice, metal blocks)."),
    ("rough", "quality", "Κύβος τραχύς", "rough", "Its surface looks rough, cracked, bumpy or rugged (cobblestone, cracked bricks, netherrack, basalt, raw ore blocks)."),
    ("crafted", "quality", "Κύβος χειροποίητος", "made by hand", "Players make it by crafting, smelting or cutting; it does not generate naturally as found in the world (planks, bricks, polished or chiseled blocks, concrete, glass, metal blocks)."),
    ("natural", "quality", "Κύβος αὐτοφυής", "found in nature", "It generates naturally in the world as it is, without crafting (stone, dirt, logs, ores, sand-free natural rock, netherrack, end stone)."),
    ("nether", "quality", "Κύβος τῶν κατωτέρων", "from the Nether", "It comes from the Nether dimension (netherrack, nether bricks, crimson and warped wood, soul soil, blackstone, basalt, glowstone, quartz, shroomlight, wart blocks)."),
    ("end", "quality", "Κύβος ἐσχατιαῖος", "from the End", "It comes from the End dimension (end stone, end stone bricks, purpur)."),
    ("sea", "quality", "Κύβος θαλάσσιος", "from the sea", "It comes from the ocean (prismarine, sea lantern, coral blocks, dried kelp, sponge)."),
    ("burns", "quality", "Κύβος ὃς καίεται", "burns", "It can catch fire and burn away (wood, planks, wool, leaves, hay, bookshelves and similar)."),
    ("cold", "quality", "Κύβος ψυχρός", "cold", "It is icy or snowy (ice, packed ice, blue ice, snow block)."),
]


def english_names() -> dict[str, str]:
    src = json.loads((ROOT / "translations/grc.source.json").read_text(encoding="utf-8"))
    return {k[len("block.minecraft."):]: v for k, v in src.items() if k.startswith("block.minecraft.") and k.count(".") == 2}


def koine_names() -> dict[str, str]:
    grc = json.loads((ROOT / "translations/grc.json").read_text(encoding="utf-8"))
    return {k[len("block.minecraft."):]: v for k, v in grc.items() if k.startswith("block.minecraft.") and k.count(".") == 2}


def ask(key: str, block: str, english: str) -> dict[str, float]:
    questions = {}
    for cid, group, _, _, definition in CATEGORIES:
        questions[cid] = {
            "type": "noul",
            "instructions": (
                "The state names one full-cube block from the video game Minecraft (its id and English name). "
                "Judge the block as it normally looks and behaves in the game. " + definition
            ),
            "criteria": {
                "true": "Yes: a typical Minecraft player would agree this block fits the description.",
                "false": "No: it does not fit, or only a small detail of it does.",
            },
        }
    body = json.dumps({"model": MODEL, "state": {"block_id": f"minecraft:{block}", "english_name": english}, "questions": questions}).encode()
    for attempt in range(6):
        req = urllib.request.Request(URL, data=body, method="POST", headers={
            "Authorization": f"Bearer {key}", "Content-Type": "application/json", "X-Title": "KoineMC Block Party"})
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                answers = json.loads(r.read())["answers"]
            return {cid: round(float(a["noul"]), 3) for cid, a in answers.items()}
        except urllib.error.HTTPError as e:
            if e.code not in (402, 429) and e.code < 500:
                raise
        except (urllib.error.URLError, TimeoutError):
            pass
        time.sleep(min(30, 2 ** attempt) + random.random())
    raise RuntimeError(f"gave up on {block}")


def write_categories(probs: dict[str, dict[str, float]], threshold: float) -> None:
    ids = {c[0] for c in CATEGORIES}
    blocks = {b: sorted(c for c, p in ps.items() if p >= threshold and c in ids) for b, ps in sorted(probs.items())}
    counts = {cid: sum(cid in v for v in blocks.values()) for cid, *_ in CATEGORIES}
    out = {
        "threshold": threshold,
        "model": MODEL,
        "categories": [
            {"id": cid, "group": g, "koine": k, "english": en, "definition": d, "blocks": counts[cid]}
            for cid, g, k, en, d in CATEGORIES
        ],
        "blocks": blocks,
    }
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
    print("blocks per category:", ", ".join(f"{c}={n}" for c, n in counts.items()))


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--threshold", type=float, default=0.5)
    ap.add_argument("--rethreshold", type=float)
    ap.add_argument("--workers", type=int, default=8)
    a = ap.parse_args()
    probs = json.loads(PROBS.read_text()) if PROBS.exists() else {}
    if a.rethreshold is not None:
        write_categories(probs, a.rethreshold)
        return
    key = os.environ["OPENROUTER_API_KEY"]
    names = english_names()
    todo = [b for b in BLOCKS.read_text().split() if b not in probs]
    print(f"{len(todo)} blocks to judge, {len(CATEGORIES)} categories each")
    with ThreadPoolExecutor(a.workers) as pool:
        futs = {pool.submit(ask, key, b, names.get(b, b.replace("_", " "))): b for b in todo}
        for i, f in enumerate(as_completed(futs), 1):
            probs[futs[f]] = f.result()
            if i % 25 == 0 or i == len(todo):
                PROBS.write_text(json.dumps(probs, indent=1, sort_keys=True))
                print(f"  {i}/{len(todo)}")
    write_categories(probs, a.threshold)


if __name__ == "__main__":
    main()
