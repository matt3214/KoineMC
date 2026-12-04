"""Dodson Greek-English Lexicon (public domain) as a lookup table.

The source data is the Beta Code CSV from
https://github.com/biblicalhumanities/Dodson-Greek-Lexicon. Run this file
directly to (re)build res/lexicon/dodson.tsv, a Unicode copy that the rest
of the project reads:

    python lexicon.py path/to/dodson.csv
"""
import csv
import sys
import unicodedata

DEFAULT_PATH = "res/lexicon/dodson.tsv"

# --- Beta Code -> Unicode ---------------------------------------------------

_LETTERS = {
    "a": "α", "b": "β", "g": "γ", "d": "δ", "e": "ε", "z": "ζ", "h": "η",
    "q": "θ", "i": "ι", "k": "κ", "l": "λ", "m": "μ", "n": "ν", "c": "ξ",
    "o": "ο", "p": "π", "r": "ρ", "s": "σ", "t": "τ", "u": "υ", "f": "φ",
    "x": "χ", "y": "ψ", "w": "ω", "v": "ϝ",
}
_MARKS = {
    ")": "̓",  # smooth breathing
    "(": "̔",  # rough breathing
    "/": "́",  # acute
    "\\": "̀",  # grave
    "=": "͂",  # circumflex (perispomeni)
    "|": "ͅ",  # iota subscript
    "+": "̈",  # diaeresis
}
# Canonical order of combining marks: diaeresis/breathing, then accent, then iota.
_MARK_ORDER = {"̈": 0, "̓": 0, "̔": 0, "́": 1, "̀": 1,
               "͂": 1, "ͅ": 2}


def betacode_to_unicode(beta: str) -> str:
    out = []
    i = 0
    n = len(beta)
    while i < n:
        ch = beta[i]
        if ch == "*":
            # Capital: marks come BEFORE the letter in Beta Code.
            i += 1
            marks = []
            while i < n and beta[i] in _MARKS:
                marks.append(_MARKS[beta[i]])
                i += 1
            if i < n and beta[i].lower() in _LETTERS:
                letter = _LETTERS[beta[i].lower()].upper()
                i += 1
            else:
                letter = ""
            # Marks may also follow the letter.
            while i < n and beta[i] in _MARKS:
                marks.append(_MARKS[beta[i]])
                i += 1
            marks.sort(key=lambda m: _MARK_ORDER[m])
            out.append(letter + "".join(marks))
            continue
        low = ch.lower()
        if low in _LETTERS:
            letter = _LETTERS[low]
            i += 1
            marks = []
            while i < n and beta[i] in _MARKS:
                marks.append(_MARKS[beta[i]])
                i += 1
            marks.sort(key=lambda m: _MARK_ORDER[m])
            out.append(letter + "".join(marks))
            continue
        out.append(ch)
        i += 1
    text = "".join(out)
    # Final sigma at word ends.
    chars = list(text)
    for j, c in enumerate(chars):
        if c == "σ":
            nxt = chars[j + 1] if j + 1 < len(chars) else " "
            if not (unicodedata.category(nxt).startswith("L") or unicodedata.category(nxt) == "Mn"):
                chars[j] = "ς"
    return unicodedata.normalize("NFC", "".join(chars))


# --- Normalisation for lookups ---------------------------------------------

def bare(word: str) -> str:
    """Lowercase, strip all diacritics, unify sigma. 'Ἀναφορᾶς' -> 'αναφορασ'."""
    decomposed = unicodedata.normalize("NFD", word)
    stripped = "".join(c for c in decomposed if unicodedata.category(c) != "Mn")
    return stripped.lower().replace("ς", "σ")


# --- Lookup table -----------------------------------------------------------

class Lexicon:
    def __init__(self, path: str = DEFAULT_PATH):
        self.entries = []  # (strongs, headword, gloss)
        self.gender = {}  # bare headword -> 'm' / 'f' / 'n' for nouns
        with open(path, encoding="utf-8") as f:
            for row in csv.DictReader(f, delimiter="\t"):
                self.entries.append((row["strongs"], row["headword"], row["gloss"]))
                if row["gender"]:
                    self.gender.setdefault(bare(row["headword"]), row["gender"])
        self.by_bare = {}
        for strongs, head, gloss in self.entries:
            self.by_bare.setdefault(bare(head), []).append((strongs, head, gloss))
        self._bare_keys = sorted(self.by_bare)

    def lookup(self, word: str):
        """Exact lemma match, ignoring accents. Returns list of (strongs, headword, gloss)."""
        return self.by_bare.get(bare(word), [])

    def stem_matches(self, word: str, min_stem: int = 5):
        """Headwords sharing a stem with `word` (crude: drop up to 3 final letters).

        This catches inflected forms such as 'ὄνομα' vs 'ὀνόματος' or
        'πανοπλίαν' vs 'πανοπλία'. It is a hint, not a parse.
        """
        b = bare(word)
        for cut in range(0, 4):
            stem = b[: len(b) - cut] if cut else b
            if len(stem) < min_stem:
                break
            # The lemma must share all but its last 2 letters with the word,
            # so 'πρόοδος' does not match 'προοράω'.
            hits = [k for k in self._bare_keys
                    if k.startswith(stem) and len(stem) >= len(k) - 2]
            if hits:
                return [e for k in hits[:5] for e in self.by_bare[k]]
        return []


def _build(src: str, dest: str = DEFAULT_PATH):
    with open(src, encoding="utf-8") as f, open(dest, "w", encoding="utf-8", newline="") as out:
        reader = csv.reader(f, delimiter="\t")
        next(reader)
        w = csv.writer(out, delimiter="\t")
        w.writerow(["strongs", "headword", "gender", "gloss"])
        for row in reader:
            strongs, _gk, greek, brief = row[0], row[1], row[2], row[3]
            # "a)eto/s, ou=, o(" -> lemma is the part before the first comma
            parts = [p.strip() for p in greek.split(",")]
            lemma = parts[0]
            gmap = {"o(": "m", "h(": "f", "to/": "n", "oi(": "m", "ai(": "f", "ta/": "n"}
            gender = "".join(sorted({gmap[p] for p in parts[1:] if p in gmap}))  # e.g. "fm" for ὁ/ἡ
            w.writerow([strongs, betacode_to_unicode(lemma), gender, brief])


if __name__ == "__main__":
    _build(sys.argv[1])
    print(f"wrote {DEFAULT_PATH}")
