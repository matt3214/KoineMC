"""Build the KoineMC double-resolution Greek font (standard library only).

Minecraft's vanilla font draws plain Greek letters from an 8px sheet but every
letter with a breathing or accent from a cramped 12px sheet with 1px marks,
which is why polytonic text looks muddy in game. This module draws all of
Greek (U+0370-03FF) and Greek Extended (U+1F00-1FFF) at twice the vanilla
resolution and writes a bitmap font provider that goes in front of the
vanilla font.

    python -m resource_pack.greek_font.build --out dist/font-test

writes greek2x.png and greek2x.json (the provider) into --out.
koine_pack's `build` command calls `add_to_pack()` directly.
"""
from __future__ import annotations

import argparse
import json
import struct
import unicodedata
import zlib
from pathlib import Path

from .glyphs import GLYPHS, MARKS

CELL_W, CELL_H = 32, 24       # texels per sheet cell (wide enough for Ὧ-style capitals)
HEIGHT, ASCENT = 12, 10       # GUI pixels: 24 texel rows -> 12 px, so 1 texel = 0.5 px
BASELINE = 20
CAP_TOP = 6
MARK_BOTTOM = 8               # lowest row of marks above a lowercase letter
COLS = 16

TEXTURE_ID = "koinemc:font/greek2x.png"
TEXTURE_PATH = "assets/koinemc/textures/font/greek2x.png"

COMBINING = {
    "̓": "psili", "̔": "dasia", "́": "oxia", "̀": "varia",
    "͂": "peri", "̈": "dial", "̄": "macron", "̆": "breve",
    "ͅ": "ypo",
}


# ----------------------------------------------------------------- glyph sets

class Glyph:
    """A set of ink texels (x, y) in cell coordinates."""

    def __init__(self, pix=()):
        self.pix = set(pix)

    @classmethod
    def from_rows(cls, rows, x0=0, y0=0):
        return cls((x0 + x, y0 + y) for y, r in enumerate(rows) for x, c in enumerate(r) if c == "#")

    def bbox(self):
        xs = [p[0] for p in self.pix]
        ys = [p[1] for p in self.pix]
        return min(xs), min(ys), max(xs), max(ys)

    def shift(self, dx, dy):
        return Glyph((x + dx, y + dy) for x, y in self.pix)

    def __or__(self, other):
        return Glyph(self.pix | other.pix)

    @property
    def width(self):
        return self.bbox()[2] + 1 if self.pix else 0


BASES = {ch: Glyph.from_rows(rows, 0, top) for ch, (top, rows) in GLYPHS.items()}


def mark(name):
    rows = MARKS[name]
    return Glyph.from_rows(rows), len(rows[0]), len(rows)


def side_by_side(names, gap=2):
    """Marks next to each other, bottom-aligned on row 0 (they extend upwards)."""
    out, x = Glyph(), 0
    for name in names:
        g, w, h = mark(name)
        out = out | g.shift(x, 1 - h)
        x += w + gap
    return out


