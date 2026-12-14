package io.github.matt3214.koinemc.games;

import java.util.List;

/** Every game mode a session can run. Add new modes here. */
public final class Modes {
    public static final List<GameMode> ALL = List.of(
        new FirstLetterMode(),
        new SayNameMode(),
        new ArenaModes.BlockParty(),
        new ArenaModes.LavaRise(),
        new ArenaModes.RandomDrops()
    );

    private Modes() {}
}
