package io.github.matt3214.koinemc.voice;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server side: takes the hearts. The client hears the English and reports the words; the
 * server deals one hit per word, a few ticks apart so each one shows on screen.
 * Damage type koinevoice:english ignores armour, shields, enchantments and hurt cooldown.
 */
public final class KoineVoice implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("KoineVoice");
    public static final ResourceKey<DamageType> ENGLISH =
        ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.fromNamespaceAndPath("koinevoice", "english"));
    /** Most hearts one word can cost, whatever a client asks for. */
    private static final float MAX_HEARTS_PER_WORD = 10f;
    private static final int TICKS_BETWEEN_HITS = 5;

    private record Hit(float health) {}
    private static final Map<UUID, ArrayDeque<Hit>> PENDING = new HashMap<>();
    private static int clock;

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playC2S().register(EnglishPayload.TYPE, EnglishPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(EnglishPayload.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            float hearts = Math.max(0f, Math.min(MAX_HEARTS_PER_WORD, payload.heartsPerWord()));
            if (hearts <= 0 || payload.words().isEmpty()) return;
            LOG.info("{} spoke English: {}", player.getName().getString(), payload.words());
            ArrayDeque<Hit> q = PENDING.computeIfAbsent(player.getUUID(), k -> new ArrayDeque<>());
            for (int i = 0; i < payload.words().size() && q.size() < 64; i++) q.add(new Hit(hearts * 2f));
        });
        ServerTickEvents.END_SERVER_TICK.register(KoineVoice::tick);
    }

    private static void tick(MinecraftServer server) {
        if (PENDING.isEmpty() || ++clock % TICKS_BETWEEN_HITS != 0) return;
        var it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            Hit hit = e.getValue().poll();
            if (p == null || hit == null || !p.isAlive()) { it.remove(); continue; }
            DamageSource src = new DamageSource(
                p.level().registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(ENGLISH));
            p.hurtServer(p.level(), src, hit.health());
            if (e.getValue().isEmpty()) it.remove();
        }
    }
}
