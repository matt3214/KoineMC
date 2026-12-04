import json
from pathlib import Path
from types import SimpleNamespace

from koine_translate.grouping import group_key, make_chunks
from koine_translate.glossary import relevant
from koine_translate.pipeline import main

FIXTURE = Path(__file__).parent / "fixtures" / "en_us_sample.json"
SOURCE = json.loads(FIXTURE.read_text(encoding="utf-8"))


def fake_greek(key, en, break_keys=()):
    """Stand-in 'translation' that keeps every token, unless told to break it."""
    if key in break_keys:
        return "Ἐτελέσθη"  # drops tokens / newlines
    return "Ἑλληνικά " + en


def reply_for(entries, break_keys=(), drop_keys=()):
    rows = [{"key": k, "greek": fake_greek(k, v, break_keys)} for k, v in entries.items() if k not in drop_keys]
    text = json.dumps({"translations": rows}, ensure_ascii=False)
    return {"status": "completed", "output": [{"type": "message", "content": [{"type": "output_text", "text": text}]}]}


def entries_from_input(text):
    return json.loads(text.split("(JSON of key -> English):\n", 1)[1])


class FakeResponses:
    def __init__(self, break_keys=(), drop_keys=(), fail_first=False):
        self.calls = []
        self.break_keys, self.drop_keys, self.fail_first = break_keys, drop_keys, fail_first

    def create(self, **body):
        self.calls.append(body)
        if self.fail_first and len(self.calls) == 1:
            raise RuntimeError("connection reset")
        data = reply_for(entries_from_input(body["input"]), self.break_keys, self.drop_keys)
        return SimpleNamespace(model_dump=lambda: data)


class FakeClient:
    def __init__(self, **kw):
        self.responses = FakeResponses(**kw)


def run(tmp_path, *argv, client=None):
    return main(["--source", str(FIXTURE), "--workdir", str(tmp_path / "work"), *argv], client=client)


def checkpoint(tmp_path):
    return json.loads((tmp_path / "work" / "checkpoint.json").read_text(encoding="utf-8"))


def failures(tmp_path):
    return json.loads((tmp_path / "work" / "failures.json").read_text(encoding="utf-8"))


def test_grouping_by_prefix_and_size():
    assert group_key("block.minecraft.oak_planks") == "block.minecraft"
    assert group_key("gui.done") == "gui"
    chunks = make_chunks(SOURCE, size=2)
    assert all(len(c.entries) <= 2 for c in chunks)
    assert sum(len(c.entries) for c in chunks) == len(SOURCE)
    # Small sections in the same family are packed; families never mix.
    packed = make_chunks(SOURCE, size=50)
    gui = [c for c in packed if c.group.startswith("gui")]
    assert len(gui) == 1 and set(gui[0].entries) == {"gui.done", "gui.abuseReport.reason.narration"}
    assert all(len({k.split(".")[0] for k in c.entries}) == 1 for c in packed)


def test_large_group_split_small_group_kept_whole():
    src = {f"block.minecraft.b{i}": "x" for i in range(7)} | {f"block.other.o{i}": "y" for i in range(3)}
    chunks = make_chunks(src, size=4)
    assert [len(c.entries) for c in chunks] == [4, 3, 3]


def test_glossary_matches_whole_terms():
    terms = [("spawner", "γεννήτωρ"), ("oak", "δρῦς"), ("powder snow", "χιών"), ("narrator", "ἐξηγητής")]
    hits = dict(relevant(terms, {"block.minecraft.spawner": "Monster Spawner", "x": "Oak Planks"}))
    assert hits == {"spawner": "γεννήτωρ", "oak": "δρῦς"}


def test_glossary_reaches_the_prompt(tmp_path):
    gl = tmp_path / "g.csv"
    gl.write_text("term,translation\nspawner,γεννήτωρ\n", encoding="utf-8")
    client = FakeClient()
    run(tmp_path, "--glossary", str(gl), "--only", "block.", "run", client=client)
    assert "spawner = γεννήτωρ" in client.responses.calls[0]["input"]


