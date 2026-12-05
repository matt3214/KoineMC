"""Build a Koine Greek resource pack for Minecraft: Bedrock Edition.

Bedrock uses different string keys from Java (``tile.stone.name`` instead of
``block.minecraft.stone``) and a ``key=value`` .lang format. Most strings that
appear in both editions have the same English text, so the finished Java
translation is reused wherever the English matches exactly, and only the rest
goes to the translator.

    # 1. Bedrock's English strings (from Mojang's bedrock-samples repository)
    python -m bedrock_pack fetch

    # 2. Reuse the Java translation; write the rest to work_bedrock/todo.json
    python -m bedrock_pack map --java-en en_us.json --java-grc output/el_koine.json --scope core,commands

    # 3. Translate what is left with the usual pipeline, in its own work dir
    python -m koine_translate --source work_bedrock/todo.json --workdir work_bedrock/state \\
        --glossary work_bedrock/glossary.csv batch-submit
    python -m koine_translate --source work_bedrock/todo.json --workdir work_bedrock/state \\
        build --output work_bedrock/translated.json

    # 4. Write dist/KoineMC-Bedrock.mcpack
    python -m bedrock_pack build

How the language reaches players. A pack that a server (or world) applies can
only replace strings of languages the game already has; new languages are read
only from packs switched on under Settings > Global Resources. So the default
build overrides en_US and en_GB: anyone on the server whose game is set to
English sees Koine. ``--custom-language`` also adds a separate "Koine" entry
to the language list, which works only when the pack is applied globally.
"""
from __future__ import annotations

import argparse
import collections
import csv
import json
import re
import sys
import urllib.request
import uuid
import zipfile
from pathlib import Path

from koine_translate.placeholders import problems

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / "work_bedrock"
DIST = ROOT / "dist"
SAMPLES = "https://raw.githubusercontent.com/Mojang/bedrock-samples/{ref}/resource_pack/texts/en_US.lang"

PACK_NAME = "KoineMC (Ἑλληνικὴ Κοινή)"
PACK_DESC = "Minecraft in Koine Greek"
CUSTOM_CODE = "grc_GR"  # Bedrock wants xx_XX codes; only used with --custom-language
CUSTOM_NAME = "Ἑλληνικὴ Κοινή (Koine)"
# Stable ids so a new version of the pack replaces the old one on clients.
_NS = uuid.UUID("8f0c5e1e-2a5b-4c39-9d3e-6b9c0a4f7e21")
HEADER_UUID = str(uuid.uuid5(_NS, "koinemc-bedrock-header"))
MODULE_UUID = str(uuid.uuid5(_NS, "koinemc-bedrock-resources"))

# Bedrock key families and the Java families that name the same things; used
# only to choose between Java strings that share one English text.
FAMILY = {
    "tile": "block.", "item": "item.", "entity": "entity.", "enchantment": "enchantment.",
    "potion": "effect.", "effect": "effect.", "biome": "biome.", "subtitles": "subtitles.",
    "death": "death.", "commands": "commands.", "options": "options.", "key": "key.",
    "gui": "gui.", "container": "container.", "stat": "stat", "trim_pattern": "trim_pattern.",
    "trim_material": "trim_material.", "jukebox_song": "jukebox_song.",
}

# Menus that only show outside a world (store, Realms, sign-in, world list).
# A server's pack is not loaded there, so they matter only to a global pack.
MENU_PREFIXES = set("""
store dr trial xbox edu course storageManager authentication joincode storage_migration
createWorldUpsell invite parties persona matchmaking profileScreen packdiscoveryerror
manifestvalidation codeScreen gameTest playscreen selectTemplate selectWorld createWorldScreen
createWorld networkWorld dayOneExperience feed stream contentlog skins disconnectionScreen
progressScreen resourcePack
""".split())
SCOPES = ("core", "commands", "howtoplay", "menus")


# ------------------------------------------------------------------ .lang io

def read_lang(path: Path) -> dict[str, str]:
    """Parse a Bedrock .lang file: ``key=value``, ``##`` comments, ``\\t#`` trailing comments."""
    out: dict[str, str] = {}
    for line in Path(path).read_text(encoding="utf-8-sig").splitlines():
        if not line.strip() or line.lstrip().startswith("##") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        out[key.strip()] = value.split("\t#", 1)[0].rstrip("\t")
    return out


def write_lang(entries: dict[str, str], path: Path) -> None:
    lines = []
    for k, v in entries.items():
        v = v.replace("\r", "").replace("\n", "~LINEBREAK~").replace("\t", " ")
        lines.append(f"{k}={v}")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def scope_of(key: str) -> str:
    p = key.split(".", 1)[0]
    if p in MENU_PREFIXES or p.startswith("realms"):
        return "menus"
    if p in ("howtoplay", "commands"):
        return p
    return "core"


