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
