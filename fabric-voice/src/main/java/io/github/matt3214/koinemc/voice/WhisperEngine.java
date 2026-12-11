package io.github.matt3214.koinemc.voice;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Runs whisper.cpp's whisper-server on this computer and asks it about each sentence.
 * On first use it downloads the Windows build and the model into .minecraft/koinevoice/.
 * Nothing is sent anywhere else: the server only listens on 127.0.0.1.
 */
public final class WhisperEngine {
    /** One word Whisper heard, with its confidence. */
    public record Word(String text, double p) {}

    /** What Whisper made of one sentence. */
    public record Heard(String text, String language, double english, List<Word> words, long millis) {}

    private final HttpClient http = HttpClient.newBuilder()
        .proxy(ProxySelector.getDefault())
        .followRedirects(HttpClient.Redirect.ALWAYS)
        .connectTimeout(Duration.ofSeconds(20))
        .build();
    private Process process;
    private int port;
    private volatile String status = "";
    private volatile boolean ready;

    public String status() { return status; }
    public boolean ready() { return ready; }

    /** Installs (if needed) and starts the server. Blocks; call off the render thread. */
    public synchronized void start() throws Exception {
        if (ready && process != null && process.isAlive()) return;
        VoiceConfig c = VoiceConfig.get();
        Path dir = VoiceConfig.dir();
        Files.createDirectories(dir);
        Path exe = findServer(c, dir);
        Path model = dir.resolve("models").resolve("ggml-" + c.model + ".bin");
        if (!Files.exists(model)) {
            if (!c.autoDownload) throw new IllegalStateException("model missing: " + model);
            download(c.modelUrl.replace("{model}", c.model), model, "Whisper model " + c.model);
        }
        port = c.port > 0 ? c.port : freePort();
        List<String> cmd = new ArrayList<>(List.of(exe.toString(), "-m", model.toString(),
            "--host", "127.0.0.1", "--port", Integer.toString(port), "-t", Integer.toString(c.threads)));
        if (!c.gpu) cmd.add("-ng");
        status = "Starting Whisper…";
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(exe.getParent().toFile())
            .redirectErrorStream(true)
            .redirectOutput(dir.resolve("whisper-server.log").toFile());
        process = pb.start();
        long deadline = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive()) {
                throw new IllegalStateException("whisper-server stopped (exit " + process.exitValue()
                    + "), see koinevoice/whisper-server.log");
            }
            try {
                HttpResponse<Void> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/"))
                    .timeout(Duration.ofSeconds(2)).GET().build(), HttpResponse.BodyHandlers.discarding());
                if (r.statusCode() < 500) { ready = true; status = ""; return; }
            } catch (IOException ignored) {
                // not listening yet
            }
            Thread.sleep(300);
        }
        throw new IllegalStateException("whisper-server did not start within 2 minutes");
    }

    public synchronized void stop() {
        ready = false;
        if (process != null) {
            process.destroy();
            try {
                if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly();
            } catch (InterruptedException ignored) {
                process.destroyForcibly();
            }
            process = null;
        }
    }

    /** Model changed: the next start loads the new one. */
    public void restart() {
        stop();
    }

    /** Windows CPU builds of whisper-server, newest first (tried in order). */
    static final List<String> SERVER_URLS = List.of(
        "https://github.com/ggml-org/whisper.cpp/releases/download/b5907/whisper-bin-x64.zip",
        "https://github.com/ggml-org/whisper.cpp/releases/download/b5454/whisper-bin-x64.zip",
        "https://github.com/ggml-org/whisper.cpp/releases/download/b5130/whisper-bin-x64.zip",
        "https://github.com/ggml-org/whisper.cpp/releases/latest/download/whisper-bin-x64.zip");

    private Path findServer(VoiceConfig c, Path dir) throws Exception {
        if (c.serverPath != null && !c.serverPath.isBlank()) {
            Path p = Path.of(c.serverPath);
            if (!Files.isRegularFile(p)) throw new IllegalStateException("serverPath not found: " + p);
            return p;
        }
        Path home = dir.resolve("whisper");
        Path found = searchServer(home);
        if (found != null) return found;
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (!windows) {
            throw new IllegalStateException("no whisper-server found: build whisper.cpp and set serverPath (/voice set serverPath <path>)");
        }
        if (!c.autoDownload) throw new IllegalStateException("whisper-server missing in " + home);
        Path zip = dir.resolve("whisper-bin.zip");
        List<String> urls = new java.util.ArrayList<>();
        if (c.serverUrl != null && !c.serverUrl.isBlank()) urls.add(c.serverUrl);
        for (String u : SERVER_URLS) if (!urls.contains(u)) urls.add(u);
        Exception last = null;
        for (String u : urls) {
            try { download(u, zip, "whisper.cpp"); last = null; break; }
            catch (Exception e) { last = e; KoineVoice.LOG.warn("whisper.cpp download from {} failed: {}", u, e.getMessage()); }
        }
        if (last != null) throw last;
        unzip(zip, home);
        Files.deleteIfExists(zip);
        found = searchServer(home);
        if (found == null) throw new IllegalStateException("whisper-server.exe not in the downloaded zip");
        return found;
    }

    private static Path searchServer(Path home) throws IOException {
        if (!Files.isDirectory(home)) return null;
        try (Stream<Path> s = Files.walk(home)) {
            List<Path> all = s.filter(Files::isRegularFile).toList();
            for (String name : List.of("whisper-server.exe", "whisper-server", "server.exe")) {
                for (Path p : all) if (p.getFileName().toString().equalsIgnoreCase(name)) {
                    p.toFile().setExecutable(true);
                    return p;
                }
            }
        }
        return null;
    }

    private void download(String url, Path to, String what) throws Exception {
        KoineVoice.LOG.info("Downloading {} from {}", what, url);
        Files.createDirectories(to.getParent());
        Path part = to.resolveSibling(to.getFileName() + ".part");
        HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream());
        if (r.statusCode() != 200) throw new IOException("download of " + what + " failed: HTTP " + r.statusCode());
        long total = r.headers().firstValueAsLong("content-length").orElse(-1);
        try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(part)) {
            byte[] buf = new byte[1 << 16];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                status = total > 0
                    ? String.format(Locale.ROOT, "Downloading %s… %d%% of %d MB", what, done * 100 / total, total >> 20)
                    : String.format(Locale.ROOT, "Downloading %s… %d MB", what, done >> 20);
            }
        }
        Files.move(part, to, StandardCopyOption.REPLACE_EXISTING);
        status = "";
    }

    private static void unzip(Path zip, Path into) throws IOException {
        Files.createDirectories(into);
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                Path out = into.resolve(e.getName().replace('\\', '/')).normalize();
                if (!out.startsWith(into)) continue;
                if (e.isDirectory()) { Files.createDirectories(out); continue; }
                Files.createDirectories(out.getParent());
                Files.copy(z, out, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { return s.getLocalPort(); }
    }

    /** Asks Whisper which language the sentence is in and what was said. Blocks. */
    public Heard listen(float[] samples) throws Exception {
        if (!ready) start();
        long t0 = System.currentTimeMillis();
        byte[] wav = Wav.encode(samples);
        String boundary = "----koinevoice" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream(wav.length + 2048);
        Map<String, String> fields = new java.util.LinkedHashMap<>();
        fields.put("response_format", "verbose_json");
        fields.put("language", "auto");
        fields.put("temperature", "0");
        fields.put("temperature_inc", "0");   // no slow retries on unclear (Greek) audio
        fields.put("suppress_nst", "true");
        if (VoiceConfig.get().fast) {
            // Whisper pads everything to 30 s; a sentence only needs ~50 encoder frames per second.
            // Cuts the check from ~2.5 s to ~0.6 s on a 4-core CPU.
            double secs = samples.length / (double) Microphone.RATE;
            fields.put("audio_ctx", Integer.toString((int) Math.min(1500, Math.max(256, Math.ceil(secs * 50) + 100))));
        }
        for (var f : fields.entrySet()) {
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f.getKey()
                + "\"\r\n\r\n" + f.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"s.wav\"\r\n"
            + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(wav);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/inference"))
            .timeout(Duration.ofSeconds(60))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
            .build();
        HttpResponse<String> r;
        try {
            r = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            ready = false; // server died; restart next time
            throw e;
        }
        if (r.statusCode() != 200) throw new IOException("whisper-server HTTP " + r.statusCode() + ": " + r.body());
        return parse(r.body(), System.currentTimeMillis() - t0);
    }

    /** Reads whisper-server's verbose_json answer. Package-private for tests. */
    static Heard parse(String json, long millis) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        if (o.has("error")) throw new IllegalStateException("whisper-server: " + o.get("error"));
        String language = str(o, "language");
        double english;
        if (o.has("language_probabilities") && o.get("language_probabilities").isJsonObject()) {
            JsonObject lp = o.getAsJsonObject("language_probabilities");
            english = lp.has("en") ? lp.get("en").getAsDouble() : 0;
        } else if ("english".equals(language) || "en".equals(language)) {
            english = o.has("detected_language_probability") ? o.get("detected_language_probability").getAsDouble() : 1;
        } else {
            english = 0;
        }
        List<Word> words = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        JsonArray segs = o.has("segments") ? o.getAsJsonArray("segments") : new JsonArray();
        for (JsonElement se : segs) {
            JsonObject s = se.getAsJsonObject();
            if (s.has("no_speech_prob") && s.get("no_speech_prob").getAsDouble() > 0.8) continue;
            text.append(str(s, "text"));
            if (!s.has("words")) continue;
            // whisper-server's "words" are really tokens: a leading space starts a new word.
            StringBuilder w = null;
            double p = 1;
            for (JsonElement te : s.getAsJsonArray("words")) {
                JsonObject t = te.getAsJsonObject();
                String tok = str(t, "word");
                if (tok.startsWith("[_") || tok.startsWith("<|")) continue;
                double tp = t.has("probability") ? t.get("probability").getAsDouble() : 1;
                if (w == null || tok.startsWith(" ")) {
                    if (w != null && !w.toString().isBlank()) words.add(new Word(w.toString().strip(), p));
                    w = new StringBuilder(tok);
                    p = tp;
                } else {
                    w.append(tok);
                    p = Math.min(p, tp);
                }
            }
            if (w != null && !w.toString().isBlank()) words.add(new Word(w.toString().strip(), p));
        }
        words = collapseRepeats(words);
        return new Heard(String.join(" ", words.stream().map(Word::text).toList()), language, english, words, millis);
    }

    /**
     * Whisper sometimes gets stuck repeating a phrase ("a house that stood ... a house that
     * stood ..."). Keeps one copy of any run of words that immediately repeats itself.
     */
    private static String key(Word w) {
        StringBuilder b = new StringBuilder();
        for (char ch : w.text().toLowerCase(Locale.ROOT).toCharArray()) if (Character.isLetterOrDigit(ch)) b.append(ch);
        return b.toString();
    }

    static List<Word> collapseRepeats(List<Word> in) {
        List<Word> w = new ArrayList<>(in);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int n = 1; n <= Math.min(40, w.size() / 2) && !changed; n++) {
                for (int i = 0; i + 2 * n <= w.size(); i++) {
                    boolean same = true;
                    for (int k = 0; k < n && same; k++) {
                        same = key(w.get(i + k)).equals(key(w.get(i + n + k)));
                    }
                    if (same && !key(w.get(i)).isEmpty()) {
                        w.subList(i + n, i + 2 * n).clear();
                        changed = true;
                        break;
                    }
                }
            }
        }
        return w;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }
}
