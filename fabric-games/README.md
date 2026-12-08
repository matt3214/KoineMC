# Koine Games

Party games played on the Koine names of things, for the KoineMC Koine Greek
resource pack. Fabric, Minecraft 1.21.11. Needs Fabric API.

Install it on the server. For single player, your own game is the server, so
just drop it in `mods/`. Players without the mod can still join and play; they
see the Koine text the server sends.

## Sessions

One session (one game) runs at a time.

| Command | What it does |
|---|---|
| `/session` or `/session modes` | List the game modes and their rules |
| `/session help` | Commands, in Koine with an English gloss |
| `/session help <mode>` | One mode's rules, options, ranges and defaults |
| `/session start <mode> ...` | Start a session of that mode |
| `/session skip` | End the current round early |
| `/session stop` | Stop the session (arenas are cleaned up) |

## Options at a glance

Options are optional but positional: to set the second, give the first.

| Mode | Command | Options (range, default) |
|---|---|---|
| firstletter | `/session start firstletter [rounds] [seconds]` | rounds 1–100, 10 · seconds per letter 5–600, 30 |
| sayname | `/session start sayname [rounds] [seconds]` | rounds 1–100, 10 · seconds to answer 5–600, 30 |
| blockparty | `/session start blockparty [rounds] [seconds]` | rounds 1–200, 25 · first-round seconds 1.5–30, 5 (10% faster each round) |
| lavarise | `/session start lavarise [size] [secondsPerLayer] [headStart]` | size 8–128, 32 · seconds per layer 1–120, 8 · head start 0–600, 60 |
| randomdrops | `/session start randomdrops [minutes] [doubling]` | minutes 1–240, 10 · doubling true/false, false |

Examples: `/session start blockparty 15 4`, `/session start lavarise 48 10 90`,
`/session start randomdrops 20 true`.

## Modes

### `firstletter` (Τὸ πρῶτον γράμμα)

`/session start firstletter [rounds=10] [seconds=30]`

A random Greek letter is called (big title, letter name, boss bar timer).
Race to stand on a block whose Koine name begins with it. The first finder
scores 3, the second 2, everyone else 1. The round ends when everyone has
found one or time runs out, and the chat then lists other blocks that would
have worked, nearby ones first.

- Names come from `translations/grc.json` (copied into the jar at build time),
  so they match the resource pack. Accents, breathings and case are ignored:
  Ὕδωρ counts for Υ.
- While a round runs, the action bar shows the Koine name of whatever you
  are standing on (grey, green when it matches).
- Both a thin cover (snow layer, carpet, pressure plate, flowers) and the block
  under it count.
- The letter is chosen from blocks found around every player (20 blocks out,
  6 down and 4 up), so every letter is fair wherever you play.
- Block names are sent as translation keys with the Koine as fallback, so the
  Koine Lens shows them in English.

### `sayname` (Εἰπὲ τὸ ὄνομα)

`/session start sayname [rounds=10] [seconds=30]`

An item from the study word list (the Anki deck's words that are items) floats
in front of every player. Type its Koine name in chat; answers are hidden from
the others until the reveal, and you can change yours until time runs out. At
half time players who haven't answered get a hint (first letter and length).

Scoring: an answer that matches the lexicon form or the in-game name (ignoring
accents, breathings, case and a leading article) scores 4 straight away. Every
other answer goes to a **judge panel** that scores closeness on 0-4:

| | |
|---|---|
| 0 | wrong, empty, or not Greek |
| 1 | loosely related idea |
| 2 | related word or right root but a different word (Modern Greek at most 2) |
| 3 | right word with spelling, accent or form mistakes, or a Koine synonym |
| 4 | the reference word |

Points are the panel average, rounded, plus 1 for the closest answer when two or
more people answered. The reveal shows the right name, every answer and each
judge's score.

The panel lives in `config/koinegames.json` (written on first start, re-read at
each `/session start`):

```json
{
  "openrouterKey": "",
  "judges": [
    { "name": "Jev",    "model": "~typesafe/jev-latest",            "kind": "jev"  },
    { "name": "Sonnet", "model": "anthropic/claude-sonnet-5.5",     "kind": "chat" },
    { "name": "Gemini", "model": "~google/gemini-hydrogen-latest",  "kind": "chat" }
  ],
  "judgeTimeoutSeconds": 25
}
```

The key can also come from the `OPENROUTER_API_KEY` environment variable. Jev
goes through OpenRouter's decision endpoint (a `score` question per answer);
the others through chat completions. A judge that fails or times out is left
out and named in the reveal. With no key, or if every judge fails, a local
spelling-only judge stands in. A round costs about $0.003 with this panel.

### `blockparty` (Ὁ χορὸς τῶν χρωμάτων)

`/session start blockparty [rounds=25] [seconds=5]`

A 30×30 floor of coloured wool appears in the sky above whoever started it, and
everyone is moved onto it in adventure mode. A colour is called by its Koine
wool name only (Ἔριον ἐρυθρόν...); half way through the timer, a swatch of the
colour appears as a hint. When time runs out every other colour vanishes;
anyone who falls is out (spectator). Rounds speed up by 10% each (down to 1.5 s)
and more colours join. +1 per round survived, +5 for the last one standing.
The floor is removed and players go back where they were, in their old game
mode, when the session ends.

### `lavarise` (Ὁ ῥύαξ ἀναβαίνει)

`/session start lavarise [size=32] [secondsPerLayer=8] [headStart=60]`

A size×size square of the world around whoever started it is walled in with
barriers. After the head start, lava fills it one layer at a time from the
lowest ground up. Dying is elimination (spectator) instead of death, so nobody
loses items. Every 30 seconds (head start included) a Greek letter is called:
type the Koine name of any block starting with it and you get one of that block,
each block once per player per letter. Answers are hidden from chat; a block name
with the wrong letter gets a private "doesn't start with" note. +1 per layer survived, +5 for the
last one alive.

Every lava and barrier block is recorded and put back afterwards, and fire spread
is off while it runs. Blocks players dig or place stay as they are, so play it
somewhere you don't mind changing.

### `randomdrops` (Τύχη τῶν κύβων)

`/session start randomdrops [minutes=10] [doubling=false]`

After Dream's "Item Drops Are Random And Multiplied". For the session, every
kind of block drops its own random item (any item in the game). Doubling is off
by default; `/session start randomdrops 10 true` turns it on, so each time anyone
breaks a kind of block it drops twice as many (capped at 256 per break). The action bar names each drop in Koine, and the first
time anyone finds a link (Χόρτος → ...) it is announced: +1. Every two minutes
an item is "wanted" (Ζητεῖται), named only in Koine; it is what one of the common
blocks (stone, dirt, logs, sand...) drops, so it is findable. First to hold it
gets +5. Players keep what they collect; anyone not in survival is switched to
it for the session and back afterwards.

## Adding a mode

1. Write a `Session` subclass with the rules (`start`, `tick`, optionally
   `skip`/`stop`). `Session` already has players, scores, titles, sounds and
   the final winner screen.
2. Write a `GameMode` with its id, title, rules, command options and `options()`
   (so `/session help <mode>` describes them).
3. Add it to `Modes.ALL`.
4. Put its text in `assets/koinegames/lang/grc.json` and `en_us.json`.

## Build and test

```
./gradlew build          # jar in build/libs, unit tests included
./gradlew runServer      # dedicated server in run/
./gradlew runClient      # client; --quickPlayMultiplayer localhost:25565 joins
```

`settings.gradle` and `build.gradle` list Google's Maven Central mirror first
because repo.maven.apache.org often answers 429 to cloud builds.
