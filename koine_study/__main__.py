"""Command line entry point:  python -m koine_study <command> --help"""
import argparse
import csv
import sys
from pathlib import Path

from . import anki_export, curriculum, review_sheet
from .common import (DEFAULT_ENGLISH, DEFAULT_GLOSSARY, DEFAULT_GREEK,
                     DEFAULT_OVERRIDES, load_glossary, load_lang, nfc, write_lang)
from .overrides import (apply_key_overrides, import_corrections, load_overrides,
                        save_overrides)


def _lang_args(p, greek_required=True):
    p.add_argument("--english", type=Path, default=DEFAULT_ENGLISH,
                   help=f"English lang file (default {DEFAULT_ENGLISH})")
    p.add_argument("--greek", type=Path, default=DEFAULT_GREEK,
                   help=f"translated lang file (default {DEFAULT_GREEK})")
    p.add_argument("--overrides", type=Path, default=DEFAULT_OVERRIDES,
                   help=f"locked overrides CSV (default {DEFAULT_OVERRIDES})")


def cmd_review(a):
    ov = load_overrides(a.overrides)
    greek = load_lang(a.greek) if a.greek.exists() else {}
    if not greek:
        print(f"note: {a.greek} not found; every line will show as untranslated", file=sys.stderr)
    rows = review_sheet.build_rows(load_lang(a.english), greek, ov)
    if a.flagged_only:
        rows = [r for r in rows if r["flags"]]
    stats = review_sheet.write_html(rows, a.out / "review.html")
    review_sheet.write_csv(rows, a.out / "review.csv")
    print(f"{stats['translated']:,}/{stats['total']:,} translated, {stats['locked']} locked")
    for flag, label in review_sheet.FLAG_LABELS.items():
        if stats["flags"].get(flag):
            print(f"  {stats['flags'][flag]:>6,}  {label}")
    print(f"wrote {a.out / 'review.html'} and {a.out / 'review.csv'}")


def cmd_anki(a):
    ov = load_overrides(a.overrides)
    english = load_lang(a.english) if a.english.exists() else None
    greek = load_lang(a.greek) if a.greek.exists() else None
    if a.glossary_only:
        english = greek = None
    cards = anki_export.collect_cards(load_glossary(a.glossary), ov, english, greek,
                                      max_words=a.max_words)
    if a.format == "tsv":
        anki_export.write_tsv(cards, a.out)
    else:
        anki_export.write_apkg(cards, a.out, reverse=a.reverse)
    by_source = {}
    for c in cards:
        by_source[c["tags"][1]] = by_source.get(c["tags"][1], 0) + 1
    detail = ", ".join(f"{n} {s}" for s, n in sorted(by_source.items()))
    print(f"wrote {len(cards)} cards ({detail}) to {a.out}")


def cmd_lock(a):
    ov = load_overrides(a.overrides)
    greek = nfc(a.greek_text)
    ov.from_curriculum.discard((a.kind, a.match if a.kind == "key" else a.match.lower()))
    if a.kind == "key":
        ov.keys[a.match] = greek
        ov.notes[("key", a.match)] = a.note
    else:
        ov.terms[a.match.lower()] = [f.strip() for f in greek.split("|") if f.strip()]
        ov.notes[("term", a.match.lower())] = a.note
    save_overrides(ov, a.overrides)
    print(f"locked {a.kind} {a.match!r} -> {greek} in {a.overrides}")


def cmd_import(a):
    ov = load_overrides(a.overrides)
    with open(a.csv, "r", encoding="utf-8-sig", newline="") as fh:
        n = import_corrections(csv.DictReader(fh), ov)
    save_overrides(ov, a.overrides)
    print(f"locked {n} new or changed corrections into {a.overrides}")


def cmd_apply(a):
    ov = load_overrides(a.overrides)
    out = apply_key_overrides(load_lang(a.greek), ov)
    write_lang(a.out or a.greek, out)
    print(f"applied {len(ov.keys)} locked keys to {a.out or a.greek}")


