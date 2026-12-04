"""Build a Minecraft resource pack that adds Koine Greek as an in-game language.

This module is deliberately independent of the translator. It only reads and
writes plain JSON files (key -> string), so any translator can feed it.

Workflow for a Minecraft version (e.g. after a game update):

    # 1. Get the English lang file and pack format for the version
    python -m resource_pack.koine_pack fetch --version latest
    #    (or, offline, from your own install:)
    python -m resource_pack.koine_pack fetch --jar ~/.minecraft/versions/1.21.4/1.21.4.jar

    # 2. List only the keys that are new or whose English text changed
    python -m resource_pack.koine_pack diff --version 1.21.4

    # 3. Translate work/todo.json with the translator -> work/todo.grc.json

    # 4. Fold the new translations into the master translation file
    python -m resource_pack.koine_pack merge --todo work/todo.json --translated work/todo.grc.json

    # 5. Write the resource pack (folder + .zip)
    python -m resource_pack.koine_pack build --version 1.21.4

Files (all under translations/ unless overridden):
    grc.json          key -> Koine Greek text (the master translation)
    grc.source.json   key -> the English text each translation was made from.
                      This is what lets `diff` spot changed English strings.
"""

from __future__ import annotations

import argparse
import io
import json
import re
import sys
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERSIONS_DIR = ROOT / "res" / "versions"
TRANSLATIONS_DIR = ROOT / "translations"
WORK_DIR = ROOT / "work"
DIST_DIR = ROOT / "dist"

MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
LANG_PATH_IN_JAR = "assets/minecraft/lang/en_us.json"

LANG_CODE = "grc"
LANG_INFO = {"name": "Ἑλληνικὴ Κοινή", "region": "Koine Greek", "bidirectional": False}

# Format specifiers Minecraft understands: %s, %d, %1$s, %%.
PLACEHOLDER_RE = re.compile(r"%(?:\d+\$)?[sd]|%%")


# ---------------------------------------------------------------- json helpers

def load_json(path: Path) -> dict:
    if not path.exists():
        return {}
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2, sort_keys=True)
        f.write("\n")


# ---------------------------------------------------------------------- fetch

def _get(url: str) -> bytes:
    with urllib.request.urlopen(url, timeout=120) as r:
        return r.read()


def resolve_client_jar(version: str) -> tuple[str, str]:
    """Return (version id, client jar URL) from Mojang's version manifest."""
    manifest = json.loads(_get(MANIFEST_URL))
    if version in ("latest", "release"):
        version = manifest["latest"]["release"]
    elif version == "snapshot":
        version = manifest["latest"]["snapshot"]
    entry = next((v for v in manifest["versions"] if v["id"] == version), None)
    if entry is None:
        raise SystemExit(f"Unknown Minecraft version: {version}")
    meta = json.loads(_get(entry["url"]))
    return version, meta["downloads"]["client"]["url"]


def extract_from_jar(jar_bytes: bytes) -> tuple[str, dict, dict]:
    """Pull the version id, pack_version info and en_us.json out of a client jar."""
    with zipfile.ZipFile(io.BytesIO(jar_bytes)) as jar:
        version_info = json.loads(jar.read("version.json"))
        en_us = json.loads(jar.read(LANG_PATH_IN_JAR))
    return version_info["id"], version_info.get("pack_version", {}), en_us


def resource_format(pack_version) -> tuple[int, int]:
    """Read the resource pack format from version.json's pack_version.

    Older versions store an int (or {"resource": N}); 1.21.9+ store
    {"resource_major": N, "resource_minor": M}.
    """
    if isinstance(pack_version, int):
        return pack_version, 0
    if "resource_major" in pack_version:
        return int(pack_version["resource_major"]), int(pack_version.get("resource_minor", 0))
    if "resource" in pack_version:
        return int(pack_version["resource"]), 0
    raise SystemExit(f"Can't read resource pack format from {pack_version!r}")


