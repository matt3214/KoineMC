package io.github.matt3214.koinemc.games;

import static net.minecraft.commands.Commands.argument;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

/** Block Party, Lava Rises and Random Drops: modes played in the world. Both start around whoever ran the command. */
final class ArenaModes {
    private ArenaModes() {}

    /** /session start blockparty [rounds] [seconds] */
    static final class BlockParty implements GameMode {
        @Override public String id() { return "blockparty"; }

        @Override public java.util.List<GameMode.Option> options() {
            return java.util.List.of(
                new GameMode.Option("rounds", "1–200", "25", "πλεῖστοι κύκλοι", "most rounds"),
                new GameMode.Option("seconds", "2–30", "6", "χρόνος τοῦ πρώτου κύκλου (ἔπειτα θᾶσσον)", "time in round 1, 8% faster each round"));
        }

        @Override public Component title() { return Msg.t("koinegames.blockparty.title", "Ὁ χορὸς τῶν κύβων"); }

        @Override public Component rules() {
            return Msg.t("koinegames.blockparty.rules",
                "Πέντε ἔδαφη ἀλλήλων ἐπάνω. Καλεῖται γένος (χρῶμα, ὕλη, ποιότης)· στῆθι ἐπὶ κύβου τοῦ γένους, εἰ δὲ μή, πεσῇ. Ἕκαστος κύκλος δίδωσιν τὸν ἀριθμὸν τοῦ ἐδάφους.");
        }

        @Override
        public LiteralArgumentBuilder<CommandSourceStack> command(LiteralArgumentBuilder<CommandSourceStack> node, Launcher launcher) {
            return node
                .executes(c -> launcher.launch(c, make(c, 25, 6)))
                .then(argument("rounds", IntegerArgumentType.integer(1, 200))
                    .executes(c -> launcher.launch(c, make(c, IntegerArgumentType.getInteger(c, "rounds"), 6)))
                    .then(argument("seconds", DoubleArgumentType.doubleArg(2, 30))
                        .executes(c -> launcher.launch(c, make(c, IntegerArgumentType.getInteger(c, "rounds"),
                            DoubleArgumentType.getDouble(c, "seconds"))))));
        }

        private static Session make(CommandContext<CommandSourceStack> c, int rounds, double seconds) {
            var s = c.getSource();
            return new BlockPartySession(s.getServer(), s.getLevel(), s.getPosition(), rounds, seconds);
        }
    }

    /** /session start lavarise [size] [secondsPerLayer] [headStartSeconds] */
    static final class LavaRise implements GameMode {
        @Override public String id() { return "lavarise"; }

        @Override public java.util.List<GameMode.Option> options() {
            return java.util.List.of(
                new GameMode.Option("size", "8–128", "32", "πλάτος τοῦ τόπου", "width of the walled area in blocks"),
                new GameMode.Option("secondsPerLayer", "1–120", "8", "χρόνος μεταξὺ ὀρόφων", "seconds between lava rises"),
                new GameMode.Option("headStart", "0–600", "60", "χρόνος ἑτοιμασίας", "seconds to gather blocks first"));
        }

        @Override public Component title() { return Msg.t("koinegames.lavarise.title", "Ὁ ῥύαξ ἀναβαίνει"); }

        @Override public Component rules() {
            return Msg.t("koinegames.lavarise.rules",
                "Ὁ ῥύαξ πληροῖ τὸν τόπον καθ᾿ ἕνα ὄροφον· ἀνάβηθι καὶ ζῆθι. Ἀνὰ λʹ δεύτερα καλεῖται γράμμα· γράψον ὄνομα κύβου ἀπ᾿ αὐτοῦ καὶ λήμψῃ ἕνα.");
        }

        @Override
        public LiteralArgumentBuilder<CommandSourceStack> command(LiteralArgumentBuilder<CommandSourceStack> node, Launcher launcher) {
            return node
                .executes(c -> launcher.launch(c, make(c, 32, 8, 60)))
                .then(argument("size", IntegerArgumentType.integer(8, 128))
                    .executes(c -> launcher.launch(c, make(c, IntegerArgumentType.getInteger(c, "size"), 8, 60)))
                    .then(argument("secondsPerLayer", IntegerArgumentType.integer(1, 120))
                        .executes(c -> launcher.launch(c, make(c, IntegerArgumentType.getInteger(c, "size"),
                            IntegerArgumentType.getInteger(c, "secondsPerLayer"), 60)))
                        .then(argument("headStart", IntegerArgumentType.integer(0, 600))
                            .executes(c -> launcher.launch(c, make(c, IntegerArgumentType.getInteger(c, "size"),
                                IntegerArgumentType.getInteger(c, "secondsPerLayer"), IntegerArgumentType.getInteger(c, "headStart")))))));
        }

        private static Session make(CommandContext<CommandSourceStack> c, int size, int layerSeconds, int headStart) {
            var s = c.getSource();
            return new LavaRiseSession(s.getServer(), s.getLevel(), s.getPosition(), size, layerSeconds, headStart);
        }
    }

    /** /session start randomdrops [minutes] [doubling]; doubling is off unless asked for. */
    static final class RandomDrops implements GameMode {
        @Override public String id() { return "randomdrops"; }

        @Override public java.util.List<GameMode.Option> options() {
            return java.util.List.of(
                new GameMode.Option("minutes", "1–240", "10", "μῆκος τοῦ ἀγῶνος", "length of the game"),
                new GameMode.Option("doubling", "true/false", "false", "διπλάσιον ἑκάστοτε", "each kind of block drops twice as many every time"));
        }

        @Override public Component title() { return Msg.t("koinegames.randomdrops.title", "Τύχη τῶν κύβων"); }

        @Override public Component rules() {
            return Msg.t("koinegames.randomdrops.rules",
                "Ἕκαστον γένος κύβου δίδωσιν τυχαῖόν τι, Εὑρὲ νέα (+αʹ) καὶ ἔχε τὸ ζητούμενον πρῶτος (+εʹ).");
        }

        @Override
        public LiteralArgumentBuilder<CommandSourceStack> command(LiteralArgumentBuilder<CommandSourceStack> node, Launcher launcher) {
            return node
                .executes(c -> launcher.launch(c, new RandomDropsSession(c.getSource().getServer(), 10, false)))
                .then(argument("minutes", IntegerArgumentType.integer(1, 240))
                    .executes(c -> launcher.launch(c, new RandomDropsSession(c.getSource().getServer(),
                        IntegerArgumentType.getInteger(c, "minutes"), false)))
                    .then(argument("doubling", BoolArgumentType.bool())
                        .executes(c -> launcher.launch(c, new RandomDropsSession(c.getSource().getServer(),
                            IntegerArgumentType.getInteger(c, "minutes"), BoolArgumentType.getBool(c, "doubling"))))));
        }
    }
}
