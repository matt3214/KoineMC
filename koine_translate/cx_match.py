"""Decide with Jev which *Koine at a Glance* constructions fit each lang line.

Jev (TypeSafe's decision model on OpenRouter) takes a piece of state and a set
of typed questions and returns typed answers with probabilities. For each lang
line we send the line as state and one yes/no ("noul") question per catalogue
entry (C1-C49 constructions, S1-S79 style patterns), each described by its
name, meaning and an example from the book. Every construction whose
probability clears ``--threshold`` is recorded for that line. The catalogue is
split across a few requests per line so each stays under Jev's ~32 KB
short-context limit.

Results are checkpointed to ``res/constructions/llm_matches.json``
(key -> {"en", "ids", "p", "model"}), so a run can be stopped and resumed, and
lines whose English changes are re-examined. The translator reads this file to
decide which constructions go in each chunk's prompt.

Calibrate before trusting it (probabilities are calibrated only on average):

    python -m koine_translate.cx_match --gold-template res/constructions/gold.csv   # 150 lines to label
    # ... hand-fill the ids column ...
    python -m koine_translate.cx_match --only res/constructions/gold.csv            # Jev on those lines
    python -m koine_translate.cx_match --eval res/constructions/gold.csv            # precision/recall per threshold
    python -m koine_translate.cx_match --rethreshold --threshold 0.7                # apply the chosen cut
    python -m koine_translate.cx_match --threshold 0.7                              # then everything else

Needs OPENROUTER_API_KEY. See docs/jev-decision-models.md.
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import random
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

BOOK = Path("res/constructions/constructions.json")
MATCHES = Path("res/constructions/llm_matches.json")
DECISIONS_URL = "https://openrouter.ai/api/alpha/decisions"
DEFAULT_MODEL = "~typesafe/jev-latest"
KEEP_P = 0.1  # probabilities stored per line, so --threshold can be re-tuned offline (see `eval`)
MAX_REQUEST_BYTES = 30_000  # Jev switches to slower, less accurate long-context mode past ~32 KB

QUESTION = (
    "The state is one line of text from the video game Minecraft that will be translated into "
    "Koine Greek. Would a skilled Koine writer naturally use this construction to render this "
    "line idiomatically? Construction: {desc}"
)
YES = "Yes: this construction fits the meaning and syntax of the line and a natural Koine rendering would use it."
NO = "No: the line does not call for it (e.g. it is a short label or name, or only a word overlaps)."


def describe(e: dict) -> str:
    s = f"{e['name']}"
    if e.get("meaning"):
        s += f" (in English: {e['meaning']})"
    ex = (e.get("short_examples") or [None])[0]
    if ex:
        s += f". Example: {ex['greek']} = {ex['english']}"
    return s


def questions(book: list[dict]) -> dict[str, dict]:
    return {
        e["id"]: {"type": "noul", "instructions": QUESTION.format(desc=describe(e)), "criteria": {"true": YES, "false": NO}}
        for e in book
    }


def split_questions(qs: dict[str, dict], limit: int = MAX_REQUEST_BYTES) -> list[dict[str, dict]]:
    """Group questions so each request body stays under ``limit`` bytes."""
    groups: list[dict[str, dict]] = [{}]
    size = 0
    for name, q in qs.items():
        n = len(json.dumps({name: q}, ensure_ascii=False).encode("utf-8"))
        if groups[-1] and size + n > limit:
            groups.append({})
            size = 0
        groups[-1][name] = q
        size += n
    return groups


def load_matches(path: Path = MATCHES) -> dict[str, dict]:
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return {}


def save_matches(matches: dict, path: Path = MATCHES) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(matches, ensure_ascii=False, indent=1, sort_keys=True), encoding="utf-8")
    os.replace(tmp, path)


def pending(source: dict[str, str], matches: dict[str, dict]) -> dict[str, str]:
    return {k: v for k, v in source.items() if matches.get(k, {}).get("en") != v}


class JevClient:
    """Minimal client for OpenRouter's Decisions API, with retry and backoff."""

    def __init__(self, api_key: str, url: str = DECISIONS_URL, retries: int = 5):
        self.api_key, self.url, self.retries = api_key, url, retries

    def decide(self, model: str, state: dict, qs: dict) -> dict:
        body = json.dumps({"model": model, "state": state, "questions": qs}).encode("utf-8")
        for attempt in range(self.retries):
            req = urllib.request.Request(self.url, data=body, method="POST", headers={
                "Authorization": f"Bearer {self.api_key}", "Content-Type": "application/json",
            })
            wait = None
            try:
                with urllib.request.urlopen(req, timeout=60) as r:
                    return json.loads(r.read())
            except urllib.error.HTTPError as e:
                # 402 here is OpenRouter's in-flight budget limit, which clears on its own.
                if e.code not in (402, 408, 429) and e.code < 500 or attempt == self.retries - 1:
                    raise RuntimeError(f"HTTP {e.code}: {e.read()[:300]!r}") from e
                ra = e.headers.get("Retry-After", "")
                wait = float(ra) if ra.replace(".", "", 1).isdigit() else None
            except (urllib.error.URLError, TimeoutError):
                if attempt == self.retries - 1:
                    raise
            time.sleep(wait if wait is not None else min(30.0, 2 ** attempt) + random.random())
        raise RuntimeError("unreachable")


