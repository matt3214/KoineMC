"""Unit-by-unit Anki decks with pictures pulled from your own Minecraft jar.

res/curriculum/*.csv list the words, one unit after another, in the order to
learn them: phase1.csv (50 words), then phase2.csv (517 more, in topic units).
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
from . import mob_render
from .overrides import game_label, load_overrides

SIGLA_RE = re.compile("[\u2E00-\u2E05]")  # SBLGNT text-critical marks
DEFAULT_CURRICULUM = Path("res/curriculum")  # every *.csv in it, phase1 first
MODEL_ID = 1733290303  # bumped when the note type changes (Audio field)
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
AUDIO = '{{#Audio}}<div class="meta">{{Audio}}</div>{{/Audio}}'
PIC_BACK = ('{{FrontSide}}<hr id="answer"><div class="gr" lang="grc">{{Greek}}</div>' + AUDIO +
            '<div class="gen" lang="grc">{{Genitive}}</div><div class="en">{{English}}</div>'
            + GAME + VERSE)
# Card 2: read the Greek, then see the picture and English.
READ_FRONT = '<div class="gr" lang="grc">{{Greek}}</div>'
READ_BACK = ('{{FrontSide}}' + AUDIO + '<div class="gen" lang="grc">{{Genitive}}</div>'
             '<hr id="answer">'
             '{{#Image}}<div>{{Image}}</div>{{/Image}}<div class="en">{{English}}</div>'
             '{{#Note}}<div class="meta">{{Note}}</div>{{/Note}}' + GAME + VERSE)
FIELDS = ["Greek", "Genitive", "English", "Image", "Reference", "Note", "Id",
          "VerseGreek", "VerseEnglish", "Game", "Audio"]
AUDIO_EXTS = (".mp3", ".ogg", ".wav", ".m4a")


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
    def slug(self):
        return "koinemc_" + re.sub(r"[^a-z0-9]+", "_", self.english.lower()).strip("_")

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
                verse_gr=SIGLA_RE.sub("", nfc((row.get("verse_gr") or "").strip())),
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


def _version_key(version):
    """Sort release versions numerically (1.21.11 > 1.21.4); snapshots last."""
    parts = version.split(".")
    if all(p.isdigit() for p in parts):
        return (1, tuple(int(p) for p in parts))
    return (0, ())


def find_jar(explicit=None):
    """The client jar to read textures from: explicit path, else the newest
    release in the vanilla launcher or a MultiMC / Prism Launcher install."""
    if explicit:
        return Path(explicit)
    home = Path.home()
    appdata = Path(os.environ["APPDATA"]) if os.environ.get("APPDATA") else None
    vanilla = [home / ".minecraft", home / "Library/Application Support/minecraft"]
    launchers = [home / "Documents/MultiMC", home / "OneDrive/Documents/MultiMC",
                 home / "MultiMC", home / ".local/share/PrismLauncher",
                 home / "Library/Application Support/PrismLauncher"]
    if appdata:
        vanilla.append(appdata / ".minecraft")
        launchers.append(appdata / "PrismLauncher")
    found = {}  # version -> jar
    for root in vanilla:
        for p in glob.glob(str(root / "versions/*/*.jar")):
            j = Path(p)
            # vanilla client jars are named after their version folder; folders
            # with only a .json (an unlaunched snapshot) have no jar
            if j.stem == j.parent.name and j.stat().st_size > 0:
                found.setdefault(j.parent.name, j)
    for root in launchers:
        pattern = root / "libraries/com/mojang/minecraft/*/minecraft-*-client.jar"
        for p in glob.glob(str(pattern)):
            j = Path(p)
            if j.stat().st_size > 0:
                found.setdefault(j.parent.name, j)
    if not found:
        return None
    best = max(found, key=lambda v: (_version_key(v), found[v].stat().st_mtime))
    return found[best]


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
    if not crop:
        box = img.getbbox()  # trim empty margins so thin sprites (torch) fill the card
        if box:
            img = img.crop(box)
    if tint:
        tint = tint.lstrip("#")
        rgb = tuple(int(tint[i:i + 2], 16) for i in (0, 2, 4))
        px = img.load()
        for x in range(img.width):
            for y in range(img.height):
                r, g, b, a = px[x, y]
                px[x, y] = (r * rgb[0] // 255, g * rgb[1] // 255, b * rgb[2] // 255, a)
    return _finish(img, size)


# Humanoid skins whose standard layout lets us draw the whole body from the
# front: (head, body, arm, leg) as (x, y, w, h) of each part's front face.
HUMANOID = {"head": (8, 8, 8, 8), "body": (20, 20, 8, 12),
            "arm": (44, 20, 4, 12), "leg": (4, 20, 4, 12)}
THIN_ARMS = {"head": (8, 8, 8, 8), "body": (20, 20, 8, 12),
             "arm": (42, 18, 2, 12), "leg": (2, 18, 2, 12)}
BIPED_SKINS = {
    "entity/zombie/zombie": HUMANOID, "entity/zombie/husk": HUMANOID,
    "entity/zombie/drowned": HUMANOID, "entity/skeleton/skeleton": THIN_ARMS,
    "entity/skeleton/stray": THIN_ARMS, "entity/skeleton/wither_skeleton": THIN_ARMS,
    "entity/skeleton/bogged": THIN_ARMS,
}
CUBE_PARENT = "block/cube"


def _pil():
    from PIL import Image
    return Image


def _finish(img, size):
    """Pad to a square, scale up with hard pixel edges, return PNG bytes."""
    Image = _pil()
    side = max(img.size)
    if img.size != (side, side):
        square = Image.new("RGBA", (side, side), (0, 0, 0, 0))
        square.paste(img, ((side - img.width) // 2, (side - img.height) // 2))
        img = square
    img = img.resize((size, size), Image.NEAREST)
    out = io.BytesIO()
    img.save(out, format="PNG")
    return out.getvalue()


def _first_frame(img):
    w, h = img.size
    return img.crop((0, 0, w, w)) if h > w and h % w == 0 else img


def render_biped(raw, layout, size=IMAGE_SIZE):
    """Front view of a zombie- or skeleton-shaped mob from its skin."""
    Image = _pil()
    skin = Image.open(io.BytesIO(raw)).convert("RGBA")
    part = {k: skin.crop((x, y, x + w, y + h)) for k, (x, y, w, h) in layout.items()}
    arm_w, leg_w = part["arm"].width, part["leg"].width
    width = 8 + 2 * arm_w
    canvas = Image.new("RGBA", (width, 32), (0, 0, 0, 0))
    canvas.alpha_composite(part["head"], (arm_w, 0))
    canvas.alpha_composite(part["body"], (arm_w, 8))
    canvas.alpha_composite(part["arm"], (0, 8))
    canvas.alpha_composite(part["arm"].transpose(Image.FLIP_LEFT_RIGHT), (arm_w + 8, 8))
    gap = (4 - leg_w) // 2  # thin legs sit inset under the body
    canvas.alpha_composite(part["leg"], (arm_w + gap, 20))
    canvas.alpha_composite(part["leg"].transpose(Image.FLIP_LEFT_RIGHT),
                           (arm_w + 4 + (4 - leg_w - gap), 20))
    return _finish(canvas, size)


def render_cube(top_raw, left_raw, right_raw, size=IMAGE_SIZE, tint=""):
    """An isometric block from its top and two side textures, lit from above."""
    Image = _pil()
    s = 64  # face edge in working pixels
    a = round(s * 0.866)
    canvas = Image.new("RGBA", (2 * a, 2 * s), (0, 0, 0, 0))

    def face(raw, origin, e1, e2, shade):
        tex = _first_frame(Image.open(io.BytesIO(raw)).convert("RGBA"))
        if tint:
            tex = _tint(tex, tint)
        tex = tex.resize((s, s), Image.NEAREST)
        if shade < 1:
            r, g, b, al = tex.split()
            r, g, b = (c.point(lambda v: int(v * shade)) for c in (r, g, b))
            tex = Image.merge("RGBA", (r, g, b, al))
        # forward map: p = origin + u*e1 + v*e2 (u, v in texture pixels)
        (ax, ay), (bx, by) = e1, e2
        det = ax * by - bx * ay
        ia, ib, ic, id_ = by / det, -bx / det, -ay / det, ax / det
        ox, oy = origin
        coeffs = (ia, ib, -(ia * ox + ib * oy), ic, id_, -(ic * ox + id_ * oy))
        layer = tex.transform(canvas.size, Image.AFFINE, coeffs, Image.NEAREST,
                              fillcolor=(0, 0, 0, 0))
        canvas.alpha_composite(layer)

    k = 1 / s
    face(left_raw, (0, s / 2), (a * k, 0.5), (0, 1), 0.78)
    face(right_raw, (a, s), (a * k, -0.5), (0, 1), 0.6)
    face(top_raw, (a, 0), (a * k, 0.5), (-a * k, 0.5), 1.0)
    return _finish(canvas, size)


def _tint(img, tint):
    tint = tint.lstrip("#")
    rgb = tuple(int(tint[i:i + 2], 16) for i in (0, 2, 4))
    r, g, b, a = img.split()
    r, g, b = (c.point(lambda v, m=m: v * m // 255) for c, m in zip((r, g, b), rgb))
    return img.__class__.merge("RGBA", (r, g, b, a))


def cube_faces(z, names, block):
    """(top, left, right) texture paths if block/<block> is a full cube model."""
    import json

    textures, chain, model = {}, [], f"block/{block}"
    while model and len(chain) < 10:
        member = f"assets/minecraft/models/{model}.json"
        if member not in names:
            return None
        data = json.loads(z.read(member))
        chain.append(model)
        for k, v in (data.get("textures") or {}).items():
            textures.setdefault(k, v)
        model = (data.get("parent") or "").replace("minecraft:", "")
    if CUBE_PARENT not in chain:
        return None

    def resolve(ref, depth=0):
        while ref.startswith("#") and depth < 10:
            ref, depth = textures.get(ref[1:], ""), depth + 1
        return ref.replace("minecraft:", "")

    faces = [resolve(textures.get(f, "")) for f in ("up", "north", "east")]
    return faces if all(faces) else None


def extract_images(words, jar, out_dir):
    """Write a PNG per word that has a texture in the jar. Returns {english: path}.

    Full-cube blocks are drawn as 3D blocks from their block model; pigs, cows,
    sheep, chickens and wolves as 3D models (mob_render); zombies and skeletons
    as whole bodies; everything else uses its flat texture.
    """
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    found = {}
    with zipfile.ZipFile(jar) as z:
        names = set(z.namelist())

        def tex(path):
            member = f"assets/minecraft/textures/{path}.png"
            return z.read(member) if member in names else None

        for w in words:
            mob = mob_render.model_for(w.textures)
            if mob:
                for option in mob_render.SKINS[mob]:
                    raws = [tex(p) for p in option.split("+")]
                    if all(raws):
                        out = out_dir / w.image_name
                        out.write_bytes(mob_render.render_mob(mob, raws))
                        found[w.english] = out
                        break
                if w.english in found:
                    continue
            # a whole-body skin beats a spawn egg or a cropped face
            cands = sorted(w.textures, key=lambda t: t.partition("@")[0] not in BIPED_SKINS)
            for cand in cands:
                path_, _, region = cand.partition("@")
                raw = tex(path_)
                if raw is None:
                    continue
                png = None
                if path_ in BIPED_SKINS:
                    png = render_biped(raw, BIPED_SKINS[path_])
                elif path_.startswith("block/") and not region:
                    faces = cube_faces(z, names, path_.split("/", 1)[1])
                    raws = [tex(f) for f in faces] if faces else None
                    if raws and all(raws):
                        png = render_cube(*raws, tint=w.tint)
                if png is None:
                    crop = tuple(int(n) for n in region.split(",")) if region else None
                    png = render_texture(raw, w.tint, crop=crop)
                out = out_dir / w.image_name
                out.write_bytes(png)
                found[w.english] = out
                break
    return found


def find_audio(words, audio_dir):
    """Recordings named after each word (koinemc_<english>.mp3, .ogg, ...)."""
    found = {}
    audio_dir = Path(audio_dir)
    for w in words:
        for ext in AUDIO_EXTS:
            p = audio_dir / (w.slug + ext)
            if p.exists():
                found[w.english] = p
                break
    return found


TTS_VOICES = {
    # espeak-ng voices: grc reads with a reconstructed (Erasmian-like) classical
    # pronunciation; el reads with Modern Greek sounds, close to late Koine.
    "erasmian": "grc",
    "modern": "el",
}


def synthesize_audio(words, out_dir, style="erasmian", speed=120, skip=()):
    """Speak each word's Greek with espeak-ng, saved as small mp3s (needs
    espeak-ng; ffmpeg converts to mp3, else .wav is kept)."""
    import shutil
    import subprocess

    voice = TTS_VOICES[style]
    if not shutil.which("espeak-ng"):
        raise RuntimeError("espeak-ng is not installed")
    ffmpeg = shutil.which("ffmpeg")
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    found = {}
    for w in words:
        if w.english in skip:
            continue
        wav = out_dir / (w.slug + ".wav")
        subprocess.run(["espeak-ng", "-v", voice, "-s", str(speed), "-w", str(wav), w.greek],
                       check=True, capture_output=True)
        if ffmpeg:
            mp3 = wav.with_suffix(".mp3")
            subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-i", str(wav),
                            "-ac", "1", "-b:a", "48k", str(mp3)], check=True)
            wav.unlink()
            found[w.english] = mp3
        else:
            found[w.english] = wav
    return found


def write_decks(words, images, path, audio=None):
    """One .apkg holding a subdeck per unit, e.g. KoineMC::01 Blocks.

    audio: optional {english: sound file}, played on the back of each card.
    """
    audio = audio or {}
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
                    w.game if w.game and w.game != game_label(w.greek) else "",
                    f"[sound:{Path(audio[w.english]).name}]" if w.english in audio else ""],
            tags=tags, guid=genanki.guid_for("koinemc", w.id)))
    pkg = genanki.Package([decks[k] for k in sorted(decks)])
    pkg.media_files = [str(p) for p in images.values()] + [str(p) for p in audio.values()]
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    pkg.write_to_file(str(path))
    return len(words), len(images)
