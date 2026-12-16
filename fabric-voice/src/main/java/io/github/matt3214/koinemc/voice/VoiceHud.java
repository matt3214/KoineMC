package io.github.matt3214.koinemc.voice;

import java.util.List;
import java.util.Locale;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

/**
 * On-screen feedback, made to read well on a recording:
 * a big red word in the middle when you're caught ("Ἀγγλιστί!" above, "−1 ❤" below),
 * a small microphone light in the top-left corner, and (showTranscript) what Whisper heard.
 */
public final class VoiceHud {
    private static String word = "";
    private static float hearts;
    private static boolean noServer;
    private static long shownAt;

    private VoiceHud() {}

    static void caught(List<String> words, double heartsLost, boolean serverMissing) {
        word = String.join(" ", words);
        hearts = (float) heartsLost;
        noServer = serverMissing;
        shownAt = Util.getMillis();
    }

    static void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui) return;
        VoiceConfig c = VoiceConfig.get();
        Font font = mc.font;
        int w = g.guiWidth();
        int h = g.guiHeight();

        int ty = 16;
        // Microphone light + status.
        if (c.meter || !KoineVoiceClient.status().isEmpty()) {
            Microphone mic = KoineVoiceClient.mic();
            int x = 6, y = 6;
            int color;
            if (!c.enabled || !mic.running()) color = 0xFF777777;
            else if (!KoineVoiceClient.status().isEmpty()) color = 0xFFE04040;
            else if (KoineVoiceClient.checking()) color = 0xFFE0C040;
            else if (mic.speaking()) color = 0xFF60FF60;
            else color = 0xFF2E8B2E;
            g.fill(x, y, x + 6, y + 6, color);
            if (c.enabled && mic.running()) {
                int bar = Math.round(mic.level() * 40);
                g.fill(x + 9, y + 2, x + 49, y + 4, 0x60000000);
                g.fill(x + 9, y + 2, x + 9 + bar, y + 4, mic.speaking() ? 0xFF60FF60 : 0xFF9ACD9A);
            }
            String st = KoineVoiceClient.status();
            ty = y + 10;
            if (!st.isEmpty()) { g.drawString(font, st, x, ty, 0xFFFF8080, true); ty += 10; }
            if (Transcript.sessionTotal() > 0) {
                g.drawString(font, Component.translatable("koinevoice.hud.slips", Transcript.sessionDistinct(), Transcript.sessionTotal()), x, ty, 0xFFFFB0B0, true);
                ty += 10;
            }
            if (c.enabled && !c.damage) { g.drawString(font, Component.translatable("koinevoice.hud.practice"), x, ty, 0xFFAAAAAA, true); ty += 10; }
            if (c.showTranscript) {
                for (String line : KoineVoiceClient.TRANSCRIPT) {
                    String l = line.length() > 90 ? line.substring(0, 90) + "…" : line;
                    g.drawString(font, l, x, ty, 0xFFFFFFFF, true);
                    ty += 10;
                }
            }
        }

        // The caught word.
        if (word.isEmpty()) return;
        float age = (Util.getMillis() - shownAt) / 1000f;
        float life = (float) Math.max(0.5, c.wordSeconds);
        if (age > life) { word = ""; return; }
        float alpha = age > life - 0.5f ? (life - age) / 0.5f : 1f;
        int a = Math.max(8, Math.round(alpha * 255)) << 24;
        if (!"big".equalsIgnoreCase(c.caughtStyle)) {
            // Subtle: one small fading line under the microphone light.
            String words = word.length() > 40 ? word.substring(0, 40) + "…" : word;
            String cost = noServer ? "" : hearts > 0 ? "  −" + fmt(hearts) + " ❤" : "";
            g.drawString(font, Component.translatable("koinevoice.hud.caught").getString() + " " + words + cost, 6, ty, a | 0xFF8080, true);
            return;
        }
        // A quick pop: start 30% larger, settle in 0.15 s.
        float pop = age < 0.15f ? 1.3f - 2f * age : 1f;

        String shown = "“" + word + "”";
        float scale = (float) c.wordScale * pop;
        int tw = font.width(shown);
        if (tw * scale > w - 20) scale = (w - 20) / (float) tw;
        int cy = h / 3;

        g.pose().pushMatrix();
        g.pose().translate(w / 2f, cy - 18);
        g.pose().scale(1.5f, 1.5f);
        g.drawCenteredString(font, Component.translatable("koinevoice.hud.caught"), 0, -font.lineHeight, a | 0xFFAA00);
        g.pose().popMatrix();

        g.pose().pushMatrix();
        g.pose().translate(w / 2f, cy);
        g.pose().scale(scale, scale);
        g.drawCenteredString(font, shown, 0, 0, a | 0xFF4040);
        g.pose().popMatrix();

        Component sub;
        if (noServer) sub = Component.translatable("koinevoice.hud.noserver");
        else if (hearts > 0) sub = Component.literal(String.format(Locale.ROOT, "−%s ❤", fmt(hearts)));
        else sub = Component.translatable("koinevoice.hud.free");
        g.pose().pushMatrix();
        g.pose().translate(w / 2f, cy + font.lineHeight * scale + 4);
        g.pose().scale(1.5f, 1.5f);
        g.drawCenteredString(font, sub, 0, 0, a | 0xFF5555);
        g.pose().popMatrix();
    }

    private static String fmt(float v) {
        return v == Math.floor(v) ? Integer.toString((int) v) : String.format(Locale.ROOT, "%.1f", v);
    }
}
