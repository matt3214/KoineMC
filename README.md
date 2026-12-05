# KoineMC
This project contains an algorithm which translates the English Minecraft lang file into one based on Koine-era Greek using OpenAI APIs.

# Purpose
As a Christian, I want to become more familiar with God through His Holy Word. The New Testament is written in Koine Greek. 

Along with spoken and grammar training, I want to grow in familiarity with this language by immersing myself in a world that has comprehensible input avaialble within every square/cube-meter. 

# The Specifics

## The Lang File:

The Minecraft lang file is used to translate __all__ text that appears ingame, including in-game items, user interfaces, and even subtitles.

### Challenges

#### File Size
The file (as of 9/25/2023) has 6217 entries. At an estimated 50 tokens per entry, that means at least 50 \* 6000 \* 2 tokens of input and output, not to mention all the context that must be added to each entry to ensure the model outputs what we want. (500-1000 tokens)

This works out to about .03$ per 1K token \* (50 tokens + ~750 tokens) * 6127 entries = 150$ roughly.

#### Contexts

There is a huge variation in context between different entries. It makes sense to a human reader, but it might be hard for the robot to understand and intelligently translate in the context.

A few selections from the file can illustrate how varied the contexts are.

>
```json
"block.minecraft.soul_wall_torch": "Soul Wall Torch", // not so bad, could be confusing
"block.minecraft.spawn.not_valid": "You have no home bed or charged respawn anchor, or it was obstructed", // pretty clear
"block.minecraft.spawner": "Monster Spawner", // also not so bad, although will it recognize this to be a block?
```
```json
"gui.abuseReport.reason.imminent_harm.description": "Someone is threatening to harm you or someone else in real life.", // what is the context here?
"gui.abuseReport.reason.narration": "%s: %s", // how will it attempt to translate this?
"gui.abuseReport.reason.non_consensual_intimate_imagery": "Non-consensual intimate imagery", // πορνεία;;;
```
```json
"effect.duration.infinite": "∞", // what will it come up with here?
"effect.minecraft.absorption": "Absorption",
"effect.minecraft.bad_omen": "Bad Omen",
```
```json
"parsing.long.invalid": "Invalid long '%s'", 
"parsing.quote.escape": "Invalid escape sequence '\\%s' in quoted string",
"parsing.quote.expected.end": "Unclosed quoted string",
```

These varied contexts and precise technical insertions (escape characters, printf references '%s') complicate the translation effort for our LLM model.

With this said, some sections of the file are much easier to translate. We may benefit from approaching different sections of the file with different prompts or strategies for generating prompts.

## The Translation Philosophy

The goal is to create a translation that meets the following criteria:

**Accuracy**: How closely the translation captures the original meaning in the context of Minecraft.

**Clarity**: How easily the translation can be understood by someone familiar with Koine Greek.

**Elegance**: How aesthetically pleasing and "natural" the translation sounds in Koine Greek.

**Brevity**: The conciseness of the translation.

## The Algorithm(s)



# Building the resource pack

`resource_pack/koine_pack.py` turns a translated JSON file into a resource pack that adds **Ἑλληνικὴ Κοινή** to the in-game language menu. It needs only the Python standard library and does not depend on how the translation was made.

```sh
# 1. English strings + pack format for a version (downloads the client jar from Mojang)
python -m resource_pack.koine_pack fetch --version latest
#    or use a jar you already have:
python -m resource_pack.koine_pack fetch --jar ~/.minecraft/versions/1.21.10/1.21.10.jar

# 2. Write only the keys that are new or whose English changed -> work/todo.json
python -m resource_pack.koine_pack diff --version 1.21.10

# 3. Translate work/todo.json (key -> English) into work/todo.grc.json (key -> Greek)
#    To import a full translator output made from this version's English instead:
#    python -m resource_pack.koine_pack merge --todo res/versions/1.21.10/en_us.json --translated output/el_koine.json

# 4. Merge into translations/grc.json (rejects translations that drop %s placeholders)
python -m resource_pack.koine_pack merge

# 5. Build dist/KoineMC-<version>/ and dist/KoineMC-<version>.zip
python -m resource_pack.koine_pack build --version 1.21.10
```

Copy the zip into `.minecraft/resourcepacks/`, enable it, then pick Ἑλληνικὴ Κοινή under Options → Language. Strings that are not translated yet show in English.

### The Greek font

Minecraft's own font draws plain Greek letters from an 8px sheet but every letter with a breathing or accent from a cramped 12px sheet, where the marks are 1px wide and sit right on the letter. That is why polytonic text looks muddy in game. `build` therefore swaps in a clearer font:

