"""Run with: python -m pytest test_koine_check.py"""
from koine_check import check
from lexicon import Lexicon, betacode_to_unicode


def codes(text):
    return {i.code for i in check(text)}


def test_old_modern_examples_are_flagged():
    assert "MODERN_WORD" in codes("Πίεσον εἰσάγω γιὰ νὰ ἐνεργοποιήσῃς τὸν ἀφηγητή.")
    assert {"MONOTONIC", "BREATHING", "MODERN_WORD"} <= codes(
        "Πάτησε τον πλήκτρο Enter για να ενεργοποιήσεις τον αφηγητή.")
    assert "MODERN_WORD" in codes("Θὰ ἤθελες νὰ ἐνεργοποιήσῃς τὸν ἀφηγητή;")
    assert "NO_ACCENT" in codes("Ἀγνωστη προκοπή: %s")


def test_modern_vocabulary_shapes():
    assert "MODERN_SPELLING" in codes("ἡ ἐμφάνισις μπλοκ")
    assert "MODERN_SUFFIX" in codes("ἡ ἐκτέλεση")
    assert "MODERN_SUFFIX" in codes("ἡ ἰδιωτικότητα")
    assert "MODERN_SUFFIX" in codes("τὸ βιβλίο")
    assert "MODERN_SUFFIX" in codes("ἡ καρδιά")


def test_koine_passes():
    for text in [
        "Ἐν ἀρχῇ ἦν ὁ λόγος, καὶ ὁ λόγος ἦν πρὸς τὸν θεόν",
        "οὐκ αὐτὸς εἰς υἱοὺς ῥῆμα Εὐαγγέλιον",
        "ἡ χρυσῆ θώραξ τῇ δόξῃ",
        "Πίεσον τὸ Enter ἵνα ἄρξηται ὁ ἀναγινώσκων.",
        "Ἄγνωστος προκοπή: %s",
        "Εὑρὲ πάντα τὰ κλίματα.",
        "ἡ ἀλήθειά ἐστιν",
    ]:
        hard = [i for i in check(text) if i.code not in ("CHECK_WORD", "LATIN")]
        assert hard == [], (text, hard)


def test_betacode():
    assert betacode_to_unicode("a)/|dw") == "ᾄδω"
    assert betacode_to_unicode("*)ihsou=s") == "Ἰησοῦς"
    assert betacode_to_unicode("lo/gos") == "λόγος"


def test_lexicon_lookup():
    lex = Lexicon()
    assert lex.lookup("λογος")
    assert lex.lookup("ΨΥΧΗ")
    assert not lex.lookup("διακομιστής")
    assert "n" in lex.gender["προβατον"]
