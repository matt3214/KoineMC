# Koine Numerals (Fabric mod)

A small client-side Fabric mod for Minecraft Java 1.21.11 that shows numbers as
Greek alphabetic numerals, to go with the KoineMC resource pack.

| Arabic | Greek | | Arabic | Greek |
|---|---|---|---|---|
| 1 | αʹ | | 100 | ρʹ |
| 6 | ϛʹ (stigma) | | 900 | ϡʹ (sampi) |
| 10 | ιʹ | | 1574 | ͵αφοδʹ |
| 64 | ξδʹ | | 12345 | αΜ͵βτμεʹ |
| 90 | ϙʹ (koppa) | | 0 | ō (Ptolemy's zero) |

The keraia ʹ (U+0374) follows the number and the lower numeral sign ͵ (U+0375)
marks thousands. Whole myriads are written as a count followed by Μ. The KoineMC
Sans font in the pack has all of these characters.

## Where numbers change

- Item stack counts in slots and the hotbar
- The experience level above the hotbar
- The F3 debug screen (coordinates, block, chunk, FPS…). Decimal fractions lose
  trailing zeros, so `70.000` shows as `οʹ` and `64.05` as `ξδʹ.ōεʹ`.
- Numbers inside translated text: durability, enchanting costs, page numbers,
  attribute values, chat messages like "Gave 64 …", and digits in the
  translations themselves.

Left alone: digit runs that follow a Latin letter or underscore (`x86_64`,
`r1`), formatting codes (`§6`), runs longer than 12 digits (seeds), and typed
text such as chat input, signs and item names.

## Settings

- Press **N** to turn Greek numerals on or off (rebind it under Controls → Miscellaneous).
- With [Mod Menu](https://modrinth.com/mod/modmenu) installed, the mod's config
  button opens a screen with a switch for each place above, the keraia, and
  capital letters (ΑʹΒʹΓʹ, ϚʹϘʹϠʹ).
- Without Mod Menu, edit `config/koinenumerals.json`.

## Keyman and other Greek input methods (Windows)

Keyman swallows every key its keyboard maps (all the letters, for a polytonic
Greek keyboard) and sends the Greek character instead. Minecraft then never
sees W, A, S, D, E, T, Q and so on, so controls stop working while Keyman is
on. The mod's **Keyman key fix** reads the physical key state from Windows each
frame and passes Minecraft any press it missed, so movement, the inventory,
chat and the other keys work as usual and Greek still goes into text boxes.
Keyman also deletes text (for Backspace, and when an accent replaces the vowel
before it) by sending a Backspace with scancode 255, which Minecraft doesn't
recognise; the fix turns those back into Backspace. It's on by default and can be turned off in the config (`"keyFix": false`).

To see exactly what keys and characters Minecraft receives, set
`"inputDebug": true` in `config/koinenumerals.json`, restart, and look for
`[input]` lines in `logs/latest.log`.

To try the fix on Linux or macOS: `./gradlew runClient -PsimulateKeyman` drops
real letter-key events the way Keyman does.

## Install

Needs Fabric Loader 0.17.3 or newer for 1.21.11. Fabric API is not required (the
one module it uses is bundled). Drop `koine-numerals-<version>.jar` into the
instance's `mods` folder.

## Build

    cd fabric-mod
    ./gradlew build        # jar in build/libs/, runs the unit tests
    ./gradlew runClient    # dev client with Mod Menu, for trying it out

Java 21. Uses Mojang's official mappings.
