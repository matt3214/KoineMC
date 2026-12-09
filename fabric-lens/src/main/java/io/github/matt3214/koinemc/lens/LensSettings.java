package io.github.matt3214.koinemc.lens;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Every tunable of the lens's cost, so testers can try them all. A server running the mod owns
 * them (ops change them with /koinelens set, saved to config/koinelens.properties) and sends
 * them to every player. On a server without the mod the client uses its own copy (/lens set),
 * where only the client-side modes (lamp, free) can work.
 */
public final class LensSettings {
    public enum Mode {
        /** Each use with an empty lamp costs 1 level for secondsPerLevel of lens. Needs the server mod. */
        LEVEL(true),
        /** The lamp refills by itself; empty, each use costs XP then hearts. Needs the server mod. */
        TOLL(true),
        /** The lamp refills by itself; empty, the lens refuses. Client only. */
        LAMP(false),
        /** No cost. */
        FREE(false);

        public final boolean needsServer;

        Mode(boolean needsServer) {
            this.needsServer = needsServer;
        }
    }

    /** What level mode does with no levels left. */
    public enum WhenBroke {
        /** Take hunger (hungerCost) first, hearts once the food bar is empty. */
        HUNGER,
        /** Take hearts (heartCost). */
        HEARTS,
        /** No lens. */
        REFUSE
    }

    public Mode mode = Mode.LEVEL;
    /** level: lens time bought with one level. */
    public float secondsPerLevel = 5;
    /** level: with no levels left: hunger then hearts (default), hearts only, or refuse. */
    public WhenBroke whenBroke = WhenBroke.HUNGER;
    /** level (hunger): food points taken per use (a drumstick is 2). */
    public int hungerCost = 4;
    /** level (hearts) / toll: health taken per charge, in half hearts. */
    public float heartCost = 2;
    /** toll: XP points per charge. */
    public int tollXp = 7;
    /** toll: seconds between charges while held on an empty lamp. */
    public float tollEvery = 5;
    /** lamp / toll: seconds of lens in a full lamp. */
    public float lampSeconds = 30;
    /** lamp / toll: minutes for an empty lamp to refill while playing in Greek. */
    public float refillMinutes = 10;
    /** lamp / toll: seconds of oil every new peek costs. */
    public float startSeconds = 1;

    public static final String[] KEYS = {"mode", "secondsPerLevel", "whenBroke", "hungerCost", "heartCost", "tollXp",
            "tollEvery", "lampSeconds", "refillMinutes", "startSeconds"};

    public Map<String, String> toMap() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("mode", mode.name().toLowerCase(Locale.ROOT));
        m.put("secondsPerLevel", fmt(secondsPerLevel));
        m.put("whenBroke", whenBroke.name().toLowerCase(Locale.ROOT));
        m.put("hungerCost", Integer.toString(hungerCost));
        m.put("heartCost", fmt(heartCost));
        m.put("tollXp", Integer.toString(tollXp));
        m.put("tollEvery", fmt(tollEvery));
        m.put("lampSeconds", fmt(lampSeconds));
        m.put("refillMinutes", fmt(refillMinutes));
        m.put("startSeconds", fmt(startSeconds));
        return m;
    }

    public static LensSettings fromMap(Map<String, String> m) {
        LensSettings s = new LensSettings();
        m.forEach(s::set);
        return s;
    }

    /** Sets one value; returns an error message, or null if it worked. */
    public String set(String key, String value) {
        try {
            String v = value.trim();
            switch (key) {
                case "mode" -> mode = Mode.valueOf(v.toUpperCase(Locale.ROOT));
                case "secondsPerLevel" -> secondsPerLevel = positive(v);
                case "whenBroke" -> whenBroke = WhenBroke.valueOf(v.toUpperCase(Locale.ROOT));
                case "hungerCost" -> hungerCost = (int) nonNegative(v);
                case "heartCost" -> heartCost = nonNegative(v);
                case "tollXp" -> tollXp = (int) nonNegative(v);
                case "tollEvery" -> tollEvery = positive(v);
                case "lampSeconds" -> lampSeconds = positive(v);
                case "refillMinutes" -> refillMinutes = positive(v);
                case "startSeconds" -> startSeconds = nonNegative(v);
                default -> {
                    return "Unknown setting " + key + ". Settings: " + String.join(", ", KEYS);
                }
            }
            return null;
        } catch (IllegalArgumentException e) {
            return "Bad value for " + key + ": " + value + " (" + hint(key) + ")";
        }
    }

    public static String hint(String key) {
        return switch (key) {
            case "mode" -> "level, toll, lamp or free";
            case "whenBroke" -> "hunger, hearts or refuse";
            case "tollXp", "hungerCost" -> "a whole number";
            default -> "a number";
        };
    }

    private static float positive(String v) {
        float f = Float.parseFloat(v);
        if (!(f > 0)) throw new IllegalArgumentException();
        return f;
    }

    private static float nonNegative(String v) {
        float f = Float.parseFloat(v);
        if (!(f >= 0)) throw new IllegalArgumentException();
        return f;
    }

    private static String fmt(float f) {
        return f == Math.rint(f) ? Integer.toString((int) f) : Float.toString(f);
    }

    public static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("koinelens.properties");
    }

    public static LensSettings load() {
        LensSettings s = new LensSettings();
        Path f = file();
        if (Files.exists(f)) {
            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(f)) {
                p.load(r);
                for (String k : p.stringPropertyNames()) s.set(k, p.getProperty(k));
            } catch (Exception e) {
                KoineLens.LOG.warn("Could not read {}", f, e);
            }
        } else {
            s.save();
        }
        return s;
    }

    public void save() {
        Properties p = new Properties();
        p.putAll(toMap());
        try {
            Files.createDirectories(file().getParent());
            try (Writer w = Files.newBufferedWriter(file())) {
                p.store(w, "Koine Lens cost settings. mode: level | toll | lamp | free; whenBroke: hunger | hearts | refuse");
            }
        } catch (Exception e) {
            KoineLens.LOG.warn("Could not save {}", file(), e);
        }
    }
}
