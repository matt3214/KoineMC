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
| `/session start <mode> ...` | Start a session of that mode |
| `/session skip` | End the current round early |
| `/session stop` | Stop the session |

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

## Adding a mode

1. Write a `Session` subclass with the rules (`start`, `tick`, optionally
   `skip`/`stop`). `Session` already has players, scores, titles, sounds and
   the final winner screen.
2. Write a `GameMode` with its id, title, rules and command options.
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
