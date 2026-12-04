"""Flag Greek that looks Modern rather than Koine.

This is a lint, not a grammar. It catches the mechanical tells that showed
up in earlier GPT output: missing breathing marks, monotonic spelling, and
Modern particles, loanword spellings and suffixes. Anything it flags still
needs a human eye, and anything it passes may still be wrong.

Usage:
    python koine_check.py "Πάτησε τον πλήκτρο για να ..."
    python koine_check.py --csv res/term_library/term_library_unique.csv --column translation
    python koine_check.py --json out/el_grc.json
"""
import argparse
import csv
import json
import re
import sys
import unicodedata
from dataclasses import dataclass

SMOOTH, ROUGH = "̓", "̔"
ACUTE, GRAVE, CIRCUMFLEX, IOTA_SUB, DIAERESIS = "́", "̀", "͂", "ͅ", "̈"
POLYTONIC_ONLY = {SMOOTH, ROUGH, GRAVE, CIRCUMFLEX, IOTA_SUB}

VOWELS = set("αεηιουω")
DIPHTHONG_SECOND = {"ι", "υ"}  # αι ει οι υι αυ ευ ηυ ου: breathing sits on the 2nd letter

# Placeholders and markup that should be ignored: %s, %1$s, §a, {name}, \n
PLACEHOLDER_RE = re.compile(r"%(\d+\$)?[sd%]|§.|\{[^}]*\}|\\n")
WORD_RE = re.compile(r"[\ẁ-ͯ᷀-᷿]+", re.UNICODE)

# Modern Greek words with no Koine standing in this sense.
# Keys are bare forms (no accents, lowercase, σ for ς).
MODERN_WORDS = {
    "για": "Modern 'for / in order to'. Koine: ἵνα + subj., εἰς τό + inf., or ὑπέρ/περί + gen.",
    "να": "Modern subjunctive particle. Koine: ἵνα, or a plain infinitive.",
    "θα": "Modern future particle. Koine: future tense, or μέλλω + inf.",
    "δεν": "Modern negation. Koine: οὐ / οὐκ / οὐχ (μή with non-indicatives).",
    "ηταν": "Modern 'was'. Koine: ἦν.",
    "ας": "Modern hortatory particle. Koine: hortatory subjunctive or ἄφες.",
    "στο": "Modern σε + article. Koine: εἰς τό / ἐν τῷ.",
    "στη": "Modern σε + article. Koine: εἰς τήν / ἐν τῇ.",
    "στην": "Modern σε + article. Koine: εἰς τήν / ἐν τῇ.",
    "στον": "Modern σε + article. Koine: εἰς τόν / ἐν τῷ.",
    "στα": "Modern σε + article. Koine: εἰς τά / ἐν τοῖς.",
    "στους": "Modern σε + article. Koine: εἰς τούς / ἐν τοῖς.",
    "στις": "Modern σε + article. Koine: εἰς τάς / ἐν ταῖς.",
    "κατι": "Modern 'something'. Koine: τι.",
    "τιποτα": "Modern 'nothing'. Koine: οὐδέν / μηδέν.",
    "καθε": "Modern 'each'. Koine: ἕκαστος or πᾶς.",
    "πισω": "Modern 'back'. Koine: ὀπίσω (with breathing), or ἐπάνελθε / ἐπιστροφή for 'go back'.",
    "τωρα": "Modern 'now'. Koine: νῦν / ἄρτι.",
}
# Words that are fine in Koine in one sense and Modern in another.
AMBIGUOUS_WORDS = {
    "τις": "As the enclitic 'someone' this is Koine. As the accusative feminine article it is Modern: use τάς.",
    "τες": "Modern colloquial article. Koine: τάς.",
    "ειναι": "Koine εἶναι is the infinitive 'to be'. As finite 'is/are' it is Modern: use ἐστί(ν) / εἰσί(ν).",
    "σε": "Koine σέ is the pronoun 'you'. As a preposition 'in/to' it is Modern: use εἰς or ἐν.",
}

MODERN_INITIAL_CLUSTERS = ("μπ", "ντ", "γκ", "τζ", "τσ")

