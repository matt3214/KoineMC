import io
import re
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
          "--curriculum", str(ROOT / "res/curriculum/phase1.csv"), "--out", str(out)])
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


def test_picture_card_comes_first_and_english_is_quiet():
    assert "{{Image}}" in curriculum.PIC_FRONT and "{{English}}" not in curriculum.PIC_FRONT
    assert "{{Greek}}" in curriculum.PIC_BACK and "{{VerseGreek}}" in curriculum.PIC_BACK
    assert "text-transform:lowercase" in curriculum.CSS and "color:#8a847a" in curriculum.CSS


def test_every_verse_emphasises_the_word_in_both_languages():
    words = curriculum.load_curriculum(ROOT / "res/curriculum/phase1.csv", Overrides())
    with_verse = [w for w in words if w.verse_gr]
    assert len(with_verse) >= 45
    for w in with_verse:
        assert "<b>" in curriculum.emphasise(w.verse_gr, w.bold_gr.split()), w.english
        assert "<b>" in curriculum.emphasise(w.verse_en, w.bold_en.split("|"), True), w.english
        assert w.ref


def test_emphasise_whole_words_only_and_escapes():
    assert curriculum.emphasise("ἄρτος ἄρτοι <x>", ["ἄρτος"]) == "<b>ἄρτος</b> ἄρτοι &lt;x&gt;"
    assert curriculum.emphasise("the Morning Star", ["morning star"], True) == "the <b>Morning Star</b>"


def test_deck_words_are_the_game_words():
    """Every curriculum word is locked in-game exactly as the deck shows it."""
    from koine_study.overrides import apply_key_overrides, load_overrides
    ov = load_overrides(ROOT / "missing.csv", curriculum_dir=ROOT / "res/curriculum")
    words = curriculum.load_curriculum(ROOT / "res/curriculum/phase1.csv", ov)
    machine_output = {w.key: "whatever the model wrote" for w in words}
    in_game = apply_key_overrides(machine_output, ov)
    for w in words:
        assert w.key, w.english
        assert in_game[w.key] == w.game, w.english
        assert ov.term_lemma(w.english) == w.greek
    assert in_game["item.minecraft.iron_sword"] == "Μάχαιρα σιδηρᾶ"
    assert in_game["block.minecraft.stone"] == "Λίθος"


def test_game_labels_pass_the_koine_checker():
    koine_check = pytest.importorskip("koine_check")
    from koine_study.overrides import load_overrides
    ov = load_overrides(ROOT / "missing.csv", curriculum_dir=ROOT / "res/curriculum")
    for w in curriculum.load_curriculum(ROOT / "res/curriculum/phase1.csv", ov):
        hard = [i for i in koine_check.check(w.game) if i.code not in ("CHECK_WORD", "LATIN")]
        assert not hard, (w.english, w.game, hard)


def test_full_curriculum_spans_every_file_with_continuous_units():
    ov = Overrides()
    words = curriculum.load_curriculum(ROOT / "res/curriculum", ov)
    phase1 = curriculum.load_curriculum(ROOT / "res/curriculum/phase1.csv", ov)
    assert len(words) >= 500
    assert [w.english for w in words[:len(phase1)]] == [w.english for w in phase1]
    assert len({w.english.lower() for w in words}) == len(words)
    numbers = sorted({w.unit_no for w in words})
    assert numbers == list(range(1, len(numbers) + 1))
    assert len({w.unit for w in words}) == len(numbers)  # no unit name reused across files
    for w in words:
        text = re.sub(r"-\S+", "", w.greek + " " + w.genitive)  # ξύλινος, -η, -ον
        for word in GREEK_WORD_RE.findall(text):
            assert not missing_breathing(word), (w.english, word)


