"""On-disk checkpoint so any run can be stopped and resumed.

Layout of the work directory (default ``work/``):

- ``checkpoint.json``  accepted translations: key -> {"en", "greek", "model", "constructions"}
- ``failures.json``    rejected attempts: key -> {"en", "greek", "problems", "attempts"}
- ``batches.json``     submitted Batch API jobs and the keys each request covers

Every write goes through a temp file and ``os.replace`` so a crash mid-write
never corrupts the checkpoint.
"""
from __future__ import annotations

import json
import os
from pathlib import Path


def _read(path: Path, default):
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return default


def _write(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    os.replace(tmp, path)


class State:
    def __init__(self, workdir: Path):
        self.dir = Path(workdir)
        self.checkpoint: dict[str, dict] = _read(self.dir / "checkpoint.json", {})
        self.failures: dict[str, dict] = _read(self.dir / "failures.json", {})
        self.batches: list[dict] = _read(self.dir / "batches.json", [])

    def save(self) -> None:
        _write(self.dir / "checkpoint.json", self.checkpoint)
        _write(self.dir / "failures.json", self.failures)
        _write(self.dir / "batches.json", self.batches)

    # -- queries ---------------------------------------------------------
    def in_flight(self) -> set[str]:
        keys: set[str] = set()
        for b in self.batches:
            if not b.get("collected"):
                for chunk_keys in b["requests"].values():
                    keys.update(chunk_keys)
        return keys

    def pending(self, source: dict[str, str], max_attempts: int) -> dict[str, str]:
        """Entries still needing a translation.

        An entry is pending if it has no accepted translation, or the English
        changed since it was translated (a new Minecraft version). Entries in an
        uncollected batch, or that failed ``max_attempts`` times, are skipped.
        """
        busy = self.in_flight()
        out: dict[str, str] = {}
        for key, en in source.items():
            done = self.checkpoint.get(key)
            if done and done["en"] == en:
                continue
            if key in busy:
                continue
            fail = self.failures.get(key)
            if fail and fail["en"] == en and fail["attempts"] >= max_attempts:
                continue
            out[key] = en
        return out

    def feedback_for(self, keys) -> dict[str, str]:
        return {k: "; ".join(self.failures[k]["problems"]) for k in keys if k in self.failures}

    # -- updates ---------------------------------------------------------
    def accept(self, key: str, en: str, greek: str, model: str, constructions: list[str] | None = None) -> None:
        self.checkpoint[key] = {"en": en, "greek": greek, "model": model, "constructions": constructions or []}
        self.failures.pop(key, None)

    def reject(self, key: str, en: str, greek: str | None, problems: list[str]) -> None:
        prev = self.failures.get(key)
        attempts = prev["attempts"] + 1 if prev and prev["en"] == en else 1
        self.failures[key] = {"en": en, "greek": greek, "problems": problems, "attempts": attempts}