def test_run_translates_everything_and_resumes(tmp_path):
    client = FakeClient()
    run(tmp_path, "--chunk-size", "3", "run", "--limit", "1", client=client)
    first = len(checkpoint(tmp_path))
    assert 0 < first < len(SOURCE)
    run(tmp_path, "--chunk-size", "3", "run", client=client)
    assert len(checkpoint(tmp_path)) == len(SOURCE)
    calls = len(client.responses.calls)
    run(tmp_path, "run", client=client)  # nothing left: no new calls
    assert len(client.responses.calls) == calls


def test_structured_output_requested(tmp_path):
    client = FakeClient()
    run(tmp_path, "--only", "gui.done", "--reasoning-effort", "low", "run", client=client)
    body = client.responses.calls[0]
    assert body["text"]["format"]["type"] == "json_schema"
    assert body["text"]["format"]["strict"] is True
    assert body["reasoning"] == {"effort": "low"}


def test_bad_translations_are_rejected_then_retried_with_feedback(tmp_path):
    bad = "accessibility.onboarding.screen.title"
    run(tmp_path, "run", client=FakeClient(break_keys={bad}, drop_keys={"gui.done"}))
    assert bad not in checkpoint(tmp_path) and "gui.done" not in checkpoint(tmp_path)
    f = failures(tmp_path)
    assert "missing" in f[bad]["problems"][0]
    assert f["gui.done"]["problems"] == ["key missing from reply"]
    retry = FakeClient()
    run(tmp_path, "run", client=retry)
    assert "A previous attempt" in retry.responses.calls[0]["input"]
    assert len(checkpoint(tmp_path)) == len(SOURCE)
    assert failures(tmp_path) == {}


def test_api_error_does_not_lose_progress(tmp_path):
    client = FakeClient(fail_first=True)
    run(tmp_path, "--chunk-size", "3", "run", client=client)
    assert 0 < len(checkpoint(tmp_path)) < len(SOURCE)
    assert any("api error" in v["problems"][0] for v in failures(tmp_path).values())


def test_gives_up_after_max_attempts(tmp_path):
    bad = "gui.done"
    for _ in range(2):
        run(tmp_path, "--max-attempts", "2", "--only", bad, "run", client=FakeClient(drop_keys={bad}))
    client = FakeClient()
    run(tmp_path, "--max-attempts", "2", "--only", bad, "run", client=client)
    assert client.responses.calls == []


def test_changed_english_is_retranslated(tmp_path):
    run(tmp_path, "run", client=FakeClient())
    src = dict(SOURCE, **{"gui.done": "Finished"})
    p = tmp_path / "en.json"
    p.write_text(json.dumps(src), encoding="utf-8")
    client = FakeClient()
    main(["--source", str(p), "--workdir", str(tmp_path / "work"), "run"], client=client)
    assert len(client.responses.calls) == 1
    assert entries_from_input(client.responses.calls[0]["input"]) == {"gui.done": "Finished"}


class FakeBatchClient:
    """Mimics files + batches: completes whatever was submitted, breaking one key."""

    def __init__(self, break_keys=()):
        self.break_keys = break_keys
        self.uploaded = {}
        self.batch = None
        self.files = SimpleNamespace(create=self._upload, content=self._content)
        self.batches = SimpleNamespace(create=self._create, retrieve=self._retrieve)

    def _upload(self, file, purpose):
        name, buf = file
        self.uploaded["file-in"] = buf.read().decode("utf-8")
        return SimpleNamespace(id="file-in")

    def _create(self, input_file_id, endpoint, completion_window, metadata):
        assert endpoint == "/v1/responses"
        self.batch = SimpleNamespace(id="batch-1", status="in_progress", output_file_id=None, error_file_id=None)
        return self.batch

    def _retrieve(self, batch_id):
        return self.batch

    def finish(self):
        out = []
        for line in self.uploaded["file-in"].splitlines():
            req = json.loads(line)
            body = reply_for(entries_from_input(req["body"]["input"]), self.break_keys)
            out.append(json.dumps({"custom_id": req["custom_id"], "response": {"status_code": 200, "body": body}, "error": None}))
        self.uploaded["file-out"] = "\n".join(out)
        self.batch.status, self.batch.output_file_id = "completed", "file-out"

    def _content(self, file_id):
        return SimpleNamespace(text=self.uploaded[file_id])


