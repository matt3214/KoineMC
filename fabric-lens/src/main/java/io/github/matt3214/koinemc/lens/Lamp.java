package io.github.matt3214.koinemc.lens;

import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The lamp (λύχνος): peeking burns oil. A full lamp gives about 30 seconds of lens or
 * all-English; starting a peek costs a second's worth. When it runs dry the lens goes out
 * until released (see below), and the lamp refills slowly (empty to full in 10 minutes) while you play
 * in Greek. Where the server runs this mod (singleplayer included), an empty lamp keeps
 * working but costs XP, then hearts (see LensToll); elsewhere it refuses. Free whenever the world isn't running: title screen, pause menu, options.
 */
public final class Lamp {
    static final float DRAIN = 1f / (30 * 20);
    static final float START = 20 * DRAIN;
    static final float REFILL = 1f / (10 * 60 * 20);

    private static float oil = 1f;
    private static boolean running, peeking, out, dry;
    private static int tollTicks;
    private static long peekStart;
    private static int sinceSave;
    private static float saved = -1;
    private static boolean loaded;

    private Lamp() {}

    /** May the lens / all-English work right now? */
    public static boolean lit() {
        return !running || !out;
    }

    /** The server runs this mod, so an empty lamp can be paid for in XP and hearts. */
    static boolean tollAvailable() {
        return ClientPlayNetworking.canSend(LensToll.Charge.TYPE);
    }

    private static long lastPulse;

    /** The empty lamp is being paid for in XP / hearts. */
    public static boolean paying() {
        return dry && running;
    }

    /** 1 just after a peek cost something, fading to 0 over 400 ms. */
    public static float pulse() {
        long age = System.currentTimeMillis() - lastPulse;
        return age >= 400 ? 0 : 1 - age / 400f;
    }

    public static float oil() {
        return oil;
    }

    static void tick(Minecraft mc) {
        if (!loaded) load();
        running = mc.level != null && mc.player != null && !mc.isPaused()
                && (mc.screen == null || !mc.screen.isPauseScreen());
        boolean lens = Lens.isHeld(), all = Lens.fullEnglishHeld();
        boolean peek = (lens || all) && LensLanguage.usable() && mc.level != null;
        if (peek && !peeking) {
            peekStart = System.currentTimeMillis();
            Lookups.begin(all ? "all" : "lens", mc);
            tollTicks = 0;
            if (running) {
                lastPulse = System.currentTimeMillis();
                if (oil >= START) oil -= START;
                else if (!tollAvailable()) out = true;
                else dry = true;
            }
        } else if (!peek && peeking) {
            Lookups.end(mc, (System.currentTimeMillis() - peekStart) / 1000f);
            out = false;
            dry = false;
        }
        peeking = peek;
        if (running) {
            if (peek && !out) {
                if (!dry) {
                    oil -= DRAIN;
                    if (oil <= 0) {
                        oil = 0;
                        if (tollAvailable()) dry = true;
                        else out = true;
                    }
                }
                // Empty lamp on a server with the mod: pay XP, then hearts, now and every 5 s.
                if (dry) {
                    if (tollTicks % 100 == 0) {
                        ClientPlayNetworking.send(new LensToll.Charge());
                        lastPulse = System.currentTimeMillis();
                    }
                    tollTicks++;
                }
            } else if (!peek) {
                oil = Math.min(1f, oil + REFILL);
            }
        }
        if (++sinceSave >= 200) save();
    }

    /** Small lamp meter, bottom right; shown while not full or while peeking. */
    public static void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || (oil >= 1f && !peeking)) return;
        if (mc.screen != null && Lens.active()) return; // the lens border shows the lamp
        Font font = mc.font;
        int w = 50, h = 4;
        int x = g.guiWidth() - w - 4, y = g.guiHeight() - h - 4;
        boolean flash = peeking && (out || dry) && running && (System.currentTimeMillis() / 250) % 2 == 0;
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xC0000000);
        g.fill(x, y, x + Math.round(w * oil), y + h, flash ? 0xFFD03030 : 0xFFE8A93A);
        String label = "λύχνος";
        g.drawString(font, label, x + w - font.width(label), y - 11, flash ? 0xFFD03030 : 0xFFE8D8A8, true);
    }

    private static Path file() {
        return FabricLoader.getInstance().getGameDir().resolve("koinelens").resolve("lamp.txt");
    }

    private static void load() {
        loaded = true;
        try {
            oil = Math.max(0, Math.min(1, Float.parseFloat(Files.readString(file()).trim())));
        } catch (Exception ignored) {
        }
        saved = oil;
    }

    private static void save() {
        sinceSave = 0;
        if (Math.abs(saved - oil) < 1e-4) return;
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), Float.toString(oil));
            saved = oil;
        } catch (Exception e) {
            KoineLens.LOG.warn("Could not save lamp", e);
        }
    }
}
