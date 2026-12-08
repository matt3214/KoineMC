package io.github.matt3214.koinemc.games;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

/**
 * A kind of game a session can run. To add a mode: implement this, write a {@link Session}
 * subclass for its rules, and list it in {@link Modes#ALL}.
 */
public interface GameMode {
    /** Name typed after /session start (ASCII, lower case). */
    String id();

    /** Short title for /session modes. */
    Component title();

    /** One-line rules for /session modes. */
    Component rules();

    /**
     * The command node for /session start &lt;id&gt; with this mode's own options. Every
     * branch that should start a game calls {@code launcher.launch(context, session)}.
     */
    LiteralArgumentBuilder<CommandSourceStack> command(LiteralArgumentBuilder<CommandSourceStack> node, Launcher launcher);

    @FunctionalInterface
    interface Launcher {
        int launch(CommandContext<CommandSourceStack> context, Session session);
    }
}
