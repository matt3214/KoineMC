"""Run with: python -m pytest test_koine_check.py"""
from koine_check import check
from lexicon import Lexicon, betacode_to_unicode


def codes(text):
    return {i.code for i in check(text)}


def test_old_modern_examples_are_flagged():
    assert "MODERN_WORD" in codes("Πίεσον εἰσάγω γιὰ νὰ ἐνεργοποιήσῃς τὸν ἀφηγητή.")
    assert {"BREATHING", "MODERN_WORD"} <= codes(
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
        "ὁ χρυσοῦς θώραξ τῇ δόξῃ",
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


def test_constructions_select_and_drafts():
    from constructions import Constructions
    cx = Constructions()
    assert len(cx.book) == 128
    ids = {i for m in cx.select("death.attack.mob", "%1$s was slain by %2$s") for i in m.ids}
    assert "S27" in ids
    assert "C42" in cx.prompt_block("gui.x", "Please wait...")
    assert cx.prompt_block("block.minecraft.stone", "Stone") == ""
    for r in cx.rules:  # every illustrative draft is free of Modern tells
        hard = [i for i in check(r["draft"]) if i.code not in ("CHECK_WORD", "LATIN")]
        assert hard == [], (r["name"], hard)
        for cid in r["use"]:
            assert cid in cx.book


def test_monotonic_needs_evidence():
    # valid polytonic labels that happen to carry only acutes
    assert "MONOTONIC" not in codes("Σανίδες δρυός")
    assert "MONOTONIC" not in codes("Ξύλον δρυός")
    # unaccented του/τον occur in ancient texts too, so they alone are not evidence
    assert "MONOTONIC" not in codes("δράκος του τέλους")
    # an oxytone acute before another word is
    assert "MONOTONIC" in codes("η καρδιά μου")


def test_modern_nominatives_and_gender():
    codes = lambda t: {i.code for i in check(t)}
    assert "MODERN_FORM" in codes("ὁ ἄνθρακας")
    assert "MODERN_FORM" in codes("ἡ θώρακας")
    assert "MODERN_WORD" in codes("Ξίφος τῶν διαμάντων")
    assert "GENDER" in codes("ἡ σιδηρᾶ ξίφος")
    assert "GENDER" in codes("ἡ ἄροτρον")
    for ok in ("ἄνθρακας πυρὸς σωρεύσεις", "ὁ Λουκᾶς", "ὁ ἀδάμας", "τὸ ξίφος τὸ σιδηροῦν", "ἡ ὁδός"):
        assert not codes(ok) & {"MODERN_FORM", "GENDER"}, ok


def test_valid_koine_from_the_full_run_passes():
    hard = lambda t: {i.code for i in check(t)} - {"CHECK_WORD", "LATIN"}
    for ok in ("Κηρίον μέλαν", "Θηρία τεθηρευμένα", "Ταινία φαιὰ κάτω πρὸς δεξιά", "Ταινία λευκὴ λοξὴ ἀπὸ δεξιῶν",
               "Ἄκυρος ἢ ἄγνωστος τρόπος", "ὃ ἔβαλεν αὔρα", "τὴν ἰδιότητα", "Ὁ ὅρος τοῦ κόσμου",
               "Ἡ μυκητοφόρος βοῦς", "Ἐπιδρομαὶ ἃς ἐκίνησας", "ἐν τῷ ῥύακι", "Μικρὰ παιδιά",
               "Κάλυψόν με λειψάνοις", "Φωνή/Λαλιά"):
        assert not hard(ok), (ok, hard(ok))
    assert "MONOTONIC" in hard("Σελίς κάτω")
    assert "MODERN_SUFFIX" in hard("τὸ παιδάκι")
