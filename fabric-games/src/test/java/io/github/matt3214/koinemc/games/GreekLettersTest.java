package io.github.matt3214.koinemc.games;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class GreekLettersTest {
    @Test
    void ignoresBreathingsAccentsAndCase() {
        assertEquals('α', GreekLetters.initial("Ἄμμος"));
        assertEquals('υ', GreekLetters.initial("Ὕδωρ"));
        assertEquals('ρ', GreekLetters.initial("Ῥιπὶς κοραλλίου"));
        assertEquals('ω', GreekLetters.initial("ᾨδή"));
        assertEquals('λ', GreekLetters.initial("Λίθος"));
        assertEquals('λ', GreekLetters.initial("λίθος"));
        assertEquals('η', GreekLetters.initial("Ἥλιος"));
    }

    @Test
    void skipsLeadingPunctuationAndRejectsLatin() {
        assertEquals('σ', GreekLetters.initial("«Σανίς»"));
        assertEquals(0, GreekLetters.initial("Stone"));
        assertEquals(0, GreekLetters.initial(""));
        assertEquals(0, GreekLetters.initial(null));
    }

    @Test
    void finalSigmaCountsAsSigma() {
        assertEquals('σ', GreekLetters.initial("ς"));
    }

    @Test
    void namesAndUpperCase() {
        assertEquals("λάμβδα", GreekLetters.name('λ'));
        assertEquals("ὦ μέγα", GreekLetters.name('ω'));
        assertEquals('Λ', GreekLetters.upper('λ'));
        assertEquals(24, GreekLetters.LETTERS.length());
        assertTrue(GreekLetters.startsWith("Ἄμμος", 'α'));
        assertFalse(GreekLetters.startsWith("Ἄμμος", 'β'));
    }
}
