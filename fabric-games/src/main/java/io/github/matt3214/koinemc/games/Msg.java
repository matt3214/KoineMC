package io.github.matt3214.koinemc.games;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Game text: translated by the client's language file, Koine for clients without the mod. */
final class Msg {
    private Msg() {}

    static MutableComponent t(String key, String koine, Object... args) {
        return Component.translatableWithFallback(key, koine, args);
    }
}
