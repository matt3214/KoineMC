package io.github.matt3214.koinemc.games;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

/** Game text: translated by the client's language file, Koine for clients without the mod. */
final class Msg {
    private Msg() {}

    static MutableComponent t(String key, String koine, Object... args) {
        return Component.translatableWithFallback(key, koine, args);
    }

    private static final FontDescription BOLD = new FontDescription.Resource(Identifier.fromNamespaceAndPath("koinemc", "bold"));
    private static final FontDescription TITLE = new FontDescription.Resource(Identifier.fromNamespaceAndPath("koinemc", "title"));
    private static final FontDescription SMALL = new FontDescription.Resource(Identifier.fromNamespaceAndPath("koinemc", "small"));

    /** Bold at about two thirds of title size, for long titles (pack font koinemc:title). */
    static MutableComponent titleSize(Component c) { return font(c, TITLE); }

    /** Regular at about two thirds of subtitle size (pack font koinemc:small). */
    static MutableComponent small(Component c) { return font(c, SMALL); }

    private static MutableComponent font(Component c, FontDescription f) {
        MutableComponent out = c.copy();
        if (GamesConfig.get().boldFont) out.withStyle(s -> s.withFont(f));
        return out;
    }

    /**
     * Real bold from the KoineMC pack (font koinemc:bold). Vanilla bold draws each glyph twice
     * a pixel apart, which doubles Greek accents, so it is never used here.
     */
    static MutableComponent bold(Component c) {
        MutableComponent out = c.copy();
        if (GamesConfig.get().boldFont) out.withStyle(s -> s.withFont(BOLD));
        return out;
    }
}
