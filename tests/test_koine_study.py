import csv
import sqlite3
import zipfile
from pathlib import Path

import pytest

from koine_study import anki_export, review_sheet
from koine_study.__main__ import main
from koine_study.common import load_glossary, load_lang, missing_breathing, placeholders
from koine_study.overrides import (apply_key_overrides, import_corrections, load_overrides,
                                   locked_term_misses, merged_glossary, save_overrides)

FX = Path(__file__).parent / "fixtures"


@pytest.fixture
def data():
    return (load_lang(FX / "en_us.json"), load_lang(FX / "el_koine.json"),
            load_overrides(FX / "overrides.csv", curriculum_dir=None), load_glossary(FX / "glossary.csv"))


def test_key_override_wins(data):
    _, greek, ov, _ = data
    assert greek["item.minecraft.bread"] == "Ψωμί"
    assert apply_key_overrides(greek, ov)["item.minecraft.bread"] == "Ἄρτος"


def test_term_override_beats_generated_glossary(data):
    *_, ov, gloss = data
    merged = dict(merged_glossary(gloss, ov))
    assert merged["sword"] == "ἡ μάχαιρα"
    assert merged["stone"] == "ὁ λίθος"
    assert merged["bread"] == "ὁ ἄρτος"


def test_locked_term_misses_handles_inflection(data):
    ov = data[2]
    assert locked_term_misses("Diamond Sword", "Ξίφος ἀδαμάντινον", ov) == ["sword"]
    assert locked_term_misses("Diamond Sword", "Μάχαιρα ἀδαμαντίνη", ov) == []
    assert locked_term_misses("Swords", "τῶν μαχαιρῶν", ov) == []
    assert locked_term_misses("Water Bucket", "Κάδος ὕδατος", ov) == []
    assert locked_term_misses("Stone", "Λίθος", ov) == []


def test_breathing_and_placeholders():
    assert missing_breathing("Απορρόφηση")
    assert not missing_breathing("Ἀποστολὴ")
    assert not missing_breathing("εὐλογία")   # breathing on 2nd vowel of diphthong
    assert missing_breathing("ευλογια")
    assert not missing_breathing("οἱ") and not missing_breathing("αἱ") and not missing_breathing("εὖ")
    assert not missing_breathing("Λίθος")
    assert placeholders("a %s b %1$s %%") == ["%%", "%1$s", "%s"]


def test_review_flags(data):
    en, gr, ov, _ = data
    rows = {r["key"]: r for r in review_sheet.build_rows(en, gr, ov)}
    assert rows["menu.quit"]["flags"] == ["missing"]
    assert rows["gui.done"]["flags"] == ["untranslated"]
    assert "placeholders" in rows["advancement.advancementNotFound"]["flags"]
    assert "breathing" in rows["effect.minecraft.absorption"]["flags"]
    assert "locked-term" in rows["item.minecraft.diamond_sword"]["flags"]
    assert rows["item.minecraft.bread"]["locked"] and not rows["item.minecraft.bread"]["flags"]
    assert rows["chat.type.text"]["flags"] == []
    assert rows["gui.chatReport.send"]["flags"] == []


def test_review_cli_and_correction_loop(tmp_path):
    ov_path = tmp_path / "overrides.csv"
    ov_path.write_text((FX / "overrides.csv").read_text(encoding="utf-8"), encoding="utf-8")
    out = tmp_path / "review"
    main(["review", "--english", str(FX / "en_us.json"), "--greek", str(FX / "el_koine.json"),
          "--overrides", str(ov_path), "--out", str(out)])
    html = (out / "review.html").read_text(encoding="utf-8")
    assert "Ξίφος ἀδαμάντινον" in html and "Diamond Sword" in html
    assert "Ψωμί" not in html  # overridden

    with open(out / "review.csv", encoding="utf-8-sig", newline="") as fh:
        rows = list(csv.DictReader(fh))
    for r in rows:
        if r["key"] == "item.minecraft.diamond_sword":
            r["correction"] = "Μάχαιρα ἀδαμαντίνη"
    corrected = tmp_path / "corrected.csv"
    with open(corrected, "w", encoding="utf-8", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=rows[0].keys())
        w.writeheader()
        w.writerows(rows)
    main(["import-corrections", str(corrected), "--overrides", str(ov_path)])
    ov = load_overrides(ov_path, curriculum_dir=None)
    assert ov.keys["item.minecraft.diamond_sword"] == "Μάχαιρα ἀδαμαντίνη"
    assert ov.keys["item.minecraft.bread"] == "Ἄρτος"  # existing lock kept
    assert ov.terms["water"] == ["τὸ ὕδωρ", "ὕδατ"]

    # A fresh "re-run" of the translator cannot undo the locks.
    rerun = tmp_path / "el_koine.json"
    rerun.write_text((FX / "el_koine.json").read_text(encoding="utf-8"), encoding="utf-8")
    main(["apply", "--greek", str(rerun), "--overrides", str(ov_path)])
    applied = load_lang(rerun)
    assert applied["item.minecraft.diamond_sword"] == "Μάχαιρα ἀδαμαντίνη"
    assert applied["item.minecraft.bread"] == "Ἄρτος"