- `--font ttf` (default): **KoineMC Sans**, a renamed subset of DejaVu Sans (`res/font/koinemc-sans.ttf`, licence in `res/font/LICENSE-koinemc-sans.txt`). It is smooth rather than pixelated and covers Latin, Greek and Greek Extended. Size and position live in `resource_pack/greek_font/ttf.py` (`PROVIDER`).
- `--font pixel`: an original double-resolution pixel font for Greek and Greek Extended (`resource_pack/greek_font/glyphs.py`, composed by `build.py`). It keeps the Minecraft look, and it is crispest at GUI scale 2 or 4.
- `--font none`: Minecraft's own font.

To compare them before building, render a preview from your own jar (needs Pillow):

```sh
python -m resource_pack.greek_font.preview --jar ~/.minecraft/versions/1.21.4/1.21.4.jar --scale 4
```

`translations/grc.source.json` records the English text each Greek string was made from. When Mojang rewords a string in a later version, `diff` lists it again and `build` leaves the outdated Greek out until it is re-translated.

The translator lives in the `koine_translate` package. It is a resumable batch pipeline:

1. **Group.** Entries are grouped by key prefix (`block.minecraft`, `gui.abuseReport`, ...). Large sections are split and small sections from the same family are packed together, about 50 entries per request (about 230 requests for the full 1.21 file).
2. **Prompt.** Each request carries the translation rules, polytonic Koine examples, and the glossary terms from `res/term_library/term_library_unique.csv` that actually appear in that chunk. When `res/constructions/llm_matches.json` exists (made by `python -m koine_translate.cx_match`, which asks the Jev decision model on OpenRouter, construction by construction, which *Koine at a Glance* entries fit each line; see [docs/jev-decision-models.md](docs/jev-decision-models.md)), those constructions are described once per chunk with the book's examples. The model must answer in a strict JSON schema (`{"translations": [{"key", "greek", "constructions"}]}`), naming the construction ids it used.
3. **Validate.** Every translation is checked for format tokens: `%s`, `%1$s`, `%%`, `§` codes and line breaks must all survive, and bare `%s` must stay in order. Rejected entries are retried with the reason attached, up to `--max-attempts` (default 3).
4. **Checkpoint.** Accepted translations go to `work/checkpoint.json` after every chunk or batch. Any run can be stopped and restarted, and entries whose English changes in a new Minecraft version are retranslated automatically.
5. **Build.** `build` writes `output/el_koine.json`, a flat key -> Greek file in Minecraft's lang format. If `koine_study.overrides` is present, locked human corrections are applied last. It also writes `output/el_koine.constructions.json` (key -> construction ids) for the review sheet and Anki deck.

### Running it

```bash
pip install -r requirements.txt
echo "OPENAI_API_KEY=sk-..." > .env
# put Minecraft's en_us.json at res/lang/en_us.json (or pass --source)

python -m koine_translate status
python -m koine_translate run --only block.minecraft --limit 2   # try a couple of chunks first
python -m koine_translate batch-submit --dry-run                  # inspect the JSONL without uploading
python -m koine_translate batch-submit                            # queue everything (Batch API, half price)
python -m koine_translate batch-collect                           # later; repeat until all batches are done
python -m koine_translate batch-submit                            # requeue anything that failed validation
python -m koine_translate build
```

The model is set with `--model` (default `gpt-6.2-astra`) and `--reasoning-effort`. Run `pytest` to test the pipeline without any API calls.

# Study tools (`koine_study`)

Once the translator has written a Greek lang file (default `output/el_koine.json`, same shape as `en_us.json`), these commands turn it into study material. Run them from the repo root.

## Locked overrides

`res/overrides.csv` holds translations you have decided on. They win on every re-run.

| kind | match | greek | effect |
|------|-------|-------|--------|
| `key` | a lang key, e.g. `item.minecraft.bread` | the full Greek line | replaces whatever the model produced for that key |
| `term` | an English word, e.g. `sword` | the lemma, optionally followed by `\|`-separated extra forms, e.g. `τὸ ὕδωρ\|ὕδατ` | beats the generated term library in prompts and Anki, and the review sheet flags lines that seem to ignore it |

```bash
python -m koine_study lock term sword "ἡ μάχαιρα" --note "Eph 6:17"
python -m koine_study lock key item.minecraft.bread "Ἄρτος"
python -m koine_study apply                 # force locked keys into output/el_koine.json
```

From the pipeline, call `koine_study.overrides.apply_key_overrides()` on the final output and `merged_glossary()` wherever the term library feeds a prompt.

## Review sheet

```bash
python -m koine_study review                # writes output/review/review.html and review.csv
```

`review.html` shows English and Greek side by side, grouped by section, with a filter box and a "flagged only" switch. Lines are flagged when they are missing, identical to the English, have different `%s` placeholders, start with a vowel but carry no breathing mark (a sign of Modern Greek), still contain Latin letters, or seem to ignore a locked term.

To correct lines, fill in the `correction` column of `review.csv`, then lock them all at once:

```bash
python -m koine_study import-corrections output/review/review.csv
```

## Anki deck

