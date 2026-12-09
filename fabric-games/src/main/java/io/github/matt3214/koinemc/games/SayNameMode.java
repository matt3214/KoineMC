package io.github.matt3214.koinemc.games;

import static net.minecraft.commands.Commands.argument;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

/** /session start sayname [rounds] [seconds] */
public final class SayNameMode implements GameMode {
    static final int DEFAULT_ROUNDS = 10;
    static final int DEFAULT_SECONDS = 30;

    @Override public String id() { return "sayname"; }

    @Override public Component title() {
        return Msg.t("koinegames.sayname.title", "Εἰπὲ τὸ ὄνομα");
    }

    @Override public Component rules() {
        return Msg.t("koinegames.sayname.rules",
            "Φαίνεταί τι· γράψον τὸ ὄνομα αὐτοῦ ἐν τῇ ὁμιλίᾳ. Κριταὶ κρίνουσιν πόσον ἐγγύς ἐστιν (αʹ–δʹ), καὶ ὁ ἐγγύτατος λαμβάνει ἔτι αʹ.");
    }

    @Override public java.util.List<GameMode.Option> options() {
        return java.util.List.of(
            new GameMode.Option("rounds", "1–100", "10", "πόσα πράγματα", "how many items"),
            new GameMode.Option("seconds", "5–600", "30", "χρόνος τοῦ γράψαι", "time to type an answer"));
    }

    @Override
    public LiteralArgumentBuilder<CommandSourceStack> command(LiteralArgumentBuilder<CommandSourceStack> node, Launcher launcher) {
        return node
            .executes(c -> launcher.launch(c, new SayNameSession(c.getSource().getServer(), DEFAULT_ROUNDS, DEFAULT_SECONDS)))
            .then(argument("rounds", IntegerArgumentType.integer(1, 100))
                .executes(c -> launcher.launch(c, new SayNameSession(c.getSource().getServer(),
                    IntegerArgumentType.getInteger(c, "rounds"), DEFAULT_SECONDS)))
                .then(argument("seconds", IntegerArgumentType.integer(5, 600))
                    .executes(c -> launcher.launch(c, new SayNameSession(c.getSource().getServer(),
                        IntegerArgumentType.getInteger(c, "rounds"), IntegerArgumentType.getInteger(c, "seconds"))))));
    }
}
