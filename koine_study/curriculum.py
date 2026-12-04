"""Unit-by-unit Anki decks with pictures pulled from your own Minecraft jar.

res/curriculum/*.csv list the words, one unit after another, in the order to
learn them: phase1.csv (50 words), then phase2.csv (516 more, in topic units).
Decks are built from every file in name order. TERM_POLICY.md there explains
how each Greek word was chosen. Columns:

  unit       deck name; units are numbered in the order they first appear
  english    the in-game thing
  key        its lang key, e.g. item.minecraft.iron_sword
  greek      lexical form with article (a locked term override wins)
  genitive   genitive singular (plural for plural nouns), shown on the back
  game       the in-game Greek label when it differs from the bare lemma,
             e.g. Μάχαιρα σιδηρᾶ for Iron Sword (blank: lemma minus article)
  texture    texture path inside the jar, e.g. block/stone or item/bread;
             several candidates may be separated by "|" (first found wins).
             A suffix @x,y,w,h crops a region, e.g. a mob's face from its
             skin (entity/pig/pig@8,8,8,8) for versions before 1.21.5,
             whose spawn eggs are all the same shape
  tint       optional hex colour for textures the game tints (grass, water)
  ref        a New Testament or LXX reference where the word occurs
  note       short gloss shown on the back
  verse_gr   the Greek of that verse (SBLGNT, CC BY 4.0; LXX for Gen 28:12)
  verse_en   a literal English translation of verse_gr as written, [brackets]
             for words English needs that the Greek lacks
  bold_gr    the word form(s) in verse_gr to emphasise, space separated
  bold_en    the word(s) in verse_en to emphasise, "|"-separated
  source     (phase2) where the headword is attested: NT, LXX, Koine corpus,
             classical only, or coinage or unverified
  review     (phase2) "yes" when the rendering still needs Matthew's review

Every row is also a locked override (see overrides.py), so the translator and
resource pack show exactly the words the deck teaches.

Mojang's textures can't be redistributed, so nothing is committed: pictures
are read from the client jar on your computer when you build the deck.
Without a jar the deck still builds, just without pictures.
"""
import csv
import glob
import html
import io
import os
import re
import zipfile
from dataclasses import dataclass
from pathlib import Path

from .common import nfc
from .overrides import game_label, load_overrides

DEFAULT_CURRICULUM = Path("res/curriculum")  # every *.csv in it, phase1 first
MODEL_ID = 1733290302  # bumped when the card layout changed
DECK_BASE_ID = 1733290400  # unit n gets DECK_BASE_ID + n
DECK_ROOT = "KoineMC"
IMAGE_SIZE = 160

CSS = """.card{font-family:system-ui,sans-serif;font-size:20px;text-align:center;
color:#1d1b18;background:#fbfaf7}.nightMode .card,.card.nightMode{color:#ece8e1;background:#1f1d1a}
.gr{font-family:"Gentium Plus","SBL Greek","GFS Didot","Noto Serif",serif;font-size:36px}
.gen{font-family:"Gentium Plus","SBL Greek","GFS Didot","Noto Serif",serif;font-size:20px;color:#8a847a}
.en{font-size:15px;color:#8a847a;text-transform:lowercase;margin-top:6px}.meta{color:#8a847a;font-size:14px;margin-top:10px}
.vgr{font-family:"Gentium Plus","SBL Greek","GFS Didot","Noto Serif",serif;font-size:19px;
line-height:1.5;margin:14px auto 4px;max-width:34em}
.ven{font-size:13px;font-style:italic;color:#8a847a;max-width:40em;margin:0 auto}
.vgr b,.ven b{text-decoration:underline;text-underline-offset:3px}
img{image-rendering:pixelated;image-rendering:crisp-edges;width:160px;height:160px;margin:8px auto}"""

GAME = '{{#Game}}<div class="meta">in game: <span lang="grc">{{Game}}</span></div>{{/Game}}'
VERSE = ('{{#VerseGreek}}<div class="vgr" lang="grc">{{VerseGreek}}</div>'
         '<div class="ven">{{VerseEnglish}}</div>{{/VerseGreek}}'
         '{{#Reference}}<div class="meta">{{Reference}}</div>{{/Reference}}')

