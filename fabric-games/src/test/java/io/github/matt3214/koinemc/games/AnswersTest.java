package io.github.matt3214.koinemc.games;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class AnswersTest {
    @Test
    void normalizeDropsMarksCaseArticleAndPunctuation() {
        assertEquals("αρτοσ", Answers.normalize("ὁ Ἄρτος."));
        assertEquals("αρτοσ", Answers.normalize("αρτος"));
        assertEquals("μαχαιρα αδαμαντοσ", Answers.normalize("ἡ μάχαιρα ἀδάμαντος"));
        assertEquals("ο", Answers.normalize("ὁ")); // a lone article stays
    }

    @Test
    void exactMatchesAnyReference() {
        assertTrue(Answers.exact("αρτος", List.of("ὁ ἄρτος", "Ἄρτος")));
        assertFalse(Answers.exact("ἄρτον", List.of("ὁ ἄρτος")));
        assertFalse(Answers.exact("", List.of("ὁ ἄρτος")));
    }

    @Test
    void localScoreScale() {
        List<String> ref = List.of("ὁ ἄρτος");
        assertEquals(4, Answers.localScore("Ἄρτος", ref));
        assertEquals(3, Answers.localScore("ἄρτον", ref));
        assertEquals(0, Answers.localScore("artos", ref));
        assertEquals(0, Answers.localScore("ψωμί", ref));
        assertEquals(2, Answers.localScore("ἀρτοποιός", ref));
    }

    @Test
    void csvHandlesQuotesAndCommas() {
        var rows = Answers.csv("a,b,c\n1,\"x, \"\"y\"\"\",3\r\n\n4,5,6");
        assertEquals(3, rows.size());
        assertEquals("x, \"y\"", rows.get(1).get(1));
        assertEquals(List.of("4", "5", "6"), rows.get(2));
    }
}
