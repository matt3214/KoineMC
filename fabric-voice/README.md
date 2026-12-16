# Koine Voice

*"Minecraft, but I can't speak English."* A Fabric mod for Minecraft 1.21.11 that listens to
your microphone and takes a heart for every English word you say, so you have to talk in Koine
(or Attic) Greek.

![caught](https://github.com/matt3214/KoineMC/raw/claude/project-thread-ylevgq/fabric-voice/docs/caught.png)

## How it works

Since 0.5.0 a **jury** decides: Whisper (sentence is English), the voice detector (score ≥ 0.5),
the fast judge (names 3+ English words) and the audio transcript (3+ English words in Latin
letters) each vote, and hearts are taken only when 3 of 4 agree. Measured on 372 clips of
Matthew's real play against a careful reference transcription: 89 of 112 English sentences
caught, 0 of 237 Greek sentences flagged (Whisper alone flagged 31, the detector 31, the judge
24, the transcript 10). It lands about 1.5 s after the sentence.

Since 0.4.2 the rule is forgiving: a sentence costs hearts only when at least `minEnglishWords`
(3) English words are heard in it, so a stray English word, or one misheard, is free. Once a
sentence reaches that, every English word in it costs a heart.

1. The microphone is cut into sentences: speech louder than the room's background noise,
   ended by a 0.6 s pause.
2. Each sentence first goes to [whisper.cpp](https://github.com/ggml-org/whisper.cpp) running **on
   your own computer** (`whisper-server`, listening on 127.0.0.1 only). Nothing is sent to the
   internet.
3. Whisper's language detector says how sure it is that the sentence is English. If it is sure
   enough, every word of the sentence costs `heartsPerWord` (default 1 heart). Fillers (um, uh,
   oh, hmm…) are free.
4. The server deals one hit per word, a quarter second apart. The damage ignores armour,
   shields, enchantments and hurt cooldown. Death message: "*X* ἀγγλιστὶ ἐλάλησεν" (cf.
   Ἑβραϊστί, Ῥωμαϊστί, Ἑλληνιστί, John 19:20).

On screen: a big red “word” in the middle with *Ἀγγλιστί!* above and *−N ❤* below, plus a small
microphone light in the top-left corner (grey off, green listening, bright green speech, yellow
checking, red problem).

## Accuracy (tested Dec 2026, model `base`, real recordings)

| Audio | Sentences | Counted as English |
|---|---|---|
| Real Ancient Greek (LibriVox: Xenophon, Plato, Thucydides) | 132 | 1 (a 0.6 s fragment; short clips now need 0.9) |
| Real English (LibriVox short stories) | 176 | 173 (the 3 misses were 1.3-1.5 s clips) |

A check takes about 0.6 s on a 4-core CPU (whisper.cpp with a context sized to the sentence).

**Single English words inside a Greek sentence** ("… ὁ creeper ἔρχεται …"): Whisper hears the
whole sentence as Greek and can't transcribe Ancient Greek, so it never shows the word (0 of 40
in tests, also with the small and large-v3-turbo models). These go to the **listening judge**:
an audio model on OpenRouter hears the sentence itself and names the English words in it. Each
distinct word (σφάλμα) counts once per sentence.

| Judge (`judgeModel`) | Slips caught (of 50) | Greek sentences flagged (of 50) | Delay | Cost per sentence |
|---|---|---|---|---|
| `google/gemini-3.5-flash-lite,typesafe/jev-router` racing (default) | 35 | 1 | most ~1.5 s, rest ~7 s | ~$0.013 |
| `typesafe/jev-router` alone (routes to Gemini 4 Neon with reasoning) | 34 | 0 | ~7 s | ~$0.013 |
| `google/gemini-4-neon` with minimal reasoning | 32 | 1 | ~5.4 s | ~$0.006 |
| `google/gemini-3.5-flash-lite` alone | 27 | 1 | ~1.5 s | ~$0.0002 |
| `google/gemini-3.1-flash-lite` | 30 | 8 | ~1.5 s | ~$0.0001 |
| Jev decisions reading 4 transcripts (not an option in the mod) | 22 | 6 | ~0.5 s | — |

Racing: each model's words are charged as soon as it answers; a later model only adds words
beyond the count already charged for that sentence (models spell one slip differently).
Reading transcripts instead of audio doesn't work well here: across Whisper (auto, English-forced,
Greek-forced) and OpenAI gpt-4o-transcribe the English word was visible in at most 9 of 50 clips.

