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
        if (!VoiceDetector.status().isEmpty()) return VoiceDetector.status();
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
            if (VoiceConfig.get().keepAudio) keepAudio(s);
            try {
                WhisperEngine.Heard h = ENGINE.listen(s.samples());
                engineError = "";
                Judge.Verdict v = Judge.judge(h, s.seconds(), VoiceConfig.get());
                Detected d = detect(s, v);
                Minecraft.getInstance().execute(() -> {
                    overlay(v.caught() ? "§c✗" : "§a✓", String.format(Locale.ROOT, "%.2f/%.2f %.1fs %s §7%s",
                        h.english(), v.threshold(), s.seconds(), shortLang(h.language()), h.text()));
                    if (!juryOn() && whole(v) && s.chargeable()) charge(v.english(), s.samples());
                });
                followUp(s, h, v, d);
            } catch (Exception e) {
                engineError = "Whisper: " + e.getMessage();
                KoineVoice.LOG.warn("Speech check failed", e);
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            } finally {
                checking = false;
            }
        }
    }

    /** Whisper heard an English sentence long enough to cost hearts (minEnglishWords). */
    private static boolean whole(Judge.Verdict v) {
        return v.caught() && v.english().size() >= Math.max(1, VoiceConfig.get().minEnglishWords);
    }

    /** Words a detector stretch stands for, guessed from its length (~0.4 s a word). */
    private static int wordsIn(VoiceDetector.Span x) {
        return Math.max(1, (int) Math.round((x.end() - x.start()) / 0.4));
    }

    /** What the detector said about one sentence (peak -1 = not run). */
    private record Detected(List<VoiceDetector.Span> spans, float peak, long millis) {
        static final Detected NONE = new Detected(List.of(), -1, 0);
    }

    /** Voice detector on a sentence Whisper let pass: English stretches, or none. */
    private static Detected detect(Sentence s, Judge.Verdict v) {
        if ((v.caught() && !juryOn()) || !VoiceDetector.ready()) return Detected.NONE;
        try {
            long t = System.nanoTime();
            float[] p = VoiceDetector.scores(s.samples());
            List<VoiceDetector.Span> spans = VoiceDetector.spans(p, VoiceConfig.get().detectorThreshold, VoiceConfig.get().detectorMinMs);
            long ms = (System.nanoTime() - t) / 1_000_000;
            float peak = 0;
            for (float x : p) peak = Math.max(peak, x);
            float top = peak;
            Minecraft.getInstance().execute(() -> overlay(spans.isEmpty() ? "§a✓" : "§c✗", String.format(Locale.ROOT,
                "detector: %s §7(peak %.2f, %d ms)", spans.isEmpty() ? "no English" : spans.size() + " English", top, ms)));
            return new Detected(spans, top, ms);
        } catch (Exception e) {
            KoineVoice.LOG.warn("Voice detector failed", e);
            return Detected.NONE;
        }
    }

    /**
     * Listening judges (if Whisper let the sentence pass) and AI transcript, then the log lines.
     * Several judges race: each one's new words are charged as soon as it answers, so a fast
     * model's catch lands in ~1.5 s and a slower model can still add what it missed.
     */
    /** Jury mode: all four checks vote (needs the judge and its key). */
    static boolean juryOn() {
        return VoiceConfig.get().jury && AudioJudge.available();
    }

    /**
     * The jury: Whisper, the detector, the first judge to answer and the audio transcript each
     * vote; hearts only when juryVotes agree. Lands ~1.5 s after the sentence (the judge call).
     */
    private static void jury(Sentence s, WhisperEngine.Heard h, Judge.Verdict v, Detected d) {
        VoiceConfig c = VoiceConfig.get();
        int need = Math.max(1, c.minEnglishWords);
        // Free votes first: if Whisper and the detector both hear Greek, the judge and transcript
        // can bring at most 2 votes, so asking the judge can't change the verdict. Skip it (saves
        // about half the judge calls; same verdicts).
        int local = (v.caught() ? 1 : 0) + (d.peak() >= c.juryDetector ? 1 : 0);
        boolean askJudge = local + 2 >= Math.max(1, c.juryVotes);
        List<String> models = askJudge ? AudioJudge.models() : List.of();
        CompletableFuture<List<String>> judged = new CompletableFuture<>();
        if (models.isEmpty()) judged.complete(null);
        java.util.concurrent.atomic.AtomicInteger failed = new java.util.concurrent.atomic.AtomicInteger();
        for (String model : models) {
            CompletableFuture.runAsync(() -> {
                try {
                    judged.complete(AudioJudge.englishWords(model, s.samples()));
                    judgeError = "";
                } catch (Exception e) {
                    judgeError = "Judge: " + e.getMessage();
                    KoineVoice.LOG.warn("Judge {} failed", model, e);
                    if (failed.incrementAndGet() == models.size()) judged.complete(null);
                }
            }, POOL);
        }
        judged.completeOnTimeout(null, 15, java.util.concurrent.TimeUnit.SECONDS);
        boolean needText = askJudge || (c.transcript && c.aiTranscript);
        CompletableFuture<String> written = !needText ? CompletableFuture.completedFuture("") : CompletableFuture.supplyAsync(() -> {
            try { return AudioJudge.transcript(s.samples()); }
            catch (Exception e) { KoineVoice.LOG.warn("Transcript failed", e); return ""; }
        }, POOL).completeOnTimeout("", 15, java.util.concurrent.TimeUnit.SECONDS);
        judged.thenCombine(written, (words, text) -> new Object[] {words, text}).thenAccept(o -> Minecraft.getInstance().execute(() -> {
            @SuppressWarnings("unchecked") List<String> words = (List<String>) o[0];
            String text = (String) o[1];
            List<String> inText = AudioJudge.englishInTranscript(text, c);
            boolean w = v.caught(), det = d.peak() >= c.juryDetector;
            boolean j = words != null && words.size() >= need, t = inText.size() >= need;
            int votes = (w ? 1 : 0) + (det ? 1 : 0) + (j ? 1 : 0) + (t ? 1 : 0);
            boolean guilty = votes >= Math.max(1, c.juryVotes);
            overlay(guilty ? "§c✗" : "§a✓", String.format(Locale.ROOT, "jury %d/4: whisper %s, detector %s, judge %s, transcript %s",
                votes, w ? "§cEN§r" : "gr", det ? "§cEN§r" : "gr", j ? "§cEN§r" : "gr", t ? "§cEN§r" : "gr"));
            List<String> english = j ? words : t ? inText : v.english().size() >= need ? v.english() : inText;
            double hearts = 0;
            if (guilty && s.chargeable() && listeningAllowed && !english.isEmpty()) hearts = charge(english, s.samples());
            String best = text.isBlank() ? h.text() : text;
            List<String> shown = guilty ? english : List.of();
            if (c.transcript) Transcript.write(s.at(), best, shown, hearts, s.chargeable());
            if (c.log) log(s, h, v, d, words == null ? List.of() : words, hearts, text, votes);
        }));
    }

    private static void followUp(Sentence s, WhisperEngine.Heard h, Judge.Verdict v, Detected d) {
        if (juryOn()) { jury(s, h, v, d); return; }
        List<VoiceDetector.Span> spans = d.spans();
        VoiceConfig c = VoiceConfig.get();
        // With the detector running, judges only hear sentences where it sensed some English.
        boolean gated = d.peak() >= 0 && d.peak() < c.judgeGate;
        boolean judge = !v.caught() && s.chargeable() && AudioJudge.available() && !gated;
        boolean ai = c.transcript && c.aiTranscript && !AudioJudge.key().isEmpty();
        // counted = English words heard in this sentence so far (detector stretches as "?" marks,
        // then judge words). Nothing is charged until there are minEnglishWords of them; from
        // then on every counted word is charged, including the first ones.
        java.util.Set<String> charged = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
        List<String> unpaid = new java.util.ArrayList<>();
        List<String> named = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        double[] hearts = {0};
        int need = Math.max(1, c.minEnglishWords);
        Runnable pay = () -> {
            if (charged.size() >= need && !unpaid.isEmpty() && listeningAllowed) {
                List<String> now = new java.util.ArrayList<>(unpaid);
                unpaid.clear();
                hearts[0] += charge(now, s.samples());
            }
        };
        if (!spans.isEmpty() && s.chargeable()) {
            List<String> marks = new java.util.ArrayList<>();
            for (VoiceDetector.Span x : spans) for (int i = 0; i < wordsIn(x); i++) marks.add(UNNAMED + (marks.size() + 1));
            charged.addAll(marks);
            Minecraft.getInstance().execute(() -> { unpaid.addAll(marks); pay.run(); });
        }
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
                    // judge only adds words beyond the count already heard in this sentence.
                    for (String w : words) if (!named.contains(w)) named.add(w);
                    int room = words.size() - charged.size();
                    List<String> fresh = new java.util.ArrayList<>();
                    for (String w : words) if (fresh.size() < room && !charged.contains(w)) fresh.add(w);
                    charged.addAll(fresh);
                    unpaid.addAll(fresh);
                    judgeError = "";
                    pay.run();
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
                // Transcript: charged words; a detector stretch takes the name a judge gave it, else "?".
                List<String> spare = new java.util.ArrayList<>(named);
                spare.removeAll(charged);
                List<String> slips = new java.util.ArrayList<>();
                for (String w : charged) slips.add(!w.startsWith(UNNAMED) ? w : spare.isEmpty() ? "?" : spare.remove(0));
                double total = hearts[0];
                if (whole(v) && s.chargeable()) total = heartsFor(v.english().size());
                List<String> english = v.caught() ? v.english() : slips;
                String best = text.isBlank() ? h.text() : text;
                if (c.transcript) Transcript.write(s.at(), best, english, total, s.chargeable());
                if (c.log) log(s, h, v, d, slips, total, text, -1);
            }));
    }

    static volatile String judgeError = "";
    /** Placeholder for a detector stretch nobody has named yet. */
    static final String UNNAMED = "\u0000?";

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
        List<String> shown = english.stream().map(w -> w.startsWith(UNNAMED) ? "?" : w).toList();
        Transcript.countSlips(english.stream().filter(w -> !w.startsWith(UNNAMED)).toList());
        VoiceHud.caught(shown, hearts, c.damage && !serverHasMod);
        if (c.buzzer && mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_DIDGERIDOO.value(), 0.6f, (float) Math.max(0, Math.min(1, c.buzzerVolume))));
        }
        if (charge) ClientPlayNetworking.send(new EnglishPayload(words.stream().map(w -> w.startsWith(UNNAMED) ? "?" : w).toList(), (float) c.heartsPerWord));
        if (c.saveClips) saveClip(samples);
        return hearts;
    }

    private static String shortLang(String l) {
        return l == null || l.isEmpty() ? "?" : l.length() > 3 ? l.substring(0, 3) : l;
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static void log(Sentence s, WhisperEngine.Heard h, Judge.Verdict v, Detected d, List<String> slips, double hearts, String aiText, int votes) {
        try {
            // log3.csv: 0.5.0 added jury_votes (older logs keep their own headers).
            Path f = VoiceConfig.dir().resolve("log3.csv");
            Files.createDirectories(f.getParent());
            boolean fresh = !Files.exists(f);
            try (Writer w = Files.newBufferedWriter(f, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                if (fresh) w.write("time,seconds,check_ms,language,english_score,whisper_english,detector_peak,detector_spans,judge_english,hearts,charged,whisper_text,ai_text,audio,jury_votes\n");
                w.write(String.join(",", s.at().format(STAMP),
                    String.format(Locale.ROOT, "%.2f", s.seconds()), Long.toString(h.millis()), csv(h.language()),
                    String.format(Locale.ROOT, "%.3f", h.english()), csv(String.join(" ", v.english())),
                    String.format(Locale.ROOT, "%.3f", d.peak()), csv(spanText(d.spans())),
                    csv(String.join(" ", slips)), String.format(Locale.ROOT, "%.1f", hearts),
                    Boolean.toString(s.chargeable()), csv(h.text()), csv(aiText),
                    csv(VoiceConfig.get().keepAudio ? audioName(s) : ""), Integer.toString(votes)) + "\n");
            }
        } catch (Exception e) {
            KoineVoice.LOG.warn("Could not write koinevoice/log.csv", e);
        }
    }

    private static String spanText(List<VoiceDetector.Span> spans) {
        StringBuilder b = new StringBuilder();
        for (VoiceDetector.Span x : spans) b.append(b.isEmpty() ? "" : " ").append(String.format(Locale.ROOT, "%.2f-%.2f", x.start(), x.end()));
        return b.toString();
    }

    private static String csv(String s) {
        return "\"" + (s == null ? "" : s.replace("\"", "\"\"").replace('\n', ' ')) + "\"";
    }

    private static final DateTimeFormatter AUDIO_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd/HHmmss-SSS");

    private static String audioName(Sentence s) { return s.at().format(AUDIO_NAME) + ".wav"; }

    private static void keepAudio(Sentence s) {
        POOL.execute(() -> {
            try {
                Path f = VoiceConfig.dir().resolve("audio").resolve(audioName(s));
                Files.createDirectories(f.getParent());
                Files.write(f, Wav.encode(s.samples()));
            } catch (Exception e) {
                KoineVoice.LOG.warn("Could not keep audio", e);
            }
        });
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
