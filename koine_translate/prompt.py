"""Build the model request for one chunk and parse the model's reply."""
from __future__ import annotations

import json

from .grouping import Chunk

INSTRUCTIONS = """\
You translate the text of the video game Minecraft into Koine Greek, the Greek of
the New Testament and the Septuagint, for a learner who wants to live inside the
language while playing.

Rules:
- Write Koine (or, when Koine lacks a word, Attic/Classical) Greek. Never Modern
  Greek: no "να", "θα", "γιά", modern particles, or monotonic spelling.
- Use full polytonic orthography: breathings on every initial vowel and rho,
  accents, iota subscripts.
- Prefer New Testament and LXX vocabulary. Coin compounds or descriptive phrases
  for modern concepts rather than transliterating, unless a proper noun
  (Minecraft, Realms, Java) should stay as is.
- Write idiomatic, fluent Koine, the way a native Koine writer would put it,
  not a word-for-word gloss of the English ("Nothing will happen" -> "οὐδὲν
  γενήσεται", not "οὐδὲν ποιήσει"). Use the suggested constructions where they
  read naturally; they are hints, never obligations.
- Make every article and adjective agree with its noun in gender, number and
  case (τὸ ξίφος, ὁ θώραξ, ἡ μάχαιρα σιδηρᾶ). Give third-declension nouns their
  ancient forms: ὁ ἄνθραξ, ὁ θώραξ, ὁ ἀδάμας (gen. ἀδάμαντος), never the Modern
  ἄνθρακας, θώρακας, διαμάντι.
- When a glossary term is given, use exactly that word (it matches the
  learner's flashcards), inflected as the sentence needs.
- Item and block names are short noun phrases in the nominative ("Σανίδες δρυός").
  Buttons are short imperatives or nouns. Messages are natural sentences.
- Keep every format token exactly: %s, %d, %1$s, %2$s, %1, %%, § codes, line
  breaks, ~LINEBREAK~ and icon codes such as :_input_key.jump:.
  Bare %s tokens must stay in the same order; if Greek word order needs them
  reordered, that is not allowed, so rephrase instead.
- The game pastes names into %s unchanged, always in the nominative (mob and
  item names) or as indeclinable player names. So put every placeholder that
  stands for a name in a nominative slot: the subject, an apposition, or a
  "X: ..." label. Never put a preposition or an oblique article right before
  it. Death messages: "%1$s was slain by %2$s" -> "%1$s ἀπέθανεν· ἀνεῖλεν
  αὐτὸν %2$s", not "ὑπὸ %2$s". Numbers in %s or %d may follow any word.
- Keep it as brief as the English. Do not add explanations.
- Return one entry for every key you are given, with the key unchanged. Its
  "constructions" list names the construction ids you used, or is empty.

Examples:
"block.minecraft.oak_planks": "Oak Planks" -> "Σανίδες δρυός"
"gui.done": "Done" -> "Ἕτοιμον"
"gui.chatReport.send": "Send Report" -> "Ἀπόστειλον τὴν ἀγγελίαν"
"advancements.adventure.adventuring_time.description": "Discover every biome" -> "Εὑρὲ πάντα τὰ κλίματα"
"advancement.advancementNotFound": "Unknown advancement: %s" -> "Ἄγνωστος προκοπή: %s"
"entity.minecraft.sheep": "Sheep" -> "Πρόβατον"
"death.attack.mob": "%1$s was slain by %2$s" -> "%1$s ἀπέθανεν· ἀνεῖλεν αὐτὸν %2$s"
"""

SCHEMA = {
    "type": "object",
    "properties": {
        "translations": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "key": {"type": "string"},
                    "greek": {"type": "string"},
                    "constructions": {"type": "array", "items": {"type": "string"}},
                },
                "required": ["key", "greek", "constructions"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["translations"],
    "additionalProperties": False,
}


def user_message(
    chunk: Chunk,
    glossary: list[tuple[str, str]],
    feedback: dict[str, str] | None = None,
    constructions: str = "",
) -> str:
    parts = [f"Section: {chunk.group}"]
    if glossary:
        lines = "\n".join(f"{t} = {g}" for t, g in glossary)
        parts.append("Glossary. Use these renderings when the English term appears:\n" + lines)
    if constructions:
        parts.append(constructions)
    if feedback:
        lines = "\n".join(f"{k}: {why}" for k, why in feedback.items())
        parts.append("A previous attempt at some of these was rejected. Fix these problems:\n" + lines)
    parts.append("Translate these entries (JSON of key -> English):\n" + json.dumps(chunk.entries, ensure_ascii=False, indent=1))
    return "\n\n".join(parts)


def request_body(
    chunk: Chunk,
    glossary: list[tuple[str, str]],
    model: str,
    reasoning_effort: str | None = None,
    feedback: dict[str, str] | None = None,
    constructions: str = "",
) -> dict:
    """Body for ``POST /v1/responses``, usable directly or as a Batch API line."""
    body: dict = {
        "model": model,
        "instructions": INSTRUCTIONS,
        "input": user_message(chunk, glossary, feedback, constructions),
        "text": {"format": {"type": "json_schema", "name": "koine_translations", "schema": SCHEMA, "strict": True}},
        # The instructions are identical across chunks, so let the API cache them.
        "prompt_cache_key": "koinemc-translate-v1",
    }
    if reasoning_effort:
        body["reasoning"] = {"effort": reasoning_effort}
    return body


def output_text(response: dict) -> str:
    """Pull the assistant text out of a Responses API object (dict form)."""
    if response.get("output_text"):
        return response["output_text"]
    texts = []
    for item in response.get("output", []):
        if item.get("type") == "message":
            for part in item.get("content", []):
                if part.get("type") == "output_text":
                    texts.append(part.get("text", ""))
                elif part.get("type") == "refusal":
                    raise ValueError(f"model refused: {part.get('refusal')}")
    if not texts:
        raise ValueError(f"no output text (status={response.get('status')})")
    return "".join(texts)


def parse(text: str) -> dict[str, tuple[str, list]]:
    """key -> (greek, construction ids the model says it used)."""
    data = json.loads(text)
    return {row["key"]: (row["greek"], row.get("constructions") or []) for row in data["translations"]}