# ------------------------------------------------------------------ mapping

def _family_score(bkey: str, jkey: str) -> int:
    parts = bkey.split(".")
    score = 2 if jkey.startswith(FAMILY.get(parts[0], "\0")) else 0
    jparts = set(re.split(r"[._]", jkey))
    return score + sum(1 for p in re.split(r"[._]", bkey) if p in jparts and p not in {"name", "minecraft"})


def map_from_java(bedrock: dict[str, str], java_en: dict[str, str], java_grc: dict[str, str]):
    """Return (mapped key->Greek, unmatched key->English, ambiguous count)."""
    by_text: dict[str, list[str]] = collections.defaultdict(list)
    for k, v in java_en.items():
        if k in java_grc:
            by_text[v].append(k)
    mapped, todo, ambiguous = {}, {}, 0
    for bkey, en in bedrock.items():
        cands = by_text.get(en)
        if not cands or not en.strip():
            todo[bkey] = en
            continue
        greeks = collections.Counter(java_grc[j] for j in cands)
        if len(greeks) > 1:
            ambiguous += 1
            best = max(cands, key=lambda j: (_family_score(bkey, j), greeks[java_grc[j]]))
            greek = java_grc[best]
        else:
            greek = next(iter(greeks))
        if problems(en, greek, greek=False):
            todo[bkey] = en
        else:
            mapped[bkey] = greek
    return mapped, todo, ambiguous


def java_glossary(java_en: dict[str, str], java_grc: dict[str, str], base: Path | None) -> list[dict]:
    """Base glossary rows plus Java names (blocks, items, mobs, effects) so wording stays the same."""
    rows: list[dict] = []
    if base and base.exists():
        with base.open(encoding="utf-8", newline="") as f:
            rows = [{"term": r.get("term", ""), "translation": r.get("translation", "")} for r in csv.DictReader(f)]
    seen = {r["term"].strip().lower() for r in rows}
    for k, en in java_en.items():
        if not k.startswith(("block.minecraft.", "item.minecraft.", "entity.minecraft.", "effect.minecraft.", "biome.minecraft.")):
            continue
        if k.count(".") != 2 or "%" in en or k not in java_grc:
            continue
        t = en.strip().lower()
        if t and t not in seen and len(t.split()) <= 4:
            seen.add(t)
            rows.append({"term": t, "translation": java_grc[k]})
    return rows


# ------------------------------------------------------------------ commands

def cmd_fetch(args) -> int:
    WORK.mkdir(parents=True, exist_ok=True)
    dest = WORK / "en_US.lang"
    if args.lang:
        dest.write_bytes(Path(args.lang).read_bytes())
    else:
        url = SAMPLES.format(ref=args.ref)
        with urllib.request.urlopen(url) as r:
            dest.write_bytes(r.read())
    entries = read_lang(dest)
    (WORK / "bedrock_en.json").write_text(json.dumps(entries, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"{len(entries)} Bedrock strings -> {WORK / 'bedrock_en.json'}")
    return 0


def cmd_map(args) -> int:
    bedrock = json.loads((WORK / "bedrock_en.json").read_text(encoding="utf-8"))
    java_en = json.loads(Path(args.java_en).read_text(encoding="utf-8"))
    java_grc = json.loads(Path(args.java_grc).read_text(encoding="utf-8"))
    mapped, todo, amb = map_from_java(bedrock, java_en, java_grc)
    scopes = [s.strip() for s in args.scope.split(",") if s.strip()]
    for s in scopes:
        if s not in SCOPES:
            sys.exit(f"unknown scope {s!r}; choose from {', '.join(SCOPES)}")
    chosen = {k: v for k, v in todo.items() if scope_of(k) in scopes}
    (WORK / "mapped.json").write_text(json.dumps(mapped, ensure_ascii=False, indent=1), encoding="utf-8")
    (WORK / "todo.json").write_text(json.dumps(chosen, ensure_ascii=False, indent=1), encoding="utf-8")
    rows = java_glossary(java_en, java_grc, Path(args.glossary) if args.glossary else None)
    with (WORK / "glossary.csv").open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=["term", "translation"])
        w.writeheader()
        w.writerows(rows)
    by_scope = collections.Counter(scope_of(k) for k in todo)
    chars = collections.Counter()
    for k, v in todo.items():
        chars[scope_of(k)] += len(v)
    print(f"reused from Java: {len(mapped)} of {len(bedrock)} ({amb} had several Java renderings)")
    for s in SCOPES:
        mark = "*" if s in scopes else " "
        print(f" {mark} {s:9} {by_scope[s]:5} strings, {chars[s]:7} characters")
    print(f"wrote {len(chosen)} strings to translate -> {WORK / 'todo.json'}; glossary {len(rows)} rows")
    return 0


