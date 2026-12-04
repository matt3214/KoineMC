# How KoineMC chooses a Koine word for a game term

This is the policy behind `res/curriculum/phase2.csv` (516 words) and
`phase1.csv` (50 words). Every row in those files is locked: the deck shows
it and the translator must use it in game (see `koine_study/overrides.py`).

## What other projects do

- **Minecraft's own Crowdin translations** keep a Mojang glossary of names that
  stay untranslated in every language, joke languages included: Creeper,
  Enderman, Nether, Ender, Redstone. The in-game Latin file follows it
  ("Margarita Ender", "Pulvis redstone") and translates everything else
  descriptively ("Gladius adamantinus", "Mensa fabricationis", "Resurrectus"
  for Zombie). KoineMC is a private study pack, not bound by that glossary,
  so it translates those names too. Reading them in Greek is the point.
- **Vicipaedia (Latin Wikipedia)** forbids user coinages ("Noli fingere"):
  every Latin word must be attested in a printed source, classical or
  Neo-Latin. That is the right default, but a game needs words for things no
  ancient author named, so KoineMC allows coinages and labels them.
- **The Vatican's *Lexicon Recentis Latinitatis*** coins modern terms from
  classical roots and descriptive phrases (*ignitabulum nicotianum* for a
  lighter). KoineMC does the same for game concepts, using Koine
  word-formation (-τήριον, -ιον, -εύς, -ικός, compounds).
- **Spoken Ancient Greek teaching** (Polis Institute and others) and the
  rejected Ancient Greek Wikipedia proposals reuse ancient words in new
  senses where the sense is close, and compound ancient roots otherwise.
  KoineMC follows that, but never borrows a Modern Greek form: Modern
  Greek coinages count only when their parts and endings are ancient, and
  they are flagged.

## The order of preference

1. **New Testament word in the same sense.** Checked against SBLGNT
   lemmas (MorphGNT). Example: ἡ ἀνθρακιά "campfire" (John 18:18).
2. **Septuagint word.** Checked against Rahlfs lemmas on Matthew's PC.
   Example: ἡ πλίνθος "bricks" (Gen 11:3).
3. **Wider Koine corpus (330 BC to AD 400).** Checked against GLAUx
   lemma counts for that period: papyri, Polybius, Plutarch, Josephus,
   Galen, Dioscorides. Example: τὸ σκαφεῖον "pickaxe".
4. **Classical word.** Attested in GLAUx before 330 BC only, or in the
   standard lexicons. Example: ὁ γαστραφέτης "crossbow" (Hellenistic
   artillery writers).
5. **Coinage** from ancient roots, or a descriptive phrase, when nothing
   ancient fits. Every coinage is flagged for review. Example:
   ἡ πυρίκονις "gunpowder".

The `source` column records which tier the headword reached, and
`review` = yes marks every rendering Matthew should check.

## Rules of thumb

- **One word, one thing.** No two rows share a Greek form, and each English
  term locks to exactly one Greek term in game.
- **Reverence.** Words with strong theological weight are not used for
  trivial game mechanics: Ἕτοιμον, not Τετέλεσται, for "Done";
  ἡ ἀνάρρωσις, not παλιγγενεσία, for Regeneration. Where a biblical word is
  used playfully (τὸ δαιμόνιον for the Vex) it is flagged.
- **Materials are adjectives**, as in Latin and Greek: σιδηροῦς, χρυσοῦς,
  ἀδαμάντινος, ξύλινος, λίθινος, δερμάτινος ("Μάχαιρα σιδηρᾶ").
- **Mojang names become descriptions.** Creeper τὸ ἑρπετόν ("creeping
  thing", Acts 10:12), Nether τὰ κατώτερα ("the lower parts", Eph 4:9),
  the End ἡ ἐσχατιά ("the farthest edge"), redstone ἡ μίλτος ("red earth,
  vermilion", Jer 22:14 LXX).
- **Homonyms are noted.** ἀκακία is the acacia tree in Dioscorides but
  "innocence" in the LXX; κόρος is satiety but also a dry measure. Such rows
  get no verse, since the biblical verse would show the other sense.
- **Polytonic Koine only.** Game labels must pass `koine_check.py`. The
  checker's monotonic heuristic now accepts acute-only phrases where
  polytonic would add nothing ("Ψαμμίτης λίθος"), and it knows a few
  attested words ending in stressed -ιά (ἀνθρακιά, τροχιά, λαλιά).
- **Verses.** Each word gets the shortest NT verse (SBLGNT, CC BY 4.0) in
  which it is used in the sense meant (found by matching the Berean Standard
  Bible's English), else a Septuagint verse (Rahlfs via the CCAT morphology,
  CC BY-NC-SA 4.0). The English on the card is a literal translation of the
  Greek as written, with [brackets] for words English needs, drafted by a
  language model and spot-checked; the word is bold in both. Phrases only get
  a verse when the verse shows the headword in the sense meant.
- **Verbs** are given as the present infinitive with their objects marked by
  indefinites, as in the word index of *Koine at a Glance*: ἐσθίειν τι,
  πατάσσειν τινά, χρῆσθαί τινι, ἀκούειν τινός. Menu verbs also show the
  imperative a button would use (παῖζε).

## How the word list is checked

- `tests/test_curriculum.py` checks that every curriculum word is the word the
  game shows, that game labels pass the Koine checker, that breathings are
  present, that English terms are unique and units are numbered across files.
- Pictures come from the player's own client jar at build time. A picture
  that would appear on two cards is kept only on the first, since a shared
  picture can't be recalled from. Words without a picture get only the
  read-the-Greek card.
