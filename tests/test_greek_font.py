import json
import struct
import unicodedata
import zlib

from resource_pack.greek_font import build as gf


def decode_png(data):
    """Tiny decoder for the RGBA, filter-0 PNGs that gf.png_bytes writes."""
    assert data[:8] == b"\x89PNG\r\n\x1a\n"
    pos, idat, w = 8, b"", 0
    while pos < len(data):
        n, kind = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + n]
        if kind == b"IHDR":
            w, h = struct.unpack(">II", body[:8])
        elif kind == b"IDAT":
            idat += body
        pos += 12 + n
    raw = zlib.decompress(idat)
    stride = 1 + 4 * w
    return w, h, {(x, y) for y in range(h) for x in range(w) if raw[y * stride + 1 + 4 * x + 3]}


def test_covers_all_polytonic_letters():
    chars = gf.all_glyphs()
    for cp in range(0x1F00, 0x2000):
        ch = chr(cp)
        if unicodedata.category(ch) in ("Ll", "Lu", "Lt"):
            assert ch in chars, f"missing U+{cp:04X} {unicodedata.name(ch)}"
    for ch in "αβγδεζηθικλμνξοπρσςτυφχψωΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡΣΤΥΦΧΨΩάέήίόύώϊϋΐΰ᾽·":
        assert ch in chars


def test_glyphs_are_drawn_to_the_grid():
    for ch, (top, rows) in gf.GLYPHS.items():
        assert set("".join(rows)) <= {"#", "."}, ch
        assert top + len(rows) <= gf.CELL_H, ch
        assert max(len(r) for r in rows) <= gf.CELL_W, ch
        # letters sit on the baseline (descenders may go below it)
        assert top + len(rows) >= gf.BASELINE, ch


def test_marks_sit_above_lowercase_and_left_of_capitals():
    eta, eta_rough_acute = gf.compose("η"), gf.compose("ἥ")
    assert eta_rough_acute.pix > eta.pix                      # same letter, plus marks
    marks = eta_rough_acute.pix - eta.pix
    assert max(y for _, y in marks) < min(y for _, y in eta.pix)
    cap = gf.compose("Ἥ")
    assert cap.width > gf.compose("Η").width                    # breathing stands to the left
    assert min(x for x, y in cap.pix if y == gf.CAP_TOP + 13) > 0
    sub = gf.compose("ᾳ").pix - gf.compose("α").pix             # iota subscript below baseline
    assert sub and min(y for _, y in sub) > gf.BASELINE


def test_font_sheet_and_provider_agree():
    png, provider = gf.build_font()
    w, h, ink = decode_png(png)
    rows = provider["chars"]
    assert w == gf.COLS * gf.CELL_W and h == len(rows) * gf.CELL_H
    assert all(len(r) == gf.COLS for r in rows)
    assert provider["height"] == 12 and provider["ascent"] == 10
    # every listed character has ink in its cell
    for r, line in enumerate(rows):
        for c, ch in enumerate(line):
            if ch != "\u0000":
                assert any((c * gf.CELL_W + x, r * gf.CELL_H + y) in ink
                           for x in range(gf.CELL_W) for y in range(gf.CELL_H)), ch


def test_add_to_pack_puts_greek_ahead_of_vanilla(tmp_path):
    n = gf.add_to_pack(tmp_path)
    assert n > 300
    assert (tmp_path / gf.TEXTURE_PATH).exists()
    font = json.loads((tmp_path / "assets/minecraft/font/default.json").read_text(encoding="utf-8"))
    kinds = [p.get("id", p.get("file")) for p in font["providers"]]
    assert kinds == ["minecraft:include/space", gf.TEXTURE_ID,
                     "minecraft:include/default", "minecraft:include/unifont"]


def test_ttf_font_is_renamed_subset_with_greek():
    from resource_pack.greek_font import ttf
    data = ttf.FONT_FILE.read_bytes()
    assert data[:4] in (b"\x00\x01\x00\x00", b"true")
    assert "Arev" in ttf.LICENSE_FILE.read_text(encoding="utf-8")
    try:
        from fontTools.ttLib import TTFont
    except ImportError:
        return
    font = TTFont(ttf.FONT_FILE)
    cmap = font.getBestCmap()
    for ch in "ἀπέθανες ᾯ ῷ ΐ Χώνευσον Az09":
        assert ch == " " or ord(ch) in cmap, ch
    family = font["name"].getDebugName(1)
    assert family == "KoineMC Sans" and "Vera" not in family


def test_bold_face_is_its_own_font(tmp_path):
    from fontTools.ttLib import TTFont
    from resource_pack.greek_font import ttf
    font = TTFont(ttf.BOLD_FILE)
    names = {r.nameID: r.toUnicode() for r in font["name"].names}
    assert names[4] == "KoineMC Sans Bold" and "DejaVu" not in names[4]
    assert ord("ἄ") in font.getBestCmap()
    ttf.add_to_pack(tmp_path)
    bold = json.loads((tmp_path / ttf.BOLD_FONT_JSON).read_text(encoding="utf-8"))
    assert any(p.get("file") == ttf.BOLD_ID for p in bold["providers"])
    assert (tmp_path / ttf.BOLD_PATH).exists()
    for rel in ttf.SIZED_FONTS:
        assert (tmp_path / rel).exists()
