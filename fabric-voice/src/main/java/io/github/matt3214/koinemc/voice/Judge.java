package io.github.matt3214.koinemc.voice;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Decides which words of a sentence were English.
 *
 * <p>The test is Whisper's language detector on the whole sentence: when it is sure enough
 * that the sentence is English, every word in it costs. Short sentences need more certainty,
 * because the detector is unreliable on very short sounds.
 *
 * <p>What this does not catch: one English word said in the middle of a Greek sentence without
 * a pause. Whisper treats such a sentence as Greek and usually writes the word in Greek letters
 * too (tested: 0 of 40 such words caught), so no setting could catch them without also charging
 * for Greek. An English word said on its own, after a short pause, is a sentence of its own and
 * is caught.
 */
public final class Judge {
    /** The verdict on one sentence. */
    public record Verdict(List<String> english, double threshold) {
        public boolean caught() { return !english.isEmpty(); }
    }

    /** Things Whisper is known to "hear" in short noises; not charged when they are all it heard. */
    private static final Set<String> PHANTOMS = Set.of(
        "you", "thank you", "thanks", "thank you very much", "thanks for watching",
        "thank you for watching", "bye", "the end", "please subscribe");

    private Judge() {}

    /** Lowercase Latin letters and inner apostrophes only, or "" if the word has none. */
    static String clean(String w) {
        String s = w.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 'a' && ch <= 'z') b.append(ch);
            else if (ch == '\'' && b.length() > 0) b.append(ch);
        }
        while (b.length() > 0 && b.charAt(b.length() - 1) == '\'') b.setLength(b.length() - 1);
        return b.toString();
    }

    /** True when the word is written only in Latin letters (and punctuation), no Greek or digits. */
    static boolean latinOnly(String w) {
        boolean letter = false;
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            if (Character.isLetter(ch)) {
                if (Character.UnicodeScript.of(ch) != Character.UnicodeScript.LATIN) return false;
                letter = true;
            } else if (Character.isDigit(ch)) {
                return false;
            }
        }
        return letter;
    }

    /** How sure Whisper must be for a sentence of this length. */
    static double threshold(double seconds, VoiceConfig c) {
        if (seconds < 1.0) return Math.max(c.englishThreshold, c.shortThreshold);
        if (seconds < 2.0) return Math.max(c.englishThreshold, c.mediumThreshold);
        return c.englishThreshold;
    }

    public static Verdict judge(WhisperEngine.Heard h, double seconds, VoiceConfig c) {
        double bar = threshold(seconds, c);
        if (h.english() < bar) return new Verdict(List.of(), bar);
        Set<String> ignore = lower(c.ignoreWords);
        Set<String> allow = lower(c.allowWords);
        String all = String.join(" ", h.words().stream().map(w -> clean(w.text())).filter(s -> !s.isEmpty()).toList());
        if (seconds < 2.0 && PHANTOMS.contains(all)) return new Verdict(List.of(), bar);
        List<String> out = new ArrayList<>();
        for (WhisperEngine.Word w : h.words()) {
            if (!latinOnly(w.text())) continue;
            String s = clean(w.text());
            if (s.isEmpty() || w.p() < c.wordConfidence) continue;
            if (ignore.contains(s) || allow.contains(s)) continue;
            out.add(s);
        }
        // Nobody says more than ~4 words a second; anything beyond is Whisper inventing text.
        int most = (int) Math.ceil(seconds * 4) + 1;
        if (out.size() > most) out = new ArrayList<>(out.subList(0, most));
        return new Verdict(out, bar);
    }

    private static Set<String> lower(List<String> l) {
        Set<String> s = new HashSet<>();
        if (l != null) for (String x : l) s.add(x.toLowerCase(Locale.ROOT).strip());
        return s;
    }
}
