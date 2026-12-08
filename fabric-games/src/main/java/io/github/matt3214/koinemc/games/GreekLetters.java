package io.github.matt3214.koinemc.games;

import java.text.Normalizer;

/** Pure helpers for Greek initials and letter names (no Minecraft classes, so they unit-test). */
public final class GreekLetters {
    /** The 24 letters, lower case, in alphabet order. */
    public static final String LETTERS = "αβγδεζηθικλμνξοπρστυφχψω";

    private static final String[] NAMES = {
        "ἄλφα", "βῆτα", "γάμμα", "δέλτα", "ἒ ψιλόν", "ζῆτα", "ἦτα", "θῆτα",
        "ἰῶτα", "κάππα", "λάμβδα", "μῦ", "νῦ", "ξῖ", "ὂ μικρόν", "πῖ",
        "ῥῶ", "σίγμα", "ταῦ", "ὖ ψιλόν", "φῖ", "χῖ", "ψῖ", "ὦ μέγα"
    };

    private GreekLetters() {}

    /**
     * The first letter of a Koine name, ignoring accents, breathings, iota subscript,
     * case and any leading punctuation: "Ἄμμος" -> 'α', "Ὕδωρ" -> 'υ', "Ῥιπίς" -> 'ρ'.
     * Returns 0 when the name does not start with a Greek letter.
     */
    public static char initial(String name) {
        if (name == null) return 0;
        String bare = Normalizer.normalize(name, Normalizer.Form.NFD);
        for (int i = 0; i < bare.length(); i++) {
            char c = bare.charAt(i);
            if (Character.getType(c) == Character.NON_SPACING_MARK) continue;
            if (!Character.isLetter(c)) continue;
            char lower = Character.toLowerCase(c);
            if (lower == 'ς') lower = 'σ';
            return LETTERS.indexOf(lower) >= 0 ? lower : 0;
        }
        return 0;
    }

    public static boolean startsWith(String name, char letter) {
        return letter != 0 && initial(name) == letter;
    }

    public static char upper(char letter) {
        return Character.toUpperCase(letter);
    }

    /** Traditional name of the letter, e.g. 'λ' -> "λάμβδα". */
    public static String name(char letter) {
        int i = LETTERS.indexOf(letter);
        return i < 0 ? String.valueOf(letter) : NAMES[i];
    }
}
