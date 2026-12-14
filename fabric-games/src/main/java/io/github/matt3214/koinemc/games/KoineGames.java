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
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import java.util.StringJoiner;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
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
        PayloadTypeRegistry.playS2C().register(SessionPayload.TYPE, SessionPayload.CODEC);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Sidebar.tick();
            if (session == null) return;
            session.tick();
            if (session.finished()) session = null;
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> { Sidebar.removeStale(server); FloorBlocks.dumpIfAsked(); });
        // Put arenas and players back if the server stops mid-game.
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            Sidebar.close();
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
        LiteralArgumentBuilder<CommandSourceStack> start = literal("start").requires(KoineGames::canRun);
        for (GameMode mode : Modes.ALL) start.then(mode.command(literal(mode.id()), (c, next) -> launch(c, next, mode)));
        return literal("session")
            .executes(KoineGames::listModes)
            .then(start)
            .then(literal("modes").executes(KoineGames::listModes))
            .then(helpNode())
            .then(literal("stop").requires(KoineGames::canRun).executes(c -> {
                if (session == null) return noSession(c);
                session.stop();
                session = null;
                return 1;
            }))
            .then(literal("skip").requires(KoineGames::canRun).executes(c -> {
                if (session == null) return noSession(c);
                session.skip();
                return 1;
            }));
    }

    /**
     * Starting, stopping and skipping need op (permission level 2) on a server. In single
     * player the world's owner can always run them, even with cheats off. Help, the mode
     * list and playing (answers in chat) are open to everyone.
     */
    static boolean canRun(CommandSourceStack src) {
        if (Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(src)) return true;
        ServerPlayer p = src.getPlayer();
        return p != null && src.getServer().isSingleplayer() && src.getServer().isSingleplayerOwner(p.nameAndId());
    }

    private static int launch(CommandContext<CommandSourceStack> c, Session next, GameMode mode) {
        if (session != null) {
            c.getSource().sendFailure(Msg.t("koinegames.running", "Ἤδη ἀγωνίζεσθε. Τὸ /session stop παύει τὸν ἀγῶνα."));
            return 0;
        }
        GamesConfig.reload();
        session = next;
        Sidebar.open(c.getSource().getServer(), mode.title().copy().withStyle(ChatFormatting.GOLD));
        tellClients(c.getSource().getServer(), true);
        session.start();
        session.intro(mode.title());
        return 1;
    }

    private static int listModes(CommandContext<CommandSourceStack> c) {
        c.getSource().sendSystemMessage(Msg.t("koinegames.modes", "Ἀγῶνες· ἄρξαι διὰ τοῦ /session start <ὄνομα>, ἐπιλογαὶ διὰ τοῦ /session help <ὄνομα>").withStyle(ChatFormatting.GOLD));
        for (GameMode m : Modes.ALL) {
            c.getSource().sendSystemMessage(Component.literal(m.id()).withStyle(ChatFormatting.YELLOW)
                .append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY))
                .append(m.title().copy().withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY))
                .append(m.rules().copy().withStyle(ChatFormatting.GRAY)));
        }
        return 1;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> helpNode() {
        LiteralArgumentBuilder<CommandSourceStack> help = literal("help").executes(KoineGames::generalHelp);
        for (GameMode m : Modes.ALL) help.then(literal(m.id()).executes(c -> modeHelp(c, m)));
        return help;
    }

    private static Component gloss(String english) {
        return Component.literal(" — " + english).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC);
    }

    private static int generalHelp(CommandContext<CommandSourceStack> c) {
        var src = c.getSource();
        src.sendSystemMessage(Component.literal("Koine Games").withStyle(ChatFormatting.GOLD));
        String[][] lines = {
            {"/session start <ὄνομα> [...]", "ἄρχει ἀγῶνα", "start a game"},
            {"/session help <ὄνομα>", "κανόνες καὶ ἐπιλογαί", "rules and options for one game"},
            {"/session modes", "πάντες οἱ ἀγῶνες", "list every game"},
            {"/session skip", "παύει τὸν κύκλον", "end the current round early"},
            {"/session stop", "παύει τὸν ἀγῶνα", "stop the game and clean up"}};
        for (String[] l : lines)
            src.sendSystemMessage(Component.literal(l[0]).withStyle(ChatFormatting.YELLOW)
                .append(Component.literal("  " + l[1]).withStyle(ChatFormatting.WHITE)).append(gloss(l[2])));
        StringJoiner ids = new StringJoiner(", ");
        for (GameMode m : Modes.ALL) ids.add(m.id());
        src.sendSystemMessage(Component.literal("Ἀγῶνες: " + ids).withStyle(ChatFormatting.GRAY).append(gloss("games")));
        return 1;
    }

    private static int modeHelp(CommandContext<CommandSourceStack> c, GameMode m) {
        var src = c.getSource();
        StringBuilder usage = new StringBuilder("/session start " + m.id());
        for (GameMode.Option o : m.options()) usage.append(" [").append(o.name()).append("]");
        src.sendSystemMessage(m.title().copy().withStyle(ChatFormatting.GOLD)
            .append(Component.literal("  (" + m.id() + ")").withStyle(ChatFormatting.GRAY)));
        src.sendSystemMessage(m.rules().copy().withStyle(ChatFormatting.WHITE));
        src.sendSystemMessage(Component.literal(usage.toString()).withStyle(ChatFormatting.YELLOW));
        for (GameMode.Option o : m.options())
            src.sendSystemMessage(Component.literal("  " + o.name()).withStyle(ChatFormatting.AQUA)
                .append(Component.literal(" " + o.range() + ", ⟨" + o.fallback() + "⟩ ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(o.koine()).withStyle(ChatFormatting.WHITE))
                .append(gloss(o.english())));
        src.sendSystemMessage(Component.literal("⟨ ⟩ = προκαθωρισμένον").withStyle(ChatFormatting.DARK_GRAY).append(gloss("default")));
        return 1;
    }

    private static int noSession(CommandContext<CommandSourceStack> c) {
        c.getSource().sendFailure(Msg.t("koinegames.none", "Οὐκ ἔστιν ἀγών. Τὸ /session start ἄρχει."));
        return 0;
    }

    /** Session start/end to every client that has the mod (they tidy their chat afterwards). */
    static void tellClients(MinecraftServer server, boolean active) {
        for (ServerPlayer p : server.getPlayerList().getPlayers())
            if (ServerPlayNetworking.canSend(p, SessionPayload.TYPE)) ServerPlayNetworking.send(p, new SessionPayload(active));
    }
}