(Real LibriVox Greek sentences with one real English word spliced in.) Whisper's verdict lands
first; the judge only hears sentences Whisper let pass. The key comes from `openrouterKey`, the
`OPENROUTER_API_KEY` environment variable, or Koine Games' `config/koinegames.json`. Without a key
the judge is skipped.

![judge](https://github.com/matt3214/KoineMC/raw/claude/project-thread-ylevgq/fabric-voice/docs/judge.png)

## Voice detector (0.4.0): trained on your own voice, runs on your computer

Whisper judges whole sentences, so one English word inside a Greek sentence slips past it. The
voice detector closes that gap without the internet: Whisper-base's encoder (fine-tuned) plus a
small head that gives an English score for every 20 ms of sound, trained on Matthew's own Greek
Reader podcast audio (about 30 min of his Greek, 5 min of his English) with his English words
spliced into his Greek, plus Greek decoy splices, other readers' English, and mic/EQ variation so
it learns language rather than cut marks or microphones. It runs through ONNX Runtime (bundled)
in about 0.25 s per 8 s sentence on a CPU, and charges at once. It can't spell the word, so the
big word shows "?" until a judge names it in the transcript.

The judges now only hear sentences where the detector sensed at least a hint of English
(`judgeGate`, 0.1): on Matthew's voice the fast judge alone flagged a quarter of his Greek.

Held-out tests (sentences never used in training):

| Test | English words inside Greek, caught | Greek sentences flagged |
|---|---|---|
| Matthew's voice, detector (0.8) | 47 / 60 | 1 / 60 |
| Matthew's voice, fast judge alone (any word named) | 42 / 60 | 15 / 60 |
| Matthew's voice, detector + gated judge (default) | 53 / 60 | 2 / 60 |
| Other readers (LibriVox), detector (0.8) | 26 / 50 | 0 / 50 |
| Other readers (LibriVox), detector + gated judge | 39 / 50 | 0 / 50 |

The model file goes in `.minecraft/koinevoice/detector.onnx` (84 MB; without it the detector is
off and everything works as in 0.3.0). Every sentence's audio is kept in `koinevoice/audio/`
(`keepAudio`), named like its row in `koinevoice/log2.csv`, so the detector can be retrained on
real play. Training scripts: [`tools/detector/`](tools/detector/).

## Transcript

Everything you say is written to `.minecraft/koinevoice/transcripts/YYYY-MM-DD.txt`, also while
paused (marked "(paused)", never charged):

```
[03:08:13] Δαρεῖου καὶ Παρυσάτιδος γίγνονται παῖδες δύο
[03:07:53] ἰὰν ἄνιμεν πρότερον περὶ ἐκείνου λόγος ἐγεν- [season] ἐν τῷ … δικαστηρίῳ   ⟨English: in, season · −2 ❤⟩
```

The Greek is written by an audio model (`transcriptModel`, Gemini 3.5 Flash-Lite, ~$0.0001 a
sentence), because Whisper turns Attic Greek into Modern-Greek-looking nonsense. Set
`aiTranscript` false to keep Whisper's attempt instead. Lines are written when a sentence's
checks finish, so a slow judge can put a line slightly out of order (the time is when you spoke).
`.minecraft/koinevoice/sphalmata.csv` keeps every distinct English word ever caught with its
count; the corner shows this session's tally ("σφάλματα· distinct (total)").

Very short sounds are the weak spot in both directions. Tune with `/voice transcript`, which
shows each sentence with its English score, the bar it had to clear, its length, and what
Whisper heard.

## Install

Put the jar in `mods/` together with Fabric API. In multiplayer the server needs it too (it
applies the damage); without it the words still show, but no damage ("server lacks Koine Voice").

On first use (Windows) it downloads, into `.minecraft/koinevoice/`:
- the whisper.cpp Windows build (`whisper-bin-x64.zip` from a recent bNNNN GitHub release, ~5 MB)
- the Whisper model (`ggml-base.bin` from Hugging Face, 148 MB)

The light shows the download progress. On Linux/macOS build whisper.cpp yourself and point
`serverPath` at `whisper-server`. To use a graphics-card (CUDA) build, download
`whisper-cublas-…-bin-x64.zip` from the whisper.cpp releases and set `serverPath` to its
`whisper-server.exe`.

## Controls

- **V**: listening on/off (rebind in Controls → Koine Voice)
- Practice mode key (unbound by default): words are shown, nothing is charged
- `/voice`: status · `/voice on|off|practice|transcript`
- `/voice mics` lists microphones · `/voice mic <part of name>` picks one (`default` = system)
- `/voice settings` lists every setting · `/voice set <name> <value>` changes one

## Settings (`config/koinevoice.json`)

| Setting | Default | Meaning |
|---|---|---|
| `enabled` | true | listen at all |
| `damage` | true | false = practice |
| `heartsPerWord` | 1.0 | hearts per English word |
| `jury`, `juryVotes`, `juryDetector` | true, 3, 0.5 | the 4-check jury and how many votes it needs |
| `minEnglishWords` | 3 | a sentence costs hearts only once it has this many English words (a phrase or whole sentence); one or two English words in Greek are free. 1 = every word counts |
| `maxHeartsPerSentence` | 0 | cap per sentence (0 = none) |
| `englishThreshold` | 0.5 | English score needed (sentences ≥ 2 s) |
| `mediumThreshold` | 0.7 | for 1-2 s sentences |
| `shortThreshold` | 0.9 | for sentences under 1 s |
| `wordConfidence` | 0.2 | words Whisper is less sure of are free |
| `ignoreWords` | um, uh, oh, … | always free |
| `allowWords` | (none) | names you allow, e.g. your own |
| `microphone` | "" | part of the device name; "" = default |
| `loudness` | 3.0 | speech must be this many times the background noise |
| `pauseMs` | 600 | pause that ends a sentence |
| `maxSentenceMs` | 8000 | long speech is checked in pieces |
| `minSpeechMs` | 300 | shorter sounds are ignored |
| `model` | base | tiny, base, small, medium, large-v3-turbo (multilingual only) |
| `serverPath` | "" | your own whisper-server |
| `threads` | half your cores | CPU threads |
| `gpu` | true | let a GPU build use the graphics card |
| `fast` | true | short Whisper context (≈4× faster) |
| `showTranscript` | false | tuning overlay |
| `wordScale`, `wordSeconds` | 3.0, 2.5 | size and time of the big word |
| `caughtStyle` | subtle | `subtle` = one small fading line under the mic light; `big` = the big red word mid-screen |
| `buzzer`, `buzzerVolume` | true, 0.25 | buzzer sound when caught, and how loud |
| `log` | true | `.minecraft/koinevoice/log2.csv`: every sentence, score, Whisper, detector and judge words, hearts, both transcripts, audio file |
| `keepAudio` | true | keep every sentence's .wav in `koinevoice/audio/` (≈115 MB per hour of talking) |
| `saveClips` | false | keep a .wav of every sentence that cost hearts |
| `pauseInMenus` | true | free while paused or in a menu (chat still counts) |
| `detector` | true | voice detector (needs `koinevoice/detector.onnx`) |
| `detectorThreshold` | 0.8 | English score a stretch needs |
| `detectorMinMs` | 160 | shortest stretch charged |
| `judgeGate` | 0.1 | judges only hear sentences where the detector's top score reached this (0 = always) |
| `detectorModel` | "" | other model path |
| `judge` | true | listening judge for English inside Greek sentences (`/voice judge` toggles) |
| `judgeModel` | gemini-3.5-flash-lite + jev-router | OpenRouter audio model(s), comma-separated, racing |
| `openrouterKey` | "" | key; empty = env OPENROUTER_API_KEY or Koine Games' key |
| `transcript` | true | daily transcript files |
| `aiTranscript` | true | Greek transcript by an audio model |
| `transcriptModel` | google/gemini-3.5-flash-lite | model for the transcript |

## Build and test

```
./gradlew build            # jar in build/libs
./gradlew test             # verdict rules, Whisper answer parsing
# headless: plays WAV files instead of the microphone (after 15 s)
./gradlew runClient -PfakeMic=/path/greek.wav,/path/english.wav
```
