package io.github.matt3214.koinemc.lens;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The KoineMC word list (res curriculum phase 2), parsed from the bundled CSV.
 * Pure Java so it can be unit tested without Minecraft.
 */
public final class LexiconData {
    public record Entry(String unit, String english, String key, String greek, String genitive,
                        String texture, String ref, String note, String verseGr, String verseEn,
                        String boldGr, String boldEn) {
        /** "ὁ λίθος, λίθου" */
        public String headword() {
            return genitive.isEmpty() ? greek : greek + ", " + genitive;
        }
    }

    public record Match(Entry entry, boolean guess) {}

    /** Articles, prepositions and particles: never used on their own to pick an entry. */
    private static final Set<String> STOP = Set.of(
            "ο", "η", "το", "οι", "αι", "τα", "του", "τησ", "των", "τω", "τη", "τοισ", "ταισ",
            "τον", "την", "τουσ", "τασ", "και", "δε", "τε", "εν", "εισ", "εκ", "εξ", "απο", "επι",
            "προσ", "μετα", "δια", "κατα", "περι", "υπο", "υπερ", "παρα", "συν", "αν", "μη", "ου",
            "ουκ", "ουχ", "γαρ", "ουν", "ωσ", "αυτου", "αυτησ", "αυτων", "εστι", "εστιν");

    private final List<Entry> entries;
    private final Map<String, Entry> byForm = new HashMap<>();
    private final Map<String, Entry> byKey = new HashMap<>();

    public LexiconData(List<Entry> entries) {
        this.entries = List.copyOf(entries);
        for (Entry e : entries) {
            if (!e.key().isEmpty()) byKey.putIfAbsent(e.key(), e);
            index(e.greek(), e);
            index(e.genitive(), e);
            index(e.boldGr(), e);
        }
    }

    private void index(String phrase, Entry e) {
        if (phrase.isEmpty()) return;
        String whole = normalize(phrase);
        if (!whole.isEmpty()) byForm.putIfAbsent(whole, e);
        for (String w : phrase.split("[\\s,;·.]+")) {
            String n = normalize(w);
            if (n.length() >= 3 && !STOP.contains(n)) byForm.putIfAbsent(n, e);
        }
    }

    public List<Entry> entries() {
        return entries;
    }

    public Entry byKey(String key) {
        return key == null ? null : byKey.get(key);
    }

    /** Finds the entry for a word as it appears in game text (any accents or case). */
    public Match lookup(String word) {
        String n = normalize(word);
        if (n.isEmpty() || STOP.contains(n)) return null;
        Entry exact = byForm.get(n);
        if (exact != null) return new Match(exact, false);
        // Inflected forms: share a long enough stem with an indexed form.
        Entry best = null;
        int bestLen = 0;
        for (Map.Entry<String, Entry> f : byForm.entrySet()) {
            String form = f.getKey();
            if (form.indexOf(' ') >= 0) continue;
            int common = commonPrefix(n, form);
            int needed = Math.max(4, Math.min(n.length(), form.length()) - 2);
            if (common >= needed && common > bestLen) {
                bestLen = common;
                best = f.getValue();
            }
        }
        return best == null ? null : new Match(best, true);
    }

    /** Search box filter: Greek (accent-insensitive) or English substring. */
    public List<Entry> search(String query) {
        String q = query.trim();
        if (q.isEmpty()) return entries;
        String g = normalize(q);
        String en = q.toLowerCase(Locale.ROOT);
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if ((!g.isEmpty() && (normalize(e.greek()).contains(g) || normalize(e.genitive()).contains(g)))
                    || e.english().toLowerCase(Locale.ROOT).contains(en)) {
                out.add(e);
            }
        }
        return out;
    }

    private static int commonPrefix(String a, String b) {
        int n = Math.min(a.length(), b.length());
        int i = 0;
        while (i < n && a.charAt(i) == b.charAt(i)) i++;
        return i;
    }

    /** Strips accents and breathings, lowercases, folds final sigma, keeps letters and single spaces. */
    public static String normalize(String s) {
        if (s == null) return "";
        String d = Normalizer.normalize(s, Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(d.length());
        boolean space = false;
        for (int i = 0; i < d.length(); ) {
            int cp = d.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.getType(cp) == Character.NON_SPACING_MARK) continue;
            if (Character.isLetter(cp)) {
                if (space && sb.length() > 0) sb.append(' ');
                space = false;
                cp = Character.toLowerCase(cp);
                if (cp == 'ς') cp = 'σ';
                sb.appendCodePoint(cp);
            } else if (Character.isWhitespace(cp)) {
                space = true;
            }
        }
        return sb.toString();
    }

    public static LexiconData load(InputStream in) throws IOException {
        List<Entry> list = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            List<List<String>> rows = parseCsv(r);
            if (rows.isEmpty()) return new LexiconData(list);
            List<String> header = rows.get(0);
            for (List<String> row : rows.subList(1, rows.size())) {
                Map<String, String> m = new HashMap<>();
                for (int i = 0; i < header.size() && i < row.size(); i++) m.put(header.get(i), row.get(i).trim());
                if (m.getOrDefault("greek", "").isEmpty()) continue;
                m.replaceAll((k, v) -> v.replaceAll("[\u2E00-\u2E05]", ""));
                list.add(new Entry(m.getOrDefault("unit", ""), m.getOrDefault("english", ""),
                        m.getOrDefault("key", ""), m.get("greek"), m.getOrDefault("genitive", ""),
                        m.getOrDefault("texture", ""), m.getOrDefault("ref", ""), m.getOrDefault("note", ""),
                        m.getOrDefault("verse_gr", ""), m.getOrDefault("verse_en", ""),
                        m.getOrDefault("bold_gr", ""), m.getOrDefault("bold_en", "")));
            }
        }
        return new LexiconData(list);
    }

    /** Minimal RFC 4180 reader (quoted fields, doubled quotes, newlines in quotes). */
    static List<List<String>> parseCsv(BufferedReader r) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        int c;
        while ((c = r.read()) != -1) {
            if (quoted) {
                if (c == '"') {
                    r.mark(1);
                    int next = r.read();
                    if (next == '"') field.append('"');
                    else {
                        quoted = false;
                        if (next != -1) r.reset();
                    }
                } else field.append((char) c);
            } else if (c == '"') quoted = true;
            else if (c == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r') {
                    r.mark(1);
                    if (r.read() != '\n') r.reset();
                }
                row.add(field.toString());
                field.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else field.append((char) c);
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }
}
