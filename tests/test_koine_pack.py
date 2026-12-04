import io
import json
import zipfile

from resource_pack import koine_pack as kp


def make_jar(version, en_us, pack_version):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("version.json", json.dumps({"id": version, "pack_version": pack_version}))
        z.writestr(kp.LANG_PATH_IN_JAR, json.dumps(en_us))
    return buf.getvalue()


def run(tmp_path, *argv):
    base = ["--versions-dir", str(tmp_path / "v"),
            "--translations", str(tmp_path / "t/grc.json"),
            "--source", str(tmp_path / "t/grc.source.json")]
    kp.main(base + list(argv))


def test_resource_format_variants():
    assert kp.resource_format(15) == (15, 0)
    assert kp.resource_format({"resource": 46, "data": 61}) == (46, 0)
    assert kp.resource_format({"resource_major": 69, "resource_minor": 0}) == (69, 0)


def test_diff_finds_new_and_changed_only():
    en = {"a": "Stone", "b": "Dirt v2", "c": "New"}
    src = {"a": "Stone", "b": "Dirt", "gone": "Old"}
    tr = {"a": "λίθος", "b": "γῆ", "gone": "παλαιόν"}
    added, changed, removed = kp.compute_diff(en, src, tr)
    assert added == {"c": "New"}
    assert changed == {"b": "Dirt v2"}
    assert removed == ["gone"]


def test_placeholder_check():
    assert kp.placeholder_problem("Hi %s", "χαῖρε %s") is None
    assert kp.placeholder_problem("%1$s and %2$s", "%2$s καὶ %1$s") is None
    assert kp.placeholder_problem("Hi %s", "χαῖρε") is not None


def test_mcmeta_old_and_new_formats():
    new = kp.pack_mcmeta(69, 0, "1.21.10")
    assert new["pack"]["min_format"] == [69, 0] and "pack_format" not in new["pack"]
    old = kp.pack_mcmeta(46, 0, "1.21.4")
    assert old["pack"]["pack_format"] == 46
    assert new["language"]["grc"]["name"]


def test_full_cycle_across_versions(tmp_path):
    # Version 1: translate everything.
    jar1 = tmp_path / "v1.jar"
    jar1.write_bytes(make_jar("1.0", {"a": "Stone", "b": "Hello %s"}, {"resource_major": 69, "resource_minor": 0}))
    run(tmp_path, "fetch", "--jar", str(jar1))
    todo = tmp_path / "todo.json"
    run(tmp_path, "diff", "--version", "1.0", "--out", str(todo))
    assert json.loads(todo.read_text(encoding="utf-8")) == {"a": "Stone", "b": "Hello %s"}
    tr = tmp_path / "todo.grc.json"
    tr.write_text(json.dumps({"a": "λίθος", "b": "χαῖρε"}))  # b drops %s -> rejected
    run(tmp_path, "merge", "--todo", str(todo), "--translated", str(tr))
    assert json.loads((tmp_path / "t/grc.json").read_text(encoding="utf-8")) == {"a": "λίθος"}

    # Version 2: 'a' unchanged, 'c' new, 'b' still untranslated.
    jar2 = tmp_path / "v2.jar"
    jar2.write_bytes(make_jar("2.0", {"a": "Stone", "b": "Hello %s", "c": "Dirt"}, {"resource_major": 70, "resource_minor": 1}))
    run(tmp_path, "fetch", "--jar", str(jar2))
    run(tmp_path, "diff", "--version", "2.0", "--out", str(todo))
    assert json.loads(todo.read_text(encoding="utf-8")) == {"b": "Hello %s", "c": "Dirt"}
    tr.write_text(json.dumps({"b": "χαῖρε %s", "c": "γῆ"}))
    run(tmp_path, "merge", "--todo", str(todo), "--translated", str(tr))

    run(tmp_path, "build", "--version", "2.0", "--out", str(tmp_path / "dist"))
    with zipfile.ZipFile(tmp_path / "dist/KoineMC-2.0.zip") as z:
        assert sorted(z.namelist()) == ["assets/koinemc/font/LICENSE-koinemc-sans.txt",
                                        "assets/koinemc/font/koinemc-sans.ttf",
                                        "assets/minecraft/font/default.json",
                                        "assets/minecraft/lang/grc.json", "pack.mcmeta"]
        font = json.loads(z.read("assets/minecraft/font/default.json"))
        assert font["providers"][1]["type"] == "ttf"
        meta = json.loads(z.read("pack.mcmeta"))
        lang = json.loads(z.read("assets/minecraft/lang/grc.json"))
    assert meta["pack"]["min_format"] == [70, 1]
    assert lang == {"a": "λίθος", "b": "χαῖρε %s", "c": "γῆ"}


def test_build_skips_stale_translation(tmp_path):
    en = {"a": "Stone (new wording)"}
    lang, stale = kp.build_lang(en, {"a": "Stone"}, {"a": "λίθος"})
    assert lang == {} and stale == 1


def test_build_without_font(tmp_path):
    jar = tmp_path / "v.jar"
    jar.write_bytes(make_jar("1.0", {"a": "Stone"}, {"resource_major": 69, "resource_minor": 0}))
    run(tmp_path, "fetch", "--jar", str(jar))
    run(tmp_path, "build", "--version", "1.0", "--out", str(tmp_path / "dist"), "--no-font")
    with zipfile.ZipFile(tmp_path / "dist/KoineMC-1.0.zip") as z:
        assert sorted(z.namelist()) == ["assets/minecraft/lang/grc.json", "pack.mcmeta"]


def test_build_with_pixel_font(tmp_path):
    jar = tmp_path / "v.jar"
    jar.write_bytes(make_jar("1.0", {"a": "Stone"}, {"resource_major": 69, "resource_minor": 0}))
    run(tmp_path, "fetch", "--jar", str(jar))
    run(tmp_path, "build", "--version", "1.0", "--out", str(tmp_path / "dist"), "--font", "pixel")
    with zipfile.ZipFile(tmp_path / "dist/KoineMC-1.0.zip") as z:
        assert "assets/koinemc/textures/font/greek2x.png" in z.namelist()
        assert "assets/koinemc/font/koinemc-sans.ttf" not in z.namelist()