def manifest(version: list[int], min_engine: list[int]) -> dict:
    return {
        "format_version": 2,
        "header": {
            "name": PACK_NAME,
            "description": PACK_DESC,
            "uuid": HEADER_UUID,
            "version": version,
            "min_engine_version": min_engine,
        },
        "modules": [{"type": "resources", "uuid": MODULE_UUID, "version": version}],
        "metadata": {"authors": ["KoineMC"], "url": "https://github.com/matt3214/KoineMC"},
    }


def build_pack(mapped: dict[str, str], translated: dict[str, str], bedrock: dict[str, str], out_dir: Path,
               locales: list[str], version: list[int], min_engine: list[int], custom_language: bool) -> Path:
    entries: dict[str, str] = {}
    dropped = 0
    for k, en in bedrock.items():  # keep Bedrock's key order
        greek = translated.get(k) or mapped.get(k)
        if greek is None:
            continue
        if problems(en, greek, greek=False):
            dropped += 1
            continue
        entries[k] = greek
    root = out_dir / ("KoineMC-Bedrock-global" if custom_language else "KoineMC-Bedrock")
    texts = root / "texts"
    texts.mkdir(parents=True, exist_ok=True)
    (root / "manifest.json").write_text(json.dumps(manifest(version, min_engine), ensure_ascii=False, indent=2), encoding="utf-8")
    for loc in locales:
        write_lang(entries, texts / f"{loc}.lang")
    langs = list(locales)
    if custom_language:
        # The custom language falls back to nothing, so give it every string:
        # Greek where we have it, English otherwise.
        full = {k: entries.get(k, en) for k, en in bedrock.items()}
        write_lang(full, texts / f"{CUSTOM_CODE}.lang")
        langs.append(CUSTOM_CODE)
        (texts / "language_names.json").write_text(
            json.dumps([[CUSTOM_CODE, CUSTOM_NAME]], ensure_ascii=False, indent=2), encoding="utf-8")
    (texts / "languages.json").write_text(json.dumps(langs, indent=2), encoding="utf-8")
    mcpack = out_dir / f"{root.name}.mcpack"
    with zipfile.ZipFile(mcpack, "w", zipfile.ZIP_DEFLATED) as z:
        for p in sorted(root.rglob("*")):
            if p.is_file():
                z.write(p, p.relative_to(root).as_posix())
    print(f"{len(entries)} of {len(bedrock)} strings in Koine ({dropped} dropped for broken tokens) -> {mcpack}")
    return mcpack


def cmd_build(args) -> int:
    bedrock = json.loads((WORK / "bedrock_en.json").read_text(encoding="utf-8"))
    mapped = json.loads((WORK / "mapped.json").read_text(encoding="utf-8"))
    tpath = Path(args.translated)
    translated = json.loads(tpath.read_text(encoding="utf-8")) if tpath.exists() else {}
    version = [int(x) for x in args.version.split(".")]
    min_engine = [int(x) for x in args.min_engine.split(".")]
    build_pack(mapped, translated, bedrock, Path(args.out), args.locales.split(","), version, min_engine,
               args.custom_language)
    return 0


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(prog="bedrock_pack", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="command", required=True)
    f = sub.add_parser("fetch", help="get Bedrock's en_US.lang")
    f.add_argument("--ref", default="main", help="bedrock-samples branch or tag")
    f.add_argument("--lang", help="use a local en_US.lang instead of downloading")
    m = sub.add_parser("map", help="reuse the Java translation; list what is left")
    m.add_argument("--java-en", required=True, help="Java en_us.json the translation was made from")
    m.add_argument("--java-grc", default=str(ROOT / "output" / "el_koine.json"))
    m.add_argument("--glossary", default=str(ROOT / "res" / "term_library" / "term_library_unique.csv"))
    m.add_argument("--scope", default="core,commands", help=f"comma list from {', '.join(SCOPES)}")
    b = sub.add_parser("build", help="write the .mcpack")
    b.add_argument("--translated", default=str(WORK / "translated.json"))
    b.add_argument("--out", default=str(DIST))
    b.add_argument("--locales", default="en_US,en_GB", help="languages to replace with Koine")
    b.add_argument("--version", default="1.0.0")
    b.add_argument("--min-engine", default="1.21.0")
    b.add_argument("--custom-language", action="store_true",
                   help="also add a separate Koine language (global resource pack only)")
    args = p.parse_args(argv)
    return {"fetch": cmd_fetch, "map": cmd_map, "build": cmd_build}[args.command](args)


if __name__ == "__main__":
    sys.exit(main())
