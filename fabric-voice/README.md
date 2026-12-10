# Koine Voice

*"Minecraft, but I can't speak English."* A Fabric mod for Minecraft 1.21.11 that listens to
your microphone and takes a heart for every English word you say, so you have to talk in Koine
(or Attic) Greek.

![caught](https://github.com/matt3214/KoineMC/raw/claude/project-thread-ylevgq/fabric-voice/docs/caught.png)

## How it works

1. The microphone is cut into sentences: speech louder than the room's background noise,
   ended by a 0.6 s pause.
2. Each sentence goes to [whisper.cpp](https://github.com/ggml-org/whisper.cpp) running **on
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

**What it can't catch:** a single English word in the middle of a Greek sentence with no pause
("… ὁ creeper ἔρχεται …"). Whisper hears the whole sentence as Greek and writes the word in Greek
letters too (0 of 40 caught in tests), so no setting can catch these without charging for Greek.
An English word said on its own, after a breath, is its own sentence and *is* caught (short
sentences need more certainty: 0.9 under 1 s, 0.7 under 2 s).

Very short sounds are the weak spot in both directions. Tune with `/voice transcript`, which
shows each sentence with its English score, the bar it had to clear, its length, and what
Whisper heard.

## Install

Put the jar in `mods/` together with Fabric API. In multiplayer the server needs it too (it
applies the damage); without it the words still show, but no damage ("server lacks Koine Voice").

On first use (Windows) it downloads, into `.minecraft/koinevoice/`:
- the whisper.cpp Windows build (`whisper-bin-x64.zip` from the latest GitHub release, ~5 MB)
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
| `buzzer` | true | buzzer sound when caught |
| `log` | true | `.minecraft/koinevoice/log.csv`: every sentence, score, words, hearts |
| `saveClips` | false | keep a .wav of every sentence that cost hearts |
| `pauseInMenus` | true | free while paused or in a menu (chat still counts) |

## Build and test

```
./gradlew build            # jar in build/libs
./gradlew test             # verdict rules, Whisper answer parsing
# headless: plays WAV files instead of the microphone (after 15 s)
./gradlew runClient -PfakeMic=/path/greek.wav,/path/english.wav
```