def test_batch_submit_collect_and_build(tmp_path):
    bad = "commands.give.success.single"
    client = FakeBatchClient(break_keys={bad})
    run(tmp_path, "batch-submit", client=client)
    # In-flight keys are not resubmitted.
    run(tmp_path, "batch-submit", client=client)
    assert len(client.uploaded["file-in"].splitlines()) == len(make_chunks(SOURCE))
    run(tmp_path, "batch-collect", client=client)  # still running: nothing happens
    assert checkpoint(tmp_path) == {}
    client.finish()
    run(tmp_path, "batch-collect", client=client)
    assert len(checkpoint(tmp_path)) == len(SOURCE) - 1
    assert bad in failures(tmp_path)

    out = tmp_path / "el_koine.json"
    run(tmp_path, "build", "--output", str(out))
    built = json.loads(out.read_text(encoding="utf-8"))
    assert len(built) == len(SOURCE) - 1
    assert built["gui.abuseReport.reason.narration"].endswith("%s: %s")


def test_batch_dry_run_writes_valid_jsonl(tmp_path):
    run(tmp_path, "batch-submit", "--dry-run")
    files = list((tmp_path / "work" / "batches").glob("input-*.jsonl"))
    lines = [json.loads(l) for l in files[0].read_text(encoding="utf-8").splitlines()]
    assert all(l["url"] == "/v1/responses" and l["method"] == "POST" for l in lines)
    assert len({l["custom_id"] for l in lines}) == len(lines)


def test_audit_fix_rows_are_not_used(tmp_path, monkeypatch):
    from koine_translate import glossary
    gl = tmp_path / "g.csv"
    gl.write_text("term,translation\nserver,διακομιστής\nsheep,πρόβατον\n", encoding="utf-8")
    audit = tmp_path / "audit.csv"
    audit.write_text("term,translation,grade\nserver,διακομιστής,FIX\nsheep,πρόβατον,OK\n", encoding="utf-8")
    monkeypatch.setattr(glossary, "AUDIT_PATH", audit)
    monkeypatch.chdir(tmp_path)  # keep res/overrides.csv and curriculum locks out of this check
    assert [t for t, _ in glossary.load(gl)] == ["sheep"]


def test_koine_checker_rejections_are_used_when_present(monkeypatch):
    import sys
    from types import ModuleType
    from koine_translate.placeholders import problems
    mod = ModuleType("koine_check")
    Issue = lambda code, word, message: SimpleNamespace(code=code, word=word, message=message)
    mod.check = lambda text: [Issue("MODERN_PARTICLE", "να", "modern")] if "να" in text.split() else [Issue("CHECK_WORD", "x", "?"), Issue("LATIN", "Enter", "latin")]
    monkeypatch.setitem(sys.modules, "koine_check", mod)
    assert problems("Done", "Ἐτελέσθη") == []
    assert problems("To enable", "για να") == ["greek MODERN_PARTICLE: να (modern)"]


class FakeCx:
    def describe(self, cid):
        if cid != "S27":
            raise KeyError(cid)
        return f"[{cid}] passive agent"


def fake_ctx():
    from koine_translate.constructions_ctx import Context
    return Context(FakeCx(), {
        "a": {"en": "%1$s was slain by %2$s", "ids": ["S27"], "why": "passive agent"},
        "b": {"en": "%1$s was shot by %2$s", "ids": ["S27"], "why": ""},
        "c": {"en": "Done", "ids": [], "why": ""},
        "death.attack.mob": {"en": "%1$s was slain by %2$s", "ids": ["S27"], "why": "passive agent"},
    })