```bash
python -m koine_study anki                  # output/koinemc_vocab.apkg
python -m koine_study anki --reverse        # also English -> Greek cards
python -m koine_study anki --glossary-only  # term library only, no translated file needed
python -m koine_study anki --format tsv --out output/koinemc_vocab.txt
```

Cards show Greek on the front and English on the back, tagged by source (glossary, block, item, mob, effect, biome, enchantment) and `locked`. They come from the term library (locked terms win) and short in-game names from the translated file. Unlocked entries that look like Modern Greek or still contain English are left out. Note ids are stable, so importing a newer deck updates your existing cards and keeps their review history.

## Picture decks by unit

```bash
python -m koine_study decks                 # output/koinemc_units.apkg
python -m koine_study decks --jar ~/.minecraft/versions/1.21.11/1.21.11.jar
```

`res/curriculum/phase1.csv` holds a starter list of 50 words in five units of ten, in learning order: Blocks, Food, Mobs, Tools and armor, Treasures. Each word has its lexical form, genitive, and a New Testament or LXX reference where one exists. Every unit becomes its own subdeck (`KoineMC::01 Blocks` and so on), and each word gets two cards: read the Greek (picture and English on the back), and name the picture in Greek.

Pictures come from the Minecraft client jar on your computer when you build the deck; Mojang's textures can't be redistributed, so none are committed. Without `--jar` the newest vanilla version in your `.minecraft/versions` folder is used. Mobs use their spawn egg icons, which look like the mob from 1.21.5 on. Without a jar the deck builds with reading cards only.

The back of each card shows the word's verse in Greek and English with the word emphasised. Greek New Testament text is from the [SBL Greek New Testament](https://sblgnt.com) (CC BY 4.0, Society of Biblical Literature and Logos Bible Software); English is a literal translation of the Greek as written (the Berean Standard Bible, public domain, was used to pick verses). Septuagint verses (marked LXX) follow Rahlfs 1935 as digitised by Eliran Wong (CC BY-NC-SA 4.0).

**Audio.** Each card has an Audio field, played on the back. `--tts erasmian` (or `--tts modern`) speaks every word with [espeak-ng](https://github.com/espeak-ng/espeak-ng), which must be installed; `erasmian` uses its reconstructed classical voice and `modern` its Modern Greek voice. `--audio-dir DIR` uses your own recordings instead, named `koinemc_<english>.mp3` (spaces and punctuation become `_`, e.g. `koinemc_sugar_cane.mp3`); a recording wins over speech for the same word.

**The deck words are the game words.** Every row in `res/curriculum/*.csv` is also a locked override: its `english` term is locked to its `greek`, and its `key` (e.g. `item.minecraft.iron_sword`) is locked to its `game` label (e.g. `Μάχαιρα σιδηρᾶ`; blank means the lemma without its article, capitalised). The translator and the resource pack therefore show exactly what the cards teach, and the back of each card shows the in-game label when it differs from the lemma. A row in `res/overrides.csv` still wins over the curriculum.

Tests: `python -m pytest tests`

# Keeping the Greek Koine

GPT models drift into Modern Greek (για να, θα, monotonic spelling, μπλοκ). Three tools guard against that. They need only the Python standard library.

- `koine_check.py` lints Greek text for Modern tells: missing breathings, missing accents, monotonic spelling, Modern particles (για, να, θα, δεν, στο...), Modern suffixes (-ση, -ότητα, neuter -ο, -ιά), and loanword spellings (initial μπ, ντ, γκ). Run on all of SBLGNT John it raises only 4 hard false positives (unaccented Semitic names).
  `python koine_check.py "some Greek"` or `python koine_check.py --json out.json`
- `lexicon.py` loads the public-domain Dodson NT lexicon (`res/lexicon/dodson.tsv`, converted from the [biblicalhumanities Beta Code](https://github.com/biblicalhumanities/Dodson-Greek-Lexicon)) for lemma, stem and gender lookups.
- `glossary_audit.py` grades every row of the term library as FIX, CHECK or OK and writes `res/term_library/audit.csv`, with Logeion links for words outside the NT.

Earlier few-shot drafts and their reasoning: `res/prompt_examples_review.md`. The live examples are in `koine_translate/prompt.py`.

# Construction grammar

`constructions.py` brings in the 49 constructions and 79 style patterns of *Koine at a Glance*: `res/constructions/constructions.json`, extracted from the PDF by `tools/extract_constructions.py` and enriched from the book's source in Cognitive_Lens by `tools/enrich_from_cognitive_lens.py`. `res/constructions/minecraft_map.json` maps recurring English shapes in the lang file to construction ids ("Please …" → C42 καλῶς ποιήσεις, "%1$s was slain by %2$s" → S27 ὑπό + genitive). For each line, `Constructions().prompt_block(key, english)` gives the hints and the book's examples to add to the translation prompt. `python constructions.py en_us.json` shows how many lines each rule reaches (about 1,600 of 7,000 in 1.21.4).
