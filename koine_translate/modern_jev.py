"""Ask Jev whether a Greek translation is Modern rather than Koine/Ancient.

The spelling rules in koine_check catch mechanical tells (missing breathings,
μπ/ντ loan spellings) but misfire on register: "Σανίδες δρυός" is valid
polytonic with only acutes, unaccented τον occurs in ancient texts, and Modern
vocabulary can be written polytonically ("Ὁ κόσμος δὲν φορτώθηκε"). Jev reads
the words and grammar instead. One `noul` question per line, state = the Greek.

Calibrate before rejecting anything (see docs/jev-decision-models.md):

    python -m koine_translate.modern_jev --gold res/koine_gold.csv         # Jev on the gold set
    python -m koine_translate.modern_jev --eval res/koine_gold.csv         # precision/recall per threshold
    python -m koine_translate.modern_jev --file output/el_koine.json       # score a translation file

Scores are cached in res/modern_jev.json (greek text -> {"p", "model"}), so
re-running is free and thresholds can be changed offline. Needs OPENROUTER_API_KEY.
"""
from __future__ import annotations

import argparse
import csv
import json
import os
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

from .cx_match import DEFAULT_MODEL, JevClient

CACHE = Path("res/modern_jev.json")
DEFAULT_THRESHOLD = 0.5  # placeholder until --eval picks one

QUESTION = {
    "type": "noul",
    "instructions": (
        "The state field 'greek' is a short text from a video game that was meant to be translated into "
        "Koine Greek (the Greek of the New Testament, Septuagint and papyri, c. 300 BC to AD 300). "
        "Is this text Modern Greek, or does it contain Modern Greek words, particles, forms or grammar? "
        "Judge the vocabulary and grammar, not the accents: a text in Modern Greek is Modern even if it is "
        "written with polytonic accents and breathings, and a Koine text is Koine even if accents are "
        "missing or only acute. Format tokens such as %s or %1$s, untranslated proper nouns (Minecraft, "
        "Enter) and new compound words built from Ancient Greek roots for modern things do not make a text Modern."
    ),
    "criteria": {
        "true": (
            "Modern: it uses Modern Greek words or forms with no ancient standing in this sense, such as the "
            "particles να, θα, για, δεν, ας; σε + article (στο, στην); Modern nouns like μπλοκ, οθόνη (screen), "
            "κουμπί, λίστα, χωριό, σπαθί; Modern endings like -ση for -σις, neuter -ο for -ον, -ότητα for -ότης; "
            "or Modern verb forms (σκοτώθηκε, φορτώθηκε, είσαι)."
        ),
        "false": (
            "Koine or Ancient: every word and form is attested in Ancient or Koine Greek, or is a transparent "
            "coinage from Ancient roots, and the grammar is Ancient (infinitives, ἵνα clauses, participles, "
            "ancient case endings)."
        ),
    },
}


def load_cache(path: Path = CACHE) -> dict:
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}


def save_cache(cache: dict, path: Path = CACHE) -> None:
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(cache, ensure_ascii=False, indent=1, sort_keys=True), encoding="utf-8")
    os.replace(tmp, path)


def score(texts, client=None, model: str = DEFAULT_MODEL, workers: int = 8, cache_path: Path = CACHE) -> dict:
    """{greek: probability that it is Modern}. Cached texts cost nothing."""
    cache = load_cache(cache_path)
    todo = sorted({t for t in texts if t and t not in cache})
    if todo:
        client = client or JevClient(os.environ["OPENROUTER_API_KEY"])

        def one(t):
            r = client.decide(model, {"greek": t}, {"modern": QUESTION})
            return t, float(r["answers"]["modern"]["noul"]), r.get("model", model)

        with ThreadPoolExecutor(max_workers=workers) as pool:
            for n, fut in enumerate(as_completed([pool.submit(one, t) for t in todo]), 1):
                try:
                    t, p, served = fut.result()
                except Exception as e:  # left uncached; a rerun retries it
                    print(f"  failed: {e}")
                    continue
                cache[t] = {"p": round(p, 3), "model": served}
                if n % 50 == 0:
                    save_cache(cache, cache_path)
        save_cache(cache, cache_path)
    return {t: cache[t]["p"] for t in texts if t in cache}


def is_modern(text: str, threshold: float = DEFAULT_THRESHOLD, **kw) -> bool | None:
    """True/False, or None when Jev could not be reached (callers fall back to koine_check)."""
    try:
        p = score([text], **kw).get(text)
    except (KeyError, RuntimeError, OSError):
        return None
    return None if p is None else p >= threshold


def read_gold(path: Path) -> list[dict]:
    with path.open(encoding="utf-8", newline="") as f:
        return [r for r in csv.DictReader(f) if r.get("greek")]


def evaluate(gold: list[dict], probs: dict, thresholds=(0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9)) -> list[dict]:
    rows = []
    for t in thresholds:
        tp = fp = fn = tn = 0
        for r in gold:
            if r["greek"] not in probs:
                continue
            pred, real = probs[r["greek"]] >= t, r["modern"] == "1"
            tp += pred and real
            fp += pred and not real
            fn += real and not pred
            tn += not pred and not real
        rows.append({"threshold": t, "tp": tp, "fp": fp, "fn": fn, "tn": tn,
                     "precision": tp / (tp + fp) if tp + fp else None,
                     "recall": tp / (tp + fn) if tp + fn else None})
    return rows


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--gold", type=Path, help="score every line of a gold CSV (key,greek,modern,source)")
    ap.add_argument("--eval", type=Path, help="precision/recall of cached scores against a gold CSV")
    ap.add_argument("--file", type=Path, help="score a translation JSON (key -> greek)")
    ap.add_argument("--threshold", type=float, default=DEFAULT_THRESHOLD)
    ap.add_argument("--model", default=DEFAULT_MODEL)
    ap.add_argument("--workers", type=int, default=8)
    a = ap.parse_args(argv)
    if a.gold:
        probs = score([r["greek"] for r in read_gold(a.gold)], model=a.model, workers=a.workers)
        print(f"scored {len(probs)} gold lines")
    if a.eval:
        gold = read_gold(a.eval)
        probs = {t: v["p"] for t, v in load_cache().items()}
        for r in evaluate(gold, probs):
            f = lambda x: "  -  " if x is None else f"{x:.2f}"
            print(f"t={r['threshold']:.1f}  precision {f(r['precision'])}  recall {f(r['recall'])}  "
                  f"tp {r['tp']} fp {r['fp']} fn {r['fn']} tn {r['tn']}")
        wrong = [(r["modern"], probs[r["greek"]], r["greek"]) for r in gold if r["greek"] in probs
                 and (probs[r["greek"]] >= a.threshold) != (r["modern"] == "1")]
        for real, p, g in sorted(wrong, key=lambda x: x[1]):
            print(f"  wrong at {a.threshold}: gold modern={real} p={p:.2f}  {g}")
    if a.file:
        data = json.loads(a.file.read_text(encoding="utf-8"))
        probs = score(list(data.values()), model=a.model, workers=a.workers)
        flagged = {k: v for k, v in data.items() if probs.get(v, 0) >= a.threshold}
        print(f"{len(flagged)} of {len(data)} lines look Modern at threshold {a.threshold}")
        for k, v in list(flagged.items())[:40]:
            print(f"  {probs[v]:.2f}  {k}: {v}")


if __name__ == "__main__":
    main()