def test_constructions_block_grouped_per_chunk():
    from koine_translate.constructions_ctx import chunk_block
    ctx = fake_ctx()
    block = chunk_block(ctx, {"a": "%1$s was slain by %2$s", "b": "%1$s was shot by %2$s", "c": "Done"})
    assert block.count("[S27] passive agent") == 1
    assert "fits: a, b" in block
    assert chunk_block(ctx, {"c": "Done"}) == ""
    assert chunk_block(ctx, {"a": "changed English"}) == ""  # stale match ignored
    assert chunk_block(None, {"a": "x"}) == ""
def test_constructions_reach_prompt_and_are_stored(tmp_path, monkeypatch):
    from koine_translate import constructions_ctx
    monkeypatch.setattr(constructions_ctx, "load", fake_ctx)

    class CxResponses(FakeResponses):
        def create(self, **body):
            self.calls.append(body)
            entries = entries_from_input(body["input"])
            rows = [{"key": k, "greek": "Ἑ " + v, "constructions": ["S27", "bogus id"] if " by " in v else []}
                    for k, v in entries.items()]
            data = {"output": [{"type": "message", "content": [{"type": "output_text", "text": json.dumps({"translations": rows})}]}]}
            return SimpleNamespace(model_dump=lambda: data)

    client = FakeClient()
    client.responses = CxResponses()
    src = tmp_path / "en.json"
    src.write_text(json.dumps({"death.attack.mob": "%1$s was slain by %2$s", "gui.done": "Done"}), encoding="utf-8")
    args = ["--source", str(src), "--workdir", str(tmp_path / "work")]
    main(args + ["run"], client=client)
    assert "[S27] passive agent" in "".join(c["input"] for c in client.responses.calls)
    assert all("constructions" in c["text"]["format"]["schema"]["properties"]["translations"]["items"]["required"]
               for c in client.responses.calls)
    cp = checkpoint(tmp_path)
    assert cp["death.attack.mob"]["constructions"] == ["S27"]
    assert cp["gui.done"]["constructions"] == []
    out = tmp_path / "out" / "el_koine.json"
    main(args + ["build", "--output", str(out)])
    side = json.loads((tmp_path / "out" / "el_koine.constructions.json").read_text(encoding="utf-8"))
    assert side == {"death.attack.mob": ["S27"]}


class FakeJev:
    """Answers each noul question: S27 is likely for 'by' lines, everything else unlikely."""

    def __init__(self, fail_key=None):
        self.calls, self.fail_key, self.failed = [], fail_key, False

    def decide(self, model, state, qs):
        self.calls.append((model, state, qs))
        if state["lang_key"] == self.fail_key and not self.failed:
            self.failed = True
            raise RuntimeError("HTTP 500")
        by = " by " in state["english"]
        answers = {cid: {"type": "noul", "noul": (0.83 if by and cid == "S27" else 0.6 if by and cid == "C1" else 0.02)} for cid in qs}
        return {"model": "typesafe/jev-1.14-20261014", "answers": answers}


