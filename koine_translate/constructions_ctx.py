"""Construction-grammar hints from *Koine at a Glance*, one block per chunk.

Which constructions fit which line is decided by an LLM pass
(``python -m koine_translate.cx_match``), saved in
``res/constructions/llm_matches.json``. This module turns those matches into
one prompt block per chunk: each construction is described once (with the
book's examples, via ``constructions.Constructions.describe``) and the block
lists which keys it fits and why. Lines with no match add nothing. When the
matches file or the constructions module is missing, no block is added.
"""
from __future__ import annotations

import re

from .cx_match import load_matches

_ID = re.compile(r"^[A-Z]\d+$")


class Context:
    def __init__(self, cx, matches: dict[str, dict]):
        self.cx, self.matches = cx, matches


def load():
    matches = load_matches()
    if not matches:
        return None
    try:
        from constructions import Constructions  # type: ignore

        return Context(Constructions(), matches)
    except (ImportError, FileNotFoundError):
        return None


def chunk_block(ctx, entries: dict[str, str]) -> str:
    if ctx is None:
        return ""
    by_id: dict[str, list[str]] = {}
    for key, en in entries.items():
        m = ctx.matches.get(key)
        if not m or m.get("en") != en:
            continue
        for cid in m.get("ids", []):
            by_id.setdefault(cid, []).append(f"{key} ({m['why']})" if m.get("why") else key)
    if not by_id:
        return ""
    parts = [
        "Koine constructions that fit some of these lines. Use them where natural; for every entry, "
        'list in "constructions" the ids you actually used (e.g. ["S27"]), or [] if none.',
    ]
    for cid, keys in by_id.items():
        try:
            parts.append(ctx.cx.describe(cid))
        except KeyError:
            continue
        parts.append("  fits: " + "; ".join(keys))
    return "\n".join(parts)


def clean_ids(ids) -> list[str]:
    """Keep only well-formed construction ids, deduplicated, in order."""
    out: list[str] = []
    for i in ids or []:
        if isinstance(i, str) and _ID.match(i.strip()) and i.strip() not in out:
            out.append(i.strip())
    return out
