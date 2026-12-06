package io.github.matt3214.koinemc.lens;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import org.junit.jupiter.api.Test;

class LexiconDataTest {
    private static LexiconData load() throws Exception {
        try (InputStream in = LexiconDataTest.class.getResourceAsStream("/assets/koinelens/lexicon.csv")) {
            assertNotNull(in);
            return LexiconData.load(in);
        }
    }

    @Test
    void parsesWholeList() throws Exception {
        LexiconData d = load();
        assertTrue(d.entries().size() > 550, "entries: " + d.entries().size());
        LexiconData.Entry e = d.byKey("block.minecraft.cobblestone");
        assertNotNull(e);
        assertEquals("τὸ λιθόστρωτον", e.greek());
        assertTrue(e.verseGr().contains("Λιθόστρωτον"));
    }

    @Test
    void normalizeStripsAccents() {
        assertEquals("λιθοστρωτον", LexiconData.normalize("Λιθόστρωτον"));
        assertEquals("ψηφοσ", LexiconData.normalize("ψῆφος"));
        assertEquals("ο αρτοσ", LexiconData.normalize("ὁ  ἄρτος,"));
    }

    @Test
    void looksUpFormsAndInflections() throws Exception {
        LexiconData d = load();
        LexiconData.Match m = d.lookup("ψήφου");
        assertNotNull(m);
        assertEquals("gravel", m.entry().english());
        assertFalse(m.guess());
        LexiconData.Match infl = d.lookup("ψῆφον");
        assertNotNull(infl);
        assertEquals("gravel", infl.entry().english());
        assertNull(d.lookup("καί"));
        assertNull(d.lookup("τοῦ"));
    }

    @Test
    void searchesBothLanguages() throws Exception {
        LexiconData d = load();
        assertTrue(d.search("gravel").stream().anyMatch(e -> e.greek().equals("ἡ ψῆφος")));
        assertTrue(d.search("ψηφ").stream().anyMatch(e -> e.english().equals("gravel")));
    }
}
