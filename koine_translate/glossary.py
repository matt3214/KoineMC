"""Pick glossary terms relevant to a chunk so the prompt stays consistent."""
from __future__ import annotations

import csv
import re
from pathlib import Path

DEFAULT_PATH = Path("res/term_library/term_library_unique.csv")
_STOP = {"to", "of", "and", "the", "with", "in", "for", "was", "by", "from", "a", "an", "on", "is", "minecraft"}


def _words(text: str) -> set[str]:
    return set(re.findall(r"[a-z]+", text.lower().replace("_", " "))) - _STOP


def load(path: Path = DEFAULT_PATH) -> list[tuple[str, str]]:
    """Read ``term,translation`` rows; locked overrides win when available."""
    rows: list[tuple[str, str]] = []
    if path.exists():
        with path.open(encoding="utf-8", newline="") as f:
            for row in csv.DictReader(f):
                term, greek = (row.get("term") or "").strip(), (row.get("translation") or "").strip()
                if term and greek:
                    rows.append((term.lower().replace("_", " "), greek))
    try:  # provided by the review-sheet work; optional until it lands
        from koine_study.overrides import merged_glossary  # type: ignore

        rows = [tuple(r) for r in merged_glossary(rows)]
    except ImportError:
        pass
    return rows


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