def cmd_fetch(args) -> None:
    if args.jar:
        jar_bytes = Path(args.jar).expanduser().read_bytes()
    else:
        version, url = resolve_client_jar(args.version)
        print(f"Downloading client jar for {version} ...")
        jar_bytes = _get(url)
    version_id, pack_version, en_us = extract_from_jar(jar_bytes)
    major, minor = resource_format(pack_version)
    out = Path(args.versions_dir) / version_id
    write_json(out / "en_us.json", en_us)
    write_json(out / "pack_format.json", {"version": version_id, "resource": [major, minor]})
    print(f"{version_id}: {len(en_us)} strings, resource pack format {major}.{minor} -> {out}")


# ----------------------------------------------------------------------- diff

def compute_diff(en_us: dict, source: dict, translations: dict) -> tuple[dict, dict, list]:
    """Split keys into (added, changed, removed).

    added   - key has no translation yet
    changed - key was translated, but from English text that has since changed
    removed - key was translated but no longer exists in this version
    """
    added, changed = {}, {}
    for key, english in en_us.items():
        if key not in translations:
            added[key] = english
        elif source.get(key) != english:
            changed[key] = english
    removed = sorted(k for k in translations if k not in en_us)
    return added, changed, removed


def cmd_diff(args) -> None:
    en_us = load_json(Path(args.versions_dir) / args.version / "en_us.json")
    if not en_us:
        raise SystemExit(f"No en_us.json for {args.version}; run `fetch` first.")
    translations = load_json(Path(args.translations))
    source = load_json(Path(args.source))
    added, changed, removed = compute_diff(en_us, source, translations)
    todo = {**added, **changed}
    write_json(Path(args.out), todo)
    print(f"{args.version}: {len(added)} new, {len(changed)} changed, "
          f"{len(removed)} removed, {len(en_us) - len(todo)} up to date")
    print(f"Wrote {len(todo)} keys to translate -> {args.out}")


# ---------------------------------------------------------------------- merge

def placeholders(text: str) -> list[str]:
    return sorted(PLACEHOLDER_RE.findall(text))


def placeholder_problem(english: str, greek: str) -> str | None:
    want, got = placeholders(english), placeholders(greek)
    if want != got:
        return f"placeholders {want} != {got}"
    if english.count("\n") != greek.count("\n"):
        return "line break count differs"
    return None


def cmd_merge(args) -> None:
    todo = load_json(Path(args.todo))
    new = load_json(Path(args.translated))
    translations = load_json(Path(args.translations))
    source = load_json(Path(args.source))
    merged, rejected = 0, {}
    for key, greek in new.items():
        if key not in todo:
            rejected[key] = "not in todo file"
            continue
        if not isinstance(greek, str) or not greek.strip():
            rejected[key] = "empty translation"
            continue
        problem = placeholder_problem(todo[key], greek)
        if problem:
            rejected[key] = problem
            continue
        translations[key] = greek
        source[key] = todo[key]
        merged += 1
    write_json(Path(args.translations), translations)
    write_json(Path(args.source), source)
    print(f"Merged {merged} translations; rejected {len(rejected)}.")
    for key, why in list(rejected.items())[:20]:
        print(f"  rejected {key}: {why}")
    if rejected:
        write_json(Path(args.todo).with_suffix(".rejected.json"), rejected)


# ---------------------------------------------------------------------- build

def pack_mcmeta(major: int, minor: int, version_id: str) -> dict:
    pack = {
        "description": f"Κοινή — Koine Greek for Minecraft {version_id}",
        "min_format": [major, minor],
        "max_format": [major, minor],
    }
    # Packs targeting resource format 64 or below must use the old fields.
    if major < 65:
        pack = {"description": pack["description"], "pack_format": major}
    return {"pack": pack, "language": {LANG_CODE: LANG_INFO}}