# (regex on bare word, message)
MODERN_SUFFIXES = [
    (re.compile(r"..[σψξ]η$"), "Modern -ση/-ψη/-ξη. Koine abstract nouns end -σις/-ψις/-ξις (gen. -εως)."),
    (re.compile(r"οτητα$"), "Modern -ότητα. Koine: -ότης (gen. -ότητος)."),
    (re.compile(r"..(ακι|ακια|ουλα|ουλι)$"), "Modern diminutive. Koine diminutives: -ιον, -άριον."),
    (re.compile(r"..[^τ]ο$"), "Modern neuter in -ο. Koine neuters end -ον (βιβλίον, not βιβλίο)."),
]
# Koine words that legitimately end in -ο (other than -το, which the rule skips).
NEUTER_O_OK = {"αλλο", "εκεινο", "απο", "υπο", "ενεκο", "δευρο"}
# Attested ancient words whose endings look Modern to the suffix rules
# (stressed -ιά, -κια): ἀνθρακιά John 18:18, τροχιά Heb 12:13, λαλιά John 4:42,
# σκιά, ἐσχατιά (LXX, classical), ἀκακία (Dioscorides).
ATTESTED_OK = {"παιδια", "δεξια", "πολια", "φαια", "νεοσσια", "ανθρακια", "τροχια", "λαλια", "σκια", "εσχατια", "ακακια", "ανθρακιασ", "τροχιασ", "λαλιασ",
               "σκιασ", "εσχατιασ", "ακακιασ"}


ENCLITICS = {"τινος", "τινες", "τινων", "τισιν", "τινας", "ποτε", "πωποτε"}


@dataclass
class Issue:
    code: str
    word: str
    message: str

    def __str__(self):
        return f"[{self.code}] {self.word}: {self.message}"


def _bare(word: str) -> str:
    d = unicodedata.normalize("NFD", word)
    return "".join(c for c in d if unicodedata.category(c) != "Mn").lower().replace("ς", "σ")


def _is_greek_letter(c: str) -> bool:
    return "Ͱ" <= c <= "Ͽ" or "ἀ" <= c <= "῿"


def _clusters(word_nfd: str):
    """Split an NFD word into (base_letter_lower, set_of_marks)."""
    out = []
    for c in word_nfd:
        if unicodedata.category(c) == "Mn" and out:
            out[-1][1].add(c)
        else:
            out.append((c.lower(), set()))
    return out


def _missing_breathing(word: str) -> bool:
    cl = _clusters(unicodedata.normalize("NFD", word))
    if not cl:
        return False
    first, marks = cl[0]
    if first == "ρ":
        return ROUGH not in marks and len(cl) > 1
    if first not in VOWELS:
        return False
    if marks & {SMOOTH, ROUGH}:
        return False
    # Diphthong: breathing belongs on the second vowel, unless diaeresis splits it.
    if len(cl) > 1:
        second, marks2 = cl[1]
        if second in DIPHTHONG_SECOND and first in VOWELS and DIAERESIS not in marks2:
            if first + second in {"αι", "ει", "οι", "υι", "αυ", "ευ", "ηυ", "ου"}:
                return not (marks2 & {SMOOTH, ROUGH})
    return True


MODERN_WORDS = {_bare(k): v for k, v in MODERN_WORDS.items()}
AMBIGUOUS_WORDS = {_bare(k): v for k, v in AMBIGUOUS_WORDS.items()}


def _final_syllable_acute(word: str) -> bool:
    """True when the acute sits on the last syllable (oxytone).

    The last syllable's vowel is the last vowel, plus the one before it only
    when the two form a diphthong (κηρίον: ι-ο are two syllables, so not oxytone).
    """
    cl = _clusters(unicodedata.normalize("NFD", word))
    i = len(cl) - 1
    while i >= 0 and cl[i][0] not in VOWELS:
        i -= 1
    if i < 0:
        return False
    if ACUTE in cl[i][1]:
        return True
    if i >= 1 and cl[i - 1][0] + cl[i][0] in {"αι", "ει", "οι", "υι", "αυ", "ευ", "ηυ", "ου"} \
            and DIAERESIS not in cl[i][1]:
        return ACUTE in cl[i - 1][1]
    return False


