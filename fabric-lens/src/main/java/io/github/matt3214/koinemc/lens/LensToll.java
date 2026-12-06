package io.github.matt3214.koinemc.lens;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * The price of peeking on an empty lamp (server side, so it only exists where the server runs
 * this mod: singleplayer, or a server with it installed). Each charge costs XP; with too little
 * XP it costs half a heart instead, down to one heart (it never kills). Creative and spectator
 * players pay nothing.
 */
public final class LensToll implements ModInitializer {
    public static final int XP_COST = 7;
    public static final float HEART_COST = 1f;   // half a heart
    public static final float HEALTH_FLOOR = 2f; // one heart

    public record Charge() implements CustomPacketPayload {
        public static final Type<Charge> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(KoineLens.MOD_ID, "toll"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Charge> CODEC = StreamCodec.unit(new Charge());

        @Override
        public Type<Charge> type() {
            return TYPE;
        }
    }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playC2S().register(Charge.TYPE, Charge.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Charge.TYPE, (payload, ctx) -> charge(ctx.player()));
    }

    static void charge(ServerPlayer p) {
        if (p.isCreative() || p.isSpectator() || !p.isAlive()) return;
        if (p.totalExperience >= XP_COST) {
            p.giveExperiencePoints(-XP_COST);
            p.displayClientMessage(Component.literal("−" + XP_COST + " XP").withStyle(ChatFormatting.GREEN), true);
            return;
        }
        float dmg = Math.min(HEART_COST, p.getHealth() - HEALTH_FLOOR);
        if (dmg <= 0) {
            p.displayClientMessage(Component.literal("❤").withStyle(ChatFormatting.DARK_RED), true);
            return;
        }
        p.invulnerableTime = 0;
        p.hurtServer(p.level(), p.damageSources().magic(), dmg);
        p.displayClientMessage(Component.literal("−½ ❤").withStyle(ChatFormatting.RED), true);
    }
}
