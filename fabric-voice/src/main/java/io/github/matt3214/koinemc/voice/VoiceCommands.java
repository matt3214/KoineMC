package io.github.matt3214.koinemc.voice;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

/**
 * /voice                 status
 * /voice on|off          listen or not (also the V key)
 * /voice practice        toggle practice (show words, take no hearts)
 * /voice transcript      toggle the tuning overlay
 * /voice mics            list microphones;  /voice mic <name>  pick one ("default" = system)
 * /voice set <name> <v>  change any setting in config/koinevoice.json
 * /voice settings        list them
 */
public final class VoiceCommands {
    private VoiceCommands() {}

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
            literal("voice")
                .executes(VoiceCommands::status)
                .then(literal("on").executes(ctx -> { KoineVoiceClient.setEnabled(true); return 1; }))
                .then(literal("off").executes(ctx -> { KoineVoiceClient.setEnabled(false); return 1; }))
                .then(literal("practice").executes(ctx -> { KoineVoiceClient.setPractice(VoiceConfig.get().damage); return 1; }))
                .then(literal("transcript").executes(ctx -> {
                    VoiceConfig.get().showTranscript = !VoiceConfig.get().showTranscript;
                    VoiceConfig.save();
                    reply(ctx, "showTranscript = " + VoiceConfig.get().showTranscript);
                    return 1;
                }))
                .then(literal("judge").executes(ctx -> {
                    VoiceConfig.get().judge = !VoiceConfig.get().judge;
                    VoiceConfig.save();
                    reply(ctx, "judge = " + VoiceConfig.get().judge + " (" + VoiceConfig.get().judgeModel + ")"
                        + (AudioJudge.key().isEmpty() ? " §cno OpenRouter key" : ""));
                    return 1;
                }))
                .then(literal("mics").executes(ctx -> {
                    List<String> all = Microphone.devices();
                    reply(ctx, "§6Microphones§r (now: " + KoineVoiceClient.mic().deviceName() + ")");
                    for (String m : all) reply(ctx, " • " + m);
                    return 1;
                }))
                .then(literal("mic").then(argument("name", StringArgumentType.greedyString()).executes(ctx -> {
                    String n = StringArgumentType.getString(ctx, "name");
                    VoiceConfig.get().microphone = n.equalsIgnoreCase("default") ? "" : n;
                    VoiceConfig.save();
                    KoineVoiceClient.reopen(false);
                    reply(ctx, "microphone = " + (VoiceConfig.get().microphone.isEmpty() ? "default" : n));
                    return 1;
                })))
                .then(literal("settings").executes(VoiceCommands::settings))
                .then(literal("set")
                    .then(argument("name", StringArgumentType.word())
                        .suggests((ctx, b) -> {
                            for (Field f : fields()) if (f.getName().startsWith(b.getRemainingLowerCase())) b.suggest(f.getName());
                            return b.buildFuture();
                        })
                        .then(argument("value", StringArgumentType.greedyString()).executes(VoiceCommands::set))))));
    }

    private static void reply(CommandContext<FabricClientCommandSource> ctx, String s) {
        ctx.getSource().sendFeedback(Component.literal(s));
    }

    private static int status(CommandContext<FabricClientCommandSource> ctx) {
        VoiceConfig c = VoiceConfig.get();
        reply(ctx, "§6Koine Voice§r: " + (c.enabled ? "§aon" : "§7off") + "§r"
            + (c.damage ? ", " + c.heartsPerWord + " ❤ per English word" : ", practice (no damage)")
            + ", model " + c.model + ", English when sure ≥ " + c.englishThreshold
            + " (short: " + c.mediumThreshold + "/" + c.shortThreshold + ")");
        reply(ctx, "judge: " + (c.judge ? c.judgeModel : "off") + (AudioJudge.key().isEmpty() ? " §c(no OpenRouter key)§r" : "")
            + " · slips this session: " + Transcript.sessionDistinct() + " distinct, " + Transcript.sessionTotal() + " total");
        reply(ctx, "microphone: " + KoineVoiceClient.mic().deviceName()
            + (KoineVoiceClient.status().isEmpty() ? "" : " §c" + KoineVoiceClient.status()));
        return 1;
    }

    static List<Field> fields() {
        List<Field> out = new ArrayList<>();
        for (Field f : VoiceConfig.class.getFields()) {
            if (!Modifier.isStatic(f.getModifiers())) out.add(f);
        }
        return out;
    }

    private static int settings(CommandContext<FabricClientCommandSource> ctx) {
        try {
            for (Field f : fields()) reply(ctx, "§e" + f.getName() + "§r = " + f.get(VoiceConfig.get()));
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        return 1;
    }

    private static int set(CommandContext<FabricClientCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        String value = StringArgumentType.getString(ctx, "value").strip();
        try {
            Field f = VoiceConfig.class.getField(name);
            Object v;
            Class<?> t = f.getType();
            if (t == boolean.class) v = parseBool(value);
            else if (t == int.class) v = Integer.parseInt(value);
            else if (t == double.class) v = Double.parseDouble(value);
            else if (t == String.class) v = value.equals("\"\"") ? "" : value;
            else if (t == List.class) v = new ArrayList<>(value.isEmpty() || value.equals("-")
                ? List.of() : Arrays.stream(value.split("[,\\s]+")).map(s -> s.toLowerCase(Locale.ROOT)).toList());
            else throw new IllegalArgumentException("can't set " + t.getSimpleName());
            f.set(VoiceConfig.get(), v);
            VoiceConfig.save();
            if (List.of("model", "serverPath", "threads", "gpu", "port").contains(name)) KoineVoiceClient.reopen(true);
            else if (name.equals("microphone")) KoineVoiceClient.reopen(false);
            reply(ctx, "§e" + name + "§r = " + v);
            return 1;
        } catch (NoSuchFieldException e) {
            reply(ctx, "§cNo setting \"" + name + "\". /voice settings lists them.");
        } catch (Exception e) {
            reply(ctx, "§cBad value for " + name + ": " + e.getMessage());
        }
        return 0;
    }

    private static boolean parseBool(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "true", "on", "yes", "1" -> true;
            case "false", "off", "no", "0" -> false;
            default -> throw new IllegalArgumentException("use true or false");
        };
    }
}
