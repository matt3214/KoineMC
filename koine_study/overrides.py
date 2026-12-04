"""Locked overrides that win on every re-run.

res/overrides.csv has the columns  kind,match,greek,note

  kind=key   match is a lang key; greek replaces that entry's translation
             outright, whatever the model produced.
  kind=term  match is an English glossary word; greek is the locked rendering.
             It replaces any generated glossary entry, is what prompts and Anki
             cards use, and the review sheet flags lines that seem to ignore it.
             Extra accepted forms may follow the lemma separated by "|",
             e.g.  term,sword,ἡ μάχαιρα|μαχαίρ,  (the first form is the lemma).

Call apply_key_overrides() on the final translation after every run, and use
merged_glossary() wherever the term library feeds a prompt.
"""
import csv
import re
from dataclasses import dataclass, field
from pathlib import Path

from .common import DEFAULT_OVERRIDES, nfc, strip_diacritics, GREEK_WORD_RE

FIELDS = ["kind", "match", "greek", "note"]
ARTICLES = {"ο", "η", "το", "οι", "αι", "τα"}


@dataclass
class Overrides:
    keys: dict = field(default_factory=dict)   # lang key -> greek
    terms: dict = field(default_factory=dict)  # english term (lower) -> [forms]
    notes: dict = field(default_factory=dict)  # (kind, match) -> note

    def term_lemma(self, term):
        forms = self.terms.get(term.lower())
        return forms[0] if forms else None


def load_overrides(path=DEFAULT_OVERRIDES):
    ov = Overrides()
    path = Path(path)
    if not path.exists():
        return ov
    with open(path, "r", encoding="utf-8-sig", newline="") as fh:
        for lineno, row in enumerate(csv.DictReader(fh), start=2):
            kind = (row.get("kind") or "").strip().lower()
            match = (row.get("match") or "").strip()
            greek = nfc((row.get("greek") or "").strip())
            if not kind or kind.startswith("#") or not match:
                continue
            if not greek:
                raise ValueError(f"{path}:{lineno}: override for {match!r} has no greek")
            if kind == "key":
                ov.keys[match] = greek
            elif kind == "term":
                ov.terms[match.lower()] = [f.strip() for f in greek.split("|") if f.strip()]
            else:
                raise ValueError(f"{path}:{lineno}: kind must be 'key' or 'term', got {kind!r}")
            ov.notes[(kind, match.lower() if kind == "term" else match)] = (row.get("note") or "").strip()
    return ov


def save_overrides(ov, path=DEFAULT_OVERRIDES):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(FIELDS)
        for term in sorted(ov.terms):
            w.writerow(["term", term, "|".join(ov.terms[term]), ov.notes.get(("term", term), "")])
        for key in sorted(ov.keys):
            w.writerow(["key", key, ov.keys[key], ov.notes.get(("key", key), "")])


def apply_key_overrides(translations, ov=None):
    """Return a copy of translations with every locked key forced in.

    ov defaults to res/overrides.csv, so the pipeline can call this bare.
    """
    if ov is None:
        ov = load_overrides()
    out = dict(translations)
    out.update(ov.keys)
    return out


def merged_glossary(rows, ov=None):
    """Glossary [(english, greek)] where locked terms beat generated ones.

    ov defaults to res/overrides.csv, so the pipeline can call this bare.
    """
    if ov is None:
        ov = load_overrides()
    merged = {}
    for term, greek in rows:
        merged.setdefault(term.lower(), (term, greek))
    for term, forms in ov.terms.items():
        merged[term] = (term, forms[0])
    return list(merged.values())


def _stems(form):
    """Accent-insensitive stems for a locked form, ignoring a leading article."""
    words = [strip_diacritics(w) for w in GREEK_WORD_RE.findall(form)]
    while len(words) > 1 and words[0] in ARTICLES:
        words = words[1:]
    # trim inflectional endings so μάχαιρα also matches μαχαίρας, μάχαιραν
    return [w if len(w) <= 4 else w[: max(4, len(w) - 2)] for w in words]


def locked_term_misses(english, greek, ov):
    """Locked English terms present in `english` whose Greek seems absent."""
    if not ov.terms or not greek:
        return []
    eng = "".join(c if c.isalnum() else " " for c in strip_diacritics(english))
    eng = " ".join(eng.split())
    gr_words = [strip_diacritics(w) for w in GREEK_WORD_RE.findall(greek)]
    misses = []
    for term, forms in ov.terms.items():
        if not re.search(rf"\b{re.escape(term)}(?:s|es)?\b", eng):
            continue
        found = False
        for form in forms:
            stems = _stems(form)
            if stems and all(any(g.startswith(s) for g in gr_words) for s in stems):
                found = True
                break
        if not found:
            misses.append(term)
    return misses


def import_corrections(rows, ov, note="from review sheet"):
    """Turn filled-in review sheet corrections into locked key overrides.

    rows: iterable of dicts with 'key' and 'correction'. Returns count added.
    """
    added = 0
    for row in rows:
        key = (row.get("key") or "").strip()
        fix = nfc((row.get("correction") or "").strip())
        if key and fix:
            if ov.keys.get(key) != fix:
                added += 1
            ov.keys[key] = fix
            ov.notes.setdefault(("key", key), note)
    return added
