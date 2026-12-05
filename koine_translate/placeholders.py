"""Find the format tokens Minecraft relies on and check a translation keeps them.

Minecraft lang strings use Java format specifiers (%s, %d, %1$s, %%), literal
newlines, and § formatting codes. If a translation drops or alters one of these
the game shows garbage or throws, so every translation is checked before it is
accepted.
"""
from __future__ import annotations

import re
from collections import Counter

# %% | %s | %d | %1$s | %2$d | %.1f | %,d  (Java Formatter subset used by Minecraft)
_FORMAT = re.compile(r"%(?:%|(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z])")
# § colour/format codes, e.g. §a §l §r
_SECTION = re.compile(r"§[0-9a-fk-orA-FK-OR]")
# Bedrock Edition extras: ~LINEBREAK~, input/icon codes like :_input_key.jump:,
# and bare positional args (%1, %2) that Bedrock fills in.
_BEDROCK = re.compile(r"~LINEBREAK~|:[_a-zA-Z][\w.]*:|%\d+(?![\d$a-zA-Z])")


def extract(text: str) -> Counter:
    """Return a multiset of the format tokens in ``text``."""
    tokens: Counter = Counter()
    tokens.update(m.group(0) for m in _FORMAT.finditer(text))
    tokens.update(m.group(0) for m in _SECTION.finditer(text))
    tokens.update(m.group(0) for m in _BEDROCK.finditer(text))
    newlines = text.count("\n")
    if newlines:
        tokens["\\n"] = newlines
    return tokens


def problems(source: str, translation: str, greek: bool = True) -> list[str]:
    """Describe every way ``translation`` fails to preserve ``source``'s tokens.

    An empty list means the translation is safe to ship.
    """
    issues: list[str] = []
    if not translation.strip() and source.strip():
        issues.append("empty translation")
    want, got = extract(source), extract(translation)
    missing = want - got
    extra = got - want
    if missing:
        issues.append("missing " + ", ".join(f"{t!r}x{n}" for t, n in sorted(missing.items())))
    if extra:
        issues.append("unexpected " + ", ".join(f"{t!r}x{n}" for t, n in sorted(extra.items())))
    # Positional args may be reordered for grammar, but bare %s must keep order
    # relative to each other, since the game fills them left to right.
    bare_src = [t for t in _FORMAT.findall(source) if "$" not in t and t != "%%"]
    bare_out = [t for t in _FORMAT.findall(translation) if "$" not in t and t != "%%"]
    if not missing and not extra and bare_src != bare_out:
        issues.append(f"bare specifiers reordered {bare_src} -> {bare_out}")
    if greek:
        issues.extend(greek_problems(translation))
    return issues


SOFT_CODES = {"CHECK_WORD", "LATIN"}


def greek_problems(translation: str) -> list[str]:
    """Modern-Greek and orthography problems, if the Koine checker is available.

    ``koine_check.check`` (from the Koine-quality work) returns issues with a
    ``code``. CHECK_WORD and LATIN (key names like Enter, F3, Ctrl) are
    advisory; every other code is a real problem.
    """
    try:
        from koine_check import check  # type: ignore
    except ImportError:
        return []
    return [f"greek {i.code}: {i.word} ({i.message})" for i in check(translation) if i.code not in SOFT_CODES]


# Minecraft pastes %s text in unchanged, so a mob or item name always arrives in
# its nominative lang-file form. A preposition or oblique article right before
# the placeholder ("ὑπὸ %2$s") then puts a nominative where Greek needs another
# case. Rephrase so the name is a subject or apposition instead
# ("ἀνεῖλεν αὐτὸν %2$s").
OBLIQUE_BEFORE = {
    "υπο", "υπ", "υφ", "απο", "απ", "αφ", "εκ", "εξ", "δια", "δι", "μετα", "μετ", "μεθ", "συν", "εν", "εισ",
    "προσ", "παρα", "παρ", "επι", "επ", "εφ", "κατα", "κατ", "καθ", "περι", "αντι", "ανευ", "χωρισ", "εωσ",
    "ενωπιον", "εμπροσθεν", "οπισω", "μεταξυ", "υπερ",
    "του", "τησ", "των", "τω", "τη", "τοισ", "ταισ", "τον", "την", "τουσ", "τασ",
}
_NAME_TOKEN = re.compile(r"(\S+)\s+(%(?:\d+\$)?s)")


def _bare(word: str) -> str:
    import unicodedata
    d = unicodedata.normalize("NFD", word)
    return "".join(c for c in d if unicodedata.category(c) != "Mn").lower().replace("ς", "σ").strip("᾽’'ʼ")


def name_case_issues(key: str, translation: str) -> list[str]:
    """Placeholders in name slots (death messages) governed by an oblique word."""
    if not key.startswith("death."):
        return []
    return [f"name case: '{m.group(1)} {m.group(2)}' puts a nominative name after a word that needs another case"
            for m in _NAME_TOKEN.finditer(translation) if _bare(m.group(1)) in OBLIQUE_BEFORE]


def oblique_slots(translation: str) -> list[str]:
    """Same pattern for any key (used for reporting outside death.*)."""
    return [f"{m.group(1)} {m.group(2)}" for m in _NAME_TOKEN.finditer(translation) if _bare(m.group(1)) in OBLIQUE_BEFORE]
