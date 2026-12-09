package io.github.matt3214.koinemc.games;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Tells a client with Koine Games installed that a session began (true) or is over (false),
 * so it can take that session's lines out of its chat afterwards. Clients without the mod
 * never get it.
 */
public record SessionPayload(boolean active) implements CustomPacketPayload {
    public static final Type<SessionPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("koinegames", "session"));
    public static final StreamCodec<FriendlyByteBuf, SessionPayload> CODEC =
        StreamCodec.of((buf, p) -> buf.writeBoolean(p.active()), buf -> new SessionPayload(buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
