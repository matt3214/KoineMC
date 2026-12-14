"""Smooth TrueType font for the KoineMC pack (the default font).

The pack ships res/font/koinemc-sans.ttf, a renamed subset of DejaVu Sans
(Latin, Greek, Greek Extended, punctuation), and points Minecraft's default
font at it. Characters the subset lacks fall back to the vanilla font.

To remake the subset (needs fontTools):

    python -m resource_pack.greek_font.ttf subset /usr/share/fonts/truetype/dejavu/DejaVuSans.ttf
    python -m resource_pack.greek_font.ttf subset --bold /usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf

The bold face is a separate font, koinemc:bold. Minecraft fakes bold by drawing
each glyph twice a pixel apart, which doubles Greek accents, so text that wants
bold (titles in the Koine Games mod) asks for this font instead.
"""
from __future__ import annotations

import argparse
import json
import shutil
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FONT_FILE = ROOT / "res" / "font" / "koinemc-sans.ttf"
LICENSE_FILE = ROOT / "res" / "font" / "LICENSE-koinemc-sans.txt"
BOLD_FILE = ROOT / "res" / "font" / "koinemc-sans-bold.ttf"

FONT_ID = "koinemc:koinemc-sans.ttf"            # -> assets/koinemc/font/koinemc-sans.ttf
FONT_PATH = "assets/koinemc/font/koinemc-sans.ttf"
LICENSE_PATH = "assets/koinemc/font/LICENSE-koinemc-sans.txt"
BOLD_ID = "koinemc:koinemc-sans-bold.ttf"
BOLD_PATH = "assets/koinemc/font/koinemc-sans-bold.ttf"
BOLD_FONT_JSON = "assets/koinemc/font/bold.json"   # font id koinemc:bold

# Size in GUI pixels; oversample sets texture detail (6 keeps it sharp up to GUI scale 6).
# shift nudges glyphs down half a pixel so the baseline matches vanilla text.
PROVIDER = {
    "type": "ttf",
    "file": FONT_ID,
    "size": 9.5,
    "oversample": 6.0,
    "shift": [0, 0.5],
    "filter": {"uniform": False},
}

SUBSET_RANGES = [(0x20, 0x7E), (0xA0, 0x17F), (0x370, 0x3FF), (0x1F00, 0x1FFF),
                 (0x2000, 0x206F), (0x20AC, 0x20AC), (0x2122, 0x2122), (0x2190, 0x2193)]


def default_font_json(provider=PROVIDER):
    return {"providers": [
        {"type": "reference", "id": "minecraft:include/space"},
        provider,
        {"type": "reference", "id": "minecraft:include/default", "filter": {"uniform": False}},
        {"type": "reference", "id": "minecraft:include/unifont"},
    ]}


# Bold is drawn large (titles, countdown), so it gets a finer texture than the default font.
BOLD_PROVIDER = dict(PROVIDER, file=BOLD_ID, oversample=16.0)

# Smaller faces for titles. Minecraft draws titles 4x and subtitles 2x with no size control,
# so a long title asks for one of these instead (font id -> provider). Oversample 16 keeps
# edges smooth at 4x title scale on GUI scale 4; lower values look jagged when blown up.
SIZED_FONTS = {
    "assets/koinemc/font/title.json": dict(BOLD_PROVIDER, size=6.0, oversample=16.0, shift=[0, 0.5]),
    "assets/koinemc/font/small.json": dict(PROVIDER, size=5.5, oversample=16.0, shift=[0, 0.5]),
}


def add_to_pack(pack_dir: Path) -> str:
    """Copy the font and its licence into a pack folder and write default.json."""
    for src, rel in ((FONT_FILE, FONT_PATH), (BOLD_FILE, BOLD_PATH), (LICENSE_FILE, LICENSE_PATH)):
        dst = pack_dir / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dst)
    font_json = pack_dir / "assets" / "minecraft" / "font" / "default.json"
    font_json.parent.mkdir(parents=True, exist_ok=True)
    font_json.write_text(json.dumps(default_font_json(), indent=1) + "\n", encoding="utf-8")
    bold_json = pack_dir / BOLD_FONT_JSON
    bold_json.write_text(json.dumps(default_font_json(BOLD_PROVIDER), indent=1) + "\n", encoding="utf-8")
    for rel, provider in SIZED_FONTS.items():
        (pack_dir / rel).write_text(json.dumps(default_font_json(provider), indent=1) + "\n", encoding="utf-8")
    return f"smooth TTF font (KoineMC Sans, size {PROVIDER['size']}, bold as koinemc:bold)"


def make_subset(src: str, out: Path = FONT_FILE, bold: bool = False) -> None:
    from fontTools import subset
    from fontTools.ttLib import TTFont

    opts = subset.Options()
    opts.name_IDs, opts.name_languages, opts.layout_features = ["*"], ["*"], ["*"]
    font = TTFont(src)
    sub = subset.Subsetter(opts)
    sub.populate(unicodes=[c for a, b in SUBSET_RANGES for c in range(a, b + 1)])
    sub.subset(font)
    # The Bitstream Vera and Arev licences require a modified font to be renamed.
    if bold:
        names = {1: "KoineMC Sans", 2: "Bold", 3: "KoineMC Sans Bold", 4: "KoineMC Sans Bold",
                 6: "KoineMCSans-Bold", 16: "KoineMC Sans", 17: "Bold"}
    else:
        names = {1: "KoineMC Sans", 3: "KoineMC Sans Regular", 4: "KoineMC Sans",
                 6: "KoineMCSans", 16: "KoineMC Sans"}
    for rec in font["name"].names:
        if rec.nameID in names:
            rec.string = names[rec.nameID]
    font.save(out)
    print(f"wrote {out}")


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("subset", help="remake res/font/koinemc-sans.ttf from DejaVuSans.ttf")
    s.add_argument("source")
    s.add_argument("--bold", action="store_true", help="write the bold face (koinemc-sans-bold.ttf)")
    args = p.parse_args(argv)
    make_subset(args.source, BOLD_FILE if args.bold else FONT_FILE, args.bold)


if __name__ == "__main__":
    main()
