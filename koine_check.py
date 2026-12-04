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
ATTESTED_OK = {"ανθρακια", "τροχια", "λαλια", "σκια", "εσχατια", "ακακια", "ανθρακιασ", "τροχιασ", "λαλιασ",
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
    """True when the acute sits on the last vowel group (oxytone)."""
    cl = _clusters(unicodedata.normalize("NFD", word))
    # walk back over trailing consonants and the last vowel group
    i = len(cl) - 1
    while i >= 0 and cl[i][0] not in VOWELS:
        i -= 1
    while i >= 0 and cl[i][0] in VOWELS:
        if ACUTE in cl[i][1]:
            return True
        i -= 1
    return False


def _acute_before_word(clean: str) -> bool:
    tokens = list(WORD_RE.finditer(clean))
    for a, b in zip(tokens, tokens[1:]):
        if clean[a.end():b.start()].strip():
            continue  # punctuation between: an acute is correct there
        wa, wb = a.group(), b.group()
        if any(_is_greek_letter(c) for c in wa) and any(_is_greek_letter(c) for c in wb) \
                and _final_syllable_acute(wa):
            return True
    return False


def check(text: str) -> list:
    """Return a list of Issue for one translated string."""
    issues = []
    clean = PLACEHOLDER_RE.sub(" ", text)
    clean = unicodedata.normalize("NFC", clean)
    words = WORD_RE.findall(clean)
    greek_words = [w for w in words if any(_is_greek_letter(c) for c in w)]

    for w in greek_words:
        b = _bare(w)
        if _missing_breathing(w):
            issues.append(Issue("BREATHING", w, "word-initial vowel or ρ without a breathing mark"))
        if b in MODERN_WORDS:
            issues.append(Issue("MODERN_WORD", w, MODERN_WORDS[b]))
        elif b in AMBIGUOUS_WORDS and not (b == "τισ" and ACUTE in unicodedata.normalize("NFD", w)):
            # (τίς with an acute is the interrogative 'who?', always fine)
            issues.append(Issue("CHECK_WORD", w, AMBIGUOUS_WORDS[b]))
        if b.startswith(MODERN_INITIAL_CLUSTERS):
            issues.append(Issue("MODERN_SPELLING", w,
                                f"initial '{b[:2]}' is a Modern loanword spelling (e.g. μπλοκ, γκρίζος)"))
        last_marks = _clusters(unicodedata.normalize("NFD", w))[-1][1]
        for rx, msg in MODERN_SUFFIXES:
            if IOTA_SUB in last_marks or CIRCUMFLEX in last_marks or b in NEUTER_O_OK or b in ATTESTED_OK:
                break  # δόξῃ, πάσῃ (datives) and χρυσῆ (contracted adj.) are Koine
            if rx.search(b):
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
        needs_marks = any(_clusters(unicodedata.normalize("NFD", w))[0][0] in VOWELS | {"ρ"} for w in greek_words) or any(
            _clusters(unicodedata.normalize("NFD", w))[-1][1] & {ACUTE} for w in greek_words[:-1])
        if not (marks & POLYTONIC_ONLY) and (needs_marks or _acute_before_word(clean)):
            issues.append(Issue("MONOTONIC", text.strip()[:40],
                                "acute on a final syllable before another word, and no breathings, "
                                "circumflexes or graves anywhere: looks like Modern monotonic"))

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