def place_above(top, bottom, gap=1):
    """Move `top` so it sits centred above `bottom`."""
    tx0, _, tx1, ty1 = top.bbox()
    bx0, by0, bx1, _ = bottom.bbox()
    return top.shift((bx0 + bx1) // 2 - (tx0 + tx1) // 2, by0 - gap - 1 - ty1)


def cluster(names):
    """Arrange a letter's marks (bottom row = 0) the way polytonic type does."""
    breathing = [n for n in names if n in ("psili", "dasia")]
    accent = [n for n in names if n in ("oxia", "varia")]
    extra = [n for n in names if n in ("macron", "breve")]
    if "dial" in names:
        g = side_by_side(["dial"])
        if accent or "peri" in names:
            g = g | place_above(side_by_side(accent or ["peri"]), g)
        return g
    g = side_by_side(breathing + accent) if breathing or accent else Glyph()
    if "peri" in names:            # circumflex goes above the breathing
        p = side_by_side(["peri"])
        g = place_above(p, g) | g if g.pix else p
    if extra:
        e = side_by_side(extra)
        g = place_above(e, g) | g if g.pix else e
    return g


def compose(ch):
    """Return the glyph for `ch`, building accented letters from their parts."""
    if ch in BASES:
        return BASES[ch]
    decomposed = unicodedata.normalize("NFD", ch)
    base = decomposed[0]
    names = [COMBINING.get(m) for m in decomposed[1:]]
    if base not in BASES or not names or None in names:
        return None
    subscript = "ypo" in names
    names = [n for n in names if n != "ypo"]
    letter = BASES[base]
    g = letter
    if names:
        cl = cluster(names)
        cx0, cy0, cx1, cy1 = cl.bbox()
        bx0, _, bx1, _ = letter.bbox()
        if base.isupper() and set(names) <= {"macron", "breve"}:
            dx = round((bx0 + bx1 + 1) / 2 - (cx1 - cx0 + 1) / 2) - cx0
            g = cl.shift(dx, CAP_TOP - 2 - cy1) | letter
        elif base.isupper():
            # breathings and accents stand to the left of a capital
            cl = cl.shift(-cx0, CAP_TOP - cy0)
            g = cl | letter.shift(cx1 - cx0 + 3, 0)
        else:
            dx = round((bx0 + bx1 + 1) / 2 - (cx1 - cx0 + 1) / 2) - cx0
            g = cl.shift(dx, MARK_BOTTOM) | letter
    if subscript:
        if base.isupper():         # prosgegrammeni: a small iota after the capital
            g = g | BASES["ι"].shift(g.width + 2, 0)
        else:
            sub, w, _ = mark("ypo")
            bx0, _, bx1, _ = letter.bbox()
            g = g | sub.shift((bx0 + bx1 + 1) // 2 - w // 2, BASELINE + 1)
    return g.shift(-g.bbox()[0], 0)


def spacing_marks():
    """Stand-alone accent characters (koronis, spacing breathings, tonos, ...)."""
    table = {
        "᾽": ["psili"], "᾿": ["psili"], "῾": ["dasia"],
        "῀": ["peri"], "῁": ["dial", "peri"],
        "῍": ["psili", "varia"], "῎": ["psili", "oxia"], "῏": ["psili", "peri"],
        "῝": ["dasia", "varia"], "῞": ["dasia", "oxia"], "῟": ["dasia", "peri"],
        "῭": ["dial", "varia"], "΅": ["dial", "oxia"], "`": ["varia"],
        "´": ["oxia"], "΄": ["oxia"], "΅": ["dial", "oxia"], "ʹ": ["oxia"],
    }
    out = {}
    for ch, names in table.items():
        cl = cluster(names)
        x0, _, _, y1 = cl.bbox()
        out[ch] = cl.shift(-x0, MARK_BOTTOM - y1 + 1)
    out["·"] = Glyph({(0, 12), (1, 12), (0, 13), (1, 13)})   # ano teleia
    out["ι"] = BASES["ι"]                                      # prosgegrammeni
    return out


def all_glyphs():
    chars = {}
    for cp in list(range(0x0370, 0x0400)) + list(range(0x1F00, 0x2000)):
        ch = chr(cp)
        if unicodedata.category(ch) == "Cn":
            continue
        g = compose(ch)
        if g is not None and g.pix:
            chars[ch] = g
    chars.update(spacing_marks())
    return chars


# ------------------------------------------------------------------ output

def png_bytes(width, height, ink):
    """Encode a white-on-transparent RGBA PNG from a set of (x, y) texels."""
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            raw += b"\xff\xff\xff\xff" if (x, y) in ink else b"\x00\x00\x00\x00"

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b""))


def build_font():
    """Return (png bytes, bitmap provider dict)."""
    chars = all_glyphs()
    order = sorted(chars, key=ord)
    rows = (len(order) + COLS - 1) // COLS
    ink, lines = set(), []
    for i, ch in enumerate(order):
        cx, cy = (i % COLS) * CELL_W, (i // COLS) * CELL_H
        for x, y in chars[ch].pix:
            if not (0 <= x < CELL_W and 0 <= y < CELL_H):
                raise ValueError(f"glyph {ch!r} (U+{ord(ch):04X}) does not fit its cell")
            ink.add((cx + x, cy + y))
    for r in range(rows):
        line = "".join(order[r * COLS:(r + 1) * COLS])
        lines.append(line + "\u0000" * (COLS - len(line)))
    provider = {
        "type": "bitmap", "file": TEXTURE_ID, "height": HEIGHT, "ascent": ASCENT,
        "chars": lines,
        # keep the "Force Unicode Font" option working
        "filter": {"uniform": False},
    }
    return png_bytes(COLS * CELL_W, rows * CELL_H, ink), provider


def default_font_json(provider):
    """assets/minecraft/font/default.json: the Greek font first, vanilla after."""
    return {"providers": [
        {"type": "reference", "id": "minecraft:include/space"},
        provider,
        {"type": "reference", "id": "minecraft:include/default", "filter": {"uniform": False}},
        {"type": "reference", "id": "minecraft:include/unifont"},
    ]}


def add_to_pack(pack_dir: Path) -> int:
    """Write the font texture and default.json into a pack folder. Returns glyph count."""
    png, provider = build_font()
    tex = pack_dir / TEXTURE_PATH
    tex.parent.mkdir(parents=True, exist_ok=True)
    tex.write_bytes(png)
    font_json = pack_dir / "assets" / "minecraft" / "font" / "default.json"
    font_json.parent.mkdir(parents=True, exist_ok=True)
    font_json.write_text(json.dumps(default_font_json(provider), ensure_ascii=False, indent=1) + "\n",
                         encoding="utf-8")
    return sum(len(line.replace("\u0000", "")) for line in provider["chars"])


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--out", default="dist/greek-font")
    args = p.parse_args(argv)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    png, provider = build_font()
    (out / "greek2x.png").write_bytes(png)
    (out / "greek2x.json").write_text(json.dumps(provider, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    n = sum(len(line.replace("\u0000", "")) for line in provider["chars"])
    print(f"{n} glyphs -> {out}/greek2x.png, {out}/greek2x.json")


if __name__ == "__main__":
    main()