def test_all_curriculum_words_are_game_words_and_pass_checker():
    koine_check = pytest.importorskip("koine_check")
    from koine_study.overrides import apply_key_overrides, load_overrides
    ov = load_overrides(ROOT / "missing.csv", curriculum_dir=ROOT / "res/curriculum")
    words = curriculum.load_curriculum(ROOT / "res/curriculum", ov)
    in_game = apply_key_overrides({w.key: "model output" for w in words if w.key}, ov)
    for w in words:
        assert ov.term_lemma(w.english) == w.greek, w.english
        if w.key:
            assert in_game[w.key] == w.game, w.english
            hard = [i for i in koine_check.check(w.game) if i.code not in ("CHECK_WORD", "LATIN")]
            assert not hard, (w.english, w.game, hard)


def _model_jar(tmp_path):
    import json
    jar = tmp_path / "models.jar"
    m = "assets/minecraft/models/block/"
    t = "assets/minecraft/textures/"
    with zipfile.ZipFile(jar, "w") as z:
        z.writestr(m + "block.json", json.dumps({}))
        z.writestr(m + "cube.json", json.dumps({"parent": "block/block", "textures": {
            "particle": "#down"}}))
        z.writestr(m + "cube_all.json", json.dumps({"parent": "block/cube", "textures": {
            "up": "#all", "north": "#all", "east": "#all", "down": "#all"}}))
        z.writestr(m + "cube_column.json", json.dumps({"parent": "minecraft:block/cube", "textures": {
            "up": "#end", "north": "#side", "east": "#side"}}))
        z.writestr(m + "stone.json", json.dumps({"parent": "minecraft:block/cube_all",
                                                 "textures": {"all": "minecraft:block/stone"}}))
        z.writestr(m + "oak_log.json", json.dumps({"parent": "block/cube_column", "textures": {
            "end": "block/oak_log_top", "side": "block/oak_log"}}))
        z.writestr(m + "torch.json", json.dumps({"parent": "block/template_torch"}))
        z.writestr(m + "template_torch.json", json.dumps({}))
        for name, color in [("stone", (128, 128, 128, 255)), ("oak_log", (110, 80, 40, 255)),
                            ("oak_log_top", (180, 140, 90, 255)), ("torch", (250, 200, 0, 255))]:
            z.writestr(t + f"block/{name}.png", _png(16, 16, color))
        z.writestr(t + "entity/zombie/zombie.png", _png(64, 64, (60, 140, 60, 255)))
        z.writestr(t + "entity/skeleton/skeleton.png", _png(64, 32, (220, 220, 220, 255)))
        z.writestr(t + "item/zombie_spawn_egg.png", _png(16, 16))
    return jar


def test_cube_faces_follow_the_model_chain(tmp_path):
    jar = _model_jar(tmp_path)
    with zipfile.ZipFile(jar) as z:
        names = set(z.namelist())
        assert curriculum.cube_faces(z, names, "stone") == ["block/stone"] * 3
        assert curriculum.cube_faces(z, names, "oak_log") == [
            "block/oak_log_top", "block/oak_log", "block/oak_log"]
        assert curriculum.cube_faces(z, names, "torch") is None
        assert curriculum.cube_faces(z, names, "missing") is None


def test_blocks_render_as_cubes_and_zombies_as_bodies(tmp_path):
    jar = _model_jar(tmp_path)
    words = {w.english: w for w in curriculum.load_curriculum(
        ROOT / "res/curriculum/phase1.csv", Overrides())}
    picked = [words[k] for k in ("stone", "log", "torch", "zombie", "skeleton")]
    imgs = curriculum.extract_images(picked, jar, tmp_path / "img")
    assert set(imgs) == {"stone", "log", "torch", "zombie", "skeleton"}
    stone = Image.open(imgs["stone"])
    assert stone.getpixel((2, 2))[3] == 0                 # corner outside the cube
    top, left, right = (stone.getpixel(p)[:3] for p in ((80, 40), (40, 100), (120, 100)))
    assert top[0] > left[0] > right[0]                    # lit from above
    log = Image.open(imgs["log"])
    assert log.getpixel((80, 40))[:3] == (180, 140, 90)   # top shows the log end
    torch = Image.open(imgs["torch"])
    assert torch.getpixel((2, 2))[3] == 255               # flat texture, not a cube
    zombie = Image.open(imgs["zombie"])                    # body chosen over spawn egg
    assert zombie.getpixel((80, 80))[:3] == (60, 140, 60)
    assert zombie.getpixel((2, 80))[3] == 0                # padded: taller than wide


