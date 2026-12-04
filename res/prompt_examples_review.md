# Few-shot examples: Koine drafts for review

The old few-shot examples in `mc_translate*.py` taught the model Modern Greek
(γιὰ νὰ, Θὰ ἤθελες, τὶς as an article, monotonic Πάτησε τον πλήκτρο...). Every
example below is a **draft** by Claude. Each needs Matthew's sign-off before it
is trusted. Notes in *italics* mark the guesses.

| Key | English | Old (Modern) | Draft (Koine) |
|---|---|---|---|
| accessibility.onboarding.screen.narrator | Press enter to enable the narrator | Πάτησε τον πλήκτρο Enter για να ενεργοποιήσεις τον αφηγητή. / Πίεσον εἰσάγω γιὰ νὰ ἐνεργοποιήσῃς τὸν ἀφηγητή. | **Πίεσον τὸ Enter ἵνα ἄρξηται ὁ ἀναγινώσκων.** |
| accessibility.onboarding.screen.title | Welcome to Minecraft! Would you like to enable the Narrator or visit the Accessibility Settings? | Καλῶς ὑποδέχεσαι ... Θὰ ἤθελες νὰ ἐνεργοποιήσῃς ... τὶς ἐπιλογὲς προσβασιμότητας; | **Καλῶς ἐποίησας παραγενόμενος εἰς τὸ Minecraft! Θέλεις ἵνα ὁ ἀναγινώσκων ἀναγινώσκῃ σοι, ἢ ἐπισκέψασθαι τὰς διατάξεις τῆς προσαγωγῆς;** |
| advancement.advancementNotFound | Unknown advancement: %s | Ἀγνωστη προκοπή: %s | **Ἄγνωστος προκοπή: %s** |
| addServer.add | Done | Ἔτελειώθη | **Ἕτοιμον** |
| advancements.adventure.adventuring_time.description | Discover every biome | Ἀνακαλύψατε πᾶσαν τὴν βιότοπον. | **Εὑρὲ πάντα τὰ κλίματα.** |
| gui.chatReport.send | Send Report | Ἀποστολὴ Ἀναφορᾶς | unchanged; *ἀναφορά is Classical, not NT. Fine as a label?* |

## Reasoning and open questions

- **Narrator → ὁ ἀναγινώσκων**, "the one who reads aloud" (Rev 1:3, Mark 13:14).
  The old ἀφηγητής is Classical "guide/leader", and the narrator literally reads
  the screen aloud. *Guess: is a participle too wordy for a settings label?*
- **Press → Πίεσον** (aor. imv. of πιέζω, "press down", Luke 6:38). *Guess:
  θλῖψον is the other option; πιέζω felt closer to pressing a key.*
- **"Enable" → ἵνα ἄρξηται**, "so that it may begin". ἐνεργοποιέω is a Modern
  coinage. *Guess.*
- **Welcome → Καλῶς ἐποίησας παραγενόμενος**, "you did well to come", lifted from
  Acts 10:33. *Alternative: a plain Χαῖρε!*
- **Accessibility settings → αἱ διατάξεις τῆς προσαγωγῆς**. προσαγωγή is "access"
  in Rom 5:2 and Eph 2:18; διάταξις is "arrangement, ordinance" (cf. Rom 13:2).
  *Biggest guess of the set. Is the theological echo welcome or distracting?*
- **ἄγνωστος** is two-termination, so ἄγνωστος προκοπή is correct with a feminine
  noun. The old line also lacked its accent.
- **Done → Ἕτοιμον**, "ready". *Τετέλεσται (John 19:30) is the obvious Koine word
  for "finished", but putting the Lord's cry from the cross on a Minecraft button
  may feel irreverent, so it is not used. Your call.*
- **Biome → κλίμα**, "region" (Rom 15:23, 2 Cor 11:10). βιότοπος is 20th-century,
  and the old line also had the wrong gender (πᾶσαν τὴν) and a plural imperative.
  εὑρέ is one of the five oxytone aorist imperatives (εἰπέ, ἐλθέ, εὑρέ, ἰδέ, λαβέ).

All drafts pass `python koine_check.py`. That proves only that they have no
mechanical Modern tells, not that they are good Greek.