def build_lang(en_us: dict, source: dict, translations: dict) -> tuple[dict, int]:
    """Keep translations whose key still exists and whose English is unchanged.

    Missing keys are left out on purpose: Minecraft falls back to English for them.
    """
    lang, stale = {}, 0
    for key, english in en_us.items():
        if key in translations:
            if source.get(key, english) == english:
                lang[key] = translations[key]
            else:
                stale += 1
    return lang, stale


def cmd_build(args) -> None:
    vdir = Path(args.versions_dir) / args.version
    en_us = load_json(vdir / "en_us.json")
    fmt = load_json(vdir / "pack_format.json")
    if not en_us or not fmt:
        raise SystemExit(f"Missing data for {args.version}; run `fetch` first.")
    major, minor = fmt["resource"]
    lang, stale = build_lang(en_us, load_json(Path(args.source)), load_json(Path(args.translations)))

    name = f"KoineMC-{args.version}"
    pack_dir = Path(args.out) / name
    write_json(pack_dir / "pack.mcmeta", pack_mcmeta(major, minor, args.version))
    write_json(pack_dir / "assets" / "minecraft" / "lang" / f"{LANG_CODE}.json", lang)
    font = "none" if args.no_font else args.font
    font_note = "vanilla font"
    if font == "ttf":
        from .greek_font import ttf
        font_note = ttf.add_to_pack(pack_dir)
    elif font == "pixel":
        from .greek_font.build import add_to_pack
        font_note = f"double-res pixel Greek font ({add_to_pack(pack_dir)} glyphs)"

    zip_path = Path(args.out) / f"{name}.zip"
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
        for f in sorted(pack_dir.rglob("*")):
            if f.is_file():
                z.write(f, f.relative_to(pack_dir).as_posix())

    pct = 100 * len(lang) / len(en_us)
    print(f"{name}: {len(lang)}/{len(en_us)} strings in Greek ({pct:.1f}%), "
          f"{stale} stale skipped, format {major}.{minor}, {font_note}")
    print(f"Pack folder: {pack_dir}\nPack zip:    {zip_path}")


# ------------------------------------------------------------------------ cli

def main(argv=None) -> None:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--versions-dir", default=str(VERSIONS_DIR))
    p.add_argument("--translations", default=str(TRANSLATIONS_DIR / f"{LANG_CODE}.json"))
    p.add_argument("--source", default=str(TRANSLATIONS_DIR / f"{LANG_CODE}.source.json"))
    sub = p.add_subparsers(dest="cmd", required=True)

    f = sub.add_parser("fetch", help="get en_us.json + pack format for a version")
    f.add_argument("--version", default="latest", help="version id, 'latest' or 'snapshot'")
    f.add_argument("--jar", help="use a local client jar instead of downloading")
    f.set_defaults(func=cmd_fetch)

    d = sub.add_parser("diff", help="write the keys that need (re)translation")
    d.add_argument("--version", required=True)
    d.add_argument("--out", default=str(WORK_DIR / "todo.json"))
    d.set_defaults(func=cmd_diff)

    m = sub.add_parser("merge", help="fold translated todo keys into grc.json")
    m.add_argument("--todo", default=str(WORK_DIR / "todo.json"))
    m.add_argument("--translated", default=str(WORK_DIR / "todo.grc.json"))
    m.set_defaults(func=cmd_merge)

    b = sub.add_parser("build", help="write the resource pack folder and zip")
    b.add_argument("--version", required=True)
    b.add_argument("--out", default=str(DIST_DIR))
    b.add_argument("--font", choices=["ttf", "pixel", "none"], default="ttf",
                   help="ttf: smooth KoineMC Sans (default); pixel: double-res pixel font; "
                        "none: Minecraft's own font")
    b.add_argument("--no-font", action="store_true", help="same as --font none")
    b.set_defaults(func=cmd_build)

    args = p.parse_args(argv)
    args.func(args)


if __name__ == "__main__":
    main(sys.argv[1:])