_ENCLITIC_FORMS = {"με", "μου", "μοι", "σε", "σου", "σοι", "τισ", "τι", "τινοσ", "τινι", "τινα", "τινεσ", "τινων",
                   "τισι", "τισιν", "τινασ", "εστιν", "εστι", "εισιν", "εισι", "ειμι", "εσμεν", "εστε", "φημι",
                   "φησιν", "φησι", "ποτε", "πωσ", "που", "πω", "γε", "τε", "τοι"}


def _acute_before_word(clean: str) -> bool:
    tokens = list(WORD_RE.finditer(clean))
    for a, b in zip(tokens, tokens[1:]):
        if clean[a.end():b.start()].strip():
            continue  # punctuation between: an acute is correct there
        wa, wb = a.group(), b.group()
        if _bare(wb) in _ENCLITIC_FORMS:
            continue  # κάλυψόν με: an enclitic keeps the acute
        if any(_is_greek_letter(c) for c in wa) and any(_is_greek_letter(c) for c in wb) \
                and _final_syllable_acute(wa):
            return True
    return False


# --- Modern nominatives and article/noun gender ------------------------------

# Modern Greek turned third-declension nouns into -ας nominatives (ὁ ἄνθρακας,
# ὁ θώρακας, ὁ διάμαντας). After a singular article the -ας form is Modern;
# ἄνθρακας alone is still the Koine accusative plural (Rom 12:20), so only the
# article + noun pair is flagged. Λουκᾶς (circumflex) is a real Koine name.
_SG_ARTICLES = {"ο": "m", "η": "f", "το": "n", "τον": "m", "την": "f", "του": "mn", "τησ": "f", "τω": "mn", "τη": "f"}
_MODERN_AS_RE = re.compile(r"(κ|γ|χ|ντ|τ)ασ$")
# Stems that exist only in Modern Greek (διαμάντι, πίκα 'pick').
MODERN_STEMS = {"διαμαντ": "Modern διαμάντι. Koine: ὁ ἀδάμας, -αντος (adj. ἀδαμάντινος)."}
_STOP_AFTER_ARTICLE = {"και", "δε", "τε", "εν", "εισ", "εκ", "εξ", "απο", "δια", "επι", "κατα", "μετα", "παρα",
                       "περι", "προσ", "υπο", "υπερ", "συν", "ο", "η", "το", "οι", "αι", "τα", "του", "τησ", "των",
                       "τω", "τη", "τοισ", "ταισ", "τον", "την", "τουσ", "τασ"}
_GENDERS = None
EXTRA_GENDERS = {"ξιφοσ": "n", "κρανοσ": "n", "πελεκυσ": "m", "σκαπανη": "f", "τοξον": "n", "δορυ": "n",
                 "ασπισ": "f", "θωραξ": "m", "αξινη": "f", "αμαξα": "f", "κλινη": "f", "τραπεζα": "f",
                 # ἡ βοῦς 'cow', ἡ ἵππος 'mare', ἡ κάμηλος, ἡ ὄνος, ἡ ἄρκτος, ἡ ἔλαφος
                 "βουσ": "mf", "hιπποσ": "mf", "καμηλοσ": "mf", "ονοσ": "mf", "αρκτοσ": "mf", "ελαφοσ": "mf"}


def _gkey(word: str) -> str:
    """Bare form that keeps a rough breathing as 'h', so ὅρος and ὄρος differ."""
    return ("h" if ROUGH in unicodedata.normalize("NFD", word) else "") + _bare(word)


def _genders() -> dict:
    """bare noun headword -> genders, from Dodson (NT) plus the deck's own words."""
    global _GENDERS
    if _GENDERS is not None:
        return _GENDERS
    from pathlib import Path
    root = Path(__file__).resolve().parent
    table: dict = {}
    dodson = root / "res" / "lexicon" / "dodson.tsv"
    if dodson.exists():
        with dodson.open(encoding="utf-8") as f:
            for row in csv.DictReader(f, delimiter="\t"):
                if row.get("gender"):
                    table.setdefault(_gkey(row["headword"]), set()).update(row["gender"].replace(",", ""))
    art = {"ο": "m", "η": "f", "το": "n", "οι": "m", "αι": "f", "τα": "n"}
    for path in sorted((root / "res" / "curriculum").glob("*.csv")):
        with path.open(encoding="utf-8", newline="") as f:
            for row in csv.DictReader(f):
                parts = (row.get("greek") or "").split()
                if len(parts) >= 2 and _bare(parts[0]) in art and "," not in parts[1]:
                    table.setdefault(_gkey(parts[1]), set()).add(art[_bare(parts[0])])
    for noun, gs in EXTRA_GENDERS.items():  # game nouns not in the NT, and common-gender animals
        table.setdefault(noun, set()).update(gs)
    _GENDERS = table
    return table


