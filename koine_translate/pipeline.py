"""Command line entry point: ``python -m koine_translate <command>``.

Typical flow with the Batch API (half price, results within 24h):

    python -m koine_translate batch-submit        # queue every pending entry
    python -m koine_translate batch-collect       # later: pull finished results
    python -m koine_translate batch-submit        # requeue anything that failed validation
    python -m koine_translate build               # write output/el_koine.json

Or translate synchronously, a few chunks at a time, to inspect quality first:

    python -m koine_translate run --only block.minecraft --limit 2
"""
from __future__ import annotations

import argparse
import io
import json
import sys
import time
from pathlib import Path

from . import constructions_ctx
from . import glossary as gloss
from .grouping import Chunk, make_chunks
from .placeholders import name_case_issues, problems
from .prompt import output_text, parse, request_body
from .state import State

DEFAULT_MODEL = "gpt-6.2-astra"


def load_source(path: Path, only: list[str] | None = None) -> dict[str, str]:
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    if only:
        data = {k: v for k, v in data.items() if any(k.startswith(p) for p in only)}
    return data


def plan(state: State, source: dict[str, str], args) -> list[Chunk]:
    todo = state.pending(source, args.max_attempts)
    return make_chunks(todo, size=args.chunk_size, depth=args.depth)


def build_body(chunk: Chunk, terms, state: State, args, cx=None) -> dict:
    return request_body(
        chunk,
        gloss.relevant(terms, chunk.entries),
        model=args.model,
        reasoning_effort=args.reasoning_effort,
        feedback=state.feedback_for(chunk.entries) or None,
        constructions=constructions_ctx.chunk_block(cx, chunk.entries),
    )


def apply_reply(state: State, entries: dict[str, str], reply: dict | None, model: str, error: str | None = None) -> tuple[int, int]:
    """Validate a model reply for ``entries`` and record each key. Returns (ok, bad)."""
    ok = bad = 0
    translations: dict[str, tuple[str, list]] = {}
    if reply is not None and error is None:
        try:
            translations = parse(output_text(reply))
        except (ValueError, KeyError, TypeError, json.JSONDecodeError) as e:
            error = f"unparseable reply: {e}"
    for key, en in entries.items():
        if error:
            state.reject(key, en, None, [error])
            bad += 1
            continue
        greek, ids = translations.get(key, (None, []))
        if greek is None:
            state.reject(key, en, None, ["key missing from reply"])
            bad += 1
            continue
        issues = problems(en, greek) + name_case_issues(key, greek)
        if issues:
            state.reject(key, en, greek, issues)
            bad += 1
        else:
            state.accept(key, en, greek, model, constructions_ctx.clean_ids(ids))
            ok += 1
    return ok, bad


def record_usage(state: State, reply: dict | None, batch: bool) -> None:
    """Add a reply's token counts to work/usage.json so real costs can be reported."""
    u = (reply or {}).get("usage") or {}
    path = state.dir / "usage.json"
    tot = json.loads(path.read_text()) if path.exists() else {}
    kind = "batch" if batch else "sync"
    t = tot.setdefault(kind, {"requests": 0, "input_tokens": 0, "cached_tokens": 0, "output_tokens": 0})
    t["requests"] += 1
    t["input_tokens"] += u.get("input_tokens") or 0
    t["cached_tokens"] += (u.get("input_tokens_details") or {}).get("cached_tokens") or 0
    t["output_tokens"] += u.get("output_tokens") or 0
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(tot, indent=2))


def _client():
    from dotenv import load_dotenv
    from openai import OpenAI

    load_dotenv()
    return OpenAI()


# -- commands --------------------------------------------------------------

def cmd_status(args, state: State, client=None) -> int:
    source = load_source(args.source, args.only)
    done = sum(1 for k, v in source.items() if state.checkpoint.get(k, {}).get("en") == v)
    failed = sum(1 for k, v in source.items() if state.failures.get(k, {}).get("en") == v)
    stuck = sum(
        1 for k, v in source.items()
        if state.failures.get(k, {}).get("en") == v and state.failures[k]["attempts"] >= args.max_attempts
    )
    flight = len(state.in_flight() & source.keys())
    print(f"entries:     {len(source)}")
    print(f"translated:  {done}")
    print(f"in batches:  {flight}")
    print(f"failing:     {failed} ({stuck} gave up after {args.max_attempts} attempts)")
    print(f"remaining:   {len(source) - done}")
    for b in state.batches:
        if not b.get("collected"):
            print(f"  open batch {b['id']}: {len(b['requests'])} requests, last status {b.get('status')}")
    return 0


