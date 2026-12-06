package io.github.matt3214.koinemc.lens;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.fabricmc.loader.api.FabricLoader;

/** Turns Koine Numerals off while the lens shows English, so numbers read as 1, 2, 3. */
final class NumeralsCompat {
    private static boolean looked;
    private static Method get;
    private static Field enabled;
    private static Object config;
    private static boolean saved;

    private NumeralsCompat() {}

    private static boolean find() {
        if (!looked) {
            looked = true;
            if (FabricLoader.getInstance().isModLoaded("koinenumerals")) {
                try {
                    Class<?> c = Class.forName("io.github.matt3214.koinemc.numerals.NumeralsConfig");
                    get = c.getMethod("get");
                    enabled = c.getField("enabled");
                } catch (ReflectiveOperationException | LinkageError e) {
                    KoineLens.LOG.warn("Koine Numerals is installed but its settings could not be found", e);
                }
            }
        }
        return enabled != null;
    }

    static void suspend() {
        if (!find()) return;
        try {
            config = get.invoke(null);
            saved = enabled.getBoolean(config);
            enabled.setBoolean(config, false);
        } catch (ReflectiveOperationException e) {
            config = null;
        }
    }

    static void restore() {
        if (config == null) return;
        try {
            enabled.setBoolean(config, saved);
        } catch (ReflectiveOperationException ignored) {
        }
        config = null;
    }
}
