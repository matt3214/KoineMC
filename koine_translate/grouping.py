"""Split the lang file into chunks of related entries.

Entries that share a key prefix (``block.minecraft``, ``gui.abuseReport``)
share vocabulary and context, so sending them together gives the model a
coherent picture and keeps word choice consistent within a section.
"""
from __future__ import annotations

from dataclasses import dataclass, field


@dataclass
class Chunk:
    id: str
    group: str
    entries: dict[str, str] = field(default_factory=dict)


def group_key(key: str, depth: int = 2) -> str:
    """``block.minecraft.oak_planks`` -> ``block.minecraft`` at depth 2."""
    parts = key.split(".")
    return ".".join(parts[: min(depth, max(1, len(parts) - 1))])


def make_chunks(entries: dict[str, str], size: int = 50, depth: int = 2) -> list[Chunk]:
    """Group ``entries`` by key prefix and pack the groups into chunks of ``size``.

    A group larger than ``size`` is split. Small groups that share a top-level
    segment (``gui.abuseReport`` and ``gui.chatReport``) are packed together so
    the lang file's hundreds of tiny sections do not each cost a request. A
    small group is never split across two chunks.
    """
    groups: dict[str, dict[str, str]] = {}
    for key, text in entries.items():
        groups.setdefault(group_key(key, depth), {})[key] = text

    families: dict[str, list[str]] = {}
    for name in groups:
        families.setdefault(name.split(".")[0], []).append(name)

    chunks: list[Chunk] = []

    def emit(names: list[str], items: list[tuple[str, str]]) -> None:
        chunks.append(Chunk(id=f"{names[0]}#{len(chunks)}", group=", ".join(names), entries=dict(items)))

    for family, names in families.items():
        cur_names: list[str] = []
        cur_items: list[tuple[str, str]] = []
        for name in names:
            items = list(groups[name].items())
            if len(items) > size:
                for start in range(0, len(items), size):
                    emit([name], items[start : start + size])
                continue
            if len(cur_items) + len(items) > size:
                emit(cur_names, cur_items)
                cur_names, cur_items = [], []
            cur_names.append(name)
            cur_items.extend(items)
        if cur_items:
            emit(cur_names, cur_items)
    return chunks
