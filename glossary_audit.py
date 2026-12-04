"""Audit the term library against the Dodson NT lexicon and the Koine checker.

For every glossary entry, each content word is looked up in Dodson:
  NT      exact NT lemma (accents ignored)
  NT~     shares a stem with an NT lemma (probably an inflected form)
  --      not in the NT at all: may be fine Classical Greek, may be Modern.
          Follow the Logeion link (LSJ, Middle Liddell, etc.) to decide.

Each entry gets a verdict:
  FIX     the checker found Modern tells (see `issues`)
  CHECK   no Modern tells, but some words are outside NT vocabulary
  OK      every content word is an NT lemma or stem, and no Modern tells

Usage:
    python glossary_audit.py [glossary.csv] [out.csv]
"""
import csv
import sys
import unicodedata
from urllib.parse import quote

from koine_check import WORD_RE, _is_greek_letter, check
from lexicon import Lexicon, bare

DEFAULT_IN = "res/term_library/term_library_unique.csv"
DEFAULT_OUT = "res/term_library/audit.csv"

# Articles, prepositions and particles: always Koine, not worth looking up.
FUNCTION_WORDS = {bare(w) for w in """
ὁ ἡ τό οἱ αἱ τά τοῦ τῆς τῶν τῷ τῇ τοῖς ταῖς τόν τήν τούς τάς
καί ἤ ἐν εἰς ἐκ ἐξ ἐπί ἀπό μετά κατά περί πρός διά ὑπό ὑπέρ παρά ἄνω ἔξω
οὐ οὐκ οὐχ μή δέ γάρ
""".split()}


ARTICLE_GENDER = {bare(a): g for a, g in [("ὁ", "m"), ("ἡ", "f"), ("τό", "n"), ("οἱ", "m"),
                                          ("αἱ", "f"), ("τά", "n")]}
GENDER_NAME = {"m": "masculine", "f": "feminine", "n": "neuter"}


def gender_issue(lex: Lexicon, words):
    """'ὁ μέλισσα' -> Dodson says μέλισσα is feminine. Only checks article + NT lemma."""
    if len(words) < 2:
        return None
    art = ARTICLE_GENDER.get(bare(words[0]))
    noun = bare(words[1])
    want = lex.gender.get(noun)
    if art and want and art not in want:
        names = " or ".join(GENDER_NAME[g] for g in want)
        return f"[GENDER] {words[0]} {words[1]}: Dodson (NT usage) lists {words[1]} as {names}"
    return None


def audit_entry(lex: Lexicon, greek: str):
    words = [w for w in WORD_RE.findall(greek) if any(_is_greek_letter(c) for c in w)]
    found = []
    outside_nt = []
    for w in words:
        if bare(w) in FUNCTION_WORDS:
            continue
        hits = lex.lookup(w)
        if hits:
            found.append(f"{w}=NT {hits[0][1]} ({hits[0][2]})")
            continue
        stems = lex.stem_matches(w)
        if stems:
            found.append(f"{w}=NT~ {stems[0][1]} ({stems[0][2]})")
            continue
        found.append(f"{w}=--")
        outside_nt.append(w)
    found_issues = check(greek)
    hard = [i for i in found_issues if i.code != "CHECK_WORD"]
    issues = [str(i) for i in found_issues]
    g = gender_issue(lex, words)
    if g:
        issues.append(g)
    if hard or g:
        verdict = "FIX"
    elif outside_nt or issues:
        verdict = "CHECK"
    else:
        verdict = "OK"
    links = " ".join(f"https://logeion.uchicago.edu/{quote(unicodedata.normalize('NFC', w))}"
                     for w in outside_nt)
    return verdict, " | ".join(found), "; ".join(issues), links


def main(src=DEFAULT_IN, dest=DEFAULT_OUT):
    lex = Lexicon()
    counts = {"FIX": 0, "CHECK": 0, "OK": 0}
    with open(src, encoding="utf-8") as f, open(dest, "w", encoding="utf-8", newline="") as out:
        w = csv.writer(out)
        w.writerow(["verdict", "term", "translation", "lexicon", "issues", "logeion"])
        rows = []
        for row in csv.DictReader(f):
            verdict, lexinfo, issues, links = audit_entry(lex, row["translation"])
            counts[verdict] += 1
            rows.append([verdict, row["term"], row["translation"], lexinfo, issues, links])
        order = {"FIX": 0, "CHECK": 1, "OK": 2}
        rows.sort(key=lambda r: (order[r[0]], r[1]))
        w.writerows(rows)
    print(f"wrote {dest}: " + ", ".join(f"{k} {v}" for k, v in counts.items()))


if __name__ == "__main__":
    main(*sys.argv[1:])
