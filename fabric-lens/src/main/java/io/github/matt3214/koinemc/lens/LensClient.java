package io.github.matt3214.koinemc.lens;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

/**
 * Which cost settings apply: the server's when it runs the mod (singleplayer included),
 * otherwise this client's own (config/koinelens.properties, changed with /lens set), where the
 * modes that need the server (level, toll) fall back to lamp.
 */
public final class LensClient {
    private static LensSettings server;
    private static LensSettings local;

    private LensClient() {}

    public static LensSettings settings() {
        if (server != null) return server;
        if (local == null) local = LensSettings.load();
        if (local.mode.needsServer) {
            LensSettings s = LensSettings.fromMap(local.toMap());
            s.mode = LensSettings.Mode.LAMP;
            return s;
        }
        return local;
    }

    static void init() {
        ClientPlayNetworking.registerGlobalReceiver(LensNet.Settings.TYPE,
                (p, ctx) -> server = LensSettings.fromMap(p.values()));
        ClientPlayNetworking.registerGlobalReceiver(LensNet.Grant.TYPE, (p, ctx) -> Lamp.granted(p.ok()));
        ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> server = null);
        ClientPlayConnectionEvents.JOIN.register((h, s, mc) -> local = LensSettings.load());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                ClientCommandManager.literal("lens")
                        .executes(c -> show(c.getSource()))
                        .then(ClientCommandManager.literal("set")
                                .then(ClientCommandManager.argument("setting", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(LensSettings.KEYS, b))
                                        .then(ClientCommandManager.argument("value", StringArgumentType.word())
                                                .executes(c -> set(c.getSource(),
                                                        StringArgumentType.getString(c, "setting"),
                                                        StringArgumentType.getString(c, "value"))))))));
    }

    private static int show(FabricClientCommandSource src) {
        StringBuilder sb = new StringBuilder(server != null
                ? "Koine Lens: this server runs the mod, its settings apply (ops: /koinelens set ...):"
                : "Koine Lens: this server doesn't run the mod; your settings apply (level/toll act as lamp):");
        settings().toMap().forEach((k, v) -> sb.append("\n  ").append(k).append(" = ").append(v));
        src.sendFeedback(Component.literal(sb.toString()));
        return 1;
    }

    private static int set(FabricClientCommandSource src, String key, String value) {
        if (local == null) local = LensSettings.load();
        String err = local.set(key, value);
        if (err != null) {
            src.sendError(Component.literal(err));
            return 0;
        }
        local.save();
        String note = server != null ? " (saved; this server's own settings apply while you're on it)"
                : local.mode.needsServer && key.equals("mode") ? " (needs the server mod; acting as lamp here)" : "";
        src.sendFeedback(Component.literal("Koine Lens: " + key + " = " + local.toMap().get(key) + note));
        return 1;
    }
}
