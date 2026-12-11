package io.github.matt3214.koinemc.lens;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;

/**
 * Server side of the lens cost (runs in singleplayer too, on the integrated server). Holds the
 * settings, sends them to players, takes levels / XP / hearts, and adds
 * /koinelens [set <setting> <value>] for ops (and for the owner of a singleplayer world).
 */
public final class LensServer implements ModInitializer {
    static LensSettings settings = new LensSettings();

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playC2S().register(LensNet.Charge.TYPE, LensNet.Charge.CODEC);
        PayloadTypeRegistry.playC2S().register(LensNet.Buy.TYPE, LensNet.Buy.CODEC);
        PayloadTypeRegistry.playS2C().register(LensNet.Grant.TYPE, LensNet.Grant.CODEC);
        PayloadTypeRegistry.playS2C().register(LensNet.Settings.TYPE, LensNet.Settings.CODEC);

        ServerLifecycleEvents.SERVER_STARTING.register(server -> settings = LensSettings.load());
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> sendSettings(handler.player));
        ServerPlayNetworking.registerGlobalReceiver(LensNet.Charge.TYPE, (p, ctx) -> toll(ctx.player()));
        ServerPlayNetworking.registerGlobalReceiver(LensNet.Buy.TYPE, (p, ctx) -> buy(ctx.player()));
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> dispatcher.register(
                Commands.literal("koinelens")
                        .executes(c -> show(c.getSource()))
                        .then(Commands.literal("set")
                                .requires(LensServer::mayConfigure)
                                .then(Commands.argument("setting", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(LensSettings.KEYS, b))
                                        .then(Commands.argument("value", StringArgumentType.word())
                                                .suggests(VALUES)
                                                .executes(LensServer::set))))
                        .then(Commands.literal("mode")
                                .requires(LensServer::mayConfigure)
                                .then(Commands.argument("value", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(new String[] {"level", "toll", "lamp", "free"}, b))
                                        .executes(c -> apply(c.getSource(), "mode", StringArgumentType.getString(c, "value")))))));
    }

    private static final SuggestionProvider<CommandSourceStack> VALUES = (c, b) -> {
        String key = StringArgumentType.getString(c, "setting");
        String[] values = switch (key) {
            case "mode" -> new String[] {"level", "toll", "lamp", "free"};
            case "whenBroke" -> new String[] {"hunger", "hearts", "refuse"};
            default -> new String[] {settingsValue(key)};
        };
        return SharedSuggestionProvider.suggest(values, b);
    };

    private static String settingsValue(String key) {
        String v = settings.toMap().get(key);
        return v == null ? "" : v;
    }

    /** Ops, and the owner of a singleplayer world (even without cheats). */
    static boolean mayConfigure(CommandSourceStack src) {
        if (src.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) return true;
        ServerPlayer p = src.getPlayer();
        return p != null && src.getServer().isSingleplayerOwner(p.nameAndId());
    }

    private static int show(CommandSourceStack src) {
        StringBuilder sb = new StringBuilder("Koine Lens settings:");
        settings.toMap().forEach((k, v) -> sb.append("\n  ").append(k).append(" = ").append(v));
        src.sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static int set(CommandContext<CommandSourceStack> c) {
        return apply(c.getSource(), StringArgumentType.getString(c, "setting"), StringArgumentType.getString(c, "value"));
    }

    private static int apply(CommandSourceStack src, String key, String value) {
        String err = settings.set(key, value);
        if (err != null) {
            src.sendFailure(Component.literal(err));
            return 0;
        }
        settings.save();
        MinecraftServer server = src.getServer();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) sendSettings(p);
        src.sendSuccess(() -> Component.literal("Koine Lens: " + key + " = " + settings.toMap().get(key)), true);
        return 1;
    }

    static void sendSettings(ServerPlayer p) {
        if (ServerPlayNetworking.canSend(p, LensNet.Settings.TYPE)) {
            ServerPlayNetworking.send(p, new LensNet.Settings(settings.toMap()));
        }
    }

    private static boolean free(ServerPlayer p) {
        return p.isCreative() || p.isSpectator();
    }

    /** Level mode: one level buys secondsPerLevel of lens. */
    static void buy(ServerPlayer p) {
        if (settings.mode != LensSettings.Mode.LEVEL || !p.isAlive()) {
            ServerPlayNetworking.send(p, new LensNet.Grant(settings.mode != LensSettings.Mode.LEVEL));
            return;
        }
        boolean ok;
        if (free(p)) ok = true;
        else if (p.experienceLevel >= 1) {
            p.giveExperienceLevels(-1);
            p.displayClientMessage(Component.translatableWithFallback("koinelens.cost.level", "−1 level").withStyle(ChatFormatting.GREEN), true);
            ok = true;
        } else if (settings.whenBroke == LensSettings.WhenBroke.HUNGER && p.getFoodData().getFoodLevel() > 0) {
            var food = p.getFoodData();
            int take = Math.min(settings.hungerCost, food.getFoodLevel());
            food.setFoodLevel(food.getFoodLevel() - take);
            food.setSaturation(Math.min(food.getSaturationLevel(), food.getFoodLevel()));
            p.displayClientMessage(Component.translatableWithFallback("koinelens.cost.hunger", "−%s hunger", fmtHearts(take)).withStyle(ChatFormatting.GOLD), true);
            ok = true;
        } else if (settings.whenBroke != LensSettings.WhenBroke.REFUSE) {
            ok = hurt(p);
        } else {
            p.displayClientMessage(Component.translatableWithFallback("koinelens.cost.broke", "Lamp: no levels").withStyle(ChatFormatting.DARK_RED), true);
            ok = false;
        }
        ServerPlayNetworking.send(p, new LensNet.Grant(ok));
    }

    /** Toll mode: XP, then hearts. */
    static void toll(ServerPlayer p) {
        if (settings.mode != LensSettings.Mode.TOLL || free(p) || !p.isAlive()) return;
        if (p.totalExperience >= settings.tollXp) {
            p.giveExperiencePoints(-settings.tollXp);
            p.displayClientMessage(Component.translatableWithFallback("koinelens.cost.xp", "−%s XP", String.valueOf(settings.tollXp)).withStyle(ChatFormatting.GREEN), true);
        } else {
            hurt(p);
        }
    }

    /** Takes heartCost, never below one heart. Returns whether it could. */
    private static boolean hurt(ServerPlayer p) {
        float dmg = Math.min(settings.heartCost, p.getHealth() - 2f);
        if (dmg <= 0 && settings.heartCost > 0) {
            p.displayClientMessage(Component.literal("❤").withStyle(ChatFormatting.DARK_RED), true);
            return false;
        }
        if (dmg > 0) {
            p.invulnerableTime = 0;
            p.hurtServer(p.level(), p.damageSources().magic(), dmg);
            p.displayClientMessage(Component.literal("−" + fmtHearts(dmg) + " ❤").withStyle(ChatFormatting.RED), true);
        }
        return true;
    }

    private static String fmtHearts(float halfHearts) {
        float h = halfHearts / 2f;
        return h == Math.rint(h) ? Integer.toString((int) h) : (h < 1 ? "½" : String.format("%.1f", h));
    }
}
