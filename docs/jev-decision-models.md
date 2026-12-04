# Jev and decision models: working notes

Researched 2026-12-04 from OpenRouter's Jev docs, cookbook and blog (links at the end). Used by `koine_translate/cx_match.py` to decide which *Koine at a Glance* constructions fit each Minecraft line.

## What a decision model is

- Jev (by TypeSafe) is a "System One" **decision model**, not an LLM. You send **state** (your data) and typed **questions**. It returns typed **answers** with probabilities, and never text, reasoning or explanations.
- Its architecture and weights are unpublished. Don't assume it is an embedding classifier.
- Probabilities are calibrated **only on average**. 0.8 means right about 80% of the time across many answers of that kind. Any single answer can still be wrong.
- Outputs are slightly **stochastic**: the same call can return 0.42 and then 0.44. Set thresholds as bands and don't depend on the second decimal. No temperature or seed parameter is documented.
- Questions in one request are answered **independently and in parallel**, and they can't see each other's answers.

## Question types

| type | criteria | answer |
|---|---|---|
| `noul` | `{"true": "...", "false": "..."}` | `{"noul": 0.96}`, the probability of true |
| `choice` | `{option: description}`, single select | `choice`, `confidence`, `probabilities` |
| `score` | ordered list of levels | `score`, `confidence`, `probabilities`, `legend` |
| `box` (1.14 only) | none | image bounding box. Not useful for text. |

`confidence` on choice and score measures how concentrated the distribution is, not how likely the answer is to be correct. **Multi-label** ("zero or more of N") means one `noul` per label.

## API

- `POST https://openrouter.ai/api/alpha/decisions` with header `Authorization: Bearer $OPENROUTER_API_KEY`. The body is `{"model", "state", "questions": {name: {type, instructions, criteria}}}`.
- Chat-completions SDKs, including the OpenAI SDK, **do not work**. We use plain `urllib`. The TypeSafe SDK uses `/api/v1/systemone` instead.
- Models: `typesafe/jev-1.14` (Oct 2026, latest), `typesafe/jev-1.13`, and the alias `~typesafe/jev-latest`. The response's `model` field gives the dated snapshot, so record it.
- Price: $0.042 per 1M input tokens, and output is free. Context is 262K tokens.
- Size: a request with more than ~32 KB of text runs in a slower, **less accurate long-context mode**. Keep each request under ~30 KB and split many questions across requests.
- There's no multi-item batch endpoint. Send one item per request and run them concurrently. Start at 8 workers, add more while you see no 429s, and halve when retries appear.
- Retry on 429, 5xx and 402 (402 is the in-flight budget limit). Honor `Retry-After`; otherwise back off from 1 s with jitter, capped at 30 s, for up to 5 attempts. Use a 60 s timeout.

## Writing questions

- The question **name is not sent** to the model. All meaning has to be in `instructions` and `criteria`.
- Write criteria like a spec, as you would brief a new hire. Jev reads them literally.
- Send only the state the question needs, because irrelevant detail lowers accuracy. State can be a small JSON object, and instructions can refer to its fields.
- Rewording one option can shift the probabilities of the others, so re-run the gold set after any wording change.
- If precision is low, tighten the instruction or criteria and re-run the sample.

## Calibrating thresholds (cookbook method)

1. Hand-label 100 to 200 representative items (a gold set).
2. Classify them with the **same code path** you use in production.
3. Sweep thresholds from 0.3 to 0.9 and compute precision and recall.
4. If misses are tolerable, pick the lowest threshold with acceptable precision. Otherwise pick the highest threshold with acceptable recall.
5. Re-run after any change to the wording or the model snapshot.

Labels with few gold positives give unstable per-label numbers, which matters for 128 constructions. Use micro-averaged numbers, or label more items.

## When not to use Jev

- When the answer must be prose.
- When the logic is deterministic: a regex or a lookup beats any model.
- Arithmetic, counting, dates and threshold comparisons.
- Audio or video input.

## How KoineMC uses it

- **State:** `{"lang_key", "english"}` for one line.
- **Questions:** one `noul` per catalogue entry (128). Each is described by its name, its meaning and one book example, and the criteria say yes only if a natural Koine rendering would use it.
- **Requests:** 128 questions split into 3 requests per line to stay under 30 KB. Lines under 3 words are skipped as labels, which leaves about 3,600 of 7,000 lines and roughly $3 for the full run.
- **Storage:** every probability of at least 0.1 is stored in `res/constructions/llm_matches.json`, so `--rethreshold` can change the cut without new calls. `--gold-template`, `--only` and `--eval` implement the calibration loop above.
- **Translator use:** the translator puts each chunk's matched constructions into its prompt. The ids are study labels and are never used to reject a translation.

## Sources

- [What is Jev?](https://openrouter.ai/blog/insights/what-is-jev/)
- [Jev vs LLM](https://openrouter.ai/blog/tutorials/jev-vs-llm-when-to-use-each/)
- [Jev docs](https://openrouter.ai/docs/guides/community/jev)
- [Jev tutorial](https://openrouter.ai/docs/guides/community/jev-tutorial)
- [Classification cookbook](https://openrouter.ai/docs/cookbook/evaluate-and-optimize/jev-classification)
- [Jev 1.14 model page](https://openrouter.ai/typesafe/jev-1.14)
