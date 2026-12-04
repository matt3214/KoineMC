"""Render the vanilla, KoineMC Sans and pixel fonts side by side (needs Pillow).

    python -m resource_pack.greek_font.preview --jar ~/.minecraft/versions/1.21.4/1.21.4.jar \
        --scale 4 --out dist/font-preview.png

The vanilla font images are read from your own client jar and are only used to
draw the comparison; nothing from the jar is written into the repository.
This is an approximation of Minecraft's text renderer (glyph advance, shadow,
nearest-neighbour scaling), close enough to judge legibility.
"""
from __future__ import annotations

import argparse
import io
import json
import zipfile

from PIL import Image, ImageDraw, ImageFont

from . import ttf
from .build import build_font

SAMPLES = [
    ("Ἄμη ξυλίνη", (255, 255, 255)),
    ("Ὅταν ᾖ ἐν τῇ κυρίᾳ χειρί:", (170, 170, 170)),
    (" 2 Βλάβη ἐκ τοῦ πατάσσειν", (0, 170, 0)),
    ("Ἀπέθανες!", (255, 255, 255)),
    ("Κτῆσαι σίδηρον", (255, 255, 85)),
    ("Χώνευσον πλινθίον σιδηροῦν", (255, 255, 255)),
    ("Ἔξελθε ἐκ τοῦ παιγνίου", (224, 224, 224)),
    ("ἅγιος ὁδός, ῥῆμα, ᾠδή· Ὧδε ᾯ ΐ", (255, 255, 255)),
]


class Bitmap:
    def __init__(self, image, chars, height=8, ascent=7):
        im = image.convert("RGBA")
        self.cw, self.ch = im.width // len(chars[0]), im.height // len(chars)
        self.k, self.ascent = height / self.ch, ascent
        a = im.load()
        self.glyphs = {}
        for r, line in enumerate(chars):
            for c, char in enumerate(line):
                if char in ("\u0000", " "):
                    continue
                pix = [(x, y) for y in range(self.ch) for x in range(self.cw)
                       if a[c * self.cw + x, r * self.ch + y][3]]
                self.glyphs[char] = (pix, max((p[0] for p in pix), default=-1) + 1)

    def draw(self, d, char, x, y, s, color):
        pix, w = self.glyphs[char]
        top, k = y + 7 - self.ascent, self.k
        for px, py in pix:
            x0, x1 = int((x + px * k) * s), int((x + (px + 1) * k) * s)
            y0, y1 = int((top + py * k) * s), int((top + (py + 1) * k) * s)
            if x1 > x0 and y1 > y0:
                d.rectangle([x0, y0, x1 - 1, y1 - 1], fill=color)
        return int(0.5 + w * k) + 1


class TTF:
    """Rough stand-in for Minecraft's ttf provider (anti-aliased, size in GUI px)."""

    def __init__(self, path, size, shift):
        self.path, self.size, self.shift, self.cache = path, size, shift, {}
        self.glyphs = {chr(c) for a, b in ttf.SUBSET_RANGES for c in range(a, b + 1)}

    def draw(self, d, char, x, y, s, color):
        f = self.cache.get(s) or self.cache.setdefault(s, ImageFont.truetype(self.path, int(self.size * s)))
        d.text(((x + self.shift[0]) * s, (y + 7 + self.shift[1]) * s - f.getmetrics()[0]),
               char, font=f, fill=color)
        return f.getlength(char) / s


def draw_text(d, providers, text, x, y, s, rgb):
    for dx, col in ((1, tuple((v & 0xFC) >> 2 for v in rgb)), (0, rgb)):
        cx = x
        for c in text:
            if c == " ":
                cx += 4
                continue
            p = next((p for p in providers if c in p.glyphs), None)
            cx += p.draw(d, c, cx + dx, y + dx, s, col) if p else 6


def vanilla_providers(jar):
    with zipfile.ZipFile(jar) as z:
        spec = json.loads(z.read("assets/minecraft/font/include/default.json"))
        out = []
        for p in spec["providers"]:
            if p.get("type") != "bitmap":
                continue
            ns, path = p["file"].split(":")
            img = Image.open(io.BytesIO(z.read(f"assets/{ns}/textures/{path}")))
            out.append(Bitmap(img, p["chars"], p.get("height", 8), p["ascent"]))
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--jar", required=True, help="a Minecraft client jar (for the vanilla font)")
    ap.add_argument("--scale", type=int, default=4, help="GUI scale to imitate (2 or 4 look best)")
    ap.add_argument("--out", default="dist/font-preview.png")
    args = ap.parse_args(argv)
    vanilla = vanilla_providers(args.jar)
    png, prov = build_font()
    greek = Bitmap(Image.open(io.BytesIO(png)), prov["chars"], prov["height"], prov["ascent"])
    t = ttf.PROVIDER
    smooth = TTF(str(ttf.FONT_FILE), t["size"], t["shift"])
    columns = [("vanilla", vanilla), ("KoineMC Sans (default)", [smooth] + vanilla),
               ("double-res pixel (--font pixel)", [greek] + vanilla)]
    s, line = args.scale, 12
    h = (len(SAMPLES) * line + 8) * s
    img = Image.new("RGB", (len(columns) * 190 * s, h + 14 * s), (40, 40, 52))
    d = ImageDraw.Draw(img)
    label = ImageFont.load_default(size=8 * s)
    for col, (name, _) in enumerate(columns):
        d.text(((col * 190 + 4) * s, 2 * s), name, font=label, fill=(240, 220, 120))
    for col, (_, providers) in enumerate(columns):
        for i, (text, rgb) in enumerate(SAMPLES):
            draw_text(d, providers, text, col * 190 + 4, 18 + i * line, s, rgb)
    img.save(args.out)
    print(f"wrote {args.out}")


if __name__ == "__main__":
    main()
