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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
 * <p>Sound flows mic thread -> sentence queue -> checker thread (Whisper language ID, instant)
 * -> render thread (HUD, buzzer, damage request). Sentences Whisper lets pass also go to the
 * listening judge (AudioJudge), which catches single English words inside Greek sentences, and
 * every sentence is written to the transcript. Paused or in a menu: transcribed, not charged.
 */
public final class KoineVoiceClient implements ClientModInitializer {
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
            inWorld = mc.player != null;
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
        if (!judgeError.isEmpty()) return judgeError;
        return MIC.status();
    }

    // --- the pipeline -----------------------------------------------------------------------

    /** One sentence from the microphone. chargeable = said while playing (not paused). */
    private record Sentence(float[] samples, boolean chargeable, LocalDateTime at) {
        double seconds() { return samples.length / (double) Microphone.RATE; }
    }

    /** Judge and transcript calls run here so a slow model never holds up Whisper. */
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "KoineVoice-judge");
        t.setDaemon(true);
        return t;
    });
    private static final LinkedBlockingDeque<Sentence> QUEUE = new LinkedBlockingDeque<>();
    private static volatile boolean inWorld;

    private static void heard(float[] samples) {
        // Paused or in a menu: still transcribed, never charged.
        if (!inWorld || !VoiceConfig.get().enabled) return;
        QUEUE.addLast(new Sentence(samples, listeningAllowed, LocalDateTime.now()));
        // Never fall far behind: old sentences are dropped rather than charged late.
        while (QUEUE.size() > 4) QUEUE.pollFirst();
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
            Sentence s;
            try {
                s = QUEUE.takeFirst();
            } catch (InterruptedException e) {
                return;
            }
            checking = true;
            try {
                WhisperEngine.Heard h = ENGINE.listen(s.samples());
                engineError = "";
                Judge.Verdict v = Judge.judge(h, s.seconds(), VoiceConfig.get());
                Minecraft.getInstance().execute(() -> {
                    overlay(v.caught() ? "§c✗" : "§a✓", String.format(Locale.ROOT, "%.2f/%.2f %.1fs %s §7%s",
                        h.english(), v.threshold(), s.seconds(), shortLang(h.language()), h.text()));
                    if (v.caught() && s.chargeable()) charge(v.english(), s.samples());
                });
                followUp(s, h, v);
            } catch (Exception e) {
                engineError = "Whisper: " + e.getMessage();
                KoineVoice.LOG.warn("Speech check failed", e);
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            } finally {
                checking = false;
            }
        }
    }

    /**
     * Listening judges (if Whisper let the sentence pass) and AI transcript, then the log lines.
     * Several judges race: each one's new words are charged as soon as it answers, so a fast
     * model's catch lands in ~1.5 s and a slower model can still add what it missed.
     */
    private static void followUp(Sentence s, WhisperEngine.Heard h, Judge.Verdict v) {
        VoiceConfig c = VoiceConfig.get();
        boolean judge = !v.caught() && s.chargeable() && AudioJudge.available();
        boolean ai = c.transcript && c.aiTranscript && !AudioJudge.key().isEmpty();
        java.util.Set<String> charged = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
        double[] hearts = {0};
        List<CompletableFuture<Void>> judges = new java.util.ArrayList<>();
        if (judge) {
            for (String model : AudioJudge.models()) {
                judges.add(CompletableFuture.supplyAsync(() -> {
                    try { return AudioJudge.englishWords(model, s.samples()); }
                    catch (Exception e) { judgeError = "Judge: " + e.getMessage(); KoineVoice.LOG.warn("Judge {} failed", model, e); return List.<String>of(); }
                }, POOL).thenAccept(words -> Minecraft.getInstance().execute(() -> {
                    String name = model.contains("/") ? model.substring(model.indexOf('/') + 1) : model;
                    overlay(words.isEmpty() ? "§a✓" : "§c✗", name + ": " + (words.isEmpty() ? "no English" : String.join(", ", words)));
                    // Judges spell the same slip differently ("better" / "verb, bear"): a later
                    // judge only adds words beyond the count already charged for this sentence.
                    int room = words.size() - charged.size();
                    List<String> fresh = new java.util.ArrayList<>();
                    for (String w : words) if (fresh.size() < room && !charged.contains(w)) fresh.add(w);
                    charged.addAll(fresh);
                    if (!fresh.isEmpty() && listeningAllowed) { judgeError = ""; hearts[0] += charge(fresh, s.samples()); }
                })));
            }
        }
        CompletableFuture<String> written = ai
            ? CompletableFuture.supplyAsync(() -> {
                try { return AudioJudge.transcript(s.samples()); }
                catch (Exception e) { KoineVoice.LOG.warn("Transcript failed", e); return ""; }
            }, POOL)
            : CompletableFuture.completedFuture("");
        CompletableFuture.allOf(judges.toArray(new CompletableFuture[0])).thenCombine(written, (x, text) -> text)
            .thenAccept(text -> Minecraft.getInstance().execute(() -> {
                List<String> slips = new java.util.ArrayList<>(charged);
                double total = hearts[0];
                if (v.caught() && s.chargeable()) total = heartsFor(v.english().size());
                List<String> english = v.caught() ? v.english() : slips;
                String best = text.isBlank() ? h.text() : text;
                if (c.transcript) Transcript.write(s.at(), best, english, total, s.chargeable());
                if (c.log) log(s, h, v, slips, total, text);
            }));
    }

    static volatile String judgeError = "";

    private static void overlay(String mark, String line) {
        TRANSCRIPT.addLast(mark + " " + line);
        while (TRANSCRIPT.size() > 6) TRANSCRIPT.pollFirst();
    }

    private static double heartsFor(int words) {
        VoiceConfig c = VoiceConfig.get();
        if (!c.damage || !ClientPlayNetworking.canSend(EnglishPayload.TYPE)) return 0;
        int n = Math.min(words, 32);
        if (c.maxHeartsPerSentence > 0 && c.heartsPerWord > 0) {
            n = Math.min(n, (int) Math.max(1, Math.floor(c.maxHeartsPerSentence / c.heartsPerWord)));
        }
        return n * Math.max(0, c.heartsPerWord);
    }

    /** Render thread: show, buzz, charge. Returns the hearts charged. */
    private static double charge(List<String> english, float[] samples) {
        VoiceConfig c = VoiceConfig.get();
        Minecraft mc = Minecraft.getInstance();
        boolean serverHasMod = ClientPlayNetworking.canSend(EnglishPayload.TYPE);
        List<String> words = english;
        if (c.maxHeartsPerSentence > 0 && c.heartsPerWord > 0) {
            int maxWords = (int) Math.max(1, Math.floor(c.maxHeartsPerSentence / c.heartsPerWord));
            if (words.size() > maxWords) words = words.subList(0, maxWords);
        }
        if (words.size() > 32) words = words.subList(0, 32); // one packet holds at most 32
        boolean charge = c.damage && serverHasMod && c.heartsPerWord > 0;
        double hearts = charge ? words.size() * c.heartsPerWord : 0;
        Transcript.countSlips(english);
        VoiceHud.caught(english, hearts, c.damage && !serverHasMod);
        if (c.buzzer && mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_DIDGERIDOO.value(), 0.6f, 1.0f));
        }
        if (charge) ClientPlayNetworking.send(new EnglishPayload(List.copyOf(words), (float) c.heartsPerWord));
        if (c.saveClips) saveClip(samples);
        return hearts;
    }

    private static String shortLang(String l) {
        return l == null || l.isEmpty() ? "?" : l.length() > 3 ? l.substring(0, 3) : l;
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static void log(Sentence s, WhisperEngine.Heard h, Judge.Verdict v, List<String> slips, double hearts, String aiText) {
        try {
            Path f = VoiceConfig.dir().resolve("log.csv");
            Files.createDirectories(f.getParent());
            boolean fresh = !Files.exists(f);
            try (Writer w = Files.newBufferedWriter(f, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                if (fresh) w.write("time,seconds,check_ms,language,english_score,whisper_english,judge_english,hearts,charged,whisper_text,ai_text\n");
                w.write(String.join(",", s.at().format(STAMP),
                    String.format(Locale.ROOT, "%.2f", s.seconds()), Long.toString(h.millis()), csv(h.language()),
                    String.format(Locale.ROOT, "%.3f", h.english()), csv(String.join(" ", v.english())),
                    csv(String.join(" ", slips)), String.format(Locale.ROOT, "%.1f", hearts),
                    Boolean.toString(s.chargeable()), csv(h.text()), csv(aiText)) + "\n");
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
