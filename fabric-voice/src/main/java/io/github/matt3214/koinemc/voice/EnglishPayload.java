package io.github.matt3214.koinemc.voice;

import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Client to server: "I just said these English words; take this many hearts for each." */
public record EnglishPayload(List<String> words, float heartsPerWord) implements CustomPacketPayload {
    public static final Type<EnglishPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("koinevoice", "english"));
    public static final StreamCodec<FriendlyByteBuf, EnglishPayload> CODEC = StreamCodec.of(
        (buf, p) -> {
            ByteBufCodecs.collection(java.util.ArrayList::new, ByteBufCodecs.stringUtf8(64), 32).encode(buf, new java.util.ArrayList<>(p.words()));
            buf.writeFloat(p.heartsPerWord());
        },
        buf -> new EnglishPayload(
            ByteBufCodecs.collection(java.util.ArrayList::new, ByteBufCodecs.stringUtf8(64), 32).decode(buf),
            buf.readFloat()));

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
