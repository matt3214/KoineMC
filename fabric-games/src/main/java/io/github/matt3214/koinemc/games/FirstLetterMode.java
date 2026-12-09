package io.github.matt3214.koinemc.games;

import static net.minecraft.commands.Commands.argument;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

/** /session start firstletter [rounds] [seconds] */
public final class FirstLetterMode implements GameMode {
    static final int DEFAULT_ROUNDS = 10;
    static final int DEFAULT_SECONDS = 30;

    @Override public String id() { return "firstletter"; }

    @Override public Component title() {
        return Msg.t("koinegames.firstletter.title", "Τὸ πρῶτον γράμμα");
    }

    @Override public Component rules() {
        return Msg.t("koinegames.firstletter.rules",
            "Δίδοται γράμμα· στῆθι ἐπὶ κύβου οὗ τὸ ὄνομα ἄρχεται ἀπ᾿ αὐτοῦ. Ὁ πρῶτος λαμβάνει γʹ, ὁ δεύτερος βʹ, οἱ λοιποὶ αʹ.");
    }

    @Override public java.util.List<GameMode.Option> options() {
        return java.util.List.of(
            new GameMode.Option("rounds", "1–100", "10", "πόσα γράμματα", "how many letters"),
            new GameMode.Option("seconds", "5–600", "30", "χρόνος ἑκάστου γράμματος", "time per letter"));
    }

    @Override
    public LiteralArgumentBuilder<CommandSourceStack> command(LiteralArgumentBuilder<CommandSourceStack> node, Launcher launcher) {
        return node
            .executes(c -> launcher.launch(c, new FirstLetterSession(c.getSource().getServer(), DEFAULT_ROUNDS, DEFAULT_SECONDS)))
            .then(argument("rounds", IntegerArgumentType.integer(1, 100))
                .executes(c -> launcher.launch(c, new FirstLetterSession(c.getSource().getServer(),
                    IntegerArgumentType.getInteger(c, "rounds"), DEFAULT_SECONDS)))
                .then(argument("seconds", IntegerArgumentType.integer(5, 600))
                    .executes(c -> launcher.launch(c, new FirstLetterSession(c.getSource().getServer(),
                        IntegerArgumentType.getInteger(c, "rounds"), IntegerArgumentType.getInteger(c, "seconds"))))));
    }
}
