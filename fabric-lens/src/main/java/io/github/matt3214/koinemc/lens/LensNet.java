package io.github.matt3214.koinemc.lens;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Packets between the lens client and a server running the mod. */
public final class LensNet {
    private LensNet() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> id(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(KoineLens.MOD_ID, path));
    }

    /** Client: toll mode, the lamp is empty and the lens is being used. */
    public record Charge() implements CustomPacketPayload {
        public static final Type<Charge> TYPE = id("toll");
        public static final StreamCodec<RegistryFriendlyByteBuf, Charge> CODEC = StreamCodec.unit(new Charge());

        @Override
        public Type<Charge> type() {
            return TYPE;
        }
    }

    /** Client: level mode, the lamp is empty; buy lens time with a level. */
    public record Buy() implements CustomPacketPayload {
        public static final Type<Buy> TYPE = id("buy");
        public static final StreamCodec<RegistryFriendlyByteBuf, Buy> CODEC = StreamCodec.unit(new Buy());

        @Override
        public Type<Buy> type() {
            return TYPE;
        }
    }

    /** Server: answer to Buy. */
    public record Grant(boolean ok) implements CustomPacketPayload {
        public static final Type<Grant> TYPE = id("grant");
        public static final StreamCodec<RegistryFriendlyByteBuf, Grant> CODEC =
                ByteBufCodecs.BOOL.map(Grant::new, Grant::ok).cast();

        @Override
        public Type<Grant> type() {
            return TYPE;
        }
    }

    /** Server: the settings every player on it uses. */
    public record Settings(Map<String, String> values) implements CustomPacketPayload {
        public static final Type<Settings> TYPE = id("settings");
        public static final StreamCodec<RegistryFriendlyByteBuf, Settings> CODEC = StreamCodec.of(
                (buf, v) -> buf.writeMap(v.values(), FriendlyByteBuf::writeUtf, FriendlyByteBuf::writeUtf),
                buf -> new Settings(new HashMap<>(buf.readMap(FriendlyByteBuf::readUtf, FriendlyByteBuf::readUtf))));

        @Override
        public Type<Settings> type() {
            return TYPE;
        }
    }
}
