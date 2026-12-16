package io.github.matt3214.koinemc.voice;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class JudgeTest {
    private static String res(String n) throws Exception {
        try (InputStream in = JudgeTest.class.getResourceAsStream("/" + n)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static WhisperEngine.Heard heard(double en, String... words) {
        return new WhisperEngine.Heard(String.join(" ", words), "english", en,
            java.util.Arrays.stream(words).map(w -> new WhisperEngine.Word(w, 0.9)).toList(), 100);
    }

    @Test
    void parsesRealEnglishAnswer() throws Exception {
        WhisperEngine.Heard h = WhisperEngine.parse(res("english.json"), 5);
        assertEquals("english", h.language());
        assertTrue(h.english() > 0.8, "p(en) " + h.english());
        assertEquals("Okay,", h.words().get(0).text());
        assertTrue(h.words().stream().noneMatch(w -> w.text().startsWith(" ")));
    }

    @Test
    void parsesRealGreekAnswer() throws Exception {
        WhisperEngine.Heard h = WhisperEngine.parse(res("greek.json"), 5);
        assertTrue(h.english() < 0.1, "p(en) " + h.english());
        Judge.Verdict v = Judge.judge(h, 6.0, new VoiceConfig());
        assertFalse(v.caught());
    }

    @Test
    void chargesEveryWordOfAnEnglishSentenceExceptFillers() {
        VoiceConfig c = new VoiceConfig();
        Judge.Verdict v = Judge.judge(heard(0.97, "Um,", "okay", "let's", "go."), 2.5, c);
        assertEquals(List.of("okay", "let's", "go"), v.english());
    }

    @Test
    void shortSoundsNeedMoreCertainty() {
        VoiceConfig c = new VoiceConfig();
        assertFalse(Judge.judge(heard(0.8, "again."), 0.6, c).caught());
        assertTrue(Judge.judge(heard(0.95, "okay"), 0.6, c).caught());
        assertFalse(Judge.judge(heard(0.6, "nice", "one"), 1.5, c).caught());
        assertTrue(Judge.judge(heard(0.6, "that", "was", "close"), 2.5, c).caught());
    }

    @Test
    void phantomThankYouIsFree() {
        assertFalse(Judge.judge(heard(0.99, "Thank", "you."), 1.2, new VoiceConfig()).caught());
    }

    @Test
    void greekLettersAndAllowedNamesAreFree() {
        VoiceConfig c = new VoiceConfig();
        c.allowWords.add("matthew");
        Judge.Verdict v = Judge.judge(heard(0.99, "Matthew", "λέγει", "hello"), 3, c);
        assertEquals(List.of("hello"), v.english());
    }

    @Test
    void repeatedPhrasesAreCollapsedAndWordsCappedBySpeechLength() {
        List<WhisperEngine.Word> w = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) for (String x : "a house that stood back".split(" ")) w.add(new WhisperEngine.Word(x, 0.9));
        assertEquals(5, WhisperEngine.collapseRepeats(w).size());
        String[] distinct = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty".split(" ");
        WhisperEngine.Heard h = new WhisperEngine.Heard("", "english", 0.99,
            java.util.Arrays.stream(distinct).map(x -> new WhisperEngine.Word(x, 0.9)).toList(), 1);
        assertEquals(13, Judge.judge(h, 3.0, new VoiceConfig()).english().size());
    }

    @Test
    void judgeAnswerGivesEachDistinctSlipOnce() {
        VoiceConfig c = new VoiceConfig();
        assertEquals(List.of("creeper", "okay", "let's", "go"),
            AudioJudge.parseEnglish("```json\n{\"english\": [\"creeper\", \"Okay\", \"creeper\", \"um\", \"let's go\", \"λόγος\"]}\n```", c));
        assertEquals(List.of(), AudioJudge.parseEnglish("{\"english\": []}", c));
    }

    @Test
    void wavHeaderIsSixteenKilohertzMono() {
        byte[] w = Wav.encode(new float[16000]);
        assertEquals(44 + 32000, w.length);
        assertEquals('R', w[0]);
        assertEquals(16000, (w[24] & 0xff) | (w[25] & 0xff) << 8);
    }
}
