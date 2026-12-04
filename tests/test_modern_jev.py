from pathlib import Path

from koine_translate import modern_jev


class FakeClient:
    def __init__(self):
        self.calls = 0

    def decide(self, model, state, qs):
        self.calls += 1
        assert set(qs) == {"modern"} and qs["modern"]["type"] == "noul"
        return {"model": "fake-jev", "answers": {"modern": {"noul": 0.9 if "να" in state["greek"].split() else 0.1}}}


def test_score_caches_and_evaluates(tmp_path):
    cache = tmp_path / "c.json"
    client = FakeClient()
    texts = ["για να δεις", "Σανίδες δρυός"]
    probs = modern_jev.score(texts, client=client, cache_path=cache)
    assert probs == {"για να δεις": 0.9, "Σανίδες δρυός": 0.1}
    modern_jev.score(texts, client=client, cache_path=cache)
    assert client.calls == 2  # second run served from cache
    gold = [{"greek": "για να δεις", "modern": "1"}, {"greek": "Σανίδες δρυός", "modern": "0"}]
    row = next(r for r in modern_jev.evaluate(gold, probs) if r["threshold"] == 0.5)
    assert row["precision"] == 1.0 and row["recall"] == 1.0


def test_gold_set_is_balanced():
    gold = modern_jev.read_gold(Path("res/koine_gold.csv"))
    n_modern = sum(r["modern"] == "1" for r in gold)
    assert len(gold) > 150 and 0.3 < n_modern / len(gold) < 0.7
