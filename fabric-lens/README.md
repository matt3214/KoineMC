# Koine Lens (Fabric mod)

A client-side Fabric mod for Minecraft Java 1.21.11 that goes with the KoineMC
Koine Greek resource pack. It lets you peek at the English when you are stuck,
without switching the game language.

## Controls

All three keys can be changed under Options → Controls → Key Binds → Koine Lens.

| Key | What it does |
|---|---|
| **Left Alt + E** (hold) | **Lens.** With a screen open (inventory, chests, menus, options, book, villager trades…), a small rounded lens follows the mouse and shows that part of the screen in English, at normal size. When a tooltip is showing, the lens snaps to it (the Greek tooltip is hidden) and sizes itself to cover the English tooltip and the mouse pointer. The lens glides after the mouse with a little momentum. Numbers are plain inside the lens. **Scroll** while holding it to make the lens bigger or smaller. With no screen open, it switches the HUD like Right Alt. |
| **Right Alt** (hold) | **Everything in English.** Every screen, the HUD, item names and the Jade/WAILA tooltip switch to English while held, and Koine Numerals is paused so numbers read 1, 2, 3. |
| **Middle click** on a Greek word | **Word card.** Shows the dictionary form, the English, a picture (the item, block, or spawn egg), and the verse from the word list (SBLGNT or LXX with the BSB/LXX English), with the word underlined in gold. If the whole line under the mouse is a game string, the card also gives the line in English. Click elsewhere or press Esc to close it. |
| **K** | **Lexicon.** Searchable list of all 566 KoineMC words (phase 1 and phase 2). Type Greek with or without accents, or English. Click a word to see its card. |

Middle click is also Pick Block, so the Controls screen shows the two in red.
That is harmless: the card only opens in screens, and Pick Block only works in
the world. Rebind it if the red bothers you.


## The lamp (λύχνος) and lens modes

Peeking costs something while the world is running (the title screen, pause menu and options
are always free). The lens border is the lamp: its amber stroke drains from the top centre down
both sides as the lamp burns, turns red when the lamp is empty, and pulses each time a peek costs
something. With no screen open, a small meter in the bottom right shows it instead.

| Mode | Needs the mod on the server? | What it costs |
|---|---|---|
| `level` (default) | yes (singleplayer counts) | Pressing the lens on an empty lamp takes **1 level** and fills it with `secondsPerLevel` (5) seconds of lens. It burns while held, then goes out until the next press buys again. Out of levels: `whenBroke` = `hunger` (default: `hungerCost` food points, then `heartCost` once the food bar is empty), `hearts`, or `refuse`. |
| `toll` | yes | The lamp (`lampSeconds` 30 of lens) refills over `refillMinutes` (10) of Greek play; each peek costs `startSeconds` (1). Empty: `tollXp` (7) XP every `tollEvery` (5) seconds, then `heartCost`. |
| `lamp` | no | Same lamp, but empty means the lens refuses. |
| `free` | no | Nothing. |

Health costs never take you below one heart; creative and spectator are free.

**Changing settings.** A server running the mod owns the settings and sends them to everyone:
ops (and the owner of a singleplayer world, cheats or not) use `/koinelens` to list them,
`/koinelens mode <level|toll|lamp|free>`, or `/koinelens set <setting> <value>`. They're saved to
`config/koinelens.properties`. On a server without the mod your own settings apply: `/lens` lists
them and `/lens set <setting> <value>` changes them (`level` and `toll` act as `lamp` there).

## Lookup log

Every peek is written to `.minecraft/koinelens/lookups.csv` so you can track what you look up
over time. Each Alt press is one event: with no screen open it records every line on screen
in Greek at that moment (Jade/WAILA, item counts, action bar); under the lens it records each
line that passed under it and every line of a tooltip it covered (numbers included, with their
value); Right Alt on a screen records the whole screen. A closing `end` row gives the key and
seconds held. Middle-click word cards get `card` rows.

## How it works

- The lens draws the open screen a second time with the language switched to
  `en_us`, scaled by 1.15 around the mouse, in a second GUI pass clipped to the
  lens. The GUI only clips to sharp rectangles, so the rounded corners are made
  by covering them with a copy of the finished Greek frame, one pixel row at a
  time. The menu panorama is skipped in the redraw (it draws straight to the
  screen) and taken from a copy instead. The lens
  background is a copy of the rendered world, so the English sits over the
  real scene. Nothing is changed on disk.
- For the HUD, the game tick and the HUD are drawn in English while the key is
  held, which is what Jade needs (it builds its tooltip during the tick).
- The word card looks at the text the game drew in the last frame, finds the
  word under the mouse, and matches it against `lexicon.csv` ignoring accents
  and breathings. If there is no exact form it guesses by a shared stem and
  marks the headword with ≈.

## Limits

- Text that a screen or mod turned into a plain string once and kept (some chat
  lines, sign text written by players, book pages) stays as it is.
- Lines with numbers or names filled in (e.g. "Game Mode: Survival") can't be
  matched back to one game string, so the card shows only the word entry.
- Only the 566 curriculum words have cards. Other words show the English line
  when one is available.

## Word list

`src/main/resources/assets/koinelens/lexicon.csv` is the phase 1 list
(`study-tools/phase1_words.csv`) followed by the phase 2 list
(`deck500/phase2.csv`), the same rows as the Anki decks. Replace the file to
update the cards; the columns are read by name.

## Install

Needs Fabric Loader 0.17.3+ and Fabric API (which Jade already needs). Drop
`koine-lens-0.8.1+mc1.21.11.jar` into your instance's `mods` folder. It works
next to Koine Numerals.

## Build

```
./gradlew build          # jar in build/libs, runs the word list tests
./gradlew runClient      # dev client (Jade is added for testing only)
```

Loom 1.14.10, Gradle 9.2.1, Mojang mappings, Java 21.
