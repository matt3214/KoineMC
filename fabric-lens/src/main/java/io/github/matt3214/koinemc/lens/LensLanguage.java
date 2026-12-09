package io.github.matt3214.koinemc.lens;

import io.github.matt3214.koinemc.lens.mixin.ClientLanguageAccessor;
import io.github.matt3214.koinemc.lens.mixin.I18nInvoker;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.locale.Language;

/** Swaps the game's language to English for one render pass. */
public final class LensLanguage {
    private static Language english;
    private static Map<String, String> greekToKey;
    private static Language saved;
    private static int depth;

    private LensLanguage() {}

    public static void invalidate() {
        english = null;
        greekToKey = null;
    }

    /** The game is drawing in English right now (lens pass, all-English frame, HUD English). */
    public static boolean active() {
        return depth > 0;
    }

    public static boolean usable() {
        return !"en_us".equals(Minecraft.getInstance().getLanguageManager().getSelected());
    }

    public static Language english() {
        if (english == null) {
            long t = System.nanoTime();
            english = ClientLanguage.loadFrom(Minecraft.getInstance().getResourceManager(), List.of("en_us"), false);
            KoineLens.LOG.info("Loaded English for the lens in {} ms", (System.nanoTime() - t) / 1_000_000);
        }
        return english;
    }

    public static void begin() {
        if (depth++ > 0) return;
        saved = Language.getInstance();
        Language en = english();
        Language.inject(en);
        I18nInvoker.koinelens$setLanguage(en);
        NumeralsCompat.suspend();
    }

    public static void end() {
        if (--depth > 0) return;
        NumeralsCompat.restore();
        if (saved != null) {
            Language.inject(saved);
            I18nInvoker.koinelens$setLanguage(saved);
            saved = null;
        }
    }

    /** English text of a whole on-screen Greek line, or null if it is not a plain lang entry. */
    public static String englishFor(String greekLine) {
        String key = keyFor(greekLine);
        if (key == null) return null;
        String en = english().getOrDefault(key);
        return en.equals(greekLine) ? null : en;
    }

    public static String keyFor(String greekLine) {
        if (greekToKey == null) {
            greekToKey = new HashMap<>();
            Language current = depth > 0 ? saved : Language.getInstance();
            if (current instanceof ClientLanguage cl) {
                ((ClientLanguageAccessor) cl).koinelens$storage().forEach((k, v) -> greekToKey.putIfAbsent(v, k));
            }
        }
        return greekToKey.get(greekLine.strip());
    }
}
