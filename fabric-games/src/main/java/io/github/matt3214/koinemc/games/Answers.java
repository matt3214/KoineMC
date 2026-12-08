package io.github.matt3214.koinemc.games;

import java.text.Normalizer;
import java.util.*;

/** Pure helpers for comparing typed Greek answers (no Minecraft classes, so they unit-test). */
public final class Answers {
    private static final Set<String> ARTICLES = Set.of("ο", "η", "το", "οι", "αι", "τα", "τον", "την", "του", "της");

    private Answers() {}

    /**
     * Folds an answer for exact comparison: no accents, breathings or iota subscript,
     * lower case, final sigma as sigma, punctuation dropped, a leading article removed.
     * "ὁ Ἄρτος." and "αρτος" both become "αρτος".
     */
    public static String normalize(String s) {
        if (s == null) return "";
        String bare = Normalizer.normalize(s, Normalizer.Form.NFD);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < bare.length(); i++) {
            char c = bare.charAt(i);
            if (Character.getType(c) == Character.NON_SPACING_MARK) continue;
            if (Character.isLetter(c)) {
                char l = Character.toLowerCase(c);
                b.append(l == 'ς' ? 'σ' : l);
            } else if (Character.isWhitespace(c)) {
                b.append(' ');
            }
        }
        List<String> words = new ArrayList<>(Arrays.asList(b.toString().trim().split(" +")));
        if (words.size() > 1 && ARTICLES.contains(words.get(0))) words.remove(0);
        return String.join(" ", words).trim();
    }

    public static boolean exact(String answer, Collection<String> references) {
        String a = normalize(answer);
        if (a.isEmpty()) return false;
        for (String r : references) if (a.equals(normalize(r))) return true;
        return false;
    }

    /**
     * Offline judge on the same 0-4 scale as the panel, from spelling alone:
     * 4 exact, 3 within a couple of letters, 2 same start, 0 otherwise.
     */
    public static double localScore(String answer, Collection<String> references) {
        String a = normalize(answer);
        if (a.isEmpty() || !isGreek(a)) return 0;
        double best = 0;
        for (String ref : references) {
            String r = normalize(ref);
            if (r.isEmpty()) continue;
            if (a.equals(r)) return 4;
            int d = distance(a, r);
            if (d <= Math.max(1, r.length() / 4)) best = Math.max(best, 3);
            else if (commonPrefix(a, r) >= Math.min(3, r.length())) best = Math.max(best, 2);
        }
        return best;
    }

    static boolean isGreek(String s) {
        for (int i = 0; i < s.length(); i++) {
            Character.UnicodeBlock b = Character.UnicodeBlock.of(s.charAt(i));
            if (b == Character.UnicodeBlock.GREEK || b == Character.UnicodeBlock.GREEK_EXTENDED) return true;
        }
        return false;
    }

    static int commonPrefix(String a, String b) {
        int n = 0;
        while (n < a.length() && n < b.length() && a.charAt(n) == b.charAt(n)) n++;
        return n;
    }

    /** Levenshtein edit distance. */
    static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int sub = prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                cur[j] = Math.min(sub, Math.min(prev[j] + 1, cur[j - 1] + 1));
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    /** Minimal RFC 4180 CSV reader (quoted fields may hold commas, quotes and newlines). */
    public static List<List<String>> csv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder f = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { f.append('"'); i++; }
                    else quoted = false;
                } else f.append(c);
            } else if (c == '"') quoted = true;
            else if (c == ',') { row.add(f.toString()); f.setLength(0); }
            else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(f.toString()); f.setLength(0);
                if (!(row.size() == 1 && row.get(0).isEmpty())) rows.add(row);
                row = new ArrayList<>();
            } else f.append(c);
        }
        if (f.length() > 0 || !row.isEmpty()) { row.add(f.toString()); rows.add(row); }
        return rows;
    }
}
