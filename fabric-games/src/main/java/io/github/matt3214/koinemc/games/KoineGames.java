package io.github.matt3214.koinemc.games;

import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Koine Games: party games played on the Koine names of things. A player starts a session
 * of one game mode with /session start &lt;mode&gt;. Server side; works in single player.
 */
public final class KoineGames implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("koinegames");

    private static Session session;

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (session == null) return;
            session.tick();
            if (session.finished()) session = null;
        });
        // Put arenas and players back if the server stops mid-game.
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (session != null) session.stop();
            session = null;
        });
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, params) ->
            session == null || session.onChat(sender, message.signedContent()));
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) ->
            !(entity instanceof ServerPlayer p) || session == null || session.allowDeath(p));
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) ->
            session == null || !(player instanceof ServerPlayer p) || !(world instanceof ServerLevel level)
                || session.beforeBreak(p, level, pos, state));
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, env) -> dispatcher.register(command()));
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        LiteralArgumentBuilder<CommandSourceStack> start = literal("start");
        for (GameMode mode : Modes.ALL) start.then(mode.command(literal(mode.id()), KoineGames::launch));
        return literal("session")
            .executes(KoineGames::listModes)
            .then(start)
            .then(literal("modes").executes(KoineGames::listModes))
            .then(literal("stop").executes(c -> {
                if (session == null) return noSession(c);
                session.stop();
                session = null;
                return 1;
            }))
            .then(literal("skip").executes(c -> {
                if (session == null) return noSession(c);
                session.skip();
                return 1;
            }));
    }

    private static int launch(CommandContext<CommandSourceStack> c, Session next) {
        if (session != null) {
            c.getSource().sendFailure(Msg.t("koinegames.running", "Ἤδη ἀγωνίζεσθε. Τὸ /session stop παύει τὸν ἀγῶνα."));
            return 0;
        }
        GamesConfig.reload();
        session = next;
        session.start();
        return 1;
    }

    private static int listModes(CommandContext<CommandSourceStack> c) {
        c.getSource().sendSystemMessage(Msg.t("koinegames.modes", "Ἀγῶνες· ἄρξαι διὰ τοῦ /session start <ὄνομα>").withStyle(ChatFormatting.GOLD));
        for (GameMode m : Modes.ALL) {
            c.getSource().sendSystemMessage(Component.literal(m.id()).withStyle(ChatFormatting.YELLOW)
                .append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY))
                .append(m.title().copy().withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY))
                .append(m.rules().copy().withStyle(ChatFormatting.GRAY)));
        }
        return 1;
    }

    private static int noSession(CommandContext<CommandSourceStack> c) {
        c.getSource().sendFailure(Msg.t("koinegames.none", "Οὐκ ἔστιν ἀγών. Τὸ /session start ἄρχει."));
        return 0;
    }
}
