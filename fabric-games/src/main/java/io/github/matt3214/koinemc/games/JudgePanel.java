package io.github.matt3214.koinemc.games;

import com.google.gson.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Asks a panel of models how close each typed answer is to the Koine name, on a 0-4 scale.
 * Each judge runs in parallel off the server thread; a judge that fails or times out is
 * left out. With no key or no working judge, the spelling-only {@link Answers#localScore}
 * stands in as "Local".
 */
public final class JudgePanel {
    public static final String[] LEVELS = {
        "0: wrong, empty, or not Greek",
        "1: loosely related idea",
        "2: related word or right root but clearly a different word; Modern Greek words score at most 2",
        "3: right word with spelling, accent or form mistakes, or an acceptable Koine synonym",
        "4: the reference word (accents, breathings, article and case may differ)"
    };

    private static final String SYSTEM = """
        You judge a Koine Greek vocabulary game. Players saw a Minecraft item (described in English) \
        and typed its Koine Greek name. Score each answer against the reference Koine name(s) on this scale:
        """ + String.join("\n", LEVELS) + """

        Reply with JSON only: {"a1": score, ...} using the same answer ids.""";

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /** Scores per answer id, per judge name. */
    public record Verdict(Map<String, Map<String, Double>> scores, List<String> judges, List<String> failed) {
        public double average(String answerId) {
            Map<String, Double> s = scores.getOrDefault(answerId, Map.of());
            return s.isEmpty() ? 0 : s.values().stream().mapToDouble(Double::doubleValue).average().orElse(0);
        }
    }

    private JudgePanel() {}

    public static CompletableFuture<Verdict> judge(String english, List<String> references, Map<String, String> answers) {
        GamesConfig cfg = GamesConfig.get();
        String key = cfg.key();
        if (answers.isEmpty()) return CompletableFuture.completedFuture(new Verdict(Map.of(), List.of(), List.of()));
        if (key.isEmpty() || cfg.judges.isEmpty()) return CompletableFuture.completedFuture(local(references, answers, List.of()));

        JsonObject state = new JsonObject();
        state.addProperty("english", english);
        JsonArray refs = new JsonArray();
        references.forEach(refs::add);
        state.add("reference", refs);
        JsonObject ans = new JsonObject();
        answers.forEach(ans::addProperty);
        state.add("answers", ans);

        Map<String, CompletableFuture<Map<String, Double>>> calls = new LinkedHashMap<>();
        for (GamesConfig.Judge j : cfg.judges) {
            long t0 = System.nanoTime();
            CompletableFuture<Map<String, Double>> f = "jev".equals(j.kind) ? jev(key, j.model, state, answers.keySet()) : chat(key, j.model, state);
            calls.put(j.name, f.orTimeout(cfg.judgeTimeoutSeconds, TimeUnit.SECONDS)
                .whenComplete((r, e) -> KoineGames.LOG.info("Judge {} answered in {} ms: {}", j.name, (System.nanoTime() - t0) / 1_000_000, r))
                .exceptionally(e -> { KoineGames.LOG.warn("Judge {} failed: {}", j.name, e.toString()); return null; }));
        }
        return CompletableFuture.allOf(calls.values().toArray(CompletableFuture[]::new)).thenApply(v -> {
            Map<String, Map<String, Double>> scores = new LinkedHashMap<>();
            List<String> ok = new ArrayList<>(), failed = new ArrayList<>();
            calls.forEach((name, f) -> {
                Map<String, Double> r = f.join();
                if (r == null || !r.keySet().containsAll(answers.keySet())) { failed.add(name); return; }
                ok.add(name);
                r.forEach((id, s) -> { if (answers.containsKey(id)) scores.computeIfAbsent(id, k -> new LinkedHashMap<>()).put(name, s); });
            });
            if (ok.isEmpty()) return local(references, answers, failed);
            return new Verdict(scores, ok, failed);
        });
    }

    static Verdict local(List<String> references, Map<String, String> answers, List<String> failed) {
        Map<String, Map<String, Double>> scores = new LinkedHashMap<>();
        answers.forEach((id, a) -> scores.put(id, Map.of("Local", Answers.localScore(a, references))));
        return new Verdict(scores, List.of("Local"), failed);
    }

    private static CompletableFuture<Map<String, Double>> chat(String key, String model, JsonObject state) {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("temperature", 0);
        body.addProperty("max_tokens", 1500);
        JsonObject reasoning = new JsonObject();
        reasoning.addProperty("effort", "low");
        body.add("reasoning", reasoning);
        JsonArray msgs = new JsonArray();
        msgs.add(message("system", SYSTEM));
        msgs.add(message("user", state.toString()));
        body.add("messages", msgs);
        return post(key, "https://openrouter.ai/api/v1/chat/completions", body).thenApply(r -> {
            String text = r.getAsJsonArray("choices").get(0).getAsJsonObject()
                .getAsJsonObject("message").get("content").getAsString();
            int a = text.indexOf('{'), b = text.lastIndexOf('}');
            JsonObject o = JsonParser.parseString(text.substring(a, b + 1)).getAsJsonObject();
            Map<String, Double> out = new LinkedHashMap<>();
            o.entrySet().forEach(e -> out.put(e.getKey(), clamp(e.getValue().getAsDouble())));
            return out;
        });
    }

    private static CompletableFuture<Map<String, Double>> jev(String key, String model, JsonObject state, Set<String> ids) {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.add("state", state);
        JsonObject qs = new JsonObject();
        JsonArray criteria = new JsonArray();
        for (String l : LEVELS) criteria.add(l);
        for (String id : ids) {
            JsonObject q = new JsonObject();
            q.addProperty("type", "score");
            q.addProperty("instructions", "A player in a Koine Greek vocabulary game saw the Minecraft item described by `english` and typed answers."
                + id + ". How close is that answer to the reference Koine name(s) in `reference`, in meaning and form?");
            q.add("criteria", criteria);
            qs.add(id, q);
        }
        body.add("questions", qs);
        return post(key, "https://openrouter.ai/api/alpha/decisions", body).thenApply(r -> {
            JsonObject answers = r.getAsJsonObject("answers");
            Map<String, Double> out = new LinkedHashMap<>();
            answers.entrySet().forEach(e -> out.put(e.getKey(), clamp(e.getValue().getAsJsonObject().get("score").getAsDouble())));
            return out;
        });
    }

    private static CompletableFuture<JsonObject> post(String key, String url, JsonObject body) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(60))
            .header("Authorization", "Bearer " + key)
            .header("Content-Type", "application/json")
            .header("X-Title", "KoineMC Koine Games")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build();
        return HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(resp -> {
            if (resp.statusCode() / 100 != 2) throw new IllegalStateException("HTTP " + resp.statusCode() + ": " + resp.body());
            return JsonParser.parseString(resp.body()).getAsJsonObject();
        });
    }

    private static JsonObject message(String role, String content) {
        JsonObject m = new JsonObject();
        m.addProperty("role", role);
        m.addProperty("content", content);
        return m;
    }

    private static double clamp(double d) {
        return Math.max(0, Math.min(4, d));
    }
}