# Card 1: see the picture, recall the Greek (only made when there is a picture).
PIC_FRONT = '{{#Image}}<div>{{Image}}</div><div class="meta">Τί ἐστιν;</div>{{/Image}}'
PIC_BACK = ('{{FrontSide}}<hr id="answer"><div class="gr" lang="grc">{{Greek}}</div>'
            '<div class="gen" lang="grc">{{Genitive}}</div><div class="en">{{English}}</div>'
            + GAME + VERSE)
# Card 2: read the Greek, then see the picture and English.
READ_FRONT = '<div class="gr" lang="grc">{{Greek}}</div>'
READ_BACK = ('{{FrontSide}}<div class="gen" lang="grc">{{Genitive}}</div><hr id="answer">'
             '{{#Image}}<div>{{Image}}</div>{{/Image}}<div class="en">{{English}}</div>'
             '{{#Note}}<div class="meta">{{Note}}</div>{{/Note}}' + GAME + VERSE)
FIELDS = ["Greek", "Genitive", "English", "Image", "Reference", "Note", "Id",
          "VerseGreek", "VerseEnglish", "Game"]


@dataclass
class Word:
    unit: str
    unit_no: int
    english: str
    greek: str
    genitive: str
    textures: list
    tint: str
    ref: str
    note: str
    verse_gr: str = ""
    verse_en: str = ""
    bold_gr: str = ""
    bold_en: str = ""
    key: str = ""
    game: str = ""
    locked: bool = False

    @property
    def id(self):
        return "curr:" + self.english.lower()

    @property
    def image_name(self):
        return "koinemc_" + self.english.lower().replace(" ", "_") + ".png"


def load_curriculum(path=DEFAULT_CURRICULUM, overrides=None):
    """Words from one curriculum CSV, or from every CSV in a folder in name
    order (phase1.csv, phase2.csv, ...); units keep numbering across files."""
    ov = overrides if overrides is not None else load_overrides()
    path = Path(path)
    paths = sorted(path.glob("*.csv")) if path.is_dir() else [path]
    words, units = [], {}
    for p in paths:
        _read_curriculum(p, ov, words, units)
    return words


def _read_curriculum(path, ov, words, units):
    with open(path, "r", encoding="utf-8-sig", newline="") as fh:
        for row in csv.DictReader(fh):
            english = (row.get("english") or "").strip()
            if not english:
                continue
            unit = row["unit"].strip()
            units.setdefault(unit, len(units) + 1)
            greek = nfc(row["greek"].strip())
            lemma = ov.term_lemma(english)
            words.append(Word(
                unit=unit, unit_no=units[unit], english=english,
                greek=lemma or greek, genitive=nfc((row.get("genitive") or "").strip()),
                textures=[t.strip() for t in (row.get("texture") or "").split("|") if t.strip()],
                tint=(row.get("tint") or "").strip(), ref=(row.get("ref") or "").strip(),
                note=(row.get("note") or "").strip(),
                verse_gr=nfc((row.get("verse_gr") or "").strip()),
                verse_en=(row.get("verse_en") or "").strip(),
                bold_gr=nfc((row.get("bold_gr") or "").strip()),
                bold_en=(row.get("bold_en") or "").strip(),
                key=(row.get("key") or "").strip(),
                locked=("term", english.lower()) not in ov.from_curriculum))
            words[-1].game = ov.keys.get(words[-1].key, "")


def emphasise(text, words, ignore_case=False):
    """HTML-escape text and wrap each whole-word occurrence of `words` in <b>."""
    out = html.escape(text, quote=False)
    words = [w for w in words if w]
    if not words:
        return out
    alts = "|".join(re.escape(html.escape(w, quote=False))
                    for w in sorted(words, key=len, reverse=True))
    pattern = re.compile(rf"(?<!\w)({alts})(?!\w)", re.IGNORECASE if ignore_case else 0)
    return pattern.sub(r"<b>\1</b>", out)


