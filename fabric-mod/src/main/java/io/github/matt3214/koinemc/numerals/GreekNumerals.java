package io.github.matt3214.koinemc.numerals;

/**
 * Converts Arabic numbers to Greek alphabetic (Milesian) numerals.
 *
 * <pre>
 *   1 → αʹ    6 → ϛʹ    10 → ιʹ    90 → ϙʹ    100 → ρʹ    900 → ϡʹ
 *   1574 → ͵αφοδʹ      12345 → αΜ͵βτμεʹ      0 → ō
 * </pre>
 *
 * The keraia (U+0374) follows the number, the lower numeral sign (U+0375)
 * marks thousands, and whole myriads are written as a count followed by Μ.
 * Zero, which the Greeks wrote only in astronomy, is Ptolemy's ō.
 */
public final class GreekNumerals {
    public static final char KERAIA = 'ʹ';
    public static final char LOWER_NUMERAL_SIGN = '͵';
    public static final String MYRIAD = "Μ";
    public static final String ZERO = "ō";

    // ones, tens and hundreds, index 0 unused
    private static final char[] ONES = {0, 'α', 'β', 'γ', 'δ', 'ε', 'ϛ', 'ζ', 'η', 'θ'};
    private static final char[] TENS = {0, 'ι', 'κ', 'λ', 'μ', 'ν', 'ξ', 'ο', 'π', 'ϙ'};
    private static final char[] HUNDREDS = {0, 'ρ', 'σ', 'τ', 'υ', 'φ', 'χ', 'ψ', 'ω', 'ϡ'};

    /** Digit runs longer than this (seeds, hashes) are left alone. */
    static final int MAX_DIGITS = 12;

    private GreekNumerals() {}

    public static String toGreek(long n, boolean keraia, boolean uppercase) {
        if (n < 0) return "-" + toGreek(-n, keraia, uppercase);
        if (n == 0) return uppercase ? "Ō" : ZERO;
        StringBuilder sb = new StringBuilder();
        appendLetters(sb, n);
        if (keraia) sb.append(KERAIA);
        String s = sb.toString();
        return uppercase ? upper(s) : s;
    }

    private static void appendLetters(StringBuilder sb, long n) {
        if (n >= 10_000) {
            appendLetters(sb, n / 10_000);
            sb.append(MYRIAD);
            n %= 10_000;
            if (n == 0) return;
        }
        int v = (int) n;
        if (v >= 1000) {
            sb.append(LOWER_NUMERAL_SIGN).append(ONES[v / 1000]);
            v %= 1000;
        }
        if (v >= 100) { sb.append(HUNDREDS[v / 100]); v %= 100; }
        if (v >= 10) { sb.append(TENS[v / 10]); v %= 10; }
        if (v > 0) sb.append(ONES[v]);
    }

    private static String upper(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case 'ϛ' -> sb.append('Ϛ');
                case 'ϙ' -> sb.append('Ϙ');
                case 'ϡ' -> sb.append('Ϡ');
                default -> sb.append(Character.toUpperCase(c));
            }
        }
        return sb.toString();
    }

    /**
     * Replaces every run of ASCII digits in {@code text} with a Greek numeral.
     * Leaves alone: digits after the formatting sign §, runs that follow a Latin
     * letter or underscore (x86_64, r1), and runs longer than {@link #MAX_DIGITS}.
     * A unit after the number is fine (3420MB). In a decimal fraction trailing
     * zeros are dropped (70.000 → οʹ) and leading zeros become ō (64.05 → ξδʹ.ōεʹ).
     */
    public static String convertDigits(String text, boolean keraia, boolean uppercase) {
        if (text == null || text.isEmpty()) return text;
        StringBuilder out = null;
        int len = text.length();
        int i = 0;
        int copiedTo = 0;
        while (i < len) {
            char c = text.charAt(i);
            if (c == '§') { i += 2; continue; }
            if (!isDigit(c)) { i++; continue; }
            int start = i;
            while (i < len && isDigit(text.charAt(i))) i++;
            int end = i;
            if (end - start > MAX_DIGITS) continue;
            boolean afterCode = start >= 2 && text.charAt(start - 2) == '§';
            if (start > 0 && !afterCode && isLatinLetter(text.charAt(start - 1))) continue;
            boolean fraction = start >= 2 && text.charAt(start - 1) == '.' && isDigit(text.charAt(start - 2));
            if (out == null) out = new StringBuilder(len + 8);
            if (fraction) {
                // 70.000 → 70, 64.050 → 64.05: drop trailing zeros, and the point if nothing is left
                int last = end;
                while (last > start && text.charAt(last - 1) == '0') last--;
                if (last == start) {
                    out.append(text, copiedTo, start - 1);
                    copiedTo = end;
                    continue;
                }
                out.append(text, copiedTo, start);
                appendRun(out, text, start, last, keraia, uppercase);
                copiedTo = end;
                continue;
            }
            out.append(text, copiedTo, start);
            appendRun(out, text, start, end, keraia, uppercase);
            copiedTo = end;
        }
        if (out == null) return text;
        out.append(text, copiedTo, len);
        return out.toString();
    }

    /** Leading zeros become ō each, then the value. */
    private static void appendRun(StringBuilder out, String text, int start, int end, boolean keraia, boolean uppercase) {
        int z = start;
        while (z < end - 1 && text.charAt(z) == '0') {
            out.append(uppercase ? "Ō" : ZERO);
            z++;
        }
        out.append(toGreek(Long.parseLong(text.substring(z, end)), keraia, uppercase));
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isLatinLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }
}