def examine(client, model: str, key: str, en: str, groups: list[dict], threshold: float) -> dict:
    probs: dict[str, float] = {}
    served = model
    for qs in groups:
        resp = client.decide(model, {"lang_key": key, "english": en}, qs)
        served = resp.get("model", served)
        for name, ans in resp.get("answers", {}).items():
            if isinstance(ans, dict) and isinstance(ans.get("noul"), (int, float)):
                probs[name] = float(ans["noul"])
    if not probs:
        raise RuntimeError("no answers in response")
    kept = sorted(((p, cid) for cid, p in probs.items() if p >= KEEP_P), reverse=True)
    return {
        "en": en,
        "ids": [cid for p, cid in kept if p >= threshold],
        "p": {cid: round(p, 3) for p, cid in kept},
        "model": served,
    }


def run(source, book, client, model, path, threshold=0.5, min_words=3, workers=8, limit=0) -> None:
    matches = load_matches(path)
    todo = pending(source, matches)
    # Bare labels ("Oak Planks", "Done") never call for a construction: skip the API.
    for k, v in list(todo.items()):
        if len(v.split()) < min_words:
            matches[k] = {"en": v, "ids": [], "p": {}, "model": "skipped: short label"}
            del todo[k]
    save_matches(matches, path)
    items = list(todo.items())[: limit or None]
    groups = split_questions(questions(book))
    print(f"{len(items)} lines to examine, {len(groups)} Jev requests each, {workers} at a time")
    lock = threading.Lock()
    done = failed = hits = 0
    with ThreadPoolExecutor(max_workers=workers) as pool:
        futures = {pool.submit(examine, client, model, k, v, groups, threshold): k for k, v in items}
        for fut in as_completed(futures):
            key = futures[fut]
            try:
                result = fut.result()
            except Exception as e:  # leave pending; a rerun retries it
                failed += 1
                print(f"  {key}: {e}")
                continue
            with lock:
                matches[key] = result
                done += 1
                hits += bool(result["ids"])
                if done % 25 == 0 or done == len(items):
                    save_matches(matches, path)
                    print(f"  {done}/{len(items)} examined, {hits} with constructions, {failed} failed")
    save_matches(matches, path)
    print(f"done: {done} examined, {hits} with constructions, {failed} failed (rerun to retry)")


def rethreshold(matches: dict, threshold: float) -> None:
    """Recompute every line's ids from its stored probabilities."""
    for m in matches.values():
        m["ids"] = [cid for cid, p in sorted(m.get("p", {}).items(), key=lambda x: -x[1]) if p >= threshold]