def test_cx_match_with_jev_resumes_thresholds_and_evaluates(tmp_path):
    from koine_translate import cx_match
    book_rows = [{"id": "S27", "name": "ὑπό + gen", "meaning": "by X", "short_examples": [{"greek": "ὑπὸ αὐτοῦ", "english": "by him"}]},
                 {"id": "C1", "name": "μέν … δέ", "meaning": "some …, others …", "short_examples": []}]
    book = tmp_path / "book.json"
    book.write_text(json.dumps(book_rows), encoding="utf-8")
    out = tmp_path / "m.json"
    jev = FakeJev(fail_key="death.attack.mob")
    argv = ["--source", str(FIXTURE), "--book", str(book), "--out", str(out), "--workers", "2"]
    cx_match.main(argv, client=jev)
    m = json.loads(out.read_text(encoding="utf-8"))
    assert "death.attack.mob" not in m  # failed, stays pending
    assert m["gui.done"]["model"] == "skipped: short label"  # 1 word: no API call
    assert all(state["lang_key"] != "gui.done" for _, state, _ in jev.calls)
    _, state, qs = jev.calls[0]
    assert set(qs) == {"S27", "C1"} and qs["S27"]["type"] == "noul"
    assert "ὑπό + gen (in English: by X). Example: ὑπὸ αὐτοῦ = by him" in qs["S27"]["instructions"]
    assert set(qs["S27"]["criteria"]) == {"true", "false"}

    cx_match.main(argv, client=jev)  # resume picks up the failed line
    m = json.loads(out.read_text(encoding="utf-8"))
    assert set(m) == set(SOURCE)
    assert m["death.attack.mob"]["ids"] == ["S27", "C1"]
    assert m["death.attack.mob"]["p"] == {"S27": 0.83, "C1": 0.6}
    assert m["death.attack.mob"]["model"] == "typesafe/jev-1.14-20261014"

    cx_match.main(argv + ["--rethreshold", "--threshold", "0.7"])
    assert json.loads(out.read_text(encoding="utf-8"))["death.attack.mob"]["ids"] == ["S27"]

    gold = tmp_path / "gold.csv"
    gold.write_text("key,english,ids\ndeath.attack.mob,x,S27\naccessibility.onboarding.screen.title,x,\n", encoding="utf-8")
    rows = {r["threshold"]: r for r in cx_match.evaluate(json.loads(out.read_text(encoding="utf-8")), cx_match.read_gold(gold))}
    assert rows[0.5]["tp"] == 1 and rows[0.5]["fp"] == 1 and rows[0.5]["precision"] == 0.5
    assert rows[0.7]["precision"] == 1.0 and rows[0.7]["recall"] == 1.0
    assert rows[0.9]["recall"] == 0.0


def test_question_groups_stay_under_size_limit():
    from koine_translate import cx_match
    qs = {f"C{i}": {"type": "noul", "instructions": "x" * 900, "criteria": {"true": "y", "false": "n"}} for i in range(100)}
    groups = cx_match.split_questions(qs, limit=30_000)
    assert len(groups) > 1 and sum(map(len, groups)) == 100
    assert all(len(json.dumps(g).encode()) < 31_000 for g in groups)


def test_gold_template_skips_labels(tmp_path):
    from koine_translate import cx_match
    out = tmp_path / "g.csv"
    n = cx_match.write_gold_template(SOURCE, out, 100, min_words=3)
    import csv
    keys = [r["key"] for r in csv.DictReader(out.open(encoding="utf-8", newline=""))]
    assert n == len(keys) and "gui.done" not in keys and "death.attack.mob" in keys


def test_build_keeps_style_flags_but_drops_placeholder_breaks(tmp_path, monkeypatch, capsys):
    import sys
    from types import ModuleType
    run(tmp_path, "run", client=FakeClient())
    mod = ModuleType("koine_check")
    mod.check = lambda text: [SimpleNamespace(code="MONOTONIC", word="x", message="m")]
    monkeypatch.setitem(sys.modules, "koine_check", mod)
    out = tmp_path / "o.json"
    run(tmp_path, "build", "--output", str(out))
    assert len(json.loads(out.read_text(encoding="utf-8"))) == len(SOURCE)
    assert "warning" in capsys.readouterr().err


def test_name_case_flags_oblique_before_name():
    from koine_translate.placeholders import name_case_issues
    assert name_case_issues("death.attack.mob", "%1$s ἀνῃρέθη ὑπὸ %2$s")
    assert name_case_issues("death.attack.mob", "%1$s ἀπέκτεινεν διὰ τοῦ %3$s")
    assert not name_case_issues("death.attack.mob", "%1$s ἀπέθανεν· ἀνεῖλεν αὐτὸν %2$s")
    assert not name_case_issues("commands.worldborder.set", "Τὸ ὅριον ὡρίσθη εἰς %s")
