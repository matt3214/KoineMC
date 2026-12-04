"""Pick glossary terms relevant to a chunk so the prompt stays consistent."""
from __future__ import annotations

import csv
import re
from pathlib import Path

DEFAULT_PATH = Path("res/term_library/term_library_unique.csv")
AUDIT_PATH = Path("res/term_library/audit.csv")
REJECTED_PATH = Path("res/term_library/rejected.csv")  # hand-rejected generated terms
_STOP = {"to", "of", "and", "the", "with", "in", "for", "was", "by", "from", "a", "an", "on", "is", "minecraft"}


def _singular(w: str) -> str:
    """Crude English singular so "players" finds the glossary term "player"."""
    if len(w) > 4 and w.endswith("ies"):
        return w[:-3] + "y"
    if len(w) > 4 and w.endswith(("ches", "shes", "sses", "xes")):
        return w[:-2]
    if len(w) > 3 and w.endswith("s") and not w.endswith(("ss", "us", "is")):
        return w[:-1]
    return w


def _words(text: str) -> set[str]:
    return {_singular(w) for w in re.findall(r"[a-z]+", text.lower().replace("_", " "))} - _STOP


def load(path: Path = DEFAULT_PATH) -> list[tuple[str, str]]:
    """Read ``term,translation`` rows; locked overrides win when available."""
    rows: list[tuple[str, str]] = []
    if path.exists():
        with path.open(encoding="utf-8", newline="") as f:
            for row in csv.DictReader(f):
                term, greek = (row.get("term") or "").strip(), (row.get("translation") or "").strip()
                if term and greek:
                    rows.append((term.lower().replace("_", " "), greek))
    # The generated term library is uneven, so only rows the audit graded OK
    # are used; the deck's locked terms are merged in below and always win.
    rejected = _rejected()
    rows = [r for r in rows
            if r[0] not in _flagged_terms(keep_only_ok=True) and r[0] not in rejected and not _modern(r[1])]
    try:  # provided by the review-sheet work; optional until it lands
        from koine_study.overrides import merged_glossary  # type: ignore

        rows = [tuple(r) for r in merged_glossary(rows)]
    except ImportError:
        pass
    return rows


def _rejected() -> set[str]:
    if not REJECTED_PATH.exists():
        return set()
    with REJECTED_PATH.open(encoding="utf-8", newline="") as f:
        return {(row.get("term") or "").strip().lower() for row in csv.DictReader(f)}


def _modern(greek: str) -> bool:
    """True when the checker finds a hard error (Modern form, wrong gender) in a glossary term.

    Locked terms (deck words, res/overrides.csv) are merged in afterwards and are never dropped.
    """
    try:
        from koine_check import check
    except ImportError:
        return False
    return any(i.code in {"MODERN_WORD", "MODERN_FORM", "MODERN_SUFFIX", "MODERN_SPELLING", "GENDER", "MONOTONIC"}
               for i in check(greek))


def _flagged_terms(path: Path | None = None, keep_only_ok: bool = False) -> set[str]:
    """Terms the glossary audit graded FIX (Modern Greek), so they are not fed to the model."""
    path = path or AUDIT_PATH
    if not path.exists():
        return set()
    with path.open(encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        grade_col = next((c for c in reader.fieldnames or [] if c.lower() in {"grade", "verdict", "status"}), None)
        if not grade_col:
            return set()
        return {
            (row.get("term") or "").strip().lower().replace("_", " ")
            for row in reader
            if (row.get(grade_col) or "").strip().upper() in ({"FIX", "CHECK"} if keep_only_ok else {"FIX"})
        }


def relevant(terms: list[tuple[str, str]], entries: dict[str, str], limit: int = 40) -> list[tuple[str, str]]:
    """Terms whose every word appears somewhere in the chunk's keys or text.

    Multi-word terms that match fully rank first, since they are the most
    specific guidance ("powder snow" over "snow").
    """
    haystack: set[str] = set()
    for key, text in entries.items():
        haystack |= _words(key) | _words(text)
    hits = [(t, g) for t, g in terms if (w := _words(t)) and w <= haystack]
    hits.sort(key=lambda tg: -len(_words(tg[0])))
    return hits[:limit]
