package io.github.matt3214.koinemc.voice;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The voice detector: Whisper-base's encoder plus a small head trained on the player's own
 * voice, exported to ONNX. Input 16 kHz audio, output an English score for every 20 ms.
 * Runs locally through ONNX Runtime (no network, ~0.1 s for an 8 s sentence on a desktop CPU).
 */
public final class VoiceDetector {
    /** Scores per second (one per 20 ms). */
    public static final int FPS = 50;
    /** Whisper's encoder sees at most 30 s. */
    private static final int MAX_SAMPLES = 30 * Microphone.RATE;

    /** One English stretch: start and end in seconds, and its peak score. */
    public record Span(double start, double end, double peak) {}

    private static OrtEnvironment env;
    private static OrtSession session;
    private static Path loaded;
    private static volatile String status = "";

    private VoiceDetector() {}

    public static Path modelPath() {
        String p = VoiceConfig.get().detectorModel;
        return p == null || p.isBlank() ? VoiceConfig.dir().resolve("detector.onnx") : Path.of(p);
    }

    /** Ready to use (loads the model the first time). */
    public static synchronized boolean ready() {
        if (!VoiceConfig.get().detector) return false;
        Path p = modelPath();
        if (session != null && p.equals(loaded)) return true;
        if (!Files.isRegularFile(p)) { status = ""; return false; }
        try {
            close();
            if (env == null) env = OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions o = new OrtSession.SessionOptions();
            o.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
            o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            session = env.createSession(p.toString(), o);
            loaded = p;
            status = "";
            KoineVoice.LOG.info("Voice detector loaded from {}", p);
            return true;
        } catch (Throwable e) {
            status = "Detector: " + e.getMessage();
            KoineVoice.LOG.error("Could not load the voice detector {}", p, e);
            session = null;
            return false;
        }
    }

    public static String status() { return status; }

    public static synchronized void close() {
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        session = null;
        loaded = null;
    }

    /** English score per 20 ms frame. */
    public static synchronized float[] scores(float[] samples) throws Exception {
        if (!ready()) return new float[0];
        int n = Math.min(samples.length, MAX_SAMPLES);
        n -= n % 320;
        if (n < 3200) return new float[0];
        try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(samples, 0, n), new long[] {1, n});
             OrtSession.Result r = session.run(Map.of("audio", in))) {
            float[][] out = (float[][]) r.get(0).getValue();
            return out[0];
        }
    }

    /** English stretches: 5-frame average above the threshold, at least minMs long, gaps under 200 ms merged. */
    public static List<Span> spans(float[] p, double threshold, int minMs) {
        List<Span> out = new ArrayList<>();
        if (p.length == 0) return out;
        float[] s = new float[p.length];
        for (int i = 0; i < p.length; i++) {
            double sum = 0; int c = 0;
            for (int j = Math.max(0, i - 2); j <= Math.min(p.length - 1, i + 2); j++) { sum += p[j]; c++; }
            s[i] = (float) (sum / c);
        }
        int minFrames = Math.max(1, minMs * FPS / 1000), gap = FPS / 5;
        int start = -1, lastHot = -1; double peak = 0;
        for (int i = 0; i <= s.length; i++) {
            boolean hot = i < s.length && s[i] >= threshold;
            if (hot) {
                if (start < 0) { start = i; peak = 0; }
                lastHot = i; peak = Math.max(peak, s[i]);
            } else if (start >= 0 && (i == s.length || i - lastHot > gap)) {
                if (lastHot - start + 1 >= minFrames) out.add(new Span(start / (double) FPS, (lastHot + 1) / (double) FPS, peak));
                start = -1;
            }
        }
        return out;
    }
}
