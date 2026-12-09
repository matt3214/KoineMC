# Koine Games

Party games played on the Koine names of things, for the KoineMC Koine Greek
resource pack. Fabric, Minecraft 1.21.11. Needs Fabric API.

## Servers

Koine Games runs on the server. On a dedicated Fabric server, put the jar and
Fabric API in the server's `mods/`; for single player (or a LAN world), your own
game is the server, so just drop it in your `mods/`.

- **Who can run what:** `/session start`, `stop` and `skip` need op (permission
  level 2). In single player the world's owner can always use them, cheats on or
  off. `/session help`, `/session modes` and playing (moving, typing guesses) are
  open to everyone.
- **Players don't need the mod.** Vanilla or Fabric clients without it can join
  and play every mode: the server sends all game text, with Koine built in as
  the fallback, and all visuals are vanilla (titles, boss bars, wool, lava, item
  displays).
- **What players should have:** the KoineMC resource pack with Minecraft's
  language set to Koine, so block and item names show in Koine everywhere (the
  game sends names as translation keys; without the pack they show in the
  player's own language, which makes the games much easier). Koine Lens, if
  installed, still shows English while held.
- **Say its name** calls OpenRouter from the server, so the key goes in the
  *server's* `config/koinegames.json` (or its `OPENROUTER_API_KEY`).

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


### Chat clean-up

With Koine Games installed on your client too (single player always), every
line that reached your chat during a session, and the guesses you typed (the
up-arrow history), are removed when the session's scoreboard closes, 20 s after
the end. Clients without the mod keep their chat as usual.

### On screen

Every game shows its name in big text when it starts. Calls (the letter, the
category, "Τί ἐστιν τοῦτο;", the wanted item) come up as titles, with a red
γʹ βʹ αʹ under them for the last three seconds. "Εὖγε!" flashes when you find
it, "Ἐξέπεσες" when you're knocked out, and the winner's name at the end. A
sidebar scoreboard shows live points; at the end it shows the final standings
for 20 seconds, the chat lists them ranked, and the world's own sidebar comes
back. Titles have no drop shadow and no fake bold (it doubles Greek accents); bold and smaller sizes come from the KoineMC pack's fonts koinemc:bold, koinemc:title and koinemc:small. The console's chat
name shows as Ὑπηρέτης.

## Options at a glance

Options are optional but positional: to set the second, give the first.

| Mode | Command | Options (range, default) |
|---|---|---|
| firstletter | `/session start firstletter [rounds] [seconds]` | rounds 1–100, 10 · seconds per letter 5–600, 30 |
| sayname | `/session start sayname [rounds] [seconds]` | rounds 1–100, 10 · seconds to answer 5–600, 30 |
| blockparty | `/session start blockparty [rounds] [seconds]` | rounds 1–200, 25 · first-round seconds 2–30, 6 (8% faster each round) |
| lavarise | `/session start lavarise [size] [secondsPerLayer] [headStart]` | size 8–128, 32 · seconds per layer 1–120, 8 · head start 0–600, 60 |
| randomdrops | `/session start randomdrops [minutes] [doubling]` | minutes 1–240, 10 · doubling true/false, false |

Examples: `/session start blockparty 15 4`, `/session start lavarise 48 10 90`,
`/session start randomdrops 20 true`.

## Modes

### `firstletter` (Τὸ πρῶτον γράμμα)

`/session start firstletter [rounds=10] [seconds=30]`

A random Greek letter is called (big title, letter name, boss bar timer).
Race to stand on a block with a word in its Koine name that begins with it
(any word except articles, prepositions and καί: Πλίνθοι ἐσχατίου λίθου counts
for Π, Ε and Λ). It counts the moment you land on it. The first finder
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
in front of every player. Guess its Koine name in chat, as often as you like,
skribbl.io style: wrong guesses show in public chat; an exact guess is hidden and
announced as "X found the name!"; a very close one (a couple of letters off) is
hidden and only the guesser is told it's close. The round ends when everyone has
found it or time runs out; your last guess is what gets scored. At half time
players still guessing see the answer as blanks on the action bar (skribbl.io style); letters are uncovered one by one from a quarter of the way in, up to half of them.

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

### `blockparty` (Ὁ χορὸς τῶν κύβων)

`/session start blockparty [rounds=25] [seconds=6]`

Five 24×24 floors hang in the sky above whoever started it, six blocks apart,
and everyone starts on the top one in adventure mode with fall damage off. Each
floor is a patchwork of 3×3 tiles of 5–10 kinds of block. Each round a category
is called in Koine: a colour (Κύβος ἐρυθρός), a material (Κύβος ξύλινος,
Μέταλλον ἐν λίθῳ) or a quality (Κύβος ὃς καίεται, Κύβος τῶν κατωτέρων). When
time runs out every tile that doesn't fit vanishes on every floor, so a wrong
guess drops you a floor or several. Each round scores the number of the floor
you end on (top 5, bottom 1); fall below the bottom floor and you're out. The
floors are rebuilt each round, which brings everyone left back to safety on
whichever floor they reached. Rounds speed up by 8% (down to 2 s); +5 for the
last one standing. Everything is restored when the session ends.

Which blocks fit which category was decided once, offline, by Jev: 382 floor
blocks × 35 categories, one yes/no question each, cut at 0.5
(`tools/blockparty_categories.py`, output in `res/blockparty/`). The result
ships in the jar, so a game makes no API calls. Every floor holds 1–3 kinds of
fitting block, so there is always somewhere to stand.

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
