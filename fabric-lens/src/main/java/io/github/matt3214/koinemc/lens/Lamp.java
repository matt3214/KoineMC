package io.github.matt3214.koinemc.lens;

import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The lamp (λύχνος): what peeking costs, by mode (see {@link LensSettings}).
 * <ul>
 * <li>level: the lamp holds lens time bought with levels. Pressing the lens on an empty lamp asks
 * the server to take a level for secondsPerLevel of lens; it burns down while held and then goes
 * out until the next press, which buys again. No levels left: refused (or hearts).</li>
 * <li>toll: the lamp refills slowly; empty, each use costs XP then hearts every tollEvery s.</li>
 * <li>lamp: the lamp refills slowly; empty, the lens refuses.</li>
 * <li>free: no cost.</li>
 * </ul>
 * Always free while the world isn't running (title screen, pause menu, options).
 */
public final class Lamp {
    /** Lamp oil 0..1 (lamp and toll modes). */
    private static float oil = 1f;
    /** Bought lens time left in seconds (level mode). */
    private static float paid = 0f;
    private static boolean running, peeking, out, dry, waiting;
    private static int tollTicks;
    private static long peekStart, lastPulse;
    private static int sinceSave;
    private static String saved = "";
    private static boolean loaded;

    private Lamp() {}

    /** May the lens / all-English work right now? */
    public static boolean lit() {
        // While the world runs, English only once the tick has accepted (and charged for) this
        // peek: a frame drawn between the key press and the next tick stays Greek.
        return !running || (peeking && !out && !waiting);
    }

    /** The lamp is empty and each moment costs XP / hearts (toll mode). */
    public static boolean paying() {
        return dry && running;
    }

    /** 1 just after a peek cost something, fading to 0 over 400 ms. */
    public static float pulse() {
        long age = System.currentTimeMillis() - lastPulse;
        return age >= 400 ? 0 : 1 - age / 400f;
    }

    /** How full the lamp looks, 0..1. */
    public static float oil() {
        LensSettings s = LensClient.settings();
        return switch (s.mode) {
            case LEVEL -> Math.min(1f, paid / s.secondsPerLevel);
            case FREE -> 1f;
            default -> oil;
        };
    }

    /** The server's answer to a level purchase. */
    static void granted(boolean ok) {
        if (!waiting) return;
        waiting = false;
        if (ok) {
            paid = LensClient.settings().secondsPerLevel;
            lastPulse = System.currentTimeMillis();
        } else {
            out = true;
        }
    }

    static void tick(Minecraft mc) {
        if (!loaded) load();
        LensSettings s = LensClient.settings();
        running = mc.level != null && mc.player != null && !mc.isPaused()
                && (mc.screen == null || !mc.screen.isPauseScreen());
        boolean lens = Lens.isHeld(), all = Lens.fullEnglishHeld();
        boolean peek = (lens || all) && LensLanguage.usable() && mc.level != null;
        if (peek && !peeking) {
            peekStart = System.currentTimeMillis();
            Lookups.begin(all ? "all" : "lens", mc);
            tollTicks = 0;
            if (running) start(s);
        } else if (!peek && peeking) {
            Lookups.end(mc, (System.currentTimeMillis() - peekStart) / 1000f);
            out = dry = waiting = false;
        }
        peeking = peek;
        if (running) {
            if (peek && !out && !waiting) burn(s);
            else if (!peek && (s.mode == LensSettings.Mode.LAMP || s.mode == LensSettings.Mode.TOLL)) {
                oil = Math.min(1f, oil + 1f / (s.refillMinutes * 60 * 20));
            }
        }
        if (++sinceSave >= 200) save();
    }

    private static void start(LensSettings s) {
        switch (s.mode) {
            case FREE -> { }
            case LEVEL -> {
                if (paid <= 0) {
                    waiting = true;
                    ClientPlayNetworking.send(new LensNet.Buy());
                }
            }
            default -> {
                lastPulse = System.currentTimeMillis();
                float cost = s.startSeconds / s.lampSeconds;
                if (oil >= cost && oil > 0) oil -= cost;
                else if (s.mode == LensSettings.Mode.TOLL) dry = true;
                else out = true;
            }
        }
    }

    private static void burn(LensSettings s) {
        switch (s.mode) {
            case FREE -> { }
            case LEVEL -> {
                paid -= 1f / 20;
                if (paid <= 0) {
                    paid = 0;
                    out = true;
                }
            }
            default -> {
                if (!dry) {
                    oil -= 1f / (s.lampSeconds * 20);
                    if (oil <= 0) {
                        oil = 0;
                        if (s.mode == LensSettings.Mode.TOLL) dry = true;
                        else out = true;
                    }
                }
                if (dry) {
                    if (tollTicks % Math.max(1, Math.round(s.tollEvery * 20)) == 0) {
                        ClientPlayNetworking.send(new LensNet.Charge());
                        lastPulse = System.currentTimeMillis();
                    }
                    tollTicks++;
                }
            }
        }
    }

    /** Small lamp meter, bottom right, when no lens border shows it. */
    public static void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        LensSettings s = LensClient.settings();
        if (mc.level == null || s.mode == LensSettings.Mode.FREE) return;
        float f = oil();
        boolean levelIdle = s.mode == LensSettings.Mode.LEVEL && f <= 0;
        if (!peeking && (f >= 1f || levelIdle)) return;
        if (mc.screen != null && Lens.active()) return; // the lens border shows the lamp
        Font font = mc.font;
        int w = 50, h = 4;
        int x = g.guiWidth() - w - 4, y = g.guiHeight() - h - 4;
        boolean flash = peeking && (out || dry) && running && (System.currentTimeMillis() / 250) % 2 == 0;
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xC0000000);
        g.fill(x, y, x + Math.round(w * f), y + h, flash ? 0xFFD03030 : 0xFFE8A93A);
        String label = "λύχνος";
        g.drawString(font, label, x + w - font.width(label), y - 11, flash ? 0xFFD03030 : 0xFFE8D8A8, true);
    }

    private static Path file() {
        return FabricLoader.getInstance().getGameDir().resolve("koinelens").resolve("lamp.txt");
    }

    private static void load() {
        loaded = true;
        try {
            String[] parts = Files.readString(file()).trim().split("\\s+");
            oil = Math.max(0, Math.min(1, Float.parseFloat(parts[0])));
            if (parts.length > 1) paid = Math.max(0, Float.parseFloat(parts[1]));
        } catch (Exception ignored) {
        }
        saved = state();
    }

    private static String state() {
        return String.format(java.util.Locale.ROOT, "%.4f %.2f", oil, paid);
    }

    private static void save() {
        sinceSave = 0;
        String st = state();
        if (st.equals(saved)) return;
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), st);
            saved = st;
        } catch (Exception e) {
            KoineLens.LOG.warn("Could not save lamp", e);
        }
    }
}