def _article_issues(greek_words: list) -> list:
    issues = []
    genders = _genders()
    bares = [_bare(w) for w in greek_words]
    for i, b in enumerate(bares[:-1]):
        if b not in _SG_ARTICLES:
            continue
        if b in ("ο", "η"):
            marks = set(unicodedata.normalize("NFD", greek_words[i]))
            if ROUGH not in marks or marks & {ACUTE, GRAVE, CIRCUMFLEX}:
                continue  # ἤ 'or', ὅ/ὃ relative, not the article
        nxt = greek_words[i + 1]
        nb = bares[i + 1]
        if b in ("ο", "η") and _MODERN_AS_RE.search(nb) and CIRCUMFLEX not in unicodedata.normalize("NFD", nxt):
            issues.append(Issue("MODERN_FORM", f"{greek_words[i]} {nxt}",
                                "Modern -ας nominative (ὁ ἄνθρακας). Koine: ὁ ἄνθραξ, ὁ θώραξ, ὁ ἀδάμας."))
            continue
        if b not in ("ο", "η", "το"):
            continue
        # The article's noun is the next word, or the one after an adjective (ἡ σιδηρᾶ ξίφος).
        for j in (i + 1, i + 2):
            if j >= len(bares) or bares[j] in _STOP_AFTER_ARTICLE:
                break
            want = genders.get(_gkey(greek_words[j]))
            if want:
                if _SG_ARTICLES[b] not in want:
                    names = "/".join({"m": "masculine", "f": "feminine", "n": "neuter"}[g] for g in sorted(want))
                    issues.append(Issue("GENDER", f"{greek_words[i]} {greek_words[j]}",
                                        f"{greek_words[j]} is {names}; the article does not agree"))
                break
    return issues