def cmd_run(args, state: State, client=None) -> int:
    client = client or _client()
    source = load_source(args.source, args.only)
    terms = gloss.load(args.glossary)
    cx = constructions_ctx.load()
    chunks = plan(state, source, args)[: args.limit or None]
    print(f"{len(chunks)} chunks to translate")
    for i, chunk in enumerate(chunks, 1):
        body = build_body(chunk, terms, state, args, cx)
        try:
            resp = client.responses.create(**body)
            reply = resp.model_dump()
            record_usage(state, reply, batch=False)
            ok, bad = apply_reply(state, chunk.entries, reply, args.model)
        except Exception as e:  # network/API errors: record and keep going
            ok, bad = apply_reply(state, chunk.entries, None, args.model, error=f"api error: {e}")
        state.save()
        print(f"[{i}/{len(chunks)}] {chunk.id}: {ok} ok, {bad} rejected")
    return 0


def cmd_batch_submit(args, state: State, client=None) -> int:
    source = load_source(args.source, args.only)
    terms = gloss.load(args.glossary)
    cx = constructions_ctx.load()
    chunks = plan(state, source, args)[: args.limit or None]
    if not chunks:
        print("nothing pending")
        return 0
    lines, requests = [], {}
    for n, chunk in enumerate(chunks):
        custom_id = f"{n:05d}:{chunk.id}"[:64]
        requests[custom_id] = list(chunk.entries)
        lines.append(json.dumps({
            "custom_id": custom_id,
            "method": "POST",
            "url": "/v1/responses",
            "body": build_body(chunk, terms, state, args, cx),
        }, ensure_ascii=False))
    payload = ("\n".join(lines) + "\n").encode("utf-8")
    stamp = time.strftime("%Y%m%d-%H%M%S")
    local = state.dir / "batches" / f"input-{stamp}.jsonl"
    local.parent.mkdir(parents=True, exist_ok=True)
    local.write_bytes(payload)
    if args.dry_run:
        print(f"dry run: wrote {len(lines)} requests to {local}")
        return 0
    client = client or _client()
    uploaded = client.files.create(file=(local.name, io.BytesIO(payload)), purpose="batch")
    batch = client.batches.create(
        input_file_id=uploaded.id,
        endpoint="/v1/responses",
        completion_window="24h",
        metadata={"project": "koinemc"},
    )
    state.batches.append({
        "id": batch.id, "input_file": uploaded.id, "local_input": str(local),
        "model": args.model, "status": batch.status, "requests": requests, "collected": False,
    })
    state.save()
    print(f"submitted batch {batch.id}: {len(lines)} requests, {sum(map(len, requests.values()))} entries")
    return 0


def _read_file(client, file_id: str | None) -> list[dict]:
    if not file_id:
        return []
    text = client.files.content(file_id).text
    return [json.loads(line) for line in text.splitlines() if line.strip()]