def cmd_decks(a):
    ov = load_overrides(a.overrides)
    words = curriculum.load_curriculum(a.curriculum, ov)
    images = {}
    jar = None if a.no_images else curriculum.find_jar(a.jar)
    if jar and jar.exists():
        images = curriculum.extract_images(words, jar, a.out.parent / "images")
        print(f"pictures from {jar}: {len(images)} of {len(words)} words")
    elif not a.no_images:
        print("no Minecraft jar found (pass --jar); building without pictures", file=sys.stderr)
    missing = [w.english for w in words if w.textures and w.english not in images]
    if images and missing:
        print("  no texture in this jar for: " + ", ".join(missing))
    audio = {}
    if a.audio_dir:
        audio = curriculum.find_audio(words, a.audio_dir)
        print(f"recordings from {a.audio_dir}: {len(audio)} of {len(words)} words")
    if a.tts != "none":
        spoken = curriculum.synthesize_audio(words, a.out.parent / "audio", a.tts,
                                             skip=set(audio))
        audio.update(spoken)
        print(f"spoke {len(spoken)} words with espeak-ng ({a.tts})")
    n, _ = curriculum.write_decks(words, images, a.out, audio)
    units = sorted({(w.unit_no, w.unit) for w in words})
    print(f"wrote {n} words in {len(units)} units to {a.out}")
    for no, unit in units:
        print(f"  {no:02d} {unit}: {sum(1 for w in words if w.unit_no == no)}")


def main(argv=None):
    ap = argparse.ArgumentParser(prog="python -m koine_study", description=__doc__)
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("review", help="build the side-by-side review sheet")
    _lang_args(p)
    p.add_argument("--out", type=Path, default=Path("output/review"))
    p.add_argument("--flagged-only", action="store_true")
    p.set_defaults(func=cmd_review)

    p = sub.add_parser("anki", help="export vocabulary as an Anki deck")
    _lang_args(p)
    p.add_argument("--glossary", type=Path, default=DEFAULT_GLOSSARY)
    p.add_argument("--glossary-only", action="store_true",
                   help="skip in-game names and use only the term library")
    p.add_argument("--format", choices=["apkg", "tsv"], default="apkg")
    p.add_argument("--reverse", action="store_true", help="also add English -> Greek cards")
    p.add_argument("--max-words", type=int, default=4)
    p.add_argument("--out", type=Path, default=Path("output/koinemc_vocab.apkg"))
    p.set_defaults(func=cmd_anki)

    p = sub.add_parser("decks", help="unit-by-unit picture decks from the curriculum")
    p.add_argument("--curriculum", type=Path, default=curriculum.DEFAULT_CURRICULUM)
    p.add_argument("--overrides", type=Path, default=DEFAULT_OVERRIDES)
    p.add_argument("--jar", type=Path,
                   help="Minecraft client jar (default: newest in your .minecraft/versions)")
    p.add_argument("--no-images", action="store_true")
    p.add_argument("--audio-dir", type=Path,
                   help="folder of recordings named koinemc_<english>.mp3 (or .ogg/.wav)")
    p.add_argument("--tts", choices=["none", *curriculum.TTS_VOICES], default="none",
                   help="speak words without a recording using espeak-ng")
    p.add_argument("--out", type=Path, default=Path("output/koinemc_units.apkg"))
    p.set_defaults(func=cmd_decks)

    p = sub.add_parser("lock", help="add or change a locked override")
    p.add_argument("kind", choices=["key", "term"])
    p.add_argument("match", help="lang key, or English term")
    p.add_argument("greek_text", metavar="greek")
    p.add_argument("--note", default="")
    p.add_argument("--overrides", type=Path, default=DEFAULT_OVERRIDES)
    p.set_defaults(func=cmd_lock)

    p = sub.add_parser("import-corrections",
                       help="lock every filled-in 'correction' from review.csv")
    p.add_argument("csv", type=Path)
    p.add_argument("--overrides", type=Path, default=DEFAULT_OVERRIDES)
    p.set_defaults(func=cmd_import)

    p = sub.add_parser("apply", help="force locked keys into a translated lang file")
    p.add_argument("--greek", type=Path, default=DEFAULT_GREEK)
    p.add_argument("--overrides", type=Path, default=DEFAULT_OVERRIDES)
    p.add_argument("--out", type=Path, help="write here instead of in place")
    p.set_defaults(func=cmd_apply)

    a = ap.parse_args(argv)
    a.func(a)


if __name__ == "__main__":
    main()
