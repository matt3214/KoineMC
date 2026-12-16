package io.github.matt3214.koinemc.voice;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;

/**
 * The listening judge: an audio model (via OpenRouter) hears the sentence itself and names
 * every English word in it, including a single word inside a Greek sentence, which Whisper
 * cannot catch because it can't transcribe Ancient Greek.
 *
 * <p>Several models can race (judgeModel is a comma-separated list); each distinct word is
 * charged once, by whichever model names it first. Flash-Lite + Jev router together caught 35
 * of 50 with 1 false flag, most within ~1.5 s.
 *
 * <p>Tested on 50 real Greek sentences with one English word spliced in and 50 plain Greek
 * sentences: Jev router caught 34 and flagged no Greek (about 7 s per sentence); Gemini 3.5
 * Flash-Lite caught 27 and flagged 1 (about 1.5 s). Asking the same call for a transcript made
 * it flag Greek far more often (14 of 50), so the transcript is a separate call.
 */
public final class AudioJudge {
    private static final String URL = "https://openrouter.ai/api/v1/chat/completions";

    static final String JUDGE_PROMPT =
        "You are the referee in a game. The player must speak only Ancient Greek (Koine or reconstructed Attic "
        + "pronunciation, often with an American accent). Listen to the audio clip and list every English word the "
        + "player actually said in English, including a single English word in the middle of a Greek sentence. "
        + "Greek words that merely sound like English words do not count. Names of Minecraft things count only if "
        + "said in English. Answer with JSON only: {\"english\": [\"word\", ...]} (empty list if none).";

    static final String TRANSCRIPT_PROMPT =
        "Transcribe this audio clip exactly. The speaker mostly speaks Ancient Greek (Koine or reconstructed Attic "
        + "pronunciation) and sometimes English. Write Greek in polytonic Greek letters, never transliterated, and "
        + "English in English. Answer with the transcript only, no comments.";

    private static final HttpClient HTTP = HttpClient.newBuilder()
        .proxy(ProxySelector.getDefault())
        .connectTimeout(Duration.ofSeconds(15))
        .build();

    private AudioJudge() {}

    /** OpenRouter key: koinevoice.json, then OPENROUTER_API_KEY, then Koine Games' config. */
    static String key() {
        String k = VoiceConfig.get().openrouterKey;
        if (k != null && !k.isBlank()) return k.strip();
        k = System.getenv("OPENROUTER_API_KEY");
        if (k != null && !k.isBlank()) return k.strip();
        try {
            Path games = FabricLoader.getInstance().getConfigDir().resolve("koinegames.json");
            if (Files.exists(games)) {
                JsonObject o = JsonParser.parseString(Files.readString(games)).getAsJsonObject();
                if (o.has("openrouterKey")) {
                    String g = o.get("openrouterKey").getAsString();
                    if (!g.isBlank()) return g.strip();
                }
            }
        } catch (Exception ignored) {
            // no usable Koine Games config
        }
        return "";
    }

    public static boolean available() {
        return VoiceConfig.get().judge && !key().isEmpty();
    }

    /** The English words the judge heard (distinct, lowercase), or throws on failure. Blocks. */
    /** The judge models from judgeModel (comma-separated: they race). */
    public static List<String> models() {
        List<String> out = new ArrayList<>();
        for (String m : VoiceConfig.get().judgeModel.split(",")) if (!m.isBlank()) out.add(m.strip());
        return out;
    }

    public static List<String> englishWords(String model, float[] samples) throws Exception {
        String answer = ask(model, JUDGE_PROMPT, samples, 60);
        return parseEnglish(answer, VoiceConfig.get());
    }

    /** A Greek-script transcript from the audio model. Blocks. */
    public static String transcript(float[] samples) throws Exception {
        return ask(VoiceConfig.get().transcriptModel, TRANSCRIPT_PROMPT, samples, 60).strip();
    }

    /** English words in a transcript: Latin-script words (Greek is written in Greek letters), minus fillers and allowed names. */
    static List<String> englishInTranscript(String text, VoiceConfig c) {
        Set<String> ignore = new LinkedHashSet<>();
        for (String w : c.ignoreWords) ignore.add(w.toLowerCase(Locale.ROOT));
        for (String w : c.allowWords) ignore.add(w.toLowerCase(Locale.ROOT));
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String part : text.split("[\\s,.;:!?\"()\\[\\]]+")) {
            if (part.isEmpty() || !Judge.latinOnly(part)) continue;
            String w = Judge.clean(part);
            if (w.length() >= 1 && w.chars().anyMatch(Character::isLetter) && !ignore.contains(w)) out.add(w);
        }
        return out;
    }

    /** Reads {"english": [...]} out of the reply (which may be wrapped in ```json fences). */
    static List<String> parseEnglish(String answer, VoiceConfig c) {
        int a = answer.indexOf('{');
        int b = answer.lastIndexOf('}');
        if (a < 0 || b < a) throw new IllegalStateException("judge gave no JSON: " + answer);
        JsonObject o = JsonParser.parseString(answer.substring(a, b + 1)).getAsJsonObject();
        Set<String> ignore = new LinkedHashSet<>();
        for (String s : c.ignoreWords) ignore.add(s.toLowerCase(Locale.ROOT));
        for (String s : c.allowWords) ignore.add(s.toLowerCase(Locale.ROOT));
        Set<String> out = new LinkedHashSet<>();   // each distinct slip once
        if (o.has("english") && o.get("english").isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray("english")) {
                if (!e.isJsonPrimitive()) continue;
                // a "word" may be a phrase: count each word in it
                for (String part : e.getAsString().split("\\s+")) {
                    if (!Judge.latinOnly(part)) continue;
                    String w = Judge.clean(part);
                    if (!w.isEmpty() && !ignore.contains(w)) out.add(w);
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static String ask(String model, String prompt, float[] samples, int timeoutSeconds) throws Exception {
        String key = key();
        if (key.isEmpty()) throw new IllegalStateException("no OpenRouter key");
        JsonObject audio = new JsonObject();
        audio.addProperty("data", Base64.getEncoder().encodeToString(Wav.encode(samples)));
        audio.addProperty("format", "wav");
        JsonObject audioPart = new JsonObject();
        audioPart.addProperty("type", "input_audio");
        audioPart.add("input_audio", audio);
        JsonObject textPart = new JsonObject();
        textPart.addProperty("type", "text");
        textPart.addProperty("text", prompt);
        JsonArray content = new JsonArray();
        content.add(textPart);
        content.add(audioPart);
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "user");
        msg.add("content", content);
        JsonArray messages = new JsonArray();
        messages.add(msg);
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("temperature", 0);
        body.add("messages", messages);

        HttpRequest req = HttpRequest.newBuilder(URI.create(URL))
            .timeout(Duration.ofSeconds(timeoutSeconds))
            .header("Authorization", "Bearer " + key)
            .header("Content-Type", "application/json")
            .header("X-Title", "Koine Voice")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
            .build();
        HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
        if (o.has("error")) {
            JsonElement err = o.get("error");
            String m = err.isJsonObject() && err.getAsJsonObject().has("message")
                ? err.getAsJsonObject().get("message").getAsString() : err.toString();
            throw new IllegalStateException(model + ": " + m);
        }
        JsonElement c = o.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message").get("content");
        return c == null || c.isJsonNull() ? "" : c.getAsString();
    }
}
