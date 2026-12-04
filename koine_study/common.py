"""Shared helpers: loading lang files, Greek text checks, key categories."""
import csv
import json
import re
import unicodedata
from pathlib import Path

DEFAULT_ENGLISH = Path("res/lang/en_us.json")
DEFAULT_GREEK = Path("output/el_koine.json")
DEFAULT_GLOSSARY = Path("res/term_library/term_library_unique.csv")
DEFAULT_OVERRIDES = Path("res/overrides.csv")

# printf-style placeholders Minecraft uses: %s, %d, %1$s, and the literal %%
PLACEHOLDER_RE = re.compile(r"%(?:\d+\$)?[sd]|%%")
LATIN_WORD_RE = re.compile(r"[A-Za-z]{2,}")
GREEK_WORD_RE = re.compile(r"[Ͱ-Ͽἀ-῿]+")

# Words that legitimately stay in Latin script inside Greek text.
LATIN_ALLOWED = {"minecraft", "realms", "mojang", "java", "bedrock", "url", "ok"}

BREATHINGS = {"̓", "̔"}  # smooth, rough (combining)
VOWELS = set("αεηιουω")
DIPHTHONGS = {"αι", "ει", "οι", "υι", "αυ", "ευ", "ου", "ηυ"}


def nfc(text):
    return unicodedata.normalize("NFC", text or "")


def load_lang(path):
    """Load a Minecraft lang JSON file (flat key -> text)."""
    with open(path, "r", encoding="utf-8-sig") as fh:
        data = json.load(fh)
    return {k: nfc(v) if isinstance(v, str) else v for k, v in data.items()}


def write_lang(path, data):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)
        fh.write("\n")


def load_glossary(path=DEFAULT_GLOSSARY):
    """Return [(english_term, greek)] from the term library CSV."""
    path = Path(path)
    if not path.exists():
        return []
    with open(path, "r", encoding="utf-8-sig", newline="") as fh:
        rows = list(csv.reader(fh))
    if rows and [c.strip().lower() for c in rows[0][:2]] == ["term", "translation"]:
        rows = rows[1:]
    return [(r[0].strip(), nfc(r[1].strip())) for r in rows if len(r) >= 2 and r[0].strip()]


def placeholders(text):
    return sorted(PLACEHOLDER_RE.findall(text or ""))


def category(key):
    """Top-level grouping for a lang key: 'block', 'item', 'gui', ..."""
    return key.split(".", 1)[0] if key else "other"


def strip_diacritics(text):
    decomposed = unicodedata.normalize("NFD", text)
    return "".join(c for c in decomposed if not unicodedata.combining(c)).lower()


def _marks_on(decomposed, index):
    """Combining marks attached to the base character at position `index`."""
    bases = -1
    marks = set()
    for ch in decomposed:
        if unicodedata.combining(ch):
            if bases == index:
                marks.add(ch)
        else:
            bases += 1
            if bases > index:
                break
    return marks


def missing_breathing(word):
    """True if a Greek word starts with a vowel but carries no breathing mark.

    Modern (monotonic) Greek drops breathings, so this is a cheap signal that
    a translation slipped out of Koine. Breathing sits on the second vowel of
    an initial diphthong.
    """
    plain = strip_diacritics(word)
    if not plain or plain[0] not in VOWELS:
        return False
    decomposed = unicodedata.normalize("NFD", word)
    marks = _marks_on(decomposed, 0)
    if plain[:2] in DIPHTHONGS:
        marks |= _marks_on(decomposed, 1)
    return not (marks & BREATHINGS)


def latin_words(text):
    stripped = PLACEHOLDER_RE.sub(" ", text or "")
    return [w for w in LATIN_WORD_RE.findall(stripped) if w.lower() not in LATIN_ALLOWED]
