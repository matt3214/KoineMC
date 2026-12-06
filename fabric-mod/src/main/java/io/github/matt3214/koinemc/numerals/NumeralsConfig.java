package io.github.matt3214.koinemc.numerals;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

/** Settings, saved to config/koinenumerals.json. */
public final class NumeralsConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static NumeralsConfig instance = new NumeralsConfig();
    /** Bumped on every change so cached translations are rebuilt. */
    private static volatile int generation = 0;

    public boolean enabled = true;
    public boolean itemCounts = true;
    public boolean xpLevel = true;
    public boolean debugScreen = true;
    public boolean translatedText = true;
    public boolean keraia = true;
    public boolean uppercase = false;
    /** Read physical keys on Windows when Keyman swallows them (see KeyFallback). */
    public boolean keyFix = true;
    /** Log every key and character event Minecraft receives, for diagnosing input methods. */
    public boolean inputDebug = false;
    /**
     * Experimental: detach the Windows input-method context from the game
     * window, so Keyman edits text with plain Backspace and Unicode key events
     * (which Minecraft understands) instead of through Text Services.
     */
    public boolean detachIme = false;

    public static NumeralsConfig get() { return instance; }
    public static int generation() { return generation; }

    public static boolean active(boolean feature) { return instance.enabled && feature; }

    public static String convert(String text) {
        return GreekNumerals.convertDigits(text, instance.keraia, instance.uppercase);
    }

    public static String number(long n) {
        return GreekNumerals.toGreek(n, instance.keraia, instance.uppercase);
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("koinenumerals.json");
    }

    public static void load() {
        Path f = file();
        if (Files.exists(f)) {
            try (Reader r = Files.newBufferedReader(f)) {
                NumeralsConfig c = GSON.fromJson(r, NumeralsConfig.class);
                if (c != null) instance = c;
            } catch (Exception e) {
                KoineNumerals.LOG.warn("Could not read {}, using defaults", f, e);
            }
        }
        save();
    }

    public static void save() {
        generation++;
        try {
            Files.createDirectories(file().getParent());
            try (Writer w = Files.newBufferedWriter(file())) {
                GSON.toJson(instance, w);
            }
        } catch (IOException e) {
            KoineNumerals.LOG.warn("Could not save {}", file(), e);
        }
    }
}