def test_save_round_trip(tmp_path, data):
    ov = data[2]
    import_corrections([{"key": "gui.done", "correction": "Τετέλεσται"}], ov)
    save_overrides(ov, tmp_path / "o.csv")
    again = load_overrides(tmp_path / "o.csv", curriculum_dir=None)
    assert again.keys == ov.keys and again.terms == ov.terms


def test_anki_cards(data):
    en, gr, ov, gloss = data
    cards = anki_export.collect_cards(gloss, ov, en, gr)
    by_en = {c["english"]: c for c in cards}
    assert by_en["sword"]["greek"] == "ἡ μάχαιρα" and "locked" in by_en["sword"]["tags"]
    assert by_en["bread"]["greek"] == "ὁ ἄρτος"        # locked term, deduped vs game name
    assert by_en["Diamond Sword"]["greek"] == "Ξίφος ἀδαμάντινον"
    assert "Zombie" not in by_en and by_en["zombie"]["greek"] == "ὁ νεκρός"
    assert "Absorption" not in by_en   # Απορρόφηση lacks a breathing: kept out
    assert "Unknown advancement: %s" not in by_en   # not a game name
    assert "Done" not in by_en
    ids = [c["id"] for c in cards]
    assert len(ids) == len(set(ids))


def test_anki_apkg_and_stable_guids(tmp_path, data):
    en, gr, ov, gloss = data
    cards = anki_export.collect_cards(gloss, ov, en, gr)
    paths = []
    for name in ("a.apkg", "b.apkg"):
        anki_export.write_apkg(cards, tmp_path / name, reverse=True)
        paths.append(tmp_path / name)
    guids = []
    for p in paths:
        with zipfile.ZipFile(p) as z:
            z.extract("collection.anki2", tmp_path / p.stem)
        con = sqlite3.connect(tmp_path / p.stem / "collection.anki2")
        guids.append(sorted(g for (g,) in con.execute("select guid from notes")))
        n_cards = con.execute("select count(*) from cards").fetchone()[0]
        con.close()
        assert n_cards == 2 * len(cards)
    assert guids[0] == guids[1] and len(guids[0]) == len(cards)


def test_anki_tsv(tmp_path, data):
    en, gr, ov, gloss = data
    cards = anki_export.collect_cards(gloss, ov, en, gr)
    anki_export.write_tsv(cards, tmp_path / "v.txt")
    lines = (tmp_path / "v.txt").read_text(encoding="utf-8").splitlines()
    assert lines[0] == "#separator:tab"
    assert len([l for l in lines if not l.startswith("#")]) == len(cards)


def test_anki_skips_modern_greek_glossary_unless_locked(data):
    *_, ov, _ = data
    gloss = [("update", "ἡ ενημέρωση"), ("stone", "ὁ λίθος"), ("bread", "η αρτος")]
    by_en = {c["english"]: c for c in anki_export.collect_cards(gloss, ov)}
    assert "update" not in by_en and "stone" in by_en
    assert by_en["bread"]["greek"] == "ὁ ἄρτος"


def test_pipeline_can_call_without_overrides_arg(monkeypatch):
    monkeypatch.chdir(FX.parent.parent)  # repo root, uses res/overrides.csv
    assert dict(merged_glossary([("sword", "τὸ ξίφος")]))["sword"] == "ἡ μάχαιρα"
    assert apply_key_overrides({"a": "b"})["a"] == "b"
