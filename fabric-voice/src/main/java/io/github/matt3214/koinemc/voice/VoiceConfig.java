package io.github.matt3214.koinemc.voice;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Client settings, saved to config/koinevoice.json. Every value can also be changed in game
 * with {@code /voice set <name> <value>}.
 */
public final class VoiceConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static VoiceConfig instance = new VoiceConfig();

    // --- the rule ---------------------------------------------------------------------------
    /** Listen at all. Toggled with the V key or /voice on|off. */
    public boolean enabled = true;
    /** Take hearts. Off = practice: words are still shown, nothing is charged. */
    public boolean damage = true;
    /** Hearts lost per English word (1 heart = 2 health points). */
    public double heartsPerWord = 1.0;
    /**
     * Forgiveness: a sentence costs hearts only once this many English words are heard in it
     * (a whole English sentence or phrase). One or two English words in a Greek sentence are
     * free, and so is a single word Whisper or the detector gets wrong. 1 = every word counts.
     */
    public int minEnglishWords = 3;
    /**
     * The jury (0.5.0): four checks vote on every sentence: Whisper says the sentence is English;
     * the voice detector's top score reaches juryDetector; the judge names minEnglishWords+
     * English words; the audio transcript has minEnglishWords+ English (Latin-letter) words.
     * Hearts are taken only when juryVotes of them agree. On 372 clips of Matthew's real play:
     * 3 of 4 caught 89 of 112 English sentences and flagged 0 of 237 Greek ones (each check
     * alone flagged 10-31). Needs the OpenRouter key; without it the old rule applies.
     */
    public boolean jury = true;
    /** Votes needed out of 4. */
    public int juryVotes = 3;
    /** Detector score that counts as its vote. */
    public double juryDetector = 0.5;
    /** Most hearts one sentence can cost (0 = no limit). */
    public double maxHeartsPerSentence = 0;

    // --- English detection ------------------------------------------------------------------
    /**
     * A sentence (2 seconds or longer) counts as English when Whisper's language detector gives
     * English at least this probability. In tests, real Ancient Greek read by LibriVox volunteers
     * stayed below 0.32 and native English was above 0.5 in 98% of sentences. Raise it if Greek
     * gets flagged, lower it if English slips by.
     */
    public double englishThreshold = 0.5;
    /**
     * Stricter bar for sentences under 1 second. Whisper's language guess is shaky on very short
     * sounds: on half-second clips of real Greek it said "English" with 0.8+ for about 1 in 6.
     */
    public double shortThreshold = 0.9;
    /** Bar for sentences of 1 to 2 seconds (Greek never reached 0.7 in the tests). */
    public double mediumThreshold = 0.7;
    /**
     * Listening judge: when Whisper doesn't call a sentence English, an audio model hears it and
     * names any English words in it, so a single English word inside a Greek sentence is caught
     * too. Needs an OpenRouter key (openrouterKey, OPENROUTER_API_KEY, or Koine Games' key).
     */
    public boolean judge = true;
    /**
     * OpenRouter audio model(s) for the judge, comma-separated; several race and each word is
     * charged by whichever names it first. Tested (50 slips / 50 Greek sentences):
     * flash-lite + jev-router racing 35 caught, 1 flagged, most within ~1.5 s;
     * typesafe/jev-router alone 34 caught, 0 flagged, ~7 s, ~$0.013 a sentence;
     * google/gemini-3.5-flash-lite alone 27 caught, 1 flagged, ~1.5 s, ~$0.0002 a sentence.
     */
    public String judgeModel = "google/gemini-3.5-flash-lite";
    /**
     * Voice detector: a small model trained on your own voice (your Greek with your English words
     * spliced in) that marks English moment by moment, on this computer, in about 0.1 s.
     * It needs koinevoice/detector.onnx; without that file it stays off.
     */
    public boolean detector = true;
    /**
     * The detector calls a stretch English when its score stays above this. Held-out tests on your
     * voice at 0.8: 47 of 60 single English words inside Greek caught, 1 of 60 Greek sentences flagged.
     */
    public double detectorThreshold = 0.8;
    /**
     * The judges are only asked about a sentence when the detector's top score reached this (0 =
     * always ask). On your voice the fast judge alone flagged 15 of 60 Greek sentences; gated at
     * 0.1 the detector + judge caught 53 of 60 slips and flagged 2 of 60 Greek sentences.
     */
    public double judgeGate = 0.1;
    /** Shortest English stretch the detector charges (ms). */
    public int detectorMinMs = 160;
    /** Path of the detector model; empty = koinevoice/detector.onnx. */
    public String detectorModel = "";
    /** OpenRouter API key; empty = use OPENROUTER_API_KEY or config/koinegames.json. */
    public String openrouterKey = "";
    /** Words in an English sentence below this confidence are not charged (Whisper guesses). */
    public double wordConfidence = 0.2;
    /** Never charged: fillers and noises. */
    public List<String> ignoreWords = new ArrayList<>(List.of(
        "um", "uh", "uhh", "umm", "hmm", "hm", "mm", "mhm", "mmm", "ah", "ahh", "oh", "ooh", "huh",
        "er", "erm", "eh", "ha", "haha", "hahaha", "whoa", "wow", "aw", "ow", "ouch", "shh", "psst"));
    /** Never charged: names you allow (lowercase), e.g. your own name or "koine". */
    public List<String> allowWords = new ArrayList<>();

    // --- microphone -------------------------------------------------------------------------
    /** Microphone name (part of it is enough); empty = system default. See /voice mics. */
    public String microphone = "";
    /** Speech must be this many times louder than the room's background noise. */
    public double loudness = 3.0;
    /** A pause this long (ms) ends a sentence and sends it to be checked. */
    public int pauseMs = 600;
    /** Longest piece of speech checked at once (ms); long speeches are cut into pieces. */
    public int maxSentenceMs = 8000;
    /** Ignore sounds shorter than this (ms): clicks, coughs, keyboard. */
    public int minSpeechMs = 300;

    // --- speech engine ----------------------------------------------------------------------
    /**
     * Whisper model: tiny, base, small, medium, large-v3-turbo (plus ".en"-less names only:
     * language detection needs a multilingual model). Bigger = more accurate, slower, larger
     * download (base 148 MB, small 488 MB).
     */
    public String model = "base";
    /** Use your own whisper-server executable instead of downloading one (e.g. a CUDA build). */
    public String serverPath = "";
    /** Download whisper.cpp and the model automatically when missing. */
    public boolean autoDownload = true;
    /**
     * Where the Windows whisper.cpp build is downloaded from. Empty = the built-in list
     * (WhisperEngine.SERVER_URLS). whisper.cpp's "latest" v1.x releases carry no binaries; the
     * Windows builds are on the bNNNN releases.
     */
    public String serverUrl = "";
    /** Where models are downloaded from; {model} is replaced by the model name. */
    public String modelUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-{model}.bin";
    /** CPU threads for Whisper. */
    public int threads = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
    /** Let whisper.cpp use the graphics card when its build supports it. */
    public boolean gpu = true;
    /** Shorter Whisper context for short sentences: about 4x faster, very slightly less accurate. */
    public boolean fast = true;
    /** Local port for whisper-server (0 = pick a free one). */
    public int port = 0;

    // --- show -------------------------------------------------------------------------------
    /** Show every sentence heard, with its English score, in the corner (for tuning). */
    public boolean showTranscript = false;
    /** Size of the big word shown when you speak English. */
    public double wordScale = 3.0;
    /** Seconds the big word stays on screen. */
    public double wordSeconds = 2.5;
    /**
     * How a catch shows on screen: "subtle" = one small line under the microphone light that
     * fades out; "big" = the big red word in the middle of the screen (for recordings).
     */
    public String caughtStyle = "subtle";
    /** Buzzer volume, 0-1. */
    public double buzzerVolume = 0.25;
    /** Play a buzzer when caught. */
    public boolean buzzer = true;
    /** Small microphone meter in the corner. */
    public boolean meter = true;
    /**
     * Keep a transcript of everything you say: .minecraft/koinevoice/transcripts/YYYY-MM-DD.txt,
     * one line per sentence with the time, the words, and any English caught.
     */
    public boolean transcript = true;
    /**
     * Have an audio model write the transcript in proper Greek letters (Whisper can't transcribe
     * Ancient Greek). Costs about $0.0001 a sentence; off = Whisper's attempt is kept instead.
     */
    public boolean aiTranscript = true;
    /** OpenRouter model for the transcript. */
    public String transcriptModel = "google/gemini-3.5-flash-lite";
    /** Write every checked sentence to .minecraft/koinevoice/log.csv (handy for editing videos). */
    public boolean log = true;
    /**
     * Keep a .wav of every sentence in .minecraft/koinevoice/audio/ (named like its log2.csv row),
     * so the voice detector can be retrained on real play. About 115 MB per hour of talking.
     */
    public boolean keepAudio = true;
    /** Keep a .wav of every sentence that cost hearts in .minecraft/koinevoice/clips/. */
    public boolean saveClips = false;
    /** Don't charge while the game is paused or a menu covers the world. */
    public boolean pauseInMenus = true;

    public static VoiceConfig get() { return instance; }

    public static Path dir() {
        return FabricLoader.getInstance().getGameDir().resolve("koinevoice");
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("koinevoice.json");
    }

    public static void load() {
        Path f = file();
        if (Files.exists(f)) {
            try (Reader r = Files.newBufferedReader(f)) {
                VoiceConfig c = GSON.fromJson(r, VoiceConfig.class);
                if (c != null) instance = c;
            } catch (Exception e) {
                KoineVoice.LOG.warn("Could not read {}, using defaults", f, e);
            }
        }
        save();
    }

    public static void save() {
        try {
            Files.createDirectories(file().getParent());
            try (Writer w = Files.newBufferedWriter(file())) { GSON.toJson(instance, w); }
        } catch (Exception e) {
            KoineVoice.LOG.warn("Could not save koinevoice.json", e);
        }
    }
}