def read_gold(path: Path) -> dict[str, set[str]]:
    """CSV with columns key,ids where ids is space-separated (blank = none apply)."""
    with path.open(encoding="utf-8", newline="") as f:
        return {r["key"]: set((r.get("ids") or "").split()) for r in csv.DictReader(f) if r.get("key")}


def evaluate(matches: dict, gold: dict[str, set[str]], thresholds=(0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9)) -> list[dict]:
    """Micro precision/recall over (line, construction) pairs at each threshold."""
    rows = []
    keys = [k for k in gold if k in matches]
    for t in thresholds:
        tp = fp = fn = 0
        for k in keys:
            pred = {cid for cid, p in matches[k].get("p", {}).items() if p >= t}
            tp += len(pred & gold[k])
            fp += len(pred - gold[k])
            fn += len(gold[k] - pred)
        prec = tp / (tp + fp) if tp + fp else None
        rec = tp / (tp + fn) if tp + fn else None
        rows.append({"threshold": t, "tp": tp, "fp": fp, "fn": fn, "precision": prec, "recall": rec, "lines": len(keys)})
    return rows


def write_gold_template(source: dict[str, str], path: Path, n: int, min_words: int, seed: int = 0) -> int:
    """Random sample of non-label lines for hand labelling (fill the ids column)."""
    pool = sorted(k for k, v in source.items() if len(v.split()) >= min_words)
    keys = random.Random(seed).sample(pool, min(n, len(pool)))
    with path.open("w", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        w.writerow(["key", "english", "ids"])
        for k in sorted(keys):
            w.writerow([k, source[k], ""])
    return len(keys)


def main(argv=None, client=None) -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--source", type=Path, default=Path("res/lang/en_us.json"))
    p.add_argument("--book", type=Path, default=BOOK)
    p.add_argument("--out", type=Path, default=MATCHES)
    p.add_argument("--model", default=DEFAULT_MODEL, help="Jev model on OpenRouter (default: latest)")
    p.add_argument("--threshold", type=float, default=0.5, help="minimum probability to record a construction")
    p.add_argument("--min-words", type=int, default=3, help="lines shorter than this are skipped as labels")
    p.add_argument("--workers", type=int, default=8)
    p.add_argument("--limit", type=int, default=0, help="examine at most N lines")
    p.add_argument("--only", type=Path, help="examine only the keys listed in this gold CSV")
    p.add_argument("--gold-template", type=Path, help="write a CSV of sample lines to hand-label, then exit")
    p.add_argument("--sample", type=int, default=150, help="lines in the gold template")
    p.add_argument("--eval", type=Path, help="score stored matches against a labelled gold CSV, then exit")
    p.add_argument("--rethreshold", action="store_true", help="recompute ids from stored probabilities at --threshold, then exit")
    args = p.parse_args(argv)
    source = json.loads(args.source.read_text(encoding="utf-8"))
    if args.gold_template:
        n = write_gold_template(source, args.gold_template, args.sample, args.min_words)
        print(f"wrote {n} lines to {args.gold_template}; fill the ids column (space-separated, blank = none)")
        return 0
    if args.eval:
        for r in evaluate(load_matches(args.out), read_gold(args.eval)):
            f = lambda x: "  n/a" if x is None else f"{x:5.2f}"
            print(f"t={r['threshold']:.1f}  precision {f(r['precision'])}  recall {f(r['recall'])}  "
                  f"tp {r['tp']} fp {r['fp']} fn {r['fn']}  ({r['lines']} lines)")
        return 0
    if args.rethreshold:
        matches = load_matches(args.out)
        rethreshold(matches, args.threshold)
        save_matches(matches, args.out)
        print(f"ids recomputed at threshold {args.threshold}")
        return 0
    if args.only:
        source = {k: v for k, v in source.items() if k in read_gold(args.only)}
    if client is None:
        from dotenv import load_dotenv

        load_dotenv()
        client = JevClient(os.environ["OPENROUTER_API_KEY"])
    book = json.loads(args.book.read_text(encoding="utf-8"))
    run(source, book, client, args.model, args.out, args.threshold, args.min_words, args.workers, args.limit)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
