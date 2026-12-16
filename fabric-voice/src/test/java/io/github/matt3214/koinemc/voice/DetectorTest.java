package io.github.matt3214.koinemc.voice;

import static org.junit.jupiter.api.Assertions.*;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class DetectorTest {
    private static float[] frames(String pattern) {
        // one char per 20 ms frame: '#' = 0.97, '.' = 0.05
        float[] p = new float[pattern.length()];
        for (int i = 0; i < p.length; i++) p[i] = pattern.charAt(i) == '#' ? 0.97f : 0.05f;
        return p;
    }

    @Test
    void spansNeedLength() {
        assertTrue(VoiceDetector.spans(frames("....###....."), 0.9, 160).isEmpty(), "60 ms is a click, not a word");
        List<VoiceDetector.Span> s = VoiceDetector.spans(frames(".....###############....."), 0.9, 160);
        assertEquals(1, s.size());
        assertEquals(0.14, s.get(0).start(), 0.03);
        assertEquals(0.36, s.get(0).end(), 0.03);
    }

    @Test
    void shortGapsMerge() {
        assertEquals(1, VoiceDetector.spans(frames("..###############....###############.."), 0.9, 160).size());
        assertEquals(2, VoiceDetector.spans(frames("..###############..............###############.."), 0.9, 160).size());
    }

    @Test
    void emptyIsEmpty() {
        assertTrue(VoiceDetector.spans(new float[0], 0.9, 160).isEmpty());
    }

    /** Runs the real model through ONNX Runtime when -Dkoinevoice.testModel points at it. */
    @Test
    void modelRuns() throws Exception {
        String m = System.getProperty("koinevoice.testModel", System.getenv().getOrDefault("KOINEVOICE_TEST_MODEL", ""));
        Assumptions.assumeTrue(!m.isEmpty() && Files.isRegularFile(Path.of(m)), "no model given");
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        try (OrtSession s = env.createSession(m, new OrtSession.SessionOptions())) {
            float[] a = new float[16000 * 4];
            java.util.Random r = new java.util.Random(1);
            for (int i = 0; i < a.length; i++) a[i] = (float) (r.nextGaussian() * 0.01);
            try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(a), new long[] {1, a.length});
                 OrtSession.Result res = s.run(Map.of("audio", in))) {
                float[][] out = (float[][]) res.get(0).getValue();
                assertEquals(200, out[0].length);
                for (float x : out[0]) assertTrue(x >= 0 && x <= 1);
            }
        }
    }

    @Test
    void transcriptEnglishWords() {
        VoiceConfig c = new VoiceConfig();
        assertEquals(List.of("so", "i", "wanna", "make", "sure"), AudioJudge.englishInTranscript("So, I wanna make sure!", c));
        assertTrue(AudioJudge.englishInTranscript("ὁ δὲ ποιῶν τὸ θέλημα τοῦ Θεοῦ.", c).isEmpty());
        assertEquals(List.of("creeper"), AudioJudge.englishInTranscript("ἰδοὺ ὁ creeper ἔρχεται, um", c));
        assertEquals(List.of("minutes", "later"), AudioJudge.englishInTranscript("10 minutes later", c));
    }
}
