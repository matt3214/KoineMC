package io.github.matt3214.koinemc.voice;

import com.mojang.blaze3d.platform.InputConstants;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingDeque;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

/**
 * Client side: microphone, Whisper, verdict, on-screen feedback, and the report to the server.
 *
 * <p>Sound flows mic thread -> sentence queue -> checker thread (Whisper) -> render thread
 * (HUD, buzzer, damage request). Sentences are dropped while no world is open, while the game
 * is paused (pauseInMenus), and while the mod is switched off.
 */
public final class KoineVoiceClient implements ClientModInitializer {
    private static final LinkedBlockingDeque<float[]> SENTENCES = new LinkedBlockingDeque<>();
    private static final WhisperEngine ENGINE = new WhisperEngine();
    private static final Microphone MIC = new Microphone(KoineVoiceClient::heard);
    private static volatile boolean listeningAllowed;   // updated every client tick
    private static volatile boolean checking;
    private static volatile String engineError = "";
    private static Thread checker;
    private static KeyMapping toggleKey;
    private static KeyMapping practiceKey;
    /** Recent sentences for the tuning overlay (render thread only). */
    static final ArrayDeque<String> TRANSCRIPT = new ArrayDeque<>();

    @Override
    public void onInitializeClient() {
        VoiceConfig.load();
        KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("koinevoice", "main"));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.koinevoice.toggle",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, cat));
        practiceKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.koinevoice.practice",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("koinevoice", "hud"), VoiceHud::render);
        VoiceCommands.register();

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (toggleKey.consumeClick()) setEnabled(!VoiceConfig.get().enabled);
            while (practiceKey.consumeClick()) setPractice(VoiceConfig.get().damage);
            VoiceConfig c = VoiceConfig.get();
            boolean menu = mc.screen != null && !(mc.screen instanceof ChatScreen);
            listeningAllowed = c.enabled && mc.player != null && !(c.pauseInMenus && (mc.isPaused() || menu));
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> {
            if (VoiceConfig.get().enabled) begin();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> MIC.stop());
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> { MIC.stop(); ENGINE.stop(); });
        Runtime.getRuntime().addShutdownHook(new Thread(ENGINE::stop, "KoineVoice-shutdown"));
    }

    // --- switching ------------------------------------------------------------------------

    static void setEnabled(boolean on) {
        VoiceConfig.get().enabled = on;
        VoiceConfig.save();
        if (on) begin(); else MIC.stop();
        say(Component.translatable(on ? "koinevoice.on" : "koinevoice.off"));
    }

    static void setPractice(boolean practice) {
        VoiceConfig.get().damage = !practice;
        VoiceConfig.save();
        say(Component.translatable(practice ? "koinevoice.practice.on" : "koinevoice.practice.off"));
    }

    /** Starts the microphone and (in the background) the speech engine. */
    static synchronized void begin() {
        MIC.start();
        if (checker == null || !checker.isAlive()) {
            checker = new Thread(KoineVoiceClient::checkLoop, "KoineVoice-checker");
            checker.setDaemon(true);
            checker.start();
        }
    }

    /** Microphone changed or model changed: reopen. */
    static void reopen(boolean engineToo) {
        MIC.stop();
        if (engineToo) ENGINE.restart();
        if (VoiceConfig.get().enabled && Minecraft.getInstance().player != null) begin();
    }

    static void say(Component c) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(c, true);
    }

    // --- status for the HUD -----------------------------------------------------------------

    static Microphone mic() { return MIC; }
    static boolean checking() { return checking; }

    /** One line about what's going on, or "" when all is well. */
    static String status() {
        if (!ENGINE.status().isEmpty()) return ENGINE.status();
        if (!engineError.isEmpty()) return engineError;
        return MIC.status();
    }

    // --- the pipeline -----------------------------------------------------------------------

    private static void heard(float[] samples) {
        if (!listeningAllowed) return;
        SENTENCES.addLast(samples);
        // Never fall far behind: old sentences are dropped rather than charged late.
        while (SENTENCES.size() > 3) SENTENCES.pollFirst();
    }

    private static void checkLoop() {
        try {
            ENGINE.start();
            engineError = "";
        } catch (Exception e) {
            engineError = "Whisper: " + e.getMessage();
            KoineVoice.LOG.error("Could not start whisper-server", e);
        }
        while (true) {
            float[] s;
            try {
                s = SENTENCES.takeFirst();
            } catch (InterruptedException e) {
                return;
            }
            checking = true;
            try {
                WhisperEngine.Heard h = ENGINE.listen(s);
                engineError = "";
                double seconds = s.length / (double) Microphone.RATE;
                Judge.Verdict v = Judge.judge(h, seconds, VoiceConfig.get());
                Minecraft.getInstance().execute(() -> result(h, v, s, seconds));
            } catch (Exception e) {
                engineError = "Whisper: " + e.getMessage();
                KoineVoice.LOG.warn("Speech check failed", e);
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            } finally {
                checking = false;
            }
        }
    }

    /** Render thread: show, buzz, charge, log. */
    private static void result(WhisperEngine.Heard h, Judge.Verdict v, float[] samples, double seconds) {
        VoiceConfig c = VoiceConfig.get();
        Minecraft mc = Minecraft.getInstance();
        TRANSCRIPT.addLast(String.format(Locale.ROOT, "%s %.2f/%.2f %.1fs %s%s", v.caught() ? "§c✗" : "§a✓",
            h.english(), v.threshold(), seconds, shortLang(h.language()), " §7" + h.text()));
        while (TRANSCRIPT.size() > 6) TRANSCRIPT.pollFirst();

        double hearts = 0;
        boolean serverHasMod = ClientPlayNetworking.canSend(EnglishPayload.TYPE);
        if (v.caught() && listeningAllowed) {
            List<String> words = v.english();
            if (c.maxHeartsPerSentence > 0 && c.heartsPerWord > 0) {
                int maxWords = (int) Math.max(1, Math.floor(c.maxHeartsPerSentence / c.heartsPerWord));
                if (words.size() > maxWords) words = words.subList(0, maxWords);
            }
            if (words.size() > 32) words = words.subList(0, 32); // one packet holds at most 32
            boolean charge = c.damage && serverHasMod && c.heartsPerWord > 0;
            hearts = charge ? words.size() * c.heartsPerWord : 0;
            VoiceHud.caught(v.english(), charge ? words.size() * c.heartsPerWord : 0,
                c.damage && !serverHasMod);
            if (c.buzzer && mc.getSoundManager() != null) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_DIDGERIDOO.value(), 0.6f, 1.0f));
            }
            if (charge) ClientPlayNetworking.send(new EnglishPayload(List.copyOf(words), (float) c.heartsPerWord));
            if (c.saveClips) saveClip(samples);
        }
        if (c.log) log(h, v, seconds, hearts);
    }

    private static String shortLang(String l) {
        return l == null || l.isEmpty() ? "?" : l.length() > 3 ? l.substring(0, 3) : l;
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static void log(WhisperEngine.Heard h, Judge.Verdict v, double seconds, double hearts) {
        try {
            Path f = VoiceConfig.dir().resolve("log.csv");
            Files.createDirectories(f.getParent());
            boolean fresh = !Files.exists(f);
            try (Writer w = Files.newBufferedWriter(f, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                if (fresh) w.write("time,seconds,check_ms,language,english_score,english_words,hearts,text\n");
                w.write(String.join(",", LocalDateTime.now().format(STAMP),
                    String.format(Locale.ROOT, "%.2f", seconds), Long.toString(h.millis()), csv(h.language()),
                    String.format(Locale.ROOT, "%.3f", h.english()), csv(String.join(" ", v.english())),
                    String.format(Locale.ROOT, "%.1f", hearts), csv(h.text())) + "\n");
            }
        } catch (Exception e) {
            KoineVoice.LOG.warn("Could not write koinevoice/log.csv", e);
        }
    }

    private static String csv(String s) {
        return "\"" + (s == null ? "" : s.replace("\"", "\"\"").replace('\n', ' ')) + "\"";
    }

    private static void saveClip(float[] samples) {
        try {
            Path d = VoiceConfig.dir().resolve("clips");
            Files.createDirectories(d);
            Files.write(d.resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")) + ".wav"),
                Wav.encode(samples));
        } catch (Exception e) {
            KoineVoice.LOG.warn("Could not save clip", e);
        }
    }
}
