"""Construction-grammar hints from *Koine at a Glance*, one block per chunk.

``constructions.Constructions`` (from the Koine-quality work) matches each
lang line to the book's constructions. A chunk of 50 lines often hits the same
construction many times, so this module describes each construction once and
lists which keys it applies to, instead of repeating the block per line.
Optional: when the module or its data files are missing, no block is added.
"""
from __future__ import annotations

import re

_ID = re.compile(r"^[A-Z]\d+$")


def load():
    try:
        from constructions import Constructions  # type: ignore

        return Constructions()
    except (ImportError, FileNotFoundError):
        return None


def chunk_block(cx, entries: dict[str, str]) -> str:
    if cx is None:
        return ""
    rules: dict[str, dict] = {}  # hint -> {"ids": [...], "keys": [...]}
    ids: list[str] = []
    for key, en in entries.items():
        for m in cx.select(key, en):
            r = rules.setdefault(m.hint, {"ids": list(m.ids), "keys": []})
            r["keys"].append(key)
            ids.extend(i for i in m.ids if i not in ids)
    if not rules:
        return ""
    parts = [
        "Koine constructions to prefer for some of these lines. For every entry, list in "
        '"constructions" the ids you actually used (e.g. ["S27"]), or [] if none.',
        "Rules:",
    ]
    for hint, r in rules.items():
        parts.append(f"- {hint} [{', '.join(r['ids'])}] applies to: {', '.join(r['keys'])}")
    parts.append("The constructions, with examples from the book:")
    parts.extend(cx.describe(i) for i in ids)
    return "\n".join(parts)


def clean_ids(ids) -> list[str]:
    """Keep only well-formed construction ids, deduplicated, in order."""
    out: list[str] = []
    for i in ids or []:
        if isinstance(i, str) and _ID.match(i.strip()) and i.strip() not in out:
            out.append(i.strip())
    return out