def test_text_critical_marks_are_stripped_from_verses():
    for w in curriculum.load_curriculum(ROOT / "res/curriculum", Overrides()):
        assert not curriculum.SIGLA_RE.search(w.verse_gr), w.english


def test_find_jar_prefers_newest_release_across_launchers(tmp_path, monkeypatch):
    v = tmp_path / ".minecraft/versions/1.21.4"
    v.mkdir(parents=True)
    (v / "1.21.4.jar").write_bytes(b"PK")
    mmc = tmp_path / "OneDrive/Documents/MultiMC/libraries/com/mojang/minecraft/1.21.11"
    mmc.mkdir(parents=True)
    (mmc / "minecraft-1.21.11-client.jar").write_bytes(b"PK")
    snap = tmp_path / ".minecraft/versions/25w05a"
    snap.mkdir()
    (snap / "25w05a.jar").write_bytes(b"PK")
    monkeypatch.setattr(Path, "home", lambda: tmp_path)
    monkeypatch.delenv("APPDATA", raising=False)
    assert curriculum.find_jar() == mmc / "minecraft-1.21.11-client.jar"


def test_mob_models_render_from_a_skin():
    from koine_study import mob_render
    skin = _png(64, 64, (230, 150, 150, 255))
    for name in mob_render.MODELS:
        layers = [skin, skin] if name == "sheep" else [skin]
        img = Image.open(io.BytesIO(mob_render.render_mob(name, layers, size=64)))
        assert img.size == (64, 64)
        assert img.getpixel((0, 0))[3] == 0          # transparent background
        assert img.getpixel((32, 32))[3] > 0          # a body in the middle
    assert mob_render.model_for(["item/pig_spawn_egg|x"]) is None
    assert mob_render.model_for(["item/pig_spawn_egg", "entity/pig/pig@8,8,8,8"]) == "pig"
    assert mob_render.model_for(["entity/chicken@3,3,4,6"]) == "chicken"
    assert mob_render.model_for(["item/horse_spawn_egg"]) == "horse"
    assert mob_render.model_for(["item/donkey_spawn_egg|entity/horse/donkey@0,20,7,5".split("|")[1]]) == "donkey"
    assert mob_render.model_for(["item/creeper_spawn_egg"]) is None


def test_audio_field_from_recordings_and_tts(tmp_path):
    import shutil
    words = curriculum.load_curriculum(ROOT / "res/curriculum/phase1.csv", Overrides())[:3]
    rec = tmp_path / "rec"
    rec.mkdir()
    (rec / (words[0].slug + ".mp3")).write_bytes(b"ID3")
    audio = curriculum.find_audio(words, rec)
    assert list(audio) == [words[0].english]
    if shutil.which("espeak-ng"):
        spoken = curriculum.synthesize_audio(words, tmp_path / "tts", "erasmian", skip=set(audio))
        assert set(spoken) == {w.english for w in words[1:]}
        audio.update(spoken)
    out = tmp_path / "a.apkg"
    curriculum.write_decks(words, {}, out, audio)
    with zipfile.ZipFile(out) as z:
        z.extract("collection.anki2", tmp_path)
        assert len([n for n in z.namelist() if n.isdigit()]) == len(audio)
    con = sqlite3.connect(tmp_path / "collection.anki2")
    flds = [f for (f,) in con.execute("select flds from notes")]
    con.close()
    assert any(f.endswith(f"[sound:{words[0].slug}.mp3]") for f in flds)
