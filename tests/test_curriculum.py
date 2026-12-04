import io
import sqlite3
import zipfile
from collections import Counter
from pathlib import Path

import pytest
from PIL import Image

from koine_study import curriculum
from koine_study.__main__ import main
from koine_study.common import missing_breathing, GREEK_WORD_RE
from koine_study.overrides import Overrides

ROOT = Path(__file__).parent.parent


def _png(w, h, color=(200, 200, 200, 255)):
    buf = io.BytesIO()
    Image.new("RGBA", (w, h), color).save(buf, format="PNG")
    return buf.getvalue()


@pytest.fixture
def fake_jar(tmp_path):
    jar = tmp_path / "1.21.11.jar"
    with zipfile.ZipFile(jar, "w") as z:
        z.writestr("assets/minecraft/textures/block/stone.png", _png(16, 16))
        z.writestr("assets/minecraft/textures/block/torch.png", _png(16, 64))  # animated strip
        z.writestr("assets/minecraft/textures/item/bread.png", _png(16, 16))
        z.writestr("assets/minecraft/textures/item/sheep_spawn_egg.png", _png(16, 16))
        z.writestr("assets/minecraft/textures/entity/pig/pig.png", _png(64, 64))  # 1.21.4 style
    return jar


def test_phase1_has_ten_per_unit_and_clean_greek():
    words = curriculum.load_curriculum(ROOT / "res/curriculum/phase1.csv", Overrides())
    counts = Counter(w.unit for w in words)
    assert list(counts) == ["Blocks", "Food", "Mobs", "Tools and armor", "Treasures"]
    assert set(counts.values()) == {10}
    assert len({w.english.lower() for w in words}) == len(words)
    for w in words:
        assert w.genitive and w.textures
        for word in GREEK_WORD_RE.findall(w.greek + " " + w.genitive):
            assert not missing_breathing(word), (w.english, word)


def test_locked_term_wins_in_curriculum():
    ov = Overrides(terms={"bread": ["ὁ ἄρτος ὁ ζῶν"]})
    words = {w.english: w for w in
             curriculum.load_curriculum(ROOT / "res/curriculum/phase1.csv", ov)}
    assert words["bread"].greek == "ὁ ἄρτος ὁ ζῶν" and words["bread"].locked


def test_render_texture_crops_animation_and_tints():
    out = Image.open(io.BytesIO(curriculum.render_texture(_png(16, 64), tint="#808080", size=32)))
    assert out.size == (32, 32)
    r, g, b, a = out.getpixel((0, 0))
    assert (r, g, b) == (100, 100, 100)


def test_decks_cli_with_jar(tmp_path, fake_jar):
    out = tmp_path / "units.apkg"
    main(["decks", "--jar", str(fake_jar), "--overrides", str(tmp_path / "none.csv"),
          "--out", str(out)])
    with zipfile.ZipFile(out) as z:
        z.extract("collection.anki2", tmp_path)
        media = [n for n in z.namelist() if n.isdigit()]
    assert len(media) == 5
    con = sqlite3.connect(tmp_path / "collection.anki2")
    notes = con.execute("select count(*) from notes").fetchone()[0]
    cards = con.execute("select count(*) from cards").fetchone()[0]
    decks = con.execute("select decks from col").fetchone()[0]
    con.close()
    assert notes == 50
    assert cards == 55  # one reading card each, plus a picture card for 5 with images
    assert "KoineMC::01 Blocks" in decks and "KoineMC::05 Treasures" in decks


def test_decks_cli_without_images(tmp_path):
    out = tmp_path / "units.apkg"
    main(["decks", "--no-images", "--overrides", str(tmp_path / "none.csv"), "--out", str(out)])
    assert out.exists()


def test_find_jar_picks_vanilla_version(tmp_path, monkeypatch):
    v = tmp_path / ".minecraft/versions/1.21.11"
    v.mkdir(parents=True)
    (v / "1.21.11.jar").write_bytes(b"PK")
    (v / "optifine-extra.jar").write_bytes(b"PK")
    snap = tmp_path / ".minecraft/versions/25w05a"   # json only, no jar
    snap.mkdir()
    (snap / "25w05a.json").write_text("{}")
    monkeypatch.setattr(Path, "home", lambda: tmp_path)
    monkeypatch.delenv("APPDATA", raising=False)
    assert curriculum.find_jar() == v / "1.21.11.jar"


def test_crop_pads_non_square_face():
    out = Image.open(io.BytesIO(curriculum.render_texture(_png(64, 32), crop=(3, 3, 4, 6), size=12)))
    assert out.size == (12, 12)
    assert out.getpixel((0, 6))[3] == 0      # transparent padding at the side
    assert out.getpixel((6, 6))[3] == 255
