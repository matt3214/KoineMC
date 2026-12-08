package io.github.matt3214.koinemc.games;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/**
 * The live score list on the right of the screen while a session runs. It stays up for a
 * while after the game so everyone can read the final standings, then whatever sidebar the
 * world had before comes back.
 */
final class Sidebar {
    static final String NAME = "koinegames";
    private static MinecraftServer server;
    private static Objective objective;
    private static String previous;
    private static int closeIn = -1;

    private Sidebar() {}

    static void open(MinecraftServer srv, Component heading) {
        close();
        server = srv;
        ServerScoreboard sb = srv.getScoreboard();
        Objective shown = sb.getDisplayObjective(DisplaySlot.SIDEBAR);
        previous = shown == null ? null : shown.getName();
        Objective stale = sb.getObjective(NAME);
        if (stale != null) sb.removeObjective(stale);
        objective = sb.addObjective(NAME, ObjectiveCriteria.DUMMY, Msg.bold(heading), ObjectiveCriteria.RenderType.INTEGER, true, null);
        sb.setDisplayObjective(DisplaySlot.SIDEBAR, objective);
    }

    static void set(String player, int score) {
        if (objective == null || player == null) return;
        server.getScoreboard().getOrCreatePlayerScore(ScoreHolder.forNameOnly(player), objective).set(score);
    }

    static void heading(Component c) {
        if (objective != null) objective.setDisplayName(Msg.bold(c));
    }

    static void closeAfter(int ticks) { closeIn = ticks; }

    static void tick() {
        if (closeIn > 0 && --closeIn == 0) close();
    }

    static void close() {
        closeIn = -1;
        if (objective == null) return;
        ServerScoreboard sb = server.getScoreboard();
        sb.removeObjective(objective);
        objective = null;
        Objective old = previous == null ? null : sb.getObjective(previous);
        if (old != null) sb.setDisplayObjective(DisplaySlot.SIDEBAR, old);
        previous = null;
    }

    /** A sidebar left behind by a crash or kill is removed when the server starts. */
    static void removeStale(MinecraftServer srv) {
        Objective stale = srv.getScoreboard().getObjective(NAME);
        if (stale != null) srv.getScoreboard().removeObjective(stale);
    }
}
