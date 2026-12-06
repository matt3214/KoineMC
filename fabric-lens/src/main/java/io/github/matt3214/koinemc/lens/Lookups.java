package io.github.matt3214.koinemc.lens;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.state.GuiTextRenderState;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix3x2f;
import org.joml.Vector2f;

/**
 * Log of every peek, for tracking over time: .minecraft/koinelens/lookups.csv.
 *
 * Each Alt press is one event (the event column ties its rows together):
 *  - hud:     with no screen open, every line of text on screen in Greek at the moment you
 *             pressed (Jade/WAILA, action bar, item counts...), numbers as shown.
 *  - screen:  for all-English (Right Alt) with a screen open, every line on that screen.
 *  - lens:    each line that passed under the lens (once per event).
 *  - tooltip: each line of a tooltip the lens covered, numbers included.
 *  - end:     closing row for the event: which key ("lens" or "all") and seconds held.
 * Word cards (middle click) get their own "card" rows.
 * Columns: time, event, kind, screen, text, english, key, lexicon, seconds.
 */
public final class Lookups {
    private static final String HEADER = "time,event,kind,screen,text,english,key,lexicon,seconds";
    private static final Set<String> seen = new HashSet<>();
    private static String kind;
    private static String screen;
    private static String event = "";

    private Lookups() {}

    static void begin(String k, Minecraft mc) {
        kind = k;
        screen = screenName(mc);
        event = Long.toString(System.currentTimeMillis(), 36);
        seen.clear();
        if (mc.screen == null) snapshot("hud");
        else if ("all".equals(k)) snapshot("screen");
    }

    static void end(Minecraft mc, float seconds) {
        if (kind != null) write("end", screen, kind, "", "", "", String.format("%.1f", seconds));
        kind = null;
        seen.clear();
    }

    /** Every line of the last Greek frame. */
    private static void snapshot(String k) {
        for (GuiTextRenderState s : TextCapture.lastGreekFrame()) line(k, text(s.text));
    }

    /** Text drawn (last Greek frame) inside the lens rectangle, in GUI units. */
    static void lensFrame(float x0, float y0, float x1, float y1) {
        if (!"lens".equals(kind)) return;
        for (GuiTextRenderState s : TextCapture.lastGreekFrame()) {
            Matrix3x2f pose = new Matrix3x2f(s.pose);
            Vector2f a = pose.transformPosition(new Vector2f(s.x, s.y));
            Vector2f b = pose.transformPosition(new Vector2f(s.x + s.font.width(s.text), s.y + s.font.lineHeight));
            if (Math.max(a.x, b.x) < x0 || Math.min(a.x, b.x) > x1 || Math.max(a.y, b.y) < y0 || Math.min(a.y, b.y) > y1) continue;
            line("lens", text(s.text));
        }
    }

    /** A tooltip line hidden under the lens (in Greek, numerals as the game showed them). */
    public static void tooltip(FormattedCharSequence t) {
        if (kind != null) line("tooltip", text(t));
    }

    static void card(String word, String line, WordCard.Content c) {
        String key = LensLanguage.usable() ? LensLanguage.keyFor(line) : null;
        String english = c.english() != null ? c.english() : (c.entry() != null ? c.entry().english() : "");
        write("card", screenName(Minecraft.getInstance()), word + " — " + line, english,
                key == null ? "" : key, c.entry() != null ? c.entry().headword() : "", "");
    }

    private static void line(String k, String text) {
        text = text.strip();
        if (text.isEmpty() || text.codePoints().noneMatch(Character::isLetterOrDigit)) return;
        if (text.equals("λύχνος") || !seen.add(k + "\u0000" + text)) return;
        // A bare Greek numeral (item count, level): no lang key; English is the number.
        boolean numeral = NUMERAL.matcher(text).matches();
        String english = numeral ? arabic(text) : LensLanguage.usable() ? LensLanguage.englishFor(text) : null;
        String key = numeral ? null : LensLanguage.usable() ? LensLanguage.keyFor(text) : null;
        LexiconData.Entry e = key == null ? null : Lexicon.get().byKey(key);
        write(k, screen, text, english == null ? "" : english, key == null ? "" : key,
                e == null ? "" : e.headword(), "");
    }

    private static final java.util.regex.Pattern NUMERAL =
            java.util.regex.Pattern.compile("[\u0375]?[α-θιϙκλμνξοπρστυφχψωϛϡΜ]+[\u0374]?|ō");

    /** Value of a Greek alphabetic numeral as written by Koine Numerals (͵α = 1000). */
    static String arabic(String s) {
        String digits = "αβγδεϛζηθ", tens = "ικλμνξοπϙ", hundreds = "ρστυφχψωϡ";
        if (s.equals("ō")) return "0";
        int total = 0, mult = 1;
        for (int cp : s.codePoints().toArray()) {
            String c = new String(Character.toChars(cp));
            if (cp == 0x375) { mult = 1000; continue; }
            int v = digits.indexOf(c) >= 0 ? digits.indexOf(c) + 1
                    : tens.indexOf(c) >= 0 ? (tens.indexOf(c) + 1) * 10
                    : hundreds.indexOf(c) >= 0 ? (hundreds.indexOf(c) + 1) * 100 : 0;
            total += v * mult;
            mult = 1;
        }
        return Integer.toString(total);
    }

    static String text(FormattedCharSequence t) {
        StringBuilder sb = new StringBuilder();
        t.accept((i, style, cp) -> {
            sb.appendCodePoint(cp);
            return true;
        });
        return sb.toString();
    }

    private static String screenName(Minecraft mc) {
        return mc.screen == null ? "world" : mc.screen.getClass().getSimpleName();
    }

    private static void write(String kindCol, String... cols) {
        StringBuilder row = new StringBuilder(OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString());
        row.append(',').append(kindCol.equals("card") ? "" : event).append(',').append(kindCol);
        for (String c : cols) row.append(',').append(csv(c));
        row.append('\n');
        try {
            Path f = FabricLoader.getInstance().getGameDir().resolve("koinelens").resolve("lookups.csv");
            Files.createDirectories(f.getParent());
            if (!Files.exists(f)) Files.writeString(f, HEADER + "\n", StandardCharsets.UTF_8);
            Files.writeString(f, row, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        } catch (Exception e) {
            KoineLens.LOG.warn("Could not write lookup log", e);
        }
    }

    private static String csv(String s) {
        if (s == null) return "";
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
