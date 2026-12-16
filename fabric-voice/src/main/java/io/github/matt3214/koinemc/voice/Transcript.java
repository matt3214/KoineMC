package io.github.matt3214.koinemc.voice;

import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The record of everything said:
 * <ul>
 *   <li>{@code koinevoice/transcripts/YYYY-MM-DD.txt}: one line per sentence, e.g.
 *       {@code [18:05:12] Δαρείου καὶ Παρυσάτιδος γίγνονται παῖδες δύο}, and for a slip
 *       {@code [18:05:20] ὁ creeper ἔρχεται   ⟨English: creeper · −1 ❤⟩}</li>
 *   <li>{@code koinevoice/sphalmata.csv}: every distinct English word ever caught, how often,
 *       and when first and last (the running list of σφάλματα).</li>
 * </ul>
 */
public final class Transcript {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    /** Distinct slips this game session -> count (render thread). */
    private static final Map<String, Integer> SESSION = new LinkedHashMap<>();

    private Transcript() {}

    public static int sessionDistinct() { return SESSION.size(); }
    public static int sessionTotal() { return SESSION.values().stream().mapToInt(Integer::intValue).sum(); }

    static synchronized void write(LocalDateTime at, String text, List<String> english, double hearts, boolean playing) {
        try {
            Path f = VoiceConfig.dir().resolve("transcripts").resolve(at.format(DAY) + ".txt");
            Files.createDirectories(f.getParent());
            StringBuilder line = new StringBuilder("[").append(at.format(TIME)).append("] ")
                .append(text == null || text.isBlank() ? "…" : text.replace('\n', ' ').strip());
            if (!english.isEmpty()) {
                line.append("   ⟨English: ").append(String.join(", ", english));
                if (hearts > 0) line.append(String.format(Locale.ROOT, " · −%s ❤", hearts == Math.floor(hearts) ? Integer.toString((int) hearts) : Double.toString(hearts)));
                line.append('⟩');
            }
            if (!playing) line.append("   (paused)");
            try (Writer w = Files.newBufferedWriter(f, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                w.write(line.append('\n').toString());
            }
        } catch (Exception e) {
            KoineVoice.LOG.warn("Could not write transcript", e);
        }
    }

    /** Adds caught words to this session's tally and to sphalmata.csv. */
    static synchronized void countSlips(List<String> words) {
        if (words.isEmpty()) return;
        for (String w : words) SESSION.merge(w, 1, Integer::sum);
        Path f = VoiceConfig.dir().resolve("sphalmata.csv");
        Map<String, String[]> all = new TreeMap<>();
        try {
            if (Files.exists(f)) {
                for (String l : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    String[] p = l.split(",");
                    if (p.length >= 4 && !p[0].equals("word")) all.put(p[0], p);
                }
            }
            String now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            for (String w : words) {
                String[] p = all.get(w);
                if (p == null) all.put(w, new String[] {w, "1", now, now});
                else all.put(w, new String[] {w, Integer.toString(Integer.parseInt(p[1]) + 1), p[2], now});
            }
            StringBuilder out = new StringBuilder("word,count,first,last\n");
            all.values().stream()
                .sorted((a, b) -> Integer.parseInt(b[1]) - Integer.parseInt(a[1]))
                .forEach(p -> out.append(String.join(",", p)).append('\n'));
            Files.createDirectories(f.getParent());
            Files.writeString(f, out.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            KoineVoice.LOG.warn("Could not update sphalmata.csv", e);
        }
    }
}