def cmd_batch_collect(args, state: State, client=None) -> int:
    client = client or _client()
    source = load_source(args.source)
    open_batches = [b for b in state.batches if not b.get("collected")]
    if not open_batches:
        print("no open batches")
        return 0
    for record in open_batches:
        batch = client.batches.retrieve(record["id"])
        record["status"] = batch.status
        if batch.status not in {"completed", "failed", "expired", "cancelled"}:
            counts = getattr(batch, "request_counts", None)
            print(f"{record['id']}: {batch.status} {counts or ''}")
            continue
        results = _read_file(client, batch.output_file_id) + _read_file(client, batch.error_file_id)
        seen = set()
        ok = bad = 0
        for line in results:
            cid = line.get("custom_id")
            keys = record["requests"].get(cid)
            if keys is None:
                continue
            seen.add(cid)
            entries = {k: source[k] for k in keys if k in source}
            resp = line.get("response") or {}
            err = None
            if line.get("error"):
                err = f"batch error: {line['error']}"
            elif resp.get("status_code") != 200:
                err = f"http {resp.get('status_code')}: {json.dumps(resp.get('body'))[:200]}"
            record_usage(state, resp.get("body"), batch=True)
            o, b = apply_reply(state, entries, resp.get("body"), record["model"], error=err)
            ok, bad = ok + o, bad + b
        # Requests the batch never answered (expired/cancelled) become pending again.
        for cid, keys in record["requests"].items():
            if cid not in seen:
                for k in keys:
                    if k in source:
                        state.reject(k, source[k], None, [f"no result (batch {batch.status})"])
                        bad += 1
        record["collected"] = True
        state.save()
        print(f"{record['id']}: {batch.status}; {ok} accepted, {bad} rejected")
    return 0


def cmd_build(args, state: State, client=None) -> int:
    source = load_source(args.source)
    out = {k: state.checkpoint[k]["greek"] for k in source if state.checkpoint.get(k, {}).get("en") == source[k]}
    try:  # locked human corrections always win
        from koine_study.overrides import apply_key_overrides  # type: ignore

        out = apply_key_overrides(out)
    except ImportError:
        pass
    # Never ship an entry that breaks a format token. Koine-style findings only
    # warn here: locked overrides are hand-checked and the checker's heuristics
    # can flag valid polytonic text.
    from .placeholders import greek_problems

    for k in list(out):
        if k not in source:
            continue
        broken = problems(source[k], out[k], greek=False)
        if broken:
            print(f"dropping {k}: {'; '.join(broken)}", file=sys.stderr)
            out.pop(k)
            continue
        style = greek_problems(out[k])
        if style:
            print(f"warning {k}: {'; '.join(style)}", file=sys.stderr)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {len(out)}/{len(source)} entries to {args.output}")
    # Sidecar for the review sheet / Anki deck: which constructions each line uses.
    used = {k: state.checkpoint[k].get("constructions") for k in out if state.checkpoint.get(k, {}).get("constructions")}
    sidecar = args.output.with_name(args.output.stem + ".constructions.json")
    sidecar.write_text(json.dumps(used, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"wrote construction ids for {len(used)} entries to {sidecar}")
    return 0


def main(argv: list[str] | None = None, client=None) -> int:
    p = argparse.ArgumentParser(prog="koine_translate", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--source", type=Path, default=Path("res/lang/en_us.json"))
    p.add_argument("--workdir", type=Path, default=Path("work"))
    p.add_argument("--glossary", type=Path, default=gloss.DEFAULT_PATH)
    p.add_argument("--only", action="append", metavar="PREFIX", help="limit to keys starting with PREFIX (repeatable)")
    p.add_argument("--model", default=DEFAULT_MODEL)
    p.add_argument("--reasoning-effort", default=None, help="e.g. low, medium, high (model dependent)")
    p.add_argument("--chunk-size", type=int, default=50)
    p.add_argument("--depth", type=int, default=2, help="key segments used to group entries")
    p.add_argument("--max-attempts", type=int, default=3)
    sub = p.add_subparsers(dest="command", required=True)
    sub.add_parser("status", help="show progress")
    r = sub.add_parser("run", help="translate synchronously, checkpointing after each chunk")
    r.add_argument("--limit", type=int, default=0, help="stop after N chunks")
    s = sub.add_parser("batch-submit", help="queue pending chunks on the Batch API")
    s.add_argument("--limit", type=int, default=0, help="submit at most N chunks")
    s.add_argument("--dry-run", action="store_true", help="write the JSONL but do not upload")
    sub.add_parser("batch-collect", help="download finished batch results")
    b = sub.add_parser("build", help="write the translated lang file")
    b.add_argument("--output", type=Path, default=Path("output/el_koine.json"))
    args = p.parse_args(argv)
    state = State(args.workdir)
    handler = {
        "status": cmd_status, "run": cmd_run, "batch-submit": cmd_batch_submit,
        "batch-collect": cmd_batch_collect, "build": cmd_build,
    }[args.command]
    return handler(args, state, client)
