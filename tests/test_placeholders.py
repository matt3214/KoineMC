from koine_translate.placeholders import extract, problems


def test_extracts_all_token_kinds():
    t = extract("Gave %1$s %2$s to %s at 100%% §a\nnext")
    assert t == {"%1$s": 1, "%2$s": 1, "%s": 1, "%%": 1, "§a": 1, "\\n": 1}


def test_clean_translation_passes():
    assert problems("Unknown advancement: %s", "Ἄγνωστος προκοπή: %s") == []


def test_missing_and_extra_tokens():
    assert any("missing" in p for p in problems("%s: %s", "%s"))
    assert any("unexpected" in p for p in problems("Done", "Ἐτελέσθη %s"))


def test_newlines_must_survive():
    src = "Welcome!\n\nEnable?"
    assert problems(src, "Χαῖρε!\n\nἘνεργεῖν;") == []
    assert problems(src, "Χαῖρε! Ἐνεργεῖν;")


def test_positional_may_reorder_but_bare_may_not():
    assert problems("Gave %1$s %2$s to %3$s", "Ἔδωκε %3$s %2$s %1$s") == []
    assert problems("%s killed %d", "%d ... %s")


def test_empty_translation_rejected():
    assert problems("Done", "  ") == ["empty translation"]
