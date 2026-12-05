import json
import zipfile

from bedrock_pack.__main__ import build_pack, map_from_java, read_lang, scope_of, write_lang
from koine_translate.placeholders import problems


def test_lang_roundtrip(tmp_path):
    p = tmp_path / "en_US.lang"
    p.write_text("## comment\ntile.stone.name=Stone\t#a note\ngameTip.x=A~LINEBREAK~B\n", encoding="utf-8")
    d = read_lang(p)
    assert d == {"tile.stone.name": "Stone", "gameTip.x": "A~LINEBREAK~B"}
    write_lang({"a": "x\ny"}, tmp_path / "o.lang")
    assert (tmp_path / "o.lang").read_text(encoding="utf-8") == "a=x~LINEBREAK~y\n"


def test_map_prefers_same_family():
    bedrock = {"tile.stone.name": "Stone", "gui.unique": "Something new"}
    java_en = {"block.minecraft.stone": "Stone", "stat.minecraft.stone_mined": "Stone"}
    java_grc = {"block.minecraft.stone": "Λίθος", "stat.minecraft.stone_mined": "Λίθοι"}
    mapped, todo, amb = map_from_java(bedrock, java_en, java_grc)
    assert mapped == {"tile.stone.name": "Λίθος"} and todo == {"gui.unique": "Something new"} and amb == 1


def test_bedrock_tokens_are_checked():
    assert problems("Press :_input_key.jump:~LINEBREAK~now", "Πίεσον ~LINEBREAK~νῦν", greek=False)
    assert problems("%1 joined", "εἰσῆλθεν", greek=False)
    assert not problems("%1 joined", "%1 εἰσῆλθεν", greek=False)


def test_scope():
    assert scope_of("store.title") == "menus" and scope_of("realmsCreateScreen.x") == "menus"
    assert scope_of("tile.stone.name") == "core" and scope_of("commands.kill.x") == "commands"


def test_build_pack(tmp_path):
    bedrock = {"a.b": "Stone", "c.d": "Hi %s", "e.f": "Left"}
    out = build_pack({"a.b": "Λίθος"}, {"c.d": "Χαῖρε"}, bedrock, tmp_path, ["en_US"], [1, 0, 0], [1, 21, 0], True)
    with zipfile.ZipFile(out) as z:
        names = set(z.namelist())
        assert {"manifest.json", "texts/en_US.lang", "texts/grc_GR.lang", "texts/languages.json"} <= names
        assert z.read("texts/en_US.lang").decode() == "a.b=Λίθος\n"  # broken %s line dropped
        assert "e.f=Left" in z.read("texts/grc_GR.lang").decode()
        assert json.loads(z.read("manifest.json"))["modules"][0]["type"] == "resources"