def check(text: str) -> list:
    """Return a list of Issue for one translated string."""
    issues = []
    clean = PLACEHOLDER_RE.sub(" ", text)
    clean = unicodedata.normalize("NFC", clean)
    words = WORD_RE.findall(clean)
    greek_words = [w for w in words if any(_is_greek_letter(c) for c in w)]

    after_nom_article = {greek_words[i + 1] for i, w in enumerate(greek_words[:-1])
                         if _bare(w) == "η" and ROUGH in unicodedata.normalize("NFD", w)}
    for w in greek_words:
        b = _bare(w)
        if _missing_breathing(w):
            issues.append(Issue("BREATHING", w, "word-initial vowel or ρ without a breathing mark"))
        if b == "ασ" and ROUGH in unicodedata.normalize("NFD", w):
            pass  # ἅς / ἃς, the relative pronoun
        elif b in MODERN_WORDS:
            issues.append(Issue("MODERN_WORD", w, MODERN_WORDS[b]))
        elif b in AMBIGUOUS_WORDS and not (b == "τισ" and ACUTE in unicodedata.normalize("NFD", w)):
            # (τίς with an acute is the interrogative 'who?', always fine)
            issues.append(Issue("CHECK_WORD", w, AMBIGUOUS_WORDS[b]))
        for stem, msg in MODERN_STEMS.items():
            if b.startswith(stem):
                issues.append(Issue("MODERN_WORD", w, msg))
        if b.startswith(MODERN_INITIAL_CLUSTERS):
            issues.append(Issue("MODERN_SPELLING", w,
                                f"initial '{b[:2]}' is a Modern loanword spelling (e.g. μπλοκ, γκρίζος)"))
        last_marks = _clusters(unicodedata.normalize("NFD", w))[-1][1]
        for rx, msg in MODERN_SUFFIXES:
            if IOTA_SUB in last_marks or CIRCUMFLEX in last_marks or b in NEUTER_O_OK or b in ATTESTED_OK:
                break  # δόξῃ, πάσῃ (datives) and χρυσῆ (contracted adj.) are Koine
            if rx.search(b):
                if rx.pattern.startswith("..[σψξ]") and last_marks & {ACUTE, GRAVE}:
                    break  # oxytone adjectives (λοξή, λοξὴ) are Koine; Modern -ση nouns never are
                if "ακι" in rx.pattern and not unicodedata.normalize("NFC", w).lower().endswith(("άκι", "άκια", "ούλα", "ούλι", "ούλα", "άκ")):
                    if not b.endswith(("ουλα", "ουλι")):
                        break
                if rx.pattern == "οτητα$" and w not in after_nom_article:
                    # also the Koine accusative (τὴν ἰδιότητα), so only advisory
                    issues.append(Issue("CHECK_WORD", w, msg + " Fine as an accusative."))
                    break
                issues.append(Issue("MODERN_SUFFIX", w, msg))
                break
        nfd_marks = set(unicodedata.normalize("NFD", w))
        if len(b) >= 6 and b not in ENCLITICS and not (nfd_marks & {ACUTE, GRAVE, CIRCUMFLEX}):
            issues.append(Issue("NO_ACCENT", w, "no accent on a long word (e.g. Ἀγνωστη -> Ἄγνωστος)"))
        nfc = unicodedata.normalize("NFC", w).lower()
        accents = sum(1 for c in unicodedata.normalize("NFD", w) if c in (ACUTE, GRAVE, CIRCUMFLEX))
        if len(b) > 3 and accents == 1 and nfc.endswith(("ιά", "ειά")) and b not in ATTESTED_OK:  # ἀλήθειά (enclitic) is fine
            issues.append(Issue("MODERN_SUFFIX", w, "stressed -ιά is Modern (καρδιά). Koine: -ία (καρδία)."))

    # Monotonic: no breathing, circumflex, grave or iota subscript anywhere, AND positive evidence:
    # an acute on a word's final syllable directly before another word, where polytonic writes a
    # grave (monotonic "τον αφηγητή μου" vs polytonic "τὸν ἀφηγητήν"). Labels with only acutes and
    # no initial vowels ("Σανίδες δρυός") are valid polytonic and pass.
    if len(greek_words) >= 2:
        marks = set(unicodedata.normalize("NFD", " ".join(greek_words)))
        # Acute-only text is fine when polytonic would add nothing: no word
        # needs a breathing and no oxytone sits before another word (where
        # polytonic writes a grave). "Ψαμμίτης λίθος" is valid polytonic.
        needs_marks = any(_clusters(unicodedata.normalize("NFD", w))[0][0] in VOWELS | {"ρ"} for w in greek_words)
        if not (marks & POLYTONIC_ONLY) and (needs_marks or _acute_before_word(clean)):
            issues.append(Issue("MONOTONIC", text.strip()[:40],
                                "acute on a final syllable before another word, and no breathings, "
                                "circumflexes or graves anywhere: looks like Modern monotonic"))

    issues.extend(_article_issues(greek_words))

    latin = [w for w in words if re.search(r"[A-Za-z]", w) and w.lower() != "minecraft"]
    for w in latin:
        issues.append(Issue("LATIN", w, "Latin-script word left in the Greek (fine for key names, check otherwise)"))
    return issues


def _report(label: str, text: str) -> int:
    issues = check(text)
    for i in issues:
        print(f"{label}\t{i.code}\t{i.word}\t{i.message}")
    return len(issues)


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("text", nargs="?", help="a single string to check")
    p.add_argument("--csv", help="CSV file to check")
    p.add_argument("--column", default="translation", help="CSV column holding the Greek")
    p.add_argument("--json", help="Minecraft lang JSON (key -> Greek) to check")
    args = p.parse_args(argv)

    total = 0
    if args.text:
        total += _report("text", args.text)
    if args.csv:
        with open(args.csv, encoding="utf-8") as f:
            for n, row in enumerate(csv.DictReader(f), start=2):
                total += _report(f"line {n}", row[args.column])
    if args.json:
        with open(args.json, encoding="utf-8") as f:
            for key, val in json.load(f).items():
                total += _report(key, val)
    if not (args.text or args.csv or args.json):
        p.print_help()
        return 2
    print(f"{total} issue(s)", file=sys.stderr)
    return 1 if total else 0


if __name__ == "__main__":
    sys.exit(main())
