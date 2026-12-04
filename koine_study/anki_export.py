"""Export KoineMC vocabulary as an Anki deck for reading practice.

Two sources feed the deck:
  * the term library, with locked term overrides winning, and
  * short in-game names (blocks, items, mobs, effects, biomes, enchantments)
    from the translated lang file, with locked key overrides applied.

Cards show Greek on the front and English on the back. Note GUIDs are derived
from the English source, so re-importing an updated deck refreshes existing
cards (and keeps your review history) instead of adding duplicates.

Unlocked entries from either source that look like Modern Greek (no breathing
on an initial vowel) or still contain English are left out of the deck.
"""
import csv
import re
from pathlib import Path

from .common import (GREEK_WORD_RE, latin_words, missing_breathing, placeholders,
                     strip_diacritics)
from .overrides import ARTICLES, apply_key_overrides, merged_glossary

# Fixed ids: changing them would make Anki treat the deck as brand new.
MODEL_ID = 1733290216  # bumped when the card style changed
REVERSE_MODEL_ID = 1733290217
DECK_ID = 1733290215
DECK_NAME = "KoineMC::Minecraft vocabulary"

GAME_NAME_RE = re.compile(
    r"^(block|item|entity|effect|enchantment|biome)\.minecraft\.[a-z0-9_]+$")
CATEGORY_TAGS = {"block": "block", "item": "item", "entity": "mob", "effect": "effect",
                 "enchantment": "enchantment", "biome": "biome"}

CSS = """.card{font-family:system-ui,sans-serif;font-size:20px;text-align:center;
color:#1d1b18;background:#fbfaf7}.nightMode .card,.card.nightMode{color:#ece8e1;background:#1f1d1a}
.gr{font-family:"Gentium Plus","SBL Greek","GFS Didot","Noto Serif",serif;font-size:34px}
.en{font-size:15px;color:#8a847a;text-transform:lowercase}.meta{color:#8a847a;font-size:13px;margin-top:14px}"""

FRONT = '<div class="gr" lang="grc">{{Greek}}</div>'
BACK = ('{{FrontSide}}<hr id="answer"><div class="en">{{English}}</div>'
        '{{#Note}}<div class="meta">{{Note}}</div>{{/Note}}'
        '<div class="meta">{{Source}}</div>')
REV_FRONT = '<div class="en">{{English}}</div>'
REV_BACK = ('{{FrontSide}}<hr id="answer"><div class="gr" lang="grc">{{Greek}}</div>'
            '{{#Note}}<div class="meta">{{Note}}</div>{{/Note}}')
FIELDS = ["Greek", "English", "Source", "Note", "Id"]


def suspect(greek):
    """Greek that should not be studied: Modern Greek signs or leftover English."""
    words = GREEK_WORD_RE.findall(greek)
    return (not words or bool(latin_words(greek))
            or any(missing_breathing(w) for w in words))


def collect_cards(glossary_rows, ov, english=None, greek=None, max_words=4):
    """Return a list of card dicts, de-duplicated by English text."""
    cards, seen = [], set()

    def add(gr, en, source, tags, note, uid):
        k = en.strip().lower()
        if not gr or not en or k in seen:
            return
        seen.add(k)
        cards.append({"greek": gr, "english": en, "source": source, "note": note,
                      "tags": tags, "id": uid})

    # Locked terms first so they win any duplicate with a game name.
    for term, gr in merged_glossary(glossary_rows, ov):
        locked = term.lower() in ov.terms
        if not locked and suspect(gr):
            continue
        tags = ["koinemc", "glossary"] + (["locked"] if locked else [])
        note = ov.notes.get(("term", term.lower()), "") if locked else ""
        add(gr, term, "Glossary" + (" (locked)" if locked else ""), tags, note,
            "term:" + term.lower())

    if english and greek is not None:
        greek = apply_key_overrides(greek, ov, keys=english)
        for key, en in english.items():
            if not isinstance(en, str) or not GAME_NAME_RE.match(key):
                continue
            gr = greek.get(key, "")
            if not gr or placeholders(en) or len(en.split()) > max_words or suspect(gr):
                continue  # keep suspect (e.g. Modern Greek) lines out of study
            cat = key.split(".", 1)[0]
            locked = key in ov.keys
            tags = ["koinemc", "game", CATEGORY_TAGS[cat]] + (["locked"] if locked else [])
            add(gr, en, f"In game: {CATEGORY_TAGS[cat]}", tags,
                ov.notes.get(("key", key), "") if locked else "", "key:" + key)
    cards.sort(key=lambda c: _sort_key(c["greek"]))
    return cards


def write_apkg(cards, path, reverse=False, deck_name=DECK_NAME):
    import genanki  # imported here so TSV export works without it

    model = genanki.Model(
        REVERSE_MODEL_ID if reverse else MODEL_ID,
        "KoineMC reading" + (" + recall" if reverse else ""),
        fields=[{"name": f} for f in FIELDS],
        templates=[{"name": "Read Greek", "qfmt": FRONT, "afmt": BACK}]
        + ([{"name": "Recall Greek", "qfmt": REV_FRONT, "afmt": REV_BACK}] if reverse else []),
        css=CSS, sort_field_index=0)
    deck = genanki.Deck(DECK_ID, deck_name)
    for c in cards:
        deck.add_note(genanki.Note(
            model=model,
            fields=[_esc(c["greek"]), _esc(c["english"]), _esc(c["source"]),
                    _esc(c["note"]), c["id"]],
            tags=c["tags"], guid=genanki.guid_for("koinemc", c["id"])))
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    genanki.Package(deck).write_to_file(str(path))


def write_tsv(cards, path):
    """Plain text for Anki's File > Import (Greek, English, Source, Note, Id, Tags)."""
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as fh:
        fh.write("#separator:tab\n#html:false\n#guid column:5\n#tags column:6\n")
        w = csv.writer(fh, delimiter="\t", lineterminator="\n")
        for c in cards:
            w.writerow([c["greek"], c["english"], c["source"], c["note"], c["id"],
                        " ".join(c["tags"])])


def _sort_key(greek):
    words = strip_diacritics(greek).split()
    while len(words) > 1 and words[0] in ARTICLES:
        words = words[1:]
    return " ".join(words)


def _esc(text):
    return (text or "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