def find_jar(explicit=None):
    """The client jar to read textures from: explicit path, else newest install."""
    if explicit:
        return Path(explicit)
    homes = [Path.home() / ".minecraft",
             Path.home() / "Library/Application Support/minecraft"]
    if os.environ.get("APPDATA"):
        homes.append(Path(os.environ["APPDATA"]) / ".minecraft")
    jars = []
    for home in homes:
        jars += [Path(p) for p in glob.glob(str(home / "versions/*/*.jar"))]
    # vanilla client jars are named after their version folder; folders with
    # only a .json (e.g. a snapshot never launched) have no jar and are skipped
    jars = [j for j in jars if j.stem == j.parent.name and j.stat().st_size > 0]
    return max(jars, key=lambda j: j.stat().st_mtime) if jars else None


def render_texture(raw, tint="", size=IMAGE_SIZE, crop=None):
    """PNG bytes for one texture: first animation frame (or a cropped region),
    tinted, padded to a square, scaled up crisply."""
    from PIL import Image

    img = Image.open(io.BytesIO(raw)).convert("RGBA")
    w, h = img.size
    if crop:
        x, y, cw, ch = crop
        img = img.crop((x, y, x + cw, y + ch))
        side = max(cw, ch)
        if cw != ch:
            square = Image.new("RGBA", (side, side), (0, 0, 0, 0))
            square.paste(img, ((side - cw) // 2, (side - ch) // 2))
            img = square
    elif h > w and h % w == 0:  # animated textures are a vertical strip of frames
        img = img.crop((0, 0, w, w))
    if tint:
        tint = tint.lstrip("#")
        rgb = tuple(int(tint[i:i + 2], 16) for i in (0, 2, 4))
        px = img.load()
        for x in range(img.width):
            for y in range(img.height):
                r, g, b, a = px[x, y]
                px[x, y] = (r * rgb[0] // 255, g * rgb[1] // 255, b * rgb[2] // 255, a)
    img = img.resize((size, size), Image.NEAREST)
    out = io.BytesIO()
    img.save(out, format="PNG")
    return out.getvalue()


def extract_images(words, jar, out_dir):
    """Write a PNG per word that has a texture in the jar. Returns {english: path}."""
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    found = {}
    with zipfile.ZipFile(jar) as z:
        names = set(z.namelist())
        for w in words:
            for tex in w.textures:
                tex, _, region = tex.partition("@")
                crop = tuple(int(n) for n in region.split(",")) if region else None
                member = f"assets/minecraft/textures/{tex}.png"
                if member in names:
                    path = out_dir / w.image_name
                    path.write_bytes(render_texture(z.read(member), w.tint, crop=crop))
                    found[w.english] = path
                    break
    return found


def write_decks(words, images, path):
    """One .apkg holding a subdeck per unit, e.g. KoineMC::01 Blocks."""
    import genanki

    model = genanki.Model(
        MODEL_ID, "KoineMC picture vocab",
        fields=[{"name": f} for f in FIELDS],
        templates=[{"name": "Picture to Greek", "qfmt": PIC_FRONT, "afmt": PIC_BACK},
                   {"name": "Read Greek", "qfmt": READ_FRONT, "afmt": READ_BACK}],
        css=CSS, sort_field_index=0)
    decks = {}
    for w in words:
        deck = decks.get(w.unit_no)
        if deck is None:
            deck = decks[w.unit_no] = genanki.Deck(
                DECK_BASE_ID + w.unit_no, f"{DECK_ROOT}::{w.unit_no:02d} {w.unit}")
        img = f'<img src="{w.image_name}">' if w.english in images else ""
        tags = ["koinemc", "curriculum", "unit" + f"{w.unit_no:02d}",
                w.unit.lower().replace(" ", "_")] + (["locked"] if w.locked else [])
        deck.add_note(genanki.Note(
            model=model,
            fields=[w.greek, w.genitive, w.english, img, w.ref, w.note, w.id,
                    emphasise(w.verse_gr, w.bold_gr.split()),
                    emphasise(w.verse_en, w.bold_en.split("|"), ignore_case=True),
                    w.game if w.game and w.game != game_label(w.greek) else ""],
            tags=tags, guid=genanki.guid_for("koinemc", w.id)))
    pkg = genanki.Package([decks[k] for k in sorted(decks)])
    pkg.media_files = [str(p) for p in images.values()]
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    pkg.write_to_file(str(path))
    return len(words), len(images)
