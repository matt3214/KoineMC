package io.github.matt3214.koinemc.numerals;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GreekNumeralsTest {
    private static String g(long n) { return GreekNumerals.toGreek(n, true, false); }
    private static String c(String s) { return GreekNumerals.convertDigits(s, true, false); }

    @Test void units() {
        assertEquals("αʹ", g(1));
        assertEquals("ϛʹ", g(6));
        assertEquals("θʹ", g(9));
    }

    @Test void tensAndHundreds() {
        assertEquals("ιʹ", g(10));
        assertEquals("ιβʹ", g(12));
        assertEquals("ξδʹ", g(64));
        assertEquals("ϙθʹ", g(99));
        assertEquals("ρʹ", g(100));
        assertEquals("χξϛʹ", g(666));
        assertEquals("ϡϙθʹ", g(999));
    }

    @Test void thousandsAndMyriads() {
        assertEquals("͵αʹ", g(1000));
        assertEquals("͵αφοδʹ", g(1574));
        assertEquals("͵θϡϙθʹ", g(9999));
        assertEquals("αΜʹ", g(10000));
        assertEquals("αΜ͵βτμεʹ", g(12345));
        assertEquals("ρΜʹ", g(1_000_000));
    }

    @Test void zeroAndNegative() {
        assertEquals("ō", g(0));
        assertEquals("-ρκγʹ", g(-123));
    }

    @Test void options() {
        assertEquals("ϠϘϚ", GreekNumerals.toGreek(996, false, true));
        assertEquals("ιβ", GreekNumerals.toGreek(12, false, false));
    }

    @Test void convertsRunsInText() {
        assertEquals("XYZ: ρκγʹ.ōōεʹ / ξδʹ / -ζʹ.εʹ", c("XYZ: 123.005 / 64.0 / -7.500"));
        assertEquals("οʹ / ξδʹ.ōεʹ", c("70.00000 / 64.050"));
        assertEquals("Mem: ͵γυκʹMB", c("Mem: 3420MB"));
        assertEquals("Durability: σνʹ / ͵αφξαʹ", c("Durability: 250 / 1561"));
        assertEquals("ξδʹ", c("64"));
    }

    @Test void leavesCodesAndIdentifiersAlone() {
        assertEquals("§6Gold §lγʹ", c("§6Gold §l3"));
        assertEquals("x86_64 ρʹ", c("x86_64 100"));
        assertEquals("r1", c("r1"));
        assertEquals("Seed: 1234567890123456", c("Seed: 1234567890123456"));
        assertEquals("no digits", c("no digits"));
    }
}
